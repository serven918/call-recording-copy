package com.calltranscript.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.FileProvider
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * 检查更新（和 DM 套装的 UpdateGate 一样）：
 *  - 打开 App 时检查；App 一直开着时，每次回到界面距上次检查超过 10 分钟就再查一次
 *  - 有新版本就弹出不能关闭的更新窗口，列出比当前版本新的每个版本的更新内容，必须更新
 *  - 点「立即更新」先再确认一次最新版本，再下载（显示百分比、大小、速度），下载完自动打开安装界面
 *  - 后台任务也会检查，发现新版本先在后台下载好，打开 App 时直接点「安装」
 *  - 网络不通、GitHub 读不到时不拦，照常使用
 * 版本信息在 GitHub 仓库根目录的 version.json；GitHub 连不上时改用 jsDelivr 加速地址。
 */
object Updater {
    private const val REPO = "serven918/call-recording-copy"
    /** 接收测试版更新（照 DM：只给开发者自己测试用）：打开后读 GitHub 的 beta 分支 */
    fun beta(ctx: Context) = sp(ctx).getBoolean("beta", false)
    fun setBeta(ctx: Context, on: Boolean) {
        sp(ctx).edit().putBoolean("beta", on).putLong("update_checked", 0).apply()
        AppLog.w("接收测试版更新：" + if (on) "打开" else "关闭")
        val s = _state.value
        if (s !is State.Downloading) _state.value = State.Idle
        lastCheck = 0
    }
    /** 测试版开关平时藏着：在「关于」里连点版本号 7 下才出现；打开过就一直显示 */
    fun betaVisible(ctx: Context) = sp(ctx).getBoolean("beta", false) || sp(ctx).getBoolean("betaShown", false)
    fun showBeta(ctx: Context) = sp(ctx).edit().putBoolean("betaShown", true).apply()

    private fun branch(ctx: Context) = if (beta(ctx)) "beta" else "main"
    private fun bases(ctx: Context) = listOf(
        "https://raw.githubusercontent.com/$REPO/${branch(ctx)}/",
        "https://cdn.jsdelivr.net/gh/$REPO@${branch(ctx)}/",
    )
    const val PAGE = "https://github.com/$REPO"
    const val APK_PAGE = "https://github.com/$REPO/tree/main/apk"
    fun apkPage(ctx: Context) = "https://github.com/$REPO/tree/${branch(ctx)}/apk"

