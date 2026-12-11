package com.uacspoofer.mobile.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Bolt
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.LockOpen
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.zIndex
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.currentStateAsState
import com.uacspoofer.mobile.core.ConnectionState
import com.uacspoofer.mobile.core.ConnectionStateStore
import com.uacspoofer.mobile.engine.EngineMode
import com.uacspoofer.mobile.engine.foxy.FoxyStatusStore
import com.uacspoofer.mobile.engine.pow.PowEngineStore
import com.uacspoofer.mobile.engine.pow.PowStatusStore
import com.uacspoofer.mobile.engine.tor.TorStatusStore
import com.uacspoofer.mobile.profiles.ProfileStore
import com.uacspoofer.mobile.vpn.TrafficStatsStore
import com.uacspoofer.mobile.simorgh.CurrentLocation
import com.uacspoofer.mobile.simorgh.ExitIpChecker
import com.uacspoofer.mobile.simorgh.ExitPhase
import com.uacspoofer.mobile.simorgh.LocationState
import com.uacspoofer.mobile.simorgh.ProtectedTimeStore
import com.uacspoofer.mobile.simorgh.RecentLocations
import com.uacspoofer.mobile.simorgh.RecentLocation
import com.uacspoofer.mobile.simorgh.SmartLocation
import com.uacspoofer.mobile.simorgh.WgCandidate
import com.uacspoofer.mobile.simorgh.SelectionActions
import com.uacspoofer.mobile.simorgh.SimorghRuntime
import com.uacspoofer.mobile.simorgh.Target
import com.uacspoofer.mobile.simorgh.auto.AutoConnector
import com.uacspoofer.mobile.simorgh.auto.AutoEngineStore
import com.uacspoofer.mobile.simorgh.countryName
import com.uacspoofer.mobile.simorgh.engineDisplayName
import com.uacspoofer.mobile.simorgh.servers.FastestRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Home, ExpressVPN layout: hero with three arcs and the power button, the status line, the
 * selected location, smart/recent shortcuts, the map with the exit IP, protection time and
 * the engine in use. Every card collects only what it shows, so a ticking value (the session
 * clock, a ping) recomposes one Text, never the list. Nothing here updates every second
 * except the clock while connected.
 */
@Composable
fun HomeTab(
    state: ConnectionState,
    onPrimary: () -> Unit,
    onConnect: () -> Unit,
    onOpenLocations: () -> Unit,
    onOpenEngines: () -> Unit,
    contentPadding: PaddingValues,
    topInset: Dp = 0.dp,
) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val prefs by remember(context) { ShellPrefsStore.get(context) }.prefsFlow.collectAsStateWithLifecycle()
    val location by LocationState.current.collectAsStateWithLifecycle()
    val cards = remember(prefs.cards, prefs.hidden) { prefs.cards.filterNot { it in prefs.hidden } }
    val listState = rememberLazyListState()
    val gap = if (sx.compact) 10.dp else 12.dp
    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(gap),
    ) {
        item(key = "hero", contentType = "hero") {
            HomeHero(state, topInset, onPrimary, prefs.lightDance) { ShellPrefsStore.get(context).toggleTheme() }
        }
        item(key = "status", contentType = "status") { StatusLine(state, location) }
        var i = 0
        while (i < cards.size) {
            val card = cards[i]
            val next = cards.getOrNull(i + 1)
            val pair = (card == HomeCard.TIME && next == HomeCard.ENGINE) || (card == HomeCard.ENGINE && next == HomeCard.TIME) ||
                (card == HomeCard.USAGE && next == HomeCard.AUTOCONNECT) || (card == HomeCard.AUTOCONNECT && next == HomeCard.USAGE)
            if (pair && next != null) {
                item(key = "pair-${card.name}", contentType = "pair") {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        Box(Modifier.weight(1f)) { HomeCardContent(card, state, location, listState, onConnect, onOpenLocations, onOpenEngines) }
                        Box(Modifier.weight(1f)) { HomeCardContent(next, state, location, listState, onConnect, onOpenLocations, onOpenEngines) }
                    }
                }
                i += 2
            } else {
                item(key = card.name, contentType = card.name) {
                    Box(Modifier.padding(horizontal = 16.dp)) {
                        HomeCardContent(card, state, location, listState, onConnect, onOpenLocations, onOpenEngines)
                    }
                }
                i += 1
            }
        }
    }
}

