package com.calltranscript.app

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap

/** 所有通知统一用 App 图标：状态栏小图标（同图案单色）+ 通知里的大图标（彩色 App 图标） */
object Notifs {
    const val COLOR = 0xFF1F6FEB.toInt()
    private var largeIcon: Bitmap? = null

    private fun appIcon(ctx: Context): Bitmap? = largeIcon ?: runCatching {
        ContextCompat.getDrawable(ctx, R.mipmap.ic_launcher)?.toBitmap(128, 128)
    }.getOrNull().also { largeIcon = it }

    fun builder(ctx: Context, channel: String): NotificationCompat.Builder {
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_app)
            .setLargeIcon(appIcon(ctx))
            .setColor(COLOR)
            .setContentIntent(open)
    }

    /** 通知开关（设置 →「通知」）：默认都打开 */
    private fun sp(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    const val DONE = "notif_done"         // 识别完成
    const val UPDATE = "notif_update"     // 新版本下载好了
    const val PROGRESS = "notif_progress" // 正在识别
    const val RESIDENT = "notif_resident" // 后台运行常驻
    fun on(ctx: Context, key: String) = sp(ctx).getBoolean(key, true)
    fun set(ctx: Context, key: String, v: Boolean) {
        sp(ctx).edit().putBoolean(key, v).apply()
        AppLog.w("通知设置：$key = $v")
        if (key == RESIDENT) runCatching { CallMonitorService.sync(ctx) }   // 换通知样式
    }
    fun allOff(ctx: Context) = listOf(DONE, UPDATE, PROGRESS, RESIDENT).none { on(ctx, it) }

    /**
     * 识别中、后台运行这两条通知，安卓规定必须有（不然后台会被系统停掉）。
     * 关掉时改用「安静通知」频道：不响、不震动、状态栏不显示图标，只在通知栏最下面收起显示；
     * 要完全看不到，可以在系统设置里把「安静通知」关掉，软件照样在后台运行。
     */
    fun channelFor(ctx: Context, key: String, normal: String) = if (on(ctx, key)) normal else App.CHANNEL_SILENT
}
