package com.flirty.ime

import android.content.Context
import android.os.Environment
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

data class AiConfig(
    val server: String,
    val port: String,
    val apiKey: String,
    val model: String,
    val temperature: Float,
    val flirtLevel: Int,
    val persona: String = "default"
) {
    fun isConfigured(): Boolean = server.isNotBlank()

    /** 根据服务器地址与可选端口拼出完整的 OpenAI 兼容 /v1/chat/completions 地址。 */
    fun resolvedUrl(): String {
        val raw = server.trim().trimEnd('/')
        if (raw.isEmpty()) return ""
        val withScheme = if (raw.startsWith("http://") || raw.startsWith("https://")) {
            raw
        } else {
            if (port.isNotBlank()) "http://$raw" else "https://$raw"
        }
        val schemeIdx = withScheme.indexOf("://")
        val afterScheme = withScheme.substring(schemeIdx + 3)
        val slashIdx = afterScheme.indexOf('/')
        val hostPart = if (slashIdx >= 0) afterScheme.substring(0, slashIdx) else afterScheme
        val pathPart = if (slashIdx >= 0) afterScheme.substring(slashIdx) else ""

        val p = port.trim()
        val finalHost = if (p.isNotEmpty() && !hostPart.contains(':')) {
            "$hostPart:$p"
        } else {
            hostPart
        }
        val versionedPathRegex = Regex(".*/(v\\d+(?:beta|alpha)?|openai)$", RegexOption.IGNORE_CASE)
        val finalPath = when {
            pathPart.contains("/chat/completions") -> pathPart
            pathPart.isEmpty() -> "/v1/chat/completions"
            versionedPathRegex.matches(pathPart) -> "$pathPart/chat/completions"
            else -> "$pathPart/v1/chat/completions"
        }
        return "${withScheme.substring(0, schemeIdx + 3)}$finalHost$finalPath"
    }

    /** 根据当前配置推导出 OpenAI 兼容的 /v1/models 列表地址。 */
    fun resolvedModelsUrl(): String {
        val chatUrl = resolvedUrl()
        if (chatUrl.isEmpty()) return ""
        return when {
            chatUrl.endsWith("/chat/completions") -> chatUrl.removeSuffix("/chat/completions") + "/models"
            chatUrl.endsWith("/v1") -> "$chatUrl/models"
            else -> chatUrl.trimEnd('/') + "/models"
        }
    }
}

/**
 * AI 客户端：统一管理配置读写、3 条多风格回复生成、当前输入润色、连接测试。
 */
object AiClient {

    const val PREFS_NAME = "flirty_ime_prefs"
    const val DEFAULT_MODEL = "qwen4-35b-a3b-unbound-balanced"

    private val activeConns = ConcurrentHashMap<String, HttpURLConnection>()
    private val cancelledTags = ConcurrentHashMap.newKeySet<String>()

    /** 主动取消指定 tag 的在途 AI 请求，立刻断开底层网络连接。 */
    fun cancelRequest(tag: String) {
        cancelledTags.add(tag)
        val conn = activeConns.remove(tag)
        if (conn != null) {
            Thread {
                try {
                    conn.disconnect()
                } catch (_: Throwable) {
                }
            }.start()
        }
    }

    val PERSONAS: List<Pair<String, String>> = listOf(
        "default" to "默认自然",
        "warm" to "幽默暖男",
        "cool" to "高冷拉扯",
        "sweet" to "甜妹撒娇",
        "work" to "职场高情商",
        "sanlian" to "三联随笔"
    )

    fun personaLabel(key: String): String =
        PERSONAS.firstOrNull { it.first == key }?.second ?: "默认自然"

    fun personaPrompt(key: String): String = when (key) {
        "warm" -> "人设：幽默暖男，体贴细心、风趣松弛、让人有安全感"
        "cool" -> "人设：高冷拉扯，克制简短、若即若离、带一点反差感和掌控感"
        "sweet" -> "人设：甜妹撒娇，可爱软萌、语气轻快、带点俏皮依赖感"
        "work" -> "人设：职场高情商，得体礼貌、分寸感强、沟通舒服又专业"
        "sanlian" -> "人设：三联作家贝小戎的口气——博学而从容，爱顺手引一本书、一个典故、一段生活小事，把大事讲成平淡比喻，温和幽默带一点自嘲，收尾有人文暖意，不掉书袋不说教"
        else -> "人设：自然真实的日常微信聊天语气"
    }

