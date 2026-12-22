package com.flirty.ime

import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

internal fun KeyboardService.buildEmojiPanel(panelHeight: Int): View {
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
    header.addView(backBtn)
    val delBtn = backspaceButton().apply {
        layoutParams = LinearLayout.LayoutParams(dp(56), dp(34))
    }
    header.addView(delBtn)
    wrapper.addView(header)

    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(4), 0, dp(4), dp(6))
    }
    if (recentEmojis.isNotEmpty()) {
        col.addView(sectionLabel("🕒 最近使用"))
        for (chunk in recentEmojis.toList().chunked(7)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for (emoji in chunk) {
                val isKaomoji = emoji in EmojiBank.kaomoji || (emoji.length > 3 && emoji.any { it in '!'..'~' })
                val cell = TextView(this).apply {
                    text = emoji
                    textSize = if (isKaomoji) 12f else 22f
                    setTextColor(palette.textPrimary)
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    maxLines = 1
                    background = makeKeyBg(0x00000000, palette.funcPressed)
                    layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                    setOnClickListener {
                        vibrate(this)
                        recordRecentEmoji(emoji)
                        currentInputConnection?.commitText(emoji, 1)
                    }
                }
                row.addView(cell)
            }
            repeat(7 - chunk.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, dp(40), 1f))
            }
            col.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
    }
    for ((catName, emojis) in EmojiBank.emojiCategories) {
        col.addView(sectionLabel("✨ $catName"))
        for (chunk in emojis.chunked(7)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for (emoji in chunk) {
                val cell = TextView(this).apply {
                    text = emoji
                    textSize = 22f
                    setTextColor(palette.textPrimary)
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    background = makeKeyBg(0x00000000, palette.funcPressed)
                    layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                    setOnClickListener {
                        vibrate(this)
                        recordRecentEmoji(emoji)
                        currentInputConnection?.commitText(emoji, 1)
                    }
                }
                row.addView(cell)
            }
            repeat(7 - chunk.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, dp(40), 1f))
            }
            col.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
    }
    for ((kaoCat, kaoList) in EmojiBank.kaomojiCategories) {
        col.addView(sectionLabel("🎭 颜文字 · $kaoCat"))
        for (chunk in kaoList.chunked(3)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for (kao in chunk) {
                val cell = TextView(this).apply {
                    text = kao
                    textSize = 12.5f
                    setTextColor(palette.textPrimary)
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    maxLines = 1
                    background = makeKeyBg(palette.funcBg, palette.funcPressed)
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                        setMargins(dp(2), dp(2), dp(2), dp(2))
                    }
                    setOnClickListener {
                        vibrate(this)
                        recordRecentEmoji(kao)
                        currentInputConnection?.commitText(kao, 1)
                    }
                }
                row.addView(cell)
            }
            repeat(3 - chunk.size) {
                row.addView(View(this), LinearLayout.LayoutParams(0, dp(36), 1f))
            }
            col.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
    }

    val scroll = ScrollView(this).apply {
        addView(col)
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
    }
    wrapper.addView(scroll)
    return wrapper
}
