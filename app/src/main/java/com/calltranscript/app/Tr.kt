package com.calltranscript.app

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.TextUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * 界面语言（照 DM 的 Tr）：中文 / 한국어，在设置里切换，马上生效。
 * 界面上的固定文字按词典翻译；通话内容、名字、备注、摘要不翻译（用 material3.Text 直接显示）。
 */
object Tr {
    private val _lang = MutableStateFlow("zh")
    val langFlow: StateFlow<String> = _lang
    private fun sp(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun init(ctx: Context) {
        _lang.value = sp(ctx).getString("ui_lang", null)
            ?: if (java.util.Locale.getDefault().language == "ko") "ko" else "zh"
    }
    fun lang(ctx: Context) = _lang.value
    fun setLang(ctx: Context, l: String) { _lang.value = l; sp(ctx).edit().putString("ui_lang", l).apply() }

    /** 长的词先换，避免被短词拆开；一个字的词只在整句完全一样时才换 */
    private val phrases by lazy { TrKo.MAP.keys.filter { it.length >= 2 }.sortedByDescending { it.length } }
    private val cache = HashMap<String, String>()
    private val unitRe = Regex("(\\d\\s?)([句通天条个次下])")

    fun t(s: String, lang: String = _lang.value): String {
        if (lang != "ko" || s.isEmpty() || s.none { it in '\u4e00'..'\u9fff' }) return s
        TrKo.MAP[s]?.let { return it }
        synchronized(cache) { cache[s]?.let { return it } }
        var out = s
        for (p in phrases) if (out.contains(p)) out = out.replace(p, TrKo.MAP[p]!!)
        // 数字后面的量词：3 句 → 3 문장
        out = unitRe.replace(out) { m -> m.groupValues[1] + (TrKo.UNITS[m.groupValues[2][0]] ?: m.groupValues[2]) }
        // 中文标点换成韩文习惯
        out = out.replace('，', ',').replace('。', '.').replace('：', ':').replace('（', '(').replace('）', ')')
            .replace('「', '\'').replace('」', '\'').replace('、', ',').replace('？', '?').replace('！', '!').replace('；', ';')
        synchronized(cache) { if (cache.size < 2000) cache[s] = out }
        return out
    }
}

val LocalLang = staticCompositionLocalOf { "zh" }

/**
 * 同一个包里的 Text 优先于 material3.Text（星号导入），所以界面上的文字都会经过 Tr.t 翻译。
 * 通话内容等不要翻译的文字直接写 androidx.compose.material3.Text。
 */
@Composable
fun Text(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontSize: TextUnit = TextUnit.Unspecified,
    fontStyle: FontStyle? = null,
    fontWeight: FontWeight? = null,
    fontFamily: FontFamily? = null,
    letterSpacing: TextUnit = TextUnit.Unspecified,
    textDecoration: TextDecoration? = null,
    textAlign: TextAlign? = null,
    lineHeight: TextUnit = TextUnit.Unspecified,
    overflow: TextOverflow = TextOverflow.Clip,
    softWrap: Boolean = true,
    maxLines: Int = Int.MAX_VALUE,
    minLines: Int = 1,
    onTextLayout: ((TextLayoutResult) -> Unit)? = null,
    style: TextStyle = androidx.compose.material3.LocalTextStyle.current,
) = androidx.compose.material3.Text(Tr.t(text, LocalLang.current), modifier, color, fontSize, fontStyle, fontWeight, fontFamily,
    letterSpacing, textDecoration, textAlign, lineHeight, overflow, softWrap, maxLines, minLines, onTextLayout, style)

/** 提示也翻译（代替 android.widget.Toast） */
object Toast {
    const val LENGTH_SHORT = android.widget.Toast.LENGTH_SHORT
    const val LENGTH_LONG = android.widget.Toast.LENGTH_LONG
    fun makeText(ctx: Context, text: CharSequence, duration: Int): android.widget.Toast =
        android.widget.Toast.makeText(ctx, Tr.t(text.toString()), duration)
}
