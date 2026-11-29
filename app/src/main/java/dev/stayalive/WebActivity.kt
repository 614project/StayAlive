package dev.stayalive

import android.content.Intent
import android.os.Bundle
import android.os.Message
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.addCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import dev.stayalive.ui.theme.StayAliveTheme

/**
 * 로그인/직접 조작용 화면. 서비스와 같은 :web 프로세스라서 쿠키·스토리지를 그대로 공유한다.
 *
 * target="_blank" 링크나 window.open() 으로 열리는 새 창은 탭 스택에 쌓아서 보여준다.
 * (팝업 WebView 를 opener 와 연결해 두기 때문에 OAuth 팝업 로그인처럼 window.opener 를 쓰는 흐름도 동작)
 */
class WebActivity : ComponentActivity() {
    private lateinit var container: FrameLayout
    private val tabs = ArrayList<WebView>()
    private var tabCount by mutableIntStateOf(0)
    private var currentTabLabel by mutableStateOf("")
    private var loadingProgress by mutableIntStateOf(0)
    private var pageLoading by mutableStateOf(false)

    private val client = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            handleExternalScheme(view, request.url.toString())

        override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
            if (view == tabs.lastOrNull()) {
                pageLoading = true
                loadingProgress = 0
            }
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (view == tabs.lastOrNull()) pageLoading = false
            updateBar()
        }
    }

    private val chrome = object : WebChromeClient() {
        override fun onCreateWindow(
            view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message
        ): Boolean {
            val child = newTab()
            (resultMsg.obj as WebView.WebViewTransport).webView = child
            resultMsg.sendToTarget()
            return true
        }

        override fun onCloseWindow(window: WebView) {
            closeTab(window)
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            updateBar()
        }

        override fun onProgressChanged(view: WebView, newProgress: Int) {
            if (view == tabs.lastOrNull()) {
                loadingProgress = newProgress
                pageLoading = newProgress < 100
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        container = FrameLayout(this)
        onBackPressedDispatcher.addCallback(this) { handleBack() }

        setContent {
            StayAliveTheme {
                Scaffold(
                    topBar = {
                        Column {
                            if (tabCount > 1) {
                                TopAppBar(
                                    title = {
                                        Column {
                                            Text(
                                                "열린 탭 ${tabCount}개",
                                                style = MaterialTheme.typography.labelMedium,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            Text(
                                                currentTabLabel,
                                                style = MaterialTheme.typography.titleMedium,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    },
                                    actions = {
                                        TextButton(onClick = { tabs.lastOrNull()?.let { closeTab(it) } }) {
                                            Icon(Icons.Rounded.Close, contentDescription = null)
                                            Text("탭 닫기")
                                        }
                                    }
                                )
                            }
                            if (pageLoading) {
                                LinearProgressIndicator(
                                    progress = { loadingProgress / 100f },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(3.dp)
                                )
                            }
                        }
                    }
                ) { contentPadding ->
                    AndroidView(
                        factory = { container },
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(contentPadding)
                    )
                }
            }
        }

        newTab().loadUrl(intent.getStringExtra("url") ?: "about:blank")
    }

    private fun newTab(): WebView {
        val wv = WebView(this)
        wv.applyKeepAliveSettings()
        // 새 창(_blank / window.open) 을 onCreateWindow 로 받기 위해 필요
        wv.settings.setSupportMultipleWindows(true)
        wv.settings.javaScriptCanOpenWindowsAutomatically = true
        wv.webViewClient = client
        wv.webChromeClient = chrome
        tabs.add(wv)
        // 나중에 추가된 뷰가 위에 그려진다. 아래 탭도 살아 있어야 opener 통신이 되므로 숨기지 않음
        container.addView(
            wv,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )
        updateBar()
        return wv
    }

    private fun closeTab(wv: WebView) {
        if (!tabs.remove(wv)) return
        container.removeView(wv)
        wv.destroy()
        if (tabs.isEmpty()) finish() else updateBar()
    }

    private fun updateBar() {
        val top = tabs.lastOrNull()
        tabCount = tabs.size
        currentTabLabel = top?.title?.takeIf { it.isNotBlank() } ?: top?.url ?: "페이지를 여는 중"
        loadingProgress = top?.progress ?: 0
        pageLoading = top != null && top.progress < 100
    }

    /** intent://, market://, tel: 같은 비 웹 스킴은 외부 앱으로 넘긴다. true 면 WebView 에서 로드하지 않음 */
    private fun handleExternalScheme(view: WebView, url: String): Boolean {
        val scheme = url.substringBefore(':', "").lowercase()
        if (scheme in setOf("http", "https", "about", "data", "blob", "javascript", "file")) return false
        try {
            val i = if (scheme == "intent") Intent.parseUri(url, Intent.URI_INTENT_SCHEME)
            else Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
            i.addCategory(Intent.CATEGORY_BROWSABLE)
            i.component = null
            i.selector = null
            try {
                startActivity(i)
            } catch (e: Exception) {
                i.getStringExtra("browser_fallback_url")?.let { view.loadUrl(it) }
            }
        } catch (_: Exception) {
        }
        return true
    }

    private fun handleBack() {
        val top = tabs.lastOrNull()
        when {
            top == null -> finish()
            top.canGoBack() -> top.goBack()
            tabs.size > 1 -> closeTab(top)
            else -> finish()
        }
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        tabs.forEach { it.destroy() }
        tabs.clear()
        // 로그인 후 닫으면 백그라운드 WebView 도 새 세션으로 새로고침
        KeepAliveService.instance?.reloadPage()
        super.onDestroy()
    }
}
