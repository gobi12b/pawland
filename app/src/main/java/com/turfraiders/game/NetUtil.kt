package com.turfraiders.game

import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/** One IPv4 address of this phone, e.g. wlan0 192.168.1.20/24. */
data class LocalAddr(val iface: String, val ip: String, val prefix: Int)

/** Why joining a party failed, from the joiner's point of view. */
enum class JoinProblem { PERMISSION, NO_WIFI, DIFFERENT_NETWORK, ISOLATED, NOT_HOSTING, NO_ANSWER, BAD_ADDRESS }

/** Small, Android-free IPv4 helpers for the Wi-Fi party: addresses, join links and diagnostics. */
object NetUtil {
    private const val JOIN_PREFIX = "pawland://join"
    private val WIFI_IFACES = listOf("wlan", "swlan", "ap", "softap", "wifi", "eth")
    private val CELL_IFACES = listOf("rmnet", "ccmni", "v4-", "clat", "pdp", "seth", "tun", "ppp", "dummy", "tailscale", "wg")

    fun ipToInt(ip: String): Int? {
        val parts = ip.trim().split(".")
        if (parts.size != 4) return null
        var v = 0
        for (p in parts) {
            val n = p.toIntOrNull() ?: return null
            if (n !in 0..255) return null
            v = (v shl 8) or n
        }
        return v
    }

    /** True if [a] and [b] are on the same subnet of [prefix] bits. */
    fun sameSubnet(a: String, b: String, prefix: Int = 24): Boolean {
        val x = ipToInt(a) ?: return false
        val y = ipToInt(b) ?: return false
        if (prefix <= 0) return true
        val mask = -1 shl (32 - prefix.coerceAtMost(32))
        return (x and mask) == (y and mask)
    }

    fun isPrivate(ip: String): Boolean {
        val v = ipToInt(ip) ?: return false
        val a = v ushr 24 and 0xFF
        val b = v ushr 16 and 0xFF
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168)
    }

    fun joinLink(ip: String, port: Int): String = "$JOIN_PREFIX?h=$ip&p=$port"

    /** Parses "pawland://join?h=IP&p=PORT" (or a plain "IP[:PORT]"). */
    fun parseJoin(s: String): Pair<String, Int>? {
        val t = s.trim()
        if (t.startsWith(JOIN_PREFIX)) {
            var h: String? = null
            var p = Msg.PORT
            for (kv in t.substringAfter("?", "").split("&")) {
                val v = kv.substringAfter("=", "")
                when (kv.substringBefore("=")) {
                    "h" -> h = v
                    "p" -> p = v.toIntOrNull() ?: p
                }
            }
            return h?.takeIf { ipToInt(it) != null && p in 1..65535 }?.let { it to p }
        }
        val host = t.substringBefore(":")
        if (ipToInt(host) == null) return null
        val port = t.substringAfter(":", "").toIntOrNull() ?: Msg.PORT
        return if (port in 1..65535) host to port else null
    }

    private fun isWifi(iface: String) = WIFI_IFACES.any { iface.startsWith(it) }
    private fun isCell(iface: String) = CELL_IFACES.any { iface.startsWith(it) }

    /**
     * The addresses friends could reach this phone on: Wi-Fi / hotspot interfaces first, mobile
     * data and VPNs left out (they never work for a party).
     */
    fun partyAddresses(all: List<LocalAddr>): List<LocalAddr> =
        all.filter { !isCell(it.iface) && isPrivate(it.ip) }
            .sortedWith(compareBy({ !isWifi(it.iface) }, { it.iface }))

    /** The local address on the same subnet as [target], if any. */
    fun sameNetwork(mine: List<LocalAddr>, target: String): LocalAddr? =
        mine.firstOrNull { sameSubnet(it.ip, target, it.prefix.coerceIn(8, 30)) }

    /** Works out the most likely reason a connection attempt to [target] failed. */
    fun diagnose(error: Throwable?, permitted: Boolean, mine: List<LocalAddr>, target: String): JoinProblem {
        val text = generateSequence(error) { it.cause }.joinToString(" ") { "${it.javaClass.simpleName} ${it.message}" }
        val onSameNet = sameNetwork(mine, target) != null
        return when {
            !permitted || error is SecurityException || "EPERM" in text || "EACCES" in text -> JoinProblem.PERMISSION
            error is UnknownHostException || ipToInt(target) == null -> JoinProblem.BAD_ADDRESS
            mine.isEmpty() -> JoinProblem.NO_WIFI
            error is ConnectException && ("ECONNREFUSED" in text || "refused" in text) -> JoinProblem.NOT_HOSTING
            !onSameNet -> JoinProblem.DIFFERENT_NETWORK
            error is SocketTimeoutException || error is NoRouteToHostException ||
                "ETIMEDOUT" in text || "EHOSTUNREACH" in text -> JoinProblem.ISOLATED
            else -> JoinProblem.NO_ANSWER
        }
    }

    /** A friendly title and explanation for [p]. */
    fun advice(p: JoinProblem, target: String, mine: List<LocalAddr>): Pair<String, String> {
        val hotspot = "Easy fix: the host turns on their phone's Hotspot, the friend connects to that hotspot, " +
            "then the host opens the party again. No internet or mobile data is used."
        return when (p) {
            JoinProblem.PERMISSION -> "Allow nearby devices" to
                "Android is blocking Pawland from talking to phones on your Wi-Fi. Allow the " +
                "“Nearby devices” permission for Pawland on BOTH phones, then try again."
            JoinProblem.NO_WIFI -> "You're not on Wi-Fi" to
                "Connect to the same Wi-Fi as the host, or to the host's hotspot, then try again. Mobile data can't be used for a party."
            JoinProblem.DIFFERENT_NETWORK -> "Different networks" to
                "The host is on $target but you're on ${mine.joinToString { it.ip }}. Join the same Wi-Fi " +
                "(some routers have separate 2.4 GHz / 5 GHz / guest networks).\n\n$hotspot"
            JoinProblem.ISOLATED -> "The Wi-Fi is keeping phones apart" to
                "You're on the same network as $target but it doesn't answer. Many routers block phones from " +
                "seeing each other (guest Wi-Fi, mesh, “AP / client isolation”). Also check the host is still on the Pet party screen.\n\n$hotspot"
            JoinProblem.NOT_HOSTING -> "No party there" to
                "The phone at $target answered, but no party is open. Ask the host to tap Play with friends → Host a party and keep that screen open."
            JoinProblem.NO_ANSWER -> "Couldn't reach the host" to
                "Check the address on the host's screen and that the host is still on the Pet party screen.\n\n$hotspot"
            JoinProblem.BAD_ADDRESS -> "That address looks wrong" to
                "Type the numbers shown on the host's screen, like 192.168.1.20."
        }
    }
}
