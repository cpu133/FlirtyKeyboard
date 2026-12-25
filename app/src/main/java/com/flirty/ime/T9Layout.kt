package com.flirty.ime

import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * 九宫格（T9）布局与交互模块（从 KeyboardService 拆分）：
 * 3x3 键位构建、左侧音节筛选栏、英文 multi-tap 连按与重输/退格功能列。
 */

internal fun KeyboardService.toggleT9Layout() {
    switchInputLayout(if (t9Mode) KeyboardService.InputLayout.QWERTY else KeyboardService.InputLayout.T9)
}

internal fun KeyboardService.cancelMultiTap(commit: Boolean, rebuildOnShiftReset: Boolean = true) {
    multiTapRunnable?.let { mainHandler.removeCallbacks(it) }
    multiTapRunnable = null
    if (multiTapDigit != '\u0000') {
        if (commit) {
            currentInputConnection?.finishComposingText()
            if (shiftState == KeyboardService.ShiftState.ONCE) {
                shiftState = KeyboardService.ShiftState.OFF
                if (rebuildOnShiftReset) buildKeyboard()
            }
        }
        multiTapDigit = '\u0000'
        multiTapIndex = 0
    }
}

internal fun KeyboardService.handleT9DigitTap(digit: Char, letters: String) {
    if (!englishMode) {
        if (digit == '1') {
            if (hasComposing()) commitPinyin()
            commitTextAndClear("，", trackPrediction = false)
            return
        }
        val total = composingTotal()
        val insertRel = ComposingCursor.insertPosition(composingCursorOffset(), selectedPrefix.length, total)
        if (insertRel < total) {
            val compIdx = insertRel - selectedPrefix.length
            composing.insert(compIdx, digit)
            if (selectedPrefix.isEmpty() && !sessionDirty && compIdx <= sessionPinyin.length) {
                sessionPinyin.insert(compIdx, digit)
            } else {
                sessionDirty = true
            }
            reconcileT9Lock()
            syncComposingAndPlaceCursor(insertRel + 1)
        } else {
            composing.append(digit)
            if (!sessionDirty) sessionPinyin.append(digit)
            syncComposingToEditor()
            rememberComposingCursor(composingTotal())
        }
        updateT9SideBar()
        updateCandidates()
        return
    }

    // 9键英文模式：经典连按（multi-tap）循环选字母
    val pool = if (digit == '1') "@#/.,?!" else letters + digit
    val sameKey = (multiTapDigit == digit && multiTapRunnable != null)
    multiTapRunnable?.let { mainHandler.removeCallbacks(it) }
    if (sameKey) {
        multiTapIndex = (multiTapIndex + 1) % pool.length
    } else {
        if (multiTapDigit != '\u0000') {
            currentInputConnection?.finishComposingText()
            if (shiftState == KeyboardService.ShiftState.ONCE) {
                shiftState = KeyboardService.ShiftState.OFF
                buildKeyboard()
            }
        }
        multiTapDigit = digit
        multiTapIndex = 0
    }
    val rawCh = pool[multiTapIndex]
    val outCh = if (shiftState != KeyboardService.ShiftState.OFF && rawCh in 'a'..'z') rawCh.uppercaseChar() else rawCh
    currentInputConnection?.setComposingText(outCh.toString(), 1)
    val r = Runnable {
        cancelMultiTap(commit = true)
    }
    multiTapRunnable = r
    mainHandler.postDelayed(r, 650L)
}

internal fun KeyboardService.t9KeyView(digit: Char, letters: String): View {
    val displayLetters = when {
        digit == '1' -> if (englishMode) "@#/" else "，。？"
        englishMode && shiftState == KeyboardService.ShiftState.OFF -> letters.lowercase()
        else -> letters.uppercase()
    }
    val container = FrameLayout(this).apply {
        background = makeKeyBg(palette.keyBg, palette.keyPressed)
        layoutParams = LinearLayout.LayoutParams(0, keyH(), 1f).apply {
            setMargins(dp(2), dp(3), dp(2), dp(3))
        }
    }
    container.addView(
        TextView(this).apply {
            text = digit.toString()
            textSize = 10f
            setTextColor(palette.textHint)
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            includeFontPadding = false
            setPadding(0, dp(2), 0, 0)
        },
        FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
    )
    container.addView(
        TextView(this).apply {
            text = displayLetters
            textSize = 15.5f
            setTextColor(palette.textPrimary)
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            includeFontPadding = false
            setPadding(0, 0, 0, dp(6))
        },
        FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
    )

    val longOpts = if (digit == '1') {
        listOf("@", "1", "？", "！")
    } else {
        val base = letters.map { ch ->
            if (shiftState != KeyboardService.ShiftState.OFF) ch.uppercase() else ch.toString()
        }
        listOf(digit.toString()) + base
    }
    val defIdx = if (digit == '1') 1 else 0

    attachLongPressTouch(
        view = container,
        previewLabel = if (digit == '1') "1" else displayLetters,
        optionsProvider = { longOpts },
        defaultIndex = defIdx,
        onTap = { handleT9DigitTap(digit, letters) },
        onLongPressChosen = { chosen ->
            cancelMultiTap(commit = true)
            if (hasComposing()) commitPinyin()
            commitTextAndClear(chosen, trackPrediction = false)
            if (shiftState == KeyboardService.ShiftState.ONCE) {
                shiftState = KeyboardService.ShiftState.OFF
                buildKeyboard()
            }
        }
    )
    return container
}

