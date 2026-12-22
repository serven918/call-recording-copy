package com.calltranscript.app

import android.content.Context
import androidx.activity.enableEdgeToEdge
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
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

/** 外观设置：深色模式（跟随系统 / 浅色 / 深色）+ 动态取色（跟随壁纸，安卓 12+） */
object ThemePrefs {
    const val SYSTEM = "system"; const val LIGHT = "light"; const val DARK = "dark"
    private val _mode = MutableStateFlow(SYSTEM)
    private val _dynamic = MutableStateFlow(true)
    val mode: StateFlow<String> = _mode
    val dynamic: StateFlow<Boolean> = _dynamic
    private fun sp(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun init(ctx: Context) {
        _mode.value = sp(ctx).getString("theme_mode", SYSTEM) ?: SYSTEM
        _dynamic.value = sp(ctx).getBoolean("theme_dynamic", true)
    }
    fun setMode(ctx: Context, m: String) { _mode.value = m; sp(ctx).edit().putString("theme_mode", m).apply() }
    fun setDynamic(ctx: Context, d: Boolean) { _dynamic.value = d; sp(ctx).edit().putBoolean("theme_dynamic", d).apply() }
    val dynamicSupported get() = Build.VERSION.SDK_INT >= 31
}

val LocalDarkTheme = staticCompositionLocalOf { false }

/** App 主题：Material Design 3，支持深色模式和动态取色；状态栏 / 导航栏图标颜色跟着变 */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val mode by ThemePrefs.mode.collectAsState()
    val dynamic by ThemePrefs.dynamic.collectAsState()
    val dark = when (mode) { ThemePrefs.DARK -> true; ThemePrefs.LIGHT -> false; else -> isSystemInDarkTheme() }
    val scheme = when {
        dynamic && ThemePrefs.dynamicSupported -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> Ui.darkScheme
        else -> Ui.lightScheme
    }
    val activity = ctx as? androidx.activity.ComponentActivity
    LaunchedEffect(dark) {
        val t = android.graphics.Color.TRANSPARENT
        val style = if (dark) androidx.activity.SystemBarStyle.dark(t) else androidx.activity.SystemBarStyle.light(t, t)
        activity?.enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
    }
    CompositionLocalProvider(LocalDarkTheme provides dark) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/** 统一配色：都从当前主题取，浅色 / 深色 / 动态取色自动适配 */
object Ui {
    val lightScheme = lightColorScheme(
        primary = Color(0xFF1F6FEB), onPrimary = Color.White,
        primaryContainer = Color(0xFFDCE8FD), onPrimaryContainer = Color(0xFF0B3D91),
        secondaryContainer = Color(0xFFDCE8FD), onSecondaryContainer = Color(0xFF0B3D91),
        background = Color(0xFFF4F6FA), surface = Color(0xFFF4F6FA),
        surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF7F8FB),
        surfaceContainer = Color(0xFFEFF2F7), surfaceContainerHigh = Color(0xFFE9ECF2),
        surfaceContainerHighest = Color(0xFFE3E7EE),
        onSurface = Color(0xFF1B1F27), onSurfaceVariant = Color(0xFF5F6673),
        outline = Color(0xFF9AA1AD), outlineVariant = Color(0xFFE3E6EC), error = Color(0xFFDC2626),
    )
    val darkScheme = darkColorScheme(
        primary = Color(0xFF9DC1FF), onPrimary = Color(0xFF0B2E66),
        primaryContainer = Color(0xFF1D3C73), onPrimaryContainer = Color(0xFFDCE8FD),
        secondaryContainer = Color(0xFF1D3C73), onSecondaryContainer = Color(0xFFDCE8FD),
        background = Color(0xFF111318), surface = Color(0xFF111318),
        surfaceContainerLowest = Color(0xFF0C0E12), surfaceContainerLow = Color(0xFF191C21),
        surfaceContainer = Color(0xFF1D2026), surfaceContainerHigh = Color(0xFF23272E),
        surfaceContainerHighest = Color(0xFF2D3139),
        onSurface = Color(0xFFE3E6EC), onSurfaceVariant = Color(0xFFA9B0BC),
        outline = Color(0xFF7C8492), outlineVariant = Color(0xFF30343C), error = Color(0xFFF87171),
    )

    private val dark @Composable get() = LocalDarkTheme.current
    private val cs @Composable get() = MaterialTheme.colorScheme

    val Primary @Composable get() = cs.primary
    val PrimarySoft @Composable get() = cs.primaryContainer
    val OnPrimarySoft @Composable get() = cs.onPrimaryContainer
    val Bg @Composable get() = if (dark) cs.surface else cs.surfaceContainer          // 页面底色
    val Card @Composable get() = if (dark) cs.surfaceContainerHigh else cs.surfaceContainerLowest  // 卡片
    val Chip @Composable get() = if (dark) cs.surfaceContainerHighest else cs.surfaceContainerHigh // 小标签 / 播放条底色
    val Ink @Composable get() = cs.onSurface              // 主要文字
    val Sub @Composable get() = cs.onSurfaceVariant       // 次要文字
    val Faint @Composable get() = cs.outline              // 更弱的文字
    val Line @Composable get() = cs.outlineVariant        // 分隔线
    val Green @Composable get() = if (dark) Color(0xFF4ADE80) else Color(0xFF16A34A)
    val GreenSoft @Composable get() = if (dark) Color(0xFF14321F) else Color(0xFFE7F6EC)
    val Red @Composable get() = if (dark) Color(0xFFF87171) else Color(0xFFDC2626)
    val RedSoft @Composable get() = if (dark) Color(0xFF3A1A1C) else Color(0xFFFDECEC)
    val Amber @Composable get() = if (dark) Color(0xFFFBBF24) else Color(0xFFB45309)
    val AmberSoft @Composable get() = if (dark) Color(0xFF3A2C10) else Color(0xFFFFF4E0)

    /** 语言标签颜色（深浅色都清楚） */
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
        BannerKind.Info -> Triple(Ui.PrimarySoft, Ui.OnPrimarySoft, Icons.Filled.Info)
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
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = Ui.Card, contentColor = fg),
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
