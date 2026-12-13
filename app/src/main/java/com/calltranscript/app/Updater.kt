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
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * 检查更新：读取 GitHub 仓库里的 version.json，发现新版本时下载 APK 并调起系统安装。
 * GitHub 连不上（例如中国大陆网络）时，自动改用 jsDelivr 加速地址。
 */
object Updater {
    private const val REPO = "serven918/call-recording-copy"
    private val BASES = listOf(
        "https://raw.githubusercontent.com/$REPO/main/",
        "https://cdn.jsdelivr.net/gh/$REPO@main/",
    )
    const val PAGE = "https://github.com/$REPO"

    data class Info(val versionCode: Int, val versionName: String, val apk: String, val notes: List<String>)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data class UpToDate(val versionName: String) : State
        data class Available(val info: Info) : State
        data class Downloading(val info: Info, val percent: Int) : State
        data class Ready(val info: Info, val file: File) : State
        data class Failed(val msg: String) : State
    }

    private val _state = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = _state

    private fun sp(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun currentCode(ctx: Context): Long = runCatching {
        val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else @Suppress("DEPRECATION") pi.versionCode.toLong()
    }.getOrDefault(0)

    private fun currentName(ctx: Context) =
        runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""

    /** 打开 App 时调用：每天最多自动检查一次，只在发现新版本时改变状态 */
    fun autoCheck(ctx: Context) {
        val last = sp(ctx).getLong("update_checked", 0)
        if (System.currentTimeMillis() - last < 24 * 3600_000L) return
        if (!Scanner.isOnline(ctx)) return
        check(ctx, silent = true)
    }

    /** 检查是否有新版本（后台线程） */
    fun check(ctx: Context, silent: Boolean = false) {
        val s = _state.value
        if (s is State.Checking || s is State.Downloading) return
        if (!silent) _state.value = State.Checking
        thread(name = "update-check") {
            try {
                val json = JSONObject(fetchText("version.json"))
                val notesArr = json.optJSONArray("notes")
                val info = Info(
                    json.getInt("versionCode"), json.getString("versionName"), json.getString("apk"),
                    (0 until (notesArr?.length() ?: 0)).map { notesArr!!.getString(it) }
                )
                sp(ctx).edit().putLong("update_checked", System.currentTimeMillis()).apply()
                _state.value = if (info.versionCode > currentCode(ctx)) State.Available(info)
                    else if (silent) State.Idle else State.UpToDate(currentName(ctx))
            } catch (e: Exception) {
                Log.w("Updater", "check failed", e)
                if (!silent) _state.value = State.Failed(
                    if (!Scanner.isOnline(ctx)) "没有网络，请联网后再检查" else "检查更新失败，请稍后再试")
            }
        }
    }

    /** 下载新版本 APK 到 App 缓存，完成后自动调起安装 */
    fun download(ctx: Context, info: Info) {
        if (_state.value is State.Downloading) return
        _state.value = State.Downloading(info, 0)
        thread(name = "update-download") {
            val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val file = File(dir, "CallTranscript-v${info.versionName}.apk")
            var lastErr: Exception? = null
            for (base in BASES) {
                try {
                    val c = open(base + info.apk)
                    val total = c.contentLengthLong.takeIf { it > 0 } ?: 8_000_000L
                    c.inputStream.use { input ->
                        file.outputStream().use { out ->
                            val buf = ByteArray(64 * 1024)
                            var read = 0L
                            var lastPct = -1
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                read += n
                                val pct = (read * 100 / total).toInt().coerceAtMost(100)
                                if (pct != lastPct) { lastPct = pct; _state.value = State.Downloading(info, pct) }
                            }
                        }
                    }
                    // 校验：下载的文件必须是本 App、且版本号正确
                    val pi = ctx.packageManager.getPackageArchiveInfo(file.path, 0)
                    val code = if (pi == null) -1L else if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode
                        else @Suppress("DEPRECATION") pi.versionCode.toLong()
                    if (pi?.packageName != ctx.packageName || code < info.versionCode)
                        throw IllegalStateException("下载的安装包不完整")
                    _state.value = State.Ready(info, file)
                    install(ctx, file)
                    return@thread
                } catch (e: Exception) {
                    Log.w("Updater", "download from $base failed", e)
                    lastErr = e
                }
            }
            file.delete()
            _state.value = State.Failed("下载失败：" + if (!Scanner.isOnline(ctx)) "没有网络" else
                (lastErr?.message?.takeIf { it.contains("不完整") } ?: "连不上下载服务器，请稍后再试"))
        }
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

    private fun open(url: String): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 30_000
        c.setRequestProperty("Cache-Control", "no-cache")
        c.instanceFollowRedirects = true
        if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
        return c
    }

    private fun fetchText(path: String): String {
        var lastErr: Exception? = null
        for (base in BASES) {
            try {
                return open(base + path + "?t=" + System.currentTimeMillis() / 60_000)
                    .inputStream.bufferedReader().use { it.readText() }
            } catch (e: Exception) { lastErr = e }
        }
        throw lastErr ?: java.io.IOException("unreachable")
    }
}
