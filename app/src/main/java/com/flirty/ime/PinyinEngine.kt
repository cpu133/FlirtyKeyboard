package com.flirty.ime

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** 拼音候选词项：text 为展示/上屏文本，consumed 为消耗的拼音字母数（用于分段选词）。 */
data class Candidate(val text: String, val consumed: Int)

/**
 * 拼音引擎：
 * - 单字表 pinyin_dict.json 同步加载，词库 words.json 后台异步加载并按首字母分桶
 * - 支持整句动态规划 + 分段选词（前缀词/首音节单字）
 * - 支持个人词频自学习（SharedPreferences 持久化）
 * - 支持模糊音开关（zh/z, ch/c, sh/s, n/l, f/h, an/ang, en/eng, in/ing）
 * - 支持中英混输 + 选词后下一词联想
 */
class PinyinEngine(
    context: Context,
    private val onWordsLoaded: (() -> Unit)? = null
) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("flirty_ime_prefs", Context.MODE_PRIVATE)

    @Volatile
    var fuzzyPinyin: Boolean = prefs.getBoolean("fuzzy_pinyin", false)
        set(value) {
            field = value
            prefs.edit().putBoolean("fuzzy_pinyin", value).apply()
        }

    @Volatile
    private var enabledFuzzyRules: Set<String> = FuzzyPinyin.loadEnabledRules(appContext)

    /** 同步设置页中修改过的模糊音总开关与 12 项细粒度规则。 */
    fun reloadFuzzyRules() {
        fuzzyPinyin = prefs.getBoolean("fuzzy_pinyin", false)
        enabledFuzzyRules = FuzzyPinyin.loadEnabledRules(appContext)
    }

    private val dict: Map<String, String> = run {
        val m = HashMap<String, String>(512)
        appContext.assets.open("pinyin_dict.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
            for (line in lines) {
                val sep = line.indexOf(':')
                if (sep > 0 && sep < line.length - 1) {
                    m[line.substring(0, sep)] = line.substring(sep + 1)
                }
            }
        }
        m
    }

    @Volatile
    private var words: Map<String, List<String>> = emptyMap()

    @Volatile
    private var wordsByFirstChar: Map<Char, List<Pair<String, List<String>>>> = emptyMap()

    /** 首字 -> 高频词（联想兜底用） */
    @Volatile
    private var wordsByFirst: Map<Char, List<String>> = emptyMap()

    /** 九宫格（T9）索引：数字串 -> 合法音节列表（按常用度排序）。 */
    private val t9Syllables: Map<String, List<String>> = run {
        val map = HashMap<String, ArrayList<String>>()
        for (syl in dict.keys) {
            val code = pinyinToT9(syl)
            map.getOrPut(code) { ArrayList() }.add(syl)
        }
        // 候选字越多的音节通常越常用，排前面
        for (list in map.values) {
            list.sortByDescending { dict[it]?.length ?: 0 }
        }
        map
    }

    /** 九宫格词库索引：T9数字串 -> [(全拼, 词条)]，保持词频顺序。 */
    @Volatile
    private var t9Words: Map<String, List<Pair<String, String>>> = emptyMap()

    /** 九宫格词库按首数字分桶，用于前缀联想。 */
    @Volatile
    private var t9WordsByFirstDigit: Map<Char, List<Pair<String, Pair<String, String>>>> = emptyMap()

    /** 个人自学习词频：pinyin -> { word -> count } */
    private val userFreq = HashMap<String, MutableMap<String, Int>>()

    /** 动态下一词联想：prevWord -> { nextWord -> count } */
    private val userBigrams = HashMap<String, MutableMap<String, Int>>()

    /** 高频中英混输词表（小写键 -> 规范大小写展示）。 */
    private val englishWords: Map<String, List<String>> = mapOf(
        "ok" to listOf("OK", "ok"),
        "okay" to listOf("okay"),
        "app" to listOf("App", "APP"),
        "wifi" to listOf("WiFi"),
        "ai" to listOf("AI"),
        "gpt" to listOf("GPT"),
        "llm" to listOf("LLM"),
        "api" to listOf("API"),
        "sdk" to listOf("SDK"),
        "ui" to listOf("UI"),
        "ux" to listOf("UX"),
        "id" to listOf("ID"),
        "ip" to listOf("IP"),
        "qq" to listOf("QQ"),
        "vip" to listOf("VIP"),
        "ppt" to listOf("PPT"),
        "pdf" to listOf("PDF"),
        "url" to listOf("URL"),
        "ceo" to listOf("CEO"),
        "cto" to listOf("CTO"),
        "hr" to listOf("HR"),
        "pr" to listOf("PR"),
        "pm" to listOf("PM"),
        "kfc" to listOf("KFC"),
        "ktv" to listOf("KTV"),
        "nba" to listOf("NBA"),
        "diy" to listOf("DIY"),
        "gps" to listOf("GPS"),
        "usb" to listOf("USB"),
        "cpu" to listOf("CPU"),
        "gpu" to listOf("GPU"),
        "fps" to listOf("FPS"),
        "bgm" to listOf("BGM"),
        "mv" to listOf("MV"),
        "pv" to listOf("PV"),
        "pk" to listOf("PK"),
        "cp" to listOf("CP"),
        "tv" to listOf("TV"),
        "lol" to listOf("LOL", "lol"),
        "emo" to listOf("emo"),
        "cos" to listOf("cos"),
        "bug" to listOf("bug"),
        "git" to listOf("git"),
        "github" to listOf("GitHub"),
        "google" to listOf("Google"),
        "wechat" to listOf("WeChat"),
        "iphone" to listOf("iPhone"),
        "ipad" to listOf("iPad"),
        "ios" to listOf("iOS"),
        "mac" to listOf("Mac"),
        "android" to listOf("Android"),
        "windows" to listOf("Windows"),
        "linux" to listOf("Linux"),
        "python" to listOf("Python"),
        "java" to listOf("Java"),
        "kotlin" to listOf("Kotlin"),
        "pro" to listOf("Pro"),
        "max" to listOf("Max"),
        "plus" to listOf("Plus"),
        "mini" to listOf("Mini"),
        "hi" to listOf("hi", "Hi"),
        "hey" to listOf("hey", "Hey"),
        "hello" to listOf("hello", "Hello"),
        "bye" to listOf("bye", "Bye"),
        "yes" to listOf("yes"),
        "no" to listOf("no"),
        "good" to listOf("good"),
        "nice" to listOf("nice"),
        "cool" to listOf("cool"),
        "cute" to listOf("cute"),
        "sweet" to listOf("sweet"),
        "chill" to listOf("chill"),
        "vibe" to listOf("vibe"),
        "love" to listOf("love"),
        "baby" to listOf("baby"),
        "miss" to listOf("miss"),
        "sorry" to listOf("sorry"),
        "thanks" to listOf("thanks"),
        "thank" to listOf("thank"),
        "please" to listOf("please"),
        "wait" to listOf("wait"),
        "done" to listOf("done"),
        "ready" to listOf("ready"),
        "busy" to listOf("busy"),
        "free" to listOf("free"),
        "work" to listOf("work"),
        "code" to listOf("code"),
        "test" to listOf("test"),
        "demo" to listOf("demo"),
        "beta" to listOf("beta"),
        "check" to listOf("check"),
        "email" to listOf("email"),
        "phone" to listOf("phone"),
        "link" to listOf("link"),
        "file" to listOf("file"),
        "time" to listOf("time"),
        "today" to listOf("today"),
        "tomorrow" to listOf("tomorrow"),
        "weekend" to listOf("weekend"),
        "morning" to listOf("morning"),
        "night" to listOf("night"),
        "sleep" to listOf("sleep"),
        "coffee" to listOf("coffee"),
        "lunch" to listOf("lunch"),
        "dinner" to listOf("dinner"),
        "movie" to listOf("movie"),
        "music" to listOf("music"),
        "game" to listOf("game"),
        "party" to listOf("party"),
        "date" to listOf("date"),
        "meet" to listOf("meet"),
        "chat" to listOf("chat"),
        "call" to listOf("call"),
        "send" to listOf("send"),
        "help" to listOf("help"),
        "open" to listOf("open"),
        "close" to listOf("close"),
        "start" to listOf("start"),
        "stop" to listOf("stop"),
        "happy" to listOf("happy")
    )

    /** 常用选词后联想词库（覆盖高频日常聊天与社交短语）。 */
    private val nextWordMap: Map<String, List<String>> = mapOf(
        "我" to listOf("们", "的", "也", "想", "在", "去", "会", "知道"),
        "你" to listOf("好", "在", "说", "呢", "呀", "们", "想", "真"),
        "你好" to listOf("呀", "吗", "啊", "！"),
        "在" to listOf("吗", "干嘛", "哪", "家", "忙", "外面"),
        "在吗" to listOf("？", "在干嘛", "想你了"),
        "好" to listOf("的", "呀", "看", "吃", "累", "棒", "想你"),
        "好的" to listOf("呀", "没问题", "收到", "那"),
        "吃" to listOf("了吗", "饭", "什么", "宵夜", "外卖", "完"),
        "晚" to listOf("安", "上", "饭", "点"),
        "晚安" to listOf("好梦", "梦里见", "呀", "🌙"),
        "早" to listOf("安", "上好", "点睡", "起"),
        "早安" to listOf("呀", "醒了吗", "☀️"),
        "想" to listOf("你", "你了", "吃", "去", "见你", "说"),
        "想你" to listOf("了", "呀", "啦", "❤️"),
        "今" to listOf("天", "晚", "年"),
        "今天" to listOf("怎么样", "累不累", "天气", "有空吗"),
        "明" to listOf("天", "早", "年"),
        "明天" to listOf("见", "有空吗", "一起"),
        "不" to listOf("用", "知道", "好意思", "会", "想", "错", "行"),
        "没" to listOf("有", "事", "关系", "问题", "睡"),
        "没有" to listOf("呀", "呢", "啦"),
        "谢" to listOf("谢", "谢你"),
        "谢谢" to listOf("你", "啦", "呀"),
        "对" to listOf("不起", "呀", "的", "了"),
        "开" to listOf("心", "始", "会", "车"),
        "加" to listOf("班", "油", "微信"),
        "睡" to listOf("了吗", "觉", "不着", "醒了"),
        "喜" to listOf("欢", "欢你"),
        "喜欢" to listOf("你", "这个", "呀"),
        "真" to listOf("的", "好看", "棒", "可爱", "厉害"),
        "真的" to listOf("吗", "呀", "假的", "很好"),
        "哈哈" to listOf("哈哈", "笑死", "太可爱了"),
        "怎么" to listOf("了", "办", "样", "回事"),
        "什么" to listOf("时候", "意思", "呀", "情况"),
        "可以" to listOf("呀", "的", "吗", "一起"),
        "一起" to listOf("去", "吃饭", "看电影", "吧"),
        "回" to listOf("家", "来", "去", "消息"),
        "等" to listOf("你", "一下", "会儿")
    )

    init {
        Thread({
            loadUserDict()
            try {
                val m = LinkedHashMap<String, List<String>>(48000)
                val buckets = HashMap<Char, ArrayList<Pair<String, List<String>>>>(26)
                val firstWords = HashMap<Char, ArrayList<String>>(2048)
                val t9Map = HashMap<String, ArrayList<Pair<String, String>>>(48000)
                val t9Buckets = HashMap<Char, ArrayList<Pair<String, Pair<String, String>>>>(9)
                appContext.assets.open("words.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        val sep = line.indexOf(':')
                        if (sep <= 0 || sep >= line.length - 1) continue
                        val key = line.substring(0, sep)
                        val list = line.substring(sep + 1).split(',')
                        m[key] = list
                        buckets.getOrPut(key[0]) { ArrayList() }.add(key to list)
                        for (w in list) {
                            if (w.length >= 2) {
                                val fb = firstWords.getOrPut(w[0]) { ArrayList() }
                                if (fb.size < 6) {
                                    val suffix = w.substring(1)
                                    if (!fb.contains(suffix)) fb.add(suffix)
                                }
                            }
                        }
                        val t9 = pinyinToT9(key)
                        val t9List = t9Map.getOrPut(t9) { ArrayList() }
                        val firstDigitBucket = t9Buckets.getOrPut(t9[0]) { ArrayList() }
                        for (w in list) {
                            val pair = key to w
                            t9List.add(pair)
                            if (firstDigitBucket.size < 12000) {
                                firstDigitBucket.add(t9 to pair)
                            }
                        }
                    }
                }
                words = m
                wordsByFirstChar = buckets
                wordsByFirst = firstWords
                t9Words = t9Map
                t9WordsByFirstDigit = t9Buckets
                onWordsLoaded?.invoke()
            } catch (_: Throwable) {
                // 词库加载失败时仍可使用单字表
            }
        }, "PinyinWordLoader").start()
    }

    private fun loadUserDict() {
        try {
            val raw = prefs.getString("user_freq_json", null)
            synchronized(userFreq) {
                userFreq.clear()
                if (!raw.isNullOrBlank()) {
                    val root = JSONObject(raw)
                    for (py in root.keys()) {
                        val inner = root.getJSONObject(py)
                        val map = HashMap<String, Int>()
                        for (w in inner.keys()) {
                            map[w] = inner.getInt(w)
                        }
                        userFreq[py] = map
                    }
                }
            }
        } catch (_: Throwable) {
        }
        try {
            val rawBg = prefs.getString("user_bigrams_json", null)
            synchronized(userBigrams) {
                userBigrams.clear()
                if (!rawBg.isNullOrBlank()) {
                    val root = JSONObject(rawBg)
                    for (prev in root.keys()) {
                        val inner = root.getJSONObject(prev)
                        val map = HashMap<String, Int>()
                        for (w in inner.keys()) {
                            map[w] = inner.getInt(w)
                        }
                        userBigrams[prev] = map
                    }
                }
            }
        } catch (_: Throwable) {
        }
    }

    /** 导入备份后热重载个人自学习词频。 */
    fun reloadUserDict() {
        loadUserDict()
    }

    /** 长按候选词时，从个人词频中移除误学词条。 */
    fun removeUserWord(pinyin: String, word: String): Boolean {
        val key = pinyin.lowercase().trim()
        var removed = false
        synchronized(userFreq) {
            if (key.isNotEmpty()) {
                val map = userFreq[key]
                if (map != null && map.remove(word) != null) {
                    if (map.isEmpty()) userFreq.remove(key)
                    removed = true
                }
            }
            // 若在 9 键或分段场景未精确命中 key，兜底按 word 清理
            if (!removed) {
                val it = userFreq.entries.iterator()
                while (it.hasNext()) {
                    val entry = it.next()
                    if (entry.value.remove(word) != null) {
                        if (entry.value.isEmpty()) it.remove()
                        removed = true
                    }
                }
            }
        }
        if (removed) saveUserDictAsync()
        return removed
    }

    private fun saveUserDictAsync() {
        val snapshot = synchronized(userFreq) {
            // 控制体积：最多保留最近/最高频的 500 个拼音键
            val entries = if (userFreq.size > 500) {
                userFreq.entries.sortedByDescending { e -> e.value.values.sum() }.take(500)
            } else {
                userFreq.entries.toList()
            }
            JSONObject().apply {
                for ((py, map) in entries) {
                    val inner = JSONObject()
                    for ((w, cnt) in map) inner.put(w, cnt)
                    put(py, inner)
                }
            }.toString()
        }
        val bgSnapshot = synchronized(userBigrams) {
            val entries = if (userBigrams.size > 300) {
                userBigrams.entries.sortedByDescending { e -> e.value.values.sum() }.take(300)
            } else {
                userBigrams.entries.toList()
            }
            JSONObject().apply {
                for ((prev, map) in entries) {
                    val inner = JSONObject()
                    val topNext = if (map.size > 6) {
                        map.entries.sortedByDescending { it.value }.take(6)
                    } else {
                        map.entries.toList()
                    }
                    for ((w, cnt) in topNext) inner.put(w, cnt)
                    put(prev, inner)
                }
            }.toString()
        }
        prefs.edit()
            .putString("user_freq_json", snapshot)
            .putString("user_bigrams_json", bgSnapshot)
            .apply()
    }

    /** 记录用户选词，用于个人词频自学习与动态联想（均持久化）。 */
    fun recordSelection(pinyin: String, word: String, prevWord: String = "") {
        var dirty = false
        val key = pinyin.lowercase().trim()
        if (key.isNotEmpty() && word.isNotEmpty() && word.length <= 16) {
            synchronized(userFreq) {
                val map = userFreq.getOrPut(key) { HashMap() }
                map[word] = (map[word] ?: 0) + 1
            }
            dirty = true
        }
        val prev = prevWord.trim()
        if (prev.isNotEmpty() && word.isNotEmpty() && prev.length <= 8 && word.length <= 8) {
            synchronized(userBigrams) {
                val map = userBigrams.getOrPut(prev) { HashMap() }
                map[word] = (map[word] ?: 0) + 1
            }
            dirty = true
        }
        if (dirty) saveUserDictAsync()
    }

    /** 记录 9 键 T9 选词，复用持久化个人词频表（键名 t9:<digits>）与上下文联想。 */
    fun recordT9Selection(digits: String, word: String, prevWord: String = "") {
        val clean = digits.filter { it in '2'..'9' }
        val key = if (clean.isNotEmpty()) "t9:$clean" else ""
        recordSelection(key, word, prevWord)
    }

    private fun userCandidatesFor(pinyin: String): List<String> = synchronized(userFreq) {
        val map = userFreq[pinyin] ?: return emptyList()
        map.entries.sortedByDescending { it.value }.map { it.key }
    }

    /** 根据刚上屏的字/词，返回下一词联想候选。 */
    fun nextWordPredictions(lastCommitted: String, limit: Int = 8): List<String> {
        val s = lastCommitted.trim()
        if (s.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        // 1. 动态用户联想优先
        synchronized(userBigrams) {
            userBigrams[s]?.entries?.sortedByDescending { it.value }?.forEach { out.add(it.key) }
            if (s.length > 1) {
                val tail = s.takeLast(1)
                userBigrams[tail]?.entries?.sortedByDescending { it.value }?.forEach { out.add(it.key) }
            }
        }
        // 2. 内置高频联想词表（先匹配整词，再匹配末尾2字/1字）
        nextWordMap[s]?.forEach { out.add(it) }
        if (s.length >= 2) nextWordMap[s.takeLast(2)]?.forEach { out.add(it) }
        if (s.length >= 1) nextWordMap[s.takeLast(1)]?.forEach { out.add(it) }
        // 3. 词库兜底：以上屏末尾字开头的高频词（仅取后续字，避免重复末尾字）
        wordsByFirst[s.last()]?.forEach { suffix -> out.add(suffix) }
        return out.take(limit)
    }

    /** 展开单个音节的模糊音变体（按用户在模糊拼音设置页勾选的 12 项规则）。 */
    private fun fuzzyVariants(syl: String): List<String> {
        if (!fuzzyPinyin || syl.isEmpty()) return listOf(syl)
        return FuzzyPinyin.expandSyllable(syl, enabledFuzzyRules)
    }

    /** 查询单个音节的候选字（支持模糊音合并，精确匹配优先）。 */
    private fun lookupSyllableChars(syl: String): String? {
        val exact = dict[syl]
        if (!fuzzyPinyin) return exact
        val variants = fuzzyVariants(syl)
        if (variants.size == 1) return exact
        val sb = StringBuilder()
        val seen = HashSet<Char>()
        for (v in variants) {
            val chars = dict[v] ?: continue
            for (c in chars) {
                if (seen.add(c)) sb.append(c)
            }
        }
        return if (sb.isEmpty()) null else sb.toString()
    }

    /** input 是否为 full 的子序列（首字母须一致，用于缩写拼音匹配）。 */
    private fun isSubseq(input: String, full: String): Boolean {
        if (input.isEmpty() || full.isEmpty() || input[0] != full[0]) return false
        var i = 0
        for (c in full) {
            if (i < input.length && input[i] == c) i++
            if (i == input.length) return true
        }
        return false
    }

    /** 兼容旧调用，返回纯文本候选列表。 */
    fun candidates(pinyin: String, limit: Int = 20): List<String> =
        candidatesWithSpan(pinyin, limit).map { it.text }

    /** 将双拼输入串实时解码为带分词符的全拼（如小鹤 nihk -> ni'hao）。 */
    fun decodeShuangpin(scheme: ShuangpinScheme, raw: String): String =
        Shuangpin.decode(scheme, raw, dict.keys).first

    /** 双拼模式候选：将双拼串解码为带分词符的全拼后复用全套词库与整句 DP。 */
    fun shuangpinCandidatesWithSpan(
        scheme: ShuangpinScheme,
        raw: String,
        limit: Int = 20
    ): List<Candidate> {
        if (raw.isEmpty()) return emptyList()
        if (scheme == ShuangpinScheme.NONE) return candidatesWithSpan(raw, limit)
        val decoded = decodeShuangpin(scheme, raw)
        val base = candidatesWithSpan(decoded, limit)
        if (base.isEmpty()) return emptyList()
        val firstRawConsumed = if (raw.length >= 2 && raw[0] != '\'' && raw[1] != '\'') 2 else 1
        return base.map { c ->
            val mapped = if (c.consumed >= decoded.length) raw.length else firstRawConsumed.coerceAtMost(raw.length)
            Candidate(c.text, mapped)
        }
    }

    /** 日期 / 时间 / 星期快捷候选（rq / sj / xq）。 */
    private fun dateTimeShortcuts(lower: String): List<String> {
        val now = Date()
        return when (lower) {
            "rq", "riqi" -> listOf(
                SimpleDateFormat("yyyy-MM-dd", Locale.US).format(now),
                SimpleDateFormat("yyyy年M月d日", Locale.CHINA).format(now),
                SimpleDateFormat("M月d日", Locale.CHINA).format(now)
            )
            "sj", "shijian" -> listOf(
                SimpleDateFormat("HH:mm", Locale.US).format(now),
                SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(now)
            )
            "xq", "xingqi" -> {
                val dow = Calendar.getInstance().get(Calendar.DAY_OF_WEEK)
                val cn = arrayOf("", "日", "一", "二", "三", "四", "五", "六").getOrElse(dow) { "" }
                if (cn.isNotEmpty()) listOf("星期$cn", "周$cn") else emptyList()
            }
            else -> emptyList()
        }
    }

    /**
     * 返回带消耗长度的候选列表（支持分词符 ' + 日期时间快捷 + 整句 DP + 分段选词 + 个人词频 + 模糊音 + 中英混输）。
     */
    fun candidatesWithSpan(pinyin: String, limit: Int = 20): List<Candidate> {
        if (pinyin.isEmpty()) return emptyList()
        val lower = pinyin.lowercase()
        val n = lower.length

        val result = ArrayList<Candidate>()
        val seen = HashSet<String>()
        fun addCand(text: String, consumed: Int) {
            if (text.isNotEmpty() && seen.add("$text#$consumed") && seen.add(text)) {
                result.add(Candidate(text, consumed))
            }
        }

        // 0. 含手动分词符 '（如 xi'an -> 西安、fang'an -> 方案、双拼解码串 ni'hao）
        if (lower.contains('\'')) {
            val segs = lower.split('\'').filter { it.isNotEmpty() }
            if (segs.isEmpty()) return emptyList()
            val joined = segs.joinToString("")
            for (w in userCandidatesFor(lower)) addCand(w, n)
            for (w in userCandidatesFor(joined)) {
                if (w.length >= segs.size) addCand(w, n)
            }
            // 词库整词命中（过滤字数少于分词段数的歧义单字，如 xi'an 过滤掉单字「先」）
            val exactWords = words[joined].orEmpty().filter { it.length >= segs.size }
            for (w in exactWords) addCand(w, n)
            if (fuzzyPinyin && joined.length <= 12) {
                for (w in expandFuzzyWordLookups(joined)) {
                    if (w.length >= segs.size) addCand(w, n)
                }
            }
            // 按分词段分别取首字/首词拼成强制切分整句
            val segTops = segs.map { seg ->
                val c = candidatesWithSpan(seg, 4)
                if (c.isNotEmpty()) c.map { it.text } else listOf(seg)
            }
            val joinedBest = segTops.joinToString("") { it.first() }
            addCand(joinedBest, n)
            // 若只有 2 段，再补 2 条次优组合
            if (segs.size == 2 && segTops[0].size > 1) {
                addCand(segTops[0][1] + segTops[1][0], n)
            }
            // 第一段分段选词候选（消耗第一段 + 紧随其后的 '）
            val firstSeg = segs.first()
            val firstIdx = lower.indexOf(firstSeg)
            val afterFirst = firstIdx + firstSeg.length
            val firstConsume = if (afterFirst < n && lower[afterFirst] == '\'') afterFirst + 1 else afterFirst
            for (c in candidatesWithSpan(firstSeg, 8)) {
                addCand(c.text, firstConsume.coerceIn(1, n))
            }
            return result.take(limit)
        }

        // 1. 个人自学习高频词（整串命中直接置顶）
        for (w in userCandidatesFor(lower)) {
            addCand(w, n)
        }

        // 1.5 日期 / 时间 / 星期快捷候选（rq / sj / xq）
        val dtShorts = dateTimeShortcuts(lower)
        if (dtShorts.isNotEmpty()) {
            // 先放精确词首位（如「日期」「时间」），紧接着放动态日期/时间
            words[lower]?.firstOrNull()?.let { addCand(it, n) }
            for (dt in dtShorts) addCand(dt, n)
        }

        // 2. 精确词库命中（含模糊音变体）
        val exactWords = words[lower] ?: emptyList()
        // 模糊音展开与精确词并存（cheshi 既出「车市」也出「测试」），仅短串才展开
        val fuzzyExactWords = if (fuzzyPinyin && n <= 12) {
            expandFuzzyWordLookups(lower)
        } else {
            emptyList()
        }

        // 3. 单音节直接命中
        val singleChars = lookupSyllableChars(lower)?.map { it.toString() } ?: emptyList()

        // 4. 整句动态规划切分（优先整词 > 高频单字），解决长句如 woxihuanni / womendoushizhongguoren
        val sentenceBest = buildBestSentence(lower)

        // 5. 中英混输（精确 + 前缀）
        val engExact = englishWords[lower] ?: emptyList()
        val engPrefix = if (n >= 2) {
            englishWords.entries.asSequence()
                .filter { it.key.length > n && it.key.startsWith(lower) }
                .flatMap { it.value.asSequence() }
                .take(4)
                .toList()
        } else emptyList()

        // 6. 词库前缀与缩写
        val bucket = wordsByFirstChar[lower[0]]
        val prefix = if (bucket != null && n in 2..12) {
            bucket.asSequence()
                .filter { it.first.length > n && it.first.startsWith(lower) }
                .flatMap { it.second.asSequence() }
                .take(6)
                .toList()
        } else emptyList()

        val abbr = if (bucket != null && n in 2..8 && prefix.size < 6) {
            bucket.asSequence()
                .filter { !it.first.startsWith(lower) && isSubseq(lower, it.first) }
                .flatMap { it.second.asSequence() }
                .take(6 - prefix.size)
                .toList()
        } else emptyList()

        val segmentable = singleChars.isNotEmpty() || sentenceBest != null || exactWords.isNotEmpty() || fuzzyExactWords.isNotEmpty()

        if (segmentable) {
            // 整串精确词 > 模糊词 > 整句 DP > 单音节字
            for (w in exactWords) addCand(w, n)
            for (w in fuzzyExactWords) addCand(w, n)
            if (sentenceBest != null) addCand(sentenceBest, n)
            if (singleChars.isNotEmpty()) {
                for (c in singleChars.take(3)) addCand(c, n)
                for (e in engExact) addCand(e, n)
                for (c in singleChars.drop(3)) addCand(c, n)
            } else {
                for (e in engExact) addCand(e, n)
            }
        } else {
            // 非完整拼音（如 ok / wifi / github / nihoa / mihao）：
            // 先尝试智能拼写纠错（相邻颠倒 / QWERTY 邻键误触），再给英文精确/前缀
            val corrected = correctTypoCandidates(lower)
            for (e in engExact) addCand(e, n)
            for (c in corrected) addCand(c, n)
            // 部分输入（如 zhich）：前缀词/缩写词提前出现
            for (w in prefix) addCand(w, n)
            for (w in abbr) addCand(w, n)
            for (e in engPrefix) addCand(e, n)
        }

        // 7. 分段选词候选（前缀词 + 首音节单字），让长拼音可以逐段选择
        if (n >= 3) {
            // 优先较长的前缀整词
            for (len in n - 1 downTo 2) {
                if (result.size >= limit) break
                val sub = lower.substring(0, len)
                val userSub = userCandidatesFor(sub)
                for (w in userSub.take(2)) addCand(w, len)
                val subWords = words[sub]
                if (subWords != null) {
                    for (w in subWords.take(2)) addCand(w, len)
                }
            }
            // 首音节单字兜底（最长匹配首个合法音节）
            for (len in minOf(6, n - 1) downTo 1) {
                val chars = lookupSyllableChars(lower.substring(0, len))
                if (chars != null) {
                    for (c in chars.take(6)) addCand(c.toString(), len)
                    break
                }
            }
        }

        // 8. 补充前缀词、缩写词、英文前缀（!segmentable 分支已在上方提前加入）
        if (segmentable) {
            for (w in prefix) addCand(w, n)
            for (w in abbr) addCand(w, n)
            for (e in engPrefix) addCand(e, n)
        }

        return result.take(limit)
    }

    /** 整句最优路径 DP：每步尝试词库整词（奖励）或单音节首字，返回完整句子或 null。 */
    private fun buildBestSentence(lower: String): String? {
        val n = lower.length
        if (n <= 1) return null
        // dpScore[i] 越大越好（负无穷表示不可达）
        val dpScore = IntArray(n + 1) { Int.MIN_VALUE / 4 }
        val dpText = arrayOfNulls<String>(n + 1)
        dpScore[0] = 0
        dpText[0] = ""

        for (i in 0 until n) {
            if (dpText[i] == null) continue
            val baseScore = dpScore[i]
            val baseText = dpText[i]!!

            // 1. 尝试词库整词（最长 12 字符）
            val maxWordLen = minOf(12, n - i)
            for (len in 2..maxWordLen) {
                val sub = lower.substring(i, i + len)
                val w = words[sub]?.firstOrNull() ?: continue
                // 整词给高分奖励，倾向更长、更完整的词
                val candScore = baseScore + len * 12 + 20
                if (candScore > dpScore[i + len]) {
                    dpScore[i + len] = candScore
                    dpText[i + len] = baseText + w
                }
            }

            // 2. 尝试单音节首字（最长 6 字符）
            val maxSylLen = minOf(6, n - i)
            for (len in 1..maxSylLen) {
                val sub = lower.substring(i, i + len)
                val chars = lookupSyllableChars(sub) ?: continue
                val firstChar = chars[0]
                // 精确音节略优于模糊音节
                val exactBonus = if (dict.containsKey(sub)) 3 else 0
                val candScore = baseScore + len * 8 + exactBonus
                if (candScore > dpScore[i + len]) {
                    dpScore[i + len] = candScore
                    dpText[i + len] = baseText + firstChar
                }
            }
        }
        return dpText[n]
    }

    /** 模糊音开启时，对两音节以内词条展开模糊变体查词库。 */
    private fun expandFuzzyWordLookups(lower: String): List<String> {
        val out = LinkedHashSet<String>()
        val n = lower.length
        for (split in 1 until n) {
            val left = lower.substring(0, split)
            val right = lower.substring(split)
            if (left.length > 6 || right.length > 6) continue
            val lv = fuzzyVariants(left).filter { dict.containsKey(it) }
            if (lv.isEmpty()) continue
            val rv = fuzzyVariants(right).filter { dict.containsKey(it) }
            if (rv.isEmpty()) continue
            for (l in lv) {
                for (r in rv) {
                    words[l + r]?.forEach { out.add(it) }
                    if (out.size >= 6) return out.toList()
                }
            }
        }
        return out.toList()
    }

    /** QWERTY 邻键映射表，用于盲打单键误触纠错（如 mihao -> nihao）。 */
    private val qwertyNeighbors: Map<Char, String> = mapOf(
        'q' to "wa", 'w' to "qeas", 'e' to "wrds", 'r' to "etdf", 't' to "ryfg",
        'y' to "tugh", 'u' to "yihj", 'i' to "uojk", 'o' to "ipkl", 'p' to "ol",
        'a' to "qwsz", 's' to "awedxz", 'd' to "serfcx", 'f' to "drtgvc", 'g' to "ftyhbv",
        'h' to "gyujnb", 'j' to "huikmn", 'k' to "jiolm", 'l' to "kop",
        'z' to "asx", 'x' to "zsdc", 'c' to "xdfv", 'v' to "cfgb", 'b' to "vghn",
        'n' to "bhjm", 'm' to "njk"
    )

    /**
     * 智能拼写纠错（仅在输入无法正常切分音节时触发）：
     * 1. 相邻两字母颠倒（如 nihoa -> nihao、womne -> women、xihuna -> xihuan）
     * 2. QWERTY 邻键单字误触（如 mihao -> nihao、xihyan -> xihuan）
     */
    private fun correctTypoCandidates(lower: String): List<String> {
        val n = lower.length
        if (n !in 2..12) return emptyList()
        val out = LinkedHashSet<String>()

        fun tryFixed(fixed: String) {
            words[fixed]?.take(2)?.forEach { out.add(it) }
            if (out.size < 4) {
                buildBestSentence(fixed)?.let { out.add(it) }
            }
            if (out.size < 4 && fixed.length <= 6) {
                dict[fixed]?.take(2)?.forEach { out.add(it.toString()) }
            }
        }

        // 1. 相邻字母交换（O(n)）
        val arr = lower.toCharArray()
        for (i in 0 until n - 1) {
            if (arr[i] == arr[i + 1]) continue
            val tmp = arr[i]; arr[i] = arr[i + 1]; arr[i + 1] = tmp
            tryFixed(String(arr))
            arr[i + 1] = arr[i]; arr[i] = tmp
            if (out.size >= 4) return out.toList()
        }

        // 2. QWERTY 邻键替换（最多 1 处误触）
        for (i in 0 until n) {
            val orig = arr[i]
            val neighbors = qwertyNeighbors[orig] ?: continue
            for (nb in neighbors) {
                arr[i] = nb
                val fixed = String(arr)
                words[fixed]?.take(2)?.forEach { out.add(it) }
                if (out.size >= 4) {
                    arr[i] = orig
                    return out.toList()
                }
            }
            arr[i] = orig
        }
        return out.toList()
    }

    fun isValidSyllable(s: String) = lookupSyllableChars(s.lowercase()) != null

    // ==================== 九宫格（T9）拼音支持 ====================

    fun charToT9Digit(c: Char): Char = when (c.lowercaseChar()) {
        'a', 'b', 'c' -> '2'
        'd', 'e', 'f' -> '3'
        'g', 'h', 'i' -> '4'
        'j', 'k', 'l' -> '5'
        'm', 'n', 'o' -> '6'
        'p', 'q', 'r', 's' -> '7'
        't', 'u', 'v' -> '8'
        'w', 'x', 'y', 'z' -> '9'
        else -> '0'
    }

    fun pinyinToT9(py: String): String = buildString(py.length) {
        for (c in py) append(charToT9Digit(c))
    }

    /** 返回与当前 T9 数字串开头匹配的合法音节列表（用于九宫格左侧拼音筛选栏）。 */
    fun t9LeadingSyllables(digits: String, limit: Int = 6): List<String> {
        if (digits.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        val maxLen = minOf(6, digits.length)
        for (len in maxLen downTo 1) {
            val syls = t9Syllables[digits.substring(0, len)] ?: continue
            for (s in syls) {
                out.add(s)
                if (out.size >= limit) return out.toList()
            }
        }
        return out.toList()
    }

    /** 九宫格候选查询（支持整句 DP + 分段选词 + 左侧音节锁定 + 个人词频）。 */
    fun t9CandidatesWithSpan(
        digits: String,
        lockedPrefixPy: String = "",
        limit: Int = 20
    ): List<Candidate> {
        if (digits.isEmpty()) return emptyList()
        val n = digits.length
        val lock = lockedPrefixPy.lowercase()

        val result = ArrayList<Candidate>()
        val seen = HashSet<String>()
        fun addCand(text: String, consumed: Int) {
            if (text.isNotEmpty() && seen.add(text)) {
                result.add(Candidate(text, consumed))
            }
        }

        // 1. 个人自学习高频词（优先匹配 T9 直接学到的词，再按全拼映射匹配）
        synchronized(userFreq) {
            val matched = HashMap<String, Int>()
            if (lock.isEmpty()) {
                userFreq["t9:$digits"]?.forEach { (w, cnt) ->
                    matched[w] = (matched[w] ?: 0) + cnt
                }
            }
            for ((py, map) in userFreq) {
                if (!py.startsWith("t9:") && py.length == n && pinyinToT9(py) == digits && (lock.isEmpty() || py.startsWith(lock))) {
                    for ((w, cnt) in map) matched[w] = (matched[w] ?: 0) + cnt
                }
            }
            matched.entries.sortedByDescending { it.value }.forEach { addCand(it.key, n) }
        }

        // 2. 精确 T9 词库命中
        val exactPairs = t9Words[digits].orEmpty()
            .filter { lock.isEmpty() || it.first.startsWith(lock) }
        for ((_, w) in exactPairs) addCand(w, n)

        // 3. 整句 T9 动态规划
        val bestSentence = buildBestT9Sentence(digits, lock)
        if (bestSentence != null) addCand(bestSentence, n)

        // 4. 单音节 T9 命中
        val directSyls = t9Syllables[digits].orEmpty()
            .filter { lock.isEmpty() || it.startsWith(lock) }
        if (directSyls.isNotEmpty()) {
            // 先给每个匹配音节的前 4 个高频字，再补充其余字
            for (syl in directSyls) {
                dict[syl]?.take(4)?.forEach { addCand(it.toString(), n) }
            }
            for (syl in directSyls) {
                dict[syl]?.drop(4)?.forEach { addCand(it.toString(), n) }
            }
        }

        // 5. 分段选词：前缀 T9 整词 + 首音节单字
        if (n >= 2) {
            for (len in n - 1 downTo 2) {
                if (result.size >= limit) break
                val sub = digits.substring(0, len)
                val subPairs = t9Words[sub].orEmpty()
                    .filter { lock.isEmpty() || it.first.startsWith(lock) }
                for ((_, w) in subPairs.take(2)) addCand(w, len)
            }
            if (lock.isNotEmpty() && lock.length <= n) {
                dict[lock]?.take(8)?.forEach { addCand(it.toString(), lock.length) }
            } else {
                for (len in minOf(6, n - 1) downTo 1) {
                    val syls = t9Syllables[digits.substring(0, len)] ?: continue
                    for (syl in syls.take(3)) {
                        dict[syl]?.take(4)?.forEach { addCand(it.toString(), len) }
                    }
                    break
                }
            }
        }

        // 6. T9 前缀补全词（如输 9663 联想「我们」）
        if (result.size < limit && n in 2..8) {
            val bucket = t9WordsByFirstDigit[digits[0]]
            if (bucket != null) {
                bucket.asSequence()
                    .filter { (t9Key, pair) ->
                        t9Key.length > n && t9Key.startsWith(digits) &&
                            (lock.isEmpty() || pair.first.startsWith(lock))
                    }
                    .map { it.second.second }
                    .take(6)
                    .forEach { addCand(it, n) }
            }
        }

        return result.take(limit)
    }

    private fun buildBestT9Sentence(digits: String, lock: String): String? {
        val n = digits.length
        if (n <= 1) return null
        val dpScore = IntArray(n + 1) { Int.MIN_VALUE / 4 }
        val dpText = arrayOfNulls<String>(n + 1)
        dpScore[0] = 0
        dpText[0] = ""

        for (i in 0 until n) {
            if (dpText[i] == null) continue
            val baseScore = dpScore[i]
            val baseText = dpText[i]!!

            // 1. 尝试词库整词
            val maxWordLen = minOf(12, n - i)
            for (len in 2..maxWordLen) {
                val sub = digits.substring(i, i + len)
                val pair = t9Words[sub]?.firstOrNull {
                    i > 0 || lock.isEmpty() || it.first.startsWith(lock)
                } ?: continue
                val candScore = baseScore + len * 12 + 20
                if (candScore > dpScore[i + len]) {
                    dpScore[i + len] = candScore
                    dpText[i + len] = baseText + pair.second
                }
            }

            // 2. 尝试单音节首字
            val maxSylLen = minOf(6, n - i)
            for (len in 1..maxSylLen) {
                val sub = digits.substring(i, i + len)
                val syl = t9Syllables[sub]?.firstOrNull {
                    i > 0 || lock.isEmpty() || it.startsWith(lock)
                } ?: continue
                val ch = dict[syl]?.firstOrNull() ?: continue
                val candScore = baseScore + len * 8
                if (candScore > dpScore[i + len]) {
                    dpScore[i + len] = candScore
                    dpText[i + len] = baseText + ch
                }
            }
        }
        return dpText[n]
    }
}
