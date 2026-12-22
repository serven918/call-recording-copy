@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.calltranscript.app

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Face
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread


class MainActivity : ComponentActivity() {
    private var resumeTick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()   // 内容延伸到状态栏 / 导航栏下面，由界面自己留出空间
        setContent {
            AppTheme { MainScreen(resumeTick) }
        }
    }

    override fun onStop() {
        super.onStop()
        AudioPlayer.pause()
    }

    override fun onResume() {
        super.onResume()
        RecordStore.reload()
        CallMonitorService.sync(this)                               // 确保后台服务在运行
        thread { runCatching { AutoClean.run(applicationContext) } } // 自动删除过期记录和录音
        Updater.autoCheck(this)                                     // 每天自动检查一次新版本
        if (Prefs.isEnabled(this)) TranscribeWorker.runNow(this)   // 打开 App 时补处理漏掉的录音
        resumeTick++
    }
}

private val audioPermission =
    if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_AUDIO
    else Manifest.permission.READ_EXTERNAL_STORAGE

private fun neededPermissions(): Array<String> = buildList {
    add(audioPermission)
    add(Manifest.permission.READ_PHONE_STATE)
    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
}.toTypedArray()

private fun hasCorePermissions(ctx: Context) =
    listOf(audioPermission, Manifest.permission.READ_PHONE_STATE)
        .all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }


@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainScreen(resumeTick: Int) {
    val ctx = LocalContext.current
    val records by RecordStore.records.collectAsStateWithLifecycle()
    val status by Scanner.status.collectAsStateWithLifecycle()
    val lastError by Scanner.lastError.collectAsStateWithLifecycle()

    var mode by remember { mutableStateOf(Prefs.mode(ctx)) }
    val enabled = mode != Prefs.MODE_OFF
    var permsOk by remember { mutableStateOf(hasCorePermissions(ctx)) }
    var hasKey by remember { mutableStateOf(Engine.hasKey(ctx)) }
    var recordingCount by remember { mutableIntStateOf(-1) }
    var pendingCount by remember { mutableIntStateOf(0) }
    var failedCount by remember { mutableIntStateOf(0) }
    var online by remember { mutableStateOf(true) }
    var batteryOk by remember { mutableStateOf(Brand.ignoringBatteryOptimizations(ctx)) }
    var allFilesOk by remember { mutableStateOf(AutoClean.canDeleteSilently()) }
    var showBackgroundHelp by remember { mutableStateOf(false) }

    fun refreshChecks() {
        batteryOk = Brand.ignoringBatteryOptimizations(ctx)
        allFilesOk = AutoClean.canDeleteSilently()
        permsOk = hasCorePermissions(ctx)
        hasKey = Engine.hasKey(ctx)
        online = Scanner.isOnline(ctx)
        failedCount = Prefs.failed(ctx).size
        thread {
            recordingCount = if (permsOk) Scanner.findCallRecordings(ctx).size else -1
            pendingCount = if (permsOk && Prefs.isEnabled(ctx)) Scanner.pending(ctx).size else 0
        }
    }
    LaunchedEffect(resumeTick, status) { refreshChecks() }

    val versionName = remember {
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
    }

    // 底部导航：0 = 通话记录，1 = 设置
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    androidx.activity.compose.BackHandler(enabled = tab == 1) { tab = 0 }
    var showHelp by remember { mutableStateOf(false) }
    var showKeyDialog by remember { mutableStateOf(false) }
    // 更新后第一次打开，自动显示这次更新的内容
    var showChangelog by remember { mutableStateOf(Prefs.seenVersion(ctx) != versionName) }

    // 选择性删除
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<Long>()) }
    var confirmDeleteSelected by remember { mutableStateOf(false) }
    var confirmDeleteId by remember { mutableStateOf<Long?>(null) }
    var showRecordingGuide by remember { mutableStateOf(false) }
    var showAutoDelete by remember { mutableStateOf(false) }
    val cleanPending by AutoClean.pending.collectAsStateWithLifecycle()
    var autoDays by remember { mutableIntStateOf(AutoClean.days(ctx)) }
    var autoAudio by remember { mutableStateOf(AutoClean.includeAudio(ctx)) }
    // 过期录音：没有「所有文件访问」时，由用户在系统确认框里一次性删除
    val cleanLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) {
        if (it.resultCode == android.app.Activity.RESULT_OK) {
            Toast.makeText(ctx, "已删除 ${cleanPending.size} 个过期录音", Toast.LENGTH_SHORT).show()
            AutoClean.clearPending()
        }
    }
    fun confirmCleanPending() {
        val uris = cleanPending.map { it.uri }
        if (uris.isEmpty()) return
        val direct = mutableListOf<Uri>()
        val sender = runCatching { AudioFiles.prepareDelete(ctx, uris, direct) }.getOrNull()
        if (sender != null) cleanLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(sender).build())
        else { AutoClean.clearPending(); Toast.makeText(ctx, "已删除 ${direct.size} 个过期录音", Toast.LENGTH_SHORT).show() }
    }
    fun openAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= 30) {
            val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:${ctx.packageName}"))
            if (runCatching { ctx.startActivity(i) }.isFailure)
                runCatching { ctx.startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) }
        }
    }
    // 按日期分组：今天默认展开，其他日期默认收起
    val todayKey = remember { SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date()) }
    var expandedDays by remember { mutableStateOf(setOf(todayKey)) }

    // ---- 删除手机里的录音文件（安卓 11+ 需要在系统对话框里确认）----
    var pendingAudioDelete by remember { mutableStateOf<List<CallRecord>>(emptyList()) }
    var pendingDeleteRecordsToo by remember { mutableStateOf(false) }
    fun finishAudioDelete(ok: Boolean) {
        val recs = pendingAudioDelete
        pendingAudioDelete = emptyList()
        if (!ok) {
            Toast.makeText(ctx, "录音文件没有删除", Toast.LENGTH_SHORT).show()
            return
        }
        AudioPlayer.stop()
        recs.forEach { r ->
            if (pendingDeleteRecordsToo) RecordStore.delete(r.id)
            else RecordStore.update(r.copy(src = null, audioDeleted = true))
        }
        Toast.makeText(ctx, "已删除 ${recs.size} 个录音文件", Toast.LENGTH_SHORT).show()
    }
    val deleteLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { finishAudioDelete(it.resultCode == android.app.Activity.RESULT_OK) }

    /** 删除录音文件；deleteRecords = true 时连文字记录一起删除 */
    fun deleteAudio(recs: List<CallRecord>, deleteRecords: Boolean) {
        val withAudio = recs.mapNotNull { r -> Scanner.audioUri(ctx, r)?.let { r to it } }
        val noAudio = recs.filter { r -> withAudio.none { it.first.id == r.id } }
        if (deleteRecords) noAudio.forEach { RecordStore.delete(it.id) }
        if (withAudio.isEmpty()) {
            if (!deleteRecords) Toast.makeText(ctx, "找不到录音文件（可能已经删除）", Toast.LENGTH_SHORT).show()
            return
        }
        pendingAudioDelete = withAudio.map { it.first }
        pendingDeleteRecordsToo = deleteRecords
        val direct = mutableListOf<Uri>()
        val sender = runCatching { AudioFiles.prepareDelete(ctx, withAudio.map { it.second }, direct) }.getOrNull()
        if (sender != null) {
            deleteLauncher.launch(androidx.activity.result.IntentSenderRequest.Builder(sender).build())
        } else {
            finishAudioDelete(direct.isNotEmpty())
        }
    }
    LaunchedEffect(records) {
        selected = selected intersect records.map { it.id }.toSet()
        if (records.isEmpty()) selecting = false
    }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        refreshChecks()
        if (!hasCorePermissions(ctx)) {
            Toast.makeText(ctx, "需要「音乐和音频」和「电话」权限", Toast.LENGTH_LONG).show()
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${ctx.packageName}")))
        } else if (Prefs.isEnabled(ctx)) TranscribeWorker.runNow(ctx)
    }

    val pickLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (!Engine.hasKey(ctx)) { showKeyDialog = true; return@rememberLauncherForActivityResult }
        runCatching {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        thread { Scanner.processPicked(ctx.applicationContext, uri) }
    }

    /** 三选一：只识别 / 识别+翻译 = 开启；关闭识别 = 关闭 */
    fun selectMode(m: String) {
        val wasOff = mode == Prefs.MODE_OFF
        mode = m
        Prefs.setMode(ctx, m)
        CallMonitorService.sync(ctx)
        if (m == Prefs.MODE_OFF) {
            TranscribeWorker.schedule(ctx, false)
            return
        }
        if (Prefs.since(ctx) == 0L) Prefs.setSince(ctx, System.currentTimeMillis())
        TranscribeWorker.schedule(ctx, true)
        if (!hasCorePermissions(ctx)) permLauncher.launch(neededPermissions())
        if (!Engine.hasKey(ctx)) showKeyDialog = true
        else if (wasOff && recordingCount <= 0) showRecordingGuide = true
        else if (wasOff && !Brand.ignoringBatteryOptimizations(ctx)) showBackgroundHelp = true
        TranscribeWorker.runNow(ctx)
    }

    val needsSetup = enabled && (!permsOk || !hasKey || recordingCount == 0)

    val upd by Updater.state.collectAsStateWithLifecycle()
    Scaffold(
        containerColor = Ui.Bg,
        topBar = {
            TopAppBar(
                navigationIcon = {
                    if (tab == 1) IconButton(onClick = { tab = 0 }) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (tab == 0) "通话记录文案" else "设置", fontWeight = FontWeight.Bold)
                        if (tab == 0) Text("v$versionName", fontSize = 11.sp, color = Ui.Sub,
                            modifier = Modifier.padding(start = 8.dp)
                                .background(Ui.Chip, RoundedCornerShape(6.dp))
                                .clickable { showChangelog = true }
                                .padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                },
                actions = {
                    // 设置在右上角（和原来一样）；有新版本或设置没完成时显示红点
                    if (tab == 0) IconButton(onClick = { tab = 1 }) {
                        BadgedBox(badge = {
                            if (upd is Updater.State.Available || upd is Updater.State.Ready || needsSetup)
                                Badge(containerColor = Ui.Red)
                        }) { Icon(Icons.Filled.Settings, contentDescription = "设置") }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Ui.Bg, titleContentColor = Ui.Ink,
                    navigationIconContentColor = Ui.Ink, actionIconContentColor = Ui.Ink)
            )
        }
    ) { inner ->
      if (tab == 1) {
        SettingsPage(
            modifier = Modifier.padding(inner),
            versionName = versionName,
            permsOk = permsOk,
            hasKey = hasKey,
            recordingCount = recordingCount,
            batteryOk = batteryOk,
            onPermissions = { permLauncher.launch(neededPermissions()) },
            onEngine = { showKeyDialog = true },
            onRecordingGuide = { showRecordingGuide = true },
            onBattery = { Brand.requestIgnoreBatteryOptimizations(ctx) },
            onBackground = { showBackgroundHelp = true },
            onChangelog = { showChangelog = true },
            autoDays = autoDays, autoAudio = autoAudio, allFilesOk = allFilesOk,
            onAutoDelete = { showAutoDelete = true },
            onAllFiles = { openAllFilesAccess() },
        )
      } else
        LazyColumn(
            Modifier.fillMaxSize().padding(inner),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // ---------- 识别模式（三选一）----------
            item(key = "mode") {
                Card(
                    shape = RoundedCornerShape(18.dp),
                    colors = CardDefaults.cardColors(containerColor = Ui.Card),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("通话自动识别", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ui.Ink,
                                modifier = Modifier.weight(1f))
                            if (enabled) Pill("运行中", Ui.Green, Ui.GreenSoft, dot = true)
                            else Pill("已关闭", Ui.Sub, Ui.Chip, dot = true)
                        }
                        Text(
                            when (mode) {
                                Prefs.MODE_OFF -> "通话结束后不会自动识别"
                                Prefs.MODE_RECOGNIZE -> "挂断后自动识别原话，不翻译"
                                else -> if (Engine.canTranslate(ctx)) "挂断后自动识别并翻译：其他语言 → 中文，中文 → 韩文"
                                        else "当前用国内免费识别，只识别不翻译（翻译需在设置里切换到 Gemini）"
                            },
                            fontSize = 13.sp, color = Ui.Sub, lineHeight = 18.sp,
                            modifier = Modifier.padding(top = 4.dp, bottom = 14.dp)
                        )
                        val options = listOf(
                            Prefs.MODE_RECOGNIZE to "只识别",
                            Prefs.MODE_TRANSLATE to "识别+翻译",
                            Prefs.MODE_OFF to "关闭识别",
                        )
                        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                            options.forEachIndexed { i, (m, label) ->
                                SegmentedButton(
                                    selected = mode == m,
                                    onClick = { if (mode != m) selectMode(m) },
                                    shape = SegmentedButtonDefaults.itemShape(i, options.size),
                                    colors = if (m == Prefs.MODE_OFF) SegmentedButtonDefaults.colors(
                                        activeContainerColor = Ui.RedSoft, activeContentColor = Ui.Red
                                    ) else SegmentedButtonDefaults.colors(),
                                ) { Text(label, fontSize = 14.sp, maxLines = 1) }
                            }
                        }
                        // 设置没完成时才提示（平时隐藏）
                        if (needsSetup) {
                            Banner(BannerKind.Error, "还有设置没完成，暂时无法自动识别",
                                modifier = Modifier.padding(top = 12.dp),
                                action = "去设置", onAction = { tab = 1 })
                        }
                    }
                }
            }

            // ---------- 识别进度 ----------
            (status as? Scanner.Status.Working)?.let { w ->
                item(key = "working") {
                    Banner(BannerKind.Info, w.stage, title = contactName(w.title), busy = true)
                }
            }

            // ---------- 错误 / 排队 + 立即重试 ----------
            val notice = when {
                lastError != null -> lastError
                failedCount > 0 -> "有 $failedCount 个录音识别失败，每隔 1 小时会自动重新识别"
                enabled && pendingCount > 0 && !online -> "没有网络：$pendingCount 个录音等待联网后自动识别"
                enabled && pendingCount > 0 -> "有 $pendingCount 个录音等待识别"
                else -> null
            }
            if (status == Scanner.Status.Idle && notice != null) {
                item(key = "notice") {
                    val isError = lastError != null || failedCount > 0
                    Banner(
                        if (isError) BannerKind.Error else BannerKind.Warn, notice!!,
                        action = if (enabled && hasKey) "立即重试" else null,
                        onAction = {
                            Scanner.clearError(ctx)
                            failedCount = 0
                            Toast.makeText(ctx,
                                if (Scanner.isOnline(ctx)) "正在重试…" else "现在没有网络，联网后会自动识别",
                                Toast.LENGTH_SHORT).show()
                            TranscribeWorker.runNow(ctx, replace = true)
                        })
                }
            }

            // ---------- 过期录音等待确认删除 ----------
            if (cleanPending.isNotEmpty()) {
                item(key = "clean") {
                    Banner(BannerKind.Warn, "自动删除：有 ${cleanPending.size} 个超过 $autoDays 天的通话录音等待删除",
                        action = "删除", onAction = { confirmCleanPending() })
                }
            }

            // ---------- 记录列表标题栏 ----------
            item(key = "list-header") {
                Row(Modifier.fillMaxWidth().padding(top = 10.dp, start = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    if (!selecting) {
                        Text("通话记录", fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ui.Ink)
                        Text("${records.size}", fontSize = 12.sp, color = Ui.Sub,
                            modifier = Modifier.padding(start = 6.dp)
                                .background(Ui.Chip, CircleShape).padding(horizontal = 7.dp, vertical = 1.dp))
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { pickLauncher.launch(arrayOf("audio/*")) },
                            contentPadding = PaddingValues(horizontal = 10.dp)) {
                            Icon(Icons.Filled.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                            Text(" 导入录音", fontSize = 14.sp)
                        }
                        if (records.isNotEmpty()) {
                            TextButton(onClick = { selecting = true; selected = emptySet() },
                                contentPadding = PaddingValues(horizontal = 10.dp)) {
                                Text("选择", fontSize = 14.sp, color = Ui.Sub)
                            }
                        }
                    } else {
                        Text("已选 ${selected.size} 条", fontSize = 17.sp, fontWeight = FontWeight.SemiBold,
                            color = Ui.Ink, modifier = Modifier.weight(1f))
                        val all = selected.size == records.size && records.isNotEmpty()
                        TextButton(onClick = {
                            selected = if (all) emptySet() else records.map { it.id }.toSet()
                        }) { Text(if (all) "取消全选" else "全选") }
                        TextButton(enabled = selected.isNotEmpty(), onClick = { confirmDeleteSelected = true }) {
                            Text("删除", color = if (selected.isNotEmpty()) Ui.Red else Ui.Faint)
                        }
                        TextButton(onClick = { selecting = false; selected = emptySet() }) {
                            Text("完成", color = Ui.Sub)
                        }
                    }
                }
            }

            if (records.isEmpty()) {
                item(key = "empty") {
                    Column(Modifier.fillMaxWidth().padding(top = 40.dp, start = 24.dp, end = 24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(64.dp).background(Ui.PrimarySoft, CircleShape),
                            contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Phone, contentDescription = null, tint = Ui.Primary,
                                modifier = Modifier.size(30.dp))
                        }
                        Text("还没有通话记录", fontSize = 16.sp, fontWeight = FontWeight.Medium, color = Ui.Ink,
                            modifier = Modifier.padding(top = 14.dp))
                        Text("选择「只识别」或「识别+翻译」后，每次通话挂断会自动识别。\n以前的录音可以点「导入录音」。",
                            fontSize = 13.sp, color = Ui.Sub, lineHeight = 20.sp,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                            modifier = Modifier.padding(top = 6.dp))
                        TextButton(onClick = { showRecordingGuide = true }) { Text("手机怎么开启自动通话录音？") }
                    }
                }
            } else {
                val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault())
                val groups = records.groupBy { dayFmt.format(Date(it.id)) }
                groups.forEach { (day, recs) ->
                    item(key = "day-$day") {
                        val open = day in expandedDays
                        val ids = recs.map { it.id }.toSet()
                        Row(
                            Modifier.fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { expandedDays = if (open) expandedDays - day else expandedDays + day }
                                .padding(start = 4.dp, end = 4.dp, top = 10.dp, bottom = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(dayTitle(recs.first().id), fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                                color = Ui.Sub, modifier = Modifier.weight(1f))
                            Text("${recs.size} 通", fontSize = 12.sp, color = Ui.Faint)
                            if (selecting) {
                                val all = ids.all { it in selected }
                                Checkbox(checked = all, onCheckedChange = {
                                    selected = if (all) selected - ids else selected + ids
                                }, modifier = Modifier.size(32.dp).padding(start = 8.dp))
                            } else {
                                Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                                    contentDescription = if (open) "收起" else "展开", tint = Ui.Faint,
                                    modifier = Modifier.padding(start = 4.dp).size(20.dp))
                            }
                        }
                    }
                    if (day in expandedDays) {
                        items(recs, key = { it.id }) { r ->
                            RecordCard(
                                r,
                                selecting = selecting,
                                checked = r.id in selected,
                                onToggle = { selected = if (r.id in selected) selected - r.id else selected + r.id },
                                onDelete = { confirmDeleteId = r.id },
                            )
                        }
                    }
                }
            }
        }
    }

    // ---------- 对话框 ----------
    if (showChangelog) {
        AlertDialog(
            onDismissRequest = { showChangelog = false; Prefs.setSeenVersion(ctx, versionName) },
            title = { Text("更新记录") },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(Changelog.entries) { (ver, notes) ->
                        Text("v$ver" + if (ver == versionName) "（当前版本）" else "",
                            fontWeight = FontWeight.SemiBold, fontSize = 15.sp,
                            modifier = Modifier.padding(top = 10.dp, bottom = 2.dp))
                        notes.forEach { Text("• $it", fontSize = 13.sp, lineHeight = 19.sp) }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showChangelog = false; Prefs.setSeenVersion(ctx, versionName) }) {
                    Text("知道了")
                }
            }
        )
    }
    // ---- 自动更新：新版本在后台下载好后，弹出安装提示 ----
    var updateDismissed by remember { mutableStateOf(false) }
    (upd as? Updater.State.Ready)?.takeIf { it.auto && !updateDismissed }?.let { r ->
        UpdateDialog(
            current = versionName, info = r.info, downloading = null,
            confirm = "立即安装", onConfirm = { Updater.install(ctx, r.file) },
            onDismiss = { updateDismissed = true })
    }
    if (showKeyDialog) {
        ApiKeyDialog(
            onDone = {
                showKeyDialog = false
                hasKey = Engine.hasKey(ctx)
                if (hasKey && Prefs.isEnabled(ctx)) TranscribeWorker.runNow(ctx)
            }
        )
    }
    if (showHelp) {
        AlertDialog(
            onDismissRequest = { showHelp = false },
            title = { Text("开启自动通话录音（${Brand.current.label}）") },
            text = {
                Text("本 App 读取手机自带的通话录音（双方声音都清楚，不用开免提），挂断后有网络时自动识别。\n\n" +
                    "开启方法：\n${Brand.current.recordingHelp}\n\n" +
                    "如果录音存在别的位置，可以用「导入录音」手动选择。")
            },
            confirmButton = { TextButton(onClick = { showHelp = false }) { Text("知道了") } }
        )
    }
    if (showBackgroundHelp) {
        AlertDialog(
            onDismissRequest = { showBackgroundHelp = false },
            title = { Text("允许后台自动运行（${Brand.current.label}）") },
            text = {
                Text("为了通话结束后能马上自动识别，请允许本 App 在后台运行：\n\n" +
                    "${Brand.current.backgroundHelp}\n\n" +
                    "点「去设置」会打开对应的系统页面（不同系统版本位置可能略有不同）。")
            },
            confirmButton = {
                TextButton(onClick = {
                    showBackgroundHelp = false
                    if (!Brand.ignoringBatteryOptimizations(ctx)) Brand.requestIgnoreBatteryOptimizations(ctx)
                    else Brand.current.openAutoStart(ctx)
                }) { Text("去设置") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showBackgroundHelp = false
                    Brand.current.openAutoStart(ctx)
                }) { Text("自启动设置") }
            }
        )
    }
    if (confirmDeleteSelected) {
        AlertDialog(
            onDismissRequest = { confirmDeleteSelected = false },
            title = { Text("删除选中的 ${selected.size} 条记录？") },
            text = { Text("文字记录和手机里对应的通话录音会一起删除，无法恢复。") },
            confirmButton = {
                TextButton(onClick = {
                    val recs = records.filter { it.id in selected }
                    deleteAudio(recs, deleteRecords = true)
                    selected = emptySet(); selecting = false; confirmDeleteSelected = false
                }) { Text("删除", color = Ui.Red) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteSelected = false }) { Text("取消") } }
        )
    }
    confirmDeleteId?.let { id ->
        val rec = records.firstOrNull { it.id == id }
        AlertDialog(
            onDismissRequest = { confirmDeleteId = null },
            icon = { Icon(Icons.Filled.Delete, contentDescription = null, tint = Ui.Red) },
            title = { Text("删除这条记录？") },
            text = {
                Text(if (rec?.audioDeleted == true) "文字记录会被删除，无法恢复。"
                    else "文字记录和手机里的通话录音会一起删除，无法恢复。")
            },
            confirmButton = {
                TextButton(onClick = {
                    if (rec != null) deleteAudio(listOf(rec), deleteRecords = true) else RecordStore.delete(id)
                    confirmDeleteId = null
                }) { Text("删除", color = Ui.Red) }
            },
            dismissButton = { TextButton(onClick = { confirmDeleteId = null }) { Text("取消") } }
        )
    }
    if (showRecordingGuide) RecordingGuideDialog { showRecordingGuide = false }
    if (showAutoDelete) AutoDeleteDialog(
        initialDays = autoDays, initialAudio = autoAudio, allFilesOk = allFilesOk,
        onAllFiles = { openAllFilesAccess() },
        onDismiss = { showAutoDelete = false },
        onSave = { d, a ->
            showAutoDelete = false
            AutoClean.set(ctx, d, a)
            autoDays = d; autoAudio = a
            CleanWorker.schedule(ctx)
            thread {
                val (r, au) = AutoClean.run(ctx.applicationContext)
                android.os.Handler(android.os.Looper.getMainLooper()).post {
                    Toast.makeText(ctx,
                        if (d <= 0) "已关闭自动删除" else "已开启自动删除，刚刚删除了 $r 条记录、$au 个录音",
                        Toast.LENGTH_LONG).show()
                }
            }
        }
    )
}