@Composable
private fun HomeCardContent(
    card: HomeCard,
    state: ConnectionState,
    location: CurrentLocation,
    listState: LazyListState,
    onConnect: () -> Unit,
    onOpenLocations: () -> Unit,
    onOpenEngines: () -> Unit,
) {
    when (card) {
        HomeCard.LOCATION -> LocationCard(state, location, onOpenLocations)
        HomeCard.SHORTCUTS -> ShortcutTiles(onConnect)
        HomeCard.MAP -> MapCard(location, listState)
        HomeCard.TIME -> ProtectedCard()
        HomeCard.LIVE -> LiveDanceCard(state)
        HomeCard.ENGINE -> EngineCard(state, location, onOpenEngines)
        HomeCard.USAGE -> UsageCard()
        HomeCard.AUTOCONNECT -> AutoConnectCard()
    }
}

// ---------------------------------------------------------------- hero + status

@Composable
private fun HomeHero(state: ConnectionState, topInset: Dp, onPrimary: () -> Unit, lightDance: Boolean, onToggleTheme: () -> Unit) {
    val sx = LocalSx.current
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth()) {
        // Proportions of the approved mockup (412 dp wide): visible hero 238, button 118.
        // The button is centred on the hero's bottom edge and drawn as a sibling ABOVE the
        // (clipped) hero layer, inside a box tall enough for the whole circle.
        val heroH = (maxWidth * 0.578f).coerceAtLeast(topInset + 150.dp)
        val button = (maxWidth * 0.29f).coerceIn(104.dp, 132.dp)
        val ring = button + 14.dp
        Box(Modifier.fillMaxWidth().height(heroH + ring / 2)) {
            HeroArcs(state, Modifier.fillMaxWidth().height(heroH))
            // App name, top centre of the hero.
            Row(
                Modifier.align(Alignment.TopCenter).padding(top = topInset + 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                androidx.compose.foundation.Image(
                    androidx.compose.ui.res.painterResource(com.uacspoofer.mobile.R.drawable.brand_logo), null,
                    Modifier.size(30.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)),
                )
                Spacer(Modifier.width(8.dp))
                SText("MooshVpn", size = 19.sp, weight = FontWeight.Bold, color = sx.text)
            }
            RoundIconButtonFlat(
                Icons.Outlined.Palette,
                onToggleTheme,
                Modifier.align(Alignment.TopEnd).padding(top = topInset + 8.dp, end = 10.dp),
                "تغییر پوسته",
            )
            // «رقص نور»: canary-yellow ring before connect, a per-second rainbow ring after.
            Box(Modifier.align(Alignment.BottomCenter).zIndex(2f)) {
                val dancePhase = rememberDancePhase(lightDance && sx.anim != AnimLevel.OFF)
                PowerButton(
                    state = state,
                    diameter = button,
                    onClick = onPrimary,
                    modifier = Modifier.align(Alignment.Center),
                )
                DanceRing(
                    enabled = lightDance,
                    connected = state == ConnectionState.CONNECTED,
                    phase = dancePhase,
                    modifier = Modifier.size(ring + 12.dp).align(Alignment.Center),
                )
            }
        }
    }
}

