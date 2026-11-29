package dev.stayalive

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.os.Message
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * 로그인/직접 조작용 화면. 서비스와 같은 :web 프로세스라서 쿠키·스토리지를 그대로 공유한다.
 *
 * target="_blank" 링크나 window.open() 으로 열리는 새 창은 탭 스택에 쌓아서 보여준다.
 * (팝업 WebView 를 opener 와 연결해 두기 때문에 OAuth 팝업 로그인처럼 window.opener 를 쓰는 흐름도 동작)
 */
class WebActivity : Activity() {
    private lateinit var container: FrameLayout
    private lateinit var bar: LinearLayout
    private lateinit var barTitle: TextView
    private val tabs = ArrayList<WebView>()

    private val client = object : WebViewClient() {
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
            handleExternalScheme(view, request.url.toString())

        override fun onPageFinished(view: WebView, url: String) {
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
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val pad = (8 * d).toInt()

        barTitle = TextView(this).apply {
            setSingleLine()
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Color.WHITE)
        }
        bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.parseColor("#37474F"))
            setPadding(pad * 2, 0, 0, 0)
            visibility = View.GONE
            addView(barTitle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(Button(this@WebActivity).apply {
                text = "탭 닫기 ✕"
                setOnClickListener { tabs.lastOrNull()?.let { closeTab(it) } }
            })
        }
        container = FrameLayout(this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(container, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        setContentView(root)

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
        container.addView(wv, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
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
        if (!::bar.isInitialized) return
        val top = tabs.lastOrNull()
        bar.visibility = if (tabs.size > 1) View.VISIBLE else View.GONE
        val label = top?.title?.takeIf { it.isNotBlank() } ?: top?.url ?: ""
        barTitle.text = "탭 ${tabs.size}개 · $label"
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

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val top = tabs.lastOrNull()
        when {
            top == null -> super.onBackPressed()
            top.canGoBack() -> top.goBack()
            tabs.size > 1 -> closeTab(top)
            else -> super.onBackPressed()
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
