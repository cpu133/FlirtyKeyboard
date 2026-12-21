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

        // 能完整切分成音节时：精确词 > 单字/组合 > 前缀/缩写；否则：精确词 > 前缀/缩写 > 组合
        val segmentable = segs[0]?.isNotEmpty() == true
        val merged = if (segmentable) {
            exact + combo + prefix + abbr
        } else {
            exact + prefix + abbr + combo
        }
        return merged.distinct().take(limit)
    }

    fun isValidSyllable(s: String) = dict.containsKey(s.lowercase())
}
