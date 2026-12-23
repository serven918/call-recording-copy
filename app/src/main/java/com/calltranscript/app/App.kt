package com.calltranscript.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        AppLog.init(this)
        Tr.init(this)
        RecordStore.init(this)
        ThemePrefs.init(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_WORK, "转写进度", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_DONE, "转写完成", NotificationManager.IMPORTANCE_DEFAULT)
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SILENT, "安静通知（已关闭的通知）", NotificationManager.IMPORTANCE_MIN).apply {
                setShowBadge(false); setSound(null, null); enableVibration(false)
            }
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
        const val CHANNEL_SILENT = "silent"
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

    /**
     * 识别 / 翻译失败的录音：记下最后一次尝试的时间，每隔 1 小时自动再试一次，直到成功。
     * 存成 JSON：{ 录音 key: 最后尝试时间(毫秒) }
     */
    const val RETRY_INTERVAL_MS = 3_600_000L

    private fun failedMap(ctx: Context): org.json.JSONObject {
        val o = runCatching { org.json.JSONObject(sp(ctx).getString("failed_at", "{}")!!) }
            .getOrDefault(org.json.JSONObject())
        // 旧版本的失败列表：迁移过来，马上可以重试
        sp(ctx).getStringSet("failed", null)?.forEach { if (!o.has(it)) o.put(it, 0L) }
        return o
    }
    private fun saveFailed(ctx: Context, o: org.json.JSONObject) =
        sp(ctx).edit().putString("failed_at", o.toString()).remove("failed").apply()

    fun failed(ctx: Context): Set<String> = failedMap(ctx).keys().asSequence().toSet()
    fun markFailed(ctx: Context, key: String) =
        saveFailed(ctx, failedMap(ctx).put(key, System.currentTimeMillis()))
    fun unmarkFailed(ctx: Context, key: String) {
        val o = failedMap(ctx)
        if (o.has(key)) { o.remove(key); saveFailed(ctx, o) }
    }
    /** 失败后已经过了 1 小时，可以再自动试一次 */
    fun failedDue(ctx: Context, key: String): Boolean {
        val o = failedMap(ctx)
        return !o.has(key) || System.currentTimeMillis() - o.optLong(key, 0) >= RETRY_INTERVAL_MS
    }
    /** 「立即重试」：所有失败的录音马上可以重试 */
    fun clearFailed(ctx: Context) {
        val o = failedMap(ctx)
        o.keys().asSequence().toList().forEach { o.put(it, 0L) }
        saveFailed(ctx, o)
    }

    /** 已识别但有句子没翻译成功的记录：上次自动补翻译的时间（也是每 1 小时一次） */
    fun fixDue(ctx: Context, id: Long): Boolean =
        System.currentTimeMillis() - sp(ctx).getLong("fix_at_$id", 0) >= RETRY_INTERVAL_MS
    fun markFix(ctx: Context, id: Long) = sp(ctx).edit().putLong("fix_at_$id", System.currentTimeMillis())
        .putInt("fix_n_$id", fixCount(ctx, id) + 1).apply()
    fun fixCount(ctx: Context, id: Long) = sp(ctx).getInt("fix_n_$id", 0)

    /** 只自动处理这个时间之后的录音（第一次打开开关的时间），旧录音可手动导入 */
    fun since(ctx: Context) = sp(ctx).getLong("since", 0L)
    fun setSince(ctx: Context, v: Long) = sp(ctx).edit().putLong("since", v).apply()

    /** 已经转写过的录音（避免重复转写；删除记录后也不会再自动转写回来） */
    fun processed(ctx: Context): Set<String> = sp(ctx).getStringSet("processed", emptySet())!!
    fun markProcessed(ctx: Context, key: String) {
        val s = processed(ctx).toMutableSet().apply { add(key) }
        sp(ctx).edit().putStringSet("processed", s).apply()
    }

    /** 只识别指定的人：打开后自动识别只处理名单里的联系人（名字或号码，录音文件名里包含就算） */
    fun onlyMode(ctx: Context) = sp(ctx).getBoolean("only_mode", false)
    fun onlyList(ctx: Context): Set<String> = sp(ctx).getStringSet("only_list", emptySet())!!
    fun setOnly(ctx: Context, on: Boolean, list: Set<String>) =
        sp(ctx).edit().putBoolean("only_mode", on).putStringSet("only_list", list).apply()
    fun wantContact(ctx: Context, title: String): Boolean {
        if (!onlyMode(ctx)) return true
        val l = onlyList(ctx)
        if (l.isEmpty()) return true
        val digits = title.filter { it.isDigit() }
        return l.any { k -> title.contains(k, true) || (k.count { it.isDigit() } >= 4 && digits.contains(k.filter { it.isDigit() })) }
    }
}

