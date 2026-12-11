package com.uacspoofer.mobile.engine.foxy

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketAddress
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * How MooshVpn reaches Mozilla's account and VPN control servers (accounts.firefox.com,
 * api/oauth.accounts.firefox.com, vpn.mozilla.org, the server list) when the plain TLS handshake
 * is reset by the filter.
 *
 * A small loopback HTTP CONNECT relay re-sends the first TLS ClientHello of every connection
 * either split into several TLS records (RECORD) or split across TCP segments with a short pause
 * (TCP), the same two tricks the tunnel's anti-filter uses, so the SNI is never in one packet.
 * The sign-in WebView (ProxyController) and the control-plane OkHttp client use the relay only
 * when a direct handshake failed and a split one worked; otherwise everything stays direct.
 */
object MozillaReach {
    enum class Mode(val id: String, val fa: String) {
        DIRECT("direct", "مستقیم"),
        RECORD("record", "تکه‌کردن رکورد TLS"),
        TCP("tcp", "تکه‌کردن TCP"),
    }

    private const val TAG = "MozillaReach"
    private const val PROBE_HOST = "accounts.firefox.com"
    private const val PROBE_TIMEOUT_MS = 7_000
    private const val DECISION_TTL_MS = 10 * 60_000L

    private val mutableMode = MutableStateFlow(Mode.DIRECT)
    val mode: StateFlow<Mode> = mutableMode.asStateFlow()
    private val mutex = Mutex()
    @Volatile private var decidedAt = 0L
    @Volatile private var relay: SplitRelay? = null

    /** Loopback port of the relay while it is in use, else null. */
    fun relayPort(): Int? = relay?.takeIf { mode.value != Mode.DIRECT }?.port

    /** For OkHttp: the relay while in use, otherwise direct. */
    val proxySelector: ProxySelector = object : ProxySelector() {
        override fun select(uri: URI?): List<Proxy> {
            val port = relayPort() ?: return listOf(Proxy.NO_PROXY)
            return listOf(Proxy(Proxy.Type.HTTP, InetSocketAddress(InetAddress.getLoopbackAddress(), port)))
        }

        override fun connectFailed(uri: URI?, sa: SocketAddress?, ioe: java.io.IOException?) {
            // The relay is local; a failure here means it died. Re-decide on the next prepare().
            decidedAt = 0L
        }
    }

    /** Call after a request through the current mode failed at the network level. */
    fun invalidate() { decidedAt = 0L }

    /**
     * Decides (at most every 10 minutes) whether Mozilla is reachable directly, or only with a
     * split ClientHello. Blocking network work runs on IO. Never throws.
     */
    suspend fun prepare(force: Boolean = false): Mode = withContext(Dispatchers.IO) {
        mutex.withLock {
            val now = System.currentTimeMillis()
            if (!force && decidedAt > 0 && now - decidedAt < DECISION_TTL_MS) return@withLock mode.value
            val chosen = runCatching { decide() }.getOrElse {
                AppLogger.w(TAG, "decision failed: ${it.javaClass.simpleName}")
                Mode.DIRECT
            }
            mutableMode.value = chosen
            decidedAt = System.currentTimeMillis()
            chosen
        }
    }

    private fun decide(): Mode {
        val direct = probe(null)
        AppLogger.i(TAG, "direct TLS to $PROBE_HOST: ${direct ?: "ok"}")
        if (direct == null) return Mode.DIRECT
        val r = relay ?: SplitRelay().also { it.start(); relay = it }
        for (m in listOf(Mode.RECORD, Mode.TCP)) {
            r.mode = m
            val err = probe(r.port)
            AppLogger.i(TAG, "split ${m.id} TLS to $PROBE_HOST: ${err ?: "ok"}")
            if (err == null) return m
        }
        AppLogger.w(TAG, "Mozilla unreachable directly and with split ClientHello; staying direct")
        return Mode.DIRECT
    }

