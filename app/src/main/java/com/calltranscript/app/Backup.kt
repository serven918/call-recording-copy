package com.calltranscript.app

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject

/**
 * 备份 / 恢复：把通话记录（文字、摘要、收藏、备注）和设置存成一个文件，换手机、重装后导入。
 * 不包含录音文件本身，也不包含识别密钥和上传日志的密钥（文件可能会被转发，密钥要重新填）。
 */
object Backup {
    private val SECRET = setOf("gemini_key", "sf_key", "log_token")
    /** 只在这台手机有意义的状态，不带过去 */
    private val LOCAL = setOf("processed", "failed_at", "since", "update_file", "update_info", "update_checked",
        "gemini_models", "gemini_model_ok", "seen_version")

    fun export(ctx: Context, uri: Uri): Int {
        val recs = RecordStore.exportJson()
        val settings = JSONObject()
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).all.forEach { (k, v) ->
            if (k in SECRET || k in LOCAL || k.startsWith("fix_")) return@forEach
            when (v) {
                is Set<*> -> settings.put(k, JSONObject().put("set", JSONArray(v.toList())))
                is Boolean, is Int, is Long, is Float, is String -> settings.put(k, JSONObject().put(typeOf(v), v))
            }
        }
        val o = JSONObject().put("app", "DM通话记录文案").put("format", 1)
            .put("version", Updater.currentName(ctx)).put("time", System.currentTimeMillis())
            .put("records", recs).put("settings", settings)
            .put("style", ThemePrefs.style.value)
            .put("lang", Tr.lang(ctx))
        ctx.contentResolver.openOutputStream(uri, "wt")!!.use { it.write(o.toString().toByteArray()) }
        AppLog.w("备份：${recs.length()} 条记录")
        return recs.length()
    }

    private fun typeOf(v: Any) = when (v) { is Boolean -> "b"; is Int -> "i"; is Long -> "l"; is Float -> "f"; else -> "s" }

    /** 返回新加的记录条数 */
    fun import(ctx: Context, uri: Uri): Int {
        val text = ctx.contentResolver.openInputStream(uri)!!.use { it.readBytes().toString(Charsets.UTF_8) }
        val o = runCatching { JSONObject(text) }.getOrNull()
        if (o == null || o.optString("app") !in setOf("DM通话记录文案", "通话记录文案")) throw IllegalArgumentException("这不是DM通话记录文案的备份文件")
        val n = RecordStore.importJson(o.optJSONArray("records") ?: JSONArray())
        o.optJSONObject("settings")?.let { st ->
            val e = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            st.keys().forEach { k ->
                if (k in SECRET || k in LOCAL) return@forEach
                val x = st.getJSONObject(k)
                when {
                    x.has("set") -> e.putStringSet(k, x.getJSONArray("set").let { a -> (0 until a.length()).map { a.getString(it) }.toSet() })
                    x.has("b") -> e.putBoolean(k, x.getBoolean("b"))
                    x.has("i") -> e.putInt(k, x.getInt("i"))
                    x.has("l") -> e.putLong(k, x.getLong("l"))
                    x.has("f") -> e.putFloat(k, x.getDouble("f").toFloat())
                    x.has("s") -> e.putString(k, x.getString("s"))
                }
            }
            e.apply()
        }
        o.optString("style").takeIf { it.isNotEmpty() }?.let { ThemePrefs.setStyle(ctx, it) }
        o.optString("lang").takeIf { it.isNotEmpty() }?.let { Tr.setLang(ctx, it) }
        // 恢复的记录对应的录音不要再自动识别一遍：从记录里的录音地址标记为已处理
        RecordStore.records.value.forEach { r -> r.src?.let { src -> if (src.startsWith("content://media")) Prefs.markProcessed(ctx, "media:" + src.substringAfterLast('/')) } }
        AppLog.w("恢复：新加 $n 条记录")
        return n
    }
}
