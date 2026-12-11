package com.uacspoofer.mobile.engine.wireguard

import android.content.Context
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.core.ConnectionStateStore
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import com.uacspoofer.mobile.vpn.LivePing
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Windscribe with the user's own account, signed in natively: username + password (+ 2FA code,
 * + a text captcha when Windscribe asks for one) go straight to Windscribe's API, the way the
 * official app does it ([WsApi]). Only the session token is kept, encrypted with a Keystore key;
 * the password is never stored or logged.
 *
 * After sign-in: free locations from the server list, one WireGuard key made on the phone and
 * registered with `WgConfigs/init`, and one tunnel per location for the existing WireGuard
 * engine (the same path Proton and imported configs use).
 */
object Windscribe {
    const val SIGN_UP_URL = "https://windscribe.com/signup"

    /** Windscribe names its files `Windscribe-<City>-<Server>.conf`; the server name holds the city. */
    fun nameFromFile(fileName: String?): String? =
        fileName?.substringAfterLast('/')?.removeSuffix(".conf")?.removePrefix("Windscribe-")?.replace('-', ' ')
            ?.trim()?.takeIf { it.isNotBlank() }?.take(60)

    // ── account (encrypted on the device) ───────────────────────────────────────────────────

    data class Account(
        val token: String,
        val username: String,
        val deviceId: String,
        val wgPrivateKey: String = "",
        val trafficUsed: Long = 0,
        val trafficMax: Long = 0,
        val premium: Boolean = false,
        val route: String = "",
    ) {
        val usage: String get() = WsApi.usageText(trafficUsed, trafficMax)
        override fun toString(): String = "Account($username)"
    }

    private fun file(context: Context) = SecretFile(context, "windscribe-account.bin", "simorgh_windscribe_v1")

    fun account(context: Context): Account? = runCatching {
        val o = JSONObject(file(context).read() ?: return null)
        Account(
            token = o.getString("t"), username = o.optString("u"), deviceId = o.optString("d"),
            wgPrivateKey = o.optString("k"), trafficUsed = o.optLong("tu"), trafficMax = o.optLong("tm"),
            premium = o.optBoolean("p"), route = o.optString("r"),
        ).takeIf { it.token.isNotEmpty() }
    }.getOrNull()

    private fun save(context: Context, a: Account) = file(context).write(
        JSONObject().put("t", a.token).put("u", a.username).put("d", a.deviceId).put("k", a.wgPrivateKey)
            .put("tu", a.trafficUsed).put("tm", a.trafficMax).put("p", a.premium).put("r", a.route).toString(),
    )

    private fun deviceId(context: Context): String =
        account(context)?.deviceId?.takeIf { it.isNotEmpty() } ?: UUID.randomUUID().toString()

    // ── sign-in ─────────────────────────────────────────────────────────────────────────────

    sealed class LoginResult {
        data class Ok(val account: Account) : LoginResult()
        /** Windscribe wants a text captcha: show [art], send the answer with [token]. */
        data class Captcha(val art: String, val token: String, val error: String? = null) : LoginResult()
        data class Need2fa(val message: String) : LoginResult()
        data class Failed(val message: String) : LoginResult()
    }

    /** Step 1: ask for a login token (and maybe a captcha). Step 2 is [login] with that token. */
    suspend fun begin(context: Context, username: String, password: String, code2fa: String): LoginResult = io(context) { c ->
        if (username.isBlank() || password.isEmpty()) return@io LoginResult.Failed("نام کاربری و رمز را وارد کنید.")
        log("sign-in step 1: AuthToken/login")
        val token = when (val a = c.call(WsApi.authToken(username))) {
            is WsApi.Answer.Data -> (a.data as? JSONObject)?.let(WsApi::parseAuthToken)
            is WsApi.Answer.Error -> {
                log("auth token refused (${a.code})")
                if (a.code == WsApi.ERR_RATE_LIMITED || a.code == WsApi.ERR_TOO_MANY_FAILURES) return@io LoginResult.Failed(WsApi.errorFa(a.code, a.message))
                null // older accounts/servers: sign in without a token
            }
        }
        log("sign-in step 1 result: token=${token != null} captcha=${when { token?.asciiCaptcha != null -> "text"; token?.puzzleCaptcha == true -> "puzzle"; else -> "none" }}")
        when {
            token?.asciiCaptcha != null -> LoginResult.Captcha(token.asciiCaptcha, token.token)
            token?.puzzleCaptcha == true -> LoginResult.Failed("Windscribe کپچای تصویری خواست که این برنامه پشتیبانی نمی‌کند؛ چند دقیقه بعد دوباره امتحان کنید.")
            else -> loginWith(context, c, username, password, code2fa, token?.token.orEmpty(), "")
        }
    }

