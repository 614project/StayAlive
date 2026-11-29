package dev.stayalive

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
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
        const val EXTRA_URL = "url"

        private const val CHANNEL = "stayalive"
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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = getSharedPreferences(Keys.PREFS, MODE_PRIVATE)
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "StayAlive", NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            prefs.edit().putBoolean(Keys.ENABLED, false).commit()
            stopSelf()
            return START_NOT_STICKY
        }

        val newUrl = intent?.getStringExtra(EXTRA_URL)
        if (newUrl != null) prefs.edit().putString(Keys.URL, newUrl).commit()
        prefs.edit().putBoolean(Keys.ENABLED, true).commit()

        // 5초 규칙: 무조건 먼저 호출
        startForeground(NOTIF_ID, buildNotification("시작 중…"))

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
                if (ticks % PING_EVERY_TICKS == 0) it.evaluateJavascript(PING_JS, null)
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
                android.webkit.CookieManager.getInstance().flush()
                updateNotification()
            }

            override fun onReceivedError(
                view: WebView, req: WebResourceRequest, err: WebResourceError
            ) {
                if (req.isForMainFrame) handler.postDelayed({ webView?.reload() }, 30_000)
            }

            // 렌더러 프로세스가 죽으면 WebView 를 새로 만든다
            override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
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
    private fun buildNotification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, KeepAliveService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        @Suppress("DEPRECATION")
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle("StayAlive")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "중지", stop)
            .build()
    }

    private fun updateNotification() {
        val time = if (lastLoadWall == 0L) "-" else
            SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(lastLoadWall))
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification("세션 유지 중 · 마지막 로드 $time"))
    }
}
