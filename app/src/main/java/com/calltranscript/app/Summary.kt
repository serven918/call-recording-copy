package com.calltranscript.app

import android.content.Context
import android.content.Intent
import android.provider.CalendarContract
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * AI 通话摘要 + 事项提取：识别完以后，用同一个识别服务的文字模型写 2～3 句要点，
 * 并列出通话里提到的时间、地点、金额、待办（时间能确定时可以一键加到日历）。
 */
object Summary {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    /** 识别完自动生成摘要（默认打开） */
    fun auto(ctx: Context) = sp(ctx).getBoolean("auto_summary", true)
    fun setAuto(ctx: Context, on: Boolean) = sp(ctx).edit().putBoolean("auto_summary", on).apply()

    private val SCHEMA = JSONObject("""
        {"type":"OBJECT","properties":{
          "summary":{"type":"STRING"},
          "items":{"type":"ARRAY","items":{"type":"OBJECT","properties":{
            "kind":{"type":"STRING","enum":["time","place","money","todo"]},
            "text":{"type":"STRING"},
            "datetime":{"type":"STRING"}},"required":["kind","text"]}}},
         "required":["summary","items"]}
    """.trimIndent())

    private fun prompt(r: CallRecord): String {
        val day = SimpleDateFormat("yyyy-MM-dd EEEE HH:mm", Locale.CHINA).format(Date(r.id))
        val lines = r.segments.joinToString("\n") { s ->
            val zh = if (s.lang == "zh") s.text else s.trans?.takeIf { it.isNotBlank() }?.let { "${s.text}（$it）" } ?: s.text
            "${formatOffset(s.offsetMs)} $zh"
        }
        return """
            下面是一通电话的逐句文字，通话时间是 $day。
            1. summary：用简体中文写 2～3 句通话要点（谁要做什么、约定了什么、关键数字），不要客套话，不要编造。
            2. items：列出通话里明确提到的事项，每条一行简短中文：
               - kind=time：约定的时间（text 写成「明天下午 3 点 来取货」这样），能确定具体日期时间时 datetime 写成 yyyy-MM-ddTHH:mm（按通话时间推算「明天」「下周一」），不确定就不写 datetime
               - kind=place：地点、地址
               - kind=money：金额、价格（带币种）
               - kind=todo：要做的事
               没有就返回空数组。
            只输出 JSON：{"summary": "...", "items": [{"kind": "time", "text": "...", "datetime": "..."}]}

            $lines
        """.trimIndent()
    }

    /** 生成摘要，返回带摘要的新记录；失败抛异常 */
    fun make(ctx: Context, r: CallRecord): CallRecord {
        if (r.segments.isEmpty()) return r.copy(summary = "没有识别到内容", items = emptyList())
        val p = prompt(r)
        val raw = if (Engine.provider(ctx) == Engine.SILICON) SiliconFlow.chatJson(ctx, p) else Gemini.generateJson(ctx, p, SCHEMA)
        val o = JSONObject(raw.substring(raw.indexOf('{'), raw.lastIndexOf('}') + 1))
        val fmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US)
        val items = (o.optJSONArray("items") ?: JSONArray()).let { a ->
            (0 until a.length()).mapNotNull { i ->
                val x = a.optJSONObject(i) ?: return@mapNotNull null
                val text = x.optString("text").trim()
                if (text.isEmpty()) return@mapNotNull null
                val kind = x.optString("kind").takeIf { it in listOf("time", "place", "money", "todo") } ?: "todo"
                val at = x.optString("datetime").takeIf { it.length >= 16 }?.let { runCatching { fmt.parse(it.take(16))?.time }.getOrNull() }
                CallItem(kind, text, if (kind == "time") at else null)
            }
        }
        AppLog.w("通话摘要：${AppLog.rec(r.id)} 事项 ${items.size} 条")
        return r.copy(summary = o.optString("summary").trim().ifEmpty { null }, items = items)
    }

    /** 加到手机日历（打开日历的新建日程界面，用户确认后保存） */
    fun addToCalendar(ctx: Context, r: CallRecord, it: CallItem) {
        val start = it.at ?: return
        ctx.startActivity(Intent(Intent.ACTION_INSERT).setData(CalendarContract.Events.CONTENT_URI)
            .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start)
            .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, start + 3600_000L)
            .putExtra(CalendarContract.Events.TITLE, it.text)
            .putExtra(CalendarContract.Events.DESCRIPTION, "来自DM通话记录文案：${contactName(r.title)}\n${r.summary.orEmpty()}")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** 识别用量统计：本月识别分钟数和通数、今天调用识别服务的次数 */
object Usage {
    private fun sp(ctx: Context) = ctx.getSharedPreferences("usage", Context.MODE_PRIVATE)
    private fun month() = SimpleDateFormat("yyyy-MM", Locale.US).format(Date())
    private fun today() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    @Synchronized
    fun addCall(ctx: Context, durationMs: Long) {
        val m = month()
        sp(ctx).edit().putLong("ms_$m", sp(ctx).getLong("ms_$m", 0) + durationMs)
            .putInt("calls_$m", sp(ctx).getInt("calls_$m", 0) + 1).apply()
    }

    @Synchronized
    fun addRequest(ctx: Context) {
        val d = today()
        val e = sp(ctx).edit()
        sp(ctx).all.keys.filter { it.startsWith("req_") && it != "req_$d" }.forEach { e.remove(it) }   // 只留今天
        e.putInt("req_$d", sp(ctx).getInt("req_$d", 0) + 1).apply()
    }

    fun monthMinutes(ctx: Context) = (sp(ctx).getLong("ms_${month()}", 0) + 59_999) / 60_000
    fun monthCalls(ctx: Context) = sp(ctx).getInt("calls_${month()}", 0)
    fun todayRequests(ctx: Context) = sp(ctx).getInt("req_${today()}", 0)
}
