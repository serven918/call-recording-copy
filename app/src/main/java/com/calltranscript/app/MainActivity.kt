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
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Close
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
        Updater.checkOnOpen(this)                                   // 和 DM 一样：打开时检查更新（10 分钟内不重复）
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
    // 页面：0 = 首页，1 = 设置，2 = 关于（和 DM 一样，右上角进入）
    androidx.activity.compose.BackHandler(enabled = tab != 0) { tab = 0 }
    var showHelp by remember { mutableStateOf(false) }
    var showKeyDialog by remember { mutableStateOf(false) }
    // 更新后第一次打开，自动显示这次更新的内容
    var showMyApps by remember { mutableStateOf(false) }
    var shareMenu by remember { mutableStateOf<List<CallRecord>?>(null) }
    shareMenu?.let { recs -> ShareDialog(recs) { shareMenu = null } }
    if (showMyApps) MyAppsDialog { showMyApps = false }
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
    // 搜索、只看收藏、按联系人筛选
    var searching by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    var onlyStar by remember { mutableStateOf(false) }
    var contactFilter by remember { mutableStateOf<String?>(null) }
    val filtering = query.isNotBlank() || onlyStar || contactFilter != null
    val shown = remember(records, query, onlyStar, contactFilter) {
        records.filter { r -> r.matches(query) && (!onlyStar || r.starred) &&
            (contactFilter == null || contactName(r.title) == contactFilter) }
    }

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
            when (tab) {
                1 -> DmTopBar("设置", onBack = { tab = 0 })
                2 -> DmTopBar("关于", onBack = { tab = 0 })
                else -> DmTopBar("DM通话记录文案", version = versionName, onTitleClick = { showChangelog = true }) {
                    // 右边一排图标：我的软件、关于、设置（DM：不要三个点菜单）
                    IconButton(onClick = { showMyApps = true }) {
                        Icon(androidx.compose.ui.res.painterResource(R.drawable.ic_apps), contentDescription = "我的软件")
                    }
                    IconButton(onClick = { tab = 2 }) {
                        BadgedBox(badge = {
                            if (upd is Updater.State.Available || upd is Updater.State.Ready) Badge(containerColor = Ui.Red)
                        }) { Icon(Icons.Filled.Info, contentDescription = "关于") }
                    }
                    IconButton(onClick = { tab = 1 }) {
                        BadgedBox(badge = { if (needsSetup) Badge(containerColor = Ui.Red) }) {
                            Icon(Icons.Filled.Settings, contentDescription = "设置")
                        }
                    }
                }
            }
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
      } else if (tab == 2) {
        AboutPage(Modifier.padding(inner), versionName, onChangelog = { showChangelog = true })
      } else Column(Modifier.fillMaxSize().padding(inner)) {
        // ---------- 顶栏下面一排常用按钮（DM 规矩）----------
        if (!selecting) {
            DmActionRow(buildList {
                add(Triple("导入录音", null) { pickLauncher.launch(arrayOf("audio/*")) })
                add(Triple("多选", null) {
                    if (records.isEmpty()) Toast.makeText(ctx, "还没有通话记录", Toast.LENGTH_SHORT).show()
                    else { selecting = true; selected = emptySet() }
                })
                add(Triple(if (searching) "关闭搜索" else "搜索", null) {
                    searching = !searching; if (!searching) query = ""
                })
                add(Triple("立即识别", null) {
                    Scanner.clearError(ctx); failedCount = 0
                    if (!Engine.hasKey(ctx)) { showKeyDialog = true }
                    else {
                        Toast.makeText(ctx, if (Scanner.isOnline(ctx)) "正在检查新的通话录音…" else "现在没有网络，联网后会自动识别",
                            Toast.LENGTH_SHORT).show()
                        TranscribeWorker.runNow(ctx, replace = true)
                    }
                })
            })
        } else {
            val all = shown.isNotEmpty() && shown.all { it.id in selected }
            DmActionRow(listOf(
                Triple(if (all) "取消全选" else "全选", null) {
                    selected = if (all) emptySet() else shown.map { it.id }.toSet()
                },
                Triple("分享", null) {
                    val recs = records.filter { it.id in selected }
                    if (recs.isEmpty()) Toast.makeText(ctx, "先选要分享的记录", Toast.LENGTH_SHORT).show()
                    else shareMenu = recs
                },
                Triple("删除（${selected.size}）", Ui.Red) {
                    if (selected.isNotEmpty()) confirmDeleteSelected = true
                    else Toast.makeText(ctx, "先选要删除的记录", Toast.LENGTH_SHORT).show()
                },
                Triple("完成", Ui.Sub) { selecting = false; selected = emptySet() },
            ))
        }
        LazyColumn(
            Modifier.fillMaxSize(),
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

            // ---------- 记录列表标题 + 筛选（全部 / 收藏）----------
            item(key = "list-header") {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (selecting) "已选 ${selected.size} 条" else "通话记录", fontSize = 15.sp,
                        fontWeight = FontWeight.Bold, color = Ui.Ink, modifier = Modifier.weight(1f))
                    if (!selecting && records.isNotEmpty()) {
                        DmChip("全部 ${records.size}", !onlyStar && contactFilter == null) { onlyStar = false; contactFilter = null }
                        DmChip("★ 收藏 ${records.count { it.starred }}", onlyStar) { onlyStar = !onlyStar }
                    }
                }
            }

            // ---------- 搜索框、只看收藏、按联系人筛选 ----------
            if (searching) item(key = "search") {
                OutlinedTextField(query, { query = it }, singleLine = true,
                    placeholder = { Text("搜索名字、号码、通话内容、备注") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    trailingIcon = { if (query.isNotEmpty()) IconButton(onClick = { query = "" }) { Icon(Icons.Filled.Close, "清空") } },
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Ui.Card, unfocusedContainerColor = Ui.Card),
                    modifier = Modifier.fillMaxWidth())
            }
            contactFilter?.let { c ->
                item(key = "contact-filter") {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Ui.PrimarySoft)
                        .clickable { contactFilter = null }.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Avatar(c, 26.dp)
                        Text("只看：", fontSize = 13.sp, color = Ui.Primary, modifier = Modifier.padding(start = 8.dp))
                        androidx.compose.material3.Text(c, fontSize = 13.sp, color = Ui.Primary, fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f))
                        Icon(Icons.Filled.Close, "取消", tint = Ui.Primary, modifier = Modifier.size(18.dp))
                    }
                }
            }
            if (filtering && shown.isEmpty()) item(key = "nomatch") {
                Text("没有找到符合条件的通话记录", fontSize = 14.sp, color = Ui.Sub,
                    modifier = Modifier.fillMaxWidth().padding(top = 30.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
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
                val groups = shown.groupBy { dayFmt.format(Date(it.id)) }
                groups.forEach { (day, recs) ->
                    item(key = "day-$day") {
                        val open = filtering || day in expandedDays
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
                    if (filtering || day in expandedDays) {
                        items(recs, key = { it.id }) { r ->
                            RecordCard(
                                r,
                                selecting = selecting,
                                checked = r.id in selected,
                                onToggle = { selected = if (r.id in selected) selected - r.id else selected + r.id },
                                onDelete = { confirmDeleteId = r.id },
                                onContact = { contactFilter = it },
                                highlight = query,
                            )
                        }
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
            title = { Text("版本更新内容") },
            text = {
                LazyColumn(Modifier.heightIn(max = 440.dp)) {
                    items(Changelog.entries) { e ->
                        Text("v${e.version}（${e.date}）" + if (e.version == versionName) " · 当前版本" else "",
                            fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Ui.Ink,
                            modifier = Modifier.padding(top = 12.dp, bottom = 4.dp))
                        e.items.forEach { androidx.compose.material3.Text("• $it", fontSize = 13.sp, lineHeight = 19.sp, color = Ui.Ink) }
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
    // ---- 更新（和 DM 一样）：有新版本就弹出不能关闭的更新窗口，必须更新 ----
    if (upd is Updater.State.Available || upd is Updater.State.Downloading ||
        upd is Updater.State.Ready || upd is Updater.State.DownloadFailed) {
        DmUpdateDialog(upd, versionName)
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

/** 关于（和 DM 一样）：App 图标 + 名字 v版本号；检查更新；版本更新内容；项目主页 */
@Composable
private fun AboutPage(modifier: Modifier, versionName: String, onChangelog: () -> Unit) {
    val ctx = LocalContext.current
    val upd by Updater.state.collectAsStateWithLifecycle()
    var betaShown by remember { mutableStateOf(Updater.betaVisible(ctx)) }
    var beta by remember { mutableStateOf(Updater.beta(ctx)) }
    var taps by remember { mutableIntStateOf(0) }
    var lastTap by remember { mutableLongStateOf(0L) }
    var showLog by remember { mutableStateOf(false) }
    if (showLog) LogUploadDialog { showLog = false }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
        DmSection(null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                AppIcon(60.dp)
                Column(Modifier.padding(start = 14.dp)) {
                    // 连点版本号 7 下显示「接收测试版更新」开关（照 DM）
                    Text("DM通话记录文案 v$versionName", fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Ui.Ink,
                        modifier = Modifier.clickable(interactionSource = null, indication = null) {
                            if (betaShown) return@clickable
                            val now = System.currentTimeMillis()
                            taps = if (now - lastTap < 1500) taps + 1 else 1
                            lastTap = now
                            if (taps >= 7) {
                                Updater.showBeta(ctx); betaShown = true
                                Toast.makeText(ctx, "已显示「接收测试版更新」开关", Toast.LENGTH_SHORT).show()
                            } else if (taps >= 4) Toast.makeText(ctx, "再点 ${7 - taps} 下", Toast.LENGTH_SHORT).show()
                        })
                    Text("通话录音自动识别 + 翻译成中文", fontSize = 13.sp, color = Ui.Sub, modifier = Modifier.padding(top = 3.dp))
                }
            }
            HorizontalDivider(Modifier.padding(horizontal = 6.dp), color = Ui.Line)
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("检查更新", fontSize = 15.sp, color = Ui.Ink)
                    Text(when (val u = upd) {
                        Updater.State.Checking -> "正在检查…"
                        is Updater.State.UpToDate -> "已是最新版本 v${u.versionName}"
                        is Updater.State.Available -> "发现新版本 v${u.info.versionName}"
                        is Updater.State.Downloading -> "正在下载 v${u.info.versionName}… ${u.percent}%"
                        is Updater.State.Ready -> "v${u.info.versionName} 已下载，点「安装」"
                        is Updater.State.Failed -> u.msg
                        is Updater.State.DownloadFailed -> "下载失败：${u.msg}"
                        else -> "打开软件时会自动检查，也可以点右边立即检查"
                    }, fontSize = 12.sp, color = Ui.Sub, lineHeight = 16.sp, modifier = Modifier.padding(top = 2.dp))
                }
                Spacer(Modifier.width(10.dp))
                when (val u = upd) {
                    is Updater.State.Ready -> DmButton("安装") { Updater.install(ctx, u.file) }
                    is Updater.State.Available -> DmButton("立即更新") { Updater.download(ctx, u.info) }
                    Updater.State.Checking, is Updater.State.Downloading -> DmButton("检查更新", enabled = false) {}
                    else -> DmButton("检查更新") { Updater.check(ctx) }
                }
            }
            // 接收测试版更新：放在「检查更新」下面（照 DM），平时藏着
            if (betaShown) {
                HorizontalDivider(Modifier.padding(horizontal = 6.dp), color = Ui.Line)
                Row(Modifier.fillMaxWidth().clickable { beta = !beta; Updater.setBeta(ctx, beta); if (beta) Updater.check(ctx) }
                    .padding(horizontal = 6.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("接收测试版更新", fontSize = 15.sp, color = Ui.Ink)
                        Text("只给开发者自己测试用：打开后检查更新会收到还没正式发布的测试版", fontSize = 12.sp, color = Ui.Sub,
                            lineHeight = 16.sp, modifier = Modifier.padding(top = 2.dp))
                    }
                    Switch(checked = beta, onCheckedChange = { beta = it; Updater.setBeta(ctx, it); if (it) Updater.check(ctx) },
                        colors = SwitchDefaults.colors(checkedTrackColor = Ui.Primary))
                }
            }
        }
        DmSection("帮助") {
            AboutRow("版本更新内容", "每个版本改了什么", onChangelog)
            HorizontalDivider(Modifier.padding(horizontal = 6.dp), color = Ui.Line)
            AboutRow("项目主页", "github.com/serven918/call-recording-copy") {
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.PAGE))) }
            }
            HorizontalDivider(Modifier.padding(horizontal = 6.dp), color = Ui.Line)
            AboutRow("下载安装包", "GitHub 上的最新安装包（apk 文件夹）") {
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.apkPage(ctx)))) }
            }
            HorizontalDivider(Modifier.padding(horizontal = 6.dp), color = Ui.Line)
            AboutRow("上传日志", "出了问题点这里：把日志交给开发者查原因（点了才传）") { showLog = true }
        }
    }
}

