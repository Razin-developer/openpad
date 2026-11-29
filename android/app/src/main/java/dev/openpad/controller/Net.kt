package dev.openpad.controller

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Wire protocol, mirrors crates/openpad-protocol (docs/PROTOCOL.md). */
object Proto {
    const val PORT = 26760
    const val VERSION = 1
    const val HELLO = 1; const val WELCOME = 2; const val STATE = 3; const val RUMBLE = 4
    const val AUDIOREQ = 10; const val AUDIO = 11
    const val PING = 5; const val PONG = 6; const val BYE = 7; const val DISCOVER = 8; const val ANNOUNCE = 9

    fun packet(kind: Int, cap: Int = 32, body: ByteBuffer.() -> Unit = {}): ByteArray {
        val b = ByteBuffer.allocate(cap).order(ByteOrder.LITTLE_ENDIAN)
        b.put('O'.code.toByte()).put('P'.code.toByte()).put(VERSION.toByte()).put(kind.toByte())
        b.body()
        return b.array().copyOf(b.position())
    }

    fun ByteBuffer.str(s: String) {
        val bytes = s.toByteArray().let { if (it.size > 32) it.copyOf(32) else it }
        put(bytes.size.toByte()); put(bytes)
    }

    fun ByteBuffer.readStr(): String {
        val n = get().toInt() and 0xFF
        val a = ByteArray(n); get(a); return String(a)
    }
}

/** Complete controller state; buttons use the XInput bit layout. */
data class PadState(
    val buttons: Int = 0, val lt: Int = 0, val rt: Int = 0,
    val lx: Int = 0, val ly: Int = 0, val rx: Int = 0, val ry: Int = 0,
)

object Btn {
    const val UP = 0x1; const val DOWN = 0x2; const val LEFT = 0x4; const val RIGHT = 0x8
    const val START = 0x10; const val BACK = 0x20; const val L3 = 0x40; const val R3 = 0x80
    const val LB = 0x100; const val RB = 0x200; const val GUIDE = 0x400
    const val A = 0x1000; const val B = 0x2000; const val X = 0x4000; const val Y = 0x8000
}

sealed interface Conn {
    data object Idle : Conn
    data object Connecting : Conn
    data class Up(val slot: Int, val server: String, val rttMs: Int, val stale: Boolean) : Conn
    data class Failed(val reason: String) : Conn
}

class Found(val name: String, val host: String, val port: Int, val players: Int, val max: Int, val pin: Boolean)

/** Wi-Fi network even if it has no internet, so Android does not route our packets over mobile data. */
fun bindToWifi(ctx: Context, s: DatagramSocket) {
    val cm = ctx.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        ?.let { runCatching { it.bindSocket(s) } }
}

class PadClient(private val ctx: Context, private val clientId: Int, private val playerName: String) {
    private val _conn = MutableStateFlow<Conn>(Conn.Idle)
    val conn: StateFlow<Conn> = _conn

    /** Called on the receive thread with (large, small) motor strength 0..255. */
    @Volatile var onRumble: (Int, Int) -> Unit = { _, _ -> }
    /** 48 kHz s16 stereo PCM from the PC. */
    @Volatile var onAudio: (ByteArray) -> Unit = { }
    /** 0 = Xbox 360, 1 = DualShock 4. Read when connecting. */
    @Volatile var padType = 0
    @Volatile var wantAudio = false

    private var sock: DatagramSocket? = null
    private val lock = Object()
    @Volatile private var state = PadState()
    @Volatile private var session = 0
    @Volatile private var running = false
    @Volatile private var lastRx = 0L
    @Volatile private var rtt = 0
    @Volatile private var slot = 0
    @Volatile private var server = ""
    private var seq = 0

    fun connect(host: String, port: Int, pin: Int) {
        close()
        _conn.value = Conn.Connecting
        // Socket setup (DNS for host names, binding to Wi-Fi) must stay off the UI thread.
        Thread({
            val s = try {
                DatagramSocket().also { bindToWifi(ctx, it); it.soTimeout = 200; runCatching { it.trafficClass = 0x10 }; it.connect(InetSocketAddress(host, port)) }
            } catch (e: Exception) { _conn.value = Conn.Failed("Can't reach $host (${e.javaClass.simpleName}: ${e.message})"); return@Thread }
            sock = s; running = true; session = 0; seq = 0; rtt = 0
            lastRx = now()
            val started = now()
            Thread({ recvLoop(s) }, "openpad-rx").start()
            sendLoop(s, pin, started)
        }, "openpad-tx").start()
    }

    fun update(s: PadState) { state = s; synchronized(lock) { lock.notify() } }

    fun close() {
        val s = sock ?: return
        if (session != 0) runCatching { s.send(pk(Proto.packet(Proto.BYE, 12) { putInt(session) })) }
        running = false; sock = null; session = 0
        synchronized(lock) { lock.notify() }
        runCatching { s.close() }
        _conn.value = Conn.Idle
    }

    private fun now() = System.nanoTime() / 1_000_000
    private fun pk(b: ByteArray) = DatagramPacket(b, b.size)

    private fun hello(pin: Int) = Proto.packet(Proto.HELLO, 64) {
        putInt(clientId); putInt(pin); with(Proto) { str(playerName) }; put(padType.toByte())
    }