    /** changelog：比当前版本新的每个版本（新的在前） */
    data class Info(val versionCode: Int, val versionName: String, val apk: String,
                    val notes: List<String>, val changelog: List<Changelog.Entry>)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class UpToDate(val versionName: String) : State
        data class Available(val info: Info) : State
        data class Downloading(val info: Info, val done: Long, val total: Long, val speed: Long) : State {
            val percent get() = if (total > 0) (done * 100 / total).toInt() else 0
        }
        /** auto = 后台自动下载好的（打开 App 时直接提示安装） */
        data class Ready(val info: Info, val file: File, val auto: Boolean = false) : State
        data class DownloadFailed(val info: Info, val msg: String) : State
        data class Failed(val msg: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state
    @Volatile private var lastCheck = 0L

    private fun sp(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun currentCode(ctx: Context): Long = runCatching {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    }.getOrDefault(0)

    fun currentName(ctx: Context) =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""

    /** 回到界面时调用：距上次检查超过 10 分钟就再查一次（和 DM 一样） */
    /**
     * 打开软件自动更新（用户 12-23 要求）：有新版本就马上开始下载，下载完自动打开安装界面；
     * 后台已经下载好的，打开软件时直接打开安装界面。安卓规定安装要用户点一下「安装」，不能完全静默。
     */
    fun checkOnOpen(ctx: Context) {
        restore(ctx)
        val now = System.currentTimeMillis()
        when (val st = _state.value) {
            is State.Ready -> {
                // 用户在安装界面点了取消：2 分钟内不再弹，免得一直弹
                if (now - lastAutoInstall > 2 * 60_000L) { lastAutoInstall = now; AppLog.w("打开软件：自动安装 v${st.info.versionName}"); install(ctx, st.file) }
                return
            }
            is State.Available -> { AppLog.w("打开软件：自动下载 v${st.info.versionName}"); download(ctx, st.info); return }
            is State.Checking, is State.Downloading -> return
            else -> {}
        }
        if (now - lastCheck < 10 * 60_000L) return
        lastCheck = now
        check(ctx, silent = true, autoDownload = true, openInstaller = true)
    }
    @Volatile private var lastAutoInstall = 0L

    /** 后台任务调用：最多每 6 小时查一次，有新版本就先在后台下载好 */
    fun backgroundCheck(ctx: Context) {
        restore(ctx)
        val st = _state.value
        if (st is State.Ready || st is State.Downloading) return
        if (st is State.Available) { download(ctx, st.info, auto = true); return }
        val last = sp(ctx).getLong("update_checked", 0)
        if (System.currentTimeMillis() - last < 6 * 3600_000L) return
        if (!Scanner.isOnline(ctx)) return
        check(ctx, silent = true, autoDownload = true)
    }

    /** 以前已经下载好的新版本（App 重启后恢复「待安装」） */
    private fun restore(ctx: Context) {
        if (_state.value !is State.Idle) return
        val path = sp(ctx).getString("update_file", null) ?: return
        val f = File(path)
        val info = runCatching { parseInfo(JSONObject(sp(ctx).getString("update_info", "{}")!!), ctx) }.getOrNull()
        if (!f.exists() || info == null || info.versionCode <= currentCode(ctx)) {
            sp(ctx).edit().remove("update_file").remove("update_info").apply()
            if (f.exists() && (info == null || info.versionCode <= currentCode(ctx))) f.delete()
            return
        }
        _state.value = State.Ready(info, f, auto = true)
    }

    /** 检查是否有新版本（后台线程） */
    fun check(ctx: Context, silent: Boolean = false, autoDownload: Boolean = false, openInstaller: Boolean = false) {
        val s = _state.value
        if (s is State.Checking || s is State.Downloading) return
        if (!silent) _state.value = State.Checking
        thread(name = "update-check") {
            try {
                val info = parseInfo(JSONObject(fetchText(ctx, "version.json")), ctx)
                sp(ctx).edit().putLong("update_checked", System.currentTimeMillis()).apply()
                val cur = _state.value
                when {
                    info.versionCode <= currentCode(ctx) -> {
                        if (!silent) AppLog.w("检查更新：已是最新 v${currentName(ctx)}")
                        _state.value = if (silent) State.Idle else State.UpToDate(currentName(ctx))
                    }
                    // 已经下载好同一个版本：保持「可以安装」
                    cur is State.Ready && cur.info.versionCode >= info.versionCode -> {}
                    else -> {
                        if (_state.value !is State.Available) AppLog.w("检查更新：发现新版本 v${info.versionName}" + if (beta(ctx)) "（测试版）" else "")
                        _state.value = State.Available(info)
                        if (autoDownload) download(ctx, info, auto = !openInstaller)
                    }
                }
            } catch (e: Exception) {
                Log.w("Updater", "check failed", e)
                AppLog.w("检查更新失败：${e.javaClass.simpleName} ${e.message}")
                // 检查不到就不拦，照常使用
                if (!silent) _state.value = State.Failed(
                    if (!Scanner.isOnline(ctx)) "没有网络，请联网后再检查" else "检查更新失败，请稍后再试")
                else if (_state.value is State.Checking) _state.value = State.Idle
            }
        }
    }

    /**
     * 下载新版本安装包。用户点「立即更新」时：先再确认一次最新版本（中间又发布了新版本就下最新的），
     * 下载完自动打开安装界面；后台自动下载（auto）时：下载好发通知。
     */
    fun download(ctx: Context, info0: Info, auto: Boolean = false) {
        if (_state.value is State.Downloading) return
        _state.value = State.Downloading(info0, 0, 0, 0)
        thread(name = "update-download") {
            var info = info0
            if (!auto) runCatching {
                val latest = parseInfo(JSONObject(fetchText(ctx, "version.json")), ctx)
                if (latest.versionCode > info.versionCode) info = latest
            }
            val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val file = File(dir, "CallTranscript-v${info.versionName}.apk")
            var lastErr: Exception? = null
            for (base in bases(ctx)) {
                try {
                    val c = open(base + info.apk)
                    val total = c.contentLengthLong
                    var done = 0L
                    var t0 = System.currentTimeMillis(); var b0 = 0L; var speed = 0L
                    c.inputStream.use { input ->
                        file.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var lastUi = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                done += n
                                val now = System.currentTimeMillis()
                                if (now - t0 >= 1000) { speed = (done - b0) * 1000 / (now - t0); t0 = now; b0 = done }
                                if (now - lastUi >= 300) { lastUi = now; _state.value = State.Downloading(info, done, total, speed) }
                            }
                        }
                    }
                    if (total > 0 && done < total) throw java.io.IOException("下载不完整")
                    // 校验：必须是本 App、版本号正确
                    val pi = ctx.packageManager.getPackageArchiveInfo(file.path, 0)
                    val code = if (pi == null) -1L else if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode
                        else @Suppress("DEPRECATION") pi.versionCode.toLong()
                    if (pi?.packageName != ctx.packageName || code < info.versionCode)
                        throw IllegalStateException("下载的安装包不完整")
                    sp(ctx).edit().putString("update_file", file.path)
                        .putString("update_info", infoJson(info).toString()).apply()
                    _state.value = State.Ready(info, file, auto)
                    if (auto) notifyReady(ctx, info) else { lastAutoInstall = System.currentTimeMillis(); runCatching { install(ctx, file) } }
                    return@thread
                } catch (e: Exception) {
                    Log.w("Updater", "download from $base failed", e)
                    lastErr = e
                }
            }
            file.delete()
            AppLog.w("下载 v${info.versionName} 失败：${lastErr?.javaClass?.simpleName} ${lastErr?.message}")
            if (auto) { _state.value = State.Available(info); return@thread }   // 后台下载失败：打开 App 时再说
            _state.value = State.DownloadFailed(info, if (!Scanner.isOnline(ctx)) "没有网络" else
                (lastErr?.message?.takeIf { it.contains("不完整") } ?: "连不上下载服务器"))
        }
    }

