package dev.stayalive

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScaffoldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.stayalive.ui.theme.StayAliveTheme

class MainActivity : ComponentActivity() {
    private lateinit var uiPrefs: SharedPreferences
    private val batteryAllowed = mutableStateOf(false)
    private val overlayAllowed = mutableStateOf(false)
    private val notificationsAllowed = mutableStateOf(false)
    private val sessionActive = mutableStateOf(false)
    /** 홈 뒤에 사이트 화면(WebActivity)이 살아 있는지. true 면 "사이트 재방문" 버튼을 보여 준다 */
    private val webOpen = mutableStateOf(false)

    /** 사이트가 열려 있을 때 홈에서 뒤로가기를 누르면, 홈을 닫고 사이트가 튀어나오는 대신 앱 전체를 뒤로 보낸다 */
    private val backToBackground = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            moveTaskToBack(true)
        }
    }
    private val recheckWeb = Runnable { refreshWebState() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hideStatusBar()
        onBackPressedDispatcher.addCallback(this, backToBackground)
        uiPrefs = getSharedPreferences("ui", MODE_PRIVATE)
        refreshSessionState()
        // 액티비티가 떠 있는 상태에서 채널을 만들어야 Android 13+ 에서 알림 권한 팝업이 뜬다
        Keys.ensureChannel(this)

        setContent {
            StayAliveTheme {
                var url by rememberSaveable { mutableStateOf(uiPrefs.getString("url", "https://") ?: "https://") }

                StayAliveDashboard(
                    url = url,
                    onUrlChange = { url = it },
                    sessionActive = sessionActive.value,
                    webOpen = webOpen.value,
                    batteryAllowed = batteryAllowed.value,
                    overlayAllowed = overlayAllowed.value,
                    notificationsAllowed = notificationsAllowed.value,
                    onOpenSite = { openSite(url) },
                    onRevisitSite = { revisitSite() },
                    onStartSession = { startSession(url) },
                    onStopSession = { stopSession() },
                    onBatterySettings = { openBatterySettings() },
                    onOverlaySettings = {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    },
                    onNotificationSettings = { openNotificationSettings() },
                    onOpenGuide = {
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://dontkillmyapp.com")))
                    }
                )
            }
        }
    }

    private fun validatedUrl(rawUrl: String): String? {
        val url = rawUrl.trim()
        if (!url.startsWith("http")) {
            Toast.makeText(this, "http(s):// 로 시작하는 URL 을 입력하세요", Toast.LENGTH_SHORT).show()
            return null
        }
        uiPrefs.edit().putString("url", url).apply()
        return url
    }

    /**
     * 사이트 화면이 이미 열려 있으면 새로 만들지 않고 앞으로 가져온다(REORDER_TO_FRONT).
     * 주소가 같으면 재접속 없이 그대로 보여 주고, 주소를 바꿨을 때만 새 주소를 연다
     */
    private fun openSite(rawUrl: String) {
        validatedUrl(rawUrl)?.let {
            startActivity(
                Intent(this, WebActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                    .putExtra(WebNav.EXTRA_URL, it)
                    .putExtra(WebNav.EXTRA_OPEN_FRESH, true)
            )
        }
    }

    /** 열려 있던 사이트 화면을 그대로(로그인 상태·현재 페이지 유지) 다시 띄운다 */
    private fun revisitSite() {
        startActivity(
            Intent(this, WebActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
                // 사이트 화면이 시스템에 의해 정리된 경우에만 이 주소로 새로 열린다
                .putExtra(WebNav.EXTRA_URL, uiPrefs.getString("url", null) ?: "about:blank")
                .putExtra(WebNav.EXTRA_OPEN_FRESH, false)
        )
    }

    /**
     * 같은 태스크에 홈 말고 다른 액티비티(=사이트 화면)가 남아 있으면 사이트가 열려 있는 것이다.
     * WebActivity 는 :web 프로세스라 직접 물어볼 수 없어서 태스크 정보로 판단한다
     */
    private fun refreshWebState() {
        val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        val open = try {
            am.appTasks.any { it.taskInfo.numActivities > 1 }
        } catch (_: Exception) {
            false
        }
        webOpen.value = open
        backToBackground.isEnabled = open
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // 사이트 화면의 "홈" 버튼으로 돌아온 경우: 사이트가 뒤에 살아 있다
        if (intent.getBooleanExtra(EXTRA_FROM_WEB, false)) {
            webOpen.value = true
            backToBackground.isEnabled = true
        }
    }

    private fun startSession(rawUrl: String) {
        validatedUrl(rawUrl)?.let {
            if (!notificationsEnabled()) {
                Toast.makeText(
                    this,
                    "알림이 꺼져 있어 상태 표시가 안 보입니다. 알림 설정에서 켜 주세요",
                    Toast.LENGTH_LONG
                ).show()
            }
            startForegroundService(
                Intent(this, KeepAliveService::class.java).putExtra(KeepAliveService.EXTRA_URL, it)
            )
            sessionActive.value = true
        }
    }

    private fun stopSession() {
        try {
            startService(Intent(this, KeepAliveService::class.java).setAction(KeepAliveService.ACTION_STOP))
            sessionActive.value = false
        } catch (_: Exception) {
            Toast.makeText(this, "세션을 중지하지 못했습니다. 다시 시도해 주세요", Toast.LENGTH_SHORT).show()
        }
    }

    private fun openBatterySettings() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val intent = if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        } else {
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))
        }
        startActivity(intent)
    }

    private fun openNotificationSettings() {
        startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        )
    }

    private fun notificationsEnabled() =
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).areNotificationsEnabled()

    /**
     * 세션 상태는 서비스(:web 프로세스)가 실제로 떠 있는지로 판단한다.
     * Keys.PREFS 는 :web 프로세스가 쓰는 파일이라 메인 프로세스에서 읽으면 캐시된 옛 값이 보인다.
     * (Android 8+ 에서 getRunningServices 는 자기 앱의 서비스만 돌려주므로 이 용도로는 계속 쓸 수 있다)
     */
    @Suppress("DEPRECATION")
    private fun refreshSessionState() {
        val am = getSystemService(ACTIVITY_SERVICE) as ActivityManager
        sessionActive.value = am.getRunningServices(Int.MAX_VALUE)
            .any { it.service.className == KeepAliveService::class.java.name && it.started }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        // 알림창을 내렸다 올리면 포커스가 돌아온다 → 알림에서 중지한 경우도 반영
        if (hasFocus) {
            refreshSessionState()
            hideStatusBar()
        }
    }

    override fun onResume() {
        super.onResume()
        refreshSessionState()
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        batteryAllowed.value = pm.isIgnoringBatteryOptimizations(packageName)
        overlayAllowed.value = Settings.canDrawOverlays(this)
        notificationsAllowed.value = notificationsEnabled()
        refreshWebState()
        // 사이트 화면을 "닫기" 로 끝낸 직후에는 태스크 정보에 아직 남아 있을 수 있어 잠시 뒤 한 번 더 확인
        window.decorView.removeCallbacks(recheckWeb)
        window.decorView.postDelayed(recheckWeb, 600)
    }

    override fun onPause() {
        window.decorView.removeCallbacks(recheckWeb)
        super.onPause()
    }

    companion object {
        const val EXTRA_FROM_WEB = "from_web"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StayAliveDashboard(
    url: String,
    onUrlChange: (String) -> Unit,
    sessionActive: Boolean,
    webOpen: Boolean,
    batteryAllowed: Boolean,
    overlayAllowed: Boolean,
    notificationsAllowed: Boolean,
    onOpenSite: () -> Unit,
    onRevisitSite: () -> Unit,
    onStartSession: () -> Unit,
    onStopSession: () -> Unit,
    onBatterySettings: () -> Unit,
    onOverlaySettings: () -> Unit,
    onNotificationSettings: () -> Unit,
    onOpenGuide: () -> Unit
) {
    Scaffold(
        // 엣지 투 엣지에서는 키보드가 창을 줄여 주지 않으므로 IME 인셋을 직접 반영한다
        contentWindowInsets = ScaffoldDefaults.contentWindowInsets.union(WindowInsets.ime),
        topBar = {
            TopAppBar(
                // 상태바를 숨겨도 노치/펀치홀은 피한다
                windowInsets = topBarInsets,
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painterResource(R.drawable.ic_sync),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("StayAlive", style = MaterialTheme.typography.titleLarge)
                            Text(
                                "백그라운드 세션 키퍼",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onNotificationSettings) {
                        Icon(painterResource(R.drawable.ic_notifications_none), contentDescription = "알림 설정")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface
                )
            )
        }
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            SessionHero(sessionActive)
            if (webOpen) RevisitSite(onRevisitSite)
            SiteInput(url, onUrlChange, onOpenSite)
            StartActions(sessionActive, onOpenSite, onStartSession, onStopSession)
            PermissionSettings(
                batteryAllowed = batteryAllowed,
                overlayAllowed = overlayAllowed,
                notificationsAllowed = notificationsAllowed,
                onBatterySettings = onBatterySettings,
                onOverlaySettings = onOverlaySettings,
                onNotificationSettings = onNotificationSettings
            )
            ManufacturerGuide(onOpenGuide)
        }
    }
}

