package com.uacspoofer.mobile.ui.shell

import android.content.ClipboardManager
import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Sort
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NetworkPing
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.PowerSettingsNew
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.StarBorder
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Key
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.RadioButtonUnchecked
import androidx.compose.material.icons.outlined.SelectAll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.foxy.FoxyAccount
import com.uacspoofer.mobile.engine.foxy.FoxyAccountState
import com.uacspoofer.mobile.engine.foxy.FoxyErrors
import com.uacspoofer.mobile.engine.pow.PowRegions
import com.uacspoofer.mobile.engine.tor.TorExitCountry
import com.uacspoofer.mobile.profiles.ProfileStore
import com.uacspoofer.mobile.profiles.Subscription
import com.uacspoofer.mobile.profiles.SubscriptionManager
import com.uacspoofer.mobile.profiles.SubscriptionStore
import com.uacspoofer.mobile.simorgh.LocationState
import com.uacspoofer.mobile.simorgh.RecentLocations
import com.uacspoofer.mobile.simorgh.SelectionActions
import com.uacspoofer.mobile.simorgh.Target
import com.uacspoofer.mobile.simorgh.countryName
import com.uacspoofer.mobile.simorgh.servers.FastRow
import com.uacspoofer.mobile.simorgh.servers.FastestRepository
import com.uacspoofer.mobile.simorgh.servers.RowSource
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import com.uacspoofer.mobile.ui.FoxySignInScreen
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class ServerTab(val fa: String) { FAST("پرسرعت‌ها"), ALL("همه"), PRIVATE("اشتراک خصوصی"), FAV("علاقه‌مندی‌ها"), RECENT("اخیر") }

/** Group key of configs that came from no subscription. */
private const val LOOSE_GROUP = "loose"

/** Favourite country codes, persisted (read off the main thread). */
internal object FavouriteCountries {
    private const val PREFS = "simorgh_favourites_v1"
    fun read(context: Context): Set<String> =
        runCatching { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getStringSet("codes", emptySet())?.toSet() }
            .getOrNull() ?: emptySet()
    fun write(context: Context, codes: Set<String>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putStringSet("codes", codes).apply()
    }
}

private val Favourites = FavouriteCountries

/** Index of the «اشتراک خصوصی» tab, for routes that open the configs list. */
internal const val SERVERS_TAB_PRIVATE = 2
internal const val SERVERS_TAB_ALL = 1

private sealed interface ManageConfirm {
    data class Profile(val id: String, val name: String) : ManageConfirm
    data class Sub(val s: Subscription) : ManageConfirm
    data class Bulk(val profiles: Set<String>, val subs: Set<String>) : ManageConfirm
}

/** A country with every way out we know for it (configs, Mozilla, engine exits). */
private data class CountryGroup(val code: String, val items: List<FastRow>, val engineOnly: List<EngineMode>) {
    val best: Long? get() = items.mapNotNull { it.pingMs }.minOrNull()
    val count: Int get() = items.size + engineOnly.size
}