    /** 新版本下载好了：发通知，点通知打开 App 安装 */
    private fun notifyReady(ctx: Context, info: Info) {
        if (!Notifs.on(ctx, Notifs.UPDATE)) return
        val n = Notifs.builder(ctx, App.CHANNEL_DONE)
            .setContentTitle("新版本 v${info.versionName} 已下载好")
            .setContentText("点这里打开 App 安装更新")
            .setAutoCancel(true)
            .build()
        runCatching { ctx.getSystemService(android.app.NotificationManager::class.java).notify(20, n) }
    }

    /** 调起系统安装界面（第一次需要允许「安装未知应用」） */
    fun install(ctx: Context, file: File) {
        if (Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
            ctx.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
        ctx.startActivity(Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun reset() { _state.value = State.Idle }

    // ---------------- 内部 ----------------

    /** 版本号比较：3.10 > 3.9 */
    fun cmp(a: String, b: String): Int {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d
        }
        return 0
    }

    private fun parseInfo(json: JSONObject, ctx: Context): Info {
        val notesArr = json.optJSONArray("notes") ?: JSONArray()
        val notes = (0 until notesArr.length()).map { notesArr.getString(it) }
        val name = json.getString("versionName")
        val cur = currentName(ctx)
        val logArr = json.optJSONArray("changelog")
        val log = if (logArr != null) (0 until logArr.length()).map { i ->
            val o = logArr.getJSONObject(i)
            val items = o.optJSONArray("items") ?: JSONArray()
            Changelog.Entry(o.getString("version"), o.optString("date"), (0 until items.length()).map { items.getString(it) })
        }.filter { cmp(it.version, cur) > 0 } else emptyList()
        return Info(json.getInt("versionCode"), name, json.getString("apk"), notes,
            log.ifEmpty { listOf(Changelog.Entry(name, json.optString("date"), notes)) })
    }

    private fun infoJson(i: Info) = JSONObject().put("versionCode", i.versionCode).put("versionName", i.versionName)
        .put("apk", i.apk).put("notes", JSONArray(i.notes))
        .put("changelog", JSONArray(i.changelog.map { e ->
            JSONObject().put("version", e.version).put("date", e.date).put("items", JSONArray(e.items))
        }))

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 30_000
        c.setRequestProperty("Cache-Control", "no-cache")
        c.instanceFollowRedirects = true
        if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
        return c
    }

    private fun fetchText(ctx: Context, path: String): String {
        var lastErr: Exception? = null
        for (base in bases(ctx)) {
            try {
                return open(base + path + "?t=" + System.currentTimeMillis() / 60_000)
                    .inputStream.bufferedReader().use { it.readText() }
            } catch (e: Exception) { lastErr = e }
        }
        throw lastErr ?: java.io.IOException("unreachable")
    }
}

/** 字节数显示：3.1 MB */
fun fmtBytes(b: Long): String = when {
    b >= 1L shl 20 -> "%.1f MB".format(b / 1048576.0)
    b >= 1L shl 10 -> "%.0f KB".format(b / 1024.0)
    else -> "$b B"
}
