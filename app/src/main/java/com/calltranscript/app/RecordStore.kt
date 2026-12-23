package com.calltranscript.app

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 一句识别结果。lang = 语言代码（ko 韩 / zh 中 / en 英 / ja 日 …）；offsetMs = 在录音中的时间点；
 * trans = 译文：中文句子 → 韩文译文；其他语言 → 中文译文
 */
data class Segment(val offsetMs: Long, val lang: String, val text: String, val trans: String? = null) {
    private val t get() = trans?.takeIf { it.isNotBlank() }

    /** 大字显示的一行：始终是中文（中文原话，或其他语言的中文译文） */
    fun mainLine(translated: Boolean): String =
        if (!translated || lang == "zh") text else t ?: text

    /** 小字显示的一行：其他语言显示原话；中文显示韩文译文 */
    fun subLine(translated: Boolean): String? = when {
        !translated -> null
        lang == "zh" -> t?.let { Tr.t("韩文：") + it }
        t == null -> text + Tr.t("（还没翻译，点「重新识别」）")
        else -> text
    }
}

data class CallRecord(
    val id: Long,              // 通话录音时间（毫秒），同时作为文件名
    val title: String,         // 录音文件名（三星会带上联系人 / 号码）
    val durationMs: Long,
    val segments: List<Segment>,
    val src: String? = null,     // 原始录音地址（用于重新识别）
    val engine: String = "offline",     // online = 在线识别；offline = 旧版离线识别（可重新识别）
    val translated: Boolean = true,     // false = 只识别模式（不翻译）
    val audioDeleted: Boolean = false,  // 手机里的录音文件已被删除（文字记录保留）
    val starred: Boolean = false,       // 收藏
    val note: String = "",              // 备注
    val summary: String? = null,        // AI 通话摘要（2～3 句要点）
    val items: List<CallItem> = emptyList(),   // 通话里提到的时间、地点、金额、待办
) {
    /** 搜索用：名字、号码、备注、摘要、每句原文和译文 */
    fun matches(q: String): Boolean {
        if (q.isBlank()) return true
        val k = q.trim()
        return title.contains(k, true) || note.contains(k, true) || summary.orEmpty().contains(k, true) ||
            items.any { it.text.contains(k, true) } ||
            segments.any { it.text.contains(k, true) || it.trans.orEmpty().contains(k, true) }
    }

    /** 只复制中文：每句的中文（中文原话或中文译文） */
    fun toChineseText(): String = buildString {
        appendLine(title)
        segments.forEach { s ->
            val zh = if (s.lang == "zh") s.text else s.trans?.takeIf { it.isNotBlank() } ?: s.text
            appendLine("${formatOffset(s.offsetMs)} $zh")
        }
    }.trim()

    fun toPlainText(): String = buildString {
        appendLine(title)
        segments.forEach { s ->
            appendLine("${formatOffset(s.offsetMs)} [${langLabel(s.lang)}] ${s.mainLine(translated)}")
            s.subLine(translated)?.let { appendLine("        $it") }
        }
    }.trim()
}

/**
 * 通话里提到的事项。kind：time 时间 / place 地点 / money 金额 / todo 待办；
 * at = 时间换算成的毫秒（能确定日期时间时才有，用来加到日历）
 */
data class CallItem(val kind: String, val text: String, val at: Long? = null)

/** 语言代码 → 中文简称（主流语言） */
fun langLabel(lang: String) = when (lang) {
    "ko" -> "韩"; "zh" -> "中"; "en" -> "英"; "ja" -> "日"; "vi" -> "越"; "th" -> "泰"
    "ru" -> "俄"; "fr" -> "法"; "de" -> "德"; "es" -> "西"; "pt" -> "葡"; "it" -> "意"
    "ar" -> "阿"; "hi" -> "印地"; "bn" -> "孟"; "ur" -> "乌尔都"; "fa" -> "波斯"; "tr" -> "土"
    "id" -> "印尼"; "ms" -> "马来"; "tl", "fil" -> "菲"; "km" -> "柬"; "lo" -> "老"; "my" -> "缅"
    "ne" -> "尼泊尔"; "si" -> "僧伽罗"; "ta" -> "泰米尔"; "mn" -> "蒙"; "kk" -> "哈萨克"
    "uz" -> "乌兹"; "ky" -> "吉尔吉斯"; "uk" -> "乌克兰"; "pl" -> "波兰"; "nl" -> "荷"
    "sv" -> "瑞典"; "el" -> "希腊"; "he" -> "希伯来"; "cs" -> "捷克"; "ro" -> "罗"
    "hu" -> "匈"; "sw" -> "斯瓦希里"; "yue" -> "粤"
    else -> lang.uppercase()
}

