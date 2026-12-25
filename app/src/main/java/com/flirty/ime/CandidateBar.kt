package com.flirty.ime

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * 候选栏渲染与复用池模块（从 KeyboardService 拆分）：
 * 负责空闲态快捷栏、组合态候选渲染、候选 Button 复用池与中英混输展示。
 */

internal fun KeyboardService.activePredictionWords(): List<String> {
    if (hasComposing() || panelMode != PanelMode.KEYBOARD || lastCommitted.isEmpty()) return emptyList()
    return if (englishMode) {
        EnglishDict.nextWordPredictions(lastCommitted, limit = 4)
    } else {
        engine.nextWordPredictions(lastCommitted, prevWord = prevCommitted, limit = 5)
    }
}

internal fun KeyboardService.refreshPinyinStrip() {
    if (!isCandidateBarReady()) return
    // 拼音组合行（候选栏上方独立行）：左对齐紧凑预览，点按切换大字编辑态并显示光标｜；
    // 双拼在编辑态展示原始键串以保证下标 1:1 对齐，非编辑态展示解码全拼
    val showPinyin = hasComposing() && !strokeMode && !isEnglishComposingMode()
    pinyinRow.visibility = if (showPinyin) View.VISIBLE else View.GONE
    pinyinDivider.visibility = if (showPinyin) View.VISIBLE else View.GONE
    if (showPinyin) {
        val pyDisp = if (t9Mode && !englishMode && t9LockedSyl.isNotEmpty()) {
            selectedPrefix.toString() + t9LockedSyl + composing.toString().drop(t9LockedSyl.length.coerceAtMost(composing.length))
        } else if (!pinyinEditing && !t9Mode && !englishMode && shuangpinScheme != ShuangpinScheme.NONE && composing.isNotEmpty()) {
            selectedPrefix.toString() + engine.decodeShuangpin(shuangpinScheme, composing.toString())
        } else {
            selectedPrefix.toString() + composing.toString()
        }
        val targetHeight = dp(if (pinyinEditing) 34 else 24)
        if (pinyinRow.layoutParams.height != targetHeight) {
            pinyinRow.layoutParams.height = targetHeight
            pinyinRow.requestLayout()
        }
        pinyinDivider.setBackgroundColor(palette.funcBg)
        pinyinHideBtn.setTextColor(palette.textHint)
        pinyinLine.ellipsize = if (pinyinEditing) android.text.TextUtils.TruncateAt.END else android.text.TextUtils.TruncateAt.START
        if (pinyinEditing) {
            val rel = composingCursorOffset().coerceIn(0, pyDisp.length)
            pinyinLine.text = pyDisp.substring(0, rel) + "｜" + pyDisp.substring(rel)
            pinyinLine.textSize = 18f
            pinyinLine.setTextColor(palette.textAccent)
        } else {
            pinyinLine.text = pyDisp
            pinyinLine.textSize = 12f
            pinyinLine.setTextColor(palette.textHint)
        }
        // 分词符 ' 仅在进入拼音编辑态、26 键且光标处可合法插分词符时露出
        val insertRel = ComposingCursor.insertPosition(composingCursorOffset(), selectedPrefix.length, composingTotal())
        val compIdx = insertRel - selectedPrefix.length
        val showSep = pinyinEditing && !t9Mode && !englishMode &&
            ComposingCursor.canInsertApostrophe(composing, compIdx)
        pinyinSepBtn.visibility = if (showSep) View.VISIBLE else View.GONE
        pinyinSepBtn.setTextColor(palette.textGold)
    } else {
        pinyinEditing = false
    }
}

