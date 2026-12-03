package com.turfraiders.game

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

object Msg {
    // client -> host
    const val HELLO = 1
    const val DIR = 2
    // host -> client
    const val WELCOME = 10
    const val LOBBY = 11
    const val START = 12
    const val SNAP = 13
    const val TO_LOBBY = 14
    const val CLOSE = 15

    const val PORT = 47777
    const val SERVICE_TYPE = "_pawland._tcp."
    const val PROTOCOL_VERSION = 9

    fun frame(type: Int, body: (DataOutputStream) -> Unit = {}): ByteArray {
        val payload = ByteArrayOutputStream(256)
        DataOutputStream(payload).use(body)
        val out = ByteArrayOutputStream(payload.size() + 5)
        DataOutputStream(out).use {
            it.writeByte(type)
            it.writeInt(payload.size())
            payload.writeTo(it)
        }
        return out.toByteArray()
    }

    /** Reads one frame; returns type and a stream over its payload. */
    fun read(input: DataInputStream): Pair<Int, DataInputStream> {
        val type = input.readUnsignedByte()
        val len = input.readInt()
        if (len < 0 || len > 4_000_000) throw IllegalStateException("bad frame length $len")
        val buf = ByteArray(len)
        input.readFully(buf)
        return type to DataInputStream(buf.inputStream())
    }
}

/** Serializes the whole visible game state (full) or just the changes (delta). */
object Wire {
    fun write(e: Engine, o: DataOutputStream, full: Boolean) {
        o.writeBoolean(full)
        o.writeFloat(e.timeLeft)
        o.writeBoolean(e.over)
        o.writeByte(e.winnerId)
        o.writeFloat(e.startDelay)
        o.writeByte(e.players.size)
        for (p in e.players) {
            o.writeByte(p.id)
            o.writeUTF(p.name)
            o.writeInt(p.color)
            o.writeByte(p.char)
            o.writeBoolean(p.human)
            o.writeFloat(p.x)
            o.writeFloat(p.y)
            o.writeFloat(p.angle)
            o.writeBoolean(p.alive)
            o.writeBoolean(p.out)
            o.writeBoolean(p.trailing)
            o.writeBoolean(p.sliding)
            o.writeFloat(p.respawn)
            o.writeFloat(p.protect)
            o.writeFloat(p.zoom)
            o.writeFloat(p.bubble)
            o.writeBoolean(p.golden)
            o.writeShort(p.kills)
            o.writeInt(p.cells)
            o.writeUTF(p.lastKiller)
            o.writeByte(p.lives)
            o.writeBoolean(p.started)
            o.writeBoolean(p.reversing)
        }
        if (full) {
            o.write(e.owner)
            o.write(e.trail)
        } else {
            o.writeInt(e.dirty.size)
            for (k in 0 until e.dirty.size) {
                val i = e.dirty[k]
                o.writeInt(i)
                o.writeByte(e.owner[i].toInt())
                o.writeByte(e.trail[i].toInt())
            }
        }
        o.writeByte(e.blasts.size.coerceAtMost(255))
        for (b in e.blasts.take(255)) { o.writeFloat(b.x); o.writeFloat(b.y); o.writeFloat(b.age); o.writeFloat(b.radius) }
        o.writeByte(e.feed.size)
        for (f in e.feed) { o.writeUTF(f.text); o.writeInt(f.color); o.writeFloat(f.age); o.writeByte(f.victim) }
        o.writeByte(e.fx.size)
        for (f in e.fx) {
            o.writeInt(f.seq); o.writeByte(f.type); o.writeFloat(f.x); o.writeFloat(f.y)
            o.writeByte(f.who); o.writeInt(f.value); o.writeFloat(f.age)
        }
        o.writeByte(e.balls.size)
        for (b in e.balls) { o.writeFloat(b.x); o.writeFloat(b.y); o.writeFloat(b.age); o.writeByte(b.type) }
        o.writeByte(e.yarns.size)
        for (y in e.yarns) {
            o.writeByte(y.owner); o.writeFloat(y.x); o.writeFloat(y.y); o.writeFloat(y.angle); o.writeBoolean(y.rolling)
            val from = maxOf(0, y.n / 2 - 120) // the most recent 120 points are plenty to draw
            o.writeShort(y.n / 2 - from)
            for (k in from until y.n / 2) { o.writeFloat(y.pts[2 * k]); o.writeFloat(y.pts[2 * k + 1]) }
        }
    }