@Composable
private fun StatusLine(state: ConnectionState, location: CurrentLocation) {
    val sx = LocalSx.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).heightIn(min = 52.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        when (state) {
            ConnectionState.CONNECTED -> Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.Lock, null, tint = sx.text, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                SText("محافظت شده", size = 19.sp, weight = FontWeight.SemiBold)
                SText("  |  ", size = 19.sp, color = sx.textDim)
                SessionClock()
            }
            ConnectionState.CONNECTING -> {
                SText("در حال اتصال…", size = 19.sp, weight = FontWeight.SemiBold)
                Spacer(Modifier.height(4.dp))
                ConnectStep(location)
            }
            ConnectionState.DISCONNECTING -> SText("در حال قطع اتصال…", size = 19.sp, weight = FontWeight.SemiBold, color = sx.textDim)
            ConnectionState.ERROR -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.LockOpen, null, tint = sx.bad, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    SText("اتصال برقرار نشد", size = 19.sp, weight = FontWeight.SemiBold, color = sx.bad)
                }
                val hint by ConnectionStateStore.errorHint.collectAsStateWithLifecycle()
                SText(hint ?: "دوباره لمس کنید یا موتور دیگری انتخاب کنید", size = 13.sp, color = sx.textDim)
            }
            ConnectionState.DISCONNECTED -> Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.LockOpen, null, tint = if (sx.light) Color(0xFF9A3B36) else sx.bad, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                SText("محافظت نشده", size = 19.sp, weight = FontWeight.SemiBold, color = if (sx.light) Color(0xFF9A3B36) else sx.bad)
            }
        }
    }
}

/**
 * HH:MM:SS of the running session. The only per-second update on home, and only this Text.
 * Anchored to [ConnectionStateStore.connectedSinceMs]: the time the session first connected,
 * kept across in-session reconnects and screen changes (it is not composable state).
 */
@Composable
private fun SessionClock() {
    val start by ConnectionStateStore.connectedSinceMs.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(start, lifecycle) {
        // Disconnected: nothing to count, so no per-second recomposition at all. In the
        // background (or with the screen off) the clock does not tick either; it reads the
        // real time again the moment the app is visible.
        if (start <= 0) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            while (true) {
                now = System.currentTimeMillis()
                delay(1_000L - now % 1_000L)
            }
        }
    }
    SText(sessionClockText(start, now), size = 19.sp, weight = FontWeight.SemiBold, ltr = true)
}

@Composable
private fun ConnectStep(location: CurrentLocation) {
    val sx = LocalSx.current
    val auto by AutoConnector.progress.collectAsStateWithLifecycle()
    val engine = auto.engine ?: location.engine
    val tor = TorStatusStore.status.collectAsStateWithLifecycle().value
    val pow = PowStatusStore.status.collectAsStateWithLifecycle().value
    val foxy = FoxyStatusStore.status.collectAsStateWithLifecycle().value
    val direct = com.uacspoofer.mobile.engine.direct.DirectStatusStore.status.collectAsStateWithLifecycle().value
    val wg = com.uacspoofer.mobile.engine.wireguard.WgStatusStore.status.collectAsStateWithLifecycle().value
    val geph = com.uacspoofer.mobile.engine.geph.GephStatusStore.status.collectAsStateWithLifecycle().value
    // Which step the engine is on right now, so the user sees it is still working.
    val (percent, step) = when {
        engine.isTor -> tor.bootstrapPercent to tor.detail
        engine.isPow -> pow.progressPercent to pow.detail
        engine.isFoxy -> 0 to foxy.detail
        engine.isDirect -> direct.progressPercent to direct.detail
        engine.isWireGuard -> 0 to wg.detail
        engine.isGeph -> geph.progress to geph.detail
        else -> 0 to ""
    }
    var seconds by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(1_000L)
            seconds += 1
        }
    }
    val text = buildString {
        append(engineName(engine))
        if (auto.active && auto.total > 1) append(" · ${auto.index} از ${auto.total}")
        if (percent > 0) append(" · $percent٪")
        append(" · $seconds ثانیه")
    }
    SText(text, size = 13.sp, color = sx.textDim)
    val stepLine = step.lineSequence().firstOrNull().orEmpty().trim().take(60)
    if (stepLine.isNotEmpty()) SText(stepLine, size = 12.sp, color = sx.textDim)
    if (seconds >= 5) SText("لطفاً صبر کنید؛ اتصال در ایران ممکن است تا یک دقیقه طول بکشد.", size = 12.sp, color = sx.textDim)
}

/** Real engine name, with the PoW exit mode resolved (Cloudflare WARP / Psiphon / both). */
@Composable
internal fun engineName(engine: EngineMode): String {
    if (engine != EngineMode.UAC_POW) return engineDisplayName(engine)
    val context = LocalContext.current
    val pow by remember(context) { PowEngineStore.get(context) }.settings.collectAsStateWithLifecycle()
    return engineDisplayName(engine, pow.exitMode)
}