@Composable
private fun AboutRow(title: String, sub: String, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = Ui.Ink)
            Text(sub, fontSize = 12.sp, color = Ui.Sub, modifier = Modifier.padding(top = 2.dp))
        }
        Text("›", fontSize = 18.sp, color = Ui.Sub)
    }
}

/**
 * 更新窗口（照 DM 的 UpdateGate）：不能关闭；列出比当前版本新的每个版本「vX（日期）」和更新内容；
 * 「在 GitHub 查看」「立即更新」；下载时显示百分比、大小、速度，下载完自动打开安装界面。
 */
@Composable
private fun DmUpdateDialog(st: Updater.State, current: String) {
    val ctx = LocalContext.current
    val info = when (st) {
        is Updater.State.Available -> st.info
        is Updater.State.Downloading -> st.info
        is Updater.State.Ready -> st.info
        is Updater.State.DownloadFailed -> st.info
        else -> return
    }
    AlertDialog(
        onDismissRequest = {},          // 不能关闭（必须更新）
        properties = androidx.compose.ui.window.DialogProperties(
            dismissOnBackPress = false, dismissOnClickOutside = false),
        shape = RoundedCornerShape(22.dp),
        containerColor = Ui.Card,
        title = {
            Text(if (st is Updater.State.Downloading) "正在更新到 v${info.versionName}"
                else "需要更新到新版本 v${info.versionName}", fontWeight = FontWeight.Bold, fontSize = 19.sp, color = Ui.Ink)
        },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                when (st) {
                    is Updater.State.Downloading -> {
                        Text("正在下载 v${info.versionName} 安装包… ${st.percent}%（${fmtBytes(st.done)}" +
                            (if (st.total > 0) " / ${fmtBytes(st.total)}" else "") +
                            (if (st.speed > 0) "，${fmtBytes(st.speed)}/s" else "") + "）",
                            fontSize = 14.sp, lineHeight = 20.sp, color = Ui.Ink)
                        LinearProgressIndicator(progress = { st.percent / 100f }, color = Ui.Primary, trackColor = Ui.Chip,
                            drawStopIndicator = {},
                            modifier = Modifier.fillMaxWidth().padding(top = 12.dp).height(6.dp).clip(CircleShape))
                    }
                    is Updater.State.Ready -> Text(
                        "v${info.versionName} 下载完成。在接下来的安装界面里点「安装」或「更新」即可（第一次需要允许 DM通话记录文案 安装应用）。",
                        fontSize = 14.sp, lineHeight = 20.sp, color = Ui.Ink)
                    is Updater.State.DownloadFailed -> Text(
                        "下载失败：${st.msg}\n可以点「重试」，或点「在 GitHub 查看」手动下载安装。",
                        fontSize = 14.sp, lineHeight = 20.sp, color = Ui.Ink)
                    else -> {
                        Text("当前版本 v$current 已不是最新，请更新后继续使用。", fontSize = 14.sp,
                            lineHeight = 20.sp, color = Ui.Ink)
                        info.changelog.forEach { e ->
                            Text("v${e.version}" + (if (e.date.isNotEmpty()) "（${e.date}）" else ""),
                                fontWeight = FontWeight.Bold, fontSize = 14.sp, color = Ui.Ink,
                                modifier = Modifier.padding(top = 12.dp, bottom = 2.dp))
                            e.items.forEach { androidx.compose.material3.Text("• $it", fontSize = 13.5.sp, lineHeight = 20.sp, color = Ui.Ink) }
                        }
                    }
                }
            }
        },
        dismissButton = {
            TextButton(onClick = {
                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updater.apkPage(ctx)))) }
            }) { Text("在 GitHub 查看", color = Ui.Sub) }
        },
        confirmButton = {
            when (st) {
                is Updater.State.Downloading -> DmButton("正在下载…", enabled = false) {}
                is Updater.State.Ready -> DmButton("安装") { Updater.install(ctx, st.file) }
                is Updater.State.DownloadFailed -> DmButton("重试") { Updater.download(ctx, info) }
                else -> DmButton("立即更新") { Updater.download(ctx, info) }
            }
        }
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
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState())
        .padding(horizontal = 16.dp).padding(bottom = 24.dp)) {

                    // ---- 风格（和 DM 一样）：白色 / 黑色 / 护眼绿，点色块马上换 ----
                    SettingsGroup("风格") {
                        val cur by ThemePrefs.style.collectAsStateWithLifecycle()
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(
                                Triple(ThemePrefs.WHITE, "白色", listOf(Color(0xFFFFFFFF), Color(0xFFE9EDF3))),
                                Triple(ThemePrefs.BLACK, "黑色", listOf(Color(0xFF2A2E34), Color(0xFF0F1114))),
                                Triple(ThemePrefs.GREEN, "护眼绿", listOf(Color(0xFF4ADE80), Color(0xFF16A34A))),
                            ).forEach { (key, label, colors) ->
                                val on = cur == key
                                Column(
                                    Modifier.weight(1f).clip(RoundedCornerShape(14.dp))
                                        .then(if (on) Modifier.background(Color(0x0F000000)).border(2.dp, Ui.Primary, RoundedCornerShape(14.dp)) else Modifier)
                                        .clickable { if (!on) ThemePrefs.setStyle(ctx, key) }
                                        .padding(top = 12.dp, bottom = 10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally
                                ) {
                                    Box(Modifier.size(36.dp).clip(RoundedCornerShape(18.dp))
                                        .background(androidx.compose.ui.graphics.Brush.linearGradient(colors))
                                        .border(1.dp, Color(0x33000000), RoundedCornerShape(18.dp)))
                                    Text((if (on) "✓ " else "") + label, fontSize = 13.sp,
                                        color = if (on) Ui.Primary else Ui.Ink,
                                        fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                                        modifier = Modifier.padding(top = 7.dp))
                                }
                            }
                        }
                    }

                    // ---- 语言（和 DM 一样放在设置里）----
                    SettingsGroup("语言") {
                        val lang by Tr.langFlow.collectAsStateWithLifecycle()
                        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("zh" to "中文", "ko" to "한국어").forEach { (key, label) ->
                                val on = lang == key
                                androidx.compose.material3.Text((if (on) "✓ " else "") + label, fontSize = 14.sp,
                                    color = if (on) Ui.Primary else Ui.Ink, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                    modifier = Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                                        .border(if (on) 2.dp else 1.dp, if (on) Ui.Primary else Ui.Line, RoundedCornerShape(12.dp))
                                        .clickable { Tr.setLang(ctx, key) }.padding(vertical = 11.dp))
                            }
                        }
                        Text("只换界面文字；识别和翻译的结果不变（其他语言 → 中文，中文 → 韩文）", fontSize = 12.sp,
                            color = Ui.Sub, lineHeight = 16.sp, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp))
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
                        SettingsDivider()
                        var autoSum by remember { mutableStateOf(Summary.auto(ctx)) }
                        Row(Modifier.fillMaxWidth().clickable { autoSum = !autoSum; Summary.setAuto(ctx, autoSum) }
                            .padding(horizontal = 6.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("识别完自动生成通话摘要", fontSize = 15.sp, color = Ui.Ink)
                                Text("2～3 句要点，并列出提到的时间、地点、金额、待办（会多用一次识别额度）",
                                    fontSize = 12.sp, color = Ui.Sub, lineHeight = 16.sp, modifier = Modifier.padding(top = 2.dp))
                            }
                            Switch(checked = autoSum, onCheckedChange = { autoSum = it; Summary.setAuto(ctx, it) },
                                colors = SwitchDefaults.colors(checkedTrackColor = Ui.Primary))
                        }
                        SettingsDivider()
                        var showOnly by remember { mutableStateOf(false) }
                        var onlyTick by remember { mutableIntStateOf(0) }
                        val onlyOn = remember(onlyTick) { Prefs.onlyMode(ctx) && Prefs.onlyList(ctx).isNotEmpty() }
                        SettingsRow(icon = Icons.Filled.Person, tint = Ui.Primary,
                            title = "识别哪些电话",
                            subtitle = if (onlyOn) "只识别指定的人：" + Prefs.onlyList(ctx).sorted().joinToString("、").take(60)
                                else "全部通话",
                            status = null, action = "设置", onClick = { showOnly = true })
                        if (showOnly) OnlyContactsDialog { showOnly = false; onlyTick++ }
                        SettingsDivider()
                        val usageTick by Scanner.status.collectAsStateWithLifecycle()
                        val usage = remember(usageTick) {
                            "本月识别 ${Usage.monthMinutes(ctx)} 分钟（${Usage.monthCalls(ctx)} 通）· 今天调用识别服务 ${Usage.todayRequests(ctx)} 次"
                        }
                        SettingsRow(icon = Icons.Filled.Info, tint = Ui.Primary,
                            title = "用量统计",
                            subtitle = usage + "\n" + if (sf) "硅基流动的语音识别免费，不限次数"
                                else "Gemini 免费额度每天重置，Google 不提供查询剩余额度；用完时会自动换模型，或在 1 小时后重试",
                            status = null, action = null, onClick = null)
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

                    // ---- 备份 / 恢复：换手机、重装后导入 ----
                    SettingsGroup("备份 / 恢复") {
                        val stamp = remember { SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()) }
                        val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
                            if (uri != null) thread {
                                val r = runCatching { Backup.export(ctx, uri) }
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    Toast.makeText(ctx, r.fold({ "已备份 $it 条记录" }, { "备份失败：${it.message}" }), Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                        val openLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                            if (uri != null) thread {
                                val r = runCatching { Backup.import(ctx, uri) }
                                android.os.Handler(android.os.Looper.getMainLooper()).post {
                                    Toast.makeText(ctx, r.fold({ "恢复好了：新加 $it 条记录，设置已恢复" }, { "恢复失败：${it.message}" }), Toast.LENGTH_LONG).show()
                                }
                            }
                        }
                        SettingsRow(icon = Icons.Filled.Share, tint = Ui.Primary,
                            title = "备份到文件",
                            subtitle = "通话记录（文字、摘要、收藏、备注）和设置存成一个文件；不含录音和密钥",
                            status = null, action = "备份", onClick = { saveLauncher.launch("DM通话记录文案备份-$stamp.json") })
                        SettingsDivider()
                        SettingsRow(icon = Icons.Filled.Refresh, tint = Ui.Primary,
                            title = "从备份恢复",
                            subtitle = "换手机、重装后选备份文件导入；已有的记录不会重复",
                            status = null, action = "恢复", onClick = { openLauncher.launch(arrayOf("application/json", "application/octet-stream", "*/*")) })
                    }

                    // ---- 通知：可以全部关掉，也可以只关某一种（用户 12-23 要求）----
                    SettingsGroup("通知") {
                        var tick by remember { mutableIntStateOf(0) }
                        val allOff = remember(tick) { Notifs.allOff(ctx) }
                        @Composable fun sw(title: String, sub: String, on: Boolean, f: (Boolean) -> Unit) {
                            Row(Modifier.fillMaxWidth().clickable { f(!on); tick++ }.padding(horizontal = 6.dp, vertical = 11.dp),
                                verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(title, fontSize = 15.sp, color = Ui.Ink)
                                    Text(sub, fontSize = 12.sp, color = Ui.Sub, lineHeight = 16.sp, modifier = Modifier.padding(top = 2.dp))
                                }
                                Switch(checked = on, onCheckedChange = { f(it); tick++ },
                                    colors = SwitchDefaults.colors(checkedTrackColor = Ui.Primary))
                            }
                        }
                        sw("关闭所有通知", if (allOff) "已关闭：不响、不震动，状态栏不显示图标" else "打开后下面四种通知都关掉", allOff) { off ->
                            listOf(Notifs.DONE, Notifs.UPDATE, Notifs.PROGRESS, Notifs.RESIDENT).forEach { Notifs.set(ctx, it, !off) }
                        }
                        SettingsDivider()
                        val done = remember(tick) { Notifs.on(ctx, Notifs.DONE) }
                        val upd = remember(tick) { Notifs.on(ctx, Notifs.UPDATE) }
                        val prog = remember(tick) { Notifs.on(ctx, Notifs.PROGRESS) }
                        val res = remember(tick) { Notifs.on(ctx, Notifs.RESIDENT) }
                        sw("识别完成", "每通电话识别好了提醒一次", done) { Notifs.set(ctx, Notifs.DONE, it) }
                        sw("新版本下载好了", "后台下载好新版本时提醒（打开软件照样会自动更新）", upd) { Notifs.set(ctx, Notifs.UPDATE, it) }
                        sw("正在识别", "识别时通知栏显示进度", prog) { Notifs.set(ctx, Notifs.PROGRESS, it) }
                        sw("后台运行", "通知栏常驻「正在后台运行」", res) { Notifs.set(ctx, Notifs.RESIDENT, it) }
                        if (!prog || !res) {
                            Text("安卓规定后台运行、识别时必须有一条通知，关闭后改成安静通知：不响、不震动、状态栏没有图标，只在通知栏最下面。" +
                                "要完全看不到，点下面在系统里关掉「安静通知」，软件照样在后台自动识别。",
                                fontSize = 12.sp, color = Ui.Sub, lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 4.dp))
                            Text("在系统里完全隐藏  ›", fontSize = 14.sp, color = Ui.Primary, fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp).clip(RoundedCornerShape(8.dp)).clickable {
                                    runCatching {
                                        ctx.startActivity(Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                                            .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, App.CHANNEL_SILENT))
                                    }.onFailure {
                                        runCatching { ctx.startActivity(Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)) }
                                    }
                                }.padding(4.dp))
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

                    Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun SettingsGroup(title: String, content: @Composable ColumnScope.() -> Unit) = DmSection(title, content)