@Composable
internal fun ServersTab(
    state: ConnectionState,
    onConnect: () -> Unit,
    onOpen: (Route) -> Unit,
    onBack: () -> Unit,
    contentPadding: PaddingValues,
    initialTab: Int = 0,
    /** Picking a server returns to the previous screen (home), like a location picker. */
    closeOnPick: Boolean = true,
    initialExpanded: Set<String> = emptySet(),
    /** Opened as an engine's country picker: list only that engine's ways out. */
    initialEngine: EngineMode? = null,
) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val scope = rememberCoroutineScope()
    val fastest by FastestRepository.state.collectAsStateWithLifecycle()
    val location by LocationState.current.collectAsStateWithLifecycle()
    val account = remember(context) { FoxyAccount.get(context) }
    val accountStatus by account.status.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(ServerTab.entries[initialTab.coerceIn(0, ServerTab.entries.lastIndex)]) }
    var query by rememberSaveable { mutableStateOf("") }
    var engineFilter by rememberSaveable { mutableStateOf(initialEngine?.id) }
    var favourites by remember { mutableStateOf<Set<String>>(emptySet()) }
    var expanded by remember { mutableStateOf<String?>(null) }
    var openGroups by remember { mutableStateOf(initialExpanded) }
    var signingIn by rememberSaveable { mutableStateOf(false) }
    var signBusy by remember { mutableStateOf(false) }
    var signMessage by remember { mutableStateOf<String?>(null) }
    var toast by remember { mutableStateOf<String?>(null) }
    var subs by remember { mutableStateOf<List<Subscription>>(emptyList()) }
    var refreshing by remember { mutableStateOf<String?>(null) }
    var menuOpen by remember { mutableStateOf(false) }
    val recent by remember(context) { RecentLocations.get(context) }.items.collectAsStateWithLifecycle()
    // Config management (was a separate page): multi-select, copy, delete, edit, refresh all.
    var selecting by rememberSaveable { mutableStateOf(false) }
    var marked by remember { mutableStateOf<Set<String>>(emptySet()) }
    var markedSubs by remember { mutableStateOf<Set<String>>(emptySet()) }
    var editor by remember { mutableStateOf<EditorState?>(null) }
    var confirm by remember { mutableStateOf<ManageConfirm?>(null) }
    var phoneImport by remember { mutableStateOf(false) }
    var refreshingAll by remember { mutableStateOf(false) }
    var sortByPing by rememberSaveable { mutableStateOf(true) }
    val wide = com.uacspoofer.mobile.ui.LocalWideShell.current
    androidx.activity.compose.BackHandler(enabled = selecting) { selecting = false; marked = emptySet(); markedSubs = emptySet() }

    fun reloadSubs() { scope.launch { subs = withContext(Dispatchers.IO) { runCatching { SubscriptionStore(context).all() }.getOrDefault(emptyList()) } } }

    fun changed() {
        LocationState.bumpProfiles()
        reloadSubs()
        FastestRepository.loadCached(context)
    }

    fun profileLinks(ids: Set<String>): List<String> {
        val all = runCatching { ProfileStore(context).snapshot().customProfiles }.getOrDefault(emptyList())
        return all.filter { it.id in ids }.map { p ->
            p.rawUri.trim().takeIf { com.uacspoofer.mobile.profiles.ProfileUriParser.extractUris(it).size == 1 }
                ?: com.uacspoofer.mobile.profiles.ProfileUriParser.canonicalUri(p)
        }
    }

    fun copyMarked() {
        val links = profileLinks(marked) + subs.filter { it.id in markedSubs }.map { it.url }
        if (links.isEmpty()) { toast = "موردی انتخاب نشده"; return }
        copyToClipboard(context, "MooshVpn configurations", links.joinToString("\n"))
        toast = "${links.size} مورد کپی شد"
    }

    fun refreshAll() {
        if (subs.isEmpty() || refreshingAll) return
        refreshingAll = true
        scope.launch {
            val (ok, failed) = withContext(Dispatchers.IO) { runCatching { SubscriptionManager.refreshAll(context) }.getOrDefault(0 to subs.size) }
            refreshingAll = false
            changed()
            toast = if (failed == 0) "$ok اشتراک به‌روز شد" else "$ok اشتراک به‌روز شد، $failed ناموفق"
        }
    }

    fun openEditor(profileId: String) {
        scope.launch {
            val p = withContext(Dispatchers.IO) { runCatching { ProfileStore(context).snapshot().customProfiles.firstOrNull { it.id == profileId } }.getOrNull() }
                ?: return@launch
            editor = EditorState(p.id, p.name, p.rawUri.ifBlank { com.uacspoofer.mobile.profiles.ProfileUriParser.canonicalUri(p) })
        }
    }

    LaunchedEffect(Unit) {
        favourites = withContext(Dispatchers.IO) { Favourites.read(context) }
        FastestRepository.loadCached(context)
        reloadSubs()
        if (runCatching { account.hasStoredSession() }.getOrDefault(false)) runCatching { account.refreshStatus() }
    }
    // Pings run only while this screen is visible.
    DisposableEffect(Unit) { onDispose { FastestRepository.cancel() } }
    LaunchedEffect(accountStatus.state) {
        if (accountStatus.state == FoxyAccountState.SIGNED_IN) FastestRepository.loadCached(context)
    }
    LaunchedEffect(toast) {
        if (toast != null) {
            kotlinx.coroutines.delay(2_600L)
            toast = null
        }
    }

    fun importText(text: String) {
        scope.launch {
            val clean = text.trim()
            if (clean.isEmpty()) { toast = "متنی برای وارد کردن پیدا نشد"; return@launch }
            toast = try {
                withContext(Dispatchers.IO) {
                    if (SubscriptionManager.isSubscriptionUrl(clean)) {
                        val r = SubscriptionManager.importOrRefresh(context, clean)
                        "اشتراک «${r.subscription.name}» اضافه شد: ${r.addedCount} کانفیگ"
                    } else {
                        val r = ProfileStore(context).importText(clean)
                        if (r.importedCount > 0) "${r.importedCount} کانفیگ اضافه شد" else "کانفیگ معتبری پیدا نشد"
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Throwable) {
                "وارد کردن ناموفق بود"
            }
            LocationState.bumpProfiles()
            reloadSubs()
            FastestRepository.loadCached(context)
        }
    }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readBytes().take(512 * 1024).toByteArray().toString(Charsets.UTF_8) } }.getOrNull()
            }
            importText(text.orEmpty())
        }
    }
    val qrLauncher = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) scope.launch {
            val text = withContext(Dispatchers.Default) { decodeQr(context, uri) }
            if (text == null) toast = "کد QR در تصویر پیدا نشد" else importText(text)
        }
    }

    // Grouping/sorting hundreds of rows (with country-name lookups) runs off the main thread.
    val gephExits by remember(context) { com.uacspoofer.mobile.engine.geph.GephStore.get(context) }.exits.collectAsStateWithLifecycle()
    LaunchedEffect(engineFilter) {
        // Geph's exit list comes from the network; fetch it once when its countries are asked for.
        if (engineFilter == EngineMode.GEPH.id && gephExits.isEmpty() && com.uacspoofer.mobile.engine.geph.GephEngine.available(context)) {
            withContext(Dispatchers.IO) { com.uacspoofer.mobile.engine.geph.GephProbe.refreshExits(context) }
        }
    }
    val groups by androidx.compose.runtime.produceState(emptyList<CountryGroup>(), fastest.rows, engineFilter, gephExits) {
        value = withContext(Dispatchers.Default) { buildGroups(context, fastest.rows, engineFilter) }
    }
    val q = query.trim()
    fun matches(code: String, extra: String = "") = q.isEmpty() || countryName(code).contains(q, true) ||
        countryName(code, false).contains(q, true) || code.equals(q, true) || extra.contains(q, true)

    fun apply(target: Target) {
        SelectionActions.apply(context, target, onConnect)
        if (closeOnPick) { onBack(); return }
        toast = "در حال اتصال با ${target.engine.fa}" + (countryName(target.countryCode).takeIf { it.isNotEmpty() }?.let { " · $it" } ?: "")
    }
    fun applyRow(row: FastRow) {
        if (selecting && row.profileId.isNotEmpty()) {
            marked = if (row.profileId in marked) marked - row.profileId else marked + row.profileId
            return
        }
        apply(Target(row.engine, if (row.engine.isXray) "" else row.countryCode, row.profileId))
    }
    val rowActions = RowActions(
        selecting = selecting,
        marked = marked,
        onCopy = { id -> profileLinks(setOf(id)).firstOrNull()?.let { copyToClipboard(context, "MooshVpn configuration", it); toast = "کانفیگ کپی شد" } },
        onEdit = { id -> openEditor(id) },
        onDelete = { row -> confirm = ManageConfirm.Profile(row.profileId, row.title) },
    )

    Box(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), contentPadding = contentPadding, verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item(key = "title") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RoundIconButtonFlat(Icons.AutoMirrored.Outlined.ArrowBack, onBack, description = "بازگشت")
                    ScreenTitle("سرورها و کانفیگ‌ها", Modifier.weight(1f)) {
                        RoundIconButton(Icons.Outlined.QrCodeScanner, { runCatching { qrLauncher.launch("image/*") } })
                        RoundIconButton(Icons.Outlined.Add, { menuOpen = true }, tint = sx.accent)
                    }
                }
            }
            item(key = "search") { SearchField(query) { query = it } }
            item(key = "tabs") {
                Row(Modifier.fillMaxWidth().sxCard(sx).padding(6.dp)) {
                    ServerTab.entries.forEach { t ->
                        val on = t == tab
                        Row(
                            Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                                .background(if (on) sx.accent.copy(alpha = 0.16f) else androidx.compose.ui.graphics.Color.Transparent)
                                .sxClick { tab = t }.padding(vertical = 10.dp, horizontal = 2.dp),
                            horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SText(t.fa, size = 12.sp, weight = if (on) FontWeight.Bold else FontWeight.Medium, color = if (on) sx.accent else sx.textDim, maxLines = 1)
                        }
                    }
                }
            }
            when (tab) {
                ServerTab.FAST -> {
                    item(key = "foxy-banner") {
                        FoxyBanner(accountStatus.state == FoxyAccountState.SIGNED_IN) { signingIn = true }
                    }
                    item(key = "fast-head") {
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp, start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            SText("مرتب بر اساس پینگ", size = 16.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            val measured = fastest.rows.count { it.pingMs != null }
                            SText(
                                "$measured سرور" + if (fastest.lastRunMs > 0) " · ${timeAgoFa(fastest.lastRunMs)}" else "",
                                size = 12.sp, color = sx.textDim,
                            )
                        }
                    }
                    val rows = fastest.sorted.filter { matches(it.countryCode, it.title + " " + it.tag) }
                    if (rows.isEmpty()) {
                        item(key = "fast-empty") {
                            EmptyCard(
                                if (fastest.running) "در حال پینگ گرفتن…" else "هنوز سروری اندازه‌گیری نشده. «پینگ همه» را بزنید یا کانفیگ اضافه کنید.",
                            )
                        }
                    }
                    items(rows, key = { it.key }, contentType = { "fast" }) { row ->
                        FastRowCard(row, row.countryCode in favourites, active = isActive(location, row), onStar = {
                            favourites = favourites.toggle(row.countryCode); Favourites.write(context, favourites)
                        }) { applyRow(row) }
                    }
                }
                ServerTab.ALL -> {
                    item(key = "engines") {
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SChip("همه موتورها", selected = engineFilter == null) { engineFilter = null }
                            listOf(EngineMode.XRAY_CF, EngineMode.FOXY_FIREFOX, EngineMode.TOR_WEBTUNNEL, EngineMode.UAC_POW, EngineMode.GEPH).forEach { m ->
                                SChip(m.fa, selected = engineFilter == m.id) { engineFilter = if (engineFilter == m.id) null else m.id }
                            }
                        }
                    }
                    val pickerEngine = EngineMode.entries.firstOrNull { it.id == engineFilter && !it.isXray }
                    if (pickerEngine != null) item(key = "auto-exit") {
                        Row(
                            Modifier.fillMaxWidth().sxCard(sx).sxClick { apply(Target(pickerEngine, "")) }.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            IconBox(Icons.Outlined.Bolt)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                SText("خودکار · ${pickerEngine.fa}", size = 15.sp, weight = FontWeight.Bold)
                                SText("بدون کشور ثابت؛ سریع‌ترین خروجی همین موتور", size = 12.sp, color = sx.textDim)
                            }
                        }
                    }
                    val best = fastest.sorted.firstOrNull { it.pingMs != null }
                    if (best != null) item(key = "best") { BestCard(best) { applyRow(best) } }
                    item(key = "countries-head") {
                        SectionTitle("کشورها") {
                            Icon(Icons.AutoMirrored.Outlined.Sort, null, tint = sx.accent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            SText("مرتب‌سازی: پینگ", size = 12.5.sp, color = sx.accent)
                        }
                    }
                    val list = groups.filter { matches(it.code) }
                    items(list, key = { "c:" + it.code }, contentType = { "country" }) { g ->
                        CountryCard(
                            g, g.code in favourites, expanded == g.code,
                            onToggle = { expanded = if (expanded == g.code) null else g.code },
                            onStar = { favourites = favourites.toggle(g.code); Favourites.write(context, favourites) },
                            onRow = { applyRow(it) },
                            onEngine = { apply(Target(it, g.code)) },
                        )
                    }
                }
                ServerTab.PRIVATE -> {
                    item(key = "my-head") {
                        SectionTitle("کانفیگ‌ها و اشتراک‌های من") {
                            SChip("افزودن", icon = Icons.Outlined.Add, selected = true) { menuOpen = true }
                        }
                    }
                    item(key = "my-tools") {
                        if (selecting) {
                            Row(
                                Modifier.fillMaxWidth().sxCard(sx, highlight = true).padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                SText("${marked.size + markedSubs.size} انتخاب‌شده", size = 13.5.sp, weight = FontWeight.Bold, modifier = Modifier.weight(1f))
                                RoundIconButtonFlat(Icons.Outlined.SelectAll, {
                                    val all = fastest.rows.filter { it.source == RowSource.CONFIG || it.source == RowSource.SUBSCRIPTION }.mapTo(linkedSetOf()) { it.profileId }
                                    val allSubs = subs.mapTo(linkedSetOf()) { it.id }
                                    if (marked == all && markedSubs == allSubs) { marked = emptySet(); markedSubs = emptySet() } else { marked = all; markedSubs = allSubs }
                                }, description = "انتخاب همه")
                                RoundIconButtonFlat(Icons.Outlined.ContentCopy, { copyMarked() }, description = "کپی انتخاب‌شده‌ها")
                                RoundIconButtonFlat(Icons.Outlined.Delete, {
                                    if (marked.isNotEmpty() || markedSubs.isNotEmpty()) confirm = ManageConfirm.Bulk(marked, markedSubs)
                                }, description = "حذف انتخاب‌شده‌ها", tint = sx.bad)
                                RoundIconButtonFlat(Icons.Outlined.Close, { selecting = false; marked = emptySet(); markedSubs = emptySet() }, description = "لغو")
                            }
                        } else {
                            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SChip("مرتب‌سازی: کمترین پینگ", icon = Icons.AutoMirrored.Outlined.Sort, selected = sortByPing) { sortByPing = true }
                                SChip("ترتیب افزودن", selected = !sortByPing) { sortByPing = false }
                                if (subs.isNotEmpty()) SChip(if (refreshingAll) "در حال به‌روزرسانی…" else "به‌روزرسانی همه", icon = Icons.Outlined.Refresh) { refreshAll() }
                                SChip("انتخاب چندتایی", icon = Icons.Outlined.Checklist) { selecting = true }
                            }
                        }
                    }
                    val mine = fastest.rows.filter { it.source == RowSource.CONFIG || it.source == RowSource.SUBSCRIPTION }
                    val byProfile = mine.associateBy { it.profileId }
                    val inSubs = subs.flatMap { it.profileIds }.toSet()
                    fun List<FastRow>.ordered() = if (sortByPing) sortedForPing() else this
                    val loose = mine.filter { it.profileId !in inSubs && matches(it.countryCode, it.title) }.ordered()
                    if (mine.isEmpty() && subs.isEmpty()) item(key = "no-configs") { EmptyCard("کانفیگی نداری. با + از کلیپ‌بورد، فایل یا تصویر QR اضافه کن.") }
                    items(subs, key = { "sub:" + it.id }, contentType = { "sub" }) { sub ->
                        val rows = sub.profileIds.mapNotNull { byProfile[it] }.filter { matches(it.countryCode, it.title) }.ordered()
                        val open = sub.id in openGroups
                        ConfigGroup(
                            open = open,
                            onToggle = { openGroups = if (open) openGroups - sub.id else openGroups + sub.id },
                            header = {
                                SubscriptionHeader(
                                    sub, rows.size.coerceAtLeast(sub.profileIds.size), refreshing == sub.id || refreshingAll, open,
                                    marked = if (selecting) sub.id in markedSubs else null,
                                    onMark = { markedSubs = if (sub.id in markedSubs) markedSubs - sub.id else markedSubs + sub.id },
                                    onCopy = { copyToClipboard(context, "MooshVpn subscription", sub.url); toast = "لینک اشتراک کپی شد" },
                                    onDelete = { confirm = ManageConfirm.Sub(sub) },
                                ) {
                                    refreshing = sub.id
                                    scope.launch {
                                        toast = try {
                                            val r = withContext(Dispatchers.IO) { SubscriptionManager.importOrRefresh(context, sub.url, sub.id) }
                                            "«${r.subscription.name}» به‌روز شد: ${r.addedCount} کانفیگ"
                                        } catch (c: CancellationException) { throw c } catch (_: Throwable) { "به‌روزرسانی اشتراک ناموفق بود" }
                                        refreshing = null
                                        reloadSubs()
                                        FastestRepository.loadCached(context)
                                    }
                                }
                            },
                            rows = rows, location = location,
                            actions = rowActions, onRow = { applyRow(it) },
                        )
                    }
                    if (loose.isNotEmpty()) item(key = "loose") {
                        val open = LOOSE_GROUP in openGroups
                        ConfigGroup(
                            open = open,
                            onToggle = { openGroups = if (open) openGroups - LOOSE_GROUP else openGroups + LOOSE_GROUP },
                            header = { LooseHeader(loose.size, open) },
                            rows = loose, location = location,
                            actions = rowActions, onRow = { applyRow(it) },
                        )
                    }
                }
                ServerTab.FAV -> {
                    val list = groups.filter { it.code in favourites && matches(it.code) }
                    if (list.isEmpty()) item(key = "fav-empty") { EmptyCard("کشوری را با ستاره علاقه‌مندی کن تا اینجا بیاید.") }
                    items(list, key = { "f:" + it.code }, contentType = { "country" }) { g ->
                        CountryCard(
                            g, true, expanded == g.code,
                            onToggle = { expanded = if (expanded == g.code) null else g.code },
                            onStar = { favourites = favourites.toggle(g.code); Favourites.write(context, favourites) },
                            onRow = { applyRow(it) },
                            onEngine = { apply(Target(it, g.code)) },
                        )
                    }
                }
                ServerTab.RECENT -> {
                    if (recent.isEmpty()) item(key = "recent-empty") { EmptyCard("هنوز اتصالی ثبت نشده.") }
                    items(recent, key = { "r:${it.engine.id}:${it.selectedCode}:${it.profileId}" }, contentType = { "recent" }) { r ->
                        val code = r.countryCode.ifEmpty { r.selectedCode }
                        Row(
                            Modifier.fillMaxWidth().sxCard(sx).sxClick { apply(Target(r.engine, r.selectedCode, r.profileId)) }.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            FlagBox(code, 24.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                SText(countryName(code).ifEmpty { r.profileName.ifEmpty { "خودکار" } }, size = 15.sp, weight = FontWeight.Bold)
                                SText("${relativeDayFa(r.atMs)} · موتور ${r.engine.fa}", size = 12.sp, color = sx.textDim)
                            }
                            Icon(Icons.Outlined.History, null, tint = sx.textDim)
                        }
                    }
                }
            }
        }
        // Ping-all FAB, bottom start (left in RTL? start = right) -> place at bottom end like the mockup (left).
        val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        Row(
            Modifier.align(Alignment.BottomEnd).padding(bottom = bottom + 24.dp, end = 18.dp)
                .clip(RoundedCornerShape(24.dp)).background(sx.accent)
                .sxClick { if (fastest.running) FastestRepository.cancel() else FastestRepository.pingAll(context) }
                .padding(horizontal = 22.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SText(if (fastest.running) "توقف پینگ" else "پینگ همه", size = 15.sp, weight = FontWeight.Bold, color = sx.onAccent)
            Spacer(Modifier.width(8.dp))
            Icon(if (fastest.running) Icons.Outlined.Sync else Icons.Outlined.NetworkPing, null, tint = sx.onAccent)
        }
        AnimatedVisibility(toast != null, modifier = Modifier.align(Alignment.TopCenter).padding(top = 90.dp).zIndex(3f)) {
            Box(Modifier.clip(RoundedCornerShape(14.dp)).background(sx.surfaceHigh).padding(horizontal = 16.dp, vertical = 10.dp)) {
                SText(toast.orEmpty(), size = 13.sp, maxLines = 2)
            }
        }
        if (menuOpen) {
            AddConfigSheet(
                onDismiss = { menuOpen = false },
                onClipboard = {
                    val cm = context.getSystemService(ClipboardManager::class.java)
                    importText(runCatching { cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull().orEmpty())
                },
                onFile = { runCatching { fileLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*")) } },
                onQr = { runCatching { qrLauncher.launch("image/*") } },
                onText = { importText(it) },
                onManage = { tab = ServerTab.PRIVATE; selecting = true },
                onShare = { onOpen(Route.SHARE) },
            )
        }
        editor?.let { e ->
            ConfigEditor(
                state = e,
                onDismiss = { editor = null },
                onPaste = {
                    val text = runCatching { context.getSystemService(ClipboardManager::class.java)?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString() }.getOrNull().orEmpty()
                    editor = if (text.isBlank()) e.copy(error = "کلیپ‌بورد خالی است")
                    else e.copy(uri = com.uacspoofer.mobile.profiles.ProfileUriParser.extractUris(text).firstOrNull() ?: text.trim(), error = null)
                },
                onFile = { runCatching { fileLauncher.launch(arrayOf("text/*", "application/octet-stream", "*/*")) } },
                onPhone = if (wide && e.id == null) ({ editor = null; phoneImport = true }) else null,
                onChange = { editor = it },
                onSave = {
                    if (e.id == null) {
                        importText(e.uri); editor = null
                    } else scope.launch {
                        val r = withContext(Dispatchers.IO) { runCatching { ProfileStore(context).update(e.id, e.uri, e.name) } }
                        r.onSuccess { changed(); editor = null; toast = "کانفیگ ذخیره شد" }
                            .onFailure { editor = e.copy(error = configErrorFa(it.message ?: "invalid")) }
                    }
                },
            )
        }
        when (val c = confirm) {
            is ManageConfirm.Profile -> SConfirmDialog("حذف «${c.name}»؟", "این کانفیگ از گوشی حذف می‌شود.", "حذف", {
                confirm = null
                scope.launch {
                    withContext(Dispatchers.IO) { runCatching { ProfileStore(context).delete(c.id); com.uacspoofer.mobile.profiles.ProfileLatencyCache(context).remove(c.id) } }
                    changed(); toast = "کانفیگ حذف شد"
                }
            }, { confirm = null }, destructive = true)
            is ManageConfirm.Sub -> SConfirmDialog("حذف اشتراک «${c.s.name}»؟", "لینک اشتراک و همه‌ی کانفیگ‌هایی که آورده از گوشی حذف می‌شوند.", "حذف", {
                confirm = null
                scope.launch {
                    withContext(Dispatchers.IO) { runCatching { SubscriptionManager.delete(context, c.s.id); com.uacspoofer.mobile.profiles.ProfileLatencyCache(context).removeAll(c.s.profileIds.toSet()) } }
                    changed(); toast = "اشتراک حذف شد"
                }
            }, { confirm = null }, destructive = true)
            is ManageConfirm.Bulk -> SConfirmDialog(
                "حذف ${c.profiles.size + c.subs.size} مورد؟",
                buildString {
                    if (c.profiles.isNotEmpty()) append("${c.profiles.size} کانفیگ")
                    if (c.subs.isNotEmpty()) { if (isNotEmpty()) append(" و "); append("${c.subs.size} اشتراک (با کانفیگ‌هایشان)") }
                    append(" از گوشی حذف می‌شود.")
                },
                "حذف",
                {
                    confirm = null
                    scope.launch {
                        withContext(Dispatchers.IO) {
                            runCatching {
                                var lib = if (c.subs.isNotEmpty()) SubscriptionManager.deleteMany(context, c.subs) else ProfileStore(context).snapshot()
                                val left = c.profiles intersect lib.customProfiles.mapTo(hashSetOf()) { it.id }
                                if (left.isNotEmpty()) lib = ProfileStore(context).deleteMany(left)
                                com.uacspoofer.mobile.profiles.ProfileLatencyCache(context).removeAll(c.profiles)
                            }
                        }
                        marked = emptySet(); markedSubs = emptySet(); selecting = false
                        changed(); toast = "حذف شد"
                    }
                },
                { confirm = null },
                destructive = true,
            )
            null -> Unit
        }
        if (phoneImport) PhoneImportDialog(onImported = { importText(it) }, onDismiss = { phoneImport = false }, onFailed = {
            phoneImport = false; toast = "شبکه‌ی محلی پیدا نشد؛ گوشی و این دستگاه باید روی یک وای‌فای باشند."
        })
        if (signingIn) {
            Box(Modifier.fillMaxSize().zIndex(10f)) {
                FoxySignInScreen(
                    startUrl = remember { runCatching { account.loginUrl() }.getOrDefault("https://accounts.firefox.com") },
                    busy = signBusy,
                    message = signMessage,
                    onSessionCaptured = { token ->
                        if (!signBusy) scope.launch {
                            signBusy = true
                            signMessage = null
                            val result = try { account.completeSignIn(token) } finally { signBusy = false }
                            result.onSuccess {
                                signingIn = false
                                toast = "ورود به فایرفاکس انجام شد؛ کشورهای موزیلا اضافه می‌شوند"
                                FastestRepository.loadCached(context)
                                FastestRepository.pingAll(context)
                            }.onFailure { signMessage = FoxyErrors.persian(it) }
                        }
                    },
                    onCancel = { signingIn = false; signMessage = null },
                )
            }
        }
    }
}

private fun Set<String>.toggle(code: String): Set<String> = if (code in this) this - code else this + code

private fun isActive(location: com.uacspoofer.mobile.simorgh.CurrentLocation, row: FastRow): Boolean {
    if (location.connection != ConnectionState.CONNECTED || location.engine != row.engine) return false
    return when (row.source) {
        RowSource.CONFIG, RowSource.SUBSCRIPTION -> row.profileId == location.selection.profileId
        RowSource.RUBAH -> row.countryCode == location.selection.countryCode
        RowSource.LIVE -> true
    }
}

private fun buildGroups(context: Context, rows: List<FastRow>, engineFilter: String?): List<CountryGroup> {
    val filtered = rows.filter { engineFilter == null || it.engine.id == engineFilter }.filter { it.countryCode.length == 2 }
    val byCode = filtered.groupBy { it.countryCode }
    val engineCodes = HashMap<String, MutableList<EngineMode>>()
    if (engineFilter == null || engineFilter == EngineMode.TOR_WEBTUNNEL.id) {
        TorExitCountry.RECOMMENDED.forEach { engineCodes.getOrPut(it.uppercase()) { mutableListOf() } += EngineMode.TOR_WEBTUNNEL }
    }
    if (engineFilter == null || engineFilter == EngineMode.UAC_POW.id) {
        val cached = runCatching { com.uacspoofer.mobile.engine.pow.PowEngineStore.get(context).snapshot() }.getOrNull()
        PowRegions.options(emptyList()).forEach { engineCodes.getOrPut(it.uppercase()) { mutableListOf() } += EngineMode.UAC_POW }
        cached?.let { }
    }
    if (engineFilter == null || engineFilter == EngineMode.GEPH.id) {
        // Only the countries this Geph account may use: a free account sees free exits only.
        val geph = com.uacspoofer.mobile.engine.geph.GephStore.get(context).exits.value
        val level = com.uacspoofer.mobile.engine.geph.GephAccount.level(context)
        com.uacspoofer.mobile.engine.geph.GephExits.countries(geph, level).forEach {
            engineCodes.getOrPut(it.code) { mutableListOf() } += EngineMode.GEPH
        }
    }
    val codes = (byCode.keys + engineCodes.keys).distinct()
    return codes.map { CountryGroup(it, byCode[it].orEmpty().sortedBy { r -> r.pingMs ?: Long.MAX_VALUE }, engineCodes[it].orEmpty()) }
        .sortedWith(compareBy({ it.best == null }, { it.best ?: Long.MAX_VALUE }, { countryName(it.code) }))
}

private fun decodeQr(context: Context, uri: Uri): String? = runCatching {
    val opts = BitmapFactory.Options().apply { inSampleSize = 1 }
    val bitmap = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) } ?: return null
    val scaled = if (bitmap.width > 1600 || bitmap.height > 1600) {
        val f = 1600f / maxOf(bitmap.width, bitmap.height)
        android.graphics.Bitmap.createScaledBitmap(bitmap, (bitmap.width * f).toInt(), (bitmap.height * f).toInt(), true)
    } else bitmap
    val pixels = IntArray(scaled.width * scaled.height)
    scaled.getPixels(pixels, 0, scaled.width, 0, 0, scaled.width, scaled.height)
    val source = com.google.zxing.RGBLuminanceSource(scaled.width, scaled.height, pixels)
    val hints = mapOf(com.google.zxing.DecodeHintType.TRY_HARDER to true)
    val reader = com.google.zxing.MultiFormatReader()
    runCatching { reader.decode(com.google.zxing.BinaryBitmap(com.google.zxing.common.HybridBinarizer(source)), hints).text }
        .getOrElse { reader.decode(com.google.zxing.BinaryBitmap(com.google.zxing.common.GlobalHistogramBinarizer(source)), hints).text }
}.getOrNull()

