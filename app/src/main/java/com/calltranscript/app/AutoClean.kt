package com.calltranscript.app

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

/**
 * 自动删除：超过 N 天的文字记录，以及手机里超过 N 天的通话录音文件。
 *  - 有「所有文件访问权限」时，录音在后台直接删除；
 *  - 没有时（安卓 11+ 的系统限制），录音排队，打开 App 时弹出系统确认框一次性删除。
 */
object AutoClean {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** 0 = 关闭 */
    fun days(ctx: Context) = sp(ctx).getInt("auto_delete_days", 0)
    fun includeAudio(ctx: Context) = sp(ctx).getBoolean("auto_delete_audio", true)
    fun set(ctx: Context, days: Int, audio: Boolean) =
        sp(ctx).edit().putInt("auto_delete_days", days).putBoolean("auto_delete_audio", audio).apply()

    /** 是否能在后台直接删除录音（所有文件访问权限 / 旧版安卓） */
    fun canDeleteSilently(): Boolean = runCatching {
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager() else true
    }.getOrDefault(false)

    /** 等待用户确认删除的过期录音（没有所有文件访问权限时） */
    private val _pending = MutableStateFlow<List<Scanner.Recording>>(emptyList())
    val pending: StateFlow<List<Scanner.Recording>> = _pending

    private fun cutoff(days: Int) = System.currentTimeMillis() - days * 86_400_000L

    data class Preview(val records: Int, val audios: Int)

    /** 预览：按这个设置会删除多少条记录、多少个录音 */
    fun preview(ctx: Context, days: Int, audio: Boolean): Preview {
        if (days <= 0) return Preview(0, 0)
        val c = cutoff(days)
        val recs = RecordStore.records.value.count { it.id < c }
        val auds = if (audio) Scanner.findCallRecordings(ctx).count { it.dateMs < c } else 0
        return Preview(recs, auds)
    }

    /** 执行清理（后台任务、打开 App 时调用）。返回 删除的记录数 to 删除的录音数 */
    @Synchronized
    fun run(ctx: Context): Pair<Int, Int> {
        val days = days(ctx)
        if (days <= 0) { _pending.value = emptyList(); return 0 to 0 }
        val c = cutoff(days)

        val oldRecs = RecordStore.records.value.filter { it.id < c }
        if (oldRecs.isNotEmpty()) RecordStore.deleteMany(oldRecs.map { it.id })

        var audios = 0
        val waiting = ArrayList<Scanner.Recording>()
        if (includeAudio(ctx)) {
            for (r in Scanner.findCallRecordings(ctx).filter { it.dateMs < c }) {
                if (deleteSilently(ctx, r)) audios++ else waiting += r
            }
        }
        _pending.value = waiting
        if (oldRecs.isNotEmpty() || audios > 0)
            Log.i("AutoClean", "deleted ${oldRecs.size} records, $audios recordings; ${waiting.size} waiting")
        return oldRecs.size to audios
    }

    /** 用户在系统确认框里同意后调用 */
    fun clearPending() { _pending.value = emptyList() }

    private fun deleteSilently(ctx: Context, r: Scanner.Recording): Boolean {
        if (!canDeleteSilently()) return false
        val f = r.path?.let { File(it) }
        if (f != null && f.exists() && f.delete()) {
            runCatching { ctx.contentResolver.delete(r.uri, null, null) }
            MediaScannerConnection.scanFile(ctx, arrayOf(f.path), null, null)
            return true
        }
        return runCatching { ctx.contentResolver.delete(r.uri, null, null) > 0 }.getOrDefault(false)
    }
}

/** 每天自动清理一次（与识别开关无关，不需要网络） */
class CleanWorker(ctx: Context, params: androidx.work.WorkerParameters) : androidx.work.CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        runCatching { AutoClean.run(applicationContext) }
        runCatching { Updater.backgroundCheck(applicationContext) }
        return Result.success()
    }

    companion object {
        fun schedule(ctx: Context) {
            val wm = androidx.work.WorkManager.getInstance(ctx)
            if (AutoClean.days(ctx) > 0) {
                wm.enqueueUniquePeriodicWork(
                    "auto-clean", androidx.work.ExistingPeriodicWorkPolicy.UPDATE,
                    androidx.work.PeriodicWorkRequestBuilder<CleanWorker>(12, java.util.concurrent.TimeUnit.HOURS).build()
                )
            } else {
                wm.cancelUniqueWork("auto-clean")
            }
        }
    }
}