/** 自动删除设置：关闭 / 30 / 60 / 90 天 / 自定义天数；可选同时删除通话录音 */
@Composable
private fun AutoDeleteDialog(
    initialDays: Int, initialAudio: Boolean, allFilesOk: Boolean,
    onAllFiles: () -> Unit, onDismiss: () -> Unit, onSave: (Int, Boolean) -> Unit,
) {
    val ctx = LocalContext.current
    val presets = listOf(0, 30, 60, 90)
    var choice by remember { mutableStateOf(if (initialDays in presets) initialDays.toString() else "custom") }
    var customText by remember { mutableStateOf(if (initialDays !in presets) initialDays.toString() else "") }
    var audio by remember { mutableStateOf(initialAudio) }
    val days = if (choice == "custom") customText.toIntOrNull() ?: -1 else choice.toInt()
    val valid = days == 0 || days in 1..3650
    var preview by remember { mutableStateOf<AutoClean.Preview?>(null) }
    LaunchedEffect(days, audio) {
        preview = if (valid && days > 0) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            AutoClean.preview(ctx, days, audio)
        } else null
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("自动删除") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                listOf("0" to "关闭", "30" to "30 天", "60" to "60 天", "90" to "90 天", "custom" to "自定义天数")
                    .forEach { (k, label) ->
                        Row(Modifier.fillMaxWidth().clickable { choice = k },
                            verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = choice == k, onClick = { choice = k })
                            Text(label, fontSize = 15.sp)
                            if (k == "custom" && choice == "custom") {
                                OutlinedTextField(
                                    value = customText,
                                    onValueChange = { v -> customText = v.filter { it.isDigit() }.take(4) },
                                    singleLine = true, placeholder = { Text("例如 45") },
                                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                                        keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                                    modifier = Modifier.width(110.dp).padding(start = 12.dp)
                                )
                                Text(" 天", fontSize = 15.sp)
                            }
                        }
                    }
                if (choice == "custom" && !valid) {
                    Text("请输入 1 到 3650 之间的天数", color = Ui.Red, fontSize = 12.sp)
                }
                if (days > 0) {
                    Row(Modifier.fillMaxWidth().clickable { audio = !audio }.padding(top = 6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = audio, onCheckedChange = { audio = it })
                        Text("同时删除手机里的通话录音文件", fontSize = 14.sp)
                    }
                    if (audio && Build.VERSION.SDK_INT >= 30 && !allFilesOk) {
                        Text("要在后台自动删除录音，需要允许「所有文件访问权限」；不允许的话，" +
                            "会在打开 App 时提示你点一下确认删除。",
                            fontSize = 12.sp, color = Ui.Sub, lineHeight = 17.sp)
                        TextButton(onClick = onAllFiles, contentPadding = PaddingValues(0.dp)) {
                            Text("去允许所有文件访问权限")
                        }
                    }
                    preview?.let { p ->
                        Text("保存后会立即删除：${p.records} 条超过 $days 天的文字记录" +
                            (if (audio) "、${p.audios} 个通话录音" else "") + "，删除后无法恢复。之后每天自动检查。",
                            color = Ui.Red, fontSize = 13.sp, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp))
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = valid, onClick = { onSave(days, audio) }) {
                Text(if (days > 0) "保存并删除" else "保存", color = if (days > 0) Ui.Red else Ui.Primary)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } }
    )
}