    fun setPersona(context: Context, persona: String) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString("ai_persona", persona).apply()
    }

    fun flirtLevelLabel(level: Int): String = when (level.coerceIn(1, 5)) {
        1 -> "1 · 礼貌克制（自然友好）"
        2 -> "2 · 温柔微甜（轻度暖心）"
        3 -> "3 · 幽默拉扯（俏皮推拉）"
        4 -> "4 · 暧昧升温（明显心动）"
        5 -> "5 · 直球高糖（热烈撩人）"
        else -> "3 · 幽默拉扯（俏皮推拉）"
    }

    fun flirtLevelPrompt(level: Int): String = when (level.coerceIn(1, 5)) {
        1 -> "礼貌克制、自然友好、不油腻"
        2 -> "温柔微甜、带一点关心和好感"
        3 -> "幽默俏皮、轻微拉扯推拉、自然不油腻"
        4 -> "明显暧昧、让人心动、带点撒娇或偏爱感"
        5 -> "直球高糖、热烈撩人、毫不掩饰喜欢"
        else -> "幽默俏皮、轻微拉扯推拉"
    }

    fun loadConfig(context: Context): AiConfig {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        var server = prefs.getString("ai_server", "").orEmpty().trim()
        var port = prefs.getString("ai_port", "").orEmpty().trim()
        var key = prefs.getString("ai_key", "").orEmpty().trim()
        var model = prefs.getString("ai_model", DEFAULT_MODEL).orEmpty().trim().ifEmpty { DEFAULT_MODEL }
        val temp = try {
            prefs.getFloat("ai_temp", 0.85f)
        } catch (_: ClassCastException) {
            (prefs.all["ai_temp"] as? Number)?.toFloat() ?: 0.85f
        }.coerceIn(0f, 1.5f)
        val flirtLevel = prefs.getInt("ai_flirt_level", 3).coerceIn(1, 5)
        val persona = prefs.getString("ai_persona", "default").orEmpty().ifEmpty { "default" }

        // 若设置页尚未填写，自动兜底读取 flirt_ai.conf（兼容旧配置方式）
        if (server.isEmpty() || key.isEmpty()) {
            val fileConf = loadLegacyConfFile(context)
            if (fileConf != null) {
                if (server.isEmpty()) server = fileConf.first
                if (key.isEmpty()) key = fileConf.second
                if (model == DEFAULT_MODEL && fileConf.third.isNotEmpty()) model = fileConf.third
            }
        }
        return AiConfig(server, port, key, model, temp, flirtLevel, persona)
    }

    fun saveConfig(context: Context, cfg: AiConfig) {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString("ai_server", cfg.server.trim())
            .putString("ai_port", cfg.port.trim())
            .putString("ai_key", cfg.apiKey.trim())
            .putString("ai_model", cfg.model.trim().ifEmpty { DEFAULT_MODEL })
            .putFloat("ai_temp", cfg.temperature.coerceIn(0f, 1.5f))
            .putInt("ai_flirt_level", cfg.flirtLevel.coerceIn(1, 5))
            .putString("ai_persona", cfg.persona.ifEmpty { "default" })
            .apply()
    }

    private fun loadLegacyConfFile(context: Context): Triple<String, String, String>? {
        val sd = try {
            Environment.getExternalStorageDirectory()
        } catch (_: Throwable) {
            null
        }
        val candidates = listOfNotNull(
            File(context.filesDir, "flirt_ai.conf"),
            context.getExternalFilesDir(null)?.let { File(it, "flirt_ai.conf") },
            sd?.let { File(it, "Download/DSH-Go/flirt_ai.conf") },
            sd?.let { File(it, "Download/flirt_ai.conf") }
        )
        val file = candidates.firstOrNull { it.exists() && it.canRead() } ?: return null
        return try {
            val content = file.readText()
            var url = ""
            var key = ""
            var model = ""
            for (line in content.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                val eq = trimmed.indexOf('=')
                if (eq <= 0) continue
                val k = trimmed.substring(0, eq).trim()
                val v = trimmed.substring(eq + 1).trim()
                when (k) {
                    "url" -> url = v
                    "key" -> key = v
                    "model" -> model = v
                }
            }
            if (url.isNotEmpty() && key.isNotEmpty()) Triple(url, key, model) else null
        } catch (_: Throwable) {
            null
        }
    }

    /** 一次生成 3 条不同风格的回复候选（温柔 / 幽默 / 直球）。 */
    fun generateReplies(
        cfg: AiConfig,
        otherText: String,
        cancelTag: String? = null
    ): Pair<List<Pair<String, String>>, String?> {
        val tone = flirtLevelPrompt(cfg.flirtLevel)
        val role = personaPrompt(cfg.persona)
        val prompt = """
            对方发来消息：「$otherText」
            $role。
            请按「$tone」（撩骚程度 ${cfg.flirtLevel}/5）的尺度，给出 3 条不同风格的中文回复，每条不超过 30 字，自然像真人微信聊天，不要解释、不要加引号、不要序号。
            严格按以下 3 行格式输出：
            温柔|回复内容
            幽默|回复内容
            直球|回复内容
        """.trimIndent()
        val (raw, err) = callChat(cfg, prompt, maxTokens = 800, cancelTag = cancelTag)
        if (raw == null) return emptyList<Pair<String, String>>() to err
        val parsed = parseThreeOptions(raw, listOf("温柔", "幽默", "直球"))
        return if (parsed.isNotEmpty()) parsed to null else emptyList<Pair<String, String>>() to "AI 返回解析为空"
    }

    /** 一键润色用户当前输入框里的话，返回 3 条升级版候选。 */
    fun polishDraft(
        cfg: AiConfig,
        draft: String,
        cancelTag: String? = null
    ): Pair<List<Pair<String, String>>, String?> {
        val tone = flirtLevelPrompt(cfg.flirtLevel)
        val role = personaPrompt(cfg.persona)
        val prompt = """
            我准备给对方发这句话：「$draft」
            $role。
            请保留原意，按「$tone」（撩骚程度 ${cfg.flirtLevel}/5）的尺度，帮我润色改写成 3 个更好听、更有情商的版本，每条不超过 35 字，不要解释、不要加引号、不要序号。
            严格按以下 3 行格式输出：
            高情商|改写内容
            幽默|改写内容
            暧昧|改写内容
        """.trimIndent()
        val (raw, err) = callChat(cfg, prompt, maxTokens = 800, cancelTag = cancelTag)
        if (raw == null) return emptyList<Pair<String, String>>() to err
        val parsed = parseThreeOptions(raw, listOf("高情商", "幽默", "暧昧"))
        return if (parsed.isNotEmpty()) parsed to null else emptyList<Pair<String, String>>() to "AI 返回解析为空"
    }

    /** 扩写：把草稿扩展成 3 个更丰满的版本。 */
    fun expandDraft(
        cfg: AiConfig,
        draft: String,
        cancelTag: String? = null
    ): Pair<List<Pair<String, String>>, String?> {
        val tone = flirtLevelPrompt(cfg.flirtLevel)
        val role = personaPrompt(cfg.persona)
        val prompt = """
            我准备给对方发这句话：「$draft」
            $role。
            请保留原意，按「$tone」（撩骚程度 ${cfg.flirtLevel}/5）的尺度，把这句话扩写成 3 个更丰满、更有画面感的版本，每条 50～80 字，不要解释、不要加引号、不要序号。
            严格按以下 3 行格式输出：
            俏皮|扩写内容
            深情|扩写内容
            暧昧|扩写内容
        """.trimIndent()
        val (raw, err) = callChat(cfg, prompt, maxTokens = 800, cancelTag = cancelTag)
        if (raw == null) return emptyList<Pair<String, String>>() to err
        val parsed = parseThreeOptions(raw, listOf("俏皮", "深情", "暧昧"))
        return if (parsed.isNotEmpty()) parsed to null else emptyList<Pair<String, String>>() to "扩写结果解析为空"
    }

    /** 缩写：把草稿压缩成 3 个更短更有力的版本。 */
    fun shortenDraft(
        cfg: AiConfig,
        draft: String,
        cancelTag: String? = null
    ): Pair<List<Pair<String, String>>, String?> {
        val tone = flirtLevelPrompt(cfg.flirtLevel)
        val role = personaPrompt(cfg.persona)
        val prompt = """
            我准备给对方发这句话：「$draft」
            $role。
            请保留原意，按「$tone」（撩骚程度 ${cfg.flirtLevel}/5）的尺度，把这句话压缩成 3 个不超过 12 字的短版本，要短而有力，不要解释、不要加引号、不要序号。
            严格按以下 3 行格式输出：
            精简|缩写内容
            高冷|缩写内容
            俏皮|缩写内容
        """.trimIndent()
        val (raw, err) = callChat(cfg, prompt, maxTokens = 800, cancelTag = cancelTag)
        if (raw == null) return emptyList<Pair<String, String>>() to err
        val parsed = parseThreeOptions(raw, listOf("精简", "高冷", "俏皮"))
        return if (parsed.isNotEmpty()) parsed to null else emptyList<Pair<String, String>>() to "缩写结果解析为空"
    }

    /** 上下文续写：以输入框现有文字为上文，续写 3 个不同走向的后续。 */
    fun continueDraft(
        cfg: AiConfig,
        draft: String,
        cancelTag: String? = null
    ): Pair<List<Pair<String, String>>, String?> {
        val tail = if (draft.length > 120) draft.takeLast(120) else draft
        val tone = flirtLevelPrompt(cfg.flirtLevel)
        val role = personaPrompt(cfg.persona)
        val prompt = """
            我正在输入框里写这句话，写到一半：「$tail」
            $role。
            请接着这句话的语境和语气往下续写，按「$tone」（撩骚程度 ${cfg.flirtLevel}/5）的尺度，给出 3 个不同走向的后续（每条 20～40 字，只给续写部分，不要重复上文），不要解释、不要加引号、不要序号。
            严格按以下 3 行格式输出：
            顺势|续写内容
            反转|续写内容
            暧昧|续写内容
        """.trimIndent()
        val (raw, err) = callChat(cfg, prompt, maxTokens = 800, cancelTag = cancelTag)
        if (raw == null) return emptyList<Pair<String, String>>() to err
        val parsed = parseThreeOptions(raw, listOf("顺势", "反转", "暧昧"))
        return if (parsed.isNotEmpty()) parsed to null else emptyList<Pair<String, String>>() to "续写结果解析为空"
    }

    /** 按场景分类、人设与撩度动态生成一批新鲜情话（每条一行，去重返回）。 */
    fun generateFlirtPhrases(
        cfg: AiConfig,
        category: String,
        contextText: String = "",
        count: Int = 5,
        cancelTag: String? = null
    ): Pair<List<String>, String?> {
        val tone = flirtLevelPrompt(cfg.flirtLevel)
        val role = personaPrompt(cfg.persona)
        val ctxHint = if (contextText.isNotBlank()) {
            "对方刚发来：「${contextText.trim().take(80)}」，请顺着这句话的语境来写。\n"
        } else {
            ""
        }
        val prompt = """
            $role。
            ${ctxHint}请围绕「$category」这个聊天场景，按「$tone」（撩骚程度 ${cfg.flirtLevel}/5）的尺度，新写 $count 条新鲜、自然、不撞梗的中文聊天句子。
            要求：
            1. 每条 10～35 字，像真人发微信，不要油腻、不要说教。
            2. 每行输出 1 条，一共 $count 行；不要编号、不要加引号、不要解释或标题。
        """.trimIndent()
        val (raw, err) = callChat(cfg, prompt, maxTokens = 800, cancelTag = cancelTag)
        if (raw == null) return emptyList<String>() to err
        val lines = raw.lines()
            .map { line ->
                line.trim()
                    .replace(Regex("^([0-9]+[.、)）]|[-•*]+)\\s*"), "")
                    .trim('"', '\'', '“', '”', '「', '」', ' ')
            }
            .filter { it.length in 4..80 }
            .distinct()
            .take(count)
        return if (lines.isNotEmpty()) lines to null else emptyList<String>() to "AI 生成情话解析为空"
    }

    /** 一键中英互译（自动判断中译英或英译中），返回 3 条不同语气译文。 */
    fun translateDraft(
        cfg: AiConfig,
        draft: String,
        cancelTag: String? = null
    ): Pair<List<Pair<String, String>>, String?> {
        val cjkCount = draft.count { it in '\u4e00'..'\u9fff' }
        val toEnglish = cjkCount * 2 >= draft.length.coerceAtLeast(1) || cjkCount >= 2
        val prompt = if (toEnglish) {
            """
                请把下面这句中文翻译成自然地道的英文，给出 3 种不同语气版本，不要解释、不要加引号、不要序号：
                「$draft」
                严格按以下 3 行格式输出：
                口语|英文译文
                礼貌|英文译文
                简洁|英文译文
            """.trimIndent()
        } else {
            """
                请把下面这句英文翻译成自然地道的中文，给出 3 种不同语气版本，不要解释、不要加引号、不要序号：
                「$draft」
                严格按以下 3 行格式输出：
                口语|中文译文
                礼貌|中文译文
                简洁|中文译文
            """.trimIndent()
        }
        val (raw, err) = callChat(cfg, prompt, maxTokens = 800, cancelTag = cancelTag)
        if (raw == null) return emptyList<Pair<String, String>>() to err
        val parsed = parseThreeOptions(raw, listOf("口语", "礼貌", "简洁"))
        return if (parsed.isNotEmpty()) parsed to null else emptyList<Pair<String, String>>() to "翻译结果解析为空"
    }

    /** 截屏识图生成 3 条不同风格的回复候选（OpenAI Vision 多模态格式）。 */
    fun generateRepliesFromImage(
        cfg: AiConfig,
        base64Jpeg: String
    ): Pair<List<Pair<String, String>>, String?> {
        val tone = flirtLevelPrompt(cfg.flirtLevel)
        val role = personaPrompt(cfg.persona)
        val prompt = """
            这是一张手机聊天截屏。请结合上下文，重点针对对方（通常在左侧气泡）最新发来的消息，按以下要求回复：
            $role。
            请按「$tone」（撩骚程度 ${cfg.flirtLevel}/5）的尺度，给出 3 条不同风格的中文回复，每条不超过 30 字，自然像真人微信聊天，不要解释、不要加引号、不要序号。
            严格按以下 3 行格式输出：
            温柔|回复内容
            幽默|回复内容
            直球|回复内容
        """.trimIndent()
        val contentArr = JSONArray()
            .put(JSONObject().put("type", "text").put("text", prompt))
            .put(
                JSONObject()
                    .put("type", "image_url")
                    .put(
                        "image_url",
                        JSONObject().put("url", "data:image/jpeg;base64,$base64Jpeg")
                    )
            )
        val (raw, err) = callChatContent(cfg, contentArr, maxTokens = 900)
        if (raw == null) return emptyList<Pair<String, String>>() to err
        val parsed = parseThreeOptions(raw, listOf("温柔", "幽默", "直球"))
        return if (parsed.isNotEmpty()) parsed to null else emptyList<Pair<String, String>>() to "AI 识图返回解析为空"
    }

    /** 从 OpenAI 兼容服务端拉取可用模型列表（GET /v1/models）。 */
    fun fetchModels(cfg: AiConfig): Pair<List<String>, String?> {
        val urlStr = cfg.resolvedModelsUrl()
        if (urlStr.isEmpty()) return emptyList<String>() to "请先填写服务器地址"
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10000
                readTimeout = 15000
                if (cfg.apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${cfg.apiKey}")
                }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bodyText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                return emptyList<String>() to "获取模型失败 (HTTP $code)"
            }
            val root = JSONObject(bodyText)
            val ids = LinkedHashSet<String>()
            val dataArr = root.optJSONArray("data")
            if (dataArr != null) {
                for (i in 0 until dataArr.length()) {
                    val item = dataArr.optJSONObject(i)
                    val id = item?.optString("id", "").orEmpty().trim()
                    if (id.isNotEmpty()) ids.add(id)
                }
            }
            val modelsArr = root.optJSONArray("models")
            if (modelsArr != null) {
                for (i in 0 until modelsArr.length()) {
                    val item = modelsArr.optJSONObject(i)
                    val id = item?.optString("id", "").orEmpty().ifEmpty {
                        item?.optString("name", "").orEmpty()
                    }.trim()
                    if (id.isNotEmpty()) ids.add(id)
                }
            }
            if (ids.isNotEmpty()) ids.toList() to null
            else emptyList<String>() to "服务端未返回模型列表"
        } catch (e: Throwable) {
            emptyList<String>() to "获取模型异常: ${e.javaClass.simpleName} ${e.message.orEmpty().take(40)}"
        } finally {
            conn?.disconnect()
        }
    }

    /** 测试 AI 连接是否正常。 */
    fun testConnection(cfg: AiConfig): Pair<Boolean, String> {
        if (!cfg.isConfigured()) return false to "请先填写服务器地址"
        val (raw, err) = callChat(cfg, "只回复两个字：正常", maxTokens = 200)
        return if (raw != null) {
            true to "连接成功（模型回复：${raw.take(20)}）"
        } else {
            false to (err ?: "连接失败")
        }
    }

    /** 剥离思考型模型输出中的 <think>...</think>；若因 token 耗尽未闭合，亦截断未完成推理避免泄露。 */
    private fun stripThinkingTags(raw: String): String {
        var s = Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE).replace(raw, "")
        val unclosedIdx = s.indexOf("<think>", ignoreCase = true)
        if (unclosedIdx >= 0) {
            s = s.substring(0, unclosedIdx)
        }
        return s.trim()
    }

    private fun parseThreeOptions(raw: String, defaultLabels: List<String>): List<Pair<String, String>> {
        val stripped = stripThinkingTags(raw)
        val lines = stripped.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        val out = ArrayList<Pair<String, String>>(3)
        for ((idx, line) in lines.withIndex()) {
            if (out.size >= 3) break
            val cleaned = line.replace(Regex("^[0-9]+[.、\\s]+"), "")
            val sep = cleaned.indexOfFirst { it == '|' || it == '｜' }
            if (sep in 1..6 && sep < cleaned.length - 1) {
                val label = cleaned.substring(0, sep).trim()
                val text = cleaned.substring(sep + 1).trim().trim('"', '“', '”', '「', '」')
                if (text.isNotEmpty()) out.add(label to text)
            } else {
                val text = cleaned.trim('"', '“', '”', '「', '」')
                if (text.isNotEmpty()) {
                    val label = defaultLabels.getOrElse(idx) { "建议${idx + 1}" }
                    out.add(label to text)
                }
            }
        }
        return out
    }

    private fun callChat(
        cfg: AiConfig,
        prompt: String,
        maxTokens: Int,
        cancelTag: String? = null
    ): Pair<String?, String?> = callChatContent(cfg, prompt, maxTokens, cancelTag = cancelTag)

    private fun callChatContent(
        cfg: AiConfig,
        messageContent: Any,
        maxTokens: Int,
        cancelTag: String? = null,
        retryAttempt: Int = 0,
        isTopCall: Boolean = true
    ): Pair<String?, String?> {
        val urlStr = cfg.resolvedUrl()
        if (urlStr.isEmpty()) return null to "服务器地址为空"
        if (cancelTag != null && cancelTag in cancelledTags) {
            if (isTopCall) cancelledTags.remove(cancelTag)
            return null to "已取消请求"
        }
        var conn: HttpURLConnection? = null
        fun detachAndCloseConn() {
            val cur = conn
            conn = null
            if (cur != null) {
                if (cancelTag != null) activeConns.remove(cancelTag, cur)
                try {
                    cur.disconnect()
                } catch (_: Throwable) {
                }
            }
        }
        return try {
            val payload = JSONObject().apply {
                put("model", cfg.model.ifEmpty { DEFAULT_MODEL })
                put("temperature", cfg.temperature.toDouble())
                put("max_tokens", maxTokens)
                put(
                    "messages",
                    JSONArray().put(
                        JSONObject().apply {
                            put("role", "user")
                            put("content", messageContent)
                        }
                    )
                )
            }
            val c = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 60000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                if (cfg.apiKey.isNotBlank()) {
                    setRequestProperty("Authorization", "Bearer ${cfg.apiKey}")
                }
            }
            conn = c
            if (cancelTag != null) {
                activeConns[cancelTag] = c
                // 注册连接后二次检查取消标记，消除「检查」与「注册」之间的并发窗口竞态
                if (cancelTag in cancelledTags) {
                    detachAndCloseConn()
                    return null to "已取消请求"
                }
            }
            c.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }

            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val bodyText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                // HTTP 5xx 服务端瞬断自动退避重试 1 次（先从 activeConns 摘除旧连接再重试）
                if (code in 500..599 && retryAttempt == 0 && (cancelTag == null || cancelTag !in cancelledTags)) {
                    detachAndCloseConn()
                    try { Thread.sleep(600L) } catch (_: InterruptedException) {}
                    return callChatContent(cfg, messageContent, maxTokens, cancelTag, retryAttempt = 1, isTopCall = false)
                }
                if (messageContent is JSONArray && (code == 400 || code == 422)) {
                    return null to "当前模型可能不支持图片输入 (HTTP $code)，请在设置中切换视觉模型"
                }
                return null to "AI 请求失败 (HTTP $code)"
            }
            val root = JSONObject(bodyText)
            val msg = root.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
            val rawContent = if (msg.isNull("content")) "" else msg.optString("content", "")
            val content = stripThinkingTags(rawContent)
            if (content.isNotEmpty()) {
                content to null
            } else {
                // 思考型模型可能把 token 全花在推理上导致正文为空：放宽上限重试一次
                if (maxTokens < 1600 && (cancelTag == null || cancelTag !in cancelledTags)) {
                    detachAndCloseConn()
                    return callChatContent(
                        cfg,
                        messageContent,
                        maxTokens = 1600,
                        cancelTag = cancelTag,
                        retryAttempt = retryAttempt,
                        isTopCall = false
                    )
                }
                null to "AI 返回为空（思考耗尽），再点一次或调低温度"
            }
        } catch (e: Throwable) {
            if (cancelTag != null && cancelTag in cancelledTags) {
                return null to "已取消请求"
            }
            // 网络瞬断 / 超时自动退避重试 1 次
            if (retryAttempt == 0 && (e is SocketTimeoutException || e is IOException)) {
                detachAndCloseConn()
                try { Thread.sleep(600L) } catch (_: InterruptedException) {}
                if (cancelTag == null || cancelTag !in cancelledTags) {
                    return callChatContent(cfg, messageContent, maxTokens, cancelTag, retryAttempt = 1, isTopCall = false)
                }
            }
            null to "AI 请求异常: ${e.javaClass.simpleName} ${e.message.orEmpty().take(40)}"
        } finally {
            detachAndCloseConn()
            if (isTopCall && cancelTag != null) {
                cancelledTags.remove(cancelTag)
            }
        }
    }
}

/** 截屏/选图识图结果总线：连接 ScreenCaptureService / ImagePickActivity 与 KeyboardService。 */
object ScreenReplyBus {
    @Volatile
    var busy: Boolean = false

    @Volatile
    var statusText: String = ""

    @Volatile
    var latestReplies: List<Pair<String, String>> = emptyList()

    @Volatile
    var latestError: String? = null

    @Volatile
    var unread: Boolean = false

    @Volatile
    var autoOpenFlirt: Boolean = false

    @Volatile
    var lastThumbBytes: ByteArray? = null

    @Volatile
    var onUpdate: (() -> Unit)? = null

    @Volatile
    var onRequestShowKeyboard: (() -> Unit)? = null

    fun clearAll() {
        busy = false
        statusText = ""
        latestReplies = emptyList()
        latestError = null
        unread = false
        autoOpenFlirt = false
        lastThumbBytes = null
        notifyUpdated()
    }

    fun notifyUpdated() {
        onUpdate?.invoke()
    }

    fun requestReopenKeyboard() {
        onRequestShowKeyboard?.invoke()
    }
}