@Composable
private fun SessionHero(active: Boolean) {
    val container = if (active) MaterialTheme.colorScheme.primaryContainer
    else MaterialTheme.colorScheme.secondaryContainer
    val content = if (active) MaterialTheme.colorScheme.onPrimaryContainer
    else MaterialTheme.colorScheme.onSecondaryContainer

    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = container)
    ) {
        Column(Modifier.padding(24.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = content.copy(alpha = 0.10f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(content)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(
                            if (active) "세션 유지 중" else "시작할 준비 완료",
                            style = MaterialTheme.typography.labelLarge,
                            color = content
                        )
                    }
                }
                Icon(
                    painterResource(R.drawable.ic_sync),
                    contentDescription = null,
                    modifier = Modifier.size(36.dp),
                    tint = content.copy(alpha = 0.55f)
                )
            }
            Spacer(Modifier.height(24.dp))
            Text(
                if (active) "로그인 세션을\n계속 지키고 있어요" else "로그인 세션을\n더 오래, 끊김 없이",
                style = MaterialTheme.typography.headlineMedium,
                color = content
            )
            Spacer(Modifier.height(12.dp))
            Text(
                if (active) "앱을 닫아도 백그라운드에서 연결을 관리합니다.\n알림에서 언제든 새로고침하거나 중지할 수 있어요."
                else "한 번 로그인해 두면 StayAlive가 백그라운드에서\n웹 연결과 세션 갱신을 도와드립니다.",
                style = MaterialTheme.typography.bodyMedium,
                color = content.copy(alpha = 0.78f)
            )
        }
    }
}