// ---------------------------------------------------------------- cards

private fun placeLabel(code: String, city: String?): String {
    val country = countryName(code)
    return if (!city.isNullOrBlank() && country.isNotEmpty()) "$country - $city" else country
}

@Composable
private fun LocationCard(state: ConnectionState, location: CurrentLocation, onOpenLocations: () -> Unit) {
    val sx = LocalSx.current
    val code = location.stickyCode
    val mismatch = location.exitMismatchCode
    val city = location.exit.city.takeIf { location.exitVerified && it.isNotBlank() && mismatch.isEmpty() }
    val context = LocalContext.current
    val pow by remember(context) { PowEngineStore.get(context) }.settings.collectAsStateWithLifecycle()
    val home by ExitIpChecker.home.collectAsStateWithLifecycle()
    val warp = state == ConnectionState.CONNECTED &&
        SmartLocation.isWarpHomeExit(location.engine, pow.exitMode, location.displayCode, home.countryCode)
    val smart = code.isEmpty() || warp
    val title: String
    val subtitle: String
    when {
        warp -> { title = SmartLocation.WARP_LABEL; subtitle = "مکان فعلی · خروجی Cloudflare" }
        location.selection.countryless && smart -> { title = "مستقیم (بدون سرور)"; subtitle = engineName(location.engine) }
        smart && location.selection.engine.isXray && location.selection.profileName.isNotBlank() && !location.selection.autoEngine -> {
            title = location.selection.profileName; subtitle = "کانفیگ انتخاب‌شده"
        }
        smart -> { title = "سریع‌ترین مکان"; subtitle = "مکان هوشمند" }
        mismatch.isNotEmpty() -> { title = placeLabel(code, null); subtitle = "مکان انتخاب‌شده · خروجی واقعی: ${countryName(mismatch)}" }
        else -> { title = placeLabel(code, city); subtitle = if (state == ConnectionState.CONNECTED && !location.showingSelection) "مکان فعلی" else "مکان انتخاب‌شده" }
    }
    val dance = LocalLightDance.current
    DanceCard(dance.phase, Modifier.fillMaxWidth(), cornerDp = sx.radius, enabled = dance.enabled) {
    Row(
        Modifier.fillMaxWidth().sxCard(sx).sxClick(onOpenLocations).padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (smart) {
            Icon(Icons.Outlined.Public, null, tint = sx.text, modifier = Modifier.size(28.dp))
        } else {
            FlagBox(code, 24.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            SText(subtitle, size = 12.5.sp, color = sx.textDim)
            SText(title, size = 17.sp, weight = FontWeight.Bold)
        }
        if (state == ConnectionState.DISCONNECTED || state == ConnectionState.ERROR) {
            SText("تغییر", size = 15.sp, weight = FontWeight.Bold, color = sx.accent)
        } else {
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = sx.textDim, modifier = Modifier.size(24.dp))
        }
    }
    }
}

/**
 * What «مکان اخیر» shows: the place used BEFORE the current connection. While connected the
 * newest entry is the current session, so it is skipped; disconnected, the newest entry is the
 * previous connection. Never empty when there was one: an exit in the user's own country (WARP,
 * Direct) is named by its engine instead of the home country.
 */
internal data class RecentPlace(val code: String, val title: String, val entry: RecentLocation)

internal fun recentPlace(
    items: List<RecentLocation>,
    homeCode: String,
    connected: Boolean = false,
    engineLabel: (EngineMode) -> String = { engineDisplayName(it) },
): RecentPlace? {
    val home = homeCode.uppercase()
    val previous = if (connected) items.drop(1) else items
    val r = previous.firstOrNull() ?: return null
    val exit = r.countryCode.uppercase().takeIf { it.length == 2 && it != home }
    val picked = r.selectedCode.uppercase().takeIf { it.length == 2 && it != home }
    val code = if (r.engine == EngineMode.UAC_DIRECT) null else exit ?: picked
    return when {
        code != null -> RecentPlace(code, countryName(code).ifEmpty { code }, r)
        r.profileName.isNotBlank() -> RecentPlace("", r.profileName, r)
        r.engine == EngineMode.UAC_DIRECT -> RecentPlace("", "مستقیم (بدون سرور)", r)
        else -> RecentPlace("", engineLabel(r.engine), r)
    }
}