/** 更新提示：版本对比 + 更新内容 + 下载进度 */
@Composable
private fun UpdateDialog(
    current: String, info: Updater.Info, downloading: Int?,
    confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Box(Modifier.size(48.dp).background(Ui.PrimarySoft, CircleShape), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Refresh, contentDescription = null, tint = Ui.Primary, modifier = Modifier.size(26.dp))
            }
        },
        title = { Text("发现新版本", fontWeight = FontWeight.Bold) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically) {
                    Pill("v$current", Ui.Sub, Ui.Chip)
                    Text("  →  ", color = Ui.Faint)
                    Pill("v${info.versionName}", Ui.Primary, Ui.PrimarySoft)
                }
                Text("更新内容", fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = Ui.Ink,
                    modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
                Column(Modifier.fillMaxWidth().background(Ui.Chip, RoundedCornerShape(12.dp)).padding(12.dp)) {
                    info.notes.forEachIndexed { i, n ->
                        Row(Modifier.padding(vertical = 3.dp)) {
                            Text("${i + 1}.", fontSize = 13.sp, color = Ui.Primary, fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.width(20.dp))
                            Text(n, fontSize = 13.sp, lineHeight = 19.sp, color = Ui.Ink)
                        }
                    }
                }
                if (downloading != null) {
                    Text("正在下载… $downloading%", fontSize = 13.sp, color = Ui.Sub, modifier = Modifier.padding(top = 12.dp))
                    LinearProgressIndicator(progress = { downloading / 100f },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp).clip(CircleShape))
                }
                Text("覆盖安装，通话记录和设置都会保留。第一次安装更新时，系统可能要求允许本 App「安装未知应用」，允许后回来再点一次安装。",
                    fontSize = 12.sp, color = Ui.Sub, lineHeight = 17.sp, modifier = Modifier.padding(top = 12.dp))
            }
        },
        confirmButton = { Button(onClick = onConfirm, enabled = downloading == null) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("稍后") } }
    )
}

