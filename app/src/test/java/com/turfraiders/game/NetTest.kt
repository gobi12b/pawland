package com.turfraiders.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.net.ConnectException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException

class NetTest {
    private fun ref(name: String) = javaClass.classLoader!!.getResource(name)!!.readText().trim().lines()

    private fun rows(m: Array<BooleanArray>) = m.map { r -> r.joinToString("") { if (it) "1" else "0" } }

    @Test
    fun qrMatchesAReferenceEncoder() {
        // reference grids made with the Python `qrcode` package (byte mode, level M, same mask)
        assertEquals(ref("qr_ref_v3.txt"), rows(Qr.encode("pawland://join?h=192.168.1.20&p=47777", forceMask = 2)!!))
        assertEquals(ref("qr_ref_v7.txt"), rows(Qr.encode("pawland://join?h=10.0.0.5&p=47777&x=" + "a".repeat(80), forceMask = 5)!!))
    }

    @Test
    fun qrPicksASizeAndRefusesHugeText() {
        assertEquals(29, Qr.encode("pawland://join?h=192.168.43.1&p=47777")!!.size)
        assertEquals(null, Qr.encode("x".repeat(400)))
    }

    @Test
    fun subnetHelpers() {
        assertTrue(NetUtil.sameSubnet("192.168.1.20", "192.168.1.7"))
        assertFalse(NetUtil.sameSubnet("192.168.1.20", "192.168.43.1"))
        assertTrue(NetUtil.isPrivate("10.1.2.3"))
        assertTrue(NetUtil.isPrivate("172.20.0.1"))
        assertFalse(NetUtil.isPrivate("8.8.8.8"))
        assertEquals(null, NetUtil.ipToInt("192.168.1"))
    }

    @Test
    fun joinLinks() {
        assertEquals("192.168.1.20" to 47777, NetUtil.parseJoin("pawland://join?h=192.168.1.20&p=47777"))
        assertEquals("10.0.0.2" to 5000, NetUtil.parseJoin("10.0.0.2:5000"))
        assertEquals("10.0.0.2" to Msg.PORT, NetUtil.parseJoin(" 10.0.0.2 "))
        assertEquals(null, NetUtil.parseJoin("pawland://join?p=1"))
    }

    @Test
    fun messageFraming() {
        val f = Msg.frame(Msg.DIR) { it.writeFloat(1.5f); it.writeBoolean(true) }
        val (type, body) = Msg.read(DataInputStream(f.inputStream()))
        assertEquals(Msg.DIR, type)
        assertEquals(1.5f, body.readFloat(), 0f)
        assertTrue(body.readBoolean())
        val two = ByteArrayOutputStream().apply { write(Msg.frame(Msg.LOBBY)); write(Msg.frame(Msg.CLOSE)) }.toByteArray()
        val ins = DataInputStream(two.inputStream())
        assertEquals(Msg.LOBBY, Msg.read(ins).first)
        assertNotNull(Msg.read(ins))
    }

    @Test
    fun joinLinkRoundTrips() {
        assertEquals("192.168.43.1" to 47777, NetUtil.parseJoin(NetUtil.joinLink("192.168.43.1", 47777)))
        assertEquals(null, NetUtil.parseJoin("pawland://join?h=10.0.0.2&p=99999"))
        assertEquals(null, NetUtil.parseJoin("hello"))
    }

    @Test
    fun partyAddressesPreferWifiAndSkipMobileData() {
        val all = listOf(
            LocalAddr("rmnet_data0", "10.45.3.2", 30),
            LocalAddr("tun0", "10.8.0.2", 24),
            LocalAddr("swlan0", "192.168.43.1", 24),
            LocalAddr("dummy0", "192.168.9.9", 24),
            LocalAddr("wlan0", "192.168.1.20", 24),
            LocalAddr("rndis0", "100.70.1.1", 24),
        )
        assertEquals(listOf("192.168.43.1", "192.168.1.20"), NetUtil.partyAddresses(all).map { it.ip })
        assertTrue(NetUtil.partyAddresses(listOf(LocalAddr("rmnet0", "10.1.1.1", 24))).isEmpty())
    }

