package com.geno1024.ai.worm.android

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.geno1024.ai.worm.android.site.Site
import com.geno1024.ai.worm.android.site.SiteCookies
import com.geno1024.ai.worm.android.ui.theme.WormTheme

/** A tiny WebView whose only job is to produce cookies for the shared crawlers. */
class LoginActivity : ComponentActivity() {
    private var webView: WebView? = null
    private val handler = Handler(Looper.getMainLooper())
    private var captured = false
    private lateinit var site: Site

    // Zhihu sets z_c0 asynchronously (QR login, SPA redirects), often with no further
    // navigation event for the WebView callbacks. Poll as well, or login is never noticed.
    private val poll = object : Runnable {
        override fun run() {
            checkLogin()
            handler.postDelayed(this, POLL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        site = runCatching { Site.valueOf(intent.getStringExtra(EXTRA_SITE).orEmpty()) }
            .getOrDefault(Site.QQ)
        setContent {
            WormTheme {
                LoginScreen(
                    site = site,
                    onBack = { finish() },
                    onWebView = { webView = it },
                    onCheck = ::checkLogin,
                    onCookie = ::applyCookieHeader,
                )
            }
        }
        handler.postDelayed(poll, POLL_MS)
    }

    override fun onDestroy() {
        handler.removeCallbacks(poll)
        webView?.destroy()
        super.onDestroy()
    }

    /** True when login cookies were found (only the first call finishes the activity). */
    private fun checkLogin(): Boolean {
        if (captured) return true
        val cookies = SiteCookies.read(site)
        if (!SiteCookies.hasLogin(site, cookies)) return false
        captured = true
        SiteCookies.flush()
        handler.postDelayed({
            setResult(Activity.RESULT_OK)
            finish()
        }, 600)
        return true
    }

    /**
     * WebView login is unreliable on Zhihu (app deep links / blank desktop page), so the
     * user can paste a Cookie header copied from a browser where login worked. `null`
     * means the cookies were accepted and the activity will return to the caller.
     */
    private fun applyCookieHeader(header: String): String? {
        val url = when (site) {
            Site.QQ -> "https://user.qzone.qq.com/"
            Site.ZHIHU -> "https://www.zhihu.com/"
            Site.WEIBO -> "https://weibo.cn/"
            Site.FACEBOOK -> "https://www.facebook.com/"
        }
        val domain = when (site) {
            Site.QQ -> ".qq.com"
            Site.ZHIHU -> ".zhihu.com"
            Site.WEIBO -> ".weibo.cn"
            Site.FACEBOOK -> ".facebook.com"
        }
        val manager = CookieManager.getInstance()
        var count = 0
        for (part in header.split(';')) {
            val entry = part.trim()
            val separator = entry.indexOf('=')
            if (separator <= 0) continue
            val name = entry.substring(0, separator).trim()
            val value = entry.substring(separator + 1).trim()
            if (name.isEmpty() || value.isEmpty()) continue
            manager.setCookie(url, "$name=$value; Domain=$domain; Path=/")
            count++
        }
        manager.flush()
        if (count == 0) return "没有识别到 Cookie，请粘贴完整的 Cookie 请求头"
        if (!checkLogin()) return "未识别到登录态：${site.label} 需要有效的登录 Cookie"
        return null
    }

    companion object {
        const val EXTRA_SITE = "site"
        private const val POLL_MS = 1000L
    }
}

private const val LOG_LIMIT = 40
private const val DIAGNOSTICS_SHOWN = 10

// ptlogin's new-device SMS verify iframe is sometimes inserted with height 0 in
// WebView (JS reports "exposed" but nothing is visible). Force it to fill the
// screen so the user can complete verification.
private val QQ_VERIFY_IFRAME_FIX_JS = """
(function() {
  if (window.__wormFixVerifyIframe) return;
  window.__wormFixVerifyIframe = setInterval(function() {
    try {
      var frames = document.querySelectorAll('iframe[src*="/web/verify/iframe"]');
      for (var i = 0; i < frames.length; i++) {
        var f = frames[i];
        var h = f.getBoundingClientRect().height;
        if (h < 80) {
          f.style.height = '100vh';
          f.style.minHeight = '420px';
          f.style.width = '100%';
          f.style.position = 'fixed';
          f.style.left = '0';
          f.style.top = '0';
          f.style.bottom = '0';
          f.style.zIndex = '2147483647';
          f.style.display = 'block';
          f.style.opacity = '1';
          f.style.visibility = 'visible';
          document.body.style.overflow = 'hidden';
        }
      }
    } catch (e) {}
  }, 400);
})();
""".trimIndent()

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
@SuppressLint("SetJavaScriptEnabled")
private fun LoginScreen(
    site: Site,
    onBack: () -> Unit,
    onWebView: (WebView) -> Unit,
    onCheck: () -> Boolean,
    onCookie: (String) -> String?,
) {
    var progress by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("正在加载登录页，完成后会自动返回…") }
    var showCookie by remember { mutableStateOf(false) }
    var cookieText by remember { mutableStateOf("") }
    var showDiagnostics by remember { mutableStateOf(false) }
    var events by remember { mutableStateOf(emptyList<String>()) }
    val seen = remember { mutableStateOf(false) }
    val webView = remember { mutableStateOf<WebView?>(null) }
    val context = LocalContext.current
    // Facebook's Graph token is the reliable path; the web session is only a fallback.
    val manualHint = if (site == Site.FACEBOOK) {
        "推荐粘贴 access_token=<token>（Graph API 更稳定）；也可粘贴浏览器里的完整 Cookie 请求头。"
    } else {
        "在浏览器里登录 ${site.label}，复制完整的 Cookie 请求头后粘贴到这里。"
    }

    fun copyDiagnostics() {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(
            ClipData.newPlainText("Worm 登录诊断", events.joinToString("\n")),
        )
        status = "诊断已复制，可粘贴到反馈里"
    }

    fun snapshotPage() {
        val view = webView.value
        if (view == null) {
            status = "页面还没准备好"
            return
        }
        val js = """
            (function() {
              function rect(el) {
                try {
                  var r = el.getBoundingClientRect();
                  return Math.round(r.x)+','+Math.round(r.y)+' '+Math.round(r.width)+'x'+Math.round(r.height);
                } catch(e) { return 'no-rect'; }
              }
              function vis(el) {
                try {
                  var s = window.getComputedStyle(el);
                  return s.display+ '/' + s.visibility + '/opacity=' + s.opacity + '/z=' + s.zIndex;
                } catch(e) { return 'no-style'; }
              }
              var iframes = Array.prototype.slice.call(document.querySelectorAll('iframe')).map(function(f,i){
                return 'iframe#'+i+' src='+(f.getAttribute('src')||'').slice(0,180)+' rect='+rect(f)+' '+vis(f);
              });
              var dialogs = Array.prototype.slice.call(document.querySelectorAll('[role=dialog],.tcaptcha-transform,.verify-wrap,.new-device,.acc-verify')).map(function(d,i){
                return 'dialog#'+i+' class='+(d.className||'')+' rect='+rect(d)+' '+vis(d);
              });
              return JSON.stringify({
                href: location.href,
                ready: document.readyState,
                title: document.title,
                body: rect(document.body),
                iframes: iframes,
                dialogs: dialogs,
                text: (document.body && document.body.innerText || '').replace(/\s+/g,' ').slice(0,300)
              });
            })();
        """.trimIndent()
        view.evaluateJavascript(js) { value ->
            val text = value?.trim('"')?.replace("\\\"", "\"")?.replace("\\n", " ") ?: "null"
            events = (events + "页面快照: ${text.take(1200)}").takeLast(LOG_LIMIT)
            status = "已记录页面快照，请复制全部诊断"
            showDiagnostics = true
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("登录 ${site.label}") },
                navigationIcon = {
                    Button(onClick = onBack, modifier = Modifier.padding(start = 8.dp)) {
                        Text("返回")
                    }
                },
                actions = {
                    TextButton(onClick = { showDiagnostics = !showDiagnostics }) {
                        Text(if (showDiagnostics) "收起" else "诊断")
                    }
                    TextButton(onClick = { showCookie = true }) { Text("手动输入") }
                },
            )
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            AndroidWebView(
                site = site,
                onProgress = { progress = it },
                onCheck = onCheck,
                onCaptured = { if (!seen.value) { seen.value = true; status = it } },
                onEvent = { line ->
                    // Tencent's pages emit hundreds of identical ad/tracker errors; keep
                    // the newest distinct lines so a captcha failure is not pushed out.
                    events = (events + line).reversed().distinct().reversed().takeLast(LOG_LIMIT)
                },
                onReady = {
                    webView.value = it
                    onWebView(it)
                },
            )
            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
                )
            }
            Surface(modifier = Modifier.align(Alignment.BottomCenter).padding(16.dp)) {
                Column {
                    Text(status, modifier = Modifier.padding(8.dp))
                    Text(
                        "网页登录不可用时，点右上角「手动输入」粘贴 Cookie 或 access_token。",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 8.dp),
                    )
                    if (showDiagnostics) {
                        Text(
                            "诊断（最近 ${events.size} 条，可上下滑动）",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        )
                        SelectionContainer {
                            Column(
                                modifier = Modifier
                                    .heightIn(max = 180.dp)
                                    .verticalScroll(rememberScrollState())
                                    .padding(horizontal = 8.dp),
                            ) {
                                Text(
                                    if (events.isEmpty()) {
                                        "暂无事件"
                                    } else {
                                        // Show the newest lines: the captcha failure is the tail.
                                        events.takeLast(DIAGNOSTICS_SHOWN).joinToString("\n")
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                        androidx.compose.foundation.layout.Row {
                            TextButton(onClick = ::copyDiagnostics) { Text("复制全部诊断") }
                            TextButton(onClick = ::snapshotPage) { Text("页面快照") }
                        }
                    }
                }
            }
        }
    }

    if (showCookie) {
        AlertDialog(
            onDismissRequest = { showCookie = false },
            title = { Text("粘贴 ${site.label} 登录态") },
            text = {
                Column {
                    Text(manualHint, style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = cookieText,
                        onValueChange = { cookieText = it },
                        label = { Text(if (site == Site.FACEBOOK) "Cookie 或 access_token=<token>" else "Cookie") },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val error = onCookie(cookieText)
                    if (error == null) showCookie = false else status = error
                }) { Text("保存") }
            },
            dismissButton = {
                TextButton(onClick = { showCookie = false }) { Text("取消") }
            },
        )
    }
}