/** 各品牌开启自动通话录音的方法（当前手机品牌排在最前面） */
@Composable
private fun RecordingGuideDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val cur = Brand.current
    val others = Brand.entries.filter { it != cur && it != Brand.OTHER }
    var showOthers by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("开启自动通话录音") },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                item {
                    Text("本 App 识别的是手机自带「通话录音」录下的文件，所以要先在手机里打开「自动录音所有通话」。",
                        fontSize = 13.sp, lineHeight = 19.sp, color = Ui.Sub)
                    Text("你的手机：${cur.label}", fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                    Text(cur.recordingHelp, fontSize = 14.sp, lineHeight = 20.sp)
                    Text("提示：部分地区或运营商的系统不提供通话录音（例如使用 Google 电话 App 的机型），" +
                        "这种情况下无法自动录音，可以用「导入录音」手动选择录音文件。",
                        fontSize = 12.sp, color = Ui.Sub, lineHeight = 17.sp, modifier = Modifier.padding(top = 8.dp))
                    TextButton(onClick = { showOthers = !showOthers }, contentPadding = PaddingValues(0.dp)) {
                        Text(if (showOthers) "▾ 收起其他品牌" else "▸ 其他品牌的方法")
                    }
                }
                if (showOthers) {
                    items(others) { b ->
                        Text(b.label, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                            modifier = Modifier.padding(top = 8.dp))
                        Text(b.recordingHelp, fontSize = 13.sp, lineHeight = 19.sp, color = Ui.Sub)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onDismiss()
                // 打开电话 App 的设置（部分系统不支持时打开拨号界面）
                val ok = runCatching {
                    ctx.startActivity(Intent("android.telecom.action.SHOW_CALL_SETTINGS")
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.isSuccess
                if (!ok) runCatching { ctx.startActivity(Intent(Intent.ACTION_DIAL)) }
            }) { Text("打开电话设置") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } }
    )
}

@Composable
private fun ApiKeyDialog(onDone: () -> Unit) {
    val ctx = LocalContext.current
    var provider by remember { mutableStateOf(Engine.provider(ctx)) }
    val isSf = provider == Engine.SILICON
    var key by remember(provider) {
        mutableStateOf(if (provider == Engine.SILICON) SiliconFlow.apiKey(ctx) else Gemini.apiKey(ctx))
    }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    AlertDialog(
        onDismissRequest = { if (!checking) onDone() },
        title = { Text("识别服务和密钥") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                // ---- 选择识别服务 ----
                listOf(Engine.GEMINI, Engine.SILICON).forEach { p ->
                    Row(Modifier.fillMaxWidth().clickable { provider = p; error = null },
                        verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = provider == p, onClick = { provider = p; error = null })
                        Text(Engine.label(p), fontSize = 14.sp)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                if (isSf) {
                    Text("国内网络可直接使用，识别长期免费（只识别，不翻译；每个录音不超过 1 小时、50MB）。\n\n" +
                        "获取密钥：打开 cloud.siliconflow.cn 注册并完成实名认证 → 左侧「API 密钥」→「新建 API 密钥」，复制后粘贴到下面。",
                        fontSize = 14.sp, lineHeight = 20.sp)
                    TextButton(onClick = {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://cloud.siliconflow.cn/account/ak")))
                    }) { Text("打开 cloud.siliconflow.cn") }
                } else {
                    Text("通话录音会发送到 Google Gemini 进行识别和翻译（中国大陆网络无法连接）。\n\n" +
                        "获取密钥：用 Google 账号登录 aistudio.google.com，点「Get API key」→「Create API key」，复制后粘贴到下面。",
                        fontSize = 14.sp, lineHeight = 20.sp)
                    TextButton(onClick = {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
                    }) { Text("打开 aistudio.google.com") }
                }
                OutlinedTextField(
                    value = key, onValueChange = { key = it; error = null },
                    label = { Text(if (isSf) "硅基流动 API 密钥" else "Gemini API 密钥") }, singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                if (checking) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
                error?.let { Text(it, color = Ui.Red, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp)) }
            }
        },
        confirmButton = {
            TextButton(enabled = !checking && key.isNotBlank(), onClick = {
                checking = true
                val p = provider
                val old = if (p == Engine.SILICON) SiliconFlow.apiKey(ctx) else Gemini.apiKey(ctx)
                if (p == Engine.SILICON) SiliconFlow.setApiKey(ctx, key) else Gemini.setApiKey(ctx, key)
                thread {
                    val result = runCatching { if (p == Engine.SILICON) SiliconFlow.test(ctx) else Gemini.test(ctx) }
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        checking = false
                        result.onSuccess { model ->
                            Engine.setProvider(ctx, p)
                            Toast.makeText(ctx, "密钥可用，已切换到：${Engine.label(p)}（$model）", Toast.LENGTH_LONG).show()
                            onDone()
                        }.onFailure {
                            if (p == Engine.SILICON) SiliconFlow.setApiKey(ctx, old) else Gemini.setApiKey(ctx, old)
                            error = if (!Scanner.isOnline(ctx)) "没有网络，联网后再保存" else (it.message ?: "密钥不可用")
                        }
                    }
                }
            }) { Text("检查并使用") }
        },
        dismissButton = { TextButton(enabled = !checking, onClick = onDone) { Text("取消") } }
    )
}

