package com.flirty.ime

import android.content.Context
import android.text.SpannableString
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

internal fun KeyboardService.buildEditPanel(panelHeight: Int): View {
    val wrapper = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, panelHeight)
        setPadding(dp(4), dp(2), dp(4), dp(4))
    }
    val header = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(0, 0, 0, dp(4))
        }
    }
    val backBtn = Button(this).apply {
        text = "✕ 返回键盘"
        isAllCaps = false
        textSize = 14f
        setTextColor(palette.textAccent)
        background = makeKeyBg(palette.funcBg, palette.funcPressed)
        setPadding(0, 0, 0, 0)
        minHeight = 0
        minimumHeight = 0
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
            setMargins(0, 0, dp(4), 0)
        }
        setOnClickListener { switchPanel(PanelMode.KEYBOARD) }
    }
    lateinit var selectToggle: Button
    selectToggle = Button(this).apply {
        text = if (editSelecting) "选择:开" else "选择:关"
        isAllCaps = false
        textSize = 13.5f
        setTextColor(if (editSelecting) palette.textGold else palette.textPrimary)
        background = if (editSelecting) {
            makeKeyBg(palette.activeBg, palette.activePressed)
        } else {
            makeKeyBg(palette.funcBg, palette.funcPressed)
        }
        setPadding(dp(10), 0, dp(10), 0)
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(84), dp(34))
        setOnClickListener {
            vibrate(this)
            editSelecting = !editSelecting
            text = if (editSelecting) "选择:开" else "选择:关"
            setTextColor(if (editSelecting) palette.textGold else palette.textPrimary)
            background = if (editSelecting) {
                makeKeyBg(palette.activeBg, palette.activePressed)
            } else {
                makeKeyBg(palette.funcBg, palette.funcPressed)
            }
        }
    }
    header.addView(backBtn)
    header.addView(selectToggle)
    wrapper.addView(header)

    fun editBtn(label: String, isAccent: Boolean = false, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 15f
        setTextColor(if (isAccent) palette.textAccent else palette.textPrimary)
        background = makeKeyBg(palette.keyBg, palette.keyPressed)
        setPadding(0, 0, 0, 0)
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        gravity = Gravity.CENTER
        includeFontPadding = false
        layoutParams = LinearLayout.LayoutParams(0, -1, 1f).apply {
            setMargins(dp(2), dp(2), dp(2), dp(2))
        }
        setOnClickListener {
            vibrate(this)
            onClick()
        }
    }

    val row1 = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
    }
    row1.addView(editBtn("行首") { sendNavKey(KeyEvent.KEYCODE_MOVE_HOME) })
    row1.addView(editBtn("↑", isAccent = true) { sendNavKey(KeyEvent.KEYCODE_DPAD_UP) })
    row1.addView(editBtn("行尾") { sendNavKey(KeyEvent.KEYCODE_MOVE_END) })
    row1.addView(editBtn("全选") {
        currentInputConnection?.performContextMenuAction(android.R.id.selectAll)
    })
    wrapper.addView(row1)

    val row2 = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
    }
    row2.addView(editBtn("←", isAccent = true) {
        if (!moveComposingCursor(-1)) sendNavKey(KeyEvent.KEYCODE_DPAD_LEFT)
    })
    row2.addView(editBtn("↓", isAccent = true) { sendNavKey(KeyEvent.KEYCODE_DPAD_DOWN) })
    row2.addView(editBtn("→", isAccent = true) {
        if (!moveComposingCursor(1)) sendNavKey(KeyEvent.KEYCODE_DPAD_RIGHT)
    })
    row2.addView(editBtn("复制") {
        val ic = currentInputConnection
        val selected = ic?.getSelectedText(0)
        if (ic == null || selected.isNullOrEmpty()) {
            Toast.makeText(this, "请先选中文本再复制", Toast.LENGTH_SHORT).show()
        } else {
            ic.performContextMenuAction(android.R.id.copy)
            Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
        }
    })
    wrapper.addView(row2)

    val row3 = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
    }
    row3.addView(editBtn("剪切") {
        currentInputConnection?.performContextMenuAction(android.R.id.cut)
    })
    row3.addView(editBtn("粘贴") {
        currentInputConnection?.performContextMenuAction(android.R.id.paste)
    })
    row3.addView(editBtn("清空") {
        val before = readCurrentEditorText()
        if (before.isNotEmpty()) {
            pushUndoDeleted(before, cursorPos = 0)
            replaceCurrentEditorText("")
        }
    })
    row3.addView(backspaceButton().apply {
        layoutParams = LinearLayout.LayoutParams(0, -1, 1f).apply {
            setMargins(dp(2), dp(2), dp(2), dp(2))
        }
    })
    wrapper.addView(row3)
    return wrapper
}

