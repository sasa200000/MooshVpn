package com.uacspoofer.mobile.engine.geph

import android.content.Context
import com.uacspoofer.mobile.engine.wireguard.SecretFile
import com.uacspoofer.mobile.logging.AppLogRepository
import com.uacspoofer.mobile.logging.LogSource
import kotlin.coroutines.cancellation.CancellationException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * The Geph account on this phone.
 *
 * Free mode needs nothing from the user: the app makes an anonymous free account itself, the way
 * Geph's own apps do (the network's proof-of-work puzzle, solved on the phone, about a minute),
 * and keeps its account code in the app's encrypted store (Android Keystore AES-GCM, outside
 * backups). Someone who already has a Geph account can sign in with its account code, or with
 * an old Geph 4 username and password, instead.
 *
 * Every network call blocks; run them off the main thread.
 */
object GephAccount {

    private const val FILE = "geph-account.bin"
    private const val ALIAS = "mooshvpn_geph_v1"
    private const val PREFS = "mooshvpn_geph_account"
    private const val KEY_PRESENT = "present"
    private const val KEY_INFO = "info"

    data class Info(
        val userId: Long,
        val plusExpiresUnix: Long?,
        val recurring: Boolean,
        val bwUsedMb: Int?,
        val bwLimitMb: Int?,
    ) {
        fun level(nowUnix: Long = System.currentTimeMillis() / 1000): GephLevel =
            if ((plusExpiresUnix ?: 0L) > nowUnix) GephLevel.PLUS else GephLevel.FREE

        fun toJson(): JSONObject = JSONObject()
            .put("user_id", userId)
            .put("plus_expires_unix", plusExpiresUnix ?: JSONObject.NULL)
            .put("recurring", recurring)
            .put("bw_consumption", if (bwLimitMb == null && bwUsedMb == null) JSONObject.NULL else
                JSONObject().put("mb_used", bwUsedMb ?: 0).put("mb_limit", bwLimitMb ?: 0))

        companion object {
            /** The broker's UserInfo: `{user_id, plus_expires_unix, recurring, bw_consumption}`. */
            fun parse(o: JSONObject?): Info? {
                if (o == null || !o.has("user_id")) return null
                val bw = o.optJSONObject("bw_consumption")
                return Info(
                    userId = o.optLong("user_id"),
                    plusExpiresUnix = if (o.isNull("plus_expires_unix")) null else o.optLong("plus_expires_unix").takeIf { it > 0 },
                    recurring = o.optBoolean("recurring", false),
                    bwUsedMb = bw?.optInt("mb_used"),
                    bwLimitMb = bw?.optInt("mb_limit"),
                )
            }
        }
    }

    sealed class SecretStatus {
        data class Current(val userId: Long) : SecretStatus()
        /** Replaced by a newer code: the new one is what signs in now. */
        object Retired : SecretStatus()
        object Invalid : SecretStatus()

        companion object {
            /** `get_account_secret_status`: `{"current": {user_id}}`, `"retired"` or anything else. */
            fun parse(answer: Any?): SecretStatus = when {
                answer is String && answer.equals("retired", true) -> Retired
                answer is JSONObject && answer.has("current") ->
                    Current(answer.optJSONObject("current")?.optLong("user_id") ?: 0L)
                answer is JSONObject && answer.has("Current") ->
                    Current(answer.optJSONObject("Current")?.optLong("user_id") ?: 0L)
                else -> Invalid
            }
        }
    }

    /** Digits only, Persian digits accepted: people paste codes with spaces or dashes. */
    fun normalizeSecret(input: String): String? =
        input.map { c -> if (c in '۰'..'۹') '0' + (c - '۰') else if (c in '٠'..'٩') '0' + (c - '٠') else c }
            .filter { it.isDigit() }
            .joinToString("")
            .takeIf { it.length in 16..40 }

    /** «1234 5678 …», the way Geph's apps show it. */
    fun formatSecret(secret: String): String = secret.chunked(4).joinToString(" ")

    // ── the credential ───────────────────────────────────────────────────────────────────────

