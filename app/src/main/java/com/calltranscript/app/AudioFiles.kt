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
    data class State(val recordId: Long = -1, val playing: Boolean = false,
                     val positionMs: Int = 0, val durationMs: Int = 0)

    private var player: MediaPlayer? = null
    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    /** 播放某条记录的录音；startMs >= 0 时从指定时间开始（点句子跳到那一句） */
    fun play(ctx: Context, rec: CallRecord, startMs: Int = -1): Boolean {
        val cur = _state.value
        if (cur.recordId == rec.id && player != null) {
            if (startMs >= 0) player!!.seekTo(startMs)
            player!!.start()
            _state.value = cur.copy(playing = true)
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
        player?.takeIf { it.isPlaying }?.pause()
        _state.value = _state.value.copy(playing = false)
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
