package com.calltranscript.app

import android.content.Context
import android.net.Uri
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 在线高精度识别：把通话录音交给 Google Gemini，
 * 一次完成「逐句转写原文 + 判断语言（韩/中/英）+ 翻译成中文」。
 */
object Gemini {
    private const val BASE = "https://generativelanguage.googleapis.com"
    private const val INLINE_LIMIT = 14L * 1024 * 1024   // 请求上限 20MB，base64 会变大约 1/3

    /** API 返回错误（如密钥无效、额度用完）。retryable = 稍后重试可能成功 */
    class ApiException(msg: String, val retryable: Boolean, val code: Int = 0) : IOException(msg)

    private fun sp(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun apiKey(ctx: Context): String = sp(ctx).getString("gemini_key", "")!!.trim()
    fun hasKey(ctx: Context) = apiKey(ctx).isNotEmpty()
    fun setApiKey(ctx: Context, key: String) {
        sp(ctx).edit().putString("gemini_key", key.trim()).remove("gemini_model").apply()
    }

    /**
     * 可用的 Flash 模型，按优先级排序：上次成功的模型 → 较新的 Flash → Flash-Lite → gemini-flash-latest。
     * 某个模型繁忙（503）或额度用完（429）时，自动换下一个。
     */
    private fun candidates(ctx: Context): List<String> {
        val cached = sp(ctx).getString("gemini_models", null)
        val list = if (!cached.isNullOrEmpty()) cached.split(",") else {
            val json = JSONObject(request(ctx, "GET", "$BASE/v1beta/models?pageSize=1000", null))
            val arr = json.optJSONArray("models") ?: JSONArray()
            val re = Regex("""^models/gemini-(\d+)(?:\.(\d+))?-flash(-lite)?$""")
            val found = ArrayList<Pair<Int, String>>()
            for (i in 0 until arr.length()) {
                val m = arr.getJSONObject(i)
                val methods = m.optJSONArray("supportedGenerationMethods")?.toString() ?: ""
                if (!methods.contains("generateContent")) continue
                val mm = re.find(m.getString("name")) ?: continue
                var score = mm.groupValues[1].toInt() * 100 + (mm.groupValues[2].ifEmpty { "0" }).toInt()
                if (mm.groupValues[3].isNotEmpty()) score -= 100_000      // Lite 放在最后
                found += score to m.getString("name").removePrefix("models/")
            }
            val names = found.sortedByDescending { it.first }.map { it.second }.take(6) + "gemini-flash-latest"
            sp(ctx).edit().putString("gemini_models", names.joinToString(",")).apply()
            names
        }
        val last = sp(ctx).getString("gemini_model_ok", null)
        return if (last != null && last in list) listOf(last) + (list - last) else list
    }

    /** 检查密钥是否可用（设置密钥时调用）；返回首选模型名 */
    fun test(ctx: Context): String {
        sp(ctx).edit().remove("gemini_models").remove("gemini_model_ok").apply()
        return candidates(ctx).first()
    }

    /** translate = false 时只识别原文，不翻译 */
    fun transcribe(ctx: Context, uri: Uri, translate: Boolean, onStage: (String) -> Unit): List<Segment> {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            ?: throw IOException("无法读取录音文件")
        val mime = mimeOf(ctx, uri)
        val audioPart = if (bytes.size <= INLINE_LIMIT) {
            JSONObject().put("inline_data", JSONObject()
                .put("mime_type", mime)
                .put("data", Base64.encodeToString(bytes, Base64.NO_WRAP)))
        } else {
            onStage("上传录音")
            JSONObject().put("file_data", JSONObject()
                .put("mime_type", mime)
                .put("file_uri", upload(ctx, bytes, mime)))
        }

        onStage(if (translate) "在线识别 + 翻译" else "在线识别")
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts",
                JSONArray().put(JSONObject().put("text", if (translate) PROMPT else PROMPT_ONLY)).put(audioPart))))
            .put("generation_config", JSONObject()
                .put("temperature", 0)
                .put("response_mime_type", "application/json")
                .put("response_schema", schema(translate)))
        val resp = generateWithFallback(ctx, body.toString(), onStage)

        val cand = resp.optJSONArray("candidates")?.optJSONObject(0)
            ?: throw ApiException("在线识别没有返回结果", retryable = true)
        val parts = cand.optJSONObject("content")?.optJSONArray("parts") ?: JSONArray()
        val text = buildString {
            for (i in 0 until parts.length()) {
                val p = parts.getJSONObject(i)
                if (!p.optBoolean("thought", false)) append(p.optString("text"))
            }
        }.trim()
        if (text.isEmpty()) return emptyList()
        val arr = JSONArray(text.removePrefix("```json").removeSuffix("```").trim())
        return (0 until arr.length()).mapNotNull {
            val o = arr.getJSONObject(it)
            val original = o.optString("text").trim()
            if (original.isEmpty()) return@mapNotNull null
            // 语言代码统一成两位小写（zh-CN → zh，kor → ko）
            val lang = when (val l = o.optString("lang").lowercase().trim().substringBefore('-')) {
                "kor", "korean" -> "ko"; "chi", "zho", "cmn", "chinese" -> "zh"; "eng", "english" -> "en"
                "" -> "zh"
                else -> l
            }
            val tr = o.optString("tr").trim()
            Segment(parseTime(o.optString("time")), lang, original,
                if (!translate) null else tr.ifEmpty { null })
        }
    }

    // ---------------- 内部 ----------------

    /** 依次尝试各模型；繁忙 / 额度 / 模型下线时等几秒或换下一个模型 */
    /** 纯文字请求（通话摘要用）：返回模型输出的 JSON 文字 */
    fun generateJson(ctx: Context, prompt: String, schema: JSONObject): String {
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject().put("responseMimeType", "application/json").put("responseSchema", schema))
        val r = generateWithFallback(ctx, body.toString()) {}
        return r.getJSONArray("candidates").getJSONObject(0).getJSONObject("content")
            .getJSONArray("parts").getJSONObject(0).getString("text")
    }

    private fun generateWithFallback(ctx: Context, body: String, onStage: (String) -> Unit): JSONObject {
        var lastErr: ApiException? = null
        val models = candidates(ctx)
        for ((i, model) in models.withIndex()) {
            for (attempt in 0 until 2) {
                try {
                    val r = JSONObject(request(ctx, "POST",
                        "$BASE/v1beta/models/$model:generateContent", body))
                    sp(ctx).edit().putString("gemini_model_ok", model).apply()
                    Usage.addRequest(ctx)
                    return r
                } catch (e: ApiException) {
                    lastErr = e
                    when (e.code) {
                        503, 500, 502, 504 -> {                 // 服务器繁忙：等一下再试，再不行换模型
                            if (attempt == 0) {
                                onStage("服务器繁忙，稍等重试")
                                Thread.sleep(8_000)
                                continue
                            }
                        }
                        429 -> {}                               // 这个模型额度用完：直接换模型
                        404 -> sp(ctx).edit().remove("gemini_models").apply()   // 模型下线：下次重新获取列表
                        else -> throw e                         // 密钥错误等：换模型也没用
                    }
                    break
                }
            }
            if (i + 1 < models.size) onStage("换用其他模型")
        }
        throw lastErr ?: ApiException("在线识别失败", retryable = true)
    }

    private val PROMPT = """
        这是一段电话通话录音，可能包含任何主流语言：韩语、中文（含粤语等方言）、英语、日语、越南语、泰语、俄语、法语、德语、西班牙语、葡萄牙语、意大利语、阿拉伯语、印地语、孟加拉语、乌尔都语、波斯语、土耳其语、印尼语、马来语、菲律宾语、柬埔寨语、老挝语、缅甸语、尼泊尔语、蒙古语、哈萨克语、乌兹别克语、乌克兰语、波兰语、荷兰语等，一通电话里也可能混用多种语言。
        请逐句完整转写，不要遗漏、不要概括、不要编造：
        - time：这句话开始的时间，格式 mm:ss（超过一小时用 h:mm:ss）
        - lang：这句话的语言代码（ISO 639-1 两位小写，例如 ko=韩语，zh=中文（粤语等方言也用 zh），en=英语，ja=日语，vi=越南语，th=泰语，ru=俄语）
        - text：用原来的语言逐字写出这句话（中文用简体中文）
        - tr：翻译。如果这句是中文，翻译成自然通顺的韩语；如果是其他任何语言（韩语、英语、日语、越南语等所有语言），都翻译成自然通顺的简体中文
        按时间顺序输出。如果录音里没有人说话，返回空数组 []。
    """.trimIndent()

    private val PROMPT_ONLY = """
        这是一段电话通话录音，可能包含任何主流语言：韩语、中文（含粤语等方言）、英语、日语、越南语、泰语、俄语、法语、德语、西班牙语、葡萄牙语、意大利语、阿拉伯语、印地语、孟加拉语、乌尔都语、波斯语、土耳其语、印尼语、马来语、菲律宾语、柬埔寨语、老挝语、缅甸语、尼泊尔语、蒙古语、哈萨克语、乌兹别克语、乌克兰语、波兰语、荷兰语等，一通电话里也可能混用多种语言。
        请逐句完整转写，不要遗漏、不要概括、不要编造，也不要翻译：
        - time：这句话开始的时间，格式 mm:ss（超过一小时用 h:mm:ss）
        - lang：这句话的语言代码（ISO 639-1 两位小写，例如 ko=韩语，zh=中文（粤语等方言也用 zh），en=英语，ja=日语，vi=越南语，th=泰语，ru=俄语）
        - text：用原来的语言逐字写出这句话（中文用简体中文）
        按时间顺序输出。如果录音里没有人说话，返回空数组 []。
    """.trimIndent()

    private fun schema(translate: Boolean): JSONObject {
        val props = JSONObject()
            .put("time", JSONObject().put("type", "STRING"))
            .put("lang", JSONObject().put("type", "STRING"))
            .put("text", JSONObject().put("type", "STRING"))
        val required = JSONArray().put("time").put("lang").put("text")
        if (translate) {
            props.put("tr", JSONObject().put("type", "STRING"))
            required.put("tr")
        }
        return JSONObject().put("type", "ARRAY").put("items",
            JSONObject().put("type", "OBJECT").put("properties", props).put("required", required))
    }

    fun mimeOf(ctx: Context, uri: Uri): String {
        val t = ctx.contentResolver.getType(uri) ?: ""
        val name = uri.lastPathSegment ?: ""
        return when {
            t.contains("mp4") || t.contains("m4a") || name.endsWith(".m4a") -> "audio/m4a"
            t.contains("mpeg") || t.contains("mp3") -> "audio/mp3"
            t.contains("amr") -> "audio/amr"
            t.startsWith("audio/") -> t
            else -> "audio/m4a"
        }
    }

    private fun parseTime(s: String): Long {
        val p = s.trim().split(":").mapNotNull { it.trim().toDoubleOrNull() }
        val sec = when (p.size) {
            3 -> p[0] * 3600 + p[1] * 60 + p[2]
            2 -> p[0] * 60 + p[1]
            1 -> p[0]
            else -> 0.0
        }
        return (sec * 1000).toLong()
    }

    /** Files API 可续传上传（录音大于 14MB 时） */
    private fun upload(ctx: Context, bytes: ByteArray, mime: String): String {
        val start = open(ctx, "POST", "$BASE/upload/v1beta/files").apply {
            setRequestProperty("X-Goog-Upload-Protocol", "resumable")
            setRequestProperty("X-Goog-Upload-Command", "start")
            setRequestProperty("X-Goog-Upload-Header-Content-Length", bytes.size.toString())
            setRequestProperty("X-Goog-Upload-Header-Content-Type", mime)
            setRequestProperty("Content-Type", "application/json")
            doOutput = true
            outputStream.use { it.write("""{"file":{"display_name":"call"}}""".toByteArray()) }
        }
        check(start)
        val uploadUrl = start.getHeaderField("x-goog-upload-url")
            ?: throw ApiException("上传失败（没有上传地址）", retryable = true)
        start.disconnect()

        val up = (URL(uploadUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = 20_000; readTimeout = 300_000
            setRequestProperty("X-Goog-Upload-Offset", "0")
            setRequestProperty("X-Goog-Upload-Command", "upload, finalize")
            setFixedLengthStreamingMode(bytes.size)
            doOutput = true
            outputStream.use { it.write(bytes) }
        }
        val file = JSONObject(check(up)).getJSONObject("file")
        val name = file.getString("name")
        var state = file.optString("state")
        var tries = 0
        while (state == "PROCESSING" && tries++ < 60) {      // 等文件处理好，最多约 2 分钟
            Thread.sleep(2000)
            state = JSONObject(request(ctx, "GET", "$BASE/v1beta/$name", null)).optString("state")
        }
        if (state == "FAILED") throw ApiException("录音上传后处理失败", retryable = false)
        return file.getString("uri")
    }

    private fun open(ctx: Context, method: String, url: String) =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 600_000   // 长录音识别可能需要几分钟
            setRequestProperty("x-goog-api-key", apiKey(ctx))
        }

    private fun request(ctx: Context, method: String, url: String, body: String?): String {
        val c = open(ctx, method, url)
        if (body != null) {
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body.toByteArray()) }
        }
        return check(c).also { c.disconnect() }
    }

    /** 读取响应；出错时转成中文提示 */
    private fun check(c: HttpURLConnection): String {
        val code = c.responseCode
        if (code in 200..299) return c.inputStream.bufferedReader().use { it.readText() }
        val err = c.errorStream?.bufferedReader()?.use { it.readText() } ?: ""
        val msg = runCatching { JSONObject(err).getJSONObject("error").getString("message") }
            .getOrDefault(err.take(200))
        throw when (code) {
            400 -> if (msg.contains("API key", true))
                ApiException("API 密钥无效，请检查后重新填写", false, code)
                else ApiException("请求有误：$msg", false, code)
            401, 403 -> ApiException("API 密钥无效或没有权限，请检查后重新填写", false, code)
            404 -> ApiException("模型不可用：$msg", true, code)
            429 -> ApiException("在线识别额度暂时用完", true, code)
            500, 502, 503, 504 -> ApiException("Google 服务器繁忙（$code）", true, code)
            else -> ApiException("在线服务出错（$code）：$msg", true, code)
        }
    }
}