@Composable
private fun SettingsDivider() = HorizontalDivider(Modifier.padding(horizontal = 6.dp), color = Ui.Line)

/** 设置行：标题 + 说明；右侧是状态（✓ / !）和操作按钮 */
@Composable
private fun SettingsRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector, tint: Color,
    title: String, subtitle: String, status: Boolean?, action: String?, onClick: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 6.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 15.sp, color = Ui.Ink)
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
            Text("$action  ›", color = Ui.Sub, fontSize = 14.sp, modifier = Modifier.padding(start = 10.dp))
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
    onContact: (String) -> Unit = {}, highlight: String = "",
) {
    var expanded by remember { mutableStateOf(false) }
    var showNote by remember { mutableStateOf(false) }
    var editSeg by remember { mutableStateOf<Int?>(null) }
    var summarizing by remember { mutableStateOf(false) }
    var share by remember { mutableStateOf(false) }
    if (share) ShareDialog(listOf(r)) { share = false }
    if (showNote) NoteDialog(r) { showNote = false }
    editSeg?.let { i -> r.segments.getOrNull(i)?.let { EditSegmentDialog(r, i) { editSeg = null } } ?: run { editSeg = null } }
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
        elevation = CardDefaults.cardElevation(0.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp,
            if ((selecting && checked) || (expanded && !selecting)) Ui.Primary.copy(alpha = 0.45f) else Ui.Line),
        modifier = Modifier.fillMaxWidth().clickable { if (selecting) onToggle() else expanded = !expanded }
    ) {
        Column(Modifier.padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp)) {
            // ---- 头部：头像 + 联系人 + 时间 / 时长 + 语言 ----
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 点头像：只看这个人的通话
                Box(Modifier.clip(CircleShape).clickable(enabled = !selecting) { onContact(name) }) { Avatar(name) }
                Column(Modifier.weight(1f).padding(start = 12.dp)) {
                    androidx.compose.material3.Text(name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = Ui.Ink,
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
                    // 收藏
                    IconButton(onClick = { RecordStore.update(r.copy(starred = !r.starred)) }, modifier = Modifier.size(36.dp)) {
                        androidx.compose.material3.Text(if (r.starred) "★" else "☆", fontSize = 20.sp,
                            color = if (r.starred) Color(0xFFF59E0B) else Ui.Faint)
                    }
                    Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = null, tint = Ui.Faint, modifier = Modifier.padding(end = 8.dp))
                }
            }

            if (r.note.isNotBlank()) {
                androidx.compose.material3.Text("📝 " + r.note, fontSize = 13.sp, color = Ui.Amber, lineHeight = 18.sp, maxLines = if (expanded) 20 else 2,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.padding(start = 52.dp, end = 10.dp, top = 6.dp).clickable(enabled = !selecting) { showNote = true })
            }
            if (!expanded || selecting) {
                // ---- 收起：搜索时显示搜到的那一句，否则显示摘要或第一句 ----
                val hit = if (highlight.isNotBlank()) r.segments.firstOrNull {
                    it.text.contains(highlight, true) || it.trans.orEmpty().contains(highlight, true) } else null
                if (hit == null && r.summary != null) Text("AI 摘要", fontSize = 10.sp, fontWeight = FontWeight.Bold,
                    color = Ui.Primary, modifier = Modifier.padding(start = 52.dp, top = 7.dp)
                        .background(Ui.PrimarySoft, RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 1.dp))
                if (hit == null && r.segments.isEmpty()) Text("没有识别到内容", fontSize = 14.sp, color = Ui.Sub,
                    modifier = Modifier.padding(start = 52.dp, top = 6.dp))
                else androidx.compose.material3.Text(hit?.mainLine(r.translated) ?: r.summary ?: r.segments.firstOrNull()?.mainLine(r.translated) ?: "",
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

                // ---- 通话摘要 + 事项（时间可以加到日历）----
                Column(Modifier.fillMaxWidth().padding(top = 10.dp, end = 8.dp)
                    .background(Ui.PrimarySoft, RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("通话摘要", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = Ui.Primary, modifier = Modifier.weight(1f))
                        if (summarizing) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Ui.Primary)
                        else Text(if (r.summary == null) "生成摘要" else "重新生成", fontSize = 12.sp, color = Ui.Primary,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                if (!Engine.hasKey(ctx)) { Toast.makeText(ctx, "请先在「设置」里填写 API 密钥", Toast.LENGTH_SHORT).show(); return@clickable }
                                summarizing = true
                                thread {
                                    val err = Scanner.summarize(ctx.applicationContext, r)
                                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                                        summarizing = false
                                        if (err != null) Toast.makeText(ctx, err, Toast.LENGTH_LONG).show()
                                    }
                                }
                            }.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                    if (r.summary != null) androidx.compose.material3.Text(r.summary, fontSize = 14.sp, lineHeight = 20.sp, color = Ui.Ink,
                        modifier = Modifier.padding(top = 4.dp))
                    else Text("点「生成摘要」，用 2～3 句话总结这通电话，并列出提到的时间、地点、金额、待办",
                        fontSize = 12.sp, lineHeight = 17.sp, color = Ui.Sub, modifier = Modifier.padding(top = 4.dp))
                    r.items.forEach { it ->
                        Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(Share.kindLabel(it.kind), fontSize = 11.sp, color = Color.White,
                                modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(when (it.kind) {
                                    "time" -> Ui.Primary; "money" -> Ui.Green; "place" -> Ui.Amber; else -> Color(0xFF8B5CF6) })
                                    .padding(horizontal = 6.dp, vertical = 1.dp))
                            androidx.compose.material3.Text(it.text, fontSize = 13.sp, color = Ui.Ink, lineHeight = 18.sp,
                                modifier = Modifier.weight(1f).padding(start = 8.dp))
                            if (it.kind == "time" && it.at != null) Text("加到日历", fontSize = 12.sp, color = Ui.Primary,
                                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable {
                                    runCatching { Summary.addToCalendar(ctx, r, it) }.onFailure {
                                        Toast.makeText(ctx, "没有找到日历 App", Toast.LENGTH_SHORT).show() }
                                }.border(1.dp, Ui.Primary, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                    }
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
                            DropdownMenuItem(text = { Text("修改这句") }, onClick = { menu = false; editSeg = i })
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
                    }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(17.dp))
                        Text(" 重新识别", fontSize = 13.sp)
                    }
                    TextButton(onClick = { share = true }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Icon(Icons.Filled.Share, contentDescription = null, modifier = Modifier.size(17.dp))
                        Text(" 复制/分享", fontSize = 13.sp)
                    }
                    TextButton(onClick = { showNote = true }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                        Icon(Icons.Filled.Edit, contentDescription = null, modifier = Modifier.size(17.dp))
                        Text(" 备注", fontSize = 13.sp)
                    }
                    TextButton(onClick = onDelete, contentPadding = PaddingValues(horizontal = 8.dp)) {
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
            androidx.compose.material3.Text(s.mainLine(translated), fontSize = 15.sp, lineHeight = 22.sp, color = Ui.Ink)
            // 小字：其他语言的原话；中文句子的韩文译文
            s.subLine(translated)?.let {
                androidx.compose.material3.Text(it, fontSize = 13.sp, color = Ui.Sub, lineHeight = 18.sp, modifier = Modifier.padding(top = 2.dp))
            }
        }
    }
}


