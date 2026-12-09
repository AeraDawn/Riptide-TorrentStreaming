package io.github.aeradawn.riptide.ui

import io.github.aeradawn.riptide.Platform

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Notifications
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import io.github.aeradawn.riptide.AddController
import kotlinx.coroutines.launch
import io.github.aeradawn.riptide.addFile

/*
 * Android versions of the few UI pieces that differ by platform (the Windows app has the same
 * functions in its own PlatformUi.kt), so the screens using them can be shared.
 */

/** The system back gesture/button (same signature as the Windows app's own BackHandler). */
@Composable
fun BackHandler(enabled: Boolean = true, onBack: () -> Unit) = androidx.activity.compose.BackHandler(enabled, onBack)

/** A sheet over the current screen: slides up from the bottom on a phone. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SheetSurface(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Palette.Sheet,
        scrimColor = Palette.Scrim.copy(alpha = 0.6f),
        dragHandle = {
            Box(Modifier.padding(top = 10.dp).size(width = 40.dp, height = 4.dp).clip(RoundedCornerShape(r(2))).background(Palette.Haze))
        },
    ) { content() }
}

/** Opens the system file picker for .torrent files and adds what's chosen. */
@Composable
fun rememberTorrentPicker(): () -> Unit {
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) AddController.addFile(context, uri)
    }
    return { pick.launch(arrayOf("application/x-bittorrent", "application/octet-stream", "*/*")) }
}

/**
 * Opens the system file picker for one file of any type; [onPicked] gets its name and bytes on the
 * main thread (read in the background), or the error when it couldn't be read.
 */
@Composable
fun rememberFilePicker(onPicked: (Result<Pair<String, ByteArray>>) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            val r = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val cr = context.contentResolver
                    val name = cr.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                        if (c.moveToFirst()) c.getString(0) else null
                    } ?: uri.lastPathSegment?.substringAfterLast('/') ?: "File"
                    name to (cr.openInputStream(uri)?.use { it.readBytes() } ?: error("Couldn't open the file."))
                }
            }
            onPicked(r)
        }
    }
    return { runCatching { pick.launch(arrayOf("*/*")) } }
}

/** A font file as a Compose font family (S9 preview); null when it doesn't load. */
fun fontFamilyOf(file: java.io.File): androidx.compose.ui.text.font.FontFamily? = runCatching {
    androidx.compose.ui.text.font.FontFamily(androidx.compose.ui.text.font.Typeface(android.graphics.Typeface.createFromFile(file)))
}.getOrNull()

/** Android can show a log-in page in the app and read its cookies (Windows can't). */
const val LoginBrowserAvailable = true

/**
 * A small in-app browser: log in to a site, then hand its cookies back. Phones' own browsers
 * don't show cookies, so this is the easy way to get one on Android.
 */
@Composable
internal fun LoginBrowser(start: String, onDone: (String) -> Unit, onCancel: () -> Unit) {
    var current by remember { mutableStateOf(start) }
    var loading by remember { mutableStateOf(true) }
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onCancel,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(Modifier.fillMaxSize().background(Palette.Sheet)) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                CircleIconButton(Icons.Rounded.Close, "Cancel", onClick = onCancel)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Log in, then tap Use this login", style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    Text(current, style = MaterialTheme.typography.labelSmall, color = Palette.TextFaint, maxLines = 1)
                }
                GradientButton("Use this login", loading = false) {
                    val cm = android.webkit.CookieManager.getInstance()
                    cm.flush()
                    val cookies = cm.getCookie(current) ?: cm.getCookie(start) ?: ""
                    // A passed bot check (Cloudflare) only works with this WebView's identity.
                    io.github.aeradawn.riptide.search.Clearance.remember(current, cookies, android.webkit.WebSettings.getDefaultUserAgent(Platform.context))
                    onDone(cookies)
                }
            }
            if (loading) androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth(), color = Palette.Coral, trackColor = Palette.Haze)
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx ->
                    android.webkit.WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        android.webkit.CookieManager.getInstance().setAcceptCookie(true)
                        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        val quiet = QuietWeb(start).also { it.apply(this) }
                        webViewClient = object : android.webkit.WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?) = quiet.stop(request)
                            override fun shouldInterceptRequest(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?) = quiet.intercept(request)
                            override fun onPageStarted(view: android.webkit.WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                                loading = true; url?.let { current = it }
                            }
                            override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                                loading = false; url?.let { current = it }
                            }
                        }
                        loadUrl(start)
                    }
                },
                modifier = Modifier.fillMaxSize().navigationBarsPadding().imePadding(),
            )
        }
    }
}

