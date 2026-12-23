package com.calltranscript.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.NetworkType
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/** 后台任务：扫描新通话录音并转写 */
class TranscribeWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try { setForeground(foregroundInfo()) } catch (_: Exception) { /* 后台限制时照常运行 */ }
        runCatching { AutoClean.run(applicationContext) }          // 自动删除过期记录和录音
        runCatching { Updater.backgroundCheck(applicationContext) }      // 自动检查、下载新版本
        val needRetry = Scanner.processNew(applicationContext) { isStopped }
        if (needRetry && runAttemptCount < 20) Result.retry() else Result.success()
    }

    override suspend fun getForegroundInfo() = foregroundInfo()

    private fun foregroundInfo(): ForegroundInfo {
        val n = Notifs.builder(applicationContext, Notifs.channelFor(applicationContext, Notifs.PROGRESS, App.CHANNEL_WORK))
            .setContentTitle("DM通话记录文案")
            .setContentText("通话结束，正在自动识别通话录音…")
            .setOngoing(true)
            .build()
        return if (Build.VERSION.SDK_INT >= 29)
            ForegroundInfo(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        else ForegroundInfo(2, n)
    }

    companion object {
        /** 立即（或延迟几秒）扫描一次；正在转写时排在后面，不打断 */
        /** 只在有网络时运行：没网时 WorkManager 会一直等到联网再执行 */
        private val needNetwork = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED).build()

        /** replace = true：取消正在等待重试的任务，马上重新开始（「立即重试」按钮） */
        fun runNow(ctx: Context, delaySec: Long = 0, replace: Boolean = false) {
            val req = OneTimeWorkRequestBuilder<TranscribeWorker>()
                .setConstraints(needNetwork)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 1, TimeUnit.MINUTES)
                .setInitialDelay(delaySec, TimeUnit.SECONDS).build()
            WorkManager.getInstance(ctx)
                .enqueueUniqueWork("scan",
                    if (replace) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.APPEND_OR_REPLACE, req)
        }

        /** 开关打开时：每 15 分钟兜底检查一次（防止挂断通知被系统拦掉） */
        fun schedule(ctx: Context, on: Boolean) {
            val wm = WorkManager.getInstance(ctx)
            if (on) {
                wm.enqueueUniquePeriodicWork(
                    "periodic", ExistingPeriodicWorkPolicy.UPDATE,
                    PeriodicWorkRequestBuilder<TranscribeWorker>(15, TimeUnit.MINUTES)
                        .setConstraints(needNetwork).build()
                )
            } else {
                wm.cancelUniqueWork("periodic")
            }
        }
    }
}

/** 电话挂断 → 等三星把录音写完（约 8 秒）→ 转写 */
class PhoneStateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.getStringExtra(TelephonyManager.EXTRA_STATE) != TelephonyManager.EXTRA_STATE_IDLE) return
        if (!Prefs.isEnabled(ctx)) return
        TranscribeWorker.runNow(ctx, delaySec = 8)
        CallMonitorService.sync(ctx)          // 后台服务被系统关掉时，顺便重新拉起
    }
}