    suspend fun login(context: Context, username: String, password: String, code2fa: String, captchaToken: String, captchaAnswer: String): LoginResult =
        io(context) { c -> loginWith(context, c, username, password, code2fa, captchaToken, captchaAnswer) }

    private fun loginWith(
        context: Context, c: WsClient, username: String, password: String, code2fa: String, token: String, answer: String,
    ): LoginResult = when (val a = c.call(WsApi.login(username, password, code2fa, token, answer).also {
        log("sign-in step 2: Session (captcha=${answer.isNotEmpty()}, 2fa=${code2fa.isNotBlank()})")
    })) {
        is WsApi.Answer.Error -> {
            log("sign-in refused (${a.code})")
            when (a.code) {
                WsApi.ERR_2FA_REQUIRED, WsApi.ERR_2FA_INVALID -> LoginResult.Need2fa(WsApi.errorFa(a.code, a.message))
                WsApi.ERR_BAD_CAPTCHA -> LoginResult.Failed(WsApi.errorFa(a.code, a.message))
                else -> LoginResult.Failed(WsApi.errorFa(a.code, a.message))
            }
        }
        is WsApi.Answer.Data -> {
            val s = WsApi.parseSession(a.data as? JSONObject ?: throw IOException("Session: no data"))
            if (s.authHash.isEmpty()) LoginResult.Failed("Windscribe پاسخ ناقص داد؛ دوباره امتحان کنید.")
            else {
                val acc = Account(
                    token = s.authHash, username = s.username.ifBlank { username.trim() }, deviceId = deviceId(context),
                    trafficUsed = s.trafficUsed, trafficMax = s.trafficMax, premium = s.premium,
                )
                save(context, acc)
                log("signed in")
                LoginResult.Ok(acc)
            }
        }
    }

    // ── session, locations, WireGuard ───────────────────────────────────────────────────────

    sealed class SyncResult {
        data class Ok(val account: Account, val count: Int) : SyncResult()
        object SignedOut : SyncResult()
        data class Failed(val message: String) : SyncResult()
    }

    /** Refreshes usage only (cheap; on page open). */
    suspend fun refresh(context: Context): SyncResult = io(context) { c ->
        val acc = account(context) ?: return@io SyncResult.SignedOut
        when (val a = c.call(WsApi.session(acc.token))) {
            is WsApi.Answer.Error -> if (a.code == WsApi.ERR_SESSION_INVALID) { forget(context); SyncResult.SignedOut } else SyncResult.Failed(WsApi.errorFa(a.code, a.message))
            is WsApi.Answer.Data -> {
                val s = WsApi.parseSession(a.data as JSONObject)
                val next = acc.copy(trafficUsed = s.trafficUsed, trafficMax = s.trafficMax, premium = s.premium)
                save(context, next)
                SyncResult.Ok(next, existing(context).size)
            }
        }
    }