@Composable
private fun SearchField(value: String, onChange: (String) -> Unit) {
    val sx = LocalSx.current
    Row(Modifier.fillMaxWidth().sxCard(sx).padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Outlined.Search, null, tint = sx.textDim)
        Spacer(Modifier.width(10.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) SText("جستجوی کشور، شهر یا کانفیگ", color = sx.textDim, size = 15.sp)
            BasicTextField(
                value = value, onValueChange = onChange, singleLine = true,
                textStyle = TextStyle(color = sx.text, fontSize = 15.sp, fontFamily = Vazir),
                cursorBrush = SolidColor(sx.accent), modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun EmptyCard(text: String) {
    val sx = LocalSx.current
    Box(Modifier.fillMaxWidth().sxCard(sx).padding(20.dp), contentAlignment = Alignment.Center) {
        SText(text, color = sx.textDim, size = 13.5.sp, maxLines = 3)
    }
}

@Composable
private fun FoxyBanner(signedIn: Boolean, onSignIn: () -> Unit) {
    val sx = LocalSx.current
    val tone = if (signedIn) sx.good else sx.warn
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(sx.radius + 6.dp)).background(tone.copy(alpha = 0.10f)).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconBox(if (signedIn) EngineMode.FOXY_FIREFOX.icon else Icons.Outlined.Info, tint = tone, size = 40.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            if (signedIn) {
                SText("فایرفاکس: وارد شده", size = 14.sp, weight = FontWeight.Bold)
                SText("کشورهای موزیلا به فهرست اضافه شدند", size = 12.sp, color = sx.textDim)
            } else {
                SText("بعد از ورود با اکانت فایرفاکس خودت، کشورهای موزیلا هم اضافه می‌شوند", size = 13.sp, maxLines = 2)
            }
        }
        if (signedIn) {
            SChip("فعال", icon = Icons.Outlined.CheckCircle, color = sx.good)
        } else {
            Box(Modifier.clip(RoundedCornerShape(12.dp)).background(sx.warn).sxClick(onSignIn).padding(horizontal = 16.dp, vertical = 8.dp)) {
                SText("ورود", size = 14.sp, weight = FontWeight.Bold, color = androidx.compose.ui.graphics.Color(0xFF2A1A00))
            }
        }
    }
}

@Composable
private fun SourceTag(row: FastRow) {
    val sx = LocalSx.current
    val color = when (row.source) {
        RowSource.RUBAH -> androidx.compose.ui.graphics.Color(0xFFF2A65A)
        RowSource.CONFIG, RowSource.SUBSCRIPTION -> androidx.compose.ui.graphics.Color(0xFF7FB2FF)
        RowSource.LIVE -> sx.accent
    }
    val icon = when (row.source) {
        RowSource.RUBAH -> EngineMode.FOXY_FIREFOX.icon
        RowSource.CONFIG -> Icons.Outlined.Key
        RowSource.SUBSCRIPTION -> Icons.Outlined.Sync
        RowSource.LIVE -> row.engine.icon
    }
    SChip(row.tag, icon = icon, color = color)
}

@Composable
private fun FastRowCard(row: FastRow, favourite: Boolean, active: Boolean, onStar: () -> Unit, onClick: () -> Unit) {
    val sx = LocalSx.current
    Row(
        Modifier.fillMaxWidth().sxCard(sx, highlight = active).sxClick(onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlagBox(row.countryCode, 28.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            val name = countryName(row.countryCode)
            SText(
                if (row.source == RowSource.CONFIG || row.source == RowSource.SUBSCRIPTION) {
                    if (name.isNotEmpty()) "$name · ${row.title}" else row.title
                } else {
                    name.ifEmpty { row.title }
                },
                size = 15.sp, weight = FontWeight.Bold,
            )
            Spacer(Modifier.height(4.dp))
            SourceTag(row)
        }
        PingPill(row.pingMs, measuring = row.measuring, failed = row.failed && row.pingMs == null)
        Spacer(Modifier.width(6.dp))
        Icon(
            if (favourite) Icons.Outlined.Star else Icons.Outlined.StarBorder, "علاقه‌مندی",
            tint = if (favourite) sx.warn else sx.textFaint,
            modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).sxClick(onStar).padding(5.dp),
        )
    }
}

@Composable
private fun BestCard(row: FastRow, onClick: () -> Unit) {
    val sx = LocalSx.current
    Row(Modifier.fillMaxWidth().sxCard(sx, highlight = true).padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBox(Icons.Outlined.Bolt)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            SText("سریع‌ترین سرور", size = 16.sp, weight = FontWeight.Bold)
            SText(listOf(countryName(row.countryCode), row.tag).filter { it.isNotEmpty() }.joinToString(" · "), size = 12.5.sp, color = sx.textDim)
        }
        PingPill(row.pingMs)
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(sx.accent).sxClick(onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Outlined.PowerSettingsNew, "اتصال", tint = sx.onAccent) }
    }
}