/** Android has permissions worth setting up on first run. */
const val PermissionsSetupAvailable = true

/** Notifications and installing updates, each with what it's for (re-checked when returning from Settings). */
@Composable
internal fun PermissionsSetup() {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    androidx.compose.runtime.DisposableEffect(lifecycle) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) tick++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { tick++ }
    val notifications = remember(tick) {
        android.os.Build.VERSION.SDK_INT < 33 ||
            androidx.core.content.ContextCompat.checkSelfPermission(context, android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED
    }
    val installs = remember(tick) { context.packageManager.canRequestPackageInstalls() }
    PermissionRow(
        Icons.Rounded.Notifications, "Notifications",
        "Shows progress while Riptide downloads or seeds in the background, with a button to stop it.",
        notifications,
    ) { if (android.os.Build.VERSION.SDK_INT >= 33) ask.launch(android.Manifest.permission.POST_NOTIFICATIONS) }
    PermissionRow(
        Icons.Rounded.SystemUpdate, "Install updates",
        "Lets Riptide install new versions it downloads (it always asks first). Android opens a settings page: turn on \"Allow from this source\".",
        installs,
    ) {
        runCatching {
            context.startActivity(
                android.content.Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, android.net.Uri.parse("package:" + context.packageName))
            )
        }
    }
}

/**
 * Pointing at a result: the site opens in a browser; you search it, press "Pick a result", then
 * tap one result's title. [onPicked] gets what was picked (JSON, see Picked.Spec), or null.
 */
@android.annotation.SuppressLint("SetJavaScriptEnabled", "JavascriptInterface")
@Composable
internal fun ResultPicker(start: String, testWord: String, onPicked: (String?) -> Unit) {
    var armed by remember { mutableStateOf(false) }
    var web by remember { mutableStateOf<android.webkit.WebView?>(null) }
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    val inject = "window.__riptidePick = function (s) { RiptidePicker.pick(s); };\n" + io.github.aeradawn.riptide.search.Picked.SCRIPT
    androidx.compose.ui.window.Dialog(
        onDismissRequest = { onPicked(null) },
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(Modifier.fillMaxSize().background(Palette.Sheet)) {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                CircleIconButton(Icons.Rounded.Close, "Cancel") { onPicked(null) }
                Spacer(Modifier.width(10.dp))
                Text(
                    if (armed) "Now tap a result's title" else "Search the site for “$testWord”, then press Pick",
                    style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f), maxLines = 2,
                )
                GradientButton(if (armed) "Tap a title…" else "Pick a result", enabled = !armed) {
                    armed = true
                    web?.evaluateJavascript(inject + "\nwindow.__riptideArm();", null)
                }
            }
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx ->
                    android.webkit.WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        addJavascriptInterface(object {
                            @android.webkit.JavascriptInterface
                            fun pick(json: String) { main.post { onPicked(json) } }
                        }, "RiptidePicker")
                        val quiet = QuietWeb(start).also { it.apply(this) }
                        webViewClient = object : android.webkit.WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?) = quiet.stop(request)
                            override fun shouldInterceptRequest(view: android.webkit.WebView?, request: android.webkit.WebResourceRequest?) = quiet.intercept(request)
                            override fun onPageFinished(view: android.webkit.WebView?, url: String?) {
                                view?.evaluateJavascript(inject + if (armed) "\nwindow.__riptideArm();" else "", null)
                            }
                        }
                        loadUrl(start)
                        web = this
                    }
                },
                modifier = Modifier.fillMaxSize().navigationBarsPadding().imePadding(),
            )
        }
    }
}

