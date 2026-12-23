package com.calltranscript.app

import android.content.Context
import androidx.activity.enableEdgeToEdge
import android.os.Build
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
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

/**
 * 风格（和 DM 套装一样）：白色 / 黑色 / 护眼绿，在设置里点色块切换，马上生效。
 * 颜色值照搬 DM 的 Ui.loadTheme。
 */
object ThemePrefs {
    const val WHITE = "default"; const val BLACK = "dark"; const val GREEN = "green"
    private val _style = MutableStateFlow(WHITE)
    val style: StateFlow<String> = _style
    private fun sp(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun init(ctx: Context) {
        val s = sp(ctx).getString("dm_style", null)
            ?: if (sp(ctx).getString("theme_mode", "") == "dark") BLACK else WHITE   // 从旧版「深色模式」迁移
        _style.value = if (s == BLACK || s == GREEN) s else WHITE
    }
    fun setStyle(ctx: Context, s: String) { _style.value = s; sp(ctx).edit().putString("dm_style", s).apply() }
}

/** 一种风格的全部颜色 */
data class DmPalette(
    val accent: Color, val text: Color, val card: Color, val sel: Color, val muted: Color,
    val line: Color, val bg: Color, val chip: Color, val gradA: Color, val gradB: Color,
    val top: List<Color>, val dark: Boolean,
)

val LocalPalette = staticCompositionLocalOf { Ui.palette(ThemePrefs.WHITE) }

/** App 主题：DM 风格的配色 + Material 组件（按钮、开关、对话框）跟着配色走 */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val style by ThemePrefs.style.collectAsState()
    val p = Ui.palette(style)
    val scheme = (if (p.dark) darkColorScheme() else lightColorScheme()).copy(
        primary = p.accent, onPrimary = Color.White,
        primaryContainer = p.sel, onPrimaryContainer = p.text,
        secondaryContainer = p.sel, onSecondaryContainer = p.text,
        background = p.bg, surface = p.card, onSurface = p.text, onSurfaceVariant = p.muted,
        surfaceContainerLowest = p.card, surfaceContainerLow = p.card, surfaceContainer = p.card,
        surfaceContainerHigh = p.card, surfaceContainerHighest = p.chip,
        outline = p.line, outlineVariant = p.line,
        error = Color(0xFFD93A3A),
    )
    val activity = ctx as? androidx.activity.ComponentActivity
    LaunchedEffect(style) {
        // 顶栏是渐变色：状态栏图标用白色；底部导航键按页面底色深浅
        val t = android.graphics.Color.TRANSPARENT
        activity?.enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.dark(t),
            navigationBarStyle = if (p.dark) androidx.activity.SystemBarStyle.dark(t)
                else androidx.activity.SystemBarStyle.light(t, t))
    }
    val lang by Tr.langFlow.collectAsState()
    CompositionLocalProvider(LocalPalette provides p, LocalLang provides lang) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/** 统一配色：从当前风格取 */
object Ui {
    fun palette(style: String) = when (style) {
        ThemePrefs.BLACK -> DmPalette(
            accent = Color(0xFF4B8DFF), text = Color(0xFFE6E8EB), card = Color(0xFF1F2227), sel = Color(0xFF2A3A55),
            muted = Color(0xFF8D939C), line = Color(0xFF2E3238), bg = Color(0xFF17191D), chip = Color(0xFF2A2E34),
            gradA = Color(0xFF3B82F6), gradB = Color(0xFF6366F1),
            top = listOf(Color(0xFF24272D), Color(0xFF1C1F24)), dark = true)
        ThemePrefs.GREEN -> DmPalette(
            accent = Color(0xFF16A34A), text = Color(0xFF2B3A2E), card = Color(0xFFF8FCF6), sel = Color(0xFFDCEFDC),
            muted = Color(0xFF6B7D6E), line = Color(0xFFD6E6D2), bg = Color(0xFFEEF6EC), chip = Color(0xFFE1EEDD),
            gradA = Color(0xFF4ADE80), gradB = Color(0xFF16A34A),
            top = listOf(Color(0xFF4ADE80), Color(0xFF16A34A)), dark = false)
        else -> DmPalette(
            accent = Color(0xFF1A6EF5), text = Color(0xFF1D2129), card = Color.White, sel = Color(0xFFE3EDFF),
            muted = Color(0xFF7A808A), line = Color(0xFFE3E5E9), bg = Color(0xFFF4F5F7), chip = Color(0xFFF1F3F7),
            gradA = Color(0xFF3B82F6), gradB = Color(0xFF6366F1),
            top = listOf(Color(0xFF458FFF), Color(0xFF335CF5), Color(0xFF4D38DB)), dark = false)
    }

    private val p @Composable get() = LocalPalette.current
    val dark @Composable get() = p.dark

    val Primary @Composable get() = p.accent
    val PrimarySoft @Composable get() = p.sel
    val OnPrimarySoft @Composable get() = p.accent
    val Bg @Composable get() = p.bg
    val Card @Composable get() = p.card
    val Chip @Composable get() = p.chip
    val Ink @Composable get() = p.text
    val Sub @Composable get() = p.muted
    val Faint @Composable get() = p.muted.copy(alpha = 0.75f)
    val Line @Composable get() = p.line
    val Green @Composable get() = Color(0xFF15A35B)
    val GreenSoft @Composable get() = if (p.dark) Color(0xFF173225) else Color(0xFFE4F5EB)
    val Red @Composable get() = Color(0xFFD93A3A)
    val RedSoft @Composable get() = if (p.dark) Color(0xFF3A1D1D) else Color(0xFFFCE9E9)
    val Amber @Composable get() = Color(0xFFD98B00)
    val AmberSoft @Composable get() = if (p.dark) Color(0xFF3A2D12) else Color(0xFFFFF3DC)
    /** 主要按钮的渐变 */
    val ButtonBrush @Composable get() = Brush.linearGradient(listOf(p.gradA, p.gradB))
    /** 顶栏的渐变（左上到右下） */
    val TopBrush @Composable get() = Brush.linearGradient(p.top)