/** 홈으로 돌아와도 사이트 화면은 살아 있으므로, 재접속 없이 그대로 돌아가는 버튼 */
@Composable
private fun RevisitSite(onClick: () -> Unit) {
    FilledTonalButton(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .height(64.dp),
        shape = RoundedCornerShape(20.dp)
    ) {
        Icon(painterResource(R.drawable.ic_history), contentDescription = null)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("사이트 재방문", style = MaterialTheme.typography.titleMedium)
            Text(
                "열어 둔 화면으로 다시 접속 없이 돌아갑니다",
                style = MaterialTheme.typography.bodySmall
            )
        }
        Icon(painterResource(R.drawable.ic_chevron_right), contentDescription = null)
    }
}

@Composable
private fun SiteInput(
    url: String,
    onUrlChange: (String) -> Unit,
    onOpenSite: () -> Unit
) {
    Column {
        Text("연결할 사이트", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            "로그인할 웹사이트의 전체 주소를 입력하세요",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            value = url,
            onValueChange = onUrlChange,
            modifier = Modifier.fillMaxWidth(),
            textStyle = MaterialTheme.typography.bodyLarge,
            placeholder = { Text("https://example.com") },
            leadingIcon = { Icon(painterResource(R.drawable.ic_language), contentDescription = null) },
            trailingIcon = {
                if (url.isNotEmpty()) {
                    IconButton(onClick = { onUrlChange("") }) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = "주소 지우기")
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(18.dp),
            keyboardOptions = KeyboardOptions(
                keyboardType = KeyboardType.Uri,
                imeAction = ImeAction.Go
            ),
            keyboardActions = KeyboardActions(onGo = { onOpenSite() })
        )
    }
}

@Composable
private fun StartActions(
    active: Boolean,
    onOpenSite: () -> Unit,
    onStartSession: () -> Unit,
    onStopSession: () -> Unit
) {
    Column {
        Text("간단한 2단계로 시작", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(14.dp))
        OutlinedCard(
            onClick = onOpenSite,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp)
        ) {
            Row(
                modifier = Modifier.padding(18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StepNumber("1")
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("사이트 열고 로그인", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "내장 브라우저에서 평소처럼 로그인하세요",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(8.dp))
                Icon(
                    painterResource(R.drawable.ic_login),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = onStartSession,
            modifier = Modifier
                .fillMaxWidth()
                .height(64.dp),
            shape = RoundedCornerShape(20.dp),
            contentPadding = ButtonDefaults.ContentPadding
        ) {
            StepNumber(
                label = "2",
                background = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.14f),
                foreground = MaterialTheme.colorScheme.onPrimary
            )
            Spacer(Modifier.width(12.dp))
            Text(
                if (active) "세션 유지 다시 시작" else "세션 유지 시작",
                style = MaterialTheme.typography.titleMedium
            )
            Spacer(Modifier.weight(1f))
            Icon(painterResource(R.drawable.ic_play_arrow), contentDescription = null)
        }
        // 상태 표시가 늦게 갱신되더라도 언제든 중지할 수 있도록 중지 버튼은 항상 보여 준다
        TextButton(
            onClick = onStopSession,
            modifier = Modifier
                .align(Alignment.CenterHorizontally)
                .padding(top = 4.dp),
            colors = ButtonDefaults.textButtonColors(
                contentColor = if (active) MaterialTheme.colorScheme.error
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
        ) {
            Icon(painterResource(R.drawable.ic_stop), contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(Modifier.width(6.dp))
            Text("세션 유지 중지")
        }
    }
}

@Composable
private fun StepNumber(
    label: String,
    background: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primaryContainer,
    foreground: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onPrimaryContainer
) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(background),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
            color = foreground
        )
    }
}

@Composable
private fun PermissionSettings(
    batteryAllowed: Boolean,
    overlayAllowed: Boolean,
    notificationsAllowed: Boolean,
    onBatterySettings: () -> Unit,
    onOverlaySettings: () -> Unit,
    onNotificationSettings: () -> Unit
) {
    Column {
        Text("안정적인 실행을 위한 설정", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            "권한을 모두 허용하면 백그라운드에서 더 오래 동작합니다",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(14.dp))
        Card(
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.42f)
            )
        ) {
            Column {
                PermissionRow(
                    icon = painterResource(R.drawable.ic_battery_saver),
                    title = "배터리 최적화 제외",
                    description = "절전 모드의 실행 제한을 해제합니다",
                    allowed = batteryAllowed,
                    onClick = onBatterySettings
                )
                SettingsDivider()
                PermissionRow(
                    icon = painterResource(R.drawable.ic_layers),
                    title = "오버레이 권한",
                    description = "웹 타이머의 스로틀링을 완화합니다",
                    allowed = overlayAllowed,
                    onClick = onOverlaySettings
                )
                SettingsDivider()
                PermissionRow(
                    icon = painterResource(R.drawable.ic_notifications_none),
                    title = "알림 허용",
                    description = "세션 상태와 빠른 제어를 표시합니다",
                    allowed = notificationsAllowed,
                    onClick = onNotificationSettings
                )
            }
        }
    }
}