    /** Null when a TLS handshake with the probe host completed, else a short reason. */
    private fun probe(relayPort: Int?): String? {
        var raw: Socket? = null
        return try {
            raw = Socket()
            if (relayPort == null) {
                raw.connect(InetSocketAddress(PROBE_HOST, 443), PROBE_TIMEOUT_MS)
            } else {
                raw.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), relayPort), PROBE_TIMEOUT_MS)
                raw.soTimeout = PROBE_TIMEOUT_MS
                raw.getOutputStream().write("CONNECT $PROBE_HOST:443 HTTP/1.1\r\nHost: $PROBE_HOST:443\r\n\r\n".toByteArray())
                val head = SplitRelay.readHead(raw.getInputStream()) ?: return "relay closed"
                if (!head.startsWith("HTTP/1.1 200")) return "relay: ${head.lineSequence().first()}"
            }
            raw.soTimeout = PROBE_TIMEOUT_MS
            val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(raw, PROBE_HOST, 443, true) as SSLSocket
            runCatching {
                val p = ssl.sslParameters
                p.serverNames = listOf(SNIHostName(PROBE_HOST))
                ssl.sslParameters = p
            }
            ssl.soTimeout = PROBE_TIMEOUT_MS
            ssl.startHandshake()
            ssl.close()
            null
        } catch (e: Exception) {
            "${e.javaClass.simpleName}: ${e.message.orEmpty().take(60)}"
        } finally {
            runCatching { raw?.close() }
        }
    }
}

/**
 * Loopback HTTP CONNECT relay that re-sends the first TLS record of each connection split
 * ([ClientHelloSplit]). Ports 443 and 80 only; listens on 127.0.0.1.
 */
internal class SplitRelay {
    @Volatile var mode: MozillaReach.Mode = MozillaReach.Mode.RECORD
    private var server: ServerSocket? = null
    val port: Int get() = server?.localPort ?: 0
    private val count = AtomicInteger()

    fun start() {
        val s = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        server = s
        Thread({
            while (!s.isClosed) {
                val c = runCatching { s.accept() }.getOrNull() ?: continue
                Thread({ serve(c) }, "moz-relay-${count.incrementAndGet()}").apply { isDaemon = true }.start()
            }
        }, "moz-relay-accept").apply { isDaemon = true }.start()
        AppLogger.i("MozillaReach", "relay listening on loopback")
    }

    private fun serve(client: Socket) {
        var upstream: Socket? = null
        try {
            client.soTimeout = 15_000
            val head = readHead(client.getInputStream()) ?: return
            val target = ClientHelloSplit.parseConnect(head)
            if (target == null || target.second !in setOf(443, 80)) {
                client.getOutputStream().write("HTTP/1.1 403 Forbidden\r\n\r\n".toByteArray())
                return
            }
            upstream = Socket().apply {
                tcpNoDelay = true
                connect(InetSocketAddress(target.first, target.second), 10_000)
            }
            client.getOutputStream().apply { write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray()); flush() }
            client.soTimeout = 0
            val cin = client.getInputStream()
            val uout = upstream.getOutputStream()
            val first = ClientHelloSplit.readRecord(cin) ?: return
            val m = mode
            if (m == MozillaReach.Mode.TCP) {
                val parts = ClientHelloSplit.tcpPieces(first)
                parts.forEachIndexed { i, part ->
                    uout.write(part); uout.flush()
                    if (i < parts.lastIndex) Thread.sleep(40)
                }
            } else {
                ClientHelloSplit.recordPieces(first).forEach { uout.write(it); uout.flush() }
            }
            val up = upstream
            val t = Thread({ pump(up.getInputStream(), client.getOutputStream()); runCatching { client.shutdownOutput() } }, "moz-relay-down")
            t.isDaemon = true
            t.start()
            pump(cin, uout)
            runCatching { up.shutdownOutput() }
            t.join(120_000)
        } catch (_: Exception) {
        } finally {
            runCatching { upstream?.close() }
            runCatching { client.close() }
        }
    }

    private fun pump(input: InputStream, output: OutputStream) {
        val buf = ByteArray(16 * 1024)
        runCatching {
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                output.write(buf, 0, n)
                output.flush()
            }
        }
    }

    companion object {
        /** Reads an HTTP head up to the blank line (max 8 KB). */
        fun readHead(input: InputStream): String? {
            val out = ByteArrayOutputStream()
            var last4 = 0
            while (out.size() < 8192) {
                val b = input.read()
                if (b < 0) return null
                out.write(b)
                last4 = (last4 shl 8) or b
                if (last4 == 0x0D0A0D0A) return out.toString("ISO-8859-1")
            }
            return null
        }
    }
}