fun formatOffset(ms: Long): String {
    val sec = ms / 1000
    return "%02d:%02d".format(sec / 60, sec % 60)
}

/** 每条记录保存为 files/records/<id>.json */
object RecordStore {
    private lateinit var dir: File
    private val _records = MutableStateFlow<List<CallRecord>>(emptyList())
    val records: StateFlow<List<CallRecord>> = _records

    fun init(ctx: Context) {
        dir = File(ctx.filesDir, "records").apply { mkdirs() }
        reload()
    }

    @Synchronized
    fun reload() {
        _records.value = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            .mapNotNull { runCatching { parse(JSONObject(it.readText())) }.getOrNull() }
            .sortedByDescending { it.id }
    }

    @Synchronized
    fun save(r: CallRecord) {
        var id = r.id
        while (File(dir, "$id.json").exists()) id++   // 同一时间的两个录音
        write(id, r)
    }

    /** 覆盖已有记录（补翻译时用） */
    @Synchronized
    fun update(r: CallRecord) {
        if (File(dir, "${r.id}.json").exists()) write(r.id, r)
    }

    private fun write(id: Long, r: CallRecord) {
        val arr = JSONArray()
        r.segments.forEach {
            val o = JSONObject().put("t", it.offsetMs).put("lang", it.lang).put("text", it.text)
            if (it.trans != null) o.put("tr", it.trans)
            arr.put(o)
        }
        val json = JSONObject().put("id", id).put("title", r.title)
            .put("duration", r.durationMs).put("segments", arr)
            .put("engine", r.engine)
            .put("translated", r.translated)
            .put("audioDeleted", r.audioDeleted)
        if (r.src != null) json.put("src", r.src)
        if (r.starred) json.put("starred", true)
        if (r.note.isNotEmpty()) json.put("note", r.note)
        if (r.summary != null) json.put("summary", r.summary)
        if (r.items.isNotEmpty()) json.put("items", JSONArray().apply {
            r.items.forEach { put(JSONObject().put("kind", it.kind).put("text", it.text).apply { if (it.at != null) put("at", it.at) }) }
        })
        File(dir, "$id.json").writeText(json.toString())
        reload()
    }

    @Synchronized
    fun delete(id: Long) {
        File(dir, "$id.json").delete()
        reload()
    }

    @Synchronized
    fun deleteMany(ids: Collection<Long>) {
        ids.forEach { File(dir, "$it.json").delete() }
        reload()
    }

    @Synchronized
    fun deleteAll() {
        dir.listFiles()?.forEach { it.delete() }
        reload()
    }

    /** 备份：全部记录的原始 JSON */
    @Synchronized
    fun exportJson(): JSONArray = JSONArray().apply {
        dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty().forEach { f -> runCatching { put(JSONObject(f.readText())) } }
    }

    /** 恢复：已有的同一条记录（同一个 id）不覆盖；返回新加的条数 */
    @Synchronized
    fun importJson(arr: JSONArray): Int {
        var n = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val r = runCatching { parse(o) }.getOrNull() ?: continue
            val f = File(dir, "${r.id}.json")
            if (f.exists()) continue
            f.writeText(o.toString()); n++
        }
        reload()
        return n
    }

    private fun parse(o: JSONObject): CallRecord {
        val arr = o.getJSONArray("segments")
        val segs = (0 until arr.length()).map {
            val s = arr.getJSONObject(it)
            Segment(s.getLong("t"), s.getString("lang"), s.getString("text"),
                when {
                    s.has("tr") -> s.getString("tr")
                    s.has("zh") -> s.getString("zh")      // 旧版字段
                    else -> null
                })
        }
        return CallRecord(o.getLong("id"), o.optString("title", "通话录音"),
            o.optLong("duration", 0), segs,
            src = if (o.has("src")) o.getString("src") else null,
            engine = o.optString("engine", "offline"),
            translated = o.optBoolean("translated", true),
            audioDeleted = o.optBoolean("audioDeleted", false),
            starred = o.optBoolean("starred", false),
            note = o.optString("note", ""),
            summary = if (o.has("summary")) o.getString("summary") else null,
            items = o.optJSONArray("items")?.let { a ->
                (0 until a.length()).map { val x = a.getJSONObject(it)
                    CallItem(x.optString("kind", "todo"), x.optString("text"), if (x.has("at")) x.getLong("at") else null) }
            } ?: emptyList())
    }
}
