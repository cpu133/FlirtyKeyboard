package com.flirty.ime

/** 词条：word 为词，freq 为量化词频（`log1p(原始权重) * 1000`，无词频时为 0）。 */
data class WordEntry(val word: String, val freq: Int = 0)

/** 一个音节组合分组：leftLen 为左音节在输入串中的长度，combos 为该分段的组合（文本 -> 分数）。 */
data class SyllableComboGroup(val leftLen: Int, val combos: List<Pair<String, Double>>)

/**
 * 零 Context 纯逻辑核心：音节查找、模糊展开、K-Best DP、2 音节笛卡尔组合、
 * 模糊词展开、纠错、T9 换算、首字母前缀二分查找。
 * 由 PinyinEngine 注入 dict/words/bigram/用户词频快照，单测可直接构造。
 */
class PinyinCore(
    private val dict: Map<String, String>,
    private val userFreqProvider: (String) -> List<Pair<String, Int>> = { emptyList() }
) {
    @Volatile
    private var words: Map<String, List<WordEntry>> = emptyMap()

    /** (前字, 后字) -> log1p(聚合权重) */
    @Volatile
    private var bigram: Map<Pair<Char, Char>, Double> = emptyMap()

    /** 字 -> log1p(字频) */
    @Volatile
    private var charFreq: Map<Char, Double> = emptyMap()

    fun updateWords(words: Map<String, List<WordEntry>>) {
        this.words = words
    }

    fun updateBigram(bigram: Map<Pair<Char, Char>, Double>) {
        this.bigram = bigram
    }

    fun updateCharFreq(charFreq: Map<Char, Double>) {
        this.charFreq = charFreq
    }

    fun wordEntries(py: String): List<WordEntry> = words[py] ?: emptyList()
    fun wordTexts(py: String): List<String> = words[py]?.map { it.word } ?: emptyList()

    private fun userCount(py: String, word: String): Int =
        userFreqProvider(py).firstOrNull { it.first == word }?.second ?: 0

    private fun userSingleCount(syl: String, ch: Char): Int =
        userFreqProvider(syl).firstOrNull { it.first.length == 1 && it.first[0] == ch }?.second ?: 0

    // ---------- 音节 ----------
    fun fuzzyVariants(syl: String, fuzzyEnabled: Boolean, rules: Set<String>): List<String> =
        if (!fuzzyEnabled) listOf(syl) else FuzzyPinyin.expandSyllable(syl, rules)

    fun lookupSyllableChars(syl: String, fuzzyEnabled: Boolean, rules: Set<String>): String? {
        if (syl.isEmpty()) return null
        val exact = dict[syl]
        if (!fuzzyEnabled) return exact
        val variants = fuzzyVariants(syl, true, rules)
        if (variants.size <= 1) return exact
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

    fun isValidSyllable(syl: String, fuzzyEnabled: Boolean, rules: Set<String>): Boolean =
        lookupSyllableChars(syl, fuzzyEnabled, rules) != null

    // ---------- T9 ----------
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

    // ---------- 首字母前缀：桶内已按 key 字典序排序 ----------
    fun prefixKeys(sortedBucket: List<Pair<String, List<WordEntry>>>, input: String): List<Pair<String, List<WordEntry>>> {
        if (sortedBucket.isEmpty() || input.isEmpty()) return emptyList()
        var lo = 0
        var hi = sortedBucket.size
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (sortedBucket[mid].first < input) lo = mid + 1 else hi = mid
        }
        val out = ArrayList<Pair<String, List<WordEntry>>>()
        var i = lo
        while (i < sortedBucket.size) {
            val key = sortedBucket[i].first
            if (!key.startsWith(input)) break
            if (key.length > input.length) out.add(sortedBucket[i])
            i++
        }
        return out
    }

    /** 二分定位前缀区间后单趟维护 Top-limit 高频词，避免 2 字母前缀（如 zh）全量排序与大列表分配。 */
    fun topPrefixEntries(
        sortedBucket: List<Pair<String, List<WordEntry>>>,
        input: String,
        limit: Int = 6,
        minWordLen: Int = 1
    ): List<WordEntry> {
        if (sortedBucket.isEmpty() || input.isEmpty() || limit <= 0) return emptyList()
        var lo = 0
        var hi = sortedBucket.size
        while (lo < hi) {
            val mid = (lo + hi) / 2
            if (sortedBucket[mid].first < input) lo = mid + 1 else hi = mid
        }
        val top = ArrayList<WordEntry>(limit + 1)
        var minFreq = Int.MIN_VALUE
        var i = lo
        while (i < sortedBucket.size) {
            val (key, entries) = sortedBucket[i]
            if (!key.startsWith(input)) break
            if (key.length > input.length) {
                for (entry in entries) {
                    if (entry.word.length < minWordLen) continue
                    if (top.size >= limit && entry.freq <= minFreq) break
                    if (top.any { it.word == entry.word }) continue
                    var pos = top.size
                    while (pos > 0 && top[pos - 1].freq < entry.freq) pos--
                    top.add(pos, entry)
                    if (top.size > limit) top.removeAt(limit)
                    if (top.size >= limit) minFreq = top[limit - 1].freq
                }
            }
            i++
        }
        return top
    }

    /** 二分定位前缀区间后单趟维护 Top-limit 高频词文本。 */
    fun topPrefixWords(
        sortedBucket: List<Pair<String, List<WordEntry>>>,
        input: String,
        limit: Int = 6,
        minWordLen: Int = 1
    ): List<String> = topPrefixEntries(sortedBucket, input, limit, minWordLen).map { it.word }

    fun isSubseq(input: String, full: String): Boolean {
        var i = 0
        for (c in full) {
            if (i < input.length && input[i] == c) i++
            if (i == input.length) return true
        }
        return false
    }

    // ---------- 打分 ----------
    /** freq 已是 log1p(原始权重) * 1000，线性还原避免二次 ln 压平词频差异。 */
    private fun normalizedFreq(freq: Int): Double = if (freq <= 0) 0.0 else (freq / 1000.0) * 0.45

    private fun wordScore(py: String, entry: WordEntry): Double =
        4.0 + 0.6 * entry.word.length + normalizedFreq(entry.freq) + userCount(py, entry.word) * 2.0

    private fun charScore(syl: String, ch: Char, rankIndex: Int): Double =
        0.8 + (3 - rankIndex) * 0.35 + userSingleCount(syl, ch) * 1.5

    private fun bigramScore(a: Char, b: Char): Double =
        bigram[a to b] ?: ((charFreq[a] ?: 0.0) + (charFreq[b] ?: 0.0)) * 0.05 - 0.2

    // ---------- K-Best DP ----------
    /** 返回 Top-k 整句候选文本（分数降序、去重）。 */
    fun buildKBestSentences(
        input: String,
        fuzzyEnabled: Boolean,
        rules: Set<String>,
        k: Int = 8
    ): List<String> {
        val lower = input.lowercase()
        val n = lower.length
        if (n == 0) return emptyList()
        val states = Array(n + 1) { ArrayList<Pair<Double, String>>() }
        states[0].add(0.0 to "")
        for (i in 0 until n) {
            if (states[i].isEmpty()) continue
            val maxWordLen = minOf(24, n - i)
            for (len in 2..maxWordLen) {
                val sub = lower.substring(i, i + len)
                val entries = words[sub] ?: continue
                for (entry in entries.take(5)) {
                    val wScore = wordScore(sub, entry)
                    val firstCh = entry.word[0]
                    for ((baseScore, baseText) in states[i]) {
                        val bg = if (baseText.isNotEmpty()) bigramScore(baseText.last(), firstCh) * 0.15 else 0.0
                        pushState(states, i + len, baseScore + wScore + bg, baseText + entry.word, k)
                    }
                }
            }
            val maxSylLen = minOf(6, n - i)
            for (len in 1..maxSylLen) {
                val sub = lower.substring(i, i + len)
                val chars = lookupSyllableChars(sub, fuzzyEnabled, rules) ?: continue
                for (idx in chars.indices.take(3)) {
                    val ch = chars[idx]
                    val cScore = charScore(sub, ch, idx)
                    for ((baseScore, baseText) in states[i]) {
                        val bg = if (baseText.isNotEmpty()) bigramScore(baseText.last(), ch) * 0.15 else 0.0
                        pushState(states, i + len, baseScore + cScore + bg, baseText + ch.toString(), k)
                    }
                }
            }
        }
        return states[n].map { it.second }
    }

    private fun pushState(states: Array<ArrayList<Pair<Double, String>>>, pos: Int, score: Double, text: String, k: Int) {
        val list = states[pos]
        val existingIdx = list.indexOfFirst { it.second == text }
        if (existingIdx >= 0) {
            if (score <= list[existingIdx].first) return
            list[existingIdx] = score to text
        } else {
            list.add(score to text)
        }
        list.sortByDescending { it.first }
        while (list.size > k) list.removeAt(list.lastIndex)
    }

    /** 分段整句 DP：按 segList 段数对齐，返回最佳一条（取词前 3）。 */
    fun buildKBestSegmentedSentence(
        segs: List<String>,
        fuzzyEnabled: Boolean,
        rules: Set<String>
    ): String? {
        if (segs.isEmpty()) return null
        val segCount = segs.size
        val best = Array(segCount + 1) { Double.NEGATIVE_INFINITY }
        val text = arrayOfNulls<String>(segCount + 1)
        best[0] = 0.0
        text[0] = ""
        for (i in 0 until segCount) {
            if (text[i] == null) continue
            for (span in 1..(segCount - i)) {
                val joined = segs.subList(i, i + span).joinToString("")
                val entries = words[joined].orEmpty()
                if (span >= 2 && entries.isEmpty()) continue
                if (span >= 2) {
                    for (entry in entries.take(3)) {
                        if (entry.word.length < span) continue
                        val sc = best[i] + wordScore(joined, entry)
                        if (sc > best[i + span]) {
                            best[i + span] = sc
                            text[i + span] = text[i] + entry.word
                        }
                    }
                } else {
                    val seg = segs[i]
                    val chars = lookupSyllableChars(seg, fuzzyEnabled, rules)
                    val ch = chars?.firstOrNull()
                    if (ch != null) {
                        val sc = best[i] + charScore(seg, ch, 0)
                        if (sc > best[i + span]) {
                            best[i + span] = sc
                            text[i + span] = text[i] + ch
                        }
                    }
                }
            }
        }
        return text[segCount]
    }

    // ---------- 2 音节笛卡尔组合 ----------
    /** 单个音节取 top-5 字（按 dict 顺序即字频序），返回 (字, 排名)。 */
    private fun topChars(syl: String, fuzzyEnabled: Boolean, rules: Set<String>, top: Int = 5): List<Pair<Char, Int>> {
        val chars = lookupSyllableChars(syl, fuzzyEnabled, rules) ?: return emptyList()
        return chars.withIndex().take(top).map { it.value to it.index }
    }

    private fun cartesianScore(
        syls: List<String>,
        combo: List<Pair<Char, Int>>,
        pyKey: String
    ): Double {
        var score = 0.0
        for ((_, idx) in combo) score += (5 - idx) * 0.4
        for (i in 0 until combo.size - 1) {
            score += bigramScore(combo[i].first, combo[i + 1].first)
        }
        val text = combo.joinToString("") { it.first.toString() }
        score += userCount(pyKey, text) * 2.0
        return score
    }

    /** 对给定音节列表做笛卡尔组合，返回 (文本, 分数) 降序。 */
    fun cartesianCombos(
        syls: List<String>,
        fuzzyEnabled: Boolean,
        rules: Set<String>,
        topPerSyl: Int = 5
    ): List<Pair<String, Double>> {
        if (syls.isEmpty()) return emptyList()
        val pools = syls.map { topChars(it, fuzzyEnabled, rules, topPerSyl) }
        if (pools.any { it.isEmpty() }) return emptyList()
        val out = ArrayList<Pair<String, Double>>()
        fun rec(idx: Int, cur: MutableList<Pair<Char, Int>>) {
            if (idx == pools.size) {
                out.add(cur.joinToString("") { it.first.toString() } to cartesianScore(syls, cur.toList(), syls.joinToString("")))
                return
            }
            for (c in pools[idx]) {
                cur.add(c)
                rec(idx + 1, cur)
                cur.removeAt(cur.lastIndex)
            }
        }
        rec(0, ArrayList())
        return out.sortedByDescending { it.second }
    }

    /** 枚举所有合法 2 音节分段（左长 1..6、右长 1..6），每分段返回组合分组。 */
    fun twoSyllableComboGroups(
        input: String,
        fuzzyEnabled: Boolean,
        rules: Set<String>
    ): List<SyllableComboGroup> {
        val lower = input.lowercase()
        val groups = ArrayList<SyllableComboGroup>()
        for (leftLen in 1..minOf(6, lower.length - 1)) {
            val rightLen = lower.length - leftLen
            if (rightLen < 1 || rightLen > 6) continue
            val left = lower.substring(0, leftLen)
            val right = lower.substring(leftLen)
            if (lookupSyllableChars(left, fuzzyEnabled, rules) == null) continue
            if (lookupSyllableChars(right, fuzzyEnabled, rules) == null) continue
            val combos = cartesianCombos(listOf(left, right), fuzzyEnabled, rules)
            if (combos.isNotEmpty()) groups.add(SyllableComboGroup(leftLen, combos))
        }
        return groups
    }

    /** 共享 'g' 边界的伪分段：仅限 '-ng' 韵尾 + 'e'（如 yange -> yang×ge、xinge -> xing×ge），避免误伤 xie/jie/bie。 */
    fun pseudoYangGeCombos(
        input: String,
        fuzzyEnabled: Boolean,
        rules: Set<String>
    ): List<Pair<String, Double>> {
        val lower = input.lowercase()
        if (!lower.endsWith('e') || lower.length < 4) return emptyList()
        val prefix = lower.dropLast(1)
        if (!prefix.endsWith("ng")) return emptyList()
        if (lookupSyllableChars(prefix, fuzzyEnabled, rules) == null) return emptyList()
        if (lookupSyllableChars("ge", fuzzyEnabled, rules) == null) return emptyList()
        return cartesianCombos(listOf(prefix, "ge"), fuzzyEnabled, rules)
    }

    // ---------- 模糊词展开（2 或 3 段） ----------
    fun expandFuzzyWordLookups(
        input: String,
        fuzzyEnabled: Boolean,
        rules: Set<String>,
        cap: Int = 6,
        maxLen: Int = 12
    ): List<String> {
        if (!fuzzyEnabled || input.isEmpty() || input.length > maxLen) return emptyList()
        val out = LinkedHashSet<String>()
        fun trySplit(parts: List<String>) {
            if (parts.size < 2) return
            val variantLists = parts.map { fuzzyVariants(it, true, rules) }
            if (variantLists.any { it.isEmpty() }) return
            for (l in variantLists[0]) for (r in variantLists[1]) {
                // 仅支持 2 段展开的组合枚举；3 段在递归层处理
                if (parts.size == 2) {
                    words[l + r]?.take(2)?.map { it.word }?.forEach { out.add(it) }
                    if (out.size >= cap) return
                }
            }
        }
        // 2 段：按切分点从左到右
        for (cut in 1 until input.length) {
            val left = input.substring(0, cut)
            val right = input.substring(cut)
            if (left.length > 6 || right.length > 6) continue
            trySplit(listOf(left, right))
            if (out.size >= cap) return out.toList()
        }
        // 3 段：递归枚举两切点
        for (c1 in 1 until input.length - 1) {
            for (c2 in c1 + 1 until input.length) {
                val parts = listOf(input.substring(0, c1), input.substring(c1, c2), input.substring(c2))
                if (parts.any { it.length > 6 }) continue
                val variantLists = parts.map { fuzzyVariants(it, true, rules) }
                for (a in variantLists[0]) for (b in variantLists[1]) for (c in variantLists[2]) {
                    words[a + b + c]?.take(2)?.map { it.word }?.forEach { out.add(it) }
                    if (out.size >= cap) return out.toList()
                }
            }
        }
        return out.toList()
    }

    // ---------- 纠错 ----------
    val qwertyNeighbors: Map<Char, String> = mapOf(
        'q' to "wa", 'w' to "qeas", 'e' to "wrds", 'r' to "etdf", 't' to "ryfg",
        'y' to "tugh", 'u' to "yihj", 'i' to "uojk", 'o' to "ipkl", 'p' to "ol",
        'a' to "qwsz", 's' to "awedxz", 'd' to "serfcx", 'f' to "drtgvc", 'g' to "ftyhbv",
        'h' to "gyujnb", 'j' to "huikmn", 'k' to "jiolm", 'l' to "kop",
        'z' to "asx", 'x' to "zsdc", 'c' to "xdfv", 'v' to "cfgb", 'b' to "vghn",
        'n' to "bhjm", 'm' to "njk"
    )

    /**
     * 纠错候选：相邻交换、QWERTY 邻键替换；swapWordsOnly=false 时再加
     * 编辑距离 1（删 1 字母、插入高频字母 a/e/i/o/u/g/n/h）。
     */
    fun correctTypoCandidates(
        input: String,
        fuzzyEnabled: Boolean,
        rules: Set<String>,
        swapWordsOnly: Boolean = false,
        allowEditDistance: Boolean = true
    ): List<String> {
        val lower = input.lowercase()
        val n = lower.length
        if (n !in 2..12) return emptyList()
        val out = LinkedHashSet<String>()
        val dpFallbacks = ArrayList<String>(4)
        val arr = lower.toCharArray()
        // 1. 相邻字母交换：先 O(1) 查精确词/单音节，仅未命中且 n <= 8 时对最多 2 个候选跑 k=1 DP
        for (i in 0 until n - 1) {
            if (arr[i] == arr[i + 1]) continue
            val tmp = arr[i]; arr[i] = arr[i + 1]; arr[i + 1] = tmp
            val fixed = String(arr)
            arr[i + 1] = arr[i]; arr[i] = tmp
            val beforeSize = out.size
            words[fixed]?.take(2)?.map { it.word }?.forEach { out.add(it) }
            if (!swapWordsOnly && out.size < 4 && fixed.length <= 6) {
                dict[fixed]?.take(2)?.map { it.toString() }?.forEach { out.add(it) }
            }
            if (!swapWordsOnly && out.size == beforeSize && n <= 8 && dpFallbacks.size < 2) {
                dpFallbacks.add(fixed)
            }
            if (out.size >= (if (swapWordsOnly) 2 else 4)) return out.toList()
        }
        if (swapWordsOnly) return out.toList()
        if (out.isEmpty() && dpFallbacks.isNotEmpty()) {
            for (fixed in dpFallbacks) {
                buildKBestSentences(fixed, fuzzyEnabled, rules, k = 1).firstOrNull()?.let { out.add(it) }
                if (out.size >= 4) return out.toList()
            }
        }
        for (i in 0 until n) {
            val orig = arr[i]
            val neighbors = qwertyNeighbors[orig] ?: continue
            for (nb in neighbors) {
                arr[i] = nb
                val fixed = String(arr)
                words[fixed]?.take(2)?.map { it.word }?.forEach { out.add(it) }
                if (out.size >= 4) {
                    arr[i] = orig
                    return out.toList()
                }
            }
            arr[i] = orig
        }
        if (allowEditDistance && n in 3..10) {
            for (i in 0 until n) {
                val fixed = lower.removeRange(i, i + 1)
                words[fixed]?.take(2)?.map { it.word }?.forEach { out.add(it) }
                if (out.size >= 4) return out.toList()
            }
            val insertLetters = "aeiougnh"
            for (i in 0..n) {
                for (ch in insertLetters) {
                    val fixed = lower.substring(0, i) + ch + lower.substring(i)
                    words[fixed]?.take(2)?.map { it.word }?.forEach { out.add(it) }
                    if (out.size >= 4) return out.toList()
                }
            }
            // P1.3 纠错扩展：单字母元音互换 + 常见漏韵母/尾音恢复（仅查精确词，O(n) HashMap）
            val vowels = "aeiou"
            for (i in 0 until n) {
                val orig = arr[i]
                if (orig !in vowels) continue
                for (v in vowels) {
                    if (v == orig) continue
                    arr[i] = v
                    words[String(arr)]?.take(2)?.map { it.word }?.forEach { out.add(it) }
                    if (out.size >= 4) {
                        arr[i] = orig
                        return out.toList()
                    }
                }
                arr[i] = orig
            }
            val finalExpansions = arrayOf(
                "un" to "uan", "an" to "ang", "en" to "eng", "in" to "ing",
                "o" to "uo", "u" to "ua", "i" to "ie", "m" to "me"
            )
            for ((shortF, longF) in finalExpansions) {
                var idx = lower.indexOf(shortF)
                while (idx >= 0) {
                    val fixed = lower.substring(0, idx) + longF + lower.substring(idx + shortF.length)
                    words[fixed]?.take(2)?.map { it.word }?.forEach { out.add(it) }
                    if (out.size >= 4) return out.toList()
                    idx = lower.indexOf(shortF, idx + 1)
                }
            }
        }
        return out.toList()
    }

    // ---------- T9 整句 ----------
    /** T9 数字串整句 DP（零拷贝直查 t9Words、尊重左侧音节锁、与全拼统一 wordScore/charScore/Bigram 量纲）。 */
    fun buildBestT9Sentence(
        digits: String,
        lockedPrefixPy: String,
        syllablesByCode: Map<String, List<String>>,
        t9Words: Map<String, List<Pair<String, WordEntry>>>,
        fuzzyEnabled: Boolean,
        rules: Set<String>
    ): String? {
        val n = digits.length
        if (n == 0) return null
        val lock = lockedPrefixPy.lowercase()
        val dpScore = DoubleArray(n + 1) { Double.NEGATIVE_INFINITY }
        val dpText = arrayOfNulls<String>(n + 1)
        dpScore[0] = 0.0
        dpText[0] = ""
        fun matchesLockAt(pos: Int, py: String): Boolean {
            if (lock.isEmpty() || pos >= lock.length) return true
            val overlap = minOf(py.length, lock.length - pos)
            return py.regionMatches(0, lock, pos, overlap)
        }
        for (i in 0 until n) {
            val baseText = dpText[i] ?: continue
            val baseScore = dpScore[i]
            val maxWordLen = minOf(24, n - i)
            for (len in 2..maxWordLen) {
                val sub = digits.substring(i, i + len)
                val pairs = t9Words[sub] ?: continue
                var tried = 0
                for ((py, entry) in pairs) {
                    if (!matchesLockAt(i, py)) continue
                    val bg = if (baseText.isNotEmpty()) bigramScore(baseText.last(), entry.word[0]) * 0.15 else 0.0
                    val candScore = baseScore + wordScore(py, entry) + bg
                    if (candScore > dpScore[i + len]) {
                        dpScore[i + len] = candScore
                        dpText[i + len] = baseText + entry.word
                    }
                    tried++
                    if (tried >= 3) break
                }
            }
            val maxSylLen = minOf(6, n - i)
            for (len in 1..maxSylLen) {
                val sub = digits.substring(i, i + len)
                val syls = syllablesByCode[sub] ?: continue
                var sylTried = 0
                for (syl in syls) {
                    if (!matchesLockAt(i, syl)) continue
                    val chars = lookupSyllableChars(syl, fuzzyEnabled, rules) ?: continue
                    for (idx in chars.indices.take(2)) {
                        val ch = chars[idx]
                        val bg = if (baseText.isNotEmpty()) bigramScore(baseText.last(), ch) * 0.15 else 0.0
                        val candScore = baseScore + charScore(syl, ch, idx) + bg
                        if (candScore > dpScore[i + len]) {
                            dpScore[i + len] = candScore
                            dpText[i + len] = baseText + ch
                        }
                    }
                    sylTried++
                    if (sylTried >= 2) break
                }
            }
        }
        return dpText[n]
    }
}
