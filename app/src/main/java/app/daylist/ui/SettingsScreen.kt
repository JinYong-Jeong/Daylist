@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
package app.daylist.ui

import android.Manifest
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.LocalActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.daylist.data.*
import app.daylist.sync.Surfaces
import app.daylist.widget.ChecklistReceiver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable fun SettingsSheet(vm: DaylistViewModel, theme: String, onTheme: (String) -> Unit, onConnect: () -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val prefs = vm.app.settings
    var notifications by remember { mutableStateOf(prefs.notifications) }
    var publicNotification by remember { mutableStateOf(prefs.publicNotification) }
    var widgetTextSize by remember { mutableIntStateOf(prefs.widgetTextSize) }
    var lockHelp by remember { mutableStateOf(false) }
    val connectionName = remember { runCatching { prefs.connection()?.sourceName }.getOrNull() }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        notifications = granted; prefs.notifications = granted
        vm.action { Surfaces.update(context); if (!granted) vm.notices.emit(Notice("시스템 설정에서 알림을 허용해 주세요.")) }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = MaterialTheme.colorScheme.background, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 28.dp)) {
            Text("나에게 맞게", style = MaterialTheme.typography.headlineMedium)
            Text("가볍고 편안한 하루의 설정", color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp, bottom = 26.dp))
            SettingsLabel("NOTION")
            Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(20.dp)) {
                Row(Modifier.fillMaxWidth().clickable(onClick = onConnect).padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Outlined.Link, null, tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                        Text(connectionName ?: if (prefs.demo) "예시 공간" else "연결되지 않음", fontWeight = FontWeight.Medium)
                        Text(if (connectionName != null) "연결 정보 변경" else "내 Notion DB 연결하기", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
                    }
                    Icon(Icons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(24.dp)); SettingsLabel("화면")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("system" to "시스템", "light" to "라이트", "dark" to "다크").forEach { (value, label) ->
                    FilterChip(selected = theme == value, onClick = { onTheme(value) }, label = { Text(label) })
                }
            }
            Spacer(Modifier.height(22.dp)); SettingsLabel("잠금화면")
            SettingSwitch("오늘의 할 일 알림", "소리 없이 오늘 목록을 표시합니다.", notifications) { enabled ->
                if (enabled && Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                else {
                    notifications = enabled; prefs.notifications = enabled
                    vm.action {
                        Surfaces.update(context)
                        if (enabled && !NotificationManagerCompat.from(context).areNotificationsEnabled()) vm.notices.emit(Notice("시스템 알림 설정에서 Daylist를 허용해 주세요."))
                    }
                }
            }
            SettingSwitch("잠금화면에 제목 공개", "꺼두면 할 일 개수만 공개합니다.", publicNotification, enabled = notifications) {
                publicNotification = it; prefs.publicNotification = it; vm.action { Surfaces.update(context) }
            }
            TextButton(onClick = { context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)) }) { Text("시스템 알림 설정 열기", fontSize = 12.sp) }
            Text("잠금화면 표시 방식은 One UI의 알림 설정을 따릅니다.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = { lockHelp = !lockHelp }) { Text("잠금화면에서 보는 방법", fontSize = 12.sp) }
            if (lockHelp) Surface(color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("1. 위의 ‘오늘의 할 일 알림’을 켜고 알림 권한을 허용하세요.", fontSize = 12.sp)
                    Text("2. 할 일 제목까지 보려면 ‘잠금화면에 제목 공개’를 켜세요.", fontSize = 12.sp)
                    Text("3. 휴대폰 설정 → 알림 → 앱 알림 → Daylist에서 알림을 허용하고 잠금 중 내용을 항상 표시하도록 설정하세요.", fontSize = 12.sp)
                    Text("4. 화면을 잠근 뒤 알림을 확인하세요. 아이콘만 보이면 휴대폰의 잠금화면 알림 표시 방식을 카드로 바꾸세요.", fontSize = 12.sp)
                    Text("메뉴 이름과 표시 줄 수는 One UI 버전에 따라 다를 수 있습니다.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Spacer(Modifier.height(24.dp)); SettingsLabel("홈 화면 위젯")
            Text("목록을 보고, 앱을 열지 않고 체크하세요.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("글씨 크기", modifier = Modifier.padding(top = 16.dp), fontSize = 13.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("작게", "보통", "크게").forEachIndexed { value, label ->
                    FilterChip(selected = widgetTextSize == value, onClick = {
                        widgetTextSize = value; prefs.widgetTextSize = value; vm.action { Surfaces.update(context) }
                    }, label = { Text(label) }, modifier = Modifier.testTag("widget_size_$value"))
                }
            }
            Text("체크리스트 위젯에 적용됩니다.", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                listOf("체크리스트 추가").forEach { label ->
                    OutlinedButton(onClick = {
                        val manager = AppWidgetManager.getInstance(context)
                        if (manager.isRequestPinAppWidgetSupported) manager.requestPinAppWidget(ComponentName(context, ChecklistReceiver::class.java), null, null)
                        else vm.action { vm.notices.emit(Notice("홈 화면을 길게 눌러 위젯에서 Daylist를 추가해 주세요.")) }
                    }, shape = RoundedCornerShape(14.dp)) { Text(label, fontSize = 12.sp) }
                }
            }
            Spacer(Modifier.height(26.dp)); SettingsLabel("동기화")
            Text("새 할 일과 체크·제목·날짜 변경은 먼저 기기에 저장하고 연결되면 Notion에 전송합니다. Notion의 중요도(상·중·하)는 자동으로 표시합니다. 속성이 없으면 별표를 사용합니다. 별표와 직접 바꾼 순서는 이 휴대폰에 저장됩니다.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp, lineHeight = 21.sp)
            Spacer(Modifier.height(8.dp))
            Text("자동 새로고침은 15분 주기로 예약되며 절전 상태에서는 늦어질 수 있습니다. 상주 서비스와 광고·분석 도구를 사용하지 않습니다.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 19.sp)
            Spacer(Modifier.height(22.dp)); Text("daylist.  ${app.daylist.BuildConfig.VERSION_NAME}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp)
        }
    }
}
@Composable private fun SettingsLabel(label: String) {
    Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(bottom = 10.dp))
}
@Composable private fun SettingSwitch(title: String, subtitle: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) { Text(title, fontSize = 15.sp); Text(subtitle, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        Switch(checked, onChange, enabled = enabled)
    }
}

@Composable fun ConnectionSheet(vm: DaylistViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var token by remember { mutableStateOf("") }
    var database by remember { mutableStateOf(runCatching { vm.app.settings.connection()?.databaseId }.getOrNull() ?: "") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var sources by remember { mutableStateOf<List<SourceChoice>>(emptyList()) }
    var selected by remember { mutableStateOf<SourceChoice?>(null) }
    val activity = LocalActivity.current
    DisposableEffect(activity) {
        val window = activity?.window
        window?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window?.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
    ModalBottomSheet(onDismissRequest = { if (!busy) onDismiss() }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().padding(horizontal = 24.dp).padding(bottom = 32.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text("Notion과 연결", style = MaterialTheme.typography.headlineMedium)
            Text("연결하면 목록을 자동으로 가져오고\n오프라인에서도 볼 수 있도록 저장합니다.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
            OutlinedTextField(token, { token = it; sources = emptyList(); selected = null }, label = { Text("Internal Integration Token") },
                placeholder = { Text(if (vm.app.settings.hasConnection) "비워두면 저장된 토큰 사용" else "ntn_…") },
                modifier = Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation(), singleLine = true, enabled = !busy, shape = RoundedCornerShape(16.dp))
            OutlinedTextField(database, { database = it; sources = emptyList(); selected = null }, label = { Text("Database ID 또는 페이지 링크") }, modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy, shape = RoundedCornerShape(16.dp))
            if (sources.size > 1) {
                Text("데이터 소스를 선택해 주세요", fontWeight = FontWeight.Medium)
                sources.forEach { source ->
                    Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { selected = source }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected?.id == source.id, { selected = source }, enabled = !busy)
                        Text(source.name)
                    }
                }
            }
            if (error != null) Text(error!!, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
            Button(onClick = {
                busy = true; error = null
                scope.launch {
                    try {
                        val effectiveToken = token.trim().ifBlank { vm.app.settings.connection()?.token ?: "" }
                        require(effectiveToken.isNotBlank()) { "Integration Token을 입력해 주세요." }
                        val id = NotionApi.normalizeDatabaseId(database)
                        val available = if (sources.isEmpty()) vm.repository.api.sources(effectiveToken, id) else sources
                        require(available.isNotEmpty()) { "DB에 데이터 소스가 없습니다." }
                        sources = available
                        val source = selected ?: available.singleOrNull()
                        if (source != null) {
                            val connection = vm.repository.api.validate(effectiveToken, id, source)
                            vm.repository.connect(connection)
                            token = ""
                            onDismiss()
                            vm.notices.emit(Notice("Notion 목록을 가져왔어요."))
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = if (e is java.io.IOException && e !is NotionFailure) "인터넷 연결을 확인해 주세요. 처음 연결할 때는 네트워크가 필요합니다." else e.message ?: "연결하지 못했습니다." }
                    finally { busy = false }
                }
            }, enabled = !busy, modifier = Modifier.fillMaxWidth().height(54.dp), shape = RoundedCornerShape(16.dp)) {
                if (busy) { CircularProgressIndicator(Modifier.size(19.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary); Spacer(Modifier.width(10.dp)) }
                Text(if (busy) "목록을 가져오는 중…" else "연결하고 불러오기")
            }
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("연결 전, 한 번만 준비해 주세요", fontWeight = FontWeight.Medium, fontSize = 14.sp)
                    Text("1. Notion에서 내부 연결을 만들고 읽기·수정 권한을 켭니다.\n2. 할 일 DB의 연결 메뉴에서 해당 연결을 추가합니다.\n3. 이름(제목), 날짜(날짜), 완료(체크박스) 속성을 확인합니다.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, lineHeight = 20.sp)
                    TextButton(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.notion.so/profile/integrations"))) }) { Text("Notion 연결 관리 열기", fontSize = 12.sp); Spacer(Modifier.width(6.dp)); Icon(Icons.AutoMirrored.Outlined.OpenInNew, null, Modifier.size(14.dp)) }
                }
            }
            Text("토큰은 이 기기의 Android Keystore로 암호화됩니다. 연결을 바꿀 때 전송 대기 중인 변경은 보호됩니다.", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
        }
    }
}
