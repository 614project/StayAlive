package dev.stayalive

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView

object Keys {
    const val PREFS = "stayalive"   // :web 프로세스 전용 (서비스/부트리시버만 접근)
    const val URL = "url"
    const val ENABLED = "enabled"

    const val CHANNEL = "session"        // 세션 유지 상태 알림 채널
    private const val OLD_CHANNEL = "stayalive"

    /** 앱 어느 프로세스에서 불러도 됨. Android 13+ 에서는 액티비티가 떠 있을 때 처음 만들면 알림 권한 팝업이 뜬다 */
    fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.deleteNotificationChannel(OLD_CHANNEL) // v1.0 의 LOW 채널 (조용한 알림으로 접혀서 잘 안 보였음)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "세션 유지 상태", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "백그라운드에서 세션을 유지하는 동안 상단바에 표시됩니다"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
        )
    }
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
