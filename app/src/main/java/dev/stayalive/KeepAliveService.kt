package dev.stayalive

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class KeepAliveService : Service() {

    companion object {
        const val ACTION_STOP = "dev.stayalive.STOP"
        const val ACTION_RELOAD = "dev.stayalive.RELOAD"
        const val EXTRA_URL = "url"

        private const val NOTIF_ID = 1

        // ===== 튜닝 값 =====
        private const val TICK_MS = 60_000L        // 워치독 주기
        private const val PING_EVERY_TICKS = 5     // 5분마다 fetch 핑 (세션 갱신용)
        private const val RELOAD_EVERY_TICKS = 30  // 30분마다 새로고침 (0이면 끔)
        private const val OVERLAY_PX = 1           // 오버레이 WebView 크기. 레이아웃 깨지면 키울 것

        private const val PING_JS =
            "fetch(location.href,{method:'HEAD',credentials:'include',cache:'no-store'}).catch(function(){})"

        @Volatile
        var instance: KeepAliveService? = null

        fun scheduleRestart(ctx: Context, delayMs: Long = 3_000) {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val pi = PendingIntent.getForegroundService(
                ctx, 2, Intent(ctx, KeepAliveService::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            val at = SystemClock.elapsedRealtime() + delayMs
            try {
                am.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
            } catch (e: SecurityException) {
                am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, pi)
            }
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences
    private var webView: WebView? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var ticks = 0
    private var lastLoadWall = 0L
    private var lastPingWall = 0L
    private var sessionStartWall = 0L
    private var state = "시작 중…"

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = getSharedPreferences(Keys.PREFS, MODE_PRIVATE)
        Keys.ensureChannel(this)
        sessionStartWall = System.currentTimeMillis()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            prefs.edit().putBoolean(Keys.ENABLED, false).commit()
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RELOAD) {
            if (webView != null) {
                state = "새로고침 중…"
                updateNotification()
                webView?.reload()
                return START_STICKY
            }
            // 서비스가 막 되살아난 경우엔 아래 일반 시작 경로로 진행
        }

        val newUrl = intent?.getStringExtra(EXTRA_URL)
        if (newUrl != null) prefs.edit().putString(Keys.URL, newUrl).commit()
        prefs.edit().putBoolean(Keys.ENABLED, true).commit()

        // 5초 규칙: 무조건 먼저 호출
        startForeground(NOTIF_ID, buildNotification())

        val url = prefs.getString(Keys.URL, null)
        if (url == null) {
            prefs.edit().putBoolean(Keys.ENABLED, false).commit()
            stopSelf()
            return START_NOT_STICKY
        }

        acquireLocks()
        val hadView = webView != null
        ensureWebView(url)
        if (hadView && newUrl != null) webView?.loadUrl(newUrl)

        handler.removeCallbacks(tick)
        handler.post(tick)
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (prefs.getBoolean(Keys.ENABLED, false)) scheduleRestart(this)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        destroyWebView()
        wakeLock?.let { if (it.isHeld) it.release() }
        wifiLock?.let { if (it.isHeld) it.release() }
        instance = null
        // 사용자가 중지한 게 아닌데 destroy 됐다면 되살린다
        if (prefs.getBoolean(Keys.ENABLED, false)) scheduleRestart(this)
        super.onDestroy()
    }

    fun reloadPage() {
        handler.post { webView?.reload() }
    }

    // ---------- 워치독 ----------
    private val tick = object : Runnable {
        override fun run() {
            ticks++
            val url = prefs.getString(Keys.URL, null)
            if (webView == null && url != null) ensureWebView(url)

            webView?.let {
                // Chromium 스로틀링 방지
                it.onResume()
                it.resumeTimers()
                if (ticks % PING_EVERY_TICKS == 0) {
                    it.evaluateJavascript(PING_JS, null)
                    lastPingWall = System.currentTimeMillis()
                }
                if (RELOAD_EVERY_TICKS > 0 && ticks % RELOAD_EVERY_TICKS == 0) it.reload()
            }
            android.webkit.CookieManager.getInstance().flush()
            updateNotification()
            handler.postDelayed(this, TICK_MS)
        }
    }

    // ---------- WebView ----------
    private fun ensureWebView(url: String) {
        if (webView != null) return
        val wv = WebView(applicationContext)
        wv.applyKeepAliveSettings()
        wv.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView, u: String) {
                lastLoadWall = System.currentTimeMillis()
                state = "세션 유지 중"
                android.webkit.CookieManager.getInstance().flush()
                updateNotification()
            }

            override fun onReceivedError(
                view: WebView, req: WebResourceRequest, err: WebResourceError
            ) {
                if (req.isForMainFrame) {
                    state = "연결 오류 · 30초 후 재시도"
                    updateNotification()
                    handler.postDelayed({ webView?.reload() }, 30_000)
                }
            }

            // 렌더러 프로세스가 죽으면 WebView 를 새로 만든다
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                state = "페이지 복구 중…"
                updateNotification()
                destroyWebView()
                handler.postDelayed({
                    prefs.getString(Keys.URL, null)?.let { ensureWebView(it) }
                }, 2_000)
                return true
            }
        }
        webView = wv
        attachOverlay(wv)
        wv.loadUrl(url)
    }

    /** 1x1 오버레이에 붙여서 "화면에 보이는 WebView" 로 취급되게 함 → 타이머/렌더링 스로틀링 완화 */
    private fun attachOverlay(wv: WebView) {
        if (!Settings.canDrawOverlays(this)) return
        val lp = WindowManager.LayoutParams(
            OVERLAY_PX, OVERLAY_PX,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        lp.gravity = Gravity.TOP or Gravity.START
        try {
            (getSystemService(WINDOW_SERVICE) as WindowManager).addView(wv, lp)
        } catch (_: Exception) {
        }
    }

    private fun destroyWebView() {
        webView?.let {
            try {
                (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it)
            } catch (_: Exception) {
            }
            it.destroy()
        }
        webView = null
    }

    // ---------- 락 ----------
    @Suppress("DEPRECATION")
    private fun acquireLocks() {
        if (wakeLock == null) {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "stayalive:cpu")
                .apply { setReferenceCounted(false) }
        }
        if (wakeLock?.isHeld == false) wakeLock?.acquire()

        if (wifiLock == null) {
            val wifi = applicationContext.getSystemService(WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            wifiLock = wifi.createWifiLock(mode, "stayalive:wifi").apply { setReferenceCounted(false) }
        }
        if (wifiLock?.isHeld == false) wifiLock?.acquire()
    }

    // ---------- 알림 ----------
    private fun hhmm(t: Long) =
        if (t == 0L) "-" else SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(t))

    private fun buildNotification(): Notification {
        val url = prefs.getString(Keys.URL, null)
        val host = url?.let { android.net.Uri.parse(it).host } ?: "사이트 없음"
        val open = PendingIntent.getActivity(
            this, 0,
            // 이미 떠 있는 홈 화면을 앞으로 가져온다 (홈이 계속 쌓이지 않게, 열린 사이트도 그대로 둠)
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
            PendingIntent.FLAG_IMMUTABLE
        )
        val reload = PendingIntent.getService(
            this, 3, Intent(this, KeepAliveService::class.java).setAction(ACTION_RELOAD),
            PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, KeepAliveService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val detail = "마지막 로드 ${hhmm(lastLoadWall)} · 마지막 핑 ${hhmm(lastPingWall)}"
        val big = "$state\n$host\n$detail\n시작 ${hhmm(sessionStartWall)} (오른쪽 시간은 유지 경과)"
        @Suppress("DEPRECATION")
        return Notification.Builder(this, Keys.CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle("$state · $host")
            .setContentText(detail)
            .setStyle(Notification.BigTextStyle().bigText(big))
            .setWhen(sessionStartWall)
            .setShowWhen(true)
            .setUsesChronometer(true)          // 알림에 경과 시간 타이머 표시
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_popup_sync, "새로고침", reload)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "중지", stop)
            .build()
    }

    /** 매 틱마다 다시 게시 → 사용자가 스와이프로 지워도 1분 안에 다시 나타남 */
    private fun updateNotification() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification())
    }
}