    fun read(e: Engine, i: DataInputStream) {
        val full = i.readBoolean()
        e.timeLeft = i.readFloat()
        e.over = i.readBoolean()
        e.winnerId = i.readUnsignedByte()
        e.startDelay = i.readFloat()
        val n = i.readUnsignedByte()
        val seen = HashSet<Int>()
        for (k in 0 until n) {
            val id = i.readUnsignedByte()
            seen.add(id)
            val p = e.player(id) ?: Player(id, "", 0, 0).also { e.players.add(it) }
            p.name = i.readUTF()
            p.color = i.readInt()
            p.char = i.readUnsignedByte()
            p.human = i.readBoolean()
            p.x = i.readFloat()
            p.y = i.readFloat()
            p.angle = i.readFloat()
            val wasAlive = p.alive
            p.alive = i.readBoolean()
            if (p.alive && !wasAlive) p.renderInit = false
            p.out = i.readBoolean()
            p.trailing = i.readBoolean()
            p.sliding = i.readBoolean()
            p.respawn = i.readFloat()
            p.protect = i.readFloat()
            p.zoom = i.readFloat()
            p.bubble = i.readFloat()
            p.golden = i.readBoolean()
            p.kills = i.readShort().toInt()
            p.cells = i.readInt()
            p.lastKiller = i.readUTF()
            p.lives = i.readUnsignedByte()
            p.started = i.readBoolean()
            p.reversing = i.readBoolean()
        }
        e.players.removeAll { it.id !in seen }
        if (full) {
            i.readFully(e.owner)
            i.readFully(e.trail)
            for (k in e.ownerVersion.indices) e.ownerVersion[k]++
        } else {
            val c = i.readInt()
            for (k in 0 until c) {
                val idx = i.readInt()
                val o = i.readByte()
                val old = e.owner[idx].toInt()
                if (old != o.toInt()) {
                    e.ownerVersion[old]++
                    e.ownerVersion[o.toInt()]++
                }
                e.owner[idx] = o
                e.trail[idx] = i.readByte()
            }
        }
        e.blasts.clear()
        repeat(i.readUnsignedByte()) { e.blasts.add(Blast(i.readFloat(), i.readFloat(), i.readFloat(), i.readFloat())) }
        e.feed.clear()
        repeat(i.readUnsignedByte()) { e.feed.add(Feed(i.readUTF(), i.readInt(), i.readFloat(), i.readUnsignedByte())) }
        e.fx.clear()
        repeat(i.readUnsignedByte()) {
            e.fx.add(Fx(i.readInt(), i.readUnsignedByte(), i.readFloat(), i.readFloat(), i.readUnsignedByte(), i.readInt(), i.readFloat()))
        }
        e.fxSeq = e.fx.lastOrNull()?.seq ?: e.fxSeq
        e.balls.clear()
        repeat(i.readUnsignedByte()) { e.balls.add(Ball(i.readFloat(), i.readFloat(), i.readFloat(), i.readUnsignedByte())) }
        e.yarns.clear()
        repeat(i.readUnsignedByte()) {
            val y = Yarn(i.readUnsignedByte(), i.readFloat(), i.readFloat(), i.readFloat())
            y.rolling = i.readBoolean()
            repeat(i.readUnsignedShort()) { y.add(i.readFloat(), i.readFloat()) }
            e.yarns.add(y)
        }
    }
}

data class LobbyEntry(val name: String, val color: Int, val char: Int)

private val POISON = ByteArray(0)

