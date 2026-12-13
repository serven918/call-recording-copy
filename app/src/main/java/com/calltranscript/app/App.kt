package com.calltranscript.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        RecordStore.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_WORK, "转写进度", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_DONE, "转写完成", NotificationManager.IMPORTANCE_DEFAULT)
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SERVICE, "后台运行", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false)
            }
        )
        CallMonitorService.sync(this)
    }

    companion object {
        const val CHANNEL_WORK = "work"
        const val CHANNEL_DONE = "done"
        const val CHANNEL_SERVICE = "service"
    }
}

object Prefs {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** 识别模式（主界面三选一） */
    const val MODE_OFF = "off"              // 关闭识别
    const val MODE_RECOGNIZE = "recognize"  // 只识别
    const val MODE_TRANSLATE = "translate"  // 识别 + 翻译

    fun mode(ctx: Context): String = sp(ctx).getString("mode", null) ?: when {
        // 从旧版（开关 + 翻译选项）迁移
        !sp(ctx).getBoolean("enabled", false) -> MODE_OFF
        sp(ctx).getBoolean("translate", true) -> MODE_TRANSLATE
        else -> MODE_RECOGNIZE
    }
    fun setMode(ctx: Context, m: String) = sp(ctx).edit().putString("mode", m).apply()

    fun isEnabled(ctx: Context) = mode(ctx) != MODE_OFF
    fun translate(ctx: Context) = mode(ctx) != MODE_RECOGNIZE

    /** 上次显示过更新记录的版本 */
    fun seenVersion(ctx: Context) = sp(ctx).getString("seen_version", "") ?: ""
    fun setSeenVersion(ctx: Context, v: String) = sp(ctx).edit().putString("seen_version", v).apply()

    /** 自动重试 10 次仍失败的录音（不再自动识别，点「立即重试」才会再试） */
    fun failed(ctx: Context): Set<String> = sp(ctx).getStringSet("failed", emptySet())!!
    fun markFailed(ctx: Context, key: String) {
        val s = failed(ctx).toMutableSet().apply { add(key) }
        sp(ctx).edit().putStringSet("failed", s).apply()
    }
    fun clearFailed(ctx: Context) = sp(ctx).edit().remove("failed").apply()

    /** 只自动处理这个时间之后的录音（第一次打开开关的时间），旧录音可手动导入 */
    fun since(ctx: Context) = sp(ctx).getLong("since", 0L)
    fun setSince(ctx: Context, v: Long) = sp(ctx).edit().putLong("since", v).apply()

    /** 已经转写过的录音（避免重复转写；删除记录后也不会再自动转写回来） */
    fun processed(ctx: Context): Set<String> = sp(ctx).getStringSet("processed", emptySet())!!
    fun markProcessed(ctx: Context, key: String) {
        val s = processed(ctx).toMutableSet().apply { add(key) }
        sp(ctx).edit().putStringSet("processed", s).apply()
    }
}
