package com.flirty.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ComposingCursorTest {
    @Test
    fun insertPositionClampsToPinyinTail() {
        // 已选 2 个汉字、剩余拼音 3 字母：光标落在已选区内时钳制到拼音尾起点
        assertEquals(2, ComposingCursor.insertPosition(rel = 0, prefixLength = 2, total = 5))
        assertEquals(2, ComposingCursor.insertPosition(rel = 1, prefixLength = 2, total = 5))
        // 拼音区内保持原位；越过末尾钳制到末尾（调用方追加）
        assertEquals(3, ComposingCursor.insertPosition(rel = 3, prefixLength = 2, total = 5))
        assertEquals(5, ComposingCursor.insertPosition(rel = 9, prefixLength = 2, total = 5))
    }

    @Test
    fun moveAndDeleteCursorStayInsideComposing() {
        assertEquals(0, ComposingCursor.move(rel = 0, delta = -1, total = 4))
        assertEquals(4, ComposingCursor.move(rel = 4, delta = 1, total = 4))
        assertEquals(2, ComposingCursor.move(rel = 3, delta = -1, total = 4))
        // 删光标前一字（索引 2）后光标停在删除处
        assertEquals(2, ComposingCursor.cursorAfterDelete(deletedIndex = 2, newTotal = 3))
        assertEquals(0, ComposingCursor.cursorAfterDelete(deletedIndex = 0, newTotal = 0))
    }

    @Test
    fun terminatorFollowsPlanARule() {
        // 方案 A：空格/标点在无中文候选时上屏拼音字母原文；有中文候选时取第一个中文
        assertTrue(
            TerminatorCommit.commitRaw(
                isLetterPinyin = true, selectedPrefixLength = 0, composingLength = 4,
                hasChineseCandidate = false, isEnter = false
            )
        )
        assertFalse(
            TerminatorCommit.commitRaw(
                isLetterPinyin = true, selectedPrefixLength = 0, composingLength = 5,
                hasChineseCandidate = true, isEnter = false
            )
        )
        // 回车：未选汉字时即使有中文候选也直接上屏拼音原文
        assertTrue(
            TerminatorCommit.commitRaw(
                isLetterPinyin = true, selectedPrefixLength = 0, composingLength = 5,
                hasChineseCandidate = true, isEnter = true
            )
        )
        // 已选一段汉字：尾部拼音取首选
        assertFalse(
            TerminatorCommit.commitRaw(
                isLetterPinyin = true, selectedPrefixLength = 2, composingLength = 3,
                hasChineseCandidate = false, isEnter = false
            )
        )
        // T9 / 笔画 / 英文不走拼音字母原文
        assertFalse(
            TerminatorCommit.commitRaw(
                isLetterPinyin = false, selectedPrefixLength = 0, composingLength = 4,
                hasChineseCandidate = false, isEnter = false
            )
        )
    }

    @Test
    fun shouldForgetWhenCursorLeavesOrSpanChanges() {
        // 光标在候选区内且跨度匹配：保持记录
        assertFalse(ComposingCursor.shouldForget(2, 5, 10, 15, 12, 12))
        // 光标移出候选区：失效
        assertTrue(ComposingCursor.shouldForget(2, 5, 10, 15, 20, 20))
        // 候选区跨度与组合串不符：失效
        assertTrue(ComposingCursor.shouldForget(2, 5, 10, 14, 12, 12))
        // 未记录过：不失效
        assertFalse(ComposingCursor.shouldForget(-1, 5, 10, 15, 12, 12))
        // 组合区已空：任何记录都应失效
        assertTrue(ComposingCursor.shouldForget(0, 0, -1, -1, 0, 0))
    }
}
