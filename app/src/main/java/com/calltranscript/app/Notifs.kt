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
}
