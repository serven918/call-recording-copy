package com.calltranscript.app

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 在「三星通话录音」文件夹里找新录音，用 Gemini 在线识别 + 翻译成中文。
 * 没有网络时录音排队，联网后由 WorkManager 自动继续处理。
 * 三星：Recordings/Call   小米：MIUI/sound_recorder/call_rec   华为/荣耀：Sounds/CallRecord
 * OPPO/一加/真我：Recordings/Call、Music/Recordings/Call Recordings   vivo：Recordings/Record/Call   魅族：Recorder/call
 */
object Scanner {
    private const val TAG = "Scanner"

    sealed interface Status {
        data object Idle : Status
        data class Working(val title: String, val stage: String) : Status
    }

    private val _status = MutableStateFlow<Status>(Status.Idle)
    val status: StateFlow<Status> = _status

    /** 最近一次失败的原因（显示在主界面），成功后清空 */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError

    private val lock = Any()

    /** path = 文件在手机里的完整路径（用于后台直接删除，可能为空） */
    data class Recording(val uri: Uri, val key: String, val title: String, val dateMs: Long, val path: String? = null)

    fun isOnline(ctx: Context): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    /** 找出所有通话录音（新的在前） */
    fun findCallRecordings(ctx: Context): List<Recording> {
        val coll = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        val pathCol = if (Build.VERSION.SDK_INT >= 29) MediaStore.MediaColumns.RELATIVE_PATH
                      else MediaStore.MediaColumns.DATA
        val proj = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_ADDED, pathCol, MediaStore.MediaColumns.DATA
        )
        val out = ArrayList<Recording>()
        try {
            ctx.contentResolver.query(
                // 各品牌通话录音文件夹的共同点：路径里带 call（Call/、call_rec/、CallRecord/、
                // Call Recordings/、Record/Call/、Recorder/call/）或「通话」
                coll, proj, "($pathCol LIKE ? OR $pathCol LIKE ?)", arrayOf("%call%", "%通话%"),
                "${MediaStore.MediaColumns.DATE_ADDED} DESC"
            )?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getLong(0)
                    val name = c.getString(1) ?: "通话录音"
                    out += Recording(
                        ContentUris.withAppendedId(coll, id), "media:$id",
                        name.substringBeforeLast('.'), c.getLong(2) * 1000, c.getString(4)
                    )
                }
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "no permission", e)
        }
        return out
    }

    /** 开关打开之后产生、还没识别的录音 */
    fun pending(ctx: Context): List<Recording> {
        val since = Prefs.since(ctx)
        val done = Prefs.processed(ctx) + Prefs.failed(ctx)
        return findCallRecordings(ctx).filter { it.dateMs >= since && it.key !in done }
            .sortedBy { it.dateMs }
    }

    /**
     * 自动模式：处理所有待识别的录音。
     * 返回 true = 因为没有网络还有录音没处理，等联网后再运行。
     */
    fun processNew(ctx: Context, isCancelled: () -> Boolean = { false }): Boolean {
        if (!Prefs.isEnabled(ctx) || !Engine.hasKey(ctx)) return false
        val failed = Prefs.failed(ctx)
        var needRetry = false
        for (r in pending(ctx).filter { it.key !in failed }) {
            if (isCancelled()) return true
            if (!process(ctx, r, notify = true)) needRetry = true
        }
        return needRetry
    }

    /** 手动导入任意录音文件 */
    fun processPicked(ctx: Context, uri: Uri) {
        var name = "导入的录音"
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { if (it.moveToFirst()) name = it.getString(0)?.substringBeforeLast('.') ?: name }
        process(ctx, Recording(uri, "pick:$uri", name, System.currentTimeMillis()), notify = false)
    }

    const val MAX_RETRY = 10
    private val RETRY_WAIT_SEC = intArrayOf(5, 10, 15, 20, 30, 30, 45, 60, 60, 60)

    /** 识别失败时自动重新识别，最多 MAX_RETRY 次；没网或不可重试的错误立即停止 */
    private fun <T> withRetries(ctx: Context, title: String, block: () -> T): T {
        var retry = 0
        while (true) {
            try {
                return block()
            } catch (e: Exception) {
                val retryable = e !is Gemini.ApiException || e.retryable
                if (!retryable || retry >= MAX_RETRY || !isOnline(ctx)) throw e
                val wait = RETRY_WAIT_SEC[retry]
                retry++
                Log.w(TAG, "retry $retry/$MAX_RETRY after ${wait}s", e)
                _lastError.value = "「$title」识别失败：${friendly(e)}"
                for (sec in wait downTo 1) {
                    _status.value = Status.Working(title, "识别失败，${sec} 秒后第 $retry/$MAX_RETRY 次重新识别")
                    Thread.sleep(1000)
                }
            }
        }
    }

    /** 识别并保存。返回 false = 因为没有网络没处理，联网后再试 */
    private fun process(ctx: Context, r: Recording, notify: Boolean): Boolean {
        synchronized(lock) {
            if (r.key.startsWith("media:") && r.key in Prefs.processed(ctx)) return true
            if (!isOnline(ctx)) {
                _lastError.value = "没有网络，请检查网络，联网后会自动识别"
                return false
            }
            try {
                val translate = Prefs.translate(ctx) && Engine.canTranslate(ctx)
                val segs = withRetries(ctx, r.title) { recognize(ctx, r.uri, r.title, translate) }
                RecordStore.save(CallRecord(r.dateMs, r.title, durationOf(ctx, r.uri), segs,
                    src = r.uri.toString(), engine = "online", translated = translate))
                Prefs.markProcessed(ctx, r.key)
                _lastError.value = null
                if (notify) notifyDone(ctx, r.title, segs.size)
                return true
            } catch (e: Exception) {
                Log.e(TAG, "recognize failed: ${r.title}", e)
                if (!isOnline(ctx)) {
                    _lastError.value = "「${r.title}」识别失败：连不上 Google 服务器，请检查网络，联网后会自动识别"
                    return false
                }
                val retryable = e !is Gemini.ApiException || e.retryable
                _lastError.value = "「${r.title}」识别失败：${friendly(e)}" +
                    if (retryable) "（已自动重试 $MAX_RETRY 次）" else ""
                if (r.key.startsWith("media:")) Prefs.markFailed(ctx, r.key)
                return true
            } finally {
                _status.value = Status.Idle
            }
        }
    }

    private fun recognize(ctx: Context, uri: Uri, title: String, translate: Boolean): List<Segment> {
        _status.value = Status.Working(title, "准备中")
        return Engine.transcribe(ctx, uri, translate, durationOf(ctx, uri)) { stage ->
            _status.value = Status.Working(title, stage)
        }
    }

    /**
     * 用当前模式重新识别一条已有记录（旧版离线识别的记录用这个变准）。
     * 旧记录没有保存录音地址时，按文件名在通话录音里查找。
     */
    fun rerun(ctx: Context, rec: CallRecord) {
        synchronized(lock) {
            try {
                if (!isOnline(ctx)) throw IllegalStateException("没有网络，请联网后再试")
                val uri = audioUri(ctx, rec)
                    ?: throw IllegalStateException("找不到原始录音文件，可能已被删除")
                val translate = Prefs.mode(ctx) != Prefs.MODE_RECOGNIZE && Engine.canTranslate(ctx)
                val segs = withRetries(ctx, rec.title) { recognize(ctx, uri, rec.title, translate) }
                RecordStore.update(rec.copy(segments = segs, src = uri.toString(), engine = "online",
                    translated = translate))
                _lastError.value = null
            } catch (e: Exception) {
                Log.e(TAG, "rerun failed", e)
                _lastError.value = "「${rec.title}」重新识别失败：${friendly(e)}"
            } finally {
                _status.value = Status.Idle
            }
        }
    }

    /** 找到某条记录对应的录音文件（旧记录没保存地址时按文件名查找）；录音已删除返回 null */
    fun audioUri(ctx: Context, rec: CallRecord): Uri? {
        if (rec.audioDeleted) return null
        rec.src?.let { return Uri.parse(it) }
        return findCallRecordings(ctx).firstOrNull { it.title == rec.title }?.uri
    }

    /** 把各种错误转成中文提示 */
    private fun friendly(e: Exception): String = when (e) {
        is Gemini.ApiException -> e.message ?: "在线服务出错"
        is java.net.UnknownHostException -> "连不上 Google 服务器，请检查网络"
        is java.net.SocketTimeoutException -> "连接 Google 服务器超时，请检查网络"
        is java.net.ConnectException, is java.net.NoRouteToHostException ->
            "连不上 Google 服务器，请检查网络"
        is javax.net.ssl.SSLException -> "网络连接不安全或被中断，请检查网络（关闭 VPN / 广告拦截再试）"
        is java.io.IOException -> "网络连接中断，请检查网络"
        is IllegalStateException -> e.message ?: "处理失败"
        else -> "处理失败（${e.javaClass.simpleName}）"
    }

    /** 主界面「立即重试」：清除错误提示和失败标记，让失败的录音重新排队 */
    fun clearError(ctx: Context) {
        _lastError.value = null
        Prefs.clearFailed(ctx)
    }

    private fun durationOf(ctx: Context, uri: Uri): Long = try {
        val m = MediaMetadataRetriever()
        m.setDataSource(ctx, uri)
        val d = m.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        m.release(); d
    } catch (_: Exception) { 0L }

    private fun notifyDone(ctx: Context, title: String, count: Int) {
        val n = Notifs.builder(ctx, App.CHANNEL_DONE)
            .setContentTitle("通话已识别完成")
            .setContentText(if (count > 0) "$title · 共 $count 句" else "$title · 没有识别到内容")
            .setAutoCancel(true)
            .build()
        try {
            ctx.getSystemService(NotificationManager::class.java).notify(title.hashCode(), n)
        } catch (_: SecurityException) { }
    }
}