@Composable
private fun ShortcutTiles(onConnect: () -> Unit) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val fastest by FastestRepository.state.collectAsStateWithLifecycle()
    val recent by remember(context) { RecentLocations.get(context) }.items.collectAsStateWithLifecycle()
    val home by ExitIpChecker.home.collectAsStateWithLifecycle()
    val location by LocationState.current.collectAsStateWithLifecycle()
    val pow by remember(context) { PowEngineStore.get(context) }.settings.collectAsStateWithLifecycle()
    val wgLib by remember(context) { com.uacspoofer.mobile.engine.wireguard.WgTunnelStore.get(context) }.library.collectAsStateWithLifecycle()
    val engine = location.engine
    val autoEngine = location.selection.autoEngine && !location.live
    val smart = remember(fastest, engine, autoEngine, wgLib, pow.exitMode, home.countryCode) {
        SmartLocation.pick(
            engine = engine,
            autoEngine = autoEngine,
            rows = fastest.rows,
            wgTunnels = wgLib.tunnels.map { t -> WgCandidate(t.id, t.countryCode.orEmpty(), t.name, wgLib.results[t.id]?.takeIf { it.ok }?.latencyMs) },
            powExit = pow.exitMode,
            homeCode = home.countryCode,
            countryLabel = { countryName(it) },
        )
    }
    val connected = ConnectionStateStore.state.collectAsStateWithLifecycle().value == ConnectionState.CONNECTED
    val last = remember(recent, home.countryCode, connected) { recentPlace(recent, home.countryCode, connected) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (sx.compact) 10.dp else 12.dp)) {
        ShortcutTile(
            title = "مکان هوشمند",
            icon = Icons.Outlined.Bolt,
            code = smart?.code,
            value = smart?.title ?: "یافتن سریع‌ترین",
            detail = smart?.detail,
            accentValue = smart != null,
            modifier = Modifier.weight(1f),
        ) {
            if (smart != null) SelectionActions.apply(context, smart.target, onConnect) else FastestRepository.pingAll(context)
        }
        ShortcutTile(
            title = "مکان اخیر",
            icon = Icons.Outlined.Schedule,
            code = last?.code,
            value = last?.title ?: "هنوز اتصالی نیست",
            detail = last?.let { l -> engineDisplayName(l.entry.engine).takeIf { it != l.title } },
            accentValue = last != null,
            modifier = Modifier.weight(1f),
        ) {
            last?.entry?.let { SelectionActions.apply(context, Target(it.engine, it.selectedCode, it.profileId), onConnect) }
        }
    }
}

@Composable
private fun ShortcutTile(
    title: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    code: String?,
    value: String,
    detail: String?,
    accentValue: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val sx = LocalSx.current
    Column(modifier.height(if (sx.compact) 100.dp else 108.dp).sxCard(sx).sxClick(onClick).padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = sx.accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            SText(title, size = 13.sp, color = sx.textDim, weight = FontWeight.Medium, modifier = Modifier.weight(1f))
        }
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!code.isNullOrEmpty()) {
                FlagBox(code, 22.dp)
                Spacer(Modifier.width(8.dp))
            }
            Column(Modifier.weight(1f)) {
                SText(value, size = 16.sp, weight = FontWeight.Bold, color = if (accentValue) sx.text else sx.textDim)
                if (!detail.isNullOrEmpty()) SText(detail, size = 11.5.sp, color = sx.textDim, ltr = true)
            }
        }
    }
}

