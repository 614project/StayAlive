package dev.stayalive

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView

object Keys {
    const val PREFS = "stayalive"   // :web 프로세스 전용 (서비스/부트리시버만 접근)
    const val URL = "url"
    const val ENABLED = "enabled"
}

@SuppressLint("SetJavaScriptEnabled")
fun WebView.applyKeepAliveSettings() {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.mediaPlaybackRequiresUserGesture = false
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
    val cm = CookieManager.getInstance()
    cm.setAcceptCookie(true)
    cm.setAcceptThirdPartyCookies(this, true)
}
