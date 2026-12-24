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
}

/**
 * 空格 / 回车 / 标点等终止键的上屏决策：
 * 26 键拼音（全拼/双拼）且尚未选过任何汉字时上屏拼音字母原文；
 * 已选一段汉字（selectedPrefix 非空）、T9/笔画/英文模式则走首选候选（commitPinyin）。
 */
internal object TerminatorCommit {
    fun commitRaw(isLetterPinyin: Boolean, selectedPrefixLength: Int, composingLength: Int): Boolean =
        isLetterPinyin && composingLength > 0 && selectedPrefixLength == 0
}
