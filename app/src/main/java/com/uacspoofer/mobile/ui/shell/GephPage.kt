package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.AccountCircle
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.NetworkPing
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.core.ConnectionStateStore
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.geph.GephAccount
import com.uacspoofer.mobile.engine.geph.GephCredential
import com.uacspoofer.mobile.engine.geph.GephEngine
import com.uacspoofer.mobile.engine.geph.GephExits
import com.uacspoofer.mobile.engine.geph.GephLevel
import com.uacspoofer.mobile.engine.geph.GephProbe
import com.uacspoofer.mobile.engine.geph.GephStatusStore
import com.uacspoofer.mobile.engine.geph.GephStore
import com.uacspoofer.mobile.simorgh.SelectionActions
import com.uacspoofer.mobile.simorgh.Target
import com.uacspoofer.mobile.simorgh.countryName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Geph engine: free anonymous account made in the app (no e-mail, no file), optional sign-in
 * with an existing account code, exit country (free exits only on a free account) with measured
 * ping, and the speed option.
 */
@Composable
internal fun GephPage(onBack: () -> Unit, onConnect: () -> Unit, onOpenCountries: () -> Unit) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    val store = remember(context) { GephStore.get(context) }
    val settings by store.settings.collectAsStateWithLifecycle()
    val pings by store.pings.collectAsStateWithLifecycle()
    val exits by store.exits.collectAsStateWithLifecycle()
    val status by GephStatusStore.status.collectAsStateWithLifecycle()
    val connection by ConnectionStateStore.state.collectAsStateWithLifecycle()
    val available = remember(context) { GephEngine.available(context) }
    var hasAccount by remember { mutableStateOf(GephAccount.hasAccount(context)) }
    var info by remember { mutableStateOf(GephAccount.cachedInfo(context)) }
    var code by remember { mutableStateOf<String?>(null) }
    var showCode by remember { mutableStateOf(false) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf(0) }
    var measuring by remember { mutableStateOf(false) }
    var checkingBroker by remember { mutableStateOf(false) }
    var brokerReport by remember { mutableStateOf<String?>(null) }
    // Red only when every front is closed; one dead CDN is normal.
    val brokerAllDown = brokerReport?.lines()?.let { lines ->
        lines.isNotEmpty() && lines.none { it.startsWith("✓") }
    } == true
    var message by remember { mutableStateOf<String?>(null) }
    val level = info?.level() ?: GephLevel.FREE
    val countries = remember(exits, level) { GephExits.countries(exits, level) }
    val connected = connection == ConnectionState.CONNECTED || connection == ConnectionState.CONNECTING

    fun reloadAccount() {
        scope.launch {
            val cred = withContext(Dispatchers.IO) { GephAccount.credential(context) }
            hasAccount = cred != null
            code = (cred as? GephCredential.Secret)?.secret
        }
    }

    LaunchedEffect(available) {
        if (!available) return@LaunchedEffect
        reloadAccount()
        withContext(Dispatchers.IO) {
            if (exits.isEmpty()) GephProbe.refreshExits(context)
            if (GephAccount.hasAccount(context)) GephAccount.refreshInfo(context).getOrNull()?.let { info = it }
        }
    }

    fun createFree() {
        if (busy) return
        busy = true
        progress = 0
        message = "در حال ساخت حساب رایگان Geph… (فقط بار اول، حدود یک دقیقه)"
        scope.launch {
            val (r, reach) = withContext(Dispatchers.IO) {
                val registered = GephAccount.registerFree(context, { p -> progress = (p * 100).toInt() }, { false })
                // Probing the fronts is blocking TLS; only worth it when something already failed.
                registered to registered.exceptionOrNull()?.let {
                    runCatching { GephProbe.brokerReachabilityNote() }.getOrNull()
                }
            }
            message = r.fold(
                { "حساب رایگان Geph ساخته شد." },
                // The whole reason, not a truncated one, plus which broker fronts this network
                // still reaches: that is where a failed registration almost always ends.
                { error -> "ساخت حساب ناموفق بود.\n${GephAccount.explain(error)}" + (reach?.let { "\n$it" } ?: "") },
            )
            busy = false
            reloadAccount()
        }
    }

    fun signIn() {
        if (busy) return
        busy = true
        message = null
        scope.launch {
            val r = withContext(Dispatchers.IO) { GephAccount.signInWithSecret(context, input) }
            r.onSuccess { info = it; input = ""; message = "وارد حساب Geph شدید." }
                .onFailure { message = it.message?.takeIf { m -> m.any { c -> c in '\u0600'..'\u06FF' } } ?: "ورود ناموفق بود: ${it.message.orEmpty().take(120)}" }
            busy = false
            reloadAccount()
        }
    }

    fun measure() {
        if (measuring || connected || countries.isEmpty()) return
        measuring = true
        message = "اندازه‌گیری پینگ کشورها؛ هر کشور تا حدود نیم دقیقه…"
        scope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching { GephProbe.measure(context, countries.take(8).map { it.code }, {}, { false }) }
            }
            message = r.fold({ list -> list.filter { it.ok }.minByOrNull { it.ms ?: Long.MAX_VALUE }?.let { "سریع‌ترین: ${countryName(it.country)} · ${it.ms} ms" } ?: "هیچ کشوری جواب نداد" }, { it.message })
            measuring = false
        }
    }

    SubPage(title = "Geph", onBack = onBack, subtitle = "رایگان · بدون ایمیل و فایل") {
        if (!available) item(key = "missing") {
            SNote("موتور Geph در این نسخه از برنامه نیست (فقط در نسخه‌های arm64-v8a و armeabi-v7a ساخته‌شده در GitHub هست).", tone = sx.warn)
        }
        item(key = "account") {
            SGroup(
                "حساب Geph",
                footer = "حساب رایگان بدون ایمیل و رمز ساخته می‌شود و کد آن رمزگذاری‌شده فقط روی همین گوشی می‌ماند. کد را جایی نگه دارید: هر کس آن را داشته باشد از حساب استفاده می‌کند.",
            ) {
                if (!hasAccount) {
                    SRow(
                        Icons.Outlined.Bolt,
                        if (busy && progress > 0) "در حال ساخت… $progress٪" else "ساخت حساب رایگان",
                        "بدون ایمیل، رمز یا فایل. با اولین اتصال هم خودکار ساخته می‌شود.",
                    ) { if (available) createFree() }
                    RowDivider()
                    Column(Modifier.padding(14.dp)) {
                        SText("یا ورود با کد حساب Geph خودتان", size = 13.sp, color = sx.textDim)
                        Spacer(Modifier.height(8.dp))
                        SField(input, { input = it.take(64) }, "کد حساب (فقط عدد)", ltr = true, number = true)
                        Spacer(Modifier.height(10.dp))
                        SButton(
                            if (busy) "صبر کنید…" else "ورود",
                            onClick = { signIn() },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = available && !busy && GephAccount.normalizeSecret(input) != null,
                        )
                    }
                } else {
                    SRow(
                        Icons.Outlined.AccountCircle,
                        if (level == GephLevel.PLUS) "Geph Plus" else "حساب رایگان",
                        info?.let { i -> if (i.bwLimitMb != null) "حجم: ${i.bwUsedMb ?: 0} از ${i.bwLimitMb} مگابایت" else "شناسه ${i.userId}" } ?: "کشورهای رایگان، سرعت محدود",
                        titleLtr = level == GephLevel.PLUS,
                    )
                    code?.let { secret ->
                        RowDivider()
                        SRow(
                            Icons.Outlined.Key, "کد حساب",
                            if (showCode) GephAccount.formatSecret(secret) else "برای دیدن لمس کنید",
                        ) { showCode = !showCode }
                        if (showCode) {
                            RowDivider()
                            SRow(Icons.Outlined.ContentCopy, "کپی کد حساب", null) {
                                clipboard.setText(AnnotatedString(secret)); message = "کد حساب کپی شد"
                            }
                        }
                    }
                    RowDivider()
                    SRow(Icons.AutoMirrored.Outlined.Logout, "حذف حساب از این گوشی", "کد حساب جای دیگر همچنان کار می‌کند", tint = sx.bad) {
                        if (!busy && !connected) scope.launch {
                            withContext(Dispatchers.IO) { GephAccount.forget(context) }
                            info = null; code = null; hasAccount = false; message = "حساب Geph از این گوشی حذف شد"
                        }
                    }
                }
            }
        }
        item(key = "speed") {
            SGroup("سرعت", footer = "اتصال مستقیم به سرور خروجی هم‌زمان با پل‌ها امتحان می‌شود و هر کدام زودتر جواب داد استفاده می‌شود. اگر شبکه سرورهای Geph را مسدود کرده باشد، پل‌ها همچنان کار می‌کنند.") {
                SToggleRow(Icons.Outlined.Speed, "اتصال مستقیم به سرور (سریع‌تر)", if (settings.allowDirect) "روشن" else "خاموش", settings.allowDirect) { v ->
                    store.update { it.copy(allowDirect = v) }
                }
            }
        }
        item(key = "exit-head") {
            SectionTitle("کشور خروجی") {
                SChip(if (measuring) "در حال پینگ…" else "پینگ", icon = Icons.Outlined.NetworkPing) { measure() }
                Spacer(Modifier.width(6.dp))
                SChip("همه", icon = Icons.Outlined.Public, onClick = onOpenCountries)
            }
        }
        item(key = "auto") {
            val fastest = GephExits.fastestMeasured(pings, countries.map { it.code }.toSet().takeIf { it.isNotEmpty() })
            Row(
                Modifier.fillMaxWidth().sxCard(sx, highlight = settings.countryCode.isEmpty())
                    .sxClick { SelectionActions.apply(context, Target(EngineMode.GEPH, ""), onConnect) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconBox(Icons.Outlined.Bolt, size = 26.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    SText("خودکار (سریع‌ترین)", size = 15.sp, weight = FontWeight.Bold)
                    SText(fastest?.let { "کمترین پینگ اندازه‌گیری‌شده: ${countryName(it)}" } ?: "انتخاب Geph؛ با «پینگ» سریع‌ترین پیدا می‌شود", size = 12.sp, color = sx.textDim)
                }
                fastest?.let { PingPill(pings[it]?.ms) }
            }
        }
        if (countries.isEmpty()) item(key = "no-exits") {
            SNote(if (available) "فهرست کشورها هنوز از Geph نرسیده است." else "بدون موتور Geph فهرستی نیست.")
        }
        items(countries, key = { "g:" + it.code }) { c ->
            val p = pings[c.code]
            val selected = settings.countryCode == c.code
            Row(
                Modifier.fillMaxWidth().sxCard(sx, highlight = selected)
                    .sxClick { SelectionActions.apply(context, Target(EngineMode.GEPH, c.code), onConnect) }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                FlagBox(c.code, 26.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    SText(countryName(c.code).ifEmpty { c.code }, size = 15.sp, maxLines = 1)
                    SText(
                        c.cities.take(3).joinToString("، ").ifEmpty { "Geph" } + " · بار ${(c.lightestLoad * 100).toInt()}٪",
                        size = 12.sp, color = sx.textDim, maxLines = 1,
                    )
                }
                PingPill(p?.ms, measuring = measuring && p == null, failed = p != null && !p.ok)
            }
        }
        if (status.detail.isNotBlank() && status.phase != com.uacspoofer.mobile.engine.geph.GephPhase.IDLE) item(key = "status") {
            // A failed connection says what to do next, using the engine's own words from the log.
            val why = if (status.phase == com.uacspoofer.mobile.engine.geph.GephPhase.FAILED) {
                com.uacspoofer.mobile.logging.AppLogRepository.entries.value
                    .lastOrNull { entry -> entry.message.contains("[GEPH]") && entry.message.contains("failed", ignoreCase = true) }
                    ?.let { "\n" + GephAccount.explain(IllegalStateException(it.message.removePrefix("[GEPH] "))) }
                    .orEmpty()
            } else {
                ""
            }
            SNote(status.detail + why)
        }
        message?.let { m -> item(key = "msg") { SNote(m) } }
        item(key = "broker") {
            SGroup(
                "بررسی دسترسی به بروکر",
                footer = "ساخت حساب و فهرست کشورها از «بروکر» Geph می‌آید که پشت چند CDN پنهان شده است. بعضی شبکه‌ها این CDN‌ها را می‌بندند؛ این بررسی می‌گوید کدام مسیر از شبکه‌ی تو باز است.",
            ) {
                SRow(
                    Icons.Outlined.NetworkPing,
                    if (checkingBroker) "در حال بررسی…" else "تست ارتباط با بروکر Geph",
                    "چند مسیر امتحان می‌شود؛ چند ثانیه طول می‌کشد",
                    tint = if (brokerAllDown) sx.bad else sx.accent,
                ) {
                    if (!checkingBroker) {
                        checkingBroker = true
                        message = "در حال تست مسیرهای بروکر Geph…"
                        scope.launch {
                            val report = withContext(Dispatchers.IO) {
                                val fronts = runCatching { GephProbe.probeBrokerFronts() }.getOrDefault(emptyList())
                                if (fronts.isEmpty()) {
                                    "بررسی انجام نشد"
                                } else {
                                    fronts.joinToString("\n") { (front, ok) ->
                                        (if (ok) "✓ " else "✗ ") + "${front.fa} (${front.host})"
                                    }
                                }
                            }
                            brokerReport = report
                            message = "دسترسی به بروکر Geph:\n$report"
                            checkingBroker = false
                        }
                    }
                }
            }
        }
        item(key = "refresh") {
            SGroup {
                SRow(Icons.Outlined.Refresh, "به‌روزرسانی فهرست کشورها", "از شبکه‌ی Geph") {
                    if (available && !busy) scope.launch {
                        val r = withContext(Dispatchers.IO) { GephProbe.refreshExits(context) }
                        // The exit list comes from the same broker as the free account, so a failure
                        // here is the clearest test of whether the broker is reachable at all.
                        message = r.fold(
                            { "${GephExits.countries(it, level).size} کشور" },
                            { "دریافت فهرست کشورها ناموفق بود.\n${GephAccount.explain(it)}" },
                        )
                    }
                }
            }
        }
    }
}
