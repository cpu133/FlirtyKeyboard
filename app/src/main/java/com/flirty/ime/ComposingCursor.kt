package com.flirty.ime

/**
 * 组合串（selectedPrefix + composing）光标的纯相对偏移计算。
 * 偏移以 selectedPrefix 长度为拼音尾起点：插入只落在 [prefixLength, total]，
 * 删除后光标停在被删字符处，移动夹紧在 [0, total]，避免越出组合区。
 */
internal object ComposingCursor {
    fun clamp(rel: Int, total: Int): Int = rel.coerceIn(0, total.coerceAtLeast(0))

    fun move(rel: Int, delta: Int, total: Int): Int = clamp(rel + delta, total)

    /** 光标落在已选汉字区内时，插入钳制到拼音尾起点；落在末尾后则钳制到末尾（由调用方追加）。 */
    fun insertPosition(rel: Int, prefixLength: Int, total: Int): Int =
        rel.coerceIn(prefixLength.coerceIn(0, total.coerceAtLeast(0)), total.coerceAtLeast(0))

    fun cursorAfterDelete(deletedIndex: Int, newTotal: Int): Int = clamp(deletedIndex, newTotal)

    /**
     * 记录的相对偏移是否应失效：候选区跨度与组合串不符、或光标已离开候选区（点按正文/方向键移出）时，
     * 旧偏移会导致下一次退格/插入定位错误，调用方应 clear。未记录过（rel < 0）无需处理。
     */
    fun shouldForget(rel: Int, total: Int, candStart: Int, candEnd: Int, selStart: Int, selEnd: Int): Boolean {
        if (rel < 0) return false
        if (total <= 0) return true
        if (candStart < 0 || candEnd - candStart != total) return true
        return !(selStart == selEnd && selStart in candStart..candEnd)
    }
}

/**
 * 空格 / 标点 / 回车等终止键的上屏决策（方案 A）：
 * - 回车（isEnter = true）：26 键拼音未选汉字时直接上屏拼音字母原文；
 * - 空格 / 标点（isEnter = false）：有中文候选时选第一个中文候选，无中文候选时直接上屏拼音字母原文；
 * - 已选过分段汉字（selectedPrefixLength > 0）或 T9/笔画/英文模式走首选候选（commitPinyin）。
 */
internal object TerminatorCommit {
    fun commitRaw(
        isLetterPinyin: Boolean,
        selectedPrefixLength: Int,
        composingLength: Int,
        hasChineseCandidate: Boolean = false,
        isEnter: Boolean = false
    ): Boolean {
        if (!isLetterPinyin || composingLength <= 0 || selectedPrefixLength > 0) return false
        return isEnter || !hasChineseCandidate
    }
}