/** 设置页：按「识别服务 / 通话录音 / 后台运行 / 关于」分组，每行格式统一 */
@Composable
private fun SettingsPage(
    versionName: String, permsOk: Boolean, hasKey: Boolean, recordingCount: Int, batteryOk: Boolean,
    modifier: Modifier = Modifier, onPermissions: () -> Unit, onEngine: () -> Unit, onRecordingGuide: () -> Unit,
    onBattery: () -> Unit, onBackground: () -> Unit, onChangelog: () -> Unit,
    autoDays: Int, autoAudio: Boolean, allFilesOk: Boolean,
    onAutoDelete: () -> Unit, onAllFiles: () -> Unit,
) {
    val ctx = LocalContext.current
    val sf = Engine.provider(ctx) == Engine.SILICON
    var showUpdate by remember { mutableStateOf(false) }
    val updState by Updater.state.collectAsStateWithLifecycle()
    // 检查到新版本时自动弹出更新内容
    LaunchedEffect(updState) { if (updState is Updater.State.Available) showUpdate = true }
    if (showUpdate) {
        val info = when (val u = updState) {
            is Updater.State.Available -> u.info
            is Updater.State.Downloading -> u.info
            is Updater.State.Ready -> u.info
            else -> null
        }
        if (info == null) showUpdate = false else UpdateDialog(
            current = versionName, info = info,
            downloading = (updState as? Updater.State.Downloading)?.percent,
            confirm = when (updState) {
                is Updater.State.Downloading -> "下载中…"
                is Updater.State.Ready -> "立即安装"
                else -> "下载并安装"
            },
            onConfirm = {
                when (val u = updState) {
                    is Updater.State.Downloading -> {}
                    is Updater.State.Ready -> Updater.install(ctx, u.file)
                    else -> Updater.download(ctx, info)
                }
            },
            onDismiss = { showUpdate = false })
    }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp).padding(bottom = 24.dp)) {

                    // ---- 外观：深色模式 + 动态取色 ----
                    SettingsGroup("外观") {
                        val themeMode by ThemePrefs.mode.collectAsStateWithLifecycle()
                        val dynamicOn by ThemePrefs.dynamic.collectAsStateWithLifecycle()
                        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                IconTile(Icons.Filled.Star, Color(0xFF6D28D9))
                                Column(Modifier.padding(start = 12.dp)) {
                                    Text("深色模式", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Ui.Ink)
                                    Text("跟随系统时，手机切换深色 / 浅色，App 也跟着变", fontSize = 12.sp, color = Ui.Sub)
                                }
                            }
                            val opts = listOf(ThemePrefs.SYSTEM to "跟随系统", ThemePrefs.LIGHT to "浅色", ThemePrefs.DARK to "深色")
                            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 10.dp)) {
                                opts.forEachIndexed { idx, (m, label) ->
                                    SegmentedButton(selected = themeMode == m, onClick = { ThemePrefs.setMode(ctx, m) },
                                        shape = SegmentedButtonDefaults.itemShape(idx, opts.size)) { Text(label, fontSize = 13.sp) }
                                }
                            }
                        }
                        SettingsDivider()
                        Row(Modifier.fillMaxWidth()
                            .clickable(enabled = ThemePrefs.dynamicSupported) { ThemePrefs.setDynamic(ctx, !dynamicOn) }
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            IconTile(Icons.Filled.Face, Color(0xFFC2410C))
                            Column(Modifier.weight(1f).padding(start = 12.dp)) {
                                Text("动态取色", fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Ui.Ink)
                                Text(if (ThemePrefs.dynamicSupported) "界面颜色跟随手机壁纸（Material You）"
                                    else "需要安卓 12 及以上", fontSize = 12.sp, color = Ui.Sub)
                            }
                            Switch(checked = dynamicOn && ThemePrefs.dynamicSupported,
                                enabled = ThemePrefs.dynamicSupported,
                                onCheckedChange = { ThemePrefs.setDynamic(ctx, it) })
                        }
                    }

                    SettingsGroup("识别服务") {
                        SettingsRow(
                            icon = Icons.Filled.Build, tint = Ui.Primary,
                            title = "识别服务",
                            subtitle = if (sf) "硅基流动 · 国内免费，只识别不翻译" else "Google Gemini · 识别 + 翻译",
                            status = null, action = "切换", onClick = onEngine)
                        SettingsDivider()
                        SettingsRow(
                            icon = Icons.Filled.Lock, tint = Color(0xFF6D28D9),
                            title = "API 密钥",
                            subtitle = if (hasKey) "已设置并检查可用" else "还没设置，无法识别",
                            status = hasKey, action = if (hasKey) "修改" else "去设置", onClick = onEngine)
                    }

                    SettingsGroup("通话录音") {
                        SettingsRow(
                            icon = Icons.Filled.CheckCircle, tint = Ui.Green,
                            title = "读取录音、电话状态权限",
                            subtitle = if (permsOk) "已允许" else "未允许，无法读取通话录音",
                            status = permsOk, action = if (permsOk) null else "去授权", onClick = onPermissions)
                        SettingsDivider()
                        SettingsRow(
                            icon = Icons.Filled.Phone, tint = Color(0xFF0E7C74),
                            title = "手机通话录音",
                            subtitle = when {
                                recordingCount > 0 -> "已找到 $recordingCount 个通话录音"
                                recordingCount == 0 -> "还没找到，请先开启手机的自动通话录音"
                                else -> "需要先允许权限"
                            },
                            status = recordingCount > 0, action = null, onClick = null)
                        SettingsDivider()
                        SettingsRow(
                            icon = Icons.Filled.Info, tint = Ui.Primary,
                            title = "手机怎么开启自动通话录音",
                            subtitle = if (Brand.current == Brand.OTHER) "各品牌手机的开启方法"
                                else "${Brand.current.label}及其他品牌的开启方法",
                            status = null, action = "查看", onClick = onRecordingGuide)
                    }

                    SettingsGroup("通话记录") {
                        SettingsRow(
                            icon = Icons.Filled.Delete, tint = Ui.Red,
                            title = "自动删除",
                            subtitle = if (autoDays <= 0) "关闭" else
                                "自动删除超过 $autoDays 天的文字记录" + if (autoAudio) "和通话录音" else "",
                            status = null, action = "设置", onClick = onAutoDelete)
                        if (autoDays > 0 && autoAudio && Build.VERSION.SDK_INT >= 30) {
                            SettingsDivider()
                            SettingsRow(
                                icon = Icons.Filled.Lock, tint = Ui.Amber,
                            title = "后台删除录音的权限",
                                subtitle = if (allFilesOk) "已允许，过期录音会在后台自动删除"
                                    else "未允许：过期录音要在打开 App 时点一下确认删除",
                                status = allFilesOk, action = if (allFilesOk) null else "去允许", onClick = onAllFiles)
                        }
                    }

                    SettingsGroup("后台运行") {
                        SettingsRow(
                            icon = Icons.Filled.Notifications, tint = Ui.Green,
                            title = "不受电池优化限制",
                            subtitle = if (batteryOk) "已允许，挂断后能及时自动识别" else "未允许，挂断后可能延迟识别",
                            status = batteryOk, action = if (batteryOk) null else "去允许", onClick = onBattery)
                        SettingsDivider()
                        SettingsRow(
                            icon = Icons.Filled.Refresh, tint = Color(0xFF0369A1),
                            title = "自启动 / 后台运行",
                            subtitle = "${Brand.current.label}的设置方法，可一键打开系统页面",
                            status = null, action = "去设置", onClick = onBackground)
                    }

                    SettingsGroup("关于") {
                        SettingsRow(
                            icon = Icons.Filled.Info, tint = Ui.Sub,
                            title = "当前版本",
                            subtitle = "v$versionName",
                            status = null, action = null, onClick = null)
                        SettingsDivider()
                        SettingsDivider()
                        val upd by Updater.state.collectAsStateWithLifecycle()
                        SettingsRow(
                            icon = Icons.Filled.Refresh, tint = Ui.Primary,
                            title = "检查更新",
                            subtitle = when (val u = upd) {
                                Updater.State.Idle -> "点击检查是否有新版本"
                                Updater.State.Checking -> "正在检查…"
                                is Updater.State.UpToDate -> "已是最新版本（v${u.versionName}）"
                                is Updater.State.Available -> "发现新版本 v${u.info.versionName}，点击查看"
                                is Updater.State.Downloading -> "正在下载 v${u.info.versionName}… ${u.percent}%"
                                is Updater.State.Ready -> "v${u.info.versionName} 已下载，点击安装"
                                is Updater.State.Failed -> u.msg
                            },
                            status = when (upd) {
                                is Updater.State.UpToDate -> true
                                is Updater.State.Available, is Updater.State.Failed -> false
                                else -> null
                            },
                            action = when (upd) {
                                is Updater.State.Available -> "更新"
                                is Updater.State.Ready -> "安装"
                                Updater.State.Checking, is Updater.State.Downloading -> null
                                else -> "检查"
                            },
                            onClick = {
                                when (val u = upd) {
                                    is Updater.State.Available -> showUpdate = true
                                    is Updater.State.Ready -> Updater.install(ctx, u.file)
                                    Updater.State.Checking, is Updater.State.Downloading -> {}
                                    else -> Updater.check(ctx)
                                }
                            })
                        if (upd is Updater.State.Downloading) {
                            LinearProgressIndicator(
                                progress = { (upd as Updater.State.Downloading).percent / 100f },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp))
                        }
                        SettingsDivider()
                        SettingsRow(
                            icon = Icons.Filled.List, tint = Color(0xFFC2410C),
                            title = "更新记录",
                            subtitle = "每个版本更新了哪些功能",
                            status = null, action = "查看", onClick = onChangelog)
                        SettingsDivider()
                        SettingsRow(
                            icon = Icons.Filled.Home, tint = Ui.Ink,
                            title = "项目主页",
                            subtitle = "github.com/serven918/call-recording-copy",
                            status = null, action = "打开", onClick = {
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.PAGE))) }
                            })
                    }
                    Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title, fontSize = 13.sp, color = Ui.Sub, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 6.dp, top = 20.dp, bottom = 8.dp))
    Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = Ui.Card),
        modifier = Modifier.fillMaxWidth()) {
        Column(content = content)
    }
}

