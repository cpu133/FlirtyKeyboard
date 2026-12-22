package com.flirty.ime

/**
 * 轻量高频英文词库（用于 EN 模式前缀自动补全，无需外部资产，零冷启动开销）。
 */
object EnglishDict {

    private val words: List<String> = listOf(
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

    private val byFirstChar: Map<Char, List<String>> = words.groupBy { it[0].lowercaseChar() }

    /** 返回与当前英文输入前缀匹配的候选词（保留用户输入的首字母大写或全大写格式）。 */
    fun candidates(prefix: String, limit: Int = 12): List<String> {
        if (prefix.length < 2) return emptyList()
        val lower = prefix.lowercase()
        val bucket = byFirstChar[lower[0]] ?: return emptyList()
        val allUpper = prefix.length >= 2 && prefix.all { it in 'A'..'Z' }
        val firstUpper = prefix[0] in 'A'..'Z'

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
        return (exact + matched).distinct().take(limit)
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
