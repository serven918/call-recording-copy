package com.calltranscript.app

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 导出和分享：把一通或几通电话的文字发到 KakaoTalk、微信、邮件，或导出成 txt 文件 */
object Share {
    /** 一通电话的完整文字：联系人、时间、备注、摘要、事项、逐句内容 */
    fun textOf(r: CallRecord): String = buildString {
        val t = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(r.id))
        appendLine("【${contactName(r.title)}】$t · ${formatOffset(r.durationMs)}")
        if (r.note.isNotBlank()) appendLine("备注：${r.note}")
        r.summary?.let { appendLine("摘要：$it") }
        r.items.forEach { appendLine("· " + kindLabel(it.kind) + "：" + it.text) }
        appendLine()
        r.segments.forEach { s ->
            appendLine("${formatOffset(s.offsetMs)} [${langLabel(s.lang)}] ${s.text}")
            s.trans?.takeIf { it.isNotBlank() && r.translated }?.let { appendLine("        $it") }
        }
    }.trim()

    fun textOf(recs: List<CallRecord>) = recs.sortedBy { it.id }.joinToString("\n\n——————————\n\n") { textOf(it) }

    fun kindLabel(k: String) = when (k) { "time" -> "时间"; "place" -> "地点"; "money" -> "金额"; else -> "待办" }

    fun shareText(ctx: Context, recs: List<CallRecord>) {
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, textOf(recs)), Tr.t("分享通话文字")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** 导出成 txt 文件，再用系统分享发出去（也可以选「保存到文件」） */
    fun shareFile(ctx: Context, recs: List<CallRecord>) {
        val dir = File(ctx.cacheDir, "share").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val name = if (recs.size == 1)
            "通话-" + contactName(recs[0].title).replace(Regex("[\\\\/:*?\"<>|]"), "") + "-" +
                SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date(recs[0].id)) + ".txt"
        else "通话记录-${recs.size}通-" + SimpleDateFormat("yyyyMMdd", Locale.US).format(Date()) + ".txt"
        val f = File(dir, name)
        f.writeText("\uFEFF" + textOf(recs))   // 带 BOM：电脑记事本打开不乱码
        val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            Tr.t("导出 txt 文件")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