/**
 * 上传日志（照 DM）：日志传到 GitHub 仓库 call-recording-copy 的 logs 分支。
 * 第一次要填一个只能写这个仓库的 GitHub 密钥；也可以不上传，直接「分享日志」发给开发者。
 */
@Composable
private fun LogUploadDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    var token by remember { mutableStateOf(AppLog.token(ctx)) }
    var editKey by remember { mutableStateOf(AppLog.token(ctx).isBlank()) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val main = remember { android.os.Handler(android.os.Looper.getMainLooper()) }
    AlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        shape = RoundedCornerShape(22.dp),
        containerColor = Ui.Card,
        title = { Text("上传日志", fontWeight = FontWeight.Bold, color = Ui.Ink) },
        text = {
            Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                when {
                    busy -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.5.dp, color = Ui.Primary)
                        Text("正在上传日志…", color = Ui.Ink, modifier = Modifier.padding(start = 12.dp))
                    }
                    result != null -> {
                        Text("上传好了。把下面的地址发给开发者就行：", fontSize = 14.sp, color = Ui.Ink)
                        Text(result!!, fontSize = 12.sp, color = Ui.Primary, lineHeight = 16.sp,
                            modifier = Modifier.padding(top = 6.dp).clickable {
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(result))) }
                            })
                    }
                    else -> {
                        Text("日志会交给开发者，用来查出问题在哪里。\n日志里有手机型号、设置、识别和更新成功或失败的原因；" +
                            "不包含联系人名字、电话号码、通话内容和识别密钥（仓库是公开的）。",
                            fontSize = 13.sp, color = Ui.Ink, lineHeight = 19.sp)
                        if (editKey) {
                            Text("第一次上传要填一个 GitHub 密钥（只用来上传日志，存在手机里）：\n" +
                                "GitHub 网页 → 右上角头像 → Settings → Developer settings → Personal access tokens → " +
                                "Fine-grained tokens → Generate new token；Repository access 选 Only select repositories → " +
                                "call-recording-copy；Permissions 里 Contents 选 Read and write；建好后复制到下面。",
                                fontSize = 12.sp, color = Ui.Sub, lineHeight = 17.sp, modifier = Modifier.padding(top = 10.dp))
                            OutlinedTextField(token, { token = it.trim() }, singleLine = true,
                                label = { Text("GitHub 密钥（github_pat_…）") },
                                visualTransformation = PasswordVisualTransformation(),
                                modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
                        } else {
                            Text("密钥已设置 · 更换密钥", fontSize = 12.sp, color = Ui.Primary,
                                modifier = Modifier.padding(top = 10.dp).clickable { editKey = true; token = "" })
                        }
                        error?.let { Text(it, fontSize = 13.sp, color = Ui.Red, lineHeight = 18.sp, modifier = Modifier.padding(top = 8.dp)) }
                    }
                }
            }
        },
        confirmButton = {
            when {
                busy -> {}
                result != null -> DmButton("复制地址") {
                    clip.setText(AnnotatedString(result!!))
                    Toast.makeText(ctx, "已复制", Toast.LENGTH_SHORT).show()
                    onDismiss()
                }
                else -> DmButton("上传", enabled = token.isNotBlank()) {
                    AppLog.setToken(ctx, token)
                    busy = true; error = null
                    thread(name = "log-upload") {
                        val r = runCatching { AppLog.upload(ctx) }
                        main.post {
                            busy = false
                            r.onSuccess { result = it; editKey = false }
                                .onFailure {
                                    error = "上传失败：" + (if (!Scanner.isOnline(ctx)) "没有网络" else it.message)
                                    if (it.message?.contains("密钥") == true) editKey = true
                                }
                        }
                    }
                }
            }
        },
        dismissButton = {
            if (!busy && result == null) Row {
                TextButton(onClick = {
                    // 不想设密钥：直接把日志分享出去（KakaoTalk、微信、邮件）
                    runCatching {
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_SUBJECT, "DM通话记录文案 日志")
                            .putExtra(Intent.EXTRA_TEXT, AppLog.text(ctx)), "分享日志"))
                    }
                }) { Text("分享日志", color = Ui.Primary) }
                TextButton(onClick = onDismiss) { Text("取消", color = Ui.Sub) }
            }
        }
    )
}


