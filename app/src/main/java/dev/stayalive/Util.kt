package dev.stayalive

import android.annotation.SuppressLint
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebSettings
import android.webkit.WebView
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.runtime.Composable
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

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

/**
 * 상단 상태표시줄을 숨겨 콘텐츠가 화면 전체를 쓰게 한다. 위에서 쓸어내리면 잠깐 나타났다가 다시 숨는다.
 * 다른 앱/알림창에서 돌아오면 시스템이 다시 보여 줄 수 있으므로 포커스를 얻을 때마다 다시 호출한다.
 */
fun Activity.hideStatusBar() {
    WindowCompat.getInsetsController(window, window.decorView).apply {
        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        hide(WindowInsetsCompat.Type.statusBars())
    }
}

/**
 * 상단 바용 인셋. 상태바를 숨기면 위쪽 인셋이 0 이 되어 상단 바가 화면 맨 위(원래 상태바 자리)까지 올라간다.
 * 노치/펀치홀은 위쪽으로는 피하지 않는다 → 그러면 상태바 높이만큼 빈 띠가 남아 풀스크린이 안 되기 때문.
 * 가로 모드에서 옆으로 튀어나온 노치만 좌우로 피한다
 */
val topBarInsets: WindowInsets
    @Composable get() = WindowInsets.systemBars.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
        .union(WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal))

object WebNav {
    /** WebActivity 로 넘기는 시작 URL */
    const val EXTRA_URL = "url"
    /** true: 열려 있는 사이트와 URL 이 다르면 새로 연다. false(재방문): 열린 사이트를 그대로 앞으로 가져온다 */
    const val EXTRA_OPEN_FRESH = "open_fresh"
}
