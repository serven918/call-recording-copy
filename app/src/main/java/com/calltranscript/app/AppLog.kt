package com.calltranscript.app

import android.content.Context
import android.os.Build
import android.util.Base64
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 运行日志（照 DM 的 DmLog）：识别、更新、自动删除、通话结束这些事情记一行，出了问题在「关于」里点「上传日志」交给开发者。
 * 仓库是公开的，所以日志里不写联系人名字、电话号码、通话内容和密钥：录音只写通话时间。
 */
object AppLog {
    private const val MAX = 400_000L
    private var file: File? = null
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

    fun init(ctx: Context) { file = File(ctx.filesDir, "app.log") }

    /** 录音在日志里的写法：只写通话时间，不写名字 */
    fun rec(dateMs: Long) = "录音（" + SimpleDateFormat("MM-dd HH:mm", Locale.US).format(Date(dateMs)) + "）"

    @Synchronized
    fun w(msg: String) {
        val f = file ?: return
        runCatching {
            if (f.length() > MAX) {   // 太大时只留后一半
                val keep = f.readText().takeLast((MAX / 2).toInt())
                f.writeText(keep.substring(keep.indexOf('\n') + 1))
            }
            f.appendText(fmt.format(Date()) + "  " + msg.replace('\n', ' ') + "\n")
        }
        android.util.Log.i("AppLog", msg)
    }

    /** 日志全文：开头是手机和设置的概况（没有密钥） */
    fun text(ctx: Context): String {
        val sb = StringBuilder()
        sb.append("DM通话记录文案 v").append(Updater.currentName(ctx)).append(" (").append(Updater.currentCode(ctx)).append(")\n")
        sb.append("手机：").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
            .append("，Android ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
        sb.append("识别模式：").append(Prefs.mode(ctx)).append("，识别服务：").append(Engine.provider(ctx))
            .append("，已设置密钥：").append(if (Engine.hasKey(ctx)) "是" else "否").append('\n')
        sb.append("自动删除：").append(AutoClean.days(ctx)).append(" 天，测试版更新：").append(if (Updater.beta(ctx)) "开" else "关").append('\n')
        sb.append("忽略电池优化：").append(Brand.ignoringBatteryOptimizations(ctx)).append('\n')
        sb.append("通话记录：").append(RecordStore.records.value.size).append(" 条，等待重试：").append(Prefs.failed(ctx).size).append(" 条\n")
        sb.append("上传时间：").append(fmt.format(Date())).append("\n\n")
        sb.append(runCatching { file?.readText() }.getOrNull() ?: "（还没有日志）")
        return sb.toString()
    }

    // ---- 上传日志（传到 GitHub 仓库的 logs 分支，和 DM 一样要先设好密钥） ----
    private fun sp(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun token(ctx: Context): String = sp(ctx).getString("log_token", "") ?: ""
    fun setToken(ctx: Context, t: String) = sp(ctx).edit().putString("log_token", t.trim()).apply()

    /** 上传，成功返回文件在 GitHub 上的地址；失败抛出中文说明 */
    fun upload(ctx: Context): String {
        val tk = token(ctx)
        if (tk.isBlank()) throw IllegalStateException("还没有设置上传日志的密钥")
        val name = "logs/" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + "-" +
            (Build.MODEL ?: "phone").replace(Regex("[^A-Za-z0-9_-]"), "") + "-v" + Updater.currentName(ctx) + ".txt"
        val body = JSONObject()
            .put("message", "上传日志 $name")
            .put("branch", "logs")
            .put("content", Base64.encodeToString(text(ctx).toByteArray(), Base64.NO_WRAP))
        val c = URL("https://api.github.com/repos/serven918/call-recording-copy/contents/$name").openConnection() as HttpURLConnection
        c.requestMethod = "PUT"
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.doOutput = true
        c.setRequestProperty("Authorization", "Bearer $tk")
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        val code = c.responseCode
        if (code !in 200..299) {
            w("上传日志失败：HTTP $code")
            throw java.io.IOException(when (code) {
                401 -> "密钥不对或已经过期，请重新设置密钥"
                403, 404 -> "这个密钥没有写入仓库的权限（建密钥时要选 call-recording-copy 仓库，Contents 选 Read and write）"
                else -> "GitHub 返回错误 $code，请稍后再试"
            })
        }
        w("上传日志：$name")
        return "https://github.com/serven918/call-recording-copy/blob/logs/$name"
    }
}