/** 识别哪些电话：全部 / 只识别指定的人（从通话记录里选，或手动输入名字、号码） */
@Composable
private fun OnlyContactsDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val records by RecordStore.records.collectAsStateWithLifecycle()
    var on by remember { mutableStateOf(Prefs.onlyMode(ctx)) }
    var list by remember { mutableStateOf(Prefs.onlyList(ctx)) }
    var input by remember { mutableStateOf("") }
    val known = remember(records) { records.map { contactName(it.title) }.distinct().take(60) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(22.dp), containerColor = Ui.Card,
        title = { Text("识别哪些电话", fontWeight = FontWeight.Bold, color = Ui.Ink) },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                listOf(false to "全部通话", true to "只识别指定的人（其他电话不识别，省额度）").forEach { (v, label) ->
                    Row(Modifier.fillMaxWidth().clickable { on = v }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = on == v, onClick = { on = v }); Text(label, fontSize = 14.sp, color = Ui.Ink)
                    }
                }
                if (on) {
                    Text("录音文件名里有这个名字或号码就会识别；「导入录音」不受影响。", fontSize = 12.sp, color = Ui.Sub,
                        lineHeight = 16.sp, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(input, { input = it }, singleLine = true, label = { Text("名字或电话号码") },
                            modifier = Modifier.weight(1f))
                        TextButton(onClick = {
                            if (input.isNotBlank()) { list = list + input.trim(); input = "" }
                        }) { Text("添加") }
                    }
                    (list + known).distinct().forEach { n ->
                        Row(Modifier.fillMaxWidth().clickable { list = if (n in list) list - n else list + n },
                            verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = n in list, onCheckedChange = { list = if (it) list + n else list - n })
                            androidx.compose.material3.Text(n, fontSize = 14.sp, color = Ui.Ink)
                        }
                    }
                }
            }
        },
        confirmButton = {
            DmButton("保存") {
                if (on && list.isEmpty()) { Toast.makeText(ctx, "先选或输入要识别的人", Toast.LENGTH_SHORT).show(); return@DmButton }
                Prefs.setOnly(ctx, on, list)
                AppLog.w("识别哪些电话：" + if (on) "只识别 ${list.size} 个人" else "全部")
                onDismiss()
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = Ui.Sub) } },
    )
}