/**
 * Just a site's browser check ("Verify you are human"): opens the site in a small window, and
 * closes by itself as soon as the check is passed, keeping the pass (cookies and this browser's
 * identity) for that site's searches. If the site shows no check at all, it closes as soon as
 * the page has loaded.
 */
@Composable
internal fun CheckBrowser(url: String, siteName: String, onPassed: () -> Unit, onCancel: () -> Unit) {
    var view by remember { mutableStateOf<android.webkit.WebView?>(null) }
    var status by remember { mutableStateOf("Loading $siteName…") }
    // Watches the page: a check (or a redirect through one) that's gone means it was passed.
    androidx.compose.runtime.LaunchedEffect(view) {
        val wv = view ?: return@LaunchedEffect
        var sawCheck = false
        val began = System.currentTimeMillis()
        var last = ""
        while (true) {
            kotlinx.coroutines.delay(700)
            // The page is only copied over when it changed ("=": same as last time), not every
            // 700 ms.
            val got = kotlinx.coroutines.withTimeoutOrNull(2_000) {
                kotlinx.coroutines.suspendCancellableCoroutine<String> { c ->
                    wv.evaluateJavascript("(function(){if(document.readyState!='complete'||!document.documentElement)return '';var h=document.documentElement.outerHTML;if(window.__riptideLen===h.length)return '=';window.__riptideLen=h.length;return h;})()") { v ->
                        c.resumeWith(Result.success(runCatching { org.json.JSONTokener(v).nextValue() as? String }.getOrNull().orEmpty()))
                    }
                }
            }.orEmpty()
            val html = if (got == "=") last else got.also { last = it }
            if (html.isEmpty()) continue
            val here = wv.url.orEmpty()
            // Cloudflare's "you have been blocked" (the red X): no check to pass, so don't close
            // as if it worked.
            if (io.github.aeradawn.riptide.search.BotCheck.isBlock(html)) {
                status = "$siteName blocks this connection (“you have been blocked”). There's no check to pass: try another of its addresses, or another network."
                continue
            }
            if (io.github.aeradawn.riptide.search.BotCheck.isCheck(html)) {
                sawCheck = true
                status = "Complete the check below; this closes by itself when it's done."
                continue
            }
            // No check on screen: passed (or there wasn't one). A moment's grace after a check,
            // since check pages reload the site when they're done.
            if (!here.startsWith("http") || (!sawCheck && System.currentTimeMillis() - began < 2_500)) continue
            val cm = android.webkit.CookieManager.getInstance()
            cm.flush()
            val cookies = cm.getCookie(here) ?: cm.getCookie(url) ?: ""
            io.github.aeradawn.riptide.search.Clearance.remember(here, cookies, wv.settings.userAgentString, everything = true)
            io.github.aeradawn.riptide.TorrentEngine.note("SEARCH", "$siteName: ${if (sawCheck) "browser check passed" else "no browser check shown"}; kept for its searches")
            onPassed()
            return@LaunchedEffect
        }
    }
    androidx.compose.ui.window.Dialog(onDismissRequest = onCancel) {
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(r(20))).background(Palette.Sheet)) {
            Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("$siteName check", style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    Text(status, style = MaterialTheme.typography.labelSmall, color = Palette.TextDim, maxLines = 2)
                }
                CircleIconButton(Icons.Rounded.Close, "Cancel", onClick = onCancel)
            }
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx ->
                    android.webkit.WebView(ctx).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        android.webkit.CookieManager.getInstance().setAcceptCookie(true)
                        android.webkit.CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        webViewClient = QuietWeb(url).also { it.apply(this) }.client()
                        loadUrl(url)
                        view = this
                    }
                },
                onRelease = { it.stopLoading(); it.destroy() },
                modifier = Modifier.fillMaxWidth().height(460.dp),
            )
        }
    }
}

/** The brand font (Syncopate Bold): the app's name and the R in its mark. */
val BrandFont: androidx.compose.ui.text.font.FontFamily = androidx.compose.ui.text.font.FontFamily(
    androidx.compose.ui.text.font.Font(io.github.aeradawn.riptide.R.font.syncopate_bold, androidx.compose.ui.text.font.FontWeight.Bold)
)
