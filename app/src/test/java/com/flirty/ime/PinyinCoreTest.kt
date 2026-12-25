package com.flirty.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PinyinCoreTest {
    private val dict = mapOf(
        "yan" to "眼言严演岩烟炎闫艳延",
        "yang" to "养样阳杨扬洋",
        "ge" to "个哥歌葛格",
        "e" to "饿鹅俄",
        "ni" to "你尼妮",
        "hao" to "好号浩",
        "wo" to "我",
        "xi" to "西喜系",
        "huan" to "欢换",
        "ma" to "吗马",
        "nang" to "囊",
        "lang" to "浪",
        "ch" to "车吃",
        "c" to "策侧",
        "eshi" to "事",
        "lan" to "蓝兰懒",
        "nan" to "男南难",
        "jie" to "姐接解",
        "ji" to "机鸡记",
        "xie" to "写谢鞋",
        "xing" to "星行兴",
        "bie" to "别鳖",
        "bi" to "比笔必",
        "men" to "们门闷"
    )

    private fun core(): PinyinCore {
        val c = PinyinCore(dict)
        c.updateWords(
            mapOf(
                "yange" to listOf(
                    WordEntry("严格", 13123), WordEntry("沿革", 9491), WordEntry("阉割", 9023),
                    WordEntry("养鹅", 8219), WordEntry("演个", 7454), WordEntry("岩鸽", 6753),
                    WordEntry("艳歌", 6746), WordEntry("延搁", 6581)
                ),
                "nihao" to listOf(WordEntry("你好", 9000)),
                "woxihuanni" to listOf(WordEntry("我喜欢你", 9000)),
                "ceshi" to listOf(WordEntry("测试", 8000)),
                "women" to listOf(WordEntry("我们", 13000))
            )
        )
        return c
    }

    @Test
    fun kBestYangePutsStrictFirstAndKeepsWordEntries() {
        val results = core().buildKBestSentences("yange", fuzzyEnabled = false, rules = emptySet(), k = 8)
        assertEquals("严格", results.first())
        assertTrue("沿革" in results)
        assertTrue(results.size >= 3)
    }

    @Test
    fun twoSyllableCombosCoverYanGeAndPseudoYangGe() {
        val c = core()
        val groups = c.twoSyllableComboGroups("yange", fuzzyEnabled = false, rules = emptySet())
        val yanGe = groups.firstOrNull { it.leftLen == 3 }?.combos?.map { it.first } ?: emptyList()
        assertTrue("演歌" in yanGe)
        assertTrue("岩哥" in yanGe)
        assertTrue("严哥" in yanGe)
        val pseudo = c.pseudoYangGeCombos("yange", fuzzyEnabled = false, rules = emptySet()).map { it.first }
        assertTrue("阳哥" in pseudo)
        assertTrue("养歌" in pseudo)
    }

    @Test
    fun singleSyllableYangReturnsTopChars() {
        val results = core().buildKBestSentences("yang", fuzzyEnabled = false, rules = emptySet(), k = 8)
        assertEquals("养", results.first())
        assertTrue("样" in results)
        assertTrue("阳" in results)
    }

    @Test
    fun segmentedSentenceUsesCrossSegmentWord() {
        val result = core().buildKBestSegmentedSentence(
            listOf("wo", "xi", "huan", "ni"), fuzzyEnabled = false, rules = emptySet()
        )
        assertEquals("我喜欢你", result)
    }

    @Test
    fun typoSwapAndInsertFindNiHao() {
        val c = core()
        assertTrue("你好" in c.correctTypoCandidates("nihoa", fuzzyEnabled = false, rules = emptySet(), swapWordsOnly = true))
        assertTrue("你好" in c.correctTypoCandidates("niho", fuzzyEnabled = false, rules = emptySet(), swapWordsOnly = false))
    }

    @Test
    fun fuzzyWordLookupExpandsChToC() {
        val found = core().expandFuzzyWordLookups(
            "cheshi", fuzzyEnabled = true, rules = setOf(FuzzyPinyin.KEY_C_CH)
        )
        assertTrue("测试" in found)
    }

    @Test
    fun t9Conversion() {
        val c = core()
        assertEquals("96", c.pinyinToT9("wo"))
        assertEquals("92643", c.pinyinToT9("yange"))
        assertEquals('3', c.charToT9Digit('e'))
    }

    @Test
    fun prefixKeysBinarySearchExcludesExactKey() {
        val bucket = listOf(
            "yang" to listOf(WordEntry("养", 10)),
            "yangguan" to listOf(WordEntry("阳光", 20)),
            "yangge" to listOf(WordEntry("阳歌", 5)),
            "yan" to listOf(WordEntry("眼", 30))
        ).sortedBy { it.first }
        val keys = core().prefixKeys(bucket, "yang").map { it.first }
        assertEquals(listOf("yangge", "yangguan"), keys)
    }

    @Test
    fun kBestNiHaoPrefersWholeWord() {
        val results = core().buildKBestSentences("nihao", fuzzyEnabled = false, rules = emptySet(), k = 8)
        assertEquals("你好", results.first())
    }

    @Test
    fun pseudoYangGeDoesNotTriggerOnXieJieBie() {
        val c = core()
        assertTrue(c.pseudoYangGeCombos("xie", fuzzyEnabled = false, rules = emptySet()).isEmpty())
        assertTrue(c.pseudoYangGeCombos("jie", fuzzyEnabled = false, rules = emptySet()).isEmpty())
        assertTrue(c.pseudoYangGeCombos("bie", fuzzyEnabled = false, rules = emptySet()).isEmpty())
        val xinge = c.pseudoYangGeCombos("xinge", fuzzyEnabled = false, rules = emptySet()).map { it.first }
        assertTrue("星哥" in xinge)
    }

    @Test
    fun fuzzyLookupMergesVariantSyllableChars() {
        val merged = core().lookupSyllableChars("lan", fuzzyEnabled = true, rules = setOf(FuzzyPinyin.KEY_L_N))
        assertTrue(merged != null && '蓝' in merged && '男' in merged)
    }

    @Test
    fun t9SentencePrefersWholeWordAndRespectsLock() {
        val c = core()
        val t9Syls = mapOf(
            "96" to listOf("wo"),
            "636" to listOf("men"),
            "64" to listOf("ni"),
            "426" to listOf("hao")
        )
        val t9Words = mapOf(
            "96636" to listOf("women" to WordEntry("我们", 13000)),
            "64426" to listOf("nihao" to WordEntry("你好", 12000))
        )
        assertEquals(
            "我们",
            c.buildBestT9Sentence("96636", "", t9Syls, t9Words, fuzzyEnabled = false, rules = emptySet())
        )
        assertEquals(
            "你好",
            c.buildBestT9Sentence("64426", "ni", t9Syls, t9Words, fuzzyEnabled = false, rules = emptySet())
        )
    }

    @Test
    fun topPrefixWordsReturnsHighestFreqFirst() {
        val bucket = listOf(
            "yang" to listOf(WordEntry("养", 10)),
            "yangguan" to listOf(WordEntry("阳光", 9500)),
            "yangge" to listOf(WordEntry("阳歌", 5000)),
            "yangguang" to listOf(WordEntry("阳光灿烂", 12000)),
            "yan" to listOf(WordEntry("眼", 30))
        ).sortedBy { it.first }
        val top = core().topPrefixWords(bucket, "yang", limit = 2)
        assertEquals(listOf("阳光灿烂", "阳光"), top)
    }

    @Test
    fun longPinyinWordOver12CharsHitByDpAndT9() {
        val c = PinyinCore(dict)
        val longPy = "zhonghuarenmin" // 14 字母 > 旧上限 12
        val t9Code = c.pinyinToT9(longPy)
        c.updateWords(mapOf(longPy to listOf(WordEntry("中国人民", 12000))))
        val kBest = c.buildKBestSentences(longPy, fuzzyEnabled = false, rules = emptySet(), k = 4)
        assertEquals("中国人民", kBest.firstOrNull())

        val t9Words = mapOf(t9Code to listOf(longPy to WordEntry("中国人民", 12000)))
        val t9Best = c.buildBestT9Sentence(t9Code, "", emptyMap(), t9Words, fuzzyEnabled = false, rules = emptySet())
        assertEquals("中国人民", t9Best)
    }

    @Test
    fun t9SentenceRespectsUserFreq() {
        val c = PinyinCore(dict) { py ->
            if (py == "nihao") listOf("泥嚎" to 5) else emptyList()
        }
        val t9Words = mapOf(
            "64426" to listOf(
                "nihao" to WordEntry("你好", 11000),
                "nihao" to WordEntry("泥嚎", 8000)
            )
        )
        val best = c.buildBestT9Sentence("64426", "", emptyMap(), t9Words, fuzzyEnabled = false, rules = emptySet())
        assertEquals("泥嚎", best)
    }

    @Test
    fun typoHandlesN9ExactSwapAndVowelFinalExpansion() {
        val c = PinyinCore(dict)
        c.updateWords(
            mapOf(
                "woxihuanni" to listOf(WordEntry("我喜欢你", 12000)),
                "xihuan" to listOf(WordEntry("喜欢", 12000)),
                "shenme" to listOf(WordEntry("什么", 12000)),
                "nihao" to listOf(WordEntry("你好", 12000))
            )
        )
        // n=10 相邻交换命中精确词（即使 n>8 不走 DP fallback，精确词仍 O(1) 命中）
        val n10Swap = c.correctTypoCandidates("woxihunani", fuzzyEnabled = false, rules = emptySet(), swapWordsOnly = false)
        assertTrue("我喜欢你" in n10Swap)
        // 漏韵母恢复：xihun -> xihuan、shenm -> shenme
        assertTrue("喜欢" in c.correctTypoCandidates("xihun", fuzzyEnabled = false, rules = emptySet()))
        assertTrue("什么" in c.correctTypoCandidates("shenm", fuzzyEnabled = false, rules = emptySet()))
        // 单字母元音互换：nehao -> nihao
        assertTrue("你好" in c.correctTypoCandidates("nehao", fuzzyEnabled = false, rules = emptySet()))
    }

    @Test
    fun shuruReturnsShuRuAndCombos() {
        val c = PinyinCore(dict + mapOf("shu" to "书数术树属", "ru" to "如入辱乳儒"))
        c.updateWords(mapOf("shuru" to listOf(WordEntry("输入", 13124))))
        val kBest = c.buildKBestSentences("shuru", fuzzyEnabled = false, rules = emptySet(), k = 8)
        assertEquals("输入", kBest.first())
        val groups = c.twoSyllableComboGroups("shuru", fuzzyEnabled = false, rules = emptySet())
        val combos = groups.flatMap { it.combos }.map { it.first }
        assertTrue("书如" in combos)
    }

    @Test
    fun wordsAssetContainsBingli() {
        // 词库资产回归：bingli 必须带「病例」，防止打包/解析回归导致候选栏无中文候选
        val f = java.io.File("src/main/assets/words.txt")
        org.junit.Assume.assumeTrue(f.exists())
        val line = f.useLines { it.firstOrNull { l -> l.startsWith("bingli:") } }
        assertTrue("words.txt missing bingli key", line != null)
        assertTrue("bingli missing 病例", line!!.contains("病例"))
    }

    @Test
    fun t9SentenceSupportsTwoSyllableLockNotInWordDict() {
        val c = PinyinCore(
            dict + mapOf(
                "mi" to "米密迷",
                "chi" to "吃持池",
                "bai" to "白百拜",
                "fan" to "饭反翻"
            )
        )
        val digits = c.pinyinToT9("nichifan") // 64244326
        val syllables = mapOf(
            "64" to listOf("mi", "ni"),
            "244" to listOf("bai", "chi"),
            "326" to listOf("fan")
        )
        // 词库中无 "nichi" 整词，仅有后半 "chifan"；锁 2 音节 "nichi" 后整句 DP 仍应拼出「你吃饭」
        val t9Words = mapOf(
            c.pinyinToT9("chifan") to listOf("chifan" to WordEntry("吃饭", 12000)),
            c.pinyinToT9("baifan") to listOf("baifan" to WordEntry("白饭", 13000))
        )
        val bestNiChi = c.buildBestT9Sentence(digits, "nichi", syllables, t9Words, fuzzyEnabled = false, rules = emptySet())
        assertEquals("你吃饭", bestNiChi)

        // 改锁 "michi" 时必须尊重新锁
        val bestMiChi = c.buildBestT9Sentence(digits, "michi", syllables, t9Words, fuzzyEnabled = false, rules = emptySet())
        assertEquals("米吃饭", bestMiChi)
    }
}
