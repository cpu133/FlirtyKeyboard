package com.flirty.ime

/**
 * 双拼解码器：支持「小鹤双拼」「自然码」「微软双拼」，将双拼键串实时解码为标准全拼，
 * 直接复用 PinyinEngine 的全套 5 万词库、整句 DP、模糊拼音与个人词频自学习。
 */
enum class ShuangpinScheme(val prefValue: String, val label: String) {
    NONE("none", "全拼"),
    XIAOHE("xiaohe", "小鹤双拼"),
    ZRM("zrm", "自然码"),
    MSPY("mspy", "微软双拼");

    companion object {
        fun fromPref(v: String?): ShuangpinScheme = when (v) {
            "xiaohe" -> XIAOHE
            "zrm" -> ZRM
            "mspy" -> MSPY
            else -> NONE
        }
    }
}

object Shuangpin {

    private val initials = mapOf(
        'u' to "sh",
        'i' to "ch",
        'v' to "zh"
    )

    private val xiaoheFinals: Map<Char, List<String>> = mapOf(
        'a' to listOf("a"),
        'b' to listOf("in"),
        'c' to listOf("ao"),
        'd' to listOf("ai"),
        'e' to listOf("e"),
        'f' to listOf("en"),
        'g' to listOf("eng"),
        'h' to listOf("ang"),
        'i' to listOf("i"),
        'j' to listOf("an"),
        'k' to listOf("ing", "uai"),
        'l' to listOf("iang", "uang"),
        'm' to listOf("ian"),
        'n' to listOf("iao"),
        'o' to listOf("uo", "o"),
        'p' to listOf("ie"),
        'q' to listOf("iu"),
        'r' to listOf("uan"),
        's' to listOf("ong", "iong"),
        't' to listOf("ue", "ve"),
        'u' to listOf("u"),
        'v' to listOf("ui", "v"),
        'w' to listOf("ei"),
        'x' to listOf("ia", "ua"),
        'y' to listOf("un"),
        'z' to listOf("ou")
    )

    private val xiaoheZero: Map<String, String> = mapOf(
        "aa" to "a", "ai" to "ai", "an" to "an", "ah" to "ang", "ao" to "ao",
        "ee" to "e", "ei" to "ei", "en" to "en", "eg" to "eng", "er" to "er",
        "oo" to "o", "ou" to "ou"
    )

    private val zrmFinals: Map<Char, List<String>> = mapOf(
        'a' to listOf("a"),
        'b' to listOf("ou"),
        'c' to listOf("iao"),
        'd' to listOf("iang", "uang"),
        'e' to listOf("e"),
        'f' to listOf("en"),
        'g' to listOf("eng"),
        'h' to listOf("ang"),
        'i' to listOf("i"),
        'j' to listOf("an"),
        'k' to listOf("ao"),
        'l' to listOf("ai"),
        'm' to listOf("ian"),
        'n' to listOf("in"),
        'o' to listOf("uo", "o"),
        'p' to listOf("un"),
        'q' to listOf("iu"),
        'r' to listOf("uan", "er"),
        's' to listOf("ong", "iong"),
        't' to listOf("ue", "ve"),
        'u' to listOf("u"),
        'v' to listOf("ui", "v"),
        'w' to listOf("ia", "ua"),
        'x' to listOf("ie"),
        'y' to listOf("ing", "uai"),
        'z' to listOf("ei")
    )

    private val zrmZero: Map<String, String> = mapOf(
        "aa" to "a", "al" to "ai", "aj" to "an", "ah" to "ang", "ak" to "ao",
        "ee" to "e", "ez" to "ei", "ef" to "en", "eg" to "eng", "er" to "er",
        "oo" to "o", "ob" to "ou"
    )

