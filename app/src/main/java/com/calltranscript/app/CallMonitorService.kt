package com.calltranscript.app

import android.Manifest
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat

/**
 * 常驻后台服务：识别模式开启时一直运行（开机自动启动），
 * 监听通话状态，电话挂断后立刻安排识别任务。
 * 通知栏会有一条「正在后台运行」的常驻通知（安卓要求，可在系统通知设置里折叠）。
 */
class CallMonitorService : Service() {

    private var callback: Any? = null
    private var inCall = false
    private val tm by lazy { getSystemService(TelephonyManager::class.java) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!Prefs.isEnabled(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val n = Notifs.builder(this, Notifs.channelFor(this, Notifs.RESIDENT, App.CHANNEL_SERVICE))
            .setContentTitle("DM通话记录文案正在后台运行")
            .setContentText("通话结束后会自动识别" + if (Prefs.translate(this)) "并翻译" else "")
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .build()
        try {
            ServiceCompat.startForeground(
                this, NOTIFY_ID, n,
                if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
            )
        } catch (e: Exception) {
            Log.w(TAG, "startForeground failed", e)   // 系统不允许时，靠挂断广播 + 定时任务兜底
            stopSelf()
            return START_NOT_STICKY
        }
        registerCallListener()
        TranscribeWorker.schedule(this, true)
        return START_STICKY      // 被系统杀掉后自动重启
    }

    override fun onDestroy() {
        unregisterCallListener()
        super.onDestroy()
    }

    private fun onCallState(state: Int) {
        when (state) {
            TelephonyManager.CALL_STATE_OFFHOOK, TelephonyManager.CALL_STATE_RINGING -> inCall = true
            TelephonyManager.CALL_STATE_IDLE -> {
                if (inCall && Prefs.isEnabled(this)) {
                    Log.i(TAG, "call ended -> schedule recognition")
                    AppLog.w("通话结束，8 秒后开始识别")
                    TranscribeWorker.runNow(this, delaySec = 8)   // 等录音文件写完
                }
                inCall = false
            }
        }
    }

    private fun registerCallListener() {
        if (callback != null) return
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) return
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) = onCallState(state)
                }
                tm.registerTelephonyCallback(mainExecutor, cb)
                callback = cb
            } else {
                @Suppress("DEPRECATION")
                val l = object : PhoneStateListener() {
                    @Deprecated("Deprecated in Java")
                    override fun onCallStateChanged(state: Int, phoneNumber: String?) = onCallState(state)
                }
                @Suppress("DEPRECATION")
                tm.listen(l, PhoneStateListener.LISTEN_CALL_STATE)
                callback = l
            }
        } catch (e: Exception) {
            Log.w(TAG, "register call listener failed", e)
        }
    }

    private fun unregisterCallListener() {
        val cb = callback ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && cb is TelephonyCallback) {
            tm.unregisterTelephonyCallback(cb)
        } else if (cb is PhoneStateListener) {
            @Suppress("DEPRECATION")
            tm.listen(cb, PhoneStateListener.LISTEN_NONE)
        }
        callback = null
    }

    companion object {
        private const val TAG = "CallMonitor"
        private const val NOTIFY_ID = 10

        /** 按当前模式启动或停止后台服务 */
        fun sync(ctx: Context) {
            val i = Intent(ctx, CallMonitorService::class.java)
            if (Prefs.isEnabled(ctx)) {
                try { ctx.startForegroundService(i) } catch (e: Exception) { Log.w(TAG, "start failed", e) }
            } else {
                ctx.stopService(i)
            }
        }
    }
}

/** 开机、App 更新后自动启动后台服务 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        if (!Prefs.isEnabled(ctx)) return
        CallMonitorService.sync(ctx)
        TranscribeWorker.schedule(ctx, true)
        TranscribeWorker.runNow(ctx, delaySec = 30)   // 补处理关机期间的录音
    }
}
