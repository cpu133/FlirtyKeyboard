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

    private val mspyZero: Map<String, String> = mapOf(
        "oa" to "a", "ol" to "ai", "oj" to "an", "oh" to "ang", "ok" to "ao",
        "oe" to "e", "oz" to "ei", "of" to "en", "og" to "eng", "or" to "er",
        "oo" to "o", "ob" to "ou",
        // 兼容常见直打零声母
        "aa" to "a", "ee" to "e"
    )

    /** 将 2 键双拼码解码为合法全拼音节；若无法组成合法音节则返回 null。 */
    private fun decodePair(
        scheme: ShuangpinScheme,
        c1: Char,
        c2: Char,
        validSyllables: Set<String>
    ): String? {
        val pair = "$c1$c2"
        val zeroMap = when (scheme) {
            ShuangpinScheme.XIAOHE -> xiaoheZero
            ShuangpinScheme.ZRM -> zrmZero
            ShuangpinScheme.MSPY -> mspyZero
            ShuangpinScheme.NONE -> return null
        }
        zeroMap[pair]?.let { if (it in validSyllables) return it }

        val ini = initials[c1] ?: c1.toString()
        val finalsMap = if (scheme == ShuangpinScheme.XIAOHE) xiaoheFinals else zrmFinals
        val finals = finalsMap[c2] ?: return null
        for (f in finals) {
            val cand = ini + f
            if (cand in validSyllables) return cand
            // j/q/x/y + v 规范表记为 u（如 ju/qu/xu/yu）
            if (f == "v" && ini in listOf("j", "q", "x", "y")) {
                val uForm = ini + "u"
                if (uForm in validSyllables) return uForm
            }
            // j/q/x/y + ve -> ue
            if (f == "ve" && ini in listOf("j", "q", "x", "y")) {
                val ueForm = ini + "ue"
                if (ueForm in validSyllables) return ueForm
            }
        }
        return null
    }

    /**
     * 将双拼输入串（可含手动分词符 '）转为全拼串与音节列表。
     * 返回 Pair(带分词符的全拼串, 原始字符是否全被合法解码)。
     */
    fun decode(
        scheme: ShuangpinScheme,
        rawInput: String,
        validSyllables: Set<String>
    ): Pair<String, Boolean> {
        if (scheme == ShuangpinScheme.NONE || rawInput.isEmpty()) return rawInput to false
        val lower = rawInput.lowercase()
        val segments = lower.split('\'')
        val outSegs = ArrayList<String>(segments.size * 2)
        var allDecoded = true
        for (seg in segments) {
            if (seg.isEmpty()) continue
            var i = 0
            while (i < seg.length) {
                if (i + 1 < seg.length) {
                    val syl = decodePair(scheme, seg[i], seg[i + 1], validSyllables)
                    if (syl != null) {
                        outSegs.add(syl)
                        i += 2
                        continue
                    }
                }
                // 末尾单声母或无法配对的字符：尽量展开 u/i/v -> sh/ch/zh 供前缀匹配
                val ch = seg[i]
                outSegs.add(initials[ch] ?: ch.toString())
                allDecoded = false
                i++
            }
        }
        return outSegs.joinToString("'") to allDecoded
    }
}