    private val mspyFinals: Map<Char, List<String>> = mapOf(
        'a' to listOf("a"),
        'b' to listOf("ou"),
        'c' to listOf("iao"),
        'd' to listOf("iang", "uang"),
        'e' to listOf("e"),
        'f' to listOf("en"),
        'g' to listOf("eng"),
        'h' to listOf("ang"),
        'i' to listOf("i"),
        'j' to listOf("an"),
        'k' to listOf("ao"),
        'l' to listOf("ai"),
        'm' to listOf("ian"),
        'n' to listOf("in"),
        'o' to listOf("uo", "o"),
        'p' to listOf("un"),
        'q' to listOf("iu"),
        'r' to listOf("uan", "er"),
        's' to listOf("ong", "iong"),
        't' to listOf("ue", "ve"),
        'u' to listOf("u"),
        // 微软双拼：v=ui/ve(略/虐), y=uai/v(绿/女)+26键无分号时兼顾 ing
        'v' to listOf("ui", "ve", "ue"),
        'w' to listOf("ia", "ua"),
        'x' to listOf("ie"),
        'y' to listOf("uai", "v", "ing"),
        'z' to listOf("ei")
    )

    private val mspyZero: Map<String, String> = mapOf(
        "oa" to "a", "ol" to "ai", "oj" to "an", "oh" to "ang", "ok" to "ao",
        "oe" to "e", "oz" to "ei", "of" to "en", "og" to "eng", "or" to "er",
        "oo" to "o", "ob" to "ou",
        // 兼容常见直打零声母
        "aa" to "a", "ee" to "e"
    )

    /** 双拼解码结果：decoded 为带分词符全拼，rawEnds[k] 为前 k+1 个解码段在原始串中的结束下标。 */
    data class DecodeResult(
        val decoded: String,
        val allDecoded: Boolean,
        val decodedEnds: IntArray,
        val rawEnds: IntArray,
        val altResults: List<Pair<String, IntArray>> = emptyList()
    )

    /** 将 2 键双拼码解码为所有合法全拼音节（按优先级排序）。 */
    private fun decodePairAll(
        scheme: ShuangpinScheme,
        c1: Char,
        c2: Char,
        validSyllables: Set<String>
    ): List<String> {
        val pair = "$c1$c2"
        val zeroMap = when (scheme) {
            ShuangpinScheme.XIAOHE -> xiaoheZero
            ShuangpinScheme.ZRM -> zrmZero
            ShuangpinScheme.MSPY -> mspyZero
            ShuangpinScheme.NONE -> return emptyList()
        }
        val out = LinkedHashSet<String>(2)
        zeroMap[pair]?.let { if (it in validSyllables) out.add(it) }

        val ini = initials[c1] ?: c1.toString()
        val finalsMap = when (scheme) {
            ShuangpinScheme.XIAOHE -> xiaoheFinals
            ShuangpinScheme.MSPY -> mspyFinals
            else -> zrmFinals
        }
        val finals = finalsMap[c2] ?: return out.toList()
        for (f in finals) {
            val cand = ini + f
            if (cand in validSyllables) out.add(cand)
            // j/q/x/y + v 规范表记为 u（小鹤/自然码便利兼容；微软双拼 y 兼顾 ing，避免误把 jy/qy/xy/yy 解成 ju/qu/xu/yu）
            if (f == "v" && scheme != ShuangpinScheme.MSPY && ini in listOf("j", "q", "x", "y")) {
                val uForm = ini + "u"
                if (uForm in validSyllables) out.add(uForm)
            }
            // j/q/x/y + ve -> ue
            if (f == "ve" && ini in listOf("j", "q", "x", "y")) {
                val ueForm = ini + "ue"
                if (ueForm in validSyllables) out.add(ueForm)
            }
        }
        return out.toList()
    }

