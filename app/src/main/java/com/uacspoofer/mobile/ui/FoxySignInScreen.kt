package com.uacspoofer.mobile.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.uacspoofer.mobile.engine.foxy.ControlPlaneHttp
import com.uacspoofer.mobile.engine.foxy.FastlyChallengeSolver
import com.uacspoofer.mobile.engine.foxy.FirefoxAccountHeaders
import com.uacspoofer.mobile.engine.foxy.FoxyAccount
import com.uacspoofer.mobile.engine.foxy.FoxyErrors
import com.uacspoofer.mobile.engine.foxy.MozillaBrowserLogin
import com.uacspoofer.mobile.engine.foxy.MozillaReach
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.uacspoofer.mobile.ui.theme.UacColors
import java.lang.ref.WeakReference
import org.json.JSONObject

/*
 * Firefox account sign-in, adapted from Vauth/FoxyVPN BrowserLoginScreen (MIT).
 *
 * How it works: Mozilla's own accounts.firefox.com page runs in a WebView in the
 * Firefox-desktop "WebChannel" context. The user types their email, password and any
 * verification / two-step code on Mozilla's page; MooshVpn never sees the password. When
 * Mozilla finishes, the page sends `fxaccounts:login` over the WebChannel with a session
 * token; MooshVpn exchanges it for OAuth tokens scoped to the VPN and destroys the session.
 */
private const val FXA_CHANNEL_ID = "account_updates"
private const val CMD_FXA_STATUS = "fxaccounts:fxa_status"
private const val CMD_CAN_LINK_ACCOUNT = "fxaccounts:can_link_account"
private const val CMD_LOGIN = "fxaccounts:login"
private val SESSION_TOKEN_HEX = Regex("^[0-9a-f]{64}$")

/**
 * Mozilla's pages (and the Fastly "Client Challenge" in front of them) follow
 * prefers-color-scheme. In the app's dark theme the challenge page is an empty #1b1b1f page
 * while its script runs, which looked like a black screen. Force their light theme.
 */
internal const val FORCE_LIGHT_JS =
    "(function(){try{var r=document.documentElement;if(r){r.setAttribute('data-theme','light');r.style.colorScheme='light';}}catch(e){}})();"

/** True when the page is Fastly's bot check in front of accounts.firefox.com. */
internal fun isFastlyChallengeTitle(title: String?): Boolean = title?.trim()?.equals("Client Challenge", ignoreCase = true) == true

/** How long the challenge may run with the Firefox user agent before retrying with the WebView's own. */
internal const val CHALLENGE_UA_FALLBACK_MS = 12_000L

private fun isMozillaAccountsHost(host: String?): Boolean {
    val h = host?.lowercase() ?: return false
    return h == "accounts.firefox.com" || h.endsWith(".firefox.com")
}

private val WEBCHANNEL_HOOK_JS = """
(function() {
  if (window.__smgChannelHooked) return;
  window.__smgChannelHooked = true;
  var send = function(o) {
    try {
      var host = window.location.hostname;
      if (host !== 'accounts.firefox.com' && !host.endsWith('.firefox.com')) return;
      var payload = typeof o === 'string' ? o : JSON.stringify(o);
      smgWebChannel.onMessage(payload, window.location.href);
    } catch (e) {}
  };
  var onChannel = function(e) {
    var d = e.detail;
    if (typeof d === 'string') { try { d = JSON.parse(d); } catch (x) { return; } }
    if (d && d.message) send(d);
  };
  window.addEventListener('WebChannelMessageToChrome', onChannel);
  document.addEventListener('WebChannelMessageToChrome', onChannel);
  window.__smgReply = function(id, messageId, command, data) {
    var detail = { id: id, message: { messageId: messageId, command: command, data: data } };
    window.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: detail }));
    document.dispatchEvent(new CustomEvent('WebChannelMessageToContent', { detail: detail }));
  };
})();
""".trimIndent()