@Composable
private fun MapCard(location: CurrentLocation, listState: LazyListState) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val home by ExitIpChecker.home.collectAsStateWithLifecycle()
    val connected = location.connection == ConnectionState.CONNECTED
    val focus = if (connected) location.displayCode.ifEmpty { home.countryCode } else home.countryCode.ifEmpty { location.displayCode }
    val view = remember(focus, home.countryCode, connected) { MapView(focus = focus.uppercase(), home = home.countryCode.uppercase(), connected = connected) }
    // The country shown in the tooltip lights up: accent while protected, a muted warning tint while not.
    val highlight = remember(sx, connected) {
        if (connected) androidx.compose.ui.graphics.lerp(sx.mapLand, sx.accent, if (sx.light) 0.42f else 0.55f)
        else androidx.compose.ui.graphics.lerp(sx.mapLand, sx.bad, if (sx.light) 0.22f else 0.35f)
    }
    // Animate only while it can be seen: resumed (screen on, app in front) and not scrolling.
    val lifecycle by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val scrolling by remember(listState) { derivedStateOf { listState.isScrollInProgress } }
    val active = lifecycle.isAtLeast(Lifecycle.State.RESUMED) && !scrolling
    Box(Modifier.fillMaxWidth().height(if (sx.compact) 150.dp else 168.dp).sxCard(sx).background(sx.mapSea)) {
        WorldMapCanvas(view, mapMotionFor(sx.anim, sx.mapAnim), active, Modifier.fillMaxSize(), dotColor = sx.accent, highlight = highlight)
        MapTooltip(location, home.ip, home.countryCode, home.city, Modifier.align(Alignment.Center).padding(start = 40.dp)) {
            SimorghRuntime.recheckExit(context)
        }
    }
}

@Composable
private fun MapTooltip(location: CurrentLocation, homeIp: String, homeCode: String, homeCity: String, modifier: Modifier, onRefresh: () -> Unit) {
    val sx = LocalSx.current
    val exit = location.exit
    val connected = location.connection == ConnectionState.CONNECTED
    val code = if (connected) location.displayCode else homeCode
    val context = LocalContext.current
    val pow by remember(context) { PowEngineStore.get(context) }.settings.collectAsStateWithLifecycle()
    val warp = connected && SmartLocation.isWarpHomeExit(location.engine, pow.exitMode, code, homeCode)
    val city = if (connected) exit.city.takeIf { location.exitVerified && it.isNotBlank() } else homeCity.takeIf { it.isNotBlank() }
    val ip = when {
        exit.phase == ExitPhase.CHECKING -> "…"
        connected && location.exitVerified -> exit.ip
        !connected && homeIp.isNotBlank() -> homeIp
        !connected && exit.known && !exit.viaTunnel -> exit.ip
        else -> "—"
    }
    Column(
        modifier
            .widthIn(min = 150.dp, max = 230.dp)
            .sxCard(sx, RoundedCornerShape(10.dp))
            .then(if (sx.light) Modifier else Modifier.background(sx.surfaceHigh))
            .sxClick(onRefresh)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        SText(if (warp) SmartLocation.WARP_LABEL else placeLabel(code, city).ifEmpty { if (connected) "سریع‌ترین مکان" else "مکان شما" }, size = 13.sp, weight = FontWeight.SemiBold)
        Spacer(Modifier.height(2.dp))
        SText(if (connected) "IP شما" else "IP فعلی (محافظت نشده)", size = 11.sp, color = sx.textDim)
        SText(ip, size = 14.sp, weight = FontWeight.Bold, color = if (connected) sx.accent else sx.bad, ltr = true, latin = true)
    }
}

@Immutable
private data class Bars(val values: List<Float>)

@Composable
private fun WeekBars(bars: Bars, modifier: Modifier = Modifier) {
    val sx = LocalSx.current
    val on = sx.accent
    val off = sx.stroke
    Box(
        modifier.width(64.dp).height(30.dp).drawWithCache {
            val n = bars.values.size.coerceAtLeast(1)
            val gap = 3.dp.toPx()
            val bw = (size.width - gap * (n - 1)) / n
            val radius = CornerRadius(2.dp.toPx())
            val minH = 6.dp.toPx()
            onDrawBehind {
                // Oldest on the left, today on the right (numbers read LTR, like the mockup).
                bars.values.forEachIndexed { i, v ->
                    val h = if (v <= 0f) size.height else (v.coerceIn(0f, 1f) * size.height).coerceAtLeast(minH)
                    drawRoundRect(if (v > 0f) on else off, Offset(i * (bw + gap), size.height - h), Size(bw, h), radius)
                }
            }
        },
    )
}