private fun List<FastRow>.sortedForPing(): List<FastRow> =
    sortedWith(compareBy({ it.pingMs == null }, { it.pingMs ?: Long.MAX_VALUE }))

/** A collapsible card: [header] always, the config rows only while [open]. */
@Composable
private fun ConfigGroup(
    open: Boolean,
    onToggle: () -> Unit,
    header: @Composable () -> Unit,
    rows: List<FastRow>,
    location: com.uacspoofer.mobile.simorgh.CurrentLocation,
    actions: RowActions,
    onRow: (FastRow) -> Unit,
) {
    val sx = LocalSx.current
    Column(Modifier.fillMaxWidth().sxCard(sx)) {
        Box(Modifier.fillMaxWidth().sxClick(onToggle)) { header() }
        AnimatedVisibility(open) {
            Column(Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 8.dp).clip(RoundedCornerShape(sx.radius)).background(sx.surfaceHigh.copy(alpha = 0.45f))) {
                if (rows.isEmpty()) {
                    SText("کانفیگی در این گروه نیست", size = 12.5.sp, color = sx.textDim, modifier = Modifier.padding(14.dp))
                }
                rows.forEachIndexed { i, row ->
                    if (i > 0) DividerLine()
                    ConfigRow(row, isActive(location, row), actions) { onRow(row) }
                }
            }
        }
    }
}

