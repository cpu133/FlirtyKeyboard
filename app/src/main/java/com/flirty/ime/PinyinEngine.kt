package com.flirty.ime

import android.content.Context
import org.json.JSONObject

/**
 * 拼音引擎：资产文件 pinyin_dict.json 为 {音节: "按频率排序的候选字"}，
 * words.json 为按词频排序的词表。
 * 单字表体积小同步加载；词库异步加载并按首字母分桶，避免阻塞主线程与全表扫描。
 */
class PinyinEngine(
    context: Context,
    private val onWordsLoaded: (() -> Unit)? = null
) {

    private val appContext = context.applicationContext

    private val dict: Map<String, String> = run {
        val json = appContext.assets.open("pinyin_dict.json").bufferedReader().readText()
        val obj = JSONObject(json)
        val m = HashMap<String, String>(obj.length())
        for (key in obj.keys()) m[key] = obj.getString(key)
        // 多音字补丁：音节 -> 额外候选
        val poly = mapOf(
            "hang" to "行", "xing" to "行", "hai" to "还", "huan" to "还",
            "du" to "都", "dou" to "都", "zhang" to "长", "chang" to "长",
            "zhao" to "着", "zhe" to "着", "yue" to "乐", "le" to "乐",
            "gan" to "干", "shao" to "少", "pian" to "便", "bian" to "便",
            "cha" to "差", "chai" to "差", "dan" to "弹", "tan" to "弹",
            "fa" to "发", "kuai" to "会", "jiao" to "觉", "jia" to "假",
            "ka" to "卡", "qia" to "卡", "kong" to "空", "la" to "落",
            "luo" to "落", "mu" to "模", "mo" to "模", "ning" to "宁",
            "pao" to "炮", "piao" to "漂", "qiang" to "强", "qing" to "亲",
            "she" to "舍", "shi" to "什", "shu" to "数", "shui" to "说",
            "xiu" to "宿", "di" to "提", "tie" to "帖", "wu" to "亡",
            "yi" to "尾", "ji" to "系", "xue" to "削", "xiao" to "肖",
            "ying" to "应", "yong" to "佣", "yu" to "与", "liao" to "撩"
        )
        for ((syl, extra) in poly) {
            val cur = m[syl] ?: ""
            for (c in extra) if (c !in cur) {
                m[syl] = if (syl == "le") cur + c else c + cur
            }
        }
        m
    }

    @Volatile
    private var words: Map<String, List<String>> = emptyMap()

    @Volatile
    private var wordsByFirstChar: Map<Char, List<Pair<String, List<String>>>> = emptyMap()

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

    init {
        Thread({
            try {
                val json = appContext.assets.open("words.json").bufferedReader().readText()
                val obj = JSONObject(json)
                val m = LinkedHashMap<String, List<String>>(obj.length())
                val buckets = HashMap<Char, ArrayList<Pair<String, List<String>>>>(26)
                for (key in obj.keys()) {
                    val arr = obj.getJSONArray(key)
                    val list = ArrayList<String>(arr.length())
                    for (i in 0 until arr.length()) list.add(arr.getString(i))
                    m[key] = list
                    if (key.isNotEmpty()) {
                        buckets.getOrPut(key[0]) { ArrayList() }.add(key to list)
                    }
                }
                words = m
                wordsByFirstChar = buckets
                onWordsLoaded?.invoke()
            } catch (_: Throwable) {
                // 词库加载失败时仍可使用单字表
            }
        }, "PinyinWordLoader").start()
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

    /** 返回当前拼音串的候选，最多 limit 个（已去重）。 */
    fun candidates(pinyin: String, limit: Int = 20): List<String> {
        if (pinyin.isEmpty()) return emptyList()
        val lower = pinyin.lowercase()
        val n = lower.length

        // 单音节直接命中时，不截断到 5 个字，支持完整选字
        val singleChars = dict[lower]?.map { it.toString() } ?: emptyList()

        // 动态规划切分多音节
        val segs = arrayOfNulls<List<Pair<Int, String>>>(n + 1)
        segs[n] = emptyList()
        for (i in n - 1 downTo 0) {
            val list = ArrayList<Pair<Int, String>>()
            var len = 6
            while (len >= 1) {
                if (i + len <= n) {
                    val chars = dict[lower.substring(i, i + len)]
                    val endsHere = i + len == n
                    val restOk = segs[i + len]?.isNotEmpty() == true
                    if (chars != null && (endsHere || restOk)) {
                        list.add(len to chars)
                    }
                }
                len--
                if (list.size >= 30) break
            }
            segs[i] = list
        }

        val out = ArrayList<Pair<Int, String>>()
        if (singleChars.isEmpty()) {
            fun rec(pos: Int, acc: StringBuilder, score: Int) {
                if (out.size >= limit * 3) return
                if (pos == n) {
                    if (acc.isNotEmpty()) out.add(score to acc.toString())
                    return
                }
                for ((len, chars) in segs[pos] ?: emptyList()) {
                    if (out.size >= limit * 3) return
                    for ((ci, c) in chars.take(5).withIndex()) {
                        acc.append(c)
                        rec(pos + len, acc, score + ci)
                        acc.deleteCharAt(acc.length - 1)
                        if (out.size >= limit * 3) return
                    }
                }
            }
            rec(0, StringBuilder(), 0)
        }
        val combo = if (singleChars.isNotEmpty()) {
            singleChars
        } else {
            out.sortedBy { it.first }.map { it.second }
        }

        val exact = words[lower] ?: emptyList()
        val bucket = wordsByFirstChar[lower[0]]
        val prefix = if (bucket != null && n in 2..12) {
            bucket.asSequence()
                .filter { it.first.length > n && it.first.startsWith(lower) }
                .flatMap { it.second.asSequence() }
                .take(8)
                .toList()
        } else emptyList()

        val abbr = if (bucket != null && n in 2..8 && prefix.size < 8) {
            bucket.asSequence()
                .filter { !it.first.startsWith(lower) && isSubseq(lower, it.first) }
                .flatMap { it.second.asSequence() }
                .take(8 - prefix.size)
                .toList()
        } else emptyList()

        // 中英混输匹配：精确英文词 + 英文前缀词
        val engExact = englishWords[lower] ?: emptyList()
        val engPrefix = if (n >= 2) {
            englishWords.entries.asSequence()
                .filter { it.key.length > n && it.key.startsWith(lower) }
                .flatMap { it.value.asSequence() }
                .take(4)
                .toList()
        } else emptyList()

        // 能完整切分成音节时：精确中文词 > 单字/组合（前3后插入精确英文词） > 前缀/缩写
        // 不能切分成音节时（如 ok/wifi/github/hello）：精确英文词优先 > 英文前缀 > 中文缩写
        val segmentable = segs[0]?.isNotEmpty() == true
        val merged = if (segmentable) {
            val zhPrimary = (exact + combo).distinct()
            if (engExact.isNotEmpty()) {
                zhPrimary.take(3) + engExact + zhPrimary.drop(3) + prefix + abbr + engPrefix
            } else {
                zhPrimary + prefix + abbr + engPrefix
            }
        } else {
            exact + engExact + engPrefix + prefix + abbr + combo
        }
        return merged.distinct().take(limit)
    }

    fun isValidSyllable(s: String) = dict.containsKey(s.lowercase())
}