    /** Server list → WireGuard key (init) → one tunnel per free location. */
    suspend fun sync(context: Context): SyncResult = io(context) { c ->
        var acc = account(context) ?: return@io SyncResult.SignedOut
        val session = when (val a = c.call(WsApi.session(acc.token))) {
            is WsApi.Answer.Error -> return@io if (a.code == WsApi.ERR_SESSION_INVALID) { forget(context); SyncResult.SignedOut }
            else SyncResult.Failed(WsApi.errorFa(a.code, a.message))
            is WsApi.Answer.Data -> WsApi.parseSession(a.data as JSONObject)
        }
        if (session.status != 0 && session.status != 1) return@io SyncResult.Failed("حجم ماهانه‌ی Windscribe تمام شده یا حساب غیرفعال است.")
        acc = acc.copy(trafficUsed = session.trafficUsed, trafficMax = session.trafficMax, premium = session.premium)
        val listBody = c.callRaw(WsApi.serverList(acc.premium, session.locHash)) { code, body ->
            body.takeIf { code in 200..299 && it.trimStart().startsWith("{") && it.contains("\"data\"") }
        }
        val locations = WsApi.parseServerList(listBody, acc.premium)
        if (locations.isEmpty()) return@io SyncResult.Failed("Windscribe مکان رایگانی برنگرداند.")
        log("${locations.size} locations")

        val priv = acc.wgPrivateKey.takeIf { WgKeys.isKey(it) } ?: WgKeys.generate().privateKey
        val pub = WgKeys.publicKey(priv)
        val init = wgInit(c, acc, pub) ?: return@io SyncResult.Failed(lastWgError ?: "ساخت کلید WireGuard ناموفق بود.")
        acc = acc.copy(wgPrivateKey = priv)
        save(context, acc)

        val now = System.currentTimeMillis()
        val derived = init.hashedCidr.firstOrNull()?.let { cidr -> runCatching { WsApi.deriveAddress(pub, cidr) }.getOrNull() }
        val tunnels = locations.mapNotNull { loc ->
            runCatching {
                val (address, dns) = if (derived != null) derived to WsApi.DEFAULT_DNS else {
                    val node = loc.best ?: return@runCatching null
                    when (val a = c.call(WsApi.wgConnect(acc.token, pub, node.hostname, acc.deviceId))) {
                        is WsApi.Answer.Data -> WsApi.parseWgConnect(a.data as JSONObject).let { it.address to it.dns }
                        is WsApi.Answer.Error -> throw IOException("connect ${a.code}")
                    }
                }
                WsApi.buildTunnel(loc, priv, init, address, dns, now)
            }.getOrNull()
        }
        if (tunnels.isEmpty()) return@io SyncResult.Failed("Windscribe کانفیگ WireGuard نداد؛ دوباره امتحان کنید.")
        WgTunnelStore.get(context).replaceIdPrefix(WsApi.TUNNEL_PREFIX, tunnels)
        SyncResult.Ok(acc, tunnels.size)
    }

    @Volatile private var lastWgError: String? = null

    private fun wgInit(c: WsClient, acc: Account, pub: String): WsApi.WgInit? {
        lastWgError = null
        var force = false
        repeat(3) {
            when (val a = c.call(WsApi.wgInit(acc.token, pub, acc.deviceId, force))) {
                is WsApi.Answer.Data -> return WsApi.parseWgInit(a.data as JSONObject)
                is WsApi.Answer.Error -> {
                    log("wg init refused (${a.code})")
                    lastWgError = WsApi.errorFa(a.code, a.message)
                    when (a.code) {
                        WsApi.ERR_WG_KEY_LIMIT -> force = true // replace the oldest key, as the official app offers
                        WsApi.ERR_WG_PSK -> Unit
                        else -> return null
                    }
                }
            }
        }
        return null
    }

    /** Sign out: tell Windscribe (best effort), forget the token and key, drop the account's tunnels. */
    suspend fun signOut(context: Context) {
        val acc = account(context)
        if (acc != null) runCatching { io(context) { c -> c.call(WsApi.logout(acc.token)) } }
        forget(context)
    }

    private fun forget(context: Context) {
        runCatching { file(context).delete() }
        runCatching { WgTunnelStore.get(context).replaceIdPrefix(WsApi.TUNNEL_PREFIX, emptyList()) }
    }

    private fun existing(context: Context) =
        WgTunnelStore.get(context).snapshot().tunnels.filter { it.id.startsWith(WsApi.TUNNEL_PREFIX) }