@Composable
private fun LooseHeader(count: Int, open: Boolean) {
    val sx = LocalSx.current
    Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBox(Icons.Outlined.Key)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            SText("کانفیگ‌های تکی", size = 15.sp, weight = FontWeight.Bold)
            SText("$count کانفیگ", size = 12.sp, color = sx.textDim)
        }
        Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (open) "بستن" else "باز کردن", tint = sx.textDim)
    }
}

/** Header of one subscription group: name, count, used/total bar, expiry, refresh and menu. */
@Composable
private fun SubscriptionHeader(
    sub: Subscription,
    count: Int,
    busy: Boolean,
    open: Boolean,
    marked: Boolean?,
    onMark: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    onRefresh: () -> Unit,
) {
    val sx = LocalSx.current
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val usage = subscriptionUsageFa(sub)
    val expiry = subscriptionExpiryFa(sub)
    Column(Modifier.fillMaxWidth().padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (marked != null) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).sxClick(onMark), contentAlignment = Alignment.Center) { MarkIcon(marked) }
            } else {
                IconBox(Icons.Outlined.Sync)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                SText(sub.name.ifBlank { "اشتراک" }, size = 15.sp, weight = FontWeight.Bold)
                SText(
                    "$count کانفیگ" + (if (sub.updatedAt > 0) " · به‌روزرسانی ${timeAgoFa(sub.updatedAt)}" else ""),
                    size = 12.sp, color = sx.textDim,
                )
            }
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(sx.surfaceHigh).sxClick { if (!busy) onRefresh() }, contentAlignment = Alignment.Center) {
                Icon(if (busy) Icons.Outlined.Sync else Icons.Outlined.Refresh, "به‌روزرسانی", tint = sx.text)
            }
            Box {
                Icon(Icons.Outlined.MoreVert, "گزینه‌ها", tint = sx.textDim, modifier = Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).sxClick { menu = true }.padding(6.dp))
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ SText("به‌روزرسانی") }, { menu = false; if (!busy) onRefresh() })
                    DropdownMenuItem({ SText("کپی لینک اشتراک") }, { menu = false; onCopy() })
                    DropdownMenuItem({ SText("حذف اشتراک", color = sx.bad) }, { menu = false; onDelete() })
                }
            }
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (open) "بستن" else "باز کردن", tint = sx.textDim)
        }
        if (busy) {
            Spacer(Modifier.height(8.dp))
            LinearProgressIndicator(Modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)), color = sx.accent, trackColor = sx.surfaceHigh)
        }
        if (usage != null || expiry != null) {
            Spacer(Modifier.height(10.dp))
            // The bar fills with what was USED (empty for a fresh plan), coloured as it runs out.
            sub.usedFraction?.let { used ->
                val tone = when { used >= 0.9f -> sx.bad; used >= 0.75f -> sx.warn; else -> sx.accent }
                LinearProgressIndicator(
                    progress = { used },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = tone, trackColor = sx.surfaceHigh,
                )
                Spacer(Modifier.height(6.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                SText(usage.orEmpty(), size = 12.sp, color = sx.textDim, modifier = Modifier.weight(1f), maxLines = 2)
                if (expiry != null) {
                    val tone = if (expiry.second) sx.warn else sx.textDim
                    Icon(Icons.Outlined.CalendarMonth, null, tint = tone, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(4.dp))
                    SText(expiry.first, size = 12.sp, color = tone)
                }
            }
        }
        if (sub.unsupportedCount > 0) {
            Spacer(Modifier.height(6.dp))
            SText(
                "${com.uacspoofer.mobile.vpn.TrafficFormat.faDigits(sub.unsupportedCount.toString())} کانفیگ این اشتراک پشتیبانی نمی‌شود و وارد نشد",
                size = 12.sp, color = sx.warn, maxLines = 2,
            )
        }
        sub.lastError?.let {
            Spacer(Modifier.height(4.dp))
            SText("آخرین به‌روزرسانی ناموفق: $it", size = 11.sp, color = sx.warn, maxLines = 2)
        }
    }
}