    private fun sendLoop(s: DatagramSocket, pin: Int, started: Long) {
        var lastPing = 0L; var lastHello = 0L
        while (running) {
            synchronized(lock) { lock.wait(16) }
            if (!running) break
            val t = now()
            try {
                if (session == 0) {
                    if (t - started > 5000) { _conn.value = Conn.Failed("No answer. Is the server running and UDP ${Proto.PORT} allowed in the firewall?"); running = false; break }
                    if (t - lastHello > 400) { lastHello = t; s.send(pk(hello(pin))) }
                    continue
                }
                val st = state
                s.send(pk(Proto.packet(Proto.STATE, 32) {
                    putInt(session); putShort((++seq).toShort()); putShort(st.buttons.toShort())
                    put(st.lt.toByte()); put(st.rt.toByte())
                    putShort(st.lx.toShort()); putShort(st.ly.toShort()); putShort(st.rx.toShort()); putShort(st.ry.toShort())
                }))
                if (t - lastPing > 500) {
                    lastPing = t
                    s.send(pk(Proto.packet(Proto.AUDIOREQ, 12) { putInt(session); put(if (wantAudio) 1 else 0) }))
                    s.send(pk(Proto.packet(Proto.PING, 16) { putInt(session); putInt(t.toInt()); putShort(rtt.toShort()) }))
                }
                val stale = t - lastRx > 2500
                if (stale && t - lastHello > 1000) { lastHello = t; s.send(pk(hello(pin))) } // rejoin: same client id keeps the slot
                _conn.value = Conn.Up(slot, server, rtt, stale)
            } catch (_: Exception) { /* transient network error: keep trying */ }
        }
    }

    private fun recvLoop(s: DatagramSocket) {
        val buf = ByteArray(1100)
        while (running) {
            val p = DatagramPacket(buf, buf.size)
            try { s.receive(p) } catch (_: java.net.SocketTimeoutException) { continue } catch (_: Exception) { if (running) continue else break }
            val b = ByteBuffer.wrap(buf, 0, p.length).order(ByteOrder.LITTLE_ENDIAN)
            if (p.length < 4 || b.get(0) != 'O'.code.toByte() || b.get(1) != 'P'.code.toByte()) continue
            b.position(4)
            lastRx = now()
            when (buf[3].toInt()) {
                Proto.WELCOME -> {
                    val status = b.get().toInt(); val sl = b.get().toInt(); val sess = b.int
                    server = with(Proto) { b.readStr() }
                    if (status == 0) { slot = sl; session = sess }
                    else { running = false; _conn.value = Conn.Failed(when (status) { 1 -> "Wrong PIN"; 2 -> "Server is full"; 3 -> "App/server version mismatch"; else -> "Virtual pad failed. Is ViGEmBus installed?" }) }
                }
                Proto.PONG -> rtt = (now().toInt() - b.int).coerceIn(0, 999)
                Proto.AUDIO -> onAudio(buf.copyOfRange(6, p.length))
                Proto.RUMBLE -> onRumble(b.get().toInt() and 0xFF, b.get().toInt() and 0xFF)
            }
        }
    }
}

/** Broadcasts a Discover and collects Announce replies for [ms]. */
fun discover(ctx: Context, ms: Int = 1500): List<Found> {
    val out = LinkedHashMap<String, Found>()
    try {
        val dhcp = (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager).dhcpInfo
        val bcast = (dhcp.ipAddress and dhcp.netmask) or dhcp.netmask.inv()
        val bytes = ByteArray(4) { (bcast shr (8 * it) and 0xFF).toByte() }
        DatagramSocket().use { s ->
            bindToWifi(ctx, s)
            s.broadcast = true; s.soTimeout = 150
            val msg = Proto.packet(Proto.DISCOVER, 8)
            val end = System.currentTimeMillis() + ms
            var nextSend = 0L
            val buf = ByteArray(128)
            while (System.currentTimeMillis() < end) {
                if (System.currentTimeMillis() >= nextSend) {
                    nextSend = System.currentTimeMillis() + 500
                    runCatching { s.send(DatagramPacket(msg, msg.size, InetAddress.getByAddress(bytes), Proto.PORT)) }
                    runCatching { s.send(DatagramPacket(msg, msg.size, InetAddress.getByName("255.255.255.255"), Proto.PORT)) }
                }
                val p = DatagramPacket(buf, buf.size)
                try { s.receive(p) } catch (_: Exception) { continue }
                val b = ByteBuffer.wrap(buf, 0, p.length).order(ByteOrder.LITTLE_ENDIAN)
                if (p.length < 10 || buf[0] != 'O'.code.toByte() || buf[3].toInt() != Proto.ANNOUNCE) continue
                b.position(4)
                val port = b.short.toInt() and 0xFFFF; val pl = b.get().toInt(); val mx = b.get().toInt(); val pin = b.get().toInt() != 0
                val host = p.address.hostAddress ?: continue
                out[host] = Found(with(Proto) { b.readStr() }, host, port, pl, mx, pin)
            }
        }
    } catch (_: Exception) { }
    return out.values.toList()
}