internal fun KeyboardService.buildExpandedCandidatesPanel(panelHeight: Int): View {
    val svc = this
    val wrapper = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, panelHeight)
    }
    val header = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(2), dp(4), dp(4))
    }
    val backBtn = Button(this).apply {
        text = "▴ 收起候选"
        isAllCaps = false
        textSize = 14f
        setTextColor(palette.textAccent)
        background = makeKeyBg(palette.funcBg, palette.funcPressed)
        setPadding(0, 0, 0, 0)
        minHeight = 0
        minimumHeight = 0
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(0, dp(34), 1f).apply {
            setMargins(0, 0, dp(4), 0)
        }
        setOnClickListener { switchPanel(PanelMode.KEYBOARD) }
    }
    val prefs = getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
    var showToneHints = prefs.getBoolean("show_tone_hints", false)
    val toneBtn = Button(this).apply {
        text = if (showToneHints) "注音:开" else "注音:关"
        isAllCaps = false
        textSize = 12.5f
        setTextColor(if (showToneHints) palette.textGold else palette.textHint)
        background = makeKeyBg(palette.funcBg, palette.funcPressed)
        setPadding(dp(8), 0, dp(8), 0)
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(-2, dp(34)).apply {
            setMargins(0, 0, dp(4), 0)
        }
    }
    header.addView(backBtn)
    if (!strokeMode && !isEnglishComposingMode()) {
        header.addView(toneBtn)
    }
    // 拼音内光标：选汉字前把光标移入剩余拼音，编辑后候选随拼音刷新（退格已按光标删）
    fun navBtn(label: String, delta: Int) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 16f
        setTextColor(palette.textAccent)
        background = makeKeyBg(palette.funcBg, palette.funcPressed)
        setPadding(0, 0, 0, 0)
        minHeight = 0
        minimumHeight = 0
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(40), dp(34))
        setOnClickListener {
            vibrate(this)
            moveComposingCursor(delta)
        }
    }
    header.addView(navBtn("◀", -1))
    header.addView(navBtn("▶", 1))
    header.addView(backspaceButton().apply {
        layoutParams = LinearLayout.LayoutParams(dp(56), dp(34))
    })
    wrapper.addView(header)

    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(4), 0, dp(4), dp(6))
    }

    fun populateCandidates() {
        col.removeAllViews()
        // 快捷短语匹配优先
        if (!strokeMode && !t9Mode && !isPasswordField && composing.isNotEmpty()) {
            for (phrase in QuickPhrases.match(quickPhrases, composing.toString())) {
                col.addView(Button(this).apply {
                    text = "⚡ $phrase"
                    isAllCaps = false
                    textSize = 14.5f
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    setTextColor(palette.textGold)
                    background = makeKeyBg(palette.keyBg, palette.keyPressed)
                    minHeight = 0
                    minimumHeight = 0
                    setPadding(dp(10), dp(7), dp(10), dp(7))
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                        setMargins(0, dp(2), 0, dp(2))
                    }
                    setOnClickListener {
                        vibrate(this)
                        commitTextAndClear(phrase, trackPrediction = false)
                        switchPanel(PanelMode.KEYBOARD)
                    }
                })
            }
        }

        val items: List<Candidate> = when {
            strokeMode -> strokeEngine.candidates(composing.toString(), limit = 60)
                .map { Candidate(it, composing.length) }
            isEnglishComposingMode() -> EnglishDict.candidates(composing.toString(), limit = 30)
                .map { Candidate(it, composing.length) }
            else -> queryPinyinCandidates(composing.toString(), limit = 60)
        }

        // 按字长自适应分列：开启注音时 1-2 字改为每行 3 列 + 46dp 高度避免声调截断；默认 5 列
        val toneActive = showToneHints && !strokeMode && !isEnglishComposingMode()
        if (toneActive) {
            ToneAnnotator.ensureLoaded(svc) {
                mainHandler.post { if (panelMode == PanelMode.CANDIDATES) refreshExpandedCandidates?.invoke() }
            }
        }
        val pyContext = if (!t9Mode && shuangpinScheme != ShuangpinScheme.NONE) {
            engine.decodeShuangpin(shuangpinScheme, composing.toString())
        } else {
            composing.toString()
        }
        val shortItems = items.filter { it.text.length <= 2 }
        val longItems = items.filter { it.text.length > 2 }

        fun addGrid(list: List<Candidate>, cols: Int, allowTone: Boolean) {
            val cellHeight = if (allowTone && toneActive) dp(46) else dp(40)
            for (chunk in list.chunked(cols)) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                for (cand in chunk) {
                    val displayText = if (isEnglishComposingMode()) cand.text else maybeTraditional(cand.text)
                    val toneHint = if (allowTone && toneActive) ToneAnnotator.annotate(cand.text, pyContext) else null
                    val cellText: CharSequence = if (toneHint != null) {
                        SpannableString("$displayText\n$toneHint").apply {
                            val start = displayText.length + 1
                            setSpan(RelativeSizeSpan(0.62f), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                            setSpan(ForegroundColorSpan(palette.textHint), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                        }
                    } else {
                        displayText
                    }
                    val cell = Button(this).apply {
                        text = cellText
                        isAllCaps = false
                        textSize = if (toneHint != null) 15.5f else if (cols >= 5) 17f else 14.5f
                        setTextColor(palette.textPrimary)
                        background = makeKeyBg(palette.keyBg, palette.keyPressed)
                        setPadding(dp(4), 0, dp(4), 0)
                        minWidth = 0
                        minimumWidth = 0
                        minHeight = 0
                        minimumHeight = 0
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        maxLines = if (toneHint != null) 2 else 1
                        ellipsize = TextUtils.TruncateAt.END
                        layoutParams = LinearLayout.LayoutParams(0, cellHeight, 1f).apply {
                            setMargins(dp(2), dp(2), dp(2), dp(2))
                        }
                        setOnClickListener {
                            vibrate(this)
                            if (strokeMode) {
                                commitTextAndClear(displayText, trackPrediction = true, predictionKey = cand.text)
                                switchPanel(PanelMode.KEYBOARD)
                            } else if (isEnglishComposingMode()) {
                                if (!isPasswordField) EnglishDict.recordWord(svc, cand.text)
                                commitTextAndClear("${cand.text} ", trackPrediction = false)
                                maybeAutoCapEnglish()
                                switchPanel(PanelMode.KEYBOARD)
                            } else {
                                selectCandidate(cand)
                                if (!hasComposing()) {
                                    switchPanel(PanelMode.KEYBOARD)
                                } else {
                                    populateCandidates()
                                }
                            }
                        }
                        setOnLongClickListener {
                            if (!strokeMode) {
                                vibrate(this, HapticFeedbackConstants.LONG_PRESS)
                                val removed = if (isEnglishComposingMode()) {
                                    EnglishDict.removeUserWord(svc, cand.text)
                                } else {
                                    val py = if (t9Mode) "" else composing.toString()
                                    engine.removeUserWord(py, cand.text)
                                }
                                Toast.makeText(
                                    svc,
                                    if (removed) "已从常用词移除「$displayText」" else "「$displayText」为系统词库词条",
                                    Toast.LENGTH_SHORT
                                ).show()
                                if (removed) populateCandidates()
                            }
                            true
                        }
                    }
                    row.addView(cell)
                }
                repeat(cols - chunk.size) {
                    row.addView(View(this), LinearLayout.LayoutParams(0, cellHeight, 1f))
                }
                col.addView(row, LinearLayout.LayoutParams(-1, -2))
            }
        }

        addGrid(longItems, 3, allowTone = false)
        addGrid(shortItems, if (toneActive) 3 else 5, allowTone = true)
    }

    toneBtn.setOnClickListener {
        vibrate(toneBtn)
        showToneHints = !showToneHints
        prefs.edit().putBoolean("show_tone_hints", showToneHints).apply()
        toneBtn.text = if (showToneHints) "注音:开" else "注音:关"
        toneBtn.setTextColor(if (showToneHints) palette.textGold else palette.textHint)
        populateCandidates()
    }

    refreshExpandedCandidates = { populateCandidates() }
    populateCandidates()

    val scroll = ScrollView(this).apply {
        addView(col)
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
    }
    wrapper.addView(scroll)
    return wrapper
}