/** 复制 / 分享：一通或选中的几通电话 */
@Composable
private fun ShareDialog(recs: List<CallRecord>, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val clip = LocalClipboardManager.current
    fun done(msg: String) { Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show(); onDismiss() }
    AlertDialog(
        onDismissRequest = onDismiss, shape = RoundedCornerShape(22.dp), containerColor = Ui.Card,
        title = { Text(if (recs.size == 1) "复制 / 分享" else "分享 ${recs.size} 通电话", fontWeight = FontWeight.Bold, color = Ui.Ink) },
        text = {
            Column {
                @Composable fun opt(title: String, sub: String, f: () -> Unit) {
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = f).padding(vertical = 10.dp, horizontal = 4.dp)) {
                        Text(title, fontSize = 15.sp, color = Ui.Ink)
                        Text(sub, fontSize = 12.sp, color = Ui.Sub, modifier = Modifier.padding(top = 2.dp))
                    }
                }
                if (recs.any { it.translated }) opt("只复制中文", "每句的中文（中文原话或中文译文）") {
                    clip.setText(AnnotatedString(recs.sortedBy { it.id }.joinToString("\n\n") { it.toChineseText() })); done("已复制中文")
                }
                opt("复制全部", "名字、时间、摘要、原文和译文") {
                    clip.setText(AnnotatedString(Share.textOf(recs))); done("已复制全部文字")
                }
                opt("分享文字", "发到 KakaoTalk、微信、短信、邮件") { onDismiss(); Share.shareText(ctx, recs) }
                opt("导出成 txt 文件", "可以发送，或选「保存到文件」存到手机里") { onDismiss(); runCatching { Share.shareFile(ctx, recs) } }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("取消", color = Ui.Sub) } },
    )
}