    /**
     * 将双拼输入串（可含手动分词符 '）转为全拼串，并记录每段在解码串与原始串中的精确结束偏移。
     */
    fun decodeDetailed(
        scheme: ShuangpinScheme,
        rawInput: String,
        validSyllables: Set<String>
    ): DecodeResult {
        if (scheme == ShuangpinScheme.NONE || rawInput.isEmpty()) {
            return DecodeResult(rawInput, false, intArrayOf(), intArrayOf())
        }
        val lower = rawInput.lowercase()
        val outSegs = ArrayList<String>(lower.length)
        val segRawEnds = ArrayList<Int>(lower.length)
        val altOptions = ArrayList<List<String>>(lower.length)
        var allDecoded = true
        var i = 0
        while (i < lower.length) {
            if (lower[i] == '\'') {
                // 分词符归并到前一段的消耗末尾（若有），避免残留前导/中段 '
                if (segRawEnds.isNotEmpty()) {
                    segRawEnds[segRawEnds.lastIndex] = i + 1
                }
                i++
                continue
            }
            if (i + 1 < lower.length && lower[i + 1] != '\'') {
                val syls = decodePairAll(scheme, lower[i], lower[i + 1], validSyllables)
                if (syls.isNotEmpty()) {
                    outSegs.add(syls.first())
                    altOptions.add(syls)
                    i += 2
                    var rawEnd = i
                    while (rawEnd < lower.length && lower[rawEnd] == '\'') rawEnd++
                    segRawEnds.add(rawEnd)
                    i = rawEnd
                    continue
                }
            }
            // 末尾单声母或无法配对的字符：尽量展开 u/i/v -> sh/ch/zh 供前缀匹配
            val ch = lower[i]
            val exp = initials[ch] ?: ch.toString()
            outSegs.add(exp)
            altOptions.add(listOf(exp))
            allDecoded = false
            i++
            var rawEnd = i
            while (rawEnd < lower.length && lower[rawEnd] == '\'') rawEnd++
            segRawEnds.add(rawEnd)
            i = rawEnd
        }

        val sb = StringBuilder()
        val decEnds = IntArray(outSegs.size)
        for ((idx, seg) in outSegs.withIndex()) {
            if (idx > 0) sb.append('\'')
            sb.append(seg)
            decEnds[idx] = sb.length
        }
        val decoded = sb.toString()

        // 多歧义段笛卡尔展开（如微软双拼 ly/ny 连续出现时同时覆盖 lv'nv、ling'nv、lv'ning、ling'ning），上限 6 条
        val maxAlts = 6
        val alts = ArrayList<Pair<String, IntArray>>(maxAlts)
        val ambigIndices = altOptions.indices.filter { altOptions[it].size > 1 }
        if (ambigIndices.isNotEmpty()) {
            val cur = ArrayList(outSegs)
            fun emitCur() {
                val altSb = StringBuilder()
                val altEnds = IntArray(cur.size)
                for ((k, seg) in cur.withIndex()) {
                    if (k > 0) altSb.append('\'')
                    altSb.append(seg)
                    altEnds[k] = altSb.length
                }
                val s = altSb.toString()
                if (s != decoded && alts.none { it.first == s }) {
                    alts.add(s to altEnds)
                }
            }
            // 先单段替换，再多段组合，保证单点歧义优先、长句不遗漏多歧义组合
            fun dfs(ambigPos: Int, changed: Boolean) {
                if (alts.size >= maxAlts) return
                if (ambigPos == ambigIndices.size) {
                    if (changed) emitCur()
                    return
                }
                val segIdx = ambigIndices[ambigPos]
                val opts = altOptions[segIdx]
                for (optIdx in opts.indices) {
                    if (alts.size >= maxAlts) return
                    cur[segIdx] = opts[optIdx]
                    dfs(ambigPos + 1, changed || optIdx > 0)
                }
                cur[segIdx] = opts[0]
            }
            dfs(0, false)
        }
        return DecodeResult(decoded, allDecoded, decEnds, segRawEnds.toIntArray(), alts)
    }

    /**
     * 将双拼输入串（可含手动分词符 '）转为全拼串与是否全解码标记。
     */
    fun decode(
        scheme: ShuangpinScheme,
        rawInput: String,
        validSyllables: Set<String>
    ): Pair<String, Boolean> {
        val res = decodeDetailed(scheme, rawInput, validSyllables)
        return res.decoded to res.allDecoded
    }
}
