package com.flirty.ime

import android.content.Context
import org.json.JSONObject

/**
 * 轻量高频英文词库 + 个人英文词频自学习（持久化，自动跟随备份导出/恢复）。
 */
object EnglishDict {

    internal const val PREF_USER_EN = "user_en_words_json"
    private const val MAX_USER_WORDS = 300
    private val userWords = HashMap<String, Pair<String, Int>>() // lower -> (displayForm, freq)

    @Volatile
    private var words: List<String> = listOf(
        // 超高频基础词 & 代词/连词/介词
        "the", "you", "and", "that", "for", "with", "this", "have", "from", "they",
        "will", "would", "there", "their", "what", "about", "which", "when", "make", "like",
        "time", "just", "know", "take", "people", "into", "year", "your", "good", "some",
        "could", "them", "other", "than", "then", "look", "only", "come", "over", "think",
        "also", "back", "after", "work", "first", "well", "even", "want", "because", "these",
        "give", "most", "very", "much", "where", "should", "really", "still", "never", "always",
        "something", "nothing", "everything", "anything", "someone", "everyone", "anyone", "maybe",
        "probably", "actually", "basically", "literally", "definitely", "obviously", "especially",
        // 日常聊天 & 社交高频词
        "hello", "hey", "hi", "thanks", "thank", "please", "sorry", "excuse", "welcome", "goodbye",
        "bye", "okay", "sure", "great", "awesome", "amazing", "wonderful", "perfect", "nice", "cool",
        "cute", "sweet", "lovely", "beautiful", "pretty", "handsome", "funny", "happy", "glad", "excited",
        "tired", "sleepy", "hungry", "busy", "free", "bored", "lonely", "miss", "love", "heart",
        "baby", "babe", "honey", "dear", "darling", "friend", "friends", "family", "morning", "afternoon",
        "evening", "night", "tonight", "today", "tomorrow", "yesterday", "weekend", "week", "month",
        "later", "soon", "already", "again", "together", "alone", "home", "outside", "here", "wait",
        "waiting", "coming", "going", "leaving", "arrived", "sleep", "sleeping", "wake", "eating",
        "dinner", "lunch", "breakfast", "coffee", "tea", "milk", "water", "food", "drink", "party",
        "movie", "music", "song", "game", "play", "watch", "listen", "read", "write", "call",
        "text", "message", "reply", "chat", "talk", "meet", "meeting", "date", "plan", "idea",
        "question", "answer", "problem", "issue", "reason", "story", "photo", "picture", "video",
        "voice", "smile", "laugh", "cry", "hug", "kiss", "dream", "hope", "wish", "feel", "feeling",
        "better", "best", "worse", "worst", "right", "wrong", "true", "false", "real", "fake",
        "easy", "hard", "fast", "slow", "early", "late", "long", "short", "high", "low",
        "warm", "cold", "hot", "rain", "sunny", "weather", "travel", "trip", "flight", "hotel",
        // 科技 / 职场 / 常用缩写
        "email", "phone", "number", "address", "link", "website", "account", "password", "login",
        "server", "client", "network", "internet", "online", "offline", "download", "upload", "update",
        "upgrade", "install", "uninstall", "version", "release", "build", "debug", "error", "warning",
        "crash", "fixed", "check", "confirm", "cancel", "delete", "remove", "create", "start", "stop",
        "open", "close", "save", "export", "import", "backup", "restore", "copy", "paste", "share",
        "send", "receive", "search", "find", "select", "click", "press", "touch", "screen", "window",
        "project", "feature", "design", "review", "commit", "push", "pull", "merge", "branch", "repo",
        "code", "script", "file", "folder", "config", "setting", "settings", "model", "prompt", "token",
        "image", "audio", "camera", "battery", "charge", "memory", "storage", "speed", "test", "demo",
        "report", "schedule", "deadline", "office", "company", "team", "manager", "product", "service",
        "market", "price", "order", "payment", "ticket", "delivery", "package", "address",
        "OK", "WiFi", "App", "AI", "API", "SDK", "URL", "PDF", "PPT", "VIP", "CEO", "HR",
        "iPhone", "iPad", "iOS", "Mac", "Android", "Windows", "Linux", "GitHub", "Google", "WeChat",
        "Python", "Java", "Kotlin", "ChatGPT", "GPT", "LLM"
    ).distinct()

    @Volatile
    private var byFirstChar: Map<Char, List<String>> = words.groupBy { it[0].lowercaseChar() }

