package com.calltranscript.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** 统一配色 */
object Ui {
    val Primary = Color(0xFF1F6FEB)
    val PrimarySoft = Color(0xFFE6EFFD)
    val Bg = Color(0xFFF4F6FA)
    val Card = Color.White
    val Ink = Color(0xFF1B1F27)        // 主要文字
    val Sub = Color(0xFF6B7280)        // 次要文字
    val Faint = Color(0xFF9AA1AD)      // 更弱的文字
    val Line = Color(0xFFEDEFF3)       // 分隔线
    val Green = Color(0xFF16A34A)
    val GreenSoft = Color(0xFFE7F6EC)
    val Red = Color(0xFFDC2626)
    val RedSoft = Color(0xFFFDECEC)
    val Amber = Color(0xFFB45309)
    val AmberSoft = Color(0xFFFFF4E0)

    val colorScheme = lightColorScheme(
        primary = Primary,
        onPrimary = Color.White,
        primaryContainer = PrimarySoft,
        onPrimaryContainer = Color(0xFF0B3D91),
        secondaryContainer = PrimarySoft,          // 分段按钮选中时的底色
        onSecondaryContainer = Color(0xFF0B3D91),
        background = Bg,
        surface = Card,
        surfaceVariant = Color(0xFFF0F2F6),
        outline = Color(0xFFCBD2DC),
        outlineVariant = Line,
        error = Red,
    )

    /** 语言标签颜色 */
    fun langColor(lang: String) = when (lang) {
        "ko" -> Color(0xFF0E7C74); "zh" -> Color(0xFFC2410C); "en" -> Color(0xFF6D28D9)
        "ja" -> Color(0xFFBE185D); else -> Color(0xFF475569)
    }
}

enum class BannerKind { Info, Warn, Error, Success }

/** 提示横幅：图标 + 文字 + 可选按钮（识别进度、错误、等待删除等统一用它） */
@Composable
fun Banner(
    kind: BannerKind, text: String, modifier: Modifier = Modifier,
    title: String? = null, busy: Boolean = false,
    action: String? = null, onAction: (() -> Unit)? = null,
) {
    val (bg, fg, icon) = when (kind) {
        BannerKind.Info -> Triple(Ui.PrimarySoft, Color(0xFF0B3D91), Icons.Filled.Info)
        BannerKind.Warn -> Triple(Ui.AmberSoft, Ui.Amber, Icons.Filled.Warning)
        BannerKind.Error -> Triple(Ui.RedSoft, Ui.Red, Icons.Filled.Warning)
        BannerKind.Success -> Triple(Ui.GreenSoft, Ui.Green, Icons.Filled.CheckCircle)
    }
    Row(
        modifier.fillMaxWidth().background(bg, RoundedCornerShape(12.dp))
            .padding(start = 12.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (busy) CircularProgressIndicator(Modifier.size(18.dp), color = fg, strokeWidth = 2.dp)
        else Icon(icon, contentDescription = null, tint = fg, modifier = Modifier.size(20.dp))
        Column(Modifier.weight(1f).padding(start = 10.dp, end = 4.dp)) {
            if (title != null) Text(title, color = Ui.Ink, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(text, color = if (title != null) Ui.Sub else fg, fontSize = 13.sp, lineHeight = 18.sp)
        }
        if (action != null && onAction != null) {
            FilledTonalButton(
                onClick = onAction,
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = Color.White, contentColor = fg),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier.height(34.dp)
            ) { Text(action, fontSize = 13.sp) }
        }
    }
}

/** 小胶囊标签，例如「运行中」「只识别」 */
@Composable
fun Pill(text: String, fg: Color, bg: Color, dot: Boolean = false) {
    Row(Modifier.background(bg, CircleShape).padding(horizontal = 9.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically) {
        if (dot) Box(Modifier.size(6.dp).background(fg, CircleShape))
        Text(text, color = fg, fontSize = 11.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(start = if (dot) 5.dp else 0.dp))
    }
}

/** 语言标签：韩 / 中 / 英 … */
@Composable
fun LangChip(lang: String, small: Boolean = false) {
    Text(
        langLabel(lang), color = Color.White,
        fontSize = if (small) 10.sp else 11.sp, fontWeight = FontWeight.Bold,
        lineHeight = if (small) 12.sp else 14.sp,
        style = LocalTextStyle.current.copy(
            platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false)),
        modifier = Modifier.background(Ui.langColor(lang), RoundedCornerShape(4.dp))
            .padding(horizontal = if (small) 4.dp else 5.dp, vertical = if (small) 1.dp else 2.dp)
    )
}

/** 联系人圆形头像：名字第一个字，颜色按名字固定 */
@Composable
fun Avatar(name: String, size: Dp = 40.dp) {
    val palette = listOf(0xFF1F6FEB, 0xFF0E7C74, 0xFFC2410C, 0xFF6D28D9, 0xFFBE185D, 0xFF15803D, 0xFF0369A1)
    val c = Color(palette[Math.floorMod(name.hashCode(), palette.size)])
    val ch = name.trim().firstOrNull { it.isLetterOrDigit() }?.uppercaseChar()?.toString() ?: "?"
    Box(Modifier.size(size).background(c.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
        Text(ch, color = c, fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.SemiBold)
    }
}

/** 设置行前面的彩色方形图标 */
@Composable
fun IconTile(icon: ImageVector, tint: Color) {
    Box(Modifier.size(34.dp).background(tint.copy(alpha = 0.12f), RoundedCornerShape(9.dp)),
        contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = tint, modifier = Modifier.size(19.dp))
    }
}

/** 录音文件名 → 联系人（去掉「통화 」等前缀和末尾的日期时间） */
fun contactName(title: String): String {
    var t = title.trim()
    val prefixes = listOf("통화 녹음", "통화", "通话录音", "通话", "Call recording", "Call_recording", "Call", "录音")
    for (p in prefixes) if (t.startsWith(p, ignoreCase = true)) { t = t.substring(p.length).trimStart(' ', '_', '-'); break }
    // 末尾的日期时间：_261211_233159 / _20231212101010 / -20231212-101010
    t = t.replace(Regex("[ _\\-]*\\d{6,8}[ _\\-]?\\d{4,6}$"), "")
        .replace(Regex("[ _\\-]+\\d{12,14}$"), "")
        .trim(' ', '_', '-')
    return t.ifEmpty { title }
}

/** 日期标题：今天 · 12月22日 周二 */
fun dayTitle(dayStart: Long): String {
    val cal = Calendar.getInstance()
    val today = cal.apply { timeInMillis = System.currentTimeMillis() }.startOfDay()
    val week = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")
    val c = Calendar.getInstance().apply { timeInMillis = dayStart }
    val sameYear = c.get(Calendar.YEAR) == Calendar.getInstance().get(Calendar.YEAR)
    val date = SimpleDateFormat(if (sameYear) "M月d日" else "yyyy年M月d日", Locale.CHINA).format(Date(dayStart))
    val wd = week[c.get(Calendar.DAY_OF_WEEK) - 1]
    return when ((today - c.startOfDay()) / 86_400_000L) {
        0L -> "今天 · $date $wd"
        1L -> "昨天 · $date $wd"
        else -> "$date $wd"
    }
}

fun Calendar.startOfDay(): Long {
    val c = clone() as Calendar
    c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
    return c.timeInMillis
}