    private fun file(context: Context) = SecretFile(context.applicationContext, FILE, ALIAS)
    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** No Keystore, no lock: safe from the main thread. */
    fun hasAccount(context: Context): Boolean = prefs(context).getBoolean(KEY_PRESENT, false)

    @Synchronized
    fun credential(context: Context): GephCredential? = runCatching {
        file(context).read()?.let { GephCredential.fromJson(JSONObject(it)) }
    }.getOrNull()

    @Synchronized
    fun save(context: Context, credential: GephCredential) {
        file(context).write(credential.toJson().toString())
        prefs(context).edit().putBoolean(KEY_PRESENT, true).remove(KEY_INFO).apply()
    }

    /** Removes the account from this phone. The code still works anywhere else it is entered. */
    @Synchronized
    fun forget(context: Context) {
        credential(context)?.let { cred ->
            val db = GephEngine.cacheFile(context, cred)
            listOf(db, File(db.path + "-wal"), File(db.path + "-shm")).forEach { it.delete() }
        }
        file(context).delete()
        prefs(context).edit().putBoolean(KEY_PRESENT, false).remove(KEY_INFO).apply()
    }

    fun cachedInfo(context: Context): Info? =
        prefs(context).getString(KEY_INFO, null)?.let { runCatching { Info.parse(JSONObject(it)) }.getOrNull() }

    /** What the account may use: Plus only with a known, unexpired Plus; free otherwise. */
    fun level(context: Context): GephLevel = cachedInfo(context)?.level() ?: GephLevel.FREE

    // ── network ──────────────────────────────────────────────────────────────────────────────

    /** The account as the broker sees it now; null means the credential is not an account. */
    fun refreshInfo(context: Context): Result<Info?> = runCatching {
        val cred = credential(context) ?: return@runCatching null
        val answer = GephEngine.withControl(context) { c ->
            c.brokerRpc("get_user_info_by_cred", JSONArray().put(cred.toJson()))
        }
        val info = Info.parse(answer as? JSONObject)
        prefs(context).edit().putString(KEY_INFO, info?.toJson()?.toString()).apply()
        info
    }

    fun secretStatus(context: Context, secret: String): Result<SecretStatus> = runCatching {
        SecretStatus.parse(GephEngine.withControl(context) { c -> c.brokerRpc("get_account_secret_status", JSONArray().put(secret)) })
    }

    /** Signs in with an existing account code after checking it with the network. */
    fun signInWithSecret(context: Context, input: String): Result<Info?> = runCatching {
        val secret = normalizeSecret(input) ?: throw IllegalArgumentException(MSG_BAD_CODE)
        when (secretStatus(context, secret).getOrThrow()) {
            is SecretStatus.Current -> Unit
            SecretStatus.Retired -> throw IllegalArgumentException(MSG_RETIRED)
            SecretStatus.Invalid -> throw IllegalArgumentException(MSG_INVALID)
        }
        save(context, GephCredential.Secret(secret))
        refreshInfo(context).getOrNull()
    }

    /** Signs in with an old Geph 4 username and password (checked with the network first). */
    fun signInLegacy(context: Context, username: String, password: String): Result<Info?> = runCatching {
        val cred = GephCredential.Legacy(username.trim(), password)
        val answer = GephEngine.withControl(context) { c ->
            c.brokerRpc("get_user_info_by_cred", JSONArray().put(cred.toJson()))
        }
        val info = Info.parse(answer as? JSONObject) ?: throw IllegalArgumentException(MSG_INVALID)
        save(context, cred)
        prefs(context).edit().putString(KEY_INFO, info.toJson().toString()).apply()
        info
    }