/** Pure ClientHello splitting (JVM-tested). */
internal object ClientHelloSplit {
    /** "CONNECT host:port HTTP/1.1" → host to port. */
    fun parseConnect(head: String): Pair<String, Int>? {
        val line = head.lineSequence().firstOrNull()?.trim() ?: return null
        val parts = line.split(' ')
        if (parts.size < 2 || !parts[0].equals("CONNECT", ignoreCase = true)) return null
        val hp = parts[1]
        val idx = hp.lastIndexOf(':')
        if (idx <= 0) return null
        val host = hp.substring(0, idx).trim('[', ']')
        val port = hp.substring(idx + 1).toIntOrNull() ?: return null
        if (host.isEmpty() || port !in 1..65535) return null
        return host to port
    }

    /**
     * Reads one whole TLS record when the stream starts with one (type 22, version 3.x),
     * otherwise whatever the first read returns. Null at end of stream.
     */
    fun readRecord(input: InputStream): ByteArray? {
        val header = ByteArray(5)
        var got = 0
        while (got < 5) {
            val n = input.read(header, got, 5 - got)
            if (n < 0) return if (got == 0) null else header.copyOf(got)
            got += n
        }
        if (header[0].toInt() != 0x16 || header[1].toInt() != 0x03) return header
        val len = ((header[3].toInt() and 0xFF) shl 8) or (header[4].toInt() and 0xFF)
        val out = ByteArray(5 + len)
        System.arraycopy(header, 0, out, 0, 5)
        var off = 5
        while (off < out.size) {
            val n = input.read(out, off, out.size - off)
            if (n < 0) return out.copyOf(off)
            off += n
        }
        return out
    }

    /** Offset (in the record payload) and length of the SNI host name, or null. */
    fun sniRange(record: ByteArray): Pair<Int, Int>? = runCatching {
        if (record.size < 5 || record[0].toInt() != 0x16) return null
        val p = record.copyOfRange(5, record.size)
        fun u8(i: Int) = p[i].toInt() and 0xFF
        fun u16(i: Int) = (u8(i) shl 8) or u8(i + 1)
        if (u8(0) != 1) return null // ClientHello
        var i = 4 + 2 + 32
        i += 1 + u8(i) // session id
        i += 2 + u16(i) // cipher suites
        i += 1 + u8(i) // compression
        val extEnd = i + 2 + u16(i)
        i += 2
        while (i + 4 <= extEnd && i + 4 <= p.size) {
            val type = u16(i)
            val len = u16(i + 2)
            if (type == 0) {
                // list length (2), name type (1), name length (2), name
                val nameLen = u16(i + 4 + 3)
                return (i + 4 + 5) to nameLen
            }
            i += 4 + len
        }
        null
    }.getOrNull()

    /** Where to cut the payload: the middle of the SNI, else after 2 bytes. */
    private fun cutPoint(record: ByteArray): Int {
        val payload = record.size - 5
        val sni = sniRange(record)
        val cut = if (sni != null) sni.first + sni.second / 2 else 2
        return cut.coerceIn(1, (payload - 1).coerceAtLeast(1))
    }

    /** The same ClientHello as two valid TLS records, cut inside the SNI. */
    fun recordPieces(record: ByteArray): List<ByteArray> {
        if (record.size < 7 || record[0].toInt() != 0x16) return listOf(record)
        val payload = record.copyOfRange(5, record.size)
        val cut = cutPoint(record)
        fun rec(body: ByteArray) = ByteArray(5 + body.size).also {
            it[0] = record[0]; it[1] = record[1]; it[2] = record[2]
            it[3] = ((body.size ushr 8) and 0xFF).toByte(); it[4] = (body.size and 0xFF).toByte()
            System.arraycopy(body, 0, it, 5, body.size)
        }
        return listOf(rec(payload.copyOfRange(0, cut)), rec(payload.copyOfRange(cut, payload.size)))
    }

    /** The unchanged bytes in two TCP writes, cut inside the SNI. */
    fun tcpPieces(record: ByteArray): List<ByteArray> {
        if (record.size < 7 || record[0].toInt() != 0x16) return listOf(record)
        val cut = 5 + cutPoint(record)
        return listOf(record.copyOfRange(0, cut), record.copyOfRange(cut, record.size))
    }
}