@Composable
private fun ConfigRow(row: FastRow, active: Boolean, actions: RowActions, onClick: () -> Unit) {
    val sx = LocalSx.current
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().background(if (active) sx.accent.copy(alpha = 0.08f) else androidx.compose.ui.graphics.Color.Transparent)
            .sxClick(onClick).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (actions.selecting) {
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { MarkIcon(row.profileId in actions.marked) }
        } else {
            IconBox(if (row.source == RowSource.SUBSCRIPTION) Icons.Outlined.Sync else Icons.Outlined.Key, size = 40.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            SText(row.title, size = 14.5.sp, weight = FontWeight.Bold)
            SText(
                listOf(countryName(row.countryCode), "Xray", if (row.source == RowSource.SUBSCRIPTION) row.tag.removeSuffix(" · Xray") else "").filter { it.isNotEmpty() }.joinToString(" · "),
                size = 12.sp, color = sx.textDim,
            )
        }
        if (row.unsupported) STag("پشتیبانی نمی‌شود", sx.bad)
        else PingPill(row.pingMs, measuring = row.measuring, failed = row.failed && row.pingMs == null)
        if (!actions.selecting) Box {
            Icon(Icons.Outlined.MoreVert, "مدیریت", tint = sx.textDim, modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).sxClick { menu = true }.padding(6.dp))
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ SText("کپی کانفیگ") }, { menu = false; actions.onCopy(row.profileId) })
                DropdownMenuItem({ SText("ویرایش") }, { menu = false; actions.onEdit(row.profileId) })
                DropdownMenuItem({ SText("حذف", color = sx.bad) }, { menu = false; actions.onDelete(row) })
            }
        }
    }
}