    /** 语言标签颜色 */
    fun langColor(lang: String) = when (lang) {
        "ko" -> Color(0xFF0E7C74); "zh" -> Color(0xFFC2410C); "en" -> Color(0xFF6D28D9)
        "ja" -> Color(0xFFBE185D); else -> Color(0xFF475569)
    }
}

/** App 图标（顶栏 / 关于页用）：蓝底 + 电话和文字横线 */
@Composable
fun AppIcon(size: Dp) {
    // App 图标：DM 旋涡 + 电话文字（圆形，和桌面图标一样）；垫白圆，放在渐变顶栏上也看得清
    Box(Modifier.size(size).clip(CircleShape).background(Color.White), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(R.drawable.app_logo),
            contentDescription = null, modifier = Modifier.fillMaxSize())
    }
}

/**
 * DM 风格的顶栏：渐变底色、白色文字。
 * 首页：App 图标 + 名字 v版本号，右边一排图标；里面的页面：左边白色返回箭头 + 标题。
 */
@Composable
fun DmTopBar(
    title: String, version: String? = null, onBack: (() -> Unit)? = null,
    onTitleClick: (() -> Unit)? = null, actions: @Composable RowScope.() -> Unit = {},
) {
    Row(
        Modifier.fillMaxWidth().background(Ui.TopBrush).statusBarsPadding()
            .heightIn(min = 56.dp).padding(start = if (onBack != null) 4.dp else 14.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (onBack != null) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
        } else {
            AppIcon(34.dp)
            Spacer(Modifier.width(10.dp))
        }
        Row(Modifier.weight(1f).then(if (onTitleClick != null) Modifier.clickable(onClick = onTitleClick) else Modifier),
            verticalAlignment = Alignment.Bottom) {
            Text(title, color = Color.White, fontSize = if (onBack != null) 19.sp else 20.sp,
                fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false))
            if (version != null) Text("v$version", color = Color.White.copy(alpha = 0.8f), fontSize = 12.sp,
                fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 6.dp, bottom = 3.dp))
        }
        CompositionLocalProvider(LocalContentColor provides Color.White) { actions() }
    }
}

/** 顶栏下面一排一样宽的圆角按钮（DM：全部开始 / 全部暂停 / 批量删除 这样的一排） */
@Composable
fun DmActionRow(items: List<Triple<String, Color?, () -> Unit>>) {
    Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { (label, color, onClick) ->
            val c = color ?: Ui.Primary
            Box(Modifier.weight(1f).clip(RoundedCornerShape(12.dp))
                .background(if (Ui.dark) Color(0xFF262A30) else Ui.Card)
                .border(1.dp, c.copy(alpha = if (Ui.dark) 0.33f else 0.25f), RoundedCornerShape(12.dp))
                .clickable(onClick = onClick).padding(vertical = 9.dp),
                contentAlignment = Alignment.Center) {
                Text(label, color = c, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}

/** DM 风格按钮：主要按钮是渐变色白字，次要按钮是卡片色加细边框 */
@Composable
fun DmButton(text: String, primary: Boolean = true, modifier: Modifier = Modifier,
             enabled: Boolean = true, onClick: () -> Unit) {
    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier.heightIn(min = 42.dp).clip(shape)
            .then(if (primary) Modifier.background(if (enabled) Ui.ButtonBrush else Brush.linearGradient(listOf(Ui.Sub, Ui.Sub)))
                  else Modifier.background(Ui.Card).border(1.dp, Ui.Line, shape))
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(text, color = if (primary) Color.White else Ui.Ink, fontSize = 15.sp,
            fontWeight = if (primary) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
    }
}

/** DM 风格的分组：灰色小标题 + 白色圆角卡片（细边框） */
@Composable
fun DmSection(title: String?, content: @Composable ColumnScope.() -> Unit) {
    if (title != null) Text(title, fontSize = 13.sp, color = Ui.Sub, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(start = 6.dp, top = 18.dp, bottom = 8.dp))
    else Spacer(Modifier.height(12.dp))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Ui.Card)
        .border(1.dp, if (Ui.dark) Color(0x14FFFFFF) else Color(0x0F000000), RoundedCornerShape(16.dp))
        .padding(horizontal = 10.dp, vertical = 4.dp), content = content)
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
        androidx.compose.material3.Text(ch, color = c, fontSize = (size.value * 0.42f).sp, fontWeight = FontWeight.SemiBold)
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
    val ko = Tr.langFlow.value == "ko"
    val week = if (ko) arrayOf("(일)", "(월)", "(화)", "(수)", "(목)", "(금)", "(토)")
        else arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")
    val c = Calendar.getInstance().apply { timeInMillis = dayStart }
    val sameYear = c.get(Calendar.YEAR) == Calendar.getInstance().get(Calendar.YEAR)
    val date = SimpleDateFormat(if (ko) (if (sameYear) "M월 d일" else "yyyy년 M월 d일")
        else if (sameYear) "M月d日" else "yyyy年M月d日", Locale.CHINA).format(Date(dayStart))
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