/** 逐级校验 T9 已锁定音节，弹出超出当前数字长度或不再匹配首段数字的锁。 */
internal fun KeyboardService.reconcileT9Lock() {
    if (t9LockedSyls.isEmpty() && t9LockedSyl.isEmpty()) return
    while (t9LockedSyls.isNotEmpty()) {
        val joined = t9LockedSyls.joinToString("")
        if (joined.length <= composing.length &&
            engine.pinyinToT9(joined) == composing.substring(0, joined.length)
        ) {
            t9LockedSyl = joined
            return
        }
        t9LockedSyls.removeAt(t9LockedSyls.lastIndex)
    }
    t9LockedSyl = ""
}

internal fun KeyboardService.updateT9SideBar() {
    t9ClearOrBangBtn?.text = when {
        hasComposing() -> "重输"
        englishMode -> "!"
        else -> "！"
    }
    val side = t9SideBar ?: return
    side.removeAllViews()
    if (!t9Mode || englishMode || composing.isEmpty()) {
        val puncts = if (englishMode) listOf(",", ".", "?") else listOf("，", "。", "？")
        for (p in puncts) {
            val btn = Button(this).apply {
                text = p
                isAllCaps = false
                textSize = 17f
                setTextColor(palette.textPrimary)
                background = makeKeyBg(palette.funcBg, palette.funcPressed)
                setPadding(0, 0, 0, 0)
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                gravity = Gravity.CENTER
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(-1, keyH()).apply {
                    setMargins(dp(2), dp(3), dp(2), dp(3))
                }
                setOnClickListener {
                    vibrate(this)
                    cancelMultiTap(commit = true)
                    if (hasComposing()) commitPinyin()
                    commitTextAndClear(p, trackPrediction = false)
                }
            }
            side.addView(btn)
        }
        return
    }

    // 输入 T9 数字时，左侧栏动态切换为匹配的拼音音节筛选列表（支持 1–2 个连续音节锁定）
    reconcileT9Lock()
    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
    }
    // 先展示已锁定的音节（点击可逐级取消锁定）
    for (idx in t9LockedSyls.indices) {
        val lockedSyl = t9LockedSyls[idx]
        val chip = Button(this).apply {
            text = "✓$lockedSyl"
            isAllCaps = false
            textSize = 12.5f
            setTextColor(palette.textGold)
            background = makeKeyBg(palette.activeBg, palette.activePressed)
            setPadding(0, 0, 0, 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            gravity = Gravity.CENTER
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(-1, dp(34)).apply {
                setMargins(dp(2), dp(2), dp(2), dp(2))
            }
            setOnClickListener {
                vibrate(this)
                while (t9LockedSyls.size > idx) t9LockedSyls.removeAt(t9LockedSyls.lastIndex)
                t9LockedSyl = t9LockedSyls.joinToString("")
                updateT9SideBar()
                updateCandidates()
            }
        }
        col.addView(chip)
    }
    // 若锁定数 < 2 且仍有未锁数字，继续列出下一段合法音节供二级锁定
    if (t9LockedSyls.size < 2 && t9LockedSyl.length < composing.length) {
        val remDigits = composing.substring(t9LockedSyl.length)
        val syls = engine.t9LeadingSyllables(remDigits, limit = 6)
        for (syl in syls) {
            val chip = Button(this).apply {
                text = syl
                isAllCaps = false
                textSize = 13f
                setTextColor(palette.textPrimary)
                background = makeKeyBg(palette.funcBg, palette.funcPressed)
                setPadding(0, 0, 0, 0)
                minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
                gravity = Gravity.CENTER
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(-1, dp(34)).apply {
                    setMargins(dp(2), dp(2), dp(2), dp(2))
                }
                setOnClickListener {
                    vibrate(this)
                    t9LockedSyls.add(syl)
                    t9LockedSyl = t9LockedSyls.joinToString("")
                    updateT9SideBar()
                    updateCandidates()
                }
            }
            col.addView(chip)
        }
    }
    val scroll = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        addView(col)
        layoutParams = LinearLayout.LayoutParams(-1, keyH() * 3 + dp(18))
    }
    side.addView(scroll)
}