    // ── transport ───────────────────────────────────────────────────────────────────────────

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(10, TimeUnit.SECONDS)
            .followRedirects(false)
            .retryOnConnectionFailure(false)
            .build()
    }

    private fun transport(proxy: Proxy): WsClient.Transport {
        val client = if (proxy == Proxy.NO_PROXY) http else http.newBuilder().proxy(proxy).build()
        // Domain fronting needs the real API host in the Host header. OkHttp's HTTP/2 codec drops a
        // custom Host and sends the URL's host as :authority, so fronted calls use HTTP/1.1.
        val h1 = client.newBuilder().protocols(listOf(okhttp3.Protocol.HTTP_1_1)).build()
        return WsClient.Transport { h, accept ->
            val b = Request.Builder().url(h.url).header("User-Agent", WsApi.USER_AGENT)
            h.hostHeader?.let { b.header("Host", it) }
            h.bearer?.let { b.header("Authorization", "Bearer $it") }
            accept?.let { b.header("Accept", it) }
            val form = "application/x-www-form-urlencoded".toMediaType()
            when (h.method) {
                "POST" -> b.post(h.body.orEmpty().toRequestBody(form))
                "PUT" -> b.put(h.body.orEmpty().toRequestBody(form))
                "DELETE" -> b.delete()
                else -> b.get()
            }
            (if (h.hostHeader != null) h1 else client).newCall(b.build()).execute().use { r -> r.code to (r.body?.string().orEmpty().take(4 * 1024 * 1024)) }
        }
    }

    /**
     * Runs [block] with a client: directly first (MooshVpn is outside its own tunnel); when every
     * route failed and a tunnel is up, once more through the tunnel's local SOCKS.
     */
    private suspend fun <T> io(context: Context, block: (WsClient) -> T): T = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val saved = account(app)?.route?.takeIf { it.isNotEmpty() }
        fun client(proxy: Proxy) = WsClient(transport(proxy), preferred = saved, onWorking = { id ->
            log("API route: ${id.substringBefore(':')}")
            account(app)?.let { a -> runCatching { save(app, a.copy(route = id)) } }
        }, onAttempt = { line -> log(line) })
        try {
            block(client(Proxy.NO_PROXY))
        } catch (e: WsUnreachable) {
            log("all direct routes failed: ${e.message.orEmpty().take(120)}")
            if (ConnectionStateStore.state.value != ConnectionState.CONNECTED) throw e
            log("direct failed; retrying through the tunnel")
            val (h, p) = LivePing.socksEndpoint(app)
            block(client(Proxy(Proxy.Type.SOCKS, InetSocketAddress.createUnresolved(h, p))))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            log("failed: ${e.javaClass.simpleName} ${e.message.orEmpty().take(120)}")
            throw e
        }
    }

    /** Persian message for anything thrown by the calls above. */
    fun messageFor(e: Throwable): String = when (e) {
        is WsUnreachable -> WsApi.UNREACHABLE_FA
        is java.net.SocketTimeoutException, is java.io.InterruptedIOException -> "زمان پاسخ Windscribe تمام شد؛ شبکه کند است یا مسدود. دوباره امتحان کنید."
        is java.net.UnknownHostException -> "نام سرور Windscribe پیدا نشد (DNS)؛ اینترنت را بررسی کنید."
        is javax.net.ssl.SSLException -> "اتصال امن به Windscribe برقرار نشد (${e.javaClass.simpleName})؛ شبکه را عوض کنید."
        is IOException -> "پاسخ Windscribe خوانده نشد (${e.message.orEmpty().take(60)})؛ دوباره امتحان کنید."
        is org.json.JSONException, is ClassCastException -> "پاسخ Windscribe قالب غیرمنتظره داشت؛ دوباره امتحان کنید."
        else -> "خطای غیرمنتظره در Windscribe (${e.javaClass.simpleName})؛ دوباره امتحان کنید."
    }

    /** Steps only: never a password, token, key or username. */
    private fun log(line: String) { runCatching { AppLogRepository.info(LogSource.SERVICE, "[Windscribe] $line") } }
}

/** Anti-censorship presets, as named in Windscribe's own app. */
enum class WsPreset(val id: String, val label: String) {
    IRAN_JUNK("iran_junk", "J - Iran Junk Packets"),
    NONE("none", "بدون"),
}

/**
 * Windscribe engine settings. Protocol tweaks + "J - Iran Junk Packets" send AmneziaWG-style
 * junk datagrams (Jc packets of Jmin..Jmax bytes) before the WireGuard handshake. Off by
 * default: junk before the handshake broke some connections in 1.0.0.
 */
data class WsSettings(
    val protocolTweaks: Boolean = false,
    val preset: WsPreset = WsPreset.IRAN_JUNK,
    /** Server routing: Auto lets the app pick the reachable endpoint; the only mode offered. */
    val routingAuto: Boolean = true,
) {
    /** Junk for the handshake, or null when tweaks are off. */
    val junk: WgXrayConfig.Junk? get() = if (protocolTweaks && preset == WsPreset.IRAN_JUNK) WgXrayConfig.Junk.IRAN else null
}

object WsSettingsStore {
    private const val PREFS = "windscribe_engine_v1"

    fun get(context: Context): WsSettings = runCatching {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        WsSettings(
            // New key in 1.0.2: an older saved "on" must not switch junk back on after the update.
            protocolTweaks = p.getBoolean("tweaks_v2", false),
            preset = WsPreset.entries.firstOrNull { it.id == p.getString("preset", null) } ?: WsPreset.IRAN_JUNK,
            routingAuto = true,
        )
    }.getOrDefault(WsSettings())

    fun save(context: Context, s: WsSettings) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("tweaks_v2", s.protocolTweaks)
            .putString("preset", s.preset.id)
            .remove("signed_in").remove("usage").remove("tweaks")
            .apply()
    }
}