@Composable
private fun SettingsDivider() = HorizontalDivider(Modifier.padding(start = 60.dp), color = Ui.Line)

/** 设置行：标题 + 说明；右侧是状态（✓ / !）和操作按钮 */
@Composable
private fun SettingsRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color,
    title: String, subtitle: String, status: Boolean?, action: String?, onClick: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        IconTile(icon, tint)
        Column(Modifier.weight(1f).padding(start = 12.dp)) {
            Text(title, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Ui.Ink)
            Text(subtitle, fontSize = 12.sp, color = if (status == false) Ui.Red else Ui.Sub,
                lineHeight = 16.sp, modifier = Modifier.padding(top = 2.dp))
        }
        when (status) {
            true -> Icon(Icons.Filled.CheckCircle, contentDescription = "正常", tint = Ui.Green,
                modifier = Modifier.padding(start = 8.dp).size(20.dp))
            false -> Icon(Icons.Filled.Warning, contentDescription = "需要处理", tint = Ui.Red,
                modifier = Modifier.padding(start = 8.dp).size(20.dp))
            null -> {}
        }
        if (action != null && onClick != null) {
            Text(action, color = Ui.Primary, fontSize = 14.sp, modifier = Modifier.padding(start = 10.dp))
            Icon(Icons.Filled.KeyboardArrowRight, contentDescription = null, tint = Ui.Faint,
                modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun StatusLine(
    label: String, ok: Boolean, action: String,
    alwaysShowAction: Boolean = false, onAction: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (ok) "✓" else "!", color = if (ok) Ui.Green else Ui.Red,
            fontWeight = FontWeight.Bold, modifier = Modifier.width(22.dp))
        Text(label, fontSize = 14.sp, modifier = Modifier.weight(1f))
        if ((!ok || alwaysShowAction) && action.isNotEmpty()) TextButton(onClick = onAction) { Text(action) }
    }
}


