package dev.stayalive

import android.app.Activity
import android.os.Bundle
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient

/** 로그인/직접 조작용 화면. 서비스와 같은 :web 프로세스라서 쿠키·스토리지를 그대로 공유한다. */
class WebActivity : Activity() {
    private lateinit var wv: WebView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        wv = WebView(this)
        wv.applyKeepAliveSettings()
        wv.webViewClient = WebViewClient()
        setContentView(wv)
        wv.loadUrl(intent.getStringExtra("url") ?: "about:blank")
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (wv.canGoBack()) wv.goBack() else super.onBackPressed()
    }

    override fun onPause() {
        CookieManager.getInstance().flush()
        super.onPause()
    }

    override fun onDestroy() {
        wv.destroy()
        // 로그인 후 닫으면 백그라운드 WebView 도 새 세션으로 새로고침
        KeepAliveService.instance?.reloadPage()
        super.onDestroy()
    }
}