/** Per-row config actions of the «اشتراک خصوصی» tab. */
private class RowActions(
    val selecting: Boolean,
    val marked: Set<String>,
    val onCopy: (String) -> Unit,
    val onEdit: (String) -> Unit,
    val onDelete: (FastRow) -> Unit,
)

@Composable
private fun MarkIcon(on: Boolean) {
    val sx = LocalSx.current
    Icon(
        if (on) Icons.Outlined.CheckCircle else Icons.Outlined.RadioButtonUnchecked,
        if (on) "انتخاب‌شده" else "انتخاب‌نشده",
        tint = if (on) sx.accent else sx.textFaint,
        modifier = Modifier.size(24.dp),
    )
}

@Composable
private fun CountryCard(
    g: CountryGroup,
    favourite: Boolean,
    open: Boolean,
    onToggle: () -> Unit,
    onStar: () -> Unit,
    onRow: (FastRow) -> Unit,
    onEngine: (EngineMode) -> Unit,
) {
    val sx = LocalSx.current
    Column(Modifier.fillMaxWidth().sxCard(sx)) {
        Row(Modifier.fillMaxWidth().sxClick(onToggle).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            FlagBox(g.code, 28.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                SText(countryName(g.code), size = 15.sp, weight = FontWeight.Bold)
                SText("${g.count} مسیر", size = 12.sp, color = sx.textDim)
            }
            if (g.best != null) PingPill(g.best)
            Icon(
                if (favourite) Icons.Outlined.Star else Icons.Outlined.StarBorder, "علاقه‌مندی",
                tint = if (favourite) sx.warn else sx.textFaint,
                modifier = Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).sxClick(onStar).padding(5.dp),
            )
            Icon(if (open) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null, tint = sx.textDim)
        }
        AnimatedVisibility(open) {
            Column(Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, bottom = 10.dp).clip(RoundedCornerShape(sx.radius)).background(sx.surfaceHigh.copy(alpha = 0.5f))) {
                g.items.forEachIndexed { i, row ->
                    if (i > 0) DividerLine()
                    Row(Modifier.fillMaxWidth().sxClick { onRow(row) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.Place, null, tint = sx.textDim, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        SText(if (row.source == RowSource.RUBAH) "موزیلا" else row.title, size = 14.sp, modifier = Modifier.weight(1f))
                        SChip(row.engine.fa)
                        Spacer(Modifier.width(6.dp))
                        PingPill(row.pingMs, measuring = row.measuring)
                    }
                }
                g.engineOnly.forEach { engine ->
                    if (g.items.isNotEmpty() || engine != g.engineOnly.first()) DividerLine()
                    Row(Modifier.fillMaxWidth().sxClick { onEngine(engine) }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(engine.icon, null, tint = sx.textDim, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(8.dp))
                        SText("خروجی ${engine.fa}", size = 14.sp, modifier = Modifier.weight(1f))
                        SText("پینگ بعد از اتصال", size = 11.5.sp, color = sx.textFaint)
                    }
                }
            }
        }
    }
}