internal fun KeyboardService.buildT9MainRows() {
    val body = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    // 左侧栏（空闲为常用标点，打字时自动切换为拼音音节筛选）
    val side = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(keyH(), -2)
    }
    t9SideBar = side
    updateT9SideBar()
    body.addView(side)

    // 中间 3x3 九宫格
    val center = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    }
    val grid = listOf(
        listOf('1' to "", '2' to "abc", '3' to "def"),
        listOf('4' to "ghi", '5' to "jkl", '6' to "mno"),
        listOf('7' to "pqrs", '8' to "tuv", '9' to "wxyz")
    )
    for (row in grid) {
        val r = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for ((digit, letters) in row) {
            r.addView(t9KeyView(digit, letters))
        }
        center.addView(r, LinearLayout.LayoutParams(-1, -2))
    }
    body.addView(center)

    // 右侧功能列：退格 / 重输(！) / ⇧(或0)
    val rightCol = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(dp(52), -2)
    }
    rightCol.addView(backspaceButton().apply {
        layoutParams = LinearLayout.LayoutParams(-1, keyH()).apply {
            setMargins(dp(2), dp(3), dp(2), dp(3))
        }
    })

    val clearOrBang = keyButton(
        label = if (hasComposing()) "重输" else if (englishMode) "!" else "！",
        w = 0,
        isFunc = true,
        textSp = if (hasComposing()) 13f else 17f
    ).apply {
        layoutParams = LinearLayout.LayoutParams(-1, keyH()).apply {
            setMargins(dp(2), dp(3), dp(2), dp(3))
        }
        setOnClickListener {
            vibrate(this)
            cancelMultiTap(commit = false)
            if (hasComposing()) {
                composing.clear()
                selectedPrefix.clear()
                selectedPrefixSimp.clear()
                sessionPinyin.clear()
                sessionDirty = false
                clearComposingCursor()
                t9LockedSyl = ""
                t9LockedSyls.clear()
                syncComposingToEditor()
                updateT9SideBar()
                updateCandidates()
            } else {
                commitTextAndClear(if (englishMode) "!" else "！", trackPrediction = false)
            }
        }
    }
    t9ClearOrBangBtn = clearOrBang
    rightCol.addView(clearOrBang)

    if (englishMode) {
        val shiftLabel = if (shiftState == KeyboardService.ShiftState.LOCKED) "⇪" else "⇧"
        val sh = keyButton(
            label = shiftLabel,
            w = 0,
            isFunc = true,
            active = shiftState != KeyboardService.ShiftState.OFF,
            textSp = 17f,
            textColor = if (shiftState != KeyboardService.ShiftState.OFF) palette.textGold else palette.textPrimary
        ).apply {
            layoutParams = LinearLayout.LayoutParams(-1, keyH()).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
            if (shiftState == KeyboardService.ShiftState.LOCKED) {
                background = makeKeyBg(palette.lockedBg, palette.lockedPressed)
            }
            setOnClickListener {
                cancelMultiTap(commit = true)
                val now = System.currentTimeMillis()
                shiftState = when (shiftState) {
                    KeyboardService.ShiftState.OFF -> {
                        lastShiftTapTime = now
                        KeyboardService.ShiftState.ONCE
                    }
                    KeyboardService.ShiftState.ONCE -> if (now - lastShiftTapTime <= 600L) KeyboardService.ShiftState.LOCKED else KeyboardService.ShiftState.OFF
                    KeyboardService.ShiftState.LOCKED -> KeyboardService.ShiftState.OFF
                }
                buildKeyboard()
            }
        }
        rightCol.addView(sh)
    } else {
        val zeroBtn = keyButton("0", w = 0, isFunc = true, textSp = 16f).apply {
            layoutParams = LinearLayout.LayoutParams(-1, keyH()).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
            setOnClickListener {
                vibrate(this)
                if (hasComposing()) commitPinyin()
                commitTextAndClear("0", trackPrediction = false)
            }
        }
        rightCol.addView(zeroBtn)
    }
    body.addView(rightCol)

    keysArea.addView(body, LinearLayout.LayoutParams(-1, -2))
}