    private val home = listOf(LocalAddr("wlan0", "192.168.1.20", 24))

    @Test
    fun diagnosesWhyJoiningFailed() {
        val timeout = SocketTimeoutException("connect timed out")
        val refused = ConnectException("failed to connect to /192.168.1.7 (port 47777): connect failed: ECONNREFUSED (Connection refused)")
        assertEquals(JoinProblem.PERMISSION, NetUtil.diagnose(timeout, permitted = false, mine = home, target = "192.168.1.7"))
        assertEquals(JoinProblem.PERMISSION, NetUtil.diagnose(ConnectException("connect failed: EPERM (Operation not permitted)"), true, home, "192.168.1.7"))
        assertEquals(JoinProblem.NO_WIFI, NetUtil.diagnose(timeout, true, emptyList(), "192.168.1.7"))
        assertEquals(JoinProblem.DIFFERENT_NETWORK, NetUtil.diagnose(timeout, true, home, "192.168.43.1"))
        assertEquals(JoinProblem.ISOLATED, NetUtil.diagnose(timeout, true, home, "192.168.1.7"))
        assertEquals(JoinProblem.NOT_HOSTING, NetUtil.diagnose(refused, true, home, "192.168.1.7"))
        assertEquals(JoinProblem.BAD_ADDRESS, NetUtil.diagnose(timeout, true, home, "192.168.1"))
        // a /16 hotspot or office network still counts as the same network
        assertEquals(JoinProblem.ISOLATED, NetUtil.diagnose(timeout, true, listOf(LocalAddr("wlan0", "10.0.5.9", 16)), "10.0.77.2"))
        for (p in JoinProblem.values()) {
            val (title, body) = NetUtil.advice(p, "192.168.1.7", home)
            assertTrue(title.isNotBlank() && body.isNotBlank())
        }
        assertTrue(NetUtil.advice(JoinProblem.ISOLATED, "192.168.1.7", home).second.contains("Hotspot"))
    }

    @Test
    fun realSocketErrorsAreDiagnosed() {
        // a port nobody listens on answers with "connection refused"
        val free = ServerSocket(0).use { it.localPort }
        val err = try {
            Socket().use { it.connect(InetSocketAddress("127.0.0.1", free), 2000) }
            null
        } catch (e: Exception) {
            e
        }
        val lo = listOf(LocalAddr("wlan0", "127.0.0.1", 8))
        assertEquals(JoinProblem.NOT_HOSTING, NetUtil.diagnose(err, true, lo, "127.0.0.1"))
    }

    @Test
    fun hostAndClientHandshakeOverLoopback() {
        // the same framing the party uses: client says HELLO, host answers WELCOME
        ServerSocket(0).use { server ->
            val t = Thread {
                server.accept().use { s ->
                    val (type, body) = Msg.read(DataInputStream(s.getInputStream()))
                    assertEquals(Msg.HELLO, type)
                    assertEquals(Msg.PROTOCOL_VERSION, body.readInt())
                    s.getOutputStream().write(Msg.frame(Msg.WELCOME) { it.writeByte(2) })
                }
            }
            t.start()
            Socket().use { s ->
                s.connect(InetSocketAddress("127.0.0.1", server.localPort), 2000)
                s.getOutputStream().write(Msg.frame(Msg.HELLO) { it.writeInt(Msg.PROTOCOL_VERSION); it.writeUTF("Wife"); it.writeByte(3) })
                val (type, body) = Msg.read(DataInputStream(s.getInputStream()))
                assertEquals(Msg.WELCOME, type)
                assertEquals(2, body.readUnsignedByte())
            }
            t.join(2000)
        }
    }
}