@Composable
private fun ProtectedCard() {
    val context = LocalContext.current
    val sx = LocalSx.current
    val data by remember(context) { ProtectedTimeStore.get(context) }.days.collectAsStateWithLifecycle()
    // Recomputed once a minute while a session runs; nothing else ticks here.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(data.sessionStartMs) {
        now = System.currentTimeMillis()
        while (data.sessionStartMs > 0) {
            delay(60_000L)
            now = System.currentTimeMillis()
        }
    }
    val days = remember(data, now / 60_000L) { data.lastDays(now) }
    val max = remember(days) { days.maxOf { it.second }.coerceAtLeast(60L) }
    val week = remember(days) { days.sumOf { it.second } }
    Column(Modifier.fillMaxWidth().height(96.dp).sxCard(sx).padding(horizontal = 14.dp, vertical = 12.dp)) {
        SText("زمان محافظت", size = 13.sp, color = sx.textDim)
        Spacer(Modifier.weight(1f))
        Row(verticalAlignment = Alignment.Bottom) {
            Column(Modifier.weight(1f)) {
                SText(formatDurationShortFa(week), size = 15.sp, weight = FontWeight.Bold)
                SText("این هفته", size = 11.sp, color = sx.textDim)
            }
            WeekBars(remember(days, max) { Bars(days.map { it.second.toFloat() / max }) })
        }
    }
}

@Composable
private fun EngineCard(state: ConnectionState, location: CurrentLocation, onOpenEngines: () -> Unit) {
    val context = LocalContext.current
    val sx = LocalSx.current
    val auto by remember(context) { AutoEngineStore.get(context) }.settings.collectAsStateWithLifecycle()
    val live = state == ConnectionState.CONNECTED || state == ConnectionState.CONNECTING
    val engine = location.engine
    val base = if (auto.enabled && !live) "Auto" else engineName(engine)
    val protocol by produceState("", engine, location.selection.profileId, live) {
        value = if (!engine.isXray || location.selection.profileId.isEmpty()) {
            ""
        } else {
            withContext(Dispatchers.IO) {
                runCatching {
                    ProfileStore(context).snapshot().allProfiles.firstOrNull { it.id == location.selection.profileId }?.protocol?.wireName?.uppercase()
                }.getOrNull().orEmpty()
            }
        }
    }
    val dance = LocalLightDance.current
    DanceCard(dance.phase, Modifier.fillMaxWidth(), cornerDp = sx.radius, enabled = dance.enabled) {
    Column(Modifier.fillMaxWidth().height(96.dp).sxCard(sx).sxClick(onOpenEngines).padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            SText("موتور اتصال · پروتکل", size = 13.sp, color = sx.textDim, modifier = Modifier.weight(1f))
            Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, null, tint = sx.textDim, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.weight(1f))
        SText(if (state == ConnectionState.CONNECTED) "متصل با:" else if (auto.enabled) "انتخاب:" else "موتور:", size = 11.sp, color = sx.textDim)
        SText(if (protocol.isNotEmpty()) "$base · $protocol" else base, size = 14.5.sp, weight = FontWeight.Bold, ltr = true)
    }
    }
}

/** Optional (hidden by default): data usage now lives on the profile tab's usage page. */
@Composable
private fun UsageCard() {
    val context = LocalContext.current
    val sx = LocalSx.current
    val usage by remember(context) { com.uacspoofer.mobile.vpn.DailyTrafficStore.get(context) }.usage.collectAsStateWithLifecycle()
    // DailyTrafficStore ticks with traffic; only the derived total is shown, so recomposition
    // stops at this card and only when today's total really changes.
    val today by remember { derivedStateOf { usage.firstOrNull { it.epochDay == com.uacspoofer.mobile.vpn.DailyTrafficStore.today() }?.totalBytes ?: 0L } }
    val (v, u) = formatBytesFa(today)
    Column(Modifier.fillMaxWidth().height(96.dp).sxCard(sx).padding(horizontal = 14.dp, vertical = 12.dp)) {
        SText("مصرف داده", size = 13.sp, color = sx.textDim)
        Spacer(Modifier.weight(1f))
        SText("$v $u", size = 15.sp, weight = FontWeight.Bold)
        SText("امروز", size = 11.sp, color = sx.textDim)
    }
}