/** 备注 */
@Composable
private fun NoteDialog(r: CallRecord, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(r.note) }
    AlertDialog(
        onDismissRequest = onDismiss, shape = RoundedCornerShape(22.dp), containerColor = Ui.Card,
        title = { Text("备注", fontWeight = FontWeight.Bold, color = Ui.Ink) },
        text = {
            OutlinedTextField(text, { text = it }, minLines = 3, maxLines = 8,
                placeholder = { Text("例如：客户要的报价、下次回电时间") }, modifier = Modifier.fillMaxWidth())
        },
        confirmButton = { DmButton("保存") { RecordStore.update(r.copy(note = text.trim())); onDismiss() } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = Ui.Sub) } },
    )
}

/** 修改识别结果：改原文和译文 */
@Composable
private fun EditSegmentDialog(r: CallRecord, i: Int, onDismiss: () -> Unit) {
    val seg = r.segments[i]
    var text by remember { mutableStateOf(seg.text) }
    var trans by remember { mutableStateOf(seg.trans.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss, shape = RoundedCornerShape(22.dp), containerColor = Ui.Card,
        title = { Text("修改这句", fontWeight = FontWeight.Bold, color = Ui.Ink) },
        text = {
            Column {
                OutlinedTextField(text, { text = it }, label = { Text("原文") }, minLines = 2, modifier = Modifier.fillMaxWidth())
                if (r.translated) OutlinedTextField(trans, { trans = it },
                    label = { Text(if (seg.lang == "zh") "韩文译文" else "中文译文") }, minLines = 2,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            }
        },
        confirmButton = {
            DmButton("保存") {
                val segs = r.segments.toMutableList()
                segs[i] = seg.copy(text = text.trim(), trans = if (r.translated) trans.trim().ifEmpty { null } else seg.trans)
                RecordStore.update(r.copy(segments = segs)); onDismiss()
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消", color = Ui.Sub) } },
    )
}


/** 筛选小按钮（DM 风格）：选中是主色浅底 + 主色字 */
@Composable
private fun DmChip(text: String, on: Boolean, onClick: () -> Unit) {
    Text(text, fontSize = 12.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Normal,
        color = if (on) Ui.Primary else Ui.Sub, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(14.dp))
            .background(if (on) Ui.PrimarySoft else Ui.Card)
            .border(1.dp, if (on) Ui.Primary.copy(alpha = 0.35f) else Ui.Line, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick).padding(horizontal = 11.dp, vertical = 5.dp))
}