/** Wi-Fi LAN host: accepts players, relays their input, streams game state to them. */
class LanHost(private val ctx: Context, private val hostName: String, private val events: Events) {
    /** Party names must be unique (and never "You"): "Mochi", then "Mochi 2", ... */
    private fun uniqueName(raw: String, me: Conn): String {
        val base = raw.takeIf { it.isNotBlank() && it != "You" } ?: "Player ${me.id}"
        val taken = conns.filter { it !== me && it.hello }.map { it.name } + hostName
        if (base !in taken) return base
        var k = 2
        while ("${base.take(10)} $k" in taken) k++
        return "${base.take(10)} $k"
    }

    interface Events {
        fun onLobbyChanged()
        fun onDir(id: Int, angle: Float, boost: Boolean)
        fun onLeft(id: Int)
    }

    class Conn(val id: Int, val socket: Socket) {
        @Volatile var name = "Player"
        @Volatile var char = 0
        @Volatile var hello = false
        @Volatile var open = true
        val queue = LinkedBlockingQueue<ByteArray>()
    }

    val conns = CopyOnWriteArrayList<Conn>()
    private var server: ServerSocket? = null
    @Volatile private var closed = false
    var port = 0
        private set
    private var nsd: NsdManager? = null
    private var regListener: NsdManager.RegistrationListener? = null

    fun start(): Boolean {
        val s = try {
            ServerSocket().apply { reuseAddress = true; bind(InetSocketAddress(Msg.PORT)) }
        } catch (_: Exception) {
            try { ServerSocket(0) } catch (_: Exception) { return false }
        }
        server = s
        port = s.localPort
        thread(name = "host-accept", isDaemon = true) { acceptLoop(s) }
        registerNsd()
        return true
    }

    private fun acceptLoop(s: ServerSocket) {
        while (!closed) {
            val sock = try { s.accept() } catch (_: Exception) { break }
            try { sock.tcpNoDelay = true } catch (_: Exception) {}
            val id = (2..12).firstOrNull { cand -> conns.none { it.id == cand } }
            if (id == null) {
                thread(isDaemon = true) {
                    try {
                        sock.getOutputStream().write(Msg.frame(Msg.CLOSE) { it.writeUTF("Room is full") })
                        sock.close()
                    } catch (_: Exception) {}
                }
                continue
            }
            val c = Conn(id, sock)
            conns.add(c)
            thread(name = "host-w$id", isDaemon = true) { writerLoop(c) }
            thread(name = "host-r$id", isDaemon = true) { readerLoop(c) }
        }
    }

    private fun writerLoop(c: Conn) {
        try {
            val out = BufferedOutputStream(c.socket.getOutputStream(), 32 * 1024)
            while (true) {
                val b = c.queue.take()
                if (b === POISON) break
                out.write(b)
                if (c.queue.isEmpty()) out.flush()
            }
            out.flush()
        } catch (_: Exception) {
        }
        try { c.socket.close() } catch (_: Exception) {}
        drop(c)
    }

    private fun readerLoop(c: Conn) {
        try {
            val input = DataInputStream(BufferedInputStream(c.socket.getInputStream()))
            while (c.open) {
                val (type, body) = Msg.read(input)
                when (type) {
                    Msg.HELLO -> {
                        val ver = body.readInt()
                        c.name = uniqueName(body.readUTF().trim().take(12), c)
                        c.char = body.readUnsignedByte()
                        if (ver != Msg.PROTOCOL_VERSION) {
                            send(c, Msg.frame(Msg.CLOSE) { it.writeUTF("Different game versions: update Pawland on both phones") })
                            c.queue.offer(POISON)
                            return
                        }
                        c.hello = true
                        send(c, Msg.frame(Msg.WELCOME) { it.writeByte(c.id) })
                        events.onLobbyChanged()
                    }
                    Msg.DIR -> events.onDir(c.id, body.readFloat(), body.readBoolean())
                }
            }
        } catch (_: Exception) {
        }
        drop(c)
    }

