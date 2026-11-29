package dev.stayalive

import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var urlInput: EditText
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ui = getSharedPreferences("ui", MODE_PRIVATE)
        // 액티비티가 떠 있는 상태에서 채널을 만들어야 Android 13+ 에서 알림 권한 팝업이 뜬다
        Keys.ensureChannel(this)
        val pad = (16 * resources.displayMetrics.density).toInt()
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad * 2, pad, pad)
        }

        urlInput = EditText(this).apply {
            hint = "https://example.com"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine()
            setText(ui.getString("url", "https://"))
        }
        root.addView(urlInput)

        fun btn(label: String, onClick: () -> Unit) {
            root.addView(Button(this).apply {
                text = label
                setOnClickListener { onClick() }
            })
        }

        fun currentUrl(): String? {
            val u = urlInput.text.toString().trim()
            if (!u.startsWith("http")) {
                Toast.makeText(this, "http(s):// 로 시작하는 URL 을 입력하세요", Toast.LENGTH_SHORT).show()
                return null
            }
            ui.edit().putString("url", u).apply()
            return u
        }

        btn("1. 사이트 열어서 로그인") {
            currentUrl()?.let { startActivity(Intent(this, WebActivity::class.java).putExtra("url", it)) }
        }
        btn("2. 세션 유지 시작") {
            currentUrl()?.let {
                if (!notificationsEnabled()) {
                    Toast.makeText(this, "알림이 꺼져 있어 상태 표시가 안 보입니다. '알림 설정'에서 켜 주세요", Toast.LENGTH_LONG).show()
                }
                startForegroundService(
                    Intent(this, KeepAliveService::class.java).putExtra(KeepAliveService.EXTRA_URL, it)
                )
            }
        }
        btn("중지") {
            try {
                startService(Intent(this, KeepAliveService::class.java).setAction(KeepAliveService.ACTION_STOP))
            } catch (_: Exception) {
            }
        }
        btn("배터리 최적화 제외") {
            val pm = getSystemService(POWER_SERVICE) as PowerManager
            val i = if (pm.isIgnoringBatteryOptimizations(packageName))
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            else Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
            startActivity(i)
        }
        btn("오버레이 권한 (타이머 스로틀링 방지)") {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        btn("알림 설정") {
            startActivity(
                Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
            )
        }
        btn("제조사별 절전 해제 가이드") {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://dontkillmyapp.com")))
        }

        status = TextView(this).apply { setPadding(0, pad, 0, 0) }
        root.addView(status)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    private fun notificationsEnabled() =
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).areNotificationsEnabled()

    override fun onResume() {
        super.onResume()
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val bat = pm.isIgnoringBatteryOptimizations(packageName)
        val ovl = Settings.canDrawOverlays(this)
        status.text = "배터리 최적화 제외: ${if (bat) "✅" else "❌"}\n" +
            "오버레이 권한: ${if (ovl) "✅" else "❌"}\n" +
            "알림 허용: ${if (notificationsEnabled()) "✅" else "❌"}\n\n" +
            "삼성/샤오미 등은 설정 > 앱 > StayAlive 에서 '절전 안 함/자동 시작 허용/최근 앱 잠금'도 켜세요."
    }
}