    /** 加载 assets/en_dict.txt（一词一行、按词频排序），缺失时回落内置词表。 */
    fun loadAssets(ctx: Context) {
        try {
            val loaded = ctx.applicationContext.assets.open("en_dict.txt")
                .bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.map { it.removePrefix("\uFEFF").trim() }
                        .filter { it.length in 2..32 && it.all { c -> c.isLetter() } }
                        .distinct()
                        .toList()
                }
            if (loaded.isNotEmpty()) {
                words = loaded
                byFirstChar = loaded.groupBy { it[0].lowercaseChar() }
            }
        } catch (_: Throwable) {
        }
    }

    /** 从 SharedPreferences 加载个人自学习英文词频。 */
    fun loadUserWords(ctx: Context) {
        try {
            val raw = ctx.applicationContext
                .getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
                .getString(PREF_USER_EN, null)
            synchronized(userWords) {
                userWords.clear()
                if (raw.isNullOrBlank()) return
                val obj = JSONObject(raw)
                for (k in obj.keys()) {
                    val v = obj.optJSONObject(k)
                    if (v != null) {
                        val form = v.optString("w", k)
                        val cnt = v.optInt("c", 1)
                        if (form.length in 2..32) userWords[k.lowercase()] = form to cnt
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    /** 校验英文自学习词条合法性（2~32 字符，仅字母/撇号/连字符，且至少含 1 个字母）。 */
    fun isValidUserWord(rawWord: String): Boolean {
        val clean = rawWord.trim()
        if (clean.length !in 2..32) return false
        if (!clean.all { it in 'a'..'z' || it in 'A'..'Z' || it == '\'' || it == '-' }) return false
        return clean.any { it in 'a'..'z' || it in 'A'..'Z' }
    }

    /** 记录用户输入过的英文词（长度 2~32，纯字母或含撇号/连字符），越打越靠前。 */
    fun recordWord(ctx: Context, rawWord: String) {
        val clean = rawWord.trim()
        if (!isValidUserWord(clean)) return
        val lower = clean.lowercase()
        val snapshot = synchronized(userWords) {
            val prev = userWords[lower]
            val form = if (clean.any { it in 'A'..'Z' } && clean != clean.uppercase()) clean
            else prev?.first ?: clean
            userWords[lower] = form to ((prev?.second ?: 0) + 1)
            val entries = if (userWords.size > MAX_USER_WORDS) {
                userWords.entries.sortedByDescending { it.value.second }.take(MAX_USER_WORDS)
            } else {
                userWords.entries.toList()
            }
            JSONObject().apply {
                for ((k, pair) in entries) {
                    put(k, JSONObject().put("w", pair.first).put("c", pair.second))
                }
            }.toString()
        }
        ctx.applicationContext
            .getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_USER_EN, snapshot)
            .apply()
    }

    /** 长按英文候选词时，从个人自学习英文词库移除误学词条。 */
    fun removeUserWord(ctx: Context, word: String): Boolean {
        val lower = word.trim().lowercase()
        if (lower.isEmpty()) return false
        var snapshot: String? = null
        val removed = synchronized(userWords) {
            if (userWords.remove(lower) != null) {
                snapshot = JSONObject().apply {
                    for ((k, pair) in userWords) {
                        put(k, JSONObject().put("w", pair.first).put("c", pair.second))
                    }
                }.toString()
                true
            } else {
                false
            }
        }
        if (removed && snapshot != null) {
            ctx.applicationContext
                .getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putString(PREF_USER_EN, snapshot)
                .apply()
        }
        return removed
    }

    /** 列出所有个人自学习英文词（按词频降序），供个人词库管理页展示。 */
    fun listUserWords(ctx: Context): List<Pair<String, Int>> {
        loadUserWords(ctx)
        return synchronized(userWords) {
            userWords.values.sortedByDescending { it.second }
        }
    }

    /** 高频英文下一词搭配联想（用于 EN 模式下选词后的空闲候选栏）。 */
    private val nextWordBigrams: Map<String, List<String>> = mapOf(
        "thank" to listOf("you", "god"),
        "thanks" to listOf("for", "a", "so"),
        "good" to listOf("morning", "night", "luck", "job", "idea", "time"),
        "see" to listOf("you", "ya", "later"),
        "how" to listOf("are", "about", "much", "long", "is"),
        "are" to listOf("you", "we", "they"),
        "i" to listOf("am", "love", "think", "will", "have", "want"),
        "you" to listOf("are", "can", "know", "want", "too"),
        "let" to listOf("me", "us", "it"),
        "happy" to listOf("birthday", "new", "to"),
        "nice" to listOf("to", "day", "work"),
        "talk" to listOf("to", "later", "about"),
        "on" to listOf("my", "the", "time"),
        "in" to listOf("the", "a", "my"),
        "looking" to listOf("forward", "for", "at"),
        "no" to listOf("problem", "worries", "way"),
        "of" to listOf("course", "the", "my"),
        "love" to listOf("you", "it", "this"),
        "miss" to listOf("you", "u")
    )

    fun nextWordPredictions(lastWord: String, limit: Int = 6): List<String> {
        val key = lastWord.trim().lowercase()
        if (key.isEmpty()) return emptyList()
        return nextWordBigrams[key]?.take(limit) ?: emptyList()
    }

    /** 清空全部个人自学习英文词。 */
    fun clearUserWords(ctx: Context) {
        synchronized(userWords) {
            userWords.clear()
        }
        ctx.applicationContext
            .getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .remove(PREF_USER_EN)
            .apply()
    }

    /** 判断两个英文小写词是否仅差 1 步常见误触（相邻颠倒 / 单字替换 / 多打或漏打 1 字母）。 */
    private fun isEditDistanceOneOrSwap(a: String, b: String): Boolean {
        val la = a.length
        val lb = b.length
        val diff = la - lb
        if (diff < -1 || diff > 1) return false
        if (la == lb) {
            var i = 0
            while (i < la && a[i] == b[i]) i++
            if (i == la) return false
            // 相邻字母交换（如 teh -> the, freind -> friend）
            if (i + 1 < la && a[i] == b[i + 1] && a[i + 1] == b[i]) {
                return a.regionMatches(i + 2, b, i + 2, la - i - 2)
            }
            // 单字母替换（如 wrld / helko -> hello）
            return a.regionMatches(i + 1, b, i + 1, la - i - 1)
        }
        val shorter = if (la < lb) a else b
        val longer = if (la < lb) b else a
        var i = 0
        var j = 0
        var skipped = false
        while (i < shorter.length && j < longer.length) {
            if (shorter[i] == longer[j]) {
                i++; j++
            } else if (!skipped) {
                skipped = true; j++
            } else {
                return false
            }
        }
        return true
    }

    /** 返回与当前英文输入前缀匹配的候选词（个人自学习词优先，保留大小写，并在命中不足时补充轻量拼写纠错）。 */
    fun candidates(prefix: String, limit: Int = 12): List<String> {
        if (prefix.length < 2) return emptyList()
        val lower = prefix.lowercase()
        val allUpper = prefix.length >= 2 && prefix.all { it in 'A'..'Z' }
        val firstUpper = prefix[0] in 'A'..'Z'

        val userExact = ArrayList<Pair<String, Int>>(2)
        val userMatched = ArrayList<Pair<String, Int>>(limit)
        synchronized(userWords) {
            for ((wl, pair) in userWords) {
                if (wl == lower) {
                    userExact.add(applyCase(pair.first, firstUpper, allUpper) to pair.second)
                } else if (wl.startsWith(lower)) {
                    userMatched.add(applyCase(pair.first, firstUpper, allUpper) to pair.second)
                }
            }
        }
        val out = LinkedHashSet<String>(limit * 2)
        userExact.sortedByDescending { it.second }.forEach { out.add(it.first) }
        userMatched.sortedByDescending { it.second }.forEach { out.add(it.first) }

        val bucket = byFirstChar[lower[0]].orEmpty()
        val exact = ArrayList<String>(2)
        val matched = ArrayList<String>(limit)
        for (w in bucket) {
            val wl = w.lowercase()
            if (wl == lower) {
                exact.add(applyCase(w, firstUpper, allUpper))
            } else if (wl.startsWith(lower)) {
                matched.add(applyCase(w, firstUpper, allUpper))
            }
            if (exact.size + matched.size >= limit * 2) break
        }
        exact.forEach { out.add(it) }
        matched.forEach { out.add(it) }

        // 轻量英文拼写纠错（长度 >= 3 且正常匹配较少时，补充相邻颠倒 / 编辑距离 1 候选）
        if (lower.length >= 3 && out.size < 4) {
            synchronized(userWords) {
                for ((wl, pair) in userWords) {
                    if (isEditDistanceOneOrSwap(lower, wl)) {
                        out.add(applyCase(pair.first, firstUpper, allUpper))
                        if (out.size >= limit) break
                    }
                }
            }
            if (out.size < limit) {
                for (w in words) {
                    val wl = w.lowercase()
                    if (isEditDistanceOneOrSwap(lower, wl)) {
                        out.add(applyCase(w, firstUpper, allUpper))
                        if (out.size >= limit) break
                    }
                }
            }
        }
        return out.take(limit)
    }

    private fun applyCase(word: String, firstUpper: Boolean, allUpper: Boolean): String {
        // 保留固有大小写品牌/缩写（如 iPhone, WiFi, GitHub, OK）
        if (word.any { it in 'A'..'Z' }) return word
        return when {
            allUpper -> word.uppercase()
            firstUpper -> word.replaceFirstChar { it.uppercaseChar() }
            else -> word
        }
    }
}
