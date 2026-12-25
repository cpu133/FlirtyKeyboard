package com.flirty.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ShuangpinAndTradTest {

    private val validSyllables = setOf(
        "ni", "hao", "wo", "xi", "huan", "lv", "ling", "nv", "ning", "a", "an", "ang", "o", "ou"
    )

    @Test
    fun xiaoheAndZrmDecodeNiHao() {
        val xh = Shuangpin.decodeDetailed(ShuangpinScheme.XIAOHE, "nihc", validSyllables)
        assertEquals("ni'hao", xh.decoded)
        assertTrue(xh.allDecoded)

        val zrm = Shuangpin.decodeDetailed(ShuangpinScheme.ZRM, "nihk", validSyllables)
        assertEquals("ni'hao", zrm.decoded)
        assertTrue(zrm.allDecoded)
    }

    @Test
    fun mspyExpandsMultipleAmbiguousSegments() {
        val res = Shuangpin.decodeDetailed(ShuangpinScheme.MSPY, "lyny", validSyllables)
        val allDecoded = listOf(res.decoded) + res.altResults.map { it.first }
        assertTrue("Expected lv'nv in $allDecoded", "lv'nv" in allDecoded)
        assertTrue("Expected ling'nv in $allDecoded", "ling'nv" in allDecoded)
        assertTrue("Expected lv'ning in $allDecoded", "lv'ning" in allDecoded)
        assertTrue("Expected ling'ning in $allDecoded", "ling'ning" in allDecoded)
        // 验证每个备选串的段结束偏移数组与自身字符串长度一致
        for ((altStr, altEnds) in res.altResults) {
            assertEquals(2, altEnds.size)
            assertEquals(altStr.length, altEnds.last())
        }
    }

    @Test
    fun tradConverterTableLengthsMatch() {
        val (simpLen, tradLen) = TradConverter.tableLengths()
        assertEquals("SIMP and TRAD parallel strings must have identical length", simpLen, tradLen)
        assertEquals("SIMP must not contain duplicate characters", simpLen, TradConverter.uniqueSimpCount())
        assertTrue(simpLen > 1000)
    }

    @Test
    fun enDictAssetHasNoBomAndStartsWithThe() {
        val f = File("src/main/assets/en_dict.txt")
        assertTrue("en_dict.txt should exist at ${f.absolutePath}", f.exists())
        val bytes = f.readBytes()
        assertTrue(bytes.size >= 3)
        val hasBom = (bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte())
        assertFalse("en_dict.txt must not start with UTF-8 BOM", hasBom)
        val firstWord = f.bufferedReader(Charsets.UTF_8).use { it.readLine()?.trim() }
        assertEquals("the", firstWord)
    }

    @Test
    fun tradConverterHandlesPhraseDisambiguation() {
        assertEquals("頭髮", TradConverter.toTraditional("头发"))
        assertEquals("乾燥", TradConverter.toTraditional("干燥"))
        assertEquals("皇后", TradConverter.toTraditional("皇后"))
        assertEquals("公里", TradConverter.toTraditional("公里"))
        assertEquals("麵條", TradConverter.toTraditional("面条"))
        assertEquals("餘生", TradConverter.toTraditional("余生"))
    }

    @Test
    fun toneAnnotatorDisambiguatesPolyphonicChars() {
        ToneAnnotator.setTableForTest(
            mapOf(
                '长' to listOf("cháng", "zhǎng"),
                '阳' to listOf("yáng"),
                '哥' to listOf("gē")
            )
        )
        assertEquals("cháng", ToneAnnotator.readingFor('长', "chang"))
        assertEquals("zhǎng", ToneAnnotator.readingFor('长', "zhang"))
        assertEquals("yáng gē", ToneAnnotator.annotate("阳哥", "yange"))
        assertEquals(null, ToneAnnotator.annotate("三个字", "sangezi"))
    }

    @Test
    fun englishDictNextWordPredictions() {
        assertTrue("you" in EnglishDict.nextWordPredictions("thank"))
        assertTrue("morning" in EnglishDict.nextWordPredictions("Good"))
        assertTrue(EnglishDict.nextWordPredictions("").isEmpty())
    }

    @Test
    fun englishDictValidUserWordAndPrefKey() {
        assertEquals("user_en_words_json", EnglishDict.PREF_USER_EN)
        assertTrue(EnglishDict.isValidUserWord("Antigravity"))
        assertTrue(EnglishDict.isValidUserWord("don't"))
        assertTrue(EnglishDict.isValidUserWord("e-mail"))
        assertFalse(EnglishDict.isValidUserWord("a"))
        assertFalse(EnglishDict.isValidUserWord("GPT4"))
        assertFalse(EnglishDict.isValidUserWord("hello world"))
        assertFalse(EnglishDict.isValidUserWord("---"))
        assertFalse(EnglishDict.isValidUserWord("foo_bar"))
    }

    @Test
    fun aiSparkleAndMicDrawablesHaveNoUtf8Bom() {
        for (path in listOf("src/main/res/drawable/ic_ai_sparkle.xml", "src/main/res/drawable/ic_mic.xml")) {
            val f = File(path)
            assertTrue("$path should exist at ${f.absolutePath}", f.exists())
            val bytes = f.readBytes()
            assertTrue(bytes.size >= 5)
            val hasBom = (bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte())
            assertFalse("$path must not start with UTF-8 BOM", hasBom)
            assertTrue(String(bytes, 0, 5, Charsets.UTF_8) == "<?xml")
        }
    }
}