@Composable
private fun RecordCard(
    r: CallRecord, selecting: Boolean, checked: Boolean,
    onToggle: () -> Unit, onDelete: () -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val ctx = LocalContext.current
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val player by AudioPlayer.state.collectAsStateWithLifecycle()
    val isMine = player.recordId == r.id
    val name = remember(r.title) { contactName(r.title) }
    fun playAt(ms: Int) {
        if (!AudioPlayer.play(ctx, r, ms)) Toast.makeText(ctx, "找不到录音文件（可能已删除）", Toast.LENGTH_SHORT).show()
    }
    /** 点一句：只播放这一句（到下一句开始前停止） */
    fun playSentence(i: Int) {
        val start = r.segments[i].offsetMs.toInt()
        val next = r.segments.getOrNull(i + 1)?.offsetMs?.toInt()
        val end = if (next != null && next > start) next + 250 else Int.MAX_VALUE   // 最后一句播到结尾
        if (!AudioPlayer.playSegment(ctx, r, start, end))
            Toast.makeText(ctx, "找不到录音文件（可能已删除）", Toast.LENGTH_SHORT).show()
    }
    // 出现过的语言（按句数多少排序）
    val langs = r.segments.groupingBy { it.lang }.eachCount().entries.sortedByDescending { it.value }.map { it.key }

    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = if (selecting && checked) Ui.PrimarySoft else Ui.Card),
        modifier = Modifier.fillMaxWidth().clickable { if (selecting) onToggle() else expanded = !expanded }
    ) {
        Column(Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp)) {
            // ---- 头部：头像 + 联系人 + 时间 / 时长 + 语言 ----
            Row(verticalAlignment = Alignment.CenterVertically) {
                Avatar(name)
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    Text(name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Ui.Ink,
                        maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 3.dp)) {
                        Text("${fmt.format(Date(r.id))} · ${formatOffset(r.durationMs)}",
                            fontSize = 12.sp, color = Ui.Sub)
                        langs.take(3).forEach {
                            Spacer(Modifier.width(5.dp)); LangChip(it, small = true)
                        }
                    }
                }
                if (selecting) {
                    Checkbox(checked = checked, onCheckedChange = { onToggle() })
                } else {
                    Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = null, tint = Ui.Faint, modifier = Modifier.padding(end = 8.dp))
                }
            }

            if (!expanded || selecting) {
                // ---- 收起：显示第一句预览 ----
                Text(r.segments.firstOrNull()?.mainLine(r.translated) ?: "没有识别到内容",
                    maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    fontSize = 14.sp, lineHeight = 20.sp, color = Ui.Ink,
                    modifier = Modifier.padding(start = 52.dp, end = 10.dp, top = 6.dp))
            } else {
                // ---- 展开：标签 ----
                Row(Modifier.padding(start = 52.dp, top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    when {
                        r.engine == "offline" -> Pill("旧版离线识别", Ui.Amber, Ui.AmberSoft)
                        !r.translated -> Pill("只识别", Ui.Sub, Ui.Chip)
                        else -> Pill("识别+翻译", Ui.Primary, Ui.PrimarySoft)
                    }
                    Pill("${r.segments.size} 句", Ui.Sub, Ui.Chip)
                    if (r.audioDeleted) Pill("录音已删除", Ui.Red, Ui.RedSoft)
                }

                // ---- 播放录音 ----
                if (!r.audioDeleted) {
                    if (isMine) LaunchedEffect(player.playing) {
                        while (player.playing) { AudioPlayer.tick(); kotlinx.coroutines.delay(200) }
                    }
                    Row(Modifier.fillMaxWidth().padding(top = 10.dp, end = 8.dp)
                        .background(Ui.Chip, RoundedCornerShape(12.dp)).padding(6.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        FilledIconButton(
                            onClick = { if (isMine && player.playing) AudioPlayer.pause() else playAt(-1) },
                            modifier = Modifier.size(38.dp)
                        ) {
                            if (isMine && player.playing) Text("❚❚", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            else Icon(Icons.Filled.PlayArrow, contentDescription = "播放录音")
                        }
                        val dur = if (isMine && player.durationMs > 0) player.durationMs else r.durationMs.toInt()
                        val pos = if (isMine) player.positionMs else 0
                        if (isMine) {
                            Slider(
                                value = pos.toFloat().coerceIn(0f, dur.coerceAtLeast(1).toFloat()),
                                onValueChange = { AudioPlayer.seekTo(it.toInt()) },
                                valueRange = 0f..dur.coerceAtLeast(1).toFloat(),
                                modifier = Modifier.weight(1f).padding(horizontal = 8.dp)
                            )
                        } else {
                            // 还没播放：只显示一条细进度条
                            LinearProgressIndicator(
                                progress = { 0f }, trackColor = Ui.Line, drawStopIndicator = {},
                                modifier = Modifier.weight(1f).padding(horizontal = 12.dp).height(4.dp)
                                    .clip(CircleShape))
                        }
                        Text("${formatOffset(pos.toLong())} / ${formatOffset(dur.toLong())}",
                            fontSize = 11.sp, color = Ui.Sub, modifier = Modifier.padding(end = 6.dp))
                    }
                    Text("点一句只播放那一句 · 长按一句可以复制", fontSize = 11.sp, color = Ui.Faint,
                        modifier = Modifier.padding(start = 4.dp, top = 4.dp))
                }

                // ---- 逐句内容 ----
                Spacer(Modifier.height(6.dp))
                r.segments.forEachIndexed { i, s ->
                    // 正在单句播放的那一句高亮
                    val active = isMine && player.playing && player.segStartMs == s.offsetMs.toInt()
                    var menu by remember { mutableStateOf(false) }
                    fun copy(text: String, what: String) {
                        clipboard.setText(AnnotatedString(text)); menu = false
                        Toast.makeText(ctx, "已复制$what", Toast.LENGTH_SHORT).show()
                    }
                    Box(Modifier.fillMaxWidth().padding(end = 8.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (active) Ui.PrimarySoft else Color.Transparent)
                        .combinedClickable(
                            onClick = { if (!r.audioDeleted) { if (active) AudioPlayer.pause() else playSentence(i) } },
                            onLongClick = { menu = true })
                    ) {
                        SegmentRow(s, r.translated)
                        // 长按：复制这一句
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            val trans = s.trans?.takeIf { it.isNotBlank() }
                            if (r.translated && s.lang != "zh" && trans != null)
                                DropdownMenuItem(text = { Text("复制中文译文") }, onClick = { copy(trans, "中文译文") })
                            if (r.translated && s.lang == "zh" && trans != null)
                                DropdownMenuItem(text = { Text("复制韩文译文") }, onClick = { copy(trans, "韩文译文") })
                            DropdownMenuItem(text = { Text("复制原文") }, onClick = { copy(s.text, "原文") })
                            if (r.translated && trans != null)
                                DropdownMenuItem(text = { Text("复制原文和译文") },
                                    onClick = { copy(s.text + "\n" + trans, "原文和译文") })
                        }
                    }
                }
                if (r.segments.isEmpty()) {
                    Text("没有识别到内容", fontSize = 14.sp, color = Ui.Sub, modifier = Modifier.padding(8.dp))
                }

                // ---- 操作 ----
                HorizontalDivider(Modifier.padding(top = 8.dp, end = 8.dp), color = Ui.Line)
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = {
                        if (!Engine.hasKey(ctx)) {
                            Toast.makeText(ctx, "请先在「设置」里填写 API 密钥", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(ctx, "正在按当前模式重新识别…", Toast.LENGTH_SHORT).show()
                            thread { Scanner.rerun(ctx.applicationContext, r) }
                        }
                    }) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
                        Text(" 重新识别", fontSize = 13.sp)
                    }
                    Box {
                        var copyMenu by remember { mutableStateOf(false) }
                        TextButton(onClick = { copyMenu = true }) {
                            Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(17.dp))
                            Text(" 复制", fontSize = 13.sp)
                        }
                        DropdownMenu(expanded = copyMenu, onDismissRequest = { copyMenu = false }) {
                            if (r.translated) DropdownMenuItem(text = { Text("只复制中文（译文）") }, onClick = {
                                copyMenu = false
                                clipboard.setText(AnnotatedString(r.toChineseText()))
                                Toast.makeText(ctx, "已复制中文", Toast.LENGTH_SHORT).show()
                            })
                            DropdownMenuItem(text = { Text("复制全部（原文 + 译文）") }, onClick = {
                                copyMenu = false
                                clipboard.setText(AnnotatedString(r.toPlainText()))
                                Toast.makeText(ctx, "已复制全部文字", Toast.LENGTH_SHORT).show()
                            })
                        }
                    }
                    TextButton(onClick = onDelete) {
                        Icon(Icons.Filled.Delete, contentDescription = null, tint = Ui.Red, modifier = Modifier.size(17.dp))
                        Text(" 删除", fontSize = 13.sp, color = Ui.Red)
                    }
                }
            }
        }
    }
}

@Composable
private fun SegmentRow(s: Segment, translated: Boolean) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 7.dp)) {
        Column(Modifier.width(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            LangChip(s.lang)
            Text(formatOffset(s.offsetMs), fontSize = 10.sp, color = Ui.Faint, modifier = Modifier.padding(top = 3.dp))
        }
        Column(Modifier.weight(1f).padding(start = 8.dp)) {
            // 大字：中文（中文原话，或其他语言的中文译文）；只识别模式下是原话
            Text(s.mainLine(translated), fontSize = 15.sp, lineHeight = 22.sp, color = Ui.Ink)
            // 小字：其他语言的原话；中文句子的韩文译文
            s.subLine(translated)?.let {
                Text(it, fontSize = 13.sp, color = Ui.Sub, lineHeight = 18.sp, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}
