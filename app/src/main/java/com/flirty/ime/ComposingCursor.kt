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

    /**
     * 结合本端刚同步组合串的宽限期判断 onUpdateSelection 是否应清空已记录光标：
     * - 宽限期内收到旧跨度（candEnd - candStart != total）且选区仍在旧候选区内，属于前一次按键的异步滞后回调，忽略而非跳回末尾；
     * - 组合串已空、无候选区、或选区明确离开候选区时，立刻失效。
     */
    fun shouldForgetOnUpdate(
        rel: Int,
        total: Int,
        candStart: Int,
        candEnd: Int,
        selStart: Int,
        selEnd: Int,
        withinLocalSyncWindow: Boolean
    ): Boolean {
        if (rel < 0) return false
        if (total <= 0) return true
        if (candStart < 0 || candEnd < candStart) return true
        val selInsideCand = (selStart == selEnd && selStart in candStart..candEnd)
        if (!selInsideCand) return true
        if (candEnd - candStart != total) return !withinLocalSyncWindow
        return false
    }

    /** 检查在拼音串 compIdx 处插入分词符 ' 是否合法（禁止开头、连续 '' 或空串）。 */
    fun canInsertApostrophe(composing: CharSequence, compIdx: Int): Boolean {
        if (composing.length < 2) return false
        if (compIdx <= 0 || compIdx > composing.length) return false
        if (composing[compIdx - 1] == '\'') return false
        if (compIdx < composing.length && composing[compIdx] == '\'') return false
        return true
    }
}

/**
 * 空格 / 标点 / 回车等终止键的上屏决策（方案 A）：
 * - 回车（isEnter = true）：26 键拼音组合时直接上屏（已选前缀 + 拼音字母原文）；
 * - 空格 / 标点（isEnter = false）：有中文/快捷短语/日期时间/精确英文候选时走首选（commitPinyin），
 *   无有效候选且未选前缀时直接上屏拼音字母原文；
 * - T9/笔画/英文模式走首选候选（commitPinyin）。
 */
internal object TerminatorCommit {
    fun commitRaw(
        isLetterPinyin: Boolean,
        selectedPrefixLength: Int,
        composingLength: Int,
        hasChineseCandidate: Boolean = false,
        isEnter: Boolean = false
    ): Boolean {
        if (!isLetterPinyin || composingLength <= 0) return false
        if (isEnter) return true
        if (selectedPrefixLength > 0) return false
        return !hasChineseCandidate
    }
}
