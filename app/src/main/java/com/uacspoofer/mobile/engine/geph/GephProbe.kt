package com.uacspoofer.mobile.engine.geph

import android.content.Context
import android.os.SystemClock
import com.uacspoofer.mobile.engine.wireguard.WgProbe
import com.uacspoofer.mobile.vpn.LivePing
import java.io.File
import java.net.InetSocketAddress
import java.net.Socket
import javax.net.ssl.SNIHostName
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * «پینگ کشورها»: measures real latency through each Geph exit country, one at a time, so the
 * automatic choice can pick the fastest. Never while Geph is connected.
 *
 * Each probe runs on a COPY of the account's cache: it already holds today's connect token, and
 * the network allows about twenty of those per account per day; a fresh cache per country would
 * spend them and could leave the real connection without one.
 */
object GephProbe {
    private const val SESSION_BUDGET_MS = 45_000L
    private const val BROKER_PROBE_TIMEOUT_MS = 6_000

    /** One way the broker is reached: a CDN domain fronted onto Geph's own host. */
    data class BrokerFront(val host: String, val fa: String)

    /** The four fronts the engine races, in its own order (see GephConfig.broker). */
    val BROKER_FRONTS = listOf(
        BrokerFront("fonts.bunny.net", "Bunny CDN"),
        BrokerFront("www.cdn77.com", "CDN77"),
        BrokerFront("gcore.com", "Gcore"),
    )

    /**
     * Which broker front this network still reaches: a full TLS handshake with the front's real
     * name. No request is sent, so nothing about the account is involved — this only answers
     * "can the engine talk to its broker from here at all", which is the question a failed
     * free-account registration always comes down to.
     */
    fun probeBrokerFronts(): List<Pair<BrokerFront, Boolean>> = BROKER_FRONTS.map { front ->
        front to tlsHandshake(front.host)
    }

    /**
     * The sentence a failed free-account registration needs: which broker fronts this network
     * still reaches. The broker is the first thing registration talks to, so when some of them
     * are closed that is usually the whole reason. Null when every front answers, because then
     * the network is not what went wrong. Blocking — run it off the main thread.
     */
    fun brokerReachabilityNote(): String? {
        val fronts = probeBrokerFronts()
        val down = fronts.filter { !it.second }
        if (down.isEmpty()) return null
        val text = fronts.joinToString("، ") { (front, ok) -> if (ok) front.fa else "${front.fa} ✗" }
        return if (down.size == fronts.size) {
            "هر مسیر بروکر Geph از این شبکه بسته است ($text). ساخت حساب رایگان از همین شبکه ممکن نیست؛ شبکه را عوض کن."
        } else {
            "بعضی مسیرهای بروکر Geph بسته‌اند ($text). چند لحظه بعد دوباره امتحان کن یا شبکه را عوض کن."
        }
    }

    private fun tlsHandshake(host: String): Boolean {
        var raw: Socket? = null
        return try {
            raw = Socket().apply { connect(InetSocketAddress(host, 443), BROKER_PROBE_TIMEOUT_MS) }
            raw.soTimeout = BROKER_PROBE_TIMEOUT_MS
            val ssl = (SSLSocketFactory.getDefault() as SSLSocketFactory)
                .createSocket(raw, host, 443, true) as SSLSocket
            runCatching {
                val p = ssl.sslParameters
                p.serverNames = listOf(SNIHostName(host))
                ssl.sslParameters = p
            }
            ssl.soTimeout = BROKER_PROBE_TIMEOUT_MS
            ssl.startHandshake()
            ssl.close()
            true
        } catch (_: Exception) {
            false
        } finally {
            runCatching { raw?.close() }
        }
    }

    data class Result(val country: String, val ok: Boolean, val ms: Long?)

    /** The network's exit list (net_status), kept for the picker. Blocking. */
    fun refreshExits(context: Context): kotlin.Result<List<GephExit>> = runCatching {
        val status = GephEngine.withControl(context) { it.netStatus() } ?: throw IllegalStateException("no answer")
        GephStore.get(context).saveNetStatus(status)
        GephExits.parse(status)
    }

    fun measure(
        context: Context,
        countries: List<String>,
        onResult: (Result) -> Unit,
        cancelled: () -> Boolean,
    ): List<Result> {
        val app = context.applicationContext
        check(GephEngine.liveControl == null) { "Geph is connected" }
        val cred = GephAccount.credential(app) ?: throw IllegalStateException("no Geph account")
        val dir = File(GephEngine.dir(app), "probe").apply { deleteRecursively(); mkdirs() }
        val db = File(dir, "db")
        val main = GephEngine.cacheFile(app, cred)
        listOf("", "-wal", "-shm").forEach { s ->
            val src = File(main.path + s)
            if (src.exists()) runCatching { src.copyTo(File(db.path + s), overwrite = true) }
        }
        val store = GephStore.get(app)
        val out = ArrayList<Result>()
        try {
            for (code in countries) {
                if (cancelled()) break
                val r = probeOne(app, cred, code, db, dir)
                store.recordPing(code, r.ok, r.ms)
                out += r
                onResult(r)
            }
        } finally {
            dir.deleteRecursively()
        }
        return out
    }

    private fun probeOne(app: Context, cred: GephCredential, code: String, db: File, dir: File): Result {
        val socket = File(dir, "probe.sock").apply { delete() }.absolutePath
        val port = WgProbe.freePort()
        val run = GephRun(
            credential = cred,
            exit = GephExitChoice(code),
            dryRun = false,
            controlSocket = socket,
            cacheFile = db.absolutePath,
            socks5 = "127.0.0.1:$port",
            allowDirect = GephStore.get(app).snapshot().allowDirect,
        )
        val cfg = File(dir, "config.json").apply { writeText(GephConfig.build(run).toString()) }
        val proc = GephProcess.start(app, "probe", cfg, dir, onLine = {}, onExit = {})
        val c = GephControl(socket)
        return try {
            val start = SystemClock.elapsedRealtime()
            var connected = false
            while (SystemClock.elapsedRealtime() - start < SESSION_BUDGET_MS && proc.isAlive) {
                if (runCatching { c.connInfo(3_000).connected }.getOrDefault(false)) { connected = true; break }
                Thread.sleep(400)
            }
            if (!connected) return Result(code, false, null)
            // The first request through a fresh session is slower; the second is the latency.
            LivePing.measure("127.0.0.1", port, 10_000)
            val ms = LivePing.measure("127.0.0.1", port, 10_000)
            Result(code, ms != null, ms)
        } catch (_: Exception) {
            Result(code, false, null)
        } finally {
            proc.stop(c)
        }
    }
}