    private fun drop(c: Conn) {
        if (!c.open) return
        c.open = false
        conns.remove(c)
        c.queue.offer(POISON)
        try { c.socket.close() } catch (_: Exception) {}
        if (!closed && c.hello) {
            events.onLeft(c.id)
            events.onLobbyChanged()
        }
    }

    fun send(c: Conn, frame: ByteArray) {
        if (!c.open) return
        if (c.queue.size > 400) { drop(c); return } // hopelessly behind
        c.queue.offer(frame)
    }

    fun broadcast(frame: ByteArray) {
        for (c in conns) if (c.hello) send(c, frame)
    }

    fun readyConns(): List<Conn> = conns.filter { it.hello && it.open }

    fun close() {
        if (closed) return
        closed = true
        val bye = Msg.frame(Msg.CLOSE) { it.writeUTF("Host ended the party") }
        for (c in conns) { c.queue.offer(bye); c.queue.offer(POISON) }
        try { server?.close() } catch (_: Exception) {}
        try { regListener?.let { nsd?.unregisterService(it) } } catch (_: Exception) {}
        regListener = null
    }

    private fun registerNsd() {
        try {
            val mgr = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
            nsd = mgr
            val info = NsdServiceInfo().apply {
                serviceName = "Pawland-$hostName"
                serviceType = Msg.SERVICE_TYPE
                port = this@LanHost.port
            }
            val l = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(info: NsdServiceInfo) {}
                override fun onRegistrationFailed(info: NsdServiceInfo, code: Int) {}
                override fun onServiceUnregistered(info: NsdServiceInfo) {}
                override fun onUnregistrationFailed(info: NsdServiceInfo, code: Int) {}
            }
            regListener = l
            mgr.registerService(info, NsdManager.PROTOCOL_DNS_SD, l)
        } catch (_: Exception) {
        }
    }
}

/** Wi-Fi LAN client: sends input, mirrors the host's game state. */
class LanClient(
    private val host: String,
    private val port: Int,
    private val name: String,
    private val char: Int,
    private val events: Events,
    private val bind: ((Socket) -> Unit)? = null,
) {
    interface Events {
        /** The connection couldn't be opened at all; [error] says why. */
        fun onFailed(error: Exception)
        fun onConnected(myId: Int)
        fun onLobby(players: List<LobbyEntry>, bots: Int, level: Int)
        fun onStart(engine: Engine)
        fun onToLobby()
        fun onClosed(reason: String)
    }

    val lock = Any()
    @Volatile var engine: Engine? = null
    @Volatile var myId = 0
    @Volatile var lastSnap = 0L
    private val queue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var closed = false
    private var socket: Socket? = null
    private val main = Handler(Looper.getMainLooper())

    fun connect() {
        thread(name = "client", isDaemon = true) {
            val s = Socket()
            try {
                bind?.invoke(s)
                s.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
                s.tcpNoDelay = true
                socket = s
            } catch (e: Exception) {
                if (!closed) {
                    closed = true
                    try { s.close() } catch (_: Exception) {}
                    main.post { events.onFailed(e) }
                }
                return@thread
            }
            thread(name = "client-w", isDaemon = true) {
                try {
                    val out = BufferedOutputStream(s.getOutputStream())
                    while (true) {
                        val b = queue.take()
                        if (b === POISON) break
                        out.write(b)
                        if (queue.isEmpty()) out.flush()
                    }
                } catch (_: Exception) {
                }
            }
            queue.offer(Msg.frame(Msg.HELLO) { it.writeInt(Msg.PROTOCOL_VERSION); it.writeUTF(name); it.writeByte(char) })
            var reason = "Lost connection to host"
            try {
                val input = DataInputStream(BufferedInputStream(s.getInputStream(), 64 * 1024))
                while (!closed) {
                    val (type, body) = Msg.read(input)
                    when (type) {
                        Msg.WELCOME -> {
                            myId = body.readUnsignedByte()
                            main.post { events.onConnected(myId) }
                        }
                        Msg.LOBBY -> {
                            val n = body.readUnsignedByte()
                            val list = (0 until n).map { LobbyEntry(body.readUTF(), body.readInt(), body.readUnsignedByte()) }
                            val bots = body.readUnsignedByte()
                            val level = body.readUnsignedByte()
                            main.post { events.onLobby(list, bots, level) }
                        }
                        Msg.START -> {
                            val e = Engine(Levels.get(body.readUnsignedByte()))
                            Wire.read(e, body)
                            lastSnap = System.nanoTime()
                            synchronized(lock) { engine = e }
                            main.post { events.onStart(e) }
                        }
                        Msg.SNAP -> {
                            val e = engine
                            if (e != null) synchronized(lock) { Wire.read(e, body); lastSnap = System.nanoTime() }
                        }
                        Msg.TO_LOBBY -> main.post { events.onToLobby() }
                        Msg.CLOSE -> {
                            reason = body.readUTF()
                            break
                        }
                    }
                }
            } catch (_: Exception) {
            }
            finish(reason)
        }
    }

    private fun finish(reason: String) {
        if (closed) return
        closed = true
        queue.offer(POISON)
        try { socket?.close() } catch (_: Exception) {}
        main.post { events.onClosed(reason) }
    }

    /** NaN angle = finger lifted. */
    fun sendAngle(a: Float, boost: Boolean) { if (!closed) queue.offer(Msg.frame(Msg.DIR) { it.writeFloat(a); it.writeBoolean(boost) }) }

    fun close() {
        closed = true
        queue.offer(POISON)
        thread(isDaemon = true) { try { socket?.close() } catch (_: Exception) {} }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 6000
    }
}