@Composable
private fun SettingsDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(start = 72.dp, end = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
    )
}

@Composable
private fun PermissionRow(
    icon: Painter,
    title: String,
    description: String,
    allowed: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .clickable(onClick = onClick)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(CircleShape)
                .background(
                    if (allowed) MaterialTheme.colorScheme.primaryContainer
                    else MaterialTheme.colorScheme.surface
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = if (allowed) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(16.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(2.dp))
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.width(10.dp))
        Surface(
            shape = CircleShape,
            color = if (allowed) MaterialTheme.colorScheme.primaryContainer
            else MaterialTheme.colorScheme.surface
        ) {
            Text(
                if (allowed) "완료" else "설정",
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                style = MaterialTheme.typography.labelMedium,
                color = if (allowed) MaterialTheme.colorScheme.onPrimaryContainer
                else MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold
            )
        }
        Icon(
            painterResource(R.drawable.ic_chevron_right),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ManufacturerGuide(onClick: () -> Unit) {
    Column {
        Card(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
            )
        ) {
            Row(
                modifier = Modifier.padding(20.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "제조사별 절전 설정 가이드",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "기기에 맞는 추가 설정을 DontKillMyApp에서 확인하세요",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.75f)
                    )
                }
                Spacer(Modifier.width(16.dp))
                Icon(
                    painterResource(R.drawable.ic_open_in_new),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                painterResource(R.drawable.ic_check_circle),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(8.dp))
            Text(
                "삼성·샤오미 등은 자동 시작 허용과 최근 앱 잠금도 함께 설정해 주세요.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
