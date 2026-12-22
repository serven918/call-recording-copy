package com.calltranscript.app

import android.app.RecoverableSecurityException
import android.content.Context
import android.content.IntentSender
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** 播放通话录音（同一时间只播放一条） */
object AudioPlayer {
    /** stopAtMs >= 0：只播放一句，播到这个时间自动停 */
    data class State(val recordId: Long = -1, val playing: Boolean = false,
                     val positionMs: Int = 0, val durationMs: Int = 0,
                     val segStartMs: Int = -1, val stopAtMs: Int = -1)

    private var player: MediaPlayer? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())

    /** 只播一句时，每 50 毫秒检查一次是否播到这句结尾 */
    private val stopChecker = object : Runnable {
        override fun run() {
            val p = player ?: return
            val st = _state.value
            if (st.stopAtMs < 0 || !p.isPlaying) return
            if (p.currentPosition >= st.stopAtMs) {
                p.pause()
                _state.value = st.copy(playing = false, positionMs = p.currentPosition, stopAtMs = -1, segStartMs = -1)
            } else {
                handler.postDelayed(this, 50)
            }
        }
    }

    /** 只播放一句：从 startMs 播到 endMs 自动停止 */
    fun playSegment(ctx: Context, rec: CallRecord, startMs: Int, endMs: Int): Boolean {
        if (!play(ctx, rec, startMs)) return false
        _state.value = _state.value.copy(segStartMs = startMs, stopAtMs = endMs)
        handler.removeCallbacks(stopChecker)
        handler.post(stopChecker)
        return true
    }
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** 播放某条记录的录音；startMs >= 0 时从指定时间开始（点句子跳到那一句） */
    fun play(ctx: Context, rec: CallRecord, startMs: Int = -1): Boolean {
        handler.removeCallbacks(stopChecker)
        val cur = _state.value
        if (cur.recordId == rec.id && player != null) {
            if (startMs >= 0) player!!.seekTo(startMs)
            player!!.start()
            _state.value = cur.copy(playing = true, stopAtMs = -1, segStartMs = -1)
            return true
        }
        stop()
        val uri = Scanner.audioUri(ctx, rec) ?: return false
        return try {
            val mp = MediaPlayer()
            mp.setDataSource(ctx, uri)
            mp.prepare()
            mp.setOnCompletionListener {
                _state.value = _state.value.copy(playing = false, positionMs = 0)
                it.seekTo(0)
            }
            if (startMs > 0) mp.seekTo(startMs)
            mp.start()
            player = mp
            _state.value = State(rec.id, true, mp.currentPosition, mp.duration)
            true
        } catch (e: Exception) {
            Log.w("AudioPlayer", "play failed", e)
            stop()
            false
        }
    }

    fun pause() {
        handler.removeCallbacks(stopChecker)
        player?.takeIf { it.isPlaying }?.pause()
        _state.value = _state.value.copy(playing = false, stopAtMs = -1, segStartMs = -1)
    }

    fun seekTo(ms: Int) {
        player?.seekTo(ms)
        _state.value = _state.value.copy(positionMs = ms)
    }

    /** 界面每 0.2 秒调用一次，刷新进度 */
    fun tick() {
        val p = player ?: return
        runCatching { _state.value = _state.value.copy(positionMs = p.currentPosition, playing = p.isPlaying) }
    }

    fun stop() {
        handler.removeCallbacks(stopChecker)
        player?.runCatching { stop(); release() }
        player = null
        _state.value = State()
    }
}

/** 删除手机里的录音文件 */
object AudioFiles {
    private fun isMedia(uri: Uri) = uri.authority == MediaStore.AUTHORITY

    /**
     * 安卓 11+ 删除别的 App（电话 App）生成的录音，需要用户在系统对话框里确认。
     * 返回需要弹出的系统确认对话框；返回 null 表示已经直接删完（或没有可删的）。
     * deletedDirect 收集已经直接删掉的 uri。
     */
    fun prepareDelete(ctx: Context, uris: List<Uri>, deletedDirect: MutableList<Uri>): IntentSender? {
        val media = uris.filter { isMedia(it) }
        val docs = uris.filterNot { isMedia(it) }
        for (u in docs) {
            val ok = runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, u) }.getOrDefault(false) ||
                runCatching { ctx.contentResolver.delete(u, null, null) > 0 }.getOrDefault(false)
            if (ok) deletedDirect += u
        }
        if (media.isEmpty()) return null
        // 有「所有文件访问权限」时直接删除，不用弹系统确认框
        if (AutoClean.canDeleteSilently()) {
            val left = media.filterNot { u ->
                val path = runCatching {
                    ctx.contentResolver.query(u, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)
                        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
                }.getOrNull()
                val f = path?.let { java.io.File(it) }
                val ok = (f != null && f.exists() && f.delete()) ||
                    runCatching { ctx.contentResolver.delete(u, null, null) > 0 }.getOrDefault(false)
                if (ok) {
                    runCatching { ctx.contentResolver.delete(u, null, null) }
                    path?.let { android.media.MediaScannerConnection.scanFile(ctx, arrayOf(it), null, null) }
                    deletedDirect += u
                }
                ok
            }
            if (left.isEmpty()) return null
            if (Build.VERSION.SDK_INT >= 30) return MediaStore.createDeleteRequest(ctx.contentResolver, left).intentSender
            return null
        }
        if (Build.VERSION.SDK_INT >= 30) {
            return MediaStore.createDeleteRequest(ctx.contentResolver, media).intentSender
        }
        for (u in media) {
            try {
                if (ctx.contentResolver.delete(u, null, null) > 0) deletedDirect += u
            } catch (e: SecurityException) {
                // 安卓 10：需要用户确认（一次确认一个文件）
                if (Build.VERSION.SDK_INT == 29 && e is RecoverableSecurityException) {
                    return e.userAction.actionIntent.intentSender
                }
            }
        }
        return null
    }
}