/** Finds hosts on the local network via DNS-SD (NsdManager). */
class LanDiscovery(private val ctx: Context, private val onChange: (List<Found>) -> Unit) {
    data class Found(val name: String, val host: String, val port: Int)

    private val mgr = ctx.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val main = Handler(Looper.getMainLooper())
    private val found = LinkedHashMap<String, Found>()
    private val pending = ArrayDeque<NsdServiceInfo>()
    private var resolving = false
    private var listener: NsdManager.DiscoveryListener? = null
    private var lock: WifiManager.MulticastLock? = null
    @Volatile private var stopped = false

    fun start() {
        try {
            val wifi = ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            lock = wifi.createMulticastLock("pawland").apply { setReferenceCounted(false); acquire() }
        } catch (_: Exception) {}
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(type: String) {}
            override fun onDiscoveryStopped(type: String) {}
            override fun onStartDiscoveryFailed(type: String, code: Int) {}
            override fun onStopDiscoveryFailed(type: String, code: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                main.post { pending.addLast(info); resolveNext() }
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                main.post {
                    if (found.remove(info.serviceName) != null) onChange(found.values.toList())
                }
            }
        }
        listener = l
        try { mgr.discoverServices(Msg.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l) } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    private fun resolveNext() {
        if (resolving || stopped) return
        val info = pending.removeFirstOrNull() ?: return
        resolving = true
        try {
            mgr.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(info: NsdServiceInfo, code: Int) {
                    main.post { resolving = false; resolveNext() }
                }

                override fun onServiceResolved(info: NsdServiceInfo) {
                    main.post {
                        resolving = false
                        val addr = info.host?.hostAddress
                        if (addr != null && !stopped) {
                            val display = info.serviceName.removePrefix("Pawland-").removePrefix("Heartland-")
                            found[info.serviceName] = Found(display, addr, info.port)
                            onChange(found.values.toList())
                        }
                        resolveNext()
                    }
                }
            })
        } catch (_: Exception) {
            resolving = false
        }
    }

    fun stop() {
        stopped = true
        try { listener?.let { mgr.stopServiceDiscovery(it) } } catch (_: Exception) {}
        listener = null
        try { lock?.release() } catch (_: Exception) {}
    }
}
