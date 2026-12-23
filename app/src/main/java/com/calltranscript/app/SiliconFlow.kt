package com.calltranscript.app

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 国内免费识别：硅基流动 SiliconFlow 的 SenseVoiceSmall 语音转文字（国内网络可直接使用）。
 * 只识别、不翻译；接口只返回整段文字，App 按标点切成句子，按字数估算每句的时间点。
 */
object SiliconFlow {
    private const val BASE = "https://api.siliconflow.cn/v1"
    private val MODELS = listOf("FunAudioLLM/SenseVoiceSmall", "TeleAI/TeleSpeechASR")
    private const val MAX_BYTES = 50L * 1024 * 1024        // 接口限制：50MB、1 小时

    private fun sp(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun apiKey(ctx: Context): String = sp(ctx).getString("sf_key", "")!!.trim()
    fun hasKey(ctx: Context) = apiKey(ctx).isNotEmpty()
    fun setApiKey(ctx: Context, key: String) = sp(ctx).edit().putString("sf_key", key.trim()).apply()

    /** 检查密钥是否可用 */
    fun test(ctx: Context): String {
        val c = (URL("$BASE/models?type=audio").openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 30_000
            setRequestProperty("Authorization", "Bearer ${apiKey(ctx)}")
        }
        check(c)
        return "SenseVoiceSmall"
    }

    fun transcribe(ctx: Context, uri: Uri, durationMs: Long, onStage: (String) -> Unit): List<Segment> {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("无法读取录音文件")
        if (bytes.size > MAX_BYTES) throw Gemini.ApiException("录音文件超过 50MB，国内免费识别不支持", false)
        if (durationMs > 3_600_000) throw Gemini.ApiException("录音超过 1 小时，国内免费识别不支持", false)
        val mime = Gemini.mimeOf(ctx, uri)
        val ext = mime.substringAfter("audio/").replace("mpeg", "mp3")

        var lastErr: Gemini.ApiException? = null
        for (model in MODELS) {
            onStage("上传并识别（国内免费）")
            try {
                val text = upload(ctx, bytes, "call.$ext", mime, model)
                Usage.addRequest(ctx)
                return toSegments(clean(text), durationMs)
            } catch (e: Gemini.ApiException) {
                lastErr = e
                if (e.code in listOf(400, 401, 403)) throw e   // 密钥问题：换模型也没用
            }
        }
        throw lastErr ?: Gemini.ApiException("识别失败", true)
    }

    /** 免费的文字模型（通话摘要用），第一个不行换下一个 */
    private val CHAT_MODELS = listOf("Qwen/Qwen2.5-7B-Instruct", "THUDM/glm-4-9b-chat", "Qwen/Qwen3-8B")

    fun chatJson(ctx: Context, prompt: String): String {
        var lastErr: Exception? = null
        for (model in CHAT_MODELS) {
            try {
                val body = org.json.JSONObject().put("model", model)
                    .put("messages", org.json.JSONArray().put(org.json.JSONObject().put("role", "user").put("content", prompt)))
                    .put("response_format", org.json.JSONObject().put("type", "json_object"))
                    .put("enable_thinking", false)
                val c = (URL("$BASE/chat/completions").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"; connectTimeout = 15_000; readTimeout = 120_000; doOutput = true
                    setRequestProperty("Authorization", "Bearer ${apiKey(ctx)}")
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                }
                c.outputStream.use { it.write(body.toString().toByteArray()) }
                val r = org.json.JSONObject(check(c))
                Usage.addRequest(ctx)
                return r.getJSONArray("choices").getJSONObject(0).getJSONObject("message").getString("content")
            } catch (e: Gemini.ApiException) {
                lastErr = e
                if (e.code in listOf(401, 403)) throw e
            }
        }
        throw lastErr ?: Gemini.ApiException("生成摘要失败", true)
    }

    private fun upload(ctx: Context, bytes: ByteArray, name: String, mime: String, model: String): String {
        val boundary = "----CallTranscript${System.nanoTime()}"
        val head = buildString {
            append("--$boundary\r\n")
            append("Content-Disposition: form-data; name=\"model\"\r\n\r\n$model\r\n")
            append("--$boundary\r\n")
            append("Content-Disposition: form-data; name=\"file\"; filename=\"$name\"\r\n")
            append("Content-Type: $mime\r\n\r\n")
        }.toByteArray()
        val tail = "\r\n--$boundary--\r\n".toByteArray()
        val c = (URL("$BASE/audio/transcriptions").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000; readTimeout = 600_000
            doOutput = true
            setRequestProperty("Authorization", "Bearer ${apiKey(ctx)}")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
            setFixedLengthStreamingMode(head.size + bytes.size + tail.size)
        }
        c.outputStream.use { it.write(head); it.write(bytes); it.write(tail) }
        return JSONObject(check(c)).optString("text")
    }

    /** 去掉 SenseVoice 可能带的标签，例如 <|zh|><|NEUTRAL|><|Speech|> 和事件表情 */
    private fun clean(t: String) = t.replace(Regex("<\\|[^|]*\\|>"), "")
        .replace(Regex("[🎼👏😀😭🤧😷❓😊😔😡😰🤢😮]"), "")
        .trim()

    /** 按标点切句；按字数比例估算每句开始时间（用来点句子播放） */
    private fun toSegments(text: String, durationMs: Long): List<Segment> {
        if (text.isBlank()) return emptyList()
        val parts = Regex("[^。！？!?.；;\\n]+[。！？!?.；;]*").findAll(text)
            .map { it.value.trim() }.filter { it.isNotEmpty() }.toList()
        val total = parts.sumOf { it.length }.coerceAtLeast(1)
        var acc = 0
        return parts.map { p ->
            val offset = durationMs * acc / total
            acc += p.length
            Segment(offset, detectLang(p), p)
        }
    }

    /** 按文字判断语言：韩文字母 → 韩，日文假名 → 日，汉字 → 中，拉丁字母 → 英 */
    private fun detectLang(s: String): String {
        var ko = 0; var ja = 0; var zh = 0; var latin = 0; var other = 0
        for (ch in s) {
            when (Character.UnicodeBlock.of(ch)) {
                Character.UnicodeBlock.HANGUL_SYLLABLES, Character.UnicodeBlock.HANGUL_JAMO,
                Character.UnicodeBlock.HANGUL_COMPATIBILITY_JAMO -> ko++
                Character.UnicodeBlock.HIRAGANA, Character.UnicodeBlock.KATAKANA -> ja++
                Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS -> zh++
                Character.UnicodeBlock.BASIC_LATIN -> if (ch.isLetter()) latin++
                Character.UnicodeBlock.THAI -> other += 1000
                Character.UnicodeBlock.CYRILLIC -> other += 2000
                else -> {}
            }
        }
        return when {
            other >= 2000 -> "ru"
            other >= 1000 -> "th"
            ko > 0 && ko >= zh -> "ko"
            ja > 0 -> "ja"
            zh > 0 -> "zh"
            latin > 0 -> "en"
            else -> "zh"
        }
    }

    private fun check(c: HttpURLConnection): String {
        val code = c.responseCode
        if (code in 200..299) return c.inputStream.bufferedReader().use { it.readText() }
        val err = c.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
        val msg = runCatching { JSONObject(err).optString("message") }.getOrNull()?.ifEmpty { null } ?: err.take(200)
        throw when (code) {
            401, 403 -> Gemini.ApiException("硅基流动密钥无效或未实名认证，请检查后重新填写", false, code)
            400, 413 -> Gemini.ApiException("录音格式或大小不支持：$msg", false, code)
            429 -> Gemini.ApiException("请求太频繁，稍后会自动重试", true, code)
            500, 502, 503, 504 -> Gemini.ApiException("硅基流动服务器繁忙（$code）", true, code)
            else -> Gemini.ApiException("识别服务出错（$code）：$msg", true, code)
        }
    }
}

/** 识别服务选择：Gemini（识别 + 翻译，国外）/ 硅基流动（只识别，国内免费） */
object Engine {
    const val GEMINI = "gemini"
    const val SILICON = "siliconflow"

    fun provider(ctx: Context): String =
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getString("engine", GEMINI) ?: GEMINI
    fun setProvider(ctx: Context, p: String) =
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putString("engine", p).apply()

    fun label(p: String) = if (p == SILICON) "硅基流动（国内免费，只识别）" else "Google Gemini（识别 + 翻译）"
    fun hasKey(ctx: Context) = if (provider(ctx) == SILICON) SiliconFlow.hasKey(ctx) else Gemini.hasKey(ctx)
    fun canTranslate(ctx: Context) = provider(ctx) == GEMINI

    fun transcribe(ctx: Context, uri: Uri, translate: Boolean, durationMs: Long, onStage: (String) -> Unit) =
        if (provider(ctx) == SILICON) SiliconFlow.transcribe(ctx, uri, durationMs, onStage)
        else Gemini.transcribe(ctx, uri, translate, onStage)
}