    /**
     * Makes an anonymous free account (no e-mail, no password, no file): the network's
     * proof-of-work puzzle, solved on the phone. [onProgress] gets 0..1. An account entered while
     * the puzzle ran is never replaced.
     *
     * The broker is reached through several fronts raced together, and the first one to answer
     * wins, so a front that is down costs one attempt rather than the whole registration:
     * `start_registration` is retried a few times, and the failure that ends the run carries the
     * engine's own words so [explain] can say something actionable.
     */
    fun registerFree(context: Context, onProgress: (Double) -> Unit, cancelled: () -> Boolean): Result<GephCredential> = runCatching {
        GephEngine.withControl(context) { c ->
            var index: Int? = null
            var attempts = 0
            val deadline = System.currentTimeMillis() + 10 * 60_000L
            while (System.currentTimeMillis() < deadline) {
                if (cancelled()) throw InterruptedException("cancelled")
                if (index == null) {
                    try {
                        index = c.startRegistration()
                    } catch (failure: Exception) {
                        if (failure is CancellationException) throw failure
                        attempts++
                        if (attempts >= 3) throw IllegalStateException("broker unreachable: ${failure.message.orEmpty().take(200)}", failure)
                        AppLogRepository.warning(
                            LogSource.SERVICE,
                            "[GEPH] registration attempt $attempts failed: ${failure.message.orEmpty().take(200)}",
                        )
                        Thread.sleep(2_500)
                        continue
                    }
                }
                val idx = index ?: continue
                val polled = try {
                    c.pollRegistration(idx)
                } catch (failure: Exception) {
                    if (failure is CancellationException) throw failure
                    // The engine died mid-registration; one fresh start is cheaper than a stuck loop.
                    AppLogRepository.warning(
                        LogSource.SERVICE,
                        "[GEPH] registration poll failed: ${failure.message.orEmpty().take(200)}",
                    )
                    index = null
                    Thread.sleep(1_500)
                    continue
                }
                val (progress, secret) = polled
                onProgress(progress.coerceIn(0.0, 1.0))
                if (secret != null) {
                    val code = normalizeSecret(secret) ?: throw IllegalStateException("bad account code")
                    synchronized(this) {
                        credential(context)?.let { existing -> return@withControl existing }
                        save(context, GephCredential.Secret(code))
                    }
                    return@withControl GephCredential.Secret(code)
                }
                Thread.sleep(1_500)
            }
            throw IllegalStateException(
                "puzzle timeout: ساخت حساب رایگان تمام وقت (۱۰ دقیقه) طول کشید و پازل بروکر از این شبکه تمام نشد",
            )
        }
    }

    /**
     * A failed registration, in words: what the person should do first, then what the engine said.
     * Every caller shows this instead of `throwable.message`, so the user never sees a bare
     * "failed" with no reason.
     */
    fun explain(error: Throwable?): String {
        val raw = error?.message.orEmpty().ifBlank { error?.javaClass?.simpleName.orEmpty() }
        val lowered = raw.lowercase()
        val advice = when {
            raw.isBlank() -> "دلیلی ثبت نشد؛ لاگ برنامه را ببین."
            lowered.contains("captcha") ->
                "بروکر Geph تأیید ضدربات خواست؛ چند دقیقه بعد یا با شبکه‌ی دیگری دوباره امتحان کن."
            lowered.contains("broker") || lowered.contains("timed out") ||
                lowered.contains("fronted") || lowered.contains("connection") ||
                lowered.contains("unreachable") || lowered.contains("dns") ->
                "بروکر Geph از این شبکه جواب نداد. اینترنت را عوض کن (وای‌فای/دیتا) و دوباره امتحان کن."
            lowered.contains("puzzle") || lowered.contains("registration") ->
                "پازل ساخت حساب تمام وقت (۱۰ دقیقه) طول کشید؛ شبکه را عوض کن و دوباره امتحان کن."
            lowered.contains("libgeph") || lowered.contains("did not start") || lowered.contains("could not start") ->
                "موتور Geph بالا نیامد. برنامه را ببند و دوباره باز کن؛ اگر دوباره شد، نسخه را نصب نو کن."
            lowered.contains("code") || lowered.contains("secret") || lowered.contains("replaced") ->
                "کد حساب پذیرفته نشد؛ کد تازه را از برنامه‌ی Geph وارد کن."
            else -> "ساخت حساب رایگان ناموفق بود."
        }
        return if (raw.isBlank()) advice else "$advice\nجزئیات: $raw"
    }

    const val MSG_BAD_CODE = "کد حساب Geph باید فقط عدد باشد (۱۶ تا ۴۰ رقم)."
    const val MSG_RETIRED = "این کد حساب عوض شده است؛ کد جدید را از برنامه‌ی Geph وارد کنید."
    const val MSG_INVALID = "Geph این حساب را نشناخت."
}
