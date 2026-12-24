package com.flirty.ime

import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.ln
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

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
    private val onWordsLoaded: (() -> Unit)? = null,
    private val onT9Loaded: (() -> Unit)? = null
) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)

    @Volatile
    var fuzzyPinyin: Boolean = prefs.getBoolean("fuzzy_pinyin", false)
        set(value) {
            field = value
            prefs.edit().putBoolean("fuzzy_pinyin", value).apply()
            bumpVersion()
        }

    @Volatile
    private var enabledFuzzyRules: Set<String> = FuzzyPinyin.loadEnabledRules(appContext)

    /** 同步设置页中修改过的模糊音总开关与 12 项细粒度规则。 */
    fun reloadFuzzyRules() {
        fuzzyPinyin = prefs.getBoolean("fuzzy_pinyin", false)
        enabledFuzzyRules = FuzzyPinyin.loadEnabledRules(appContext)
        bumpVersion()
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

    /** 纯逻辑核心（零 Context），注入 dict 与用户词频快照。 */
    private val core = PinyinCore(dict) { py ->
        synchronized(userFreq) {
            userFreq[py]?.entries?.sortedByDescending { it.value }?.map { it.key to it.value }.orEmpty()
        }
    }

    @Volatile
    private var cacheVersion: Int = 0

    private val cacheLock = Any()
    private val candidateCache = LinkedHashMap<String, List<Candidate>>(256, 0.75f, true)

    private fun bumpVersion() {
        cacheVersion++
        synchronized(cacheLock) { candidateCache.clear() }
    }

    private fun cacheGet(key: String): List<Candidate>? = synchronized(cacheLock) { candidateCache[key] }

    private fun cachePut(key: String, value: List<Candidate>) {
        synchronized(cacheLock) {
            candidateCache[key] = value
            while (candidateCache.size > 256) {
                val it = candidateCache.entries.iterator()
                it.next()
                it.remove()
            }
        }
    }

    @Volatile
    private var words: Map<String, List<WordEntry>> = emptyMap()

    @Volatile
    private var wordsByFirstChar: Map<Char, List<Pair<String, List<WordEntry>>>> = emptyMap()

    /** 缩写匹配高频子集：words.txt 文件顺序前 40,000 个 key（按全局词频排序）。 */
    @Volatile
    private var highFreqAbbr: List<Pair<String, List<WordEntry>>> = emptyList()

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
    private var t9Words: Map<String, List<Pair<String, WordEntry>>> = emptyMap()

    /** 九宫格词库按首数字分桶，用于前缀联想。 */
    @Volatile
    private var t9WordsByFirstDigit: Map<Char, List<Pair<String, Pair<String, WordEntry>>>> = emptyMap()

    @Volatile
    private var t9Ready: Boolean = false

    private val t9Building = AtomicBoolean(false)

    /** 词库加载完成后按需构建 T9 索引（懒加载，避免首屏与全拼查询争抢主线程资源）。 */
    fun preloadT9Index() = ensureT9Index()

    fun ensureT9Index() {
        if (t9Ready || words.isEmpty()) return
        if (!t9Building.compareAndSet(false, true)) return
        Thread({
            try {
                val t9Map = HashMap<String, ArrayList<Pair<String, WordEntry>>>(words.size)
                val t9Buckets = HashMap<Char, ArrayList<Pair<String, Pair<String, WordEntry>>>>(9)
                for ((key, entries) in words) {
                    val t9 = core.pinyinToT9(key)
                    if (t9.isEmpty() || t9[0] !in '2'..'9') continue
                    val t9List = t9Map.getOrPut(t9) { ArrayList() }
                    val firstDigitBucket = t9Buckets.getOrPut(t9[0]) { ArrayList() }
                    for (entry in entries) {
                        val pair = key to entry
                        t9List.add(pair)
                        if (firstDigitBucket.size < 12000) {
                            firstDigitBucket.add(t9 to pair)
                        }
                    }
                }
                t9Words = t9Map
                t9WordsByFirstDigit = t9Buckets
                t9Ready = true
                onT9Loaded?.invoke()
            } catch (_: Throwable) {
            } finally {
                t9Building.set(false)
            }
        }, "PinyinT9IndexBuilder").start()
    }

    /** 个人自学习词频：pinyin -> { word -> count } */
    private val userFreq = HashMap<String, MutableMap<String, Int>>()

    /** 动态下一词联想：prevWord -> { nextWord -> count } */
    private val userBigrams = HashMap<String, MutableMap<String, Int>>()

    /** 上下文三元联想："prev2|prev1" -> { nextWord -> count }（上限 200 组） */
    private val userTrigrams = HashMap<String, MutableMap<String, Int>>()

    /** 个人词频后台防抖落盘执行器（1.5s 合并写盘，避免每次选词全量序列化 JSON）。 */
    private val persistExecutor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "PinyinUserDictSaver").apply { isDaemon = true }
    }
    private val persistLock = Any()
    private var pendingSave: ScheduledFuture<*>? = null
    private val userDictDirty = AtomicBoolean(false)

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
            loadUserDict(clearFirst = false)
            try {
                val m = LinkedHashMap<String, List<WordEntry>>(150000)
                val buckets = HashMap<Char, ArrayList<Pair<String, List<WordEntry>>>>(26)
                val firstWords = HashMap<Char, ArrayList<String>>(2048)
                val highFreq = ArrayList<Pair<String, List<WordEntry>>>(40000)
                appContext.assets.open("words.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        val sep = line.indexOf(':')
                        if (sep <= 0 || sep >= line.length - 1) continue
                        val key = line.substring(0, sep)
                        val entries = line.substring(sep + 1).split(',').mapNotNull { item ->
                            val hash = item.indexOf('#')
                            if (hash > 0) {
                                WordEntry(item.substring(0, hash), item.substring(hash + 1).toIntOrNull() ?: 0)
                            } else if (item.isNotEmpty()) {
                                WordEntry(item)
                            } else null
                        }
                        if (entries.isEmpty()) continue
                        m[key] = entries
                        val bucketPair = key to entries
                        buckets.getOrPut(key[0]) { ArrayList() }.add(bucketPair)
                        if (highFreq.size < 40000) highFreq.add(bucketPair)
                        for (entry in entries) {
                            val w = entry.word
                            if (w.length >= 2) {
                                val fb = firstWords.getOrPut(w[0]) { ArrayList() }
                                if (fb.size < 6) {
                                    val suffix = w.substring(1)
                                    if (!fb.contains(suffix)) fb.add(suffix)
                                }
                            }
                        }
                    }
                }
                for (bucket in buckets.values) bucket.sortBy { it.first }
                // 字级 Bigram / 字频（可选资产，缺失则回落字频加权）
                var bigramMap: Map<Pair<Char, Char>, Double> = emptyMap()
                var charFreqMap: Map<Char, Double> = emptyMap()
                try {
                    val b = HashMap<Pair<Char, Char>, Double>()
                    appContext.assets.open("char_bigram.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                        for (line in lines) {
                            val sep = line.indexOf(':')
                            if (sep < 2) continue
                            val pair = line.substring(0, sep).split(',')
                            if (pair.size == 2 && pair[0].length == 1 && pair[1].length == 1) {
                                val w = line.substring(sep + 1).toDoubleOrNull() ?: continue
                                if (w > 0) b[pair[0][0] to pair[1][0]] = ln(1.0 + w)
                            }
                        }
                    }
                    bigramMap = b
                } catch (_: Throwable) {
                }
                try {
                    val c = HashMap<Char, Double>()
                    appContext.assets.open("char_freq.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                        for (line in lines) {
                            val sep = line.indexOf(':')
                            if (sep != 1) continue
                            val w = line.substring(sep + 1).toDoubleOrNull() ?: continue
                            if (w > 0) c[line[0]] = ln(1.0 + w)
                        }
                    }
                    charFreqMap = c
                } catch (_: Throwable) {
                }
                core.updateWords(m)
                core.updateBigram(bigramMap)
                core.updateCharFreq(charFreqMap)
                wordsByFirstChar = buckets
                wordsByFirst = firstWords
                highFreqAbbr = highFreq
                words = m
                bumpVersion()
                onWordsLoaded?.invoke()
            } catch (t: Throwable) {
                // 词库加载失败时仍可使用单字表；记录异常便于定位（words 为空时候选栏将无中文候选）
                android.util.Log.w("PinyinEngine", "words.txt load failed", t)
            }
        }, "PinyinWordLoader").start()
    }

    private fun loadUserDict(clearFirst: Boolean = true) {
        try {
            val raw = prefs.getString("user_freq_json", null)
            synchronized(userFreq) {
                if (clearFirst) userFreq.clear()
                if (!raw.isNullOrBlank()) {
                    val root = JSONObject(raw)
                    for (py in root.keys()) {
                        val inner = root.getJSONObject(py)
                        val map = userFreq.getOrPut(py) { HashMap() }
                        for (w in inner.keys()) {
                            val loaded = inner.getInt(w)
                            map[w] = if (clearFirst) loaded else (map[w] ?: 0) + loaded
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }
        try {
            val rawBg = prefs.getString("user_bigrams_json", null)
            synchronized(userBigrams) {
                if (clearFirst) userBigrams.clear()
                if (!rawBg.isNullOrBlank()) {
                    val root = JSONObject(rawBg)
                    for (prev in root.keys()) {
                        val inner = root.getJSONObject(prev)
                        val map = userBigrams.getOrPut(prev) { HashMap() }
                        for (w in inner.keys()) {
                            val loaded = inner.getInt(w)
                            map[w] = if (clearFirst) loaded else (map[w] ?: 0) + loaded
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }
        try {
            val rawTg = prefs.getString("user_trigrams_json", null)
            synchronized(userTrigrams) {
                if (clearFirst) userTrigrams.clear()
                if (!rawTg.isNullOrBlank()) {
                    val root = JSONObject(rawTg)
                    for (ctx in root.keys()) {
                        val inner = root.getJSONObject(ctx)
                        val map = userTrigrams.getOrPut(ctx) { HashMap() }
                        for (w in inner.keys()) {
                            val loaded = inner.getInt(w)
                            map[w] = if (clearFirst) loaded else (map[w] ?: 0) + loaded
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }
        bumpVersion()
    }

    /** 释放个人词频后台落盘线程池（服务销毁时先同步 flush 脏数据，避免丢词与线程泄漏）。 */
    fun shutdown() {
        try {
            synchronized(persistLock) {
                pendingSave?.cancel(false)
                pendingSave = null
            }
            if (userDictDirty.getAndSet(false)) {
                persistUserDictNow()
            }
            persistExecutor.shutdown()
        } catch (_: Throwable) {
        }
    }

    /** 导入备份后热重载个人自学习词频。 */
    fun reloadUserDict() {
        loadUserDict(clearFirst = true)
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
        if (removed) {
            bumpVersion()
            saveUserDictAsync()
        }
        return removed
    }

    private fun saveUserDictAsync() {
        userDictDirty.set(true)
        synchronized(persistLock) {
            pendingSave?.cancel(false)
            try {
                pendingSave = persistExecutor.schedule({
                    if (userDictDirty.getAndSet(false)) {
                        persistUserDictNow()
                    }
                }, 1500L, TimeUnit.MILLISECONDS)
            } catch (_: Throwable) {
            }
        }
    }

    private fun persistUserDictNow() {
        try {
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
            val tgSnapshot = synchronized(userTrigrams) {
                val entries = if (userTrigrams.size > 200) {
                    userTrigrams.entries.sortedByDescending { e -> e.value.values.sum() }.take(200)
                } else {
                    userTrigrams.entries.toList()
                }
                JSONObject().apply {
                    for ((ctx, map) in entries) {
                        val inner = JSONObject()
                        val topNext = if (map.size > 4) {
                            map.entries.sortedByDescending { it.value }.take(4)
                        } else {
                            map.entries.toList()
                        }
                        for ((w, cnt) in topNext) inner.put(w, cnt)
                        put(ctx, inner)
                    }
                }.toString()
            }
            prefs.edit()
                .putString("user_freq_json", snapshot)
                .putString("user_bigrams_json", bgSnapshot)
                .putString("user_trigrams_json", tgSnapshot)
                .apply()
        } catch (_: Throwable) {
        }
    }

    /** 记录用户选词，用于个人词频自学习与动态二元/三元联想（均持久化）。 */
    fun recordSelection(pinyin: String, word: String, prevWord: String = "", prevPrevWord: String = "") {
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
            val p2 = prevPrevWord.trim()
            if (p2.isNotEmpty() && p2.length <= 8) {
                val tgKey = "$p2|$prev"
                synchronized(userTrigrams) {
                    val map = userTrigrams.getOrPut(tgKey) { HashMap() }
                    map[word] = (map[word] ?: 0) + 1
                }
            }
        }
        if (dirty) {
            bumpVersion()
            saveUserDictAsync()
        }
    }

    /** 记录 9 键 T9 选词，复用持久化个人词频表（键名 t9:<digits>）与上下文联想。 */
    fun recordT9Selection(digits: String, word: String, prevWord: String = "", prevPrevWord: String = "") {
        val clean = digits.filter { it in '2'..'9' }
        val key = if (clean.isNotEmpty()) "t9:$clean" else ""
        recordSelection(key, word, prevWord, prevPrevWord)
    }

    private fun userCandidatesFor(pinyin: String): List<String> = synchronized(userFreq) {
        val map = userFreq[pinyin] ?: return emptyList()
        map.entries.sortedByDescending { it.value }.map { it.key }
    }

    /** 根据刚上屏的字/词（可选前序词实现 Trigram 联想），返回下一词联想候选。 */
    fun nextWordPredictions(lastCommitted: String, limit: Int = 8, prevWord: String = ""): List<String> {
        val s = lastCommitted.trim()
        if (s.isEmpty()) return emptyList()
        val out = LinkedHashSet<String>()
        // 0. 动态用户 Trigram 联想最优先（双词上下文）
        val p2 = prevWord.trim()
        if (p2.isNotEmpty()) {
            synchronized(userTrigrams) {
                userTrigrams["$p2|$s"]?.entries?.sortedByDescending { it.value }?.forEach { out.add(it.key) }
            }
        }
        // 1. 动态用户 Bigram 联想优先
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
    private fun fuzzyVariants(syl: String): List<String> =
        core.fuzzyVariants(syl, fuzzyPinyin, enabledFuzzyRules)

    /** 查询单个音节的候选字（精确匹配优先，委托 PinyinCore）。 */
    private fun lookupSyllableChars(syl: String): String? =
        core.lookupSyllableChars(syl.lowercase(), fuzzyPinyin, enabledFuzzyRules)

    /** input 是否为 full 的子序列（首字母须一致，用于缩写拼音匹配）。 */
    private fun isSubseq(input: String, full: String): Boolean =
        input.isNotEmpty() && full.isNotEmpty() && input[0] == full[0] && core.isSubseq(input, full)

    /** 兼容旧调用，返回纯文本候选列表。 */
    fun candidates(pinyin: String, limit: Int = 20): List<String> =
        candidatesWithSpan(pinyin, limit).map { it.text }

    /** 将双拼输入串实时解码为带分词符的全拼（如小鹤 nihk -> ni'hao）。 */
    fun decodeShuangpin(scheme: ShuangpinScheme, raw: String): String =
        Shuangpin.decode(scheme, raw, dict.keys).first

    /** 双拼模式候选：将双拼串解码为带分词符的全拼后复用全套词库、整句 DP 与精确分段消耗映射。 */
    fun shuangpinCandidatesWithSpan(
        scheme: ShuangpinScheme,
        raw: String,
        limit: Int = 20
    ): List<Candidate> {
        if (raw.isEmpty()) return emptyList()
        if (scheme == ShuangpinScheme.NONE) return candidatesWithSpan(raw, limit)
        val res = Shuangpin.decodeDetailed(scheme, raw, dict.keys)
        val decoded = res.decoded
        if (decoded.isEmpty()) return emptyList()

        fun mapConsumed(decConsumed: Int, decLen: Int, decEnds: IntArray): Int {
            if (decConsumed >= decLen || decEnds.isEmpty()) return raw.length
            // 按对应解码串自身每段的结束位置映射回原始双拼串长度（含可能的尾随 '）
            for (i in decEnds.indices) {
                val end = decEnds[i]
                if (decConsumed <= end || decConsumed == end + 1) {
                    return res.rawEnds[i].coerceIn(1, raw.length)
                }
            }
            return raw.length
        }

        val out = ArrayList<Candidate>(limit)
        val seen = HashSet<String>(limit * 2)
        fun addMapped(c: Candidate, mapped: Int) {
            if (c.text.isNotEmpty() && seen.add(c.text)) {
                out.add(Candidate(c.text, mapped))
            }
        }

        val base = candidatesWithSpan(decoded, limit)
        for (c in base) {
            addMapped(c, mapConsumed(c.consumed, decoded.length, res.decodedEnds))
        }
        // 微软双拼 ly/ny 等存在双解时（如 lv/ling），使用各自独立的段偏移表映射消耗长度
        if (res.altResults.isNotEmpty() && out.size < limit) {
            val altLimit = maxOf(1, limit / 2)
            for ((altStr, altEnds) in res.altResults) {
                for (c in candidatesWithSpan(altStr, altLimit)) {
                    val mapped = mapConsumed(c.consumed, altStr.length, altEnds)
                    addMapped(c, mapped)
                    if (out.size >= limit) break
                }
                if (out.size >= limit) break
            }
        }
        return out.take(limit)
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
            if (text.isNotEmpty() && seen.add(text)) {
                result.add(Candidate(text, consumed))
            }
        }

        val cacheKey = if (lower.contains('\'')) null else
            "$lower|$fuzzyPinyin|${enabledFuzzyRules.hashCode()}|$cacheVersion|$limit|${words.isEmpty()}"
        var useCache = cacheKey != null
        if (cacheKey != null) {
            cacheGet(cacheKey)?.let { return it }
        }

        // 0. 含手动分词符 '（如 xi'an -> 西安、xi'an'shi -> 西安市、双拼解码串 wo'xi'huan'ni）
        if (lower.contains('\'')) {
            val segList = ArrayList<String>()
            val segEnds = ArrayList<Int>()
            var pos = 0
            while (pos < n) {
                if (lower[pos] == '\'') {
                    pos++
                    continue
                }
                val nextSep = lower.indexOf('\'', pos)
                val end = if (nextSep < 0) n else nextSep
                segList.add(lower.substring(pos, end))
                var consumeEnd = end
                while (consumeEnd < n && lower[consumeEnd] == '\'') consumeEnd++
                segEnds.add(consumeEnd)
                pos = consumeEnd
            }
            if (segList.isEmpty()) return emptyList()

            val joined = segList.joinToString("")
            val segCount = segList.size
            val lastSeg = segList.last()
            val lastSegValid = lookupSyllableChars(lastSeg) != null ||
                words.containsKey(lastSeg) ||
                (lastSeg.length >= 2 && core.buildKBestSentences(lastSeg, fuzzyPinyin, enabledFuzzyRules, k = 1).isNotEmpty())

            // 0.1 个人词频与词库整词命中（过滤字数少于分词段数的歧义单字，如 xi'an 过滤掉「先」）
            for (w in userCandidatesFor(lower)) addCand(w, n)
            for (w in userCandidatesFor(joined)) {
                if (w.length >= segCount) addCand(w, n)
            }
            val exactWords = core.wordTexts(joined).filter { it.length >= segCount }
            for (w in exactWords) addCand(w, n)
            if (fuzzyPinyin && joined.length <= 12) {
                for (w in core.expandFuzzyWordLookups(joined, fuzzyPinyin, enabledFuzzyRules)) {
                    if (w.length >= segCount) addCand(w, n)
                }
            }

            // 0.2 末尾段为未打完的声母（如双拼 ni'h）时，优先词库前缀补全（nih -> 你好）
            if (!lastSegValid && joined.length in 2..14) {
                val bucket = wordsByFirstChar[joined[0]]
                if (bucket != null) {
                    core.topPrefixWords(bucket, joined, limit = 6, minWordLen = segCount)
                        .forEach { addCand(it, n) }
                }
            }

            // 0.3 分词对齐整句 DP（支持 3 字以上双拼长句 wo'xi'huan'ni -> 我喜欢你）
            if (lastSegValid) {
                core.buildKBestSegmentedSentence(segList, fuzzyPinyin, enabledFuzzyRules)?.let { addCand(it, n) }
            }

            // 0.4 多段前缀选词（从 segCount-1 递减到 2，让长句可按词分段选择）
            if (segCount >= 3) {
                for (k in segCount - 1 downTo 2) {
                    if (result.size >= limit) break
                    val prefixJoined = segList.subList(0, k).joinToString("")
                    val consumeLen = segEnds[k - 1].coerceIn(1, n)
                    for (w in userCandidatesFor(prefixJoined).take(2)) {
                        if (w.length >= k) addCand(w, consumeLen)
                    }
                    core.wordTexts(prefixJoined).filter { it.length >= k }.take(2).forEach {
                        addCand(it, consumeLen)
                    }
                    if (k >= 2 && result.size < limit) {
                        core.buildKBestSegmentedSentence(segList.subList(0, k), fuzzyPinyin, enabledFuzzyRules)?.let {
                            addCand(it, consumeLen)
                        }
                    }
                }
            }

            // 0.5 仅 2 段且均完整时补充次优组合
            if (segCount == 2 && lastSegValid) {
                val c0 = candidatesWithSpan(segList[0], 3)
                val c1 = candidatesWithSpan(segList[1], 2)
                if (c0.size > 1 && c1.isNotEmpty()) {
                    addCand(c0[1].text + c1[0].text, n)
                }
            }

            // 0.6 第一段分段选词候选（消耗第一段 + 紧随其后的 '）
            val firstSeg = segList.first()
            val firstConsume = segEnds.first().coerceIn(1, n)
            for (c in candidatesWithSpan(firstSeg, 8)) {
                addCand(c.text, firstConsume)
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
            useCache = false
            // 先放精确词首位（如「日期」「时间」），紧接着放动态日期/时间
            core.wordTexts(lower).firstOrNull()?.let { addCand(it, n) }
            for (dt in dtShorts) addCand(dt, n)
        }

        // 2. 精确词库命中（含模糊音变体）
        val exactWords = core.wordEntries(lower)
        // 模糊音展开与精确词并存（cheshi 既出「车市」也出「测试」），仅短串才展开
        val fuzzyExactWords = if (fuzzyPinyin && n <= 12) {
            core.expandFuzzyWordLookups(lower, fuzzyPinyin, enabledFuzzyRules)
        } else {
            emptyList()
        }

        // 3. 单音节直接命中
        val singleChars = lookupSyllableChars(lower)?.map { it.toString() } ?: emptyList()

        // 4. 整句动态规划切分（优先整词 > 高频单字），解决长句如 woxihuanni / womendoushizhongguoren
        val kBest = core.buildKBestSentences(lower, fuzzyPinyin, enabledFuzzyRules, k = 8)
        val sentenceBest = kBest.firstOrNull()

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
        // 前缀：二分定位后单趟维护 Top-6 高频词（保留词频用于输入中联想前置）
        val prefixEntries = if (bucket != null && n in 2..12) {
            core.topPrefixEntries(bucket, lower, limit = 6)
        } else emptyList()
        val prefix = prefixEntries.map { it.word }
        // 高权重前缀整词（log1p(权重)*1000 >= 10500，约对应原始权重 >= 3.6 万），供 composing 期间提前联想
        val hotPrefixWords = prefixEntries.filter { it.freq >= 10500 }.take(3).map { it.word }

        // 缩写：只扫高频子集（文件顺序前 40,000 key），避免整桶线性扫描
        val abbr = if (n in 2..8 && prefix.size < 6) {
            highFreqAbbr.asSequence()
                .filter { !it.first.startsWith(lower) && isSubseq(lower, it.first) }
                .flatMap { it.second.map { e -> e.word }.asSequence() }
                .take(6 - prefix.size)
                .toList()
        } else emptyList()

        val segmentable = singleChars.isNotEmpty() || sentenceBest != null || exactWords.isNotEmpty() || fuzzyExactWords.isNotEmpty()

        if (segmentable) {
            // 分层：高频精确词（前 3）> 模糊词 > 2 音节组合/K-Best（保留 6 个槽位）> 纠错 > 单音节 > 低频精确词
            for (w in exactWords.take(3)) addCand(w.word, n)
            for (w in fuzzyExactWords) addCand(w, n)
            if (n <= 6) {
                val groups = core.twoSyllableComboGroups(lower, fuzzyPinyin, enabledFuzzyRules)
                if (groups.isNotEmpty()) {
                    var added = 0
                    var idx = 0
                    while (added < 6) {
                        var progressed = false
                        for (group in groups) {
                            if (idx < group.combos.size && added < 6) {
                                addCand(group.combos[idx].first, n)
                                added++
                                progressed = true
                            }
                        }
                        if (!progressed) break
                        idx++
                    }
                }
                for (combo in core.pseudoYangGeCombos(lower, fuzzyPinyin, enabledFuzzyRules).take(6)) {
                    addCand(combo.first, n)
                }
            }
            for (w in kBest.take(4)) addCand(w, n)
            // 即使可被切分为生僻字组合（如 mieyou→灭有、kuiale→亏阿了），无精确词/单音节时仍尝试相邻交换纠错
            if (exactWords.isEmpty() && fuzzyExactWords.isEmpty() && singleChars.isEmpty() && n in 4..10) {
                for (c in core.correctTypoCandidates(lower, fuzzyPinyin, enabledFuzzyRules, swapWordsOnly = true)) addCand(c, n)
            }
            if (singleChars.isNotEmpty()) {
                // 单音节输入（如 wo / ni）：前 2 个高频单字后紧跟高权前缀整词（如 我们/我的），再补其余单字
                for (c in singleChars.take(2)) addCand(c, n)
                for (e in engExact) addCand(e, n)
                for (w in hotPrefixWords) addCand(w, n)
                for (c in singleChars.drop(2)) addCand(c, n)
            } else {
                for (e in engExact) addCand(e, n)
                for (w in hotPrefixWords.take(2)) addCand(w, n)
            }
            // 低频精确词垫底（高频前 3 已在上面加入）
            for (w in exactWords.drop(3)) addCand(w.word, n)
        } else {
            // 非完整拼音（如 ok / wifi / github / nihoa / mihao）：
            // 先尝试智能拼写纠错（相邻颠倒 / QWERTY 邻键误触），再给英文精确/前缀
            val corrected = core.correctTypoCandidates(lower, fuzzyPinyin, enabledFuzzyRules, swapWordsOnly = false, allowEditDistance = true)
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
                for (w in core.wordTexts(sub).take(2)) addCand(w, len)
            }
            // 首音节单字兜底：同时取最长与次长合法音节（如 yang 与 yan），避免只出 yang 前 6 字
            var foundSyllables = 0
            for (len in minOf(6, n - 1) downTo 1) {
                if (foundSyllables >= 2) break
                val chars = lookupSyllableChars(lower.substring(0, len))
                if (chars != null) {
                    for (c in chars.take(6)) addCand(c.toString(), len)
                    foundSyllables++
                }
            }
        }

        // 8. 补充前缀词、缩写词、英文前缀（!segmentable 分支已在上方提前加入）
        if (segmentable) {
            for (w in prefix) addCand(w, n)
            for (w in abbr) addCand(w, n)
            for (e in engPrefix) addCand(e, n)
        }

        val out = result.take(limit)
        if (useCache && cacheKey != null) cachePut(cacheKey, out)
        return out
    }

    fun isValidSyllable(s: String) = lookupSyllableChars(s.lowercase()) != null

    // ==================== 九宫格（T9）拼音支持 ====================

    fun charToT9Digit(c: Char): Char = core.charToT9Digit(c)

    fun pinyinToT9(py: String): String = core.pinyinToT9(py)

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
        ensureT9Index()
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
        for ((_, entry) in exactPairs) addCand(entry.word, n)

        // 3. 整句 T9 动态规划（零拷贝直查 t9Words）
        val bestSentence = core.buildBestT9Sentence(
            digits, lock, t9Syllables,
            t9Words,
            fuzzyPinyin, enabledFuzzyRules
        )
        if (bestSentence != null) addCand(bestSentence, n)

        // 4. 单音节 T9 命中（支持模糊音展开）
        val directSyls = t9Syllables[digits].orEmpty()
            .filter { lock.isEmpty() || it.startsWith(lock) }
        if (directSyls.isNotEmpty()) {
            // 先给每个匹配音节的前 4 个高频字，再补充其余字
            for (syl in directSyls) {
                lookupSyllableChars(syl)?.take(4)?.forEach { addCand(it.toString(), n) }
            }
            for (syl in directSyls) {
                lookupSyllableChars(syl)?.drop(4)?.forEach { addCand(it.toString(), n) }
            }
        }

        // 5. 分段选词：前缀 T9 整词 + 首音节单字
        if (n >= 2) {
            for (len in n - 1 downTo 2) {
                if (result.size >= limit) break
                val sub = digits.substring(0, len)
                val subPairs = t9Words[sub].orEmpty()
                    .filter { lock.isEmpty() || it.first.startsWith(lock) }
                for ((_, entry) in subPairs.take(2)) addCand(entry.word, len)
            }
            if (lock.isNotEmpty() && lock.length <= n) {
                // 支持双音节锁定前缀的分段选词（整词/K-Best 优先，单音节兜底）
                core.wordTexts(lock).take(4).forEach { addCand(it, lock.length) }
                lookupSyllableChars(lock)?.take(8)?.forEach { addCand(it.toString(), lock.length) }
                if (result.size < limit && lock.length >= 2) {
                    core.buildKBestSentences(lock, fuzzyPinyin, enabledFuzzyRules, k = 2)
                        .forEach { addCand(it, lock.length) }
                }
            } else {
                for (len in minOf(6, n - 1) downTo 1) {
                    val syls = t9Syllables[digits.substring(0, len)] ?: continue
                    for (syl in syls.take(3)) {
                        lookupSyllableChars(syl)?.take(4)?.forEach { addCand(it.toString(), len) }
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
                    .map { it.second.second.word }
                    .take(6)
                    .forEach { addCand(it, n) }
            }
        }

        return result.take(limit)
    }
}