internal fun KeyboardService.updateCandidates() {
    if (!isCandidateBarReady()) return
    val activePredWords = activePredictionWords()
    updateTopBarButtons(hasActivePredictions = activePredWords.isNotEmpty())
    refreshPinyinStrip()
    // 回收普通候选按钮到复用池（不回收特殊按钮如 FLIRT 面板的退格键），避免每键 new Button
    while (candidateBar.childCount > 0) {
        val v = candidateBar.getChildAt(0)
        candidateBar.removeViewAt(0)
        if (v is Button && v.tag === candButtonTag && candButtonPool.size < 32) {
            v.setOnClickListener(null)
            v.setOnLongClickListener(null)
            v.setOnTouchListener(null)
            v.isPressed = false
            candButtonPool.addLast(v)
        }
    }
    if (!hasComposing()) {
        // 「撩」面板打开时，利用原本只显示截断提示词的顶栏候选区放快捷编辑键，0 像素额外占位
        if (panelMode == PanelMode.FLIRT) {
            val delTopBtn = Button(this).apply {
                text = "⌫"
                isAllCaps = false
                textSize = 15f
                includeFontPadding = false
                setTextColor(palette.textPink)
                background = makeKeyBg(palette.funcBg, palette.funcPressed)
                setPadding(dp(10), 0, dp(10), 0)
                minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(-2, dp(32)).apply {
                    setMargins(dp(2), 0, dp(3), 0)
                }
                setOnTouchListener { v, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            v.isPressed = true
                            vibrate(v)
                            performBackspace()
                            startBackspaceRepeat()
                            true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            v.isPressed = false
                            stopBackspaceRepeat()
                            true
                        }
                        else -> false
                    }
                }
            }
            candidateBar.addView(delTopBtn)
            candidateBar.addView(candButton("🗑清空", textColor = palette.textHint) {
                val before = readCurrentEditorText()
                if (before.isNotEmpty()) {
                    pushUndoDeleted(before, cursorPos = 0)
                    replaceCurrentEditorText("")
                    Toast.makeText(this, "已清空输入框", Toast.LENGTH_SHORT).show()
                }
            }.apply { textSize = 12.5f })
            candidateBar.addView(candButton("⏎发送", textColor = palette.textGold) {
                handleEnter()
            }.apply { textSize = 12.5f })
            candidateBar.addView(candButton("←", textColor = palette.textPrimary) {
                sendNavKey(KeyEvent.KEYCODE_DPAD_LEFT)
            }.apply { textSize = 14f })
            candidateBar.addView(candButton("→", textColor = palette.textPrimary) {
                sendNavKey(KeyEvent.KEYCODE_DPAD_RIGHT)
            }.apply { textSize = 14f })
            candidateBar.addView(candButton("✂️编辑", textColor = palette.textAccent) {
                switchPanel(PanelMode.EDIT)
            }.apply { textSize = 12.5f })
            candidateScroll.post { candidateScroll.scrollTo(0, 0) }
            return
        }
        val hintText = when (panelMode) {
            PanelMode.FLIRT -> null
            PanelMode.EMOJI -> "😊 表情与颜文字：点选上屏"
            PanelMode.CLIPBOARD -> "📋 剪贴板历史：点文本粘贴，点「AI」回话"
            PanelMode.EDIT -> "✂️ 编辑模式：方向键移光标，点「选择」框选"
            PanelMode.VOICE -> "🎤 语音输入：说完点击「完成上屏」"
            PanelMode.CANDIDATES -> null
            PanelMode.KEYBOARD -> null
        }
        if (hintText != null) {
            val hint = TextView(this).apply {
                text = hintText
                textSize = 13f
                setTextColor(palette.textHint)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), 0, dp(8), 0)
            }
            candidateBar.addView(hint, LinearLayout.LayoutParams(-2, -1))
            return
        }

        // 刚复制的验证码浮现首位一键填入（3 分钟内有效，用后自动消失）
        if (!isPasswordField && pendingOtpCode.isNotEmpty()) {
            if (System.currentTimeMillis() - pendingOtpTime <= 180_000L) {
                val code = pendingOtpCode
                candidateBar.addView(
                    candButton("🔑 $code", textColor = palette.textGold) {
                        pendingOtpCode = ""
                        commitTextAndClear(code, trackPrediction = false)
                    }
                )
            } else {
                pendingOtpCode = ""
            }
        }

        // 误删撤销按钮（支持多级撤销栈，最优先展示）
        val topUndo = peekUndoDeleted()
        if (topUndo.isNotEmpty()) {
            val preview = if (topUndo.length > 8) "${topUndo.take(8)}…" else topUndo
            val countBadge = if (undoStackSize() > 1) "(${undoStackSize()})" else ""
            candidateBar.addView(
                candButton("↩ 撤销$countBadge「$preview」", textColor = palette.textPink) {
                    restoreTopUndo()
                }.apply { textSize = 13f }
            )
        }

        // 联想态：仅当确实存在联想词时才进入纯联想条，末尾 ✕ 关闭联想；无联想词时回落正常空闲栏
        if (activePredWords.isNotEmpty()) {
            for (p in activePredWords) {
                val displayP = if (englishMode) p else maybeTraditional(p)
                candidateBar.addView(
                    candButton(displayP, textColor = palette.textPrimary) {
                        if (englishMode) {
                            commitTextAndClear("$displayP ", trackPrediction = true, predictionKey = p)
                        } else {
                            engine.recordSelection("", p, lastCommitted, prevCommitted)
                            commitTextAndClear(displayP, trackPrediction = true, predictionKey = p)
                        }
                    }
                )
            }
            candidateBar.addView(
                candButton("✕", textColor = palette.textHint) {
                    lastCommitted = ""
                    updateCandidates()
                }.apply { textSize = 13f }
            )
            candidateScroll.post { candidateScroll.scrollTo(0, 0) }
            return
        }

        // 键盘空闲态：提供布局切换（26键 / 9键 / 笔画）+ 编辑 + 单手 + 模糊音 + 联想/常用字
        if (inputLayout != KeyboardService.InputLayout.QWERTY) {
            candidateBar.addView(
                candButton("26键", textColor = palette.textAccent) {
                    switchInputLayout(KeyboardService.InputLayout.QWERTY, enableEnglish = false)
                }.apply { textSize = 12f }
            )
        }
        if (inputLayout != KeyboardService.InputLayout.T9) {
            candidateBar.addView(
                candButton("9键", textColor = palette.textAccent) {
                    switchInputLayout(KeyboardService.InputLayout.T9, enableEnglish = false)
                }.apply { textSize = 12f }
            )
        }
        if (inputLayout != KeyboardService.InputLayout.STROKE) {
            candidateBar.addView(
                candButton("笔画", textColor = palette.textAccent) {
                    switchInputLayout(KeyboardService.InputLayout.STROKE, enableEnglish = false)
                }.apply { textSize = 12f }
            )
        }
        candidateBar.addView(
            candButton("编辑", textColor = palette.textPrimary) {
                switchPanel(PanelMode.EDIT)
            }.apply { textSize = 12f }
        )
        candidateBar.addView(
            candButton(
                label = if (oneHandMode == "off") "单手" else "全宽",
                textColor = if (oneHandMode != "off") palette.textGold else palette.textHint
            ) {
                oneHandMode = if (oneHandMode == "off") "right" else "off"
                val ed = getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putString("one_hand_mode", oneHandMode)
                if (oneHandMode != "off" && splitMode) {
                    splitMode = false
                    ed.putBoolean("split_keyboard", false)
                }
                ed.apply()
                buildKeyboard()
                updateCandidates()
            }.apply { textSize = 12f }
        )
        if (!t9Mode && !strokeMode) {
            candidateBar.addView(
                candButton(
                    label = if (splitMode) "拆分:开" else "拆分",
                    textColor = if (splitMode) palette.textGold else palette.textHint
                ) {
                    splitMode = !splitMode
                    val ed = getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
                        .edit().putBoolean("split_keyboard", splitMode)
                    if (splitMode && oneHandMode != "off") {
                        oneHandMode = "off"
                        ed.putString("one_hand_mode", "off")
                    }
                    ed.apply()
                    buildKeyboard()
                    updateCandidates()
                }.apply { textSize = 12f }
            )
        }

        if (!strokeMode) {
            val fuzzyOn = engine.fuzzyPinyin
            candidateBar.addView(
                candButton(
                    label = if (fuzzyOn) "模糊:开" else "模糊:关",
                    textColor = if (fuzzyOn) palette.textGold else palette.textHint
                ) {
                    engine.fuzzyPinyin = !engine.fuzzyPinyin
                    Toast.makeText(
                        this,
                        if (engine.fuzzyPinyin) "模糊音已开启 (zh/z, sh/s, n/l, in/ing...)" else "模糊音已关闭",
                        Toast.LENGTH_SHORT
                    ).show()
                    updateCandidates()
                }.apply { textSize = 12f }
            )
        }
        candidateBar.addView(
            candButton(
                label = if (traditionalMode) "繁" else "简",
                textColor = if (traditionalMode) palette.textGold else palette.textHint
            ) {
                traditionalMode = !traditionalMode
                getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putBoolean("traditional_mode", traditionalMode).apply()
                Toast.makeText(
                    this,
                    if (traditionalMode) "已切换为繁体中文输出" else "已切换为简体中文输出",
                    Toast.LENGTH_SHORT
                ).show()
                updateCandidates()
            }.apply { textSize = 12f }
        )

        val idleWords = when {
            strokeMode -> strokeEngine.idleSuggestions
            englishMode -> listOf("I", "you", "the", "OK", "thanks", "yes", "no", "good")
            else -> listOf("我", "你", "好", "在", "是", "的", "不", "了", "哈哈", "好的", "嗯", "谢谢")
        }
        for (p in idleWords) {
            val displayP = if (englishMode) p else maybeTraditional(p)
            candidateBar.addView(
                candButton(displayP, textColor = palette.textPrimary) {
                    if (englishMode) {
                        commitTextAndClear("$displayP ", trackPrediction = true, predictionKey = p)
                    } else {
                        commitTextAndClear(displayP, trackPrediction = true, predictionKey = p)
                    }
                }
            )
        }
        candidateScroll.post { candidateScroll.scrollTo(0, 0) }
        return
    }

    if (strokeMode) {
        val strokeDisplay = strokeEngine.formatStrokes(composing.toString())
        candidateBar.addView(
            candButton(strokeDisplay, textColor = palette.textAccent) {
                commitTextAndClear(strokeDisplay, trackPrediction = false)
            }
        )
        val cands = strokeEngine.candidates(composing.toString())
        for (c in cands) {
            val outC = maybeTraditional(c)
            candidateBar.addView(
                candButton(outC) { commitTextAndClear(outC, trackPrediction = true, predictionKey = c) }
            )
        }
        candidateScroll.post { candidateScroll.scrollTo(0, 0) }
        return
    }

    // 分词符 ' 已移至顶部拼音行右侧，候选栏此处直接展示快捷短语与中文/英文候选
    if (composing.isNotEmpty()) {
        // 快捷短语（常用语）优先展示
        if (!t9Mode && !isPasswordField) {
            for (phrase in QuickPhrases.match(quickPhrases, composing.toString())) {
                val shortLabel = if (phrase.length > 14) "⚡${phrase.take(14)}…" else "⚡$phrase"
                candidateBar.addView(
                    candButton(shortLabel, textColor = palette.textGold) {
                        commitTextAndClear(selectedPrefix.toString() + phrase, trackPrediction = false)
                    }
                )
            }
        }
        if (isEnglishComposingMode()) {
            for (eng in EnglishDict.candidates(composing.toString())) {
                candidateBar.addView(
                    candButton(eng, onLongClick = {
                        val removed = EnglishDict.removeUserWord(this, eng)
                        Toast.makeText(
                            this,
                            if (removed) "已从常用英文词移除「$eng」" else "「$eng」为系统词库词条",
                            Toast.LENGTH_SHORT
                        ).show()
                        if (removed) updateCandidates()
                    }) {
                        if (!isPasswordField) EnglishDict.recordWord(this, eng)
                        commitTextAndClear("$eng ", trackPrediction = true, predictionKey = eng)
                        lastSpaceTapTime = System.currentTimeMillis()
                        maybeAutoCapEnglish()
                    }
                )
            }
            candidateScroll.post { candidateScroll.scrollTo(0, 0) }
            return
        }
        val cands = queryPinyinCandidates(composing.toString())
        val shownLower = HashSet<String>(cands.size)
        for (c in cands) {
            val displayText = maybeTraditional(c.text)
            shownLower.add(c.text.lowercase())
            candidateBar.addView(
                candButton(displayText, onLongClick = {
                    val py = if (t9Mode) "" else composing.toString()
                    val removed = engine.removeUserWord(py, c.text)
                    Toast.makeText(
                        this,
                        if (removed) "已从常用词移除「$displayText」" else "「$displayText」为系统词库词条",
                        Toast.LENGTH_SHORT
                    ).show()
                    if (removed) updateCandidates()
                }) { selectCandidate(c) }
            )
        }
        // 中英混输：在中文候选之后补充英文单词候选（去重且保留已选前缀）
        if (!t9Mode && !englishMode && composing.length >= 2 &&
            composing.all { it in 'a'..'z' }
        ) {
            for (eng in EnglishDict.candidates(composing.toString(), 3)) {
                if (shownLower.add(eng.lowercase())) {
                    candidateBar.addView(
                        candButton("EN:$eng", textColor = palette.textAccent) {
                            if (!isPasswordField) EnglishDict.recordWord(this, eng)
                            commitTextAndClear(selectedPrefix.toString() + "$eng ", trackPrediction = false)
                        }
                    )
                }
            }
        }
    }
    candidateScroll.post { candidateScroll.scrollTo(0, 0) }
}

internal fun KeyboardService.candButton(
    label: String,
    textColor: Int = palette.textPrimary,
    padDp: Int = 10,
    onLongClick: (() -> Unit)? = null,
    click: () -> Unit
): Button {
    val reused = candButtonPool.isNotEmpty()
    val btn = if (reused) candButtonPool.removeFirst() else Button(this)
    btn.apply {
        tag = candButtonTag
        setOnLongClickListener(null)
        setOnTouchListener(null)
        text = label
        isAllCaps = false
        textSize = 16f
        setTextColor(textColor)
        background = makeKeyBg(0x00000000, palette.funcPressed)
        setPadding(dp(padDp), 0, dp(padDp), 0)
        if (!reused) {
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        layoutParams = LinearLayout.LayoutParams(-2, -1)
        setOnClickListener { click() }
        if (onLongClick != null) {
            setOnLongClickListener {
                vibrate(this, HapticFeedbackConstants.LONG_PRESS)
                onLongClick()
                true
            }
        }
    }
    return btn
}