internal class FoxyWebChannelBridge(
    webView: WebView,
    private val onSessionToken: (String) -> Unit,
) {
    private val webViewRef = WeakReference(webView)
    @Volatile private var lastSessionToken: String? = null

    @JavascriptInterface
    fun onMessage(payload: String, originUrl: String) {
        runCatching { handle(payload, originUrl) }
    }

    private fun handle(payload: String, originUrl: String) {
        if (!isMozillaAccountsHost(runCatching { Uri.parse(originUrl).host }.getOrNull())) return
        if (payload.length > 64 * 1024) return
        val envelope = runCatching { JSONObject(payload) }.getOrNull() ?: return
        val channelId = envelope.optString("id").ifBlank { FXA_CHANNEL_ID }
        val message = envelope.optJSONObject("message") ?: JSONObject()
        val command = message.optString("command")
        val data = message.optJSONObject("data") ?: JSONObject()
        val messageId = message.optString("messageId")
        when (command) {
            CMD_FXA_STATUS -> reply(channelId, messageId, command, """{"capabilities":{},"signedInUser":null}""")
            CMD_CAN_LINK_ACCOUNT -> reply(channelId, messageId, command, """{"ok":true}""")
            CMD_LOGIN, "fxaccounts:oauth_login" -> {
                val token = data.optString("sessionToken", "").trim().ifBlank { data.optString("token", "").trim() }
                if (SESSION_TOKEN_HEX.matches(token) && token != lastSessionToken) {
                    lastSessionToken = token
                    runCatching { CookieManager.getInstance().flush() }
                    val view = webViewRef.get()
                    if (view != null) view.post { onSessionToken(token) } else onSessionToken(token)
                }
                if (messageId.isNotBlank()) reply(channelId, messageId, command, """{"ok":true}""")
            }
            else -> if (messageId.isNotBlank()) reply(channelId, messageId, command, """{"ok":true}""")
        }
    }

    private fun reply(channelId: String, messageId: String, command: String, dataJson: String) {
        val view = webViewRef.get() ?: return
        val script = "window.__smgReply && window.__smgReply(" +
            "${JSONObject.quote(channelId)}, ${JSONObject.quote(messageId)}, ${JSONObject.quote(command)}, $dataJson);"
        view.post { runCatching { view.evaluateJavascript(script, null) } }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun FoxySignInScreen(
    startUrl: String,
    busy: Boolean,
    message: String?,
    onSessionCaptured: (String) -> Unit,
    onCancel: () -> Unit,
    /** Sees every page the WebView opens; returns true when it consumed the URL (Mozilla VPN sign-in code). */
    onUrl: ((String) -> Boolean)? = null,
) {
    var webView by remember { mutableStateOf<WebView?>(null) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val foxyAccount = remember(context) { FoxyAccount.get(context) }
    val awaitingCode by foxyAccount.awaitingCode.collectAsState()
    var codeText by remember { mutableStateOf("") }
    var codeBusy by remember { mutableStateOf(false) }
    var codeMessage by remember { mutableStateOf<String?>(null) }
    // Direct, or through the loopback split-ClientHello relay when Mozilla resets plain TLS.
    var reachReady by remember { mutableStateOf(false) }
    var preparing by remember { mutableStateOf(true) }
    var reachNote by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        val mode = runCatching { MozillaReach.prepare(force = true) }.getOrDefault(MozillaReach.Mode.DIRECT)
        val port = MozillaReach.relayPort()
        if (port != null) {
            val applied = WebViewReach.apply(port)
            reachNote = if (applied) "اتصال به موزیلا از راه ضدفیلتر (${mode.fa})" else null
            com.uacspoofer.mobile.logging.AppLogRepository.info(
                com.uacspoofer.mobile.logging.LogSource.SERVICE,
                "[FOXY] sign-in page via relay mode=${mode.id} webviewProxy=$applied",
            )
        } else {
            com.uacspoofer.mobile.logging.AppLogRepository.info(
                com.uacspoofer.mobile.logging.LogSource.SERVICE, "[FOXY] sign-in page direct",
            )
        }
        preparing = false
        reachReady = true
    }
    DisposableEffect(Unit) { onDispose { WebViewReach.clear() } }
    LaunchedEffect(reachReady, webView) {
        val view = webView
        if (reachReady && view != null && view.url == null) view.loadUrl(startUrl)
    }
    var progress by remember { mutableIntStateOf(0) }
    var challenge by remember { mutableStateOf(false) }
    var loadError by remember { mutableStateOf<String?>(null) }
    // Fastly's check that the WebView cannot pass on its own: offer the real way out instead of
    // leaving "wait a few seconds" on screen forever.
    var challengeStuck by remember { mutableStateOf(false) }
    var solving by remember { mutableStateOf(false) }
    var solverAttempted by remember { mutableStateOf(false) }
    var challengeNote by remember { mutableStateOf<String?>(null) }

    /**
     * Solves Fastly's check in front of accounts.firefox.com the way the control plane already
     * does (FastlyChallengeSolver), then hands the clearance cookie to the WebView and reloads.
     * Runs automatically the first time a challenge is confirmed, and again from the button.
     */
    fun trySolveChallenge() {
        if (solving) return
        solverAttempted = true
        solving = true
        challengeNote = homeText("Solving Mozilla's check…", "در حال حل بررسی موزیلا…")
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                withTimeoutOrNull(30_000L) {
                    runCatching {
                        FastlyChallengeSolver(ControlPlaneHttp.cookieJar)
                            .solveAndInstall(challengedOrigin = "https://accounts.firefox.com")
                    }
                } ?: Result.failure(IllegalStateException("timeout"))
            }
            solving = false
            result.onSuccess {
                challengeNote = homeText(
                    "Check solved. Loading the page…",
                    "بررسی حل شد؛ صفحه در حال بارگذاری است…",
                )
                webView?.reload()
            }.onFailure { error ->
                // A CAPTCHA cannot be solved from here; say so instead of looping.
                challengeStuck = true
                challengeNote = if (FoxyErrors.isCaptcha(error)) {
                    homeText(
                        "Mozilla wants a CAPTCHA here; change the network (Wi-Fi / data) and try again.",
                        "موزیلا اینجا کپچا می‌خواهد؛ شبکه را عوض کن (وای‌فای/دیتا) و دوباره امتحان کن.",
                    )
                } else {
                    homeText(
                        "Could not solve the check (",
                        "بررسی حل نشد (",
                    ) + error.message.orEmpty().take(90) + ")"
                }
            }
        }
    }
    val loadFailText = homeText(
        "Mozilla's sign-in page did not load (%s). Check the connection and go back to retry.",
        "صفحه‌ی ورود موزیلا باز نشد (%s). اینترنت را بررسی کنید یا شبکه را عوض کنید و دوباره وارد شوید.",
    )
    val currentOnSession by rememberUpdatedState(onSessionCaptured)
    val currentOnCancel by rememberUpdatedState(onCancel)
    val currentOnUrl by rememberUpdatedState(onUrl)

    BackHandler(enabled = true) {
        if (webView?.canGoBack() == true) webView?.goBack() else currentOnCancel()
    }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF0B121B))
            .statusBarsPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        ) {
            IconButton(onClick = { if (webView?.canGoBack() == true) webView?.goBack() else currentOnCancel() }) {
                Icon(
                    Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = homeText("Back", "بازگشت"),
                    tint = UacColors.TextPrimary,
                )
            }
            Column(Modifier.weight(1f)) {
                Text(
                    homeText("Sign in with Firefox", "ورود با حساب فایرفاکس"),
                    color = UacColors.TextPrimary,
                    fontSize = 16.sp,
                )
                Text(
                    homeText(
                        "Mozilla's own page. Your password stays with Mozilla.",
                        "صفحه‌ی خود موزیلا است؛ رمز عبورت فقط به موزیلا می‌رسد.",
                    ),
                    color = UacColors.TextSecondary,
                    fontSize = 11.sp,
                )
            }
        }
        if (busy || preparing || progress in 1..99) {
            if (busy || preparing) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else {
                LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth())
            }
        }
        reachNote?.let {
            Text(it, color = UacColors.TextSecondary, fontSize = 11.sp, modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp))
        }
        if (awaitingCode) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                Text(
                    "اگر موزیلا کد تأیید به ایمیلت فرستاد، آن را در صفحه‌ی موزیلا یا همین‌جا وارد کن.",
                    color = UacColors.TextSecondary, fontSize = 12.sp,
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = codeText,
                        onValueChange = { v -> codeText = v.filter { it.isDigit() }.take(8) },
                        label = { Text("کد تأیید ایمیل") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(
                        enabled = !codeBusy && codeText.length >= 6,
                        onClick = {
                            codeBusy = true; codeMessage = null
                            scope.launch {
                                val r = foxyAccount.submitEmailCode(codeText)
                                codeBusy = false
                                codeMessage = r.fold({ "کد پذیرفته شد؛ ورود در حال تکمیل است…" }, { FoxyErrors.persian(it) })
                            }
                        },
                    ) { Text(if (codeBusy) "…" else "تأیید") }
                }
                TextButton(enabled = !codeBusy, onClick = {
                    scope.launch {
                        codeMessage = foxyAccount.resendEmailCode().fold({ "کد تازه به ایمیلت فرستاده شد." }, { FoxyErrors.persian(it) })
                    }
                }) { Text("ارسال دوباره‌ی کد", fontSize = 12.sp) }
                codeMessage?.let { Text(it, color = UacColors.TextSecondary, fontSize = 12.sp) }
            }
        }
        if (!message.isNullOrBlank()) {
            Text(
                message,
                color = if (busy) UacColors.TextSecondary else UacColors.ErrorRed,
                fontSize = 12.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
        Box(Modifier.weight(1f)) {
            AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        webView = this
                        // White, not the app's dark shell: a page that has not painted yet is never a black void.
                        setBackgroundColor(android.graphics.Color.WHITE)
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.databaseEnabled = true
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        settings.mediaPlaybackRequiresUserGesture = true
                        settings.mixedContentMode = android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                        if (android.os.Build.VERSION.SDK_INT >= 33) {
                            runCatching { settings.isAlgorithmicDarkeningAllowed = false }
                        } else if (android.os.Build.VERSION.SDK_INT >= 29) {
                            @Suppress("DEPRECATION")
                            runCatching { settings.forceDark = android.webkit.WebSettings.FORCE_DARK_OFF }
                        }
                        val handler = android.os.Handler(android.os.Looper.getMainLooper())
                        var usingDefaultUa = false
                        fun checkChallenge(view: WebView) {
                            runCatching {
                                view.evaluateJavascript("document.title") { raw ->
                                    val title = raw?.trim('"').orEmpty()
                                    val inChallenge = isFastlyChallengeTitle(title)
                                    challenge = inChallenge
                                    if (!inChallenge) return@evaluateJavascript
                                    if (!solverAttempted) {
                                        trySolveChallenge()
                                    } else if (!usingDefaultUa) {
                                        // Fastly compares the user agent with the browser it sees; a Firefox UA on
                                        // Android's Chromium WebView can keep the check spinning. Retry honestly.
                                        usingDefaultUa = true
                                        runCatching {
                                            view.settings.userAgentString = android.webkit.WebSettings.getDefaultUserAgent(view.context)
                                            view.reload()
                                        }
                                    } else {
                                        // Solver and honest user agent both failed: this exit is checked hard.
                                        challengeStuck = true
                                    }
                                }
                            }
                        }
                        settings.loadWithOverviewMode = true
                        settings.useWideViewPort = true
                        settings.allowFileAccess = false
                        settings.allowContentAccess = false
                        settings.userAgentString = FirefoxAccountHeaders.browserUserAgent
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        val bridge = FoxyWebChannelBridge(this) { token -> currentOnSession(token) }
                        addJavascriptInterface(bridge, "smgWebChannel")
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                                if (currentOnUrl?.invoke(request.url.toString()) == true) return true
                                val scheme = request.url.scheme?.lowercase().orEmpty()
                                if (scheme != "http" && scheme != "https") return true
                                val host = request.url.host?.lowercase().orEmpty()
                                if (isMozillaAccountsHost(host) || host == "mozilla.org" || host.endsWith(".mozilla.org")) {
                                    return false
                                }
                                runCatching {
                                    view.context.startActivity(
                                        Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                    )
                                }
                                return true
                            }

                            override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                                super.onPageStarted(view, url, favicon)
                                if (url != null && currentOnUrl?.invoke(url) == true) { runCatching { view.stopLoading() }; return }
                                loadError = null
                                runCatching { view.evaluateJavascript(WEBCHANNEL_HOOK_JS, null) }
                                runCatching { view.evaluateJavascript(FORCE_LIGHT_JS, null) }
                            }

                            override fun onReceivedError(
                                view: WebView,
                                request: WebResourceRequest,
                                error: android.webkit.WebResourceError,
                            ) {
                                super.onReceivedError(view, request, error)
                                if (request.isForMainFrame) {
                                    loadError = loadFailText.replace("%s", error.description?.toString().orEmpty())
                                }
                            }

                            override fun onPageFinished(view: WebView, url: String?) {
                                super.onPageFinished(view, url)
                                runCatching { CookieManager.getInstance().flush() }
                                runCatching { view.evaluateJavascript(WEBCHANNEL_HOOK_JS, null) }
                                runCatching { view.evaluateJavascript(FORCE_LIGHT_JS, null) }
                                checkChallenge(view)
                                handler.removeCallbacksAndMessages(null)
                                // Safety net: a challenge that appears without a fresh page-finished event.
                                handler.postDelayed({ if (webView === view) checkChallenge(view) }, CHALLENGE_UA_FALLBACK_MS)
                            }
                        }
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }
                        }
                        // Loaded once MozillaReach has picked direct or the relay (LaunchedEffect above).
                    }
                },
                modifier = Modifier.fillMaxSize().background(Color.White),
                onRelease = { view ->
                    webView = null
                    runCatching {
                        view.stopLoading()
                        view.removeJavascriptInterface("smgWebChannel")
                        view.destroy()
                    }
                },
            )
            // The prepare phase paints nothing; say what is happening instead of a white void.
            if (preparing) {
                Text(
                    homeText("Opening Mozilla's sign-in page…", "در حال باز کردن صفحه‌ی موزیلا…"),
                    color = Color(0xFF3A424A),
                    fontSize = 13.sp,
                    modifier = Modifier.fillMaxSize().background(Color.White).padding(20.dp),
                )
            }
            if (challenge || loadError != null) {
                Column(
                    Modifier.align(Alignment.TopCenter).fillMaxWidth()
                        .background(Color(0xFFF4F6F8)).padding(16.dp),
                ) {
                    Text(
                        loadError ?: homeText(
                            "Mozilla is checking the browser (security check). This takes a few seconds…",
                            "موزیلا در حال بررسی امنیتی مرورگر است؛ چند ثانیه صبر کنید…",
                        ),
                        color = if (loadError != null) UacColors.ErrorRed else Color(0xFF3A424A),
                        fontSize = 13.sp,
                    )
                    if (challengeStuck && loadError == null) {
                        Text(
                            homeText(
                                "This check did not pass here. Solve it in the app, or sign in with the Firefox browser instead.",
                                "این بررسی روی این شبکه رد نشد. یا داخل برنامه حلش کن، یا با مرورگر Firefox وارد شو.",
                            ),
                            color = Color(0xFF3A424A),
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 6.dp),
                        )
                        Row(Modifier.padding(top = 4.dp)) {
                            TextButton(enabled = !solving, onClick = { trySolveChallenge() }) {
                                Text(if (solving) "…" else homeText("Solve the check", "حل خودکار بررسی"))
                            }
                            TextButton(enabled = !solving, onClick = {
                                // The installed Firefox (or any browser) reaches Mozilla with its own
                                // network stack; the deep link comes back to the app.
                                val opened = MozillaBrowserLogin.start(context)
                                challengeNote = if (opened) {
                                    homeText(
                                        "Finish the sign-in in the browser; the app comes back on its own.",
                                        "ورود را در مرورگر کامل کن؛ برنامه خودش برمی‌گردد.",
                                    )
                                } else {
                                    homeText(
                                        "No browser could be opened.",
                                        "هیچ مرورگری برای باز کردن پیدا نشد.",
                                    )
                                }
                            }) { Text(homeText("Sign in with Firefox browser", "ورود با مرورگر Firefox")) }
                        }
                    }
                    challengeNote?.let { note ->
                        Text(note, color = Color(0xFF3A424A), fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                }
            }
        }
    }
}
/** WebView proxy override (androidx.webkit) for the Mozilla sign-in page; relay first, then direct. */
internal object WebViewReach {
    @Volatile private var active = false

    fun apply(port: Int): Boolean = runCatching {
        if (!androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.PROXY_OVERRIDE)) return false
        val config = androidx.webkit.ProxyConfig.Builder()
            .addProxyRule("127.0.0.1:$port")
            .addDirect() // the relay failing must never strand the page
            .build()
        androidx.webkit.ProxyController.getInstance().setProxyOverride(config, { it.run() }, {})
        active = true
        true
    }.getOrDefault(false)

    fun clear() {
        if (!active) return
        active = false
        runCatching {
            if (androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.PROXY_OVERRIDE)) {
                androidx.webkit.ProxyController.getInstance().clearProxyOverride({ it.run() }, {})
            }
        }
    }
}