/** Optional (hidden by default): the switches also live in settings. */
@Composable
private fun AutoConnectCard() {
    val context = LocalContext.current
    val sx = LocalSx.current
    val guard = remember(context) { com.uacspoofer.mobile.settings.NetworkGuardStore.get(context) }
    val g by guard.settings.collectAsStateWithLifecycle()
    Row(Modifier.fillMaxWidth().height(96.dp).sxCard(sx).padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            SText("اتصال خودکار", size = 13.sp, color = sx.textDim)
            SText(if (g.autoConnect) "روشن" else "خاموش", size = 15.sp, weight = FontWeight.Bold)
        }
        SToggle(g.autoConnect, { runCatching { guard.setAutoConnect(it) } })
    }
}

/** "18 ساعت" / "45 دقیقه" for the week total. */
internal fun formatDurationShortFa(seconds: Long): String {
    val s = seconds.coerceAtLeast(0L)
    val h = s / 3600
    val m = (s % 3600) / 60
    return when {
        h > 0 -> "$h ساعت"
        m > 0 -> "$m دقیقه"
        else -> "۰ دقیقه"
    }
}

@Composable
internal fun RoundIconButtonFlat(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    description: String? = null,
    tint: androidx.compose.ui.graphics.Color = LocalSx.current.text,
    iconSize: androidx.compose.ui.unit.Dp = 26.dp,
) {
    Box(modifier.size(48.dp).clip(CircleShape).sxClick(onClick), contentAlignment = Alignment.Center) {
        Icon(icon, description, tint = tint, modifier = Modifier.size(iconSize))
    }
}

/**
 * Live card: download and upload rates with a rainbow halo and the «موج دریا» graph, its
 * colour stepping once per second. Hidden by default; the user adds it from Personalize.
 */
@Composable
private fun LiveDanceCard(state: ConnectionState) {
    val sx = LocalSx.current
    val dance = LocalLightDance.current
    val stats by TrafficStatsStore.stats.collectAsStateWithLifecycle()
    val down = stats.downloadBytesPerSecond
    val up = stats.uploadBytesPerSecond
    DanceCard(dance.phase, Modifier.fillMaxWidth(), cornerDp = sx.radius, enabled = dance.enabled) {
        Column(Modifier.fillMaxWidth().sxCard(sx).padding(horizontal = 14.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SText("دانلود و آپلود", size = 13.sp, color = sx.textDim, modifier = Modifier.weight(1f))
                SText(
                    if (state == ConnectionState.CONNECTED) "رقص نور روشن" else "رقص نور",
                    size = 11.sp,
                    color = if (state == ConnectionState.CONNECTED) sx.accent else sx.textFaint,
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Column(Modifier.weight(1f)) {
                    SText(fmtRate(down), size = 18.sp, weight = FontWeight.Bold, color = rainbowColor(dance.phase.value), ltr = true)
                    SText("دانلود", size = 11.sp, color = sx.textDim)
                }
                Column(Modifier.weight(1f)) {
                    SText(fmtRate(up), size = 18.sp, weight = FontWeight.Bold, color = rainbowColor(dance.phase.value + 0.5f), ltr = true)
                    SText("آپلود", size = 11.sp, color = sx.textDim)
                }
            }
            if (dance.wave) {
                Spacer(Modifier.height(8.dp))
                LightDanceWave(
                    phase = dance.phase,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    downloadBps = down,
                    uploadBps = up,
                )
            }
        }
    }
}

/** "1.2 MB/s" from a byte-per-second rate. */
private fun fmtRate(bytesPerSecond: Long): String {
    val v = bytesPerSecond.coerceAtLeast(0L).toDouble()
    return when {
        v >= 1_073_741_824.0 -> String.format(java.util.Locale.US, "%.1f GB/s", v / 1_073_741_824.0)
        v >= 1_048_576.0 -> String.format(java.util.Locale.US, "%.1f MB/s", v / 1_048_576.0)
        v >= 1_024.0 -> String.format(java.util.Locale.US, "%.0f KB/s", v / 1_024.0)
        else -> "${v.toLong()} B/s"
    }
}