@Composable
@SuppressLint("SetJavaScriptEnabled")
private fun AndroidWebView(
    site: Site,
    onProgress: (Int) -> Unit,
    onCheck: () -> Boolean,
    onCaptured: (String) -> Unit,
    onEvent: (String) -> Unit,
    onReady: (WebView) -> Unit,
) {
    val popupDialog = remember { mutableStateOf<Dialog?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            popupDialog.value?.dismiss()
            popupDialog.value = null
        }
    }
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { context ->
            WebView(context).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.javaScriptCanOpenWindowsAutomatically = true
                // QQ's login flow can involve mixed-content hops/iframes.
                settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                // QQ/Zhihu/Facebook all behave better without the WebView markers: QQ's
                // login captcha can stall in a marked WebView, and others swap/blank the
                // form. Keep the real device and Chrome version, drop only the markers so
                // this looks like an ordinary mobile browser.
                settings.userAgentString = settings.userAgentString
                    .replace("; wv", "")
                    .replace("Version/4.0 ", "")
                CookieManager.getInstance().setAcceptCookie(true)
                CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                settings.setSupportMultipleWindows(true)
                onEvent("UA: ${settings.userAgentString}")

                webChromeClient = object : WebChromeClient() {
                    override fun onProgressChanged(view: WebView?, newProgress: Int) {
                        onProgress(newProgress)
                    }

                    override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                        val level = consoleMessage?.messageLevel()?.name ?: "LOG"
                        val where = consoleMessage?.let { "${it.sourceId()}:${it.lineNumber()}" }.orEmpty()
                        onEvent("控制台 $level [$where]: ${consoleMessage?.message()?.take(500)}")
                        return true
                    }

                    override fun onJsAlert(
                        view: WebView?,
                        url: String?,
                        message: String?,
                        result: android.webkit.JsResult?,
                    ): Boolean {
                        onEvent("页面弹窗: ${message.orEmpty().take(500)}")
                        return false
                    }

                    // QQ's SMS/new-device step may open a new window. A new WebView in a
                    // Dialog keeps `window.opener` alive; reusing this WebView would replace
                    // the login page and the popup's callback would have nobody to talk to.
                    override fun onCreateWindow(
                        view: WebView?,
                        isDialog: Boolean,
                        isUserGesture: Boolean,
                        resultMsg: android.os.Message?,
                    ): Boolean {
                        onEvent("新窗口请求 (dialog=$isDialog, gesture=$isUserGesture)")
                        val target = view ?: return false
                        val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                        popupDialog.value?.dismiss()
                        val popup = WebView(target.context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.javaScriptCanOpenWindowsAutomatically = true
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            settings.userAgentString = target.settings.userAgentString
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun onPageStarted(
                                    view: WebView?,
                                    url: String?,
                                    favicon: android.graphics.Bitmap?,
                                ) {
                                    onEvent("弹窗开始: ${url.orEmpty().take(300)}")
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    onEvent("弹窗完成: ${url.orEmpty().take(300)}")
                                    if (onCheck()) {
                                        onCaptured("已获取登录态，正在返回…")
                                        popupDialog.value?.dismiss()
                                    }
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?,
                                ) {
                                    if (request?.isForMainFrame == true) {
                                        onEvent(
                                            "弹窗错误 ${error?.errorCode}: ${error?.description} @ " +
                                                request.url.toString().take(300),
                                        )
                                    }
                                }
                            }
                            webChromeClient = object : WebChromeClient() {
                                override fun onCloseWindow(window: WebView?) {
                                    popupDialog.value?.dismiss()
                                }

                                override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                    val level = consoleMessage?.messageLevel()?.name ?: "LOG"
                                    val where = consoleMessage?.let {
                                        "${it.sourceId()}:${it.lineNumber()}"
                                    }.orEmpty()
                                    onEvent(
                                        "弹窗控制台 $level [$where]: " +
                                            consoleMessage?.message()?.take(500),
                                    )
                                    return true
                                }
                            }
                        }
                        val dialog = Dialog(target.context).apply {
                            setContentView(popup)
                            setOnDismissListener {
                                popup.destroy()
                                popupDialog.value = null
                            }
                        }
                        popupDialog.value = dialog
                        transport.webView = popup
                        resultMsg.sendToTarget()
                        dialog.show()
                        dialog.window?.setLayout(
                            WindowManager.LayoutParams.MATCH_PARENT,
                            WindowManager.LayoutParams.MATCH_PARENT,
                        )
                        return true
                    }
                }
                webViewClient = object : WebViewClient() {
                    // Swallow only Zhihu's own app deep links. Blocking every non-web
                    // scheme broke the sign-in page's scripts, so leave intent/data/blob
                    // alone — the cleaned UA already keeps the login form visible.
                    override fun shouldOverrideUrlLoading(
                        view: WebView?,
                        request: WebResourceRequest?,
                    ): Boolean = request?.url?.scheme?.lowercase()?.startsWith("zhihu") == true

                    override fun onPageStarted(view: WebView?, url: String?, favicon: android.graphics.Bitmap?) {
                        onEvent("页面开始: ${url.orEmpty().take(300)}")
                    }

                    override fun onPageFinished(view: WebView?, url: String?) {
                        onEvent("页面完成: ${url.orEmpty().take(300)}")
                        if (site == Site.QQ) view?.evaluateJavascript(QQ_VERIFY_IFRAME_FIX_JS, null)
                        check()
                    }

                    override fun doUpdateVisitedHistory(
                        view: WebView?,
                        url: String?,
                        isReload: Boolean,
                    ) {
                        onEvent("地址变化: ${url.orEmpty().take(300)}")
                        check()
                    }

                    override fun onReceivedError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        error: WebResourceError?,
                    ) {
                        val url = request?.url?.toString().orEmpty()
                        val where = if (request?.isForMainFrame == true) "主文档" else "子资源"
                        onEvent(
                            "加载错误($where) ${error?.errorCode}: ${error?.description} @ " +
                                url.take(300),
                        )
                    }

                    override fun onReceivedSslError(
                        view: WebView?,
                        handler: android.webkit.SslErrorHandler?,
                        error: android.net.http.SslError?,
                    ) {
                        onEvent("证书错误 @ ${error?.url.orEmpty().take(300)}: ${error?.primaryError}")
                        // Keep the secure default: never bypass a bad certificate.
                        handler?.cancel()
                    }

                    override fun onReceivedHttpError(
                        view: WebView?,
                        request: WebResourceRequest?,
                        errorResponse: WebResourceResponse?,
                    ) {
                        if (request?.isForMainFrame == true) {
                            onEvent(
                                "HTTP ${errorResponse?.statusCode} @ " +
                                    request.url.toString().take(300),
                            )
                        }
                    }

                    private fun check() {
                        if (onCheck()) onCaptured("已获取登录态，正在返回…")
                    }
                }
                loadUrl(
                    when (site) {
                        // user.qzone.qq.com 302s to http://i.qq.com. Start on the HTTPS
                        // login page directly so the captcha iframe is not embedded in an
                        // insecure top-level document.
                        Site.QQ -> "https://i.qq.com/"
                        Site.ZHIHU -> "https://www.zhihu.com/signin?next=%2F"
                        Site.WEIBO -> "https://passport.weibo.cn/signin/login?entry=mweibo"
                        Site.FACEBOOK -> "https://www.facebook.com/login.php"
                    },
                )
                onReady(this)
            }
        },
        modifier = Modifier.fillMaxSize(),
    )
}
