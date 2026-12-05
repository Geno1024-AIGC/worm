package com.geno1024.ai.worm.android

import android.annotation.SuppressLint
import android.app.Activity
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.geno1024.ai.worm.android.ui.theme.WormTheme

/**
 * Opens a page a crawler could not get past (Qzone's JS `qzonetoken` challenge, a
 * captcha, ...) in a real WebView. The script runs, the page sets whatever cookie it
 * wants, and the crawler retries with those cookies. Nothing is scraped here, and the
 * cookie names are shown so the result of the check is visible.
 */
class WebCheckActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent.getStringExtra(EXTRA_URL).orEmpty()
        if (url.isBlank()) {
            finish()
            return
        }
        // Any exit is a completed check: a captcha may pass without a navigation event,
        // and refreshing the cookie snapshot is always safe.
        setResult(Activity.RESULT_OK)
        setContent {
            WormTheme {
                WebCheckScreen(url = url, onDone = { finish() })
            }
        }
    }

    companion object {
        const val EXTRA_URL = "url"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@SuppressLint("SetJavaScriptEnabled")
private fun WebCheckScreen(url: String, onDone: () -> Unit) {
    var progress by remember { mutableIntStateOf(0) }
    var currentUrl by remember { mutableStateOf(url) }
    var pageTitle by remember { mutableStateOf("") }
    var cookieNames by remember { mutableStateOf(emptyList<String>()) }
    var webView by remember { mutableStateOf<WebView?>(null) }

    fun refreshDetails() {
        val view = webView ?: return
        currentUrl = view.url ?: currentUrl
        pageTitle = view.title.orEmpty()
        cookieNames = CookieManager.getInstance().getCookie(currentUrl)
            ?.split(';')
            ?.map { it.substringBefore('=').trim() }
            ?.filter { it.isNotEmpty() }
            ?.distinct()
            ?.sorted()
            .orEmpty()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("网页校验") },
                navigationIcon = {
                    Button(onClick = onDone, modifier = Modifier.padding(start = 8.dp)) {
                        Text("完成")
                    }
                },
                actions = {
                    TextButton(onClick = { webView?.reload() }) { Text("重新加载") }
                },
            )
        },
        bottomBar = {
            Surface(tonalElevation = 3.dp) {
                Column(
                    Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        "页面会自己执行校验并跳转；出现滑块或验证码时请在本页完成，然后回到 Worm 重新抓取。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Text(
                        "当前地址：$currentUrl",
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (pageTitle.isNotBlank()) {
                        Text(
                            "页面标题：$pageTitle",
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        if (cookieNames.isEmpty()) {
                            "尚未写入 Cookie"
                        } else {
                            "已写入 Cookie：${cookieNames.joinToString(", ")}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
    ) { padding ->
        Box(Modifier.padding(padding).fillMaxSize()) {
            AndroidView(
                factory = { context ->
                    WebView(context).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = true
                        settings.javaScriptCanOpenWindowsAutomatically = true
                        // The login WebView already hides the "; wv" markers; Qzone treats
                        // a marked WebView as an app shell and may not serve the challenge.
                        settings.userAgentString = settings.userAgentString
                            .replace("; wv", "")
                            .replace("Version/4.0 ", "")
                        CookieManager.getInstance().setAcceptCookie(true)
                        CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                        settings.setSupportMultipleWindows(true)
                        webChromeClient = object : WebChromeClient() {
                            override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                progress = newProgress
                            }

                            // Keep popup/new-window flows inside this WebView.
                            override fun onCreateWindow(
                                view: WebView?,
                                isDialog: Boolean,
                                isUserGesture: Boolean,
                                resultMsg: android.os.Message?,
                            ): Boolean {
                                val target = view ?: return false
                                val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                transport.webView = target
                                resultMsg.sendToTarget()
                                return true
                            }
                        }
                        webViewClient = object : WebViewClient() {
                            // Stay inside the page: custom schemes (intent://, market://)
                            // are app launches, not the check we came here for.
                            override fun shouldOverrideUrlLoading(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): Boolean {
                                val scheme = request?.url?.scheme?.lowercase() ?: return true
                                return scheme != "http" && scheme != "https"
                            }

                            override fun onPageFinished(view: WebView?, finishedUrl: String?) {
                                refreshDetails()
                            }
                        }
                        webView = this
                        loadUrl(url)
                    }
                },                modifier = Modifier.fillMaxSize(),
            )
            if (progress in 1..99) {
                LinearProgressIndicator(
                    progress = { progress / 100f },
                    modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter),
                )
            }
        }
    }
}
