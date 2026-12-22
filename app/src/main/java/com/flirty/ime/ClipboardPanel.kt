package com.flirty.ime

import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

internal fun KeyboardService.buildClipboardPanel(panelHeight: Int): View {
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

    val clearBtn = Button(this).apply {
        text = "清空"
        isAllCaps = false
        textSize = 13f
        setTextColor(palette.dangerText)
        background = makeKeyBg(palette.funcBg, palette.funcPressed)
        setPadding(0, 0, 0, 0)
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(56), dp(34))
        setOnClickListener {
            // 清空普通历史，保留已置顶的常用条目
            clipboardHistory.clear()
            Toast.makeText(svc, "已清空未置顶剪贴板记录", Toast.LENGTH_SHORT).show()
            switchPanel(PanelMode.CLIPBOARD)
        }
    }
    header.addView(clearBtn)
    wrapper.addView(header)

    val col = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(4), 0, dp(4), dp(6))
    }
    val orderedItems = buildList {
        for (p in pinnedClipboard) add(p to true)
        for (h in clipboardHistory) if (h !in pinnedClipboard) add(h to false)
    }
    if (orderedItems.isEmpty()) {
        col.addView(TextView(this).apply {
            text = "暂无剪贴板记录，复制文本后会自动出现在这里"
            textSize = 14f
            setTextColor(palette.textHint)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(36), dp(12), dp(12))
        })
    } else {
        for ((item, isPinned) in orderedItems) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    setMargins(0, dp(2), 0, dp(2))
                }
            }
            val textBtn = TextView(this).apply {
                text = if (isPinned) "📌 $item" else item
                textSize = 13.5f
                setTextColor(if (isPinned) palette.textGold else palette.textPrimary)
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                background = makeKeyBg(
                    if (isPinned) palette.aiCardBg else palette.funcBg,
                    if (isPinned) palette.aiCardPressed else palette.funcPressed
                )
                setPadding(dp(8), dp(7), dp(8), dp(7))
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                    setMargins(0, 0, dp(3), 0)
                }
                setOnClickListener {
                    vibrate(this)
                    commitTextAndClear(item)
                }
            }
            row.addView(textBtn)

            val pinBtn = Button(this).apply {
                text = if (isPinned) "📌" else "📍"
                isAllCaps = false
                textSize = 12.5f
                includeFontPadding = false
                setTextColor(if (isPinned) palette.textGold else palette.textHint)
                background = makeKeyBg(
                    if (isPinned) palette.activeBg else palette.funcBg,
                    if (isPinned) palette.activePressed else palette.funcPressed
                )
                setPadding(0, 0, 0, 0)
                minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(32), dp(34)).apply {
                    setMargins(0, 0, dp(3), 0)
                }
                setOnClickListener {
                    vibrate(this)
                    if (isPinned) {
                        pinnedClipboard.remove(item)
                        Toast.makeText(svc, "已取消置顶", Toast.LENGTH_SHORT).show()
                    } else {
                        pinnedClipboard.add(item)
                        Toast.makeText(svc, "已置顶（清空时保留）", Toast.LENGTH_SHORT).show()
                    }
                    savePinnedClipboard()
                    switchPanel(PanelMode.CLIPBOARD)
                }
            }
            row.addView(pinBtn)

            val askBtn = Button(this).apply {
                text = "撩"
                isAllCaps = false
                textSize = 12.5f
                includeFontPadding = false
                setTextColor(palette.textPink)
                background = makeKeyBg(palette.aiReplyBg, palette.aiReplyPressed)
                setPadding(0, 0, 0, 0)
                minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                    setMargins(0, 0, dp(3), 0)
                }
                setOnClickListener {
                    vibrate(this)
                    lastContext = item
                    flirtTab = FlirtTab.REPLY
                    switchPanel(PanelMode.FLIRT)
                }
            }
            row.addView(askBtn)

            val delBtn = Button(this).apply {
                text = "✕"
                isAllCaps = false
                textSize = 12.5f
                includeFontPadding = false
                setTextColor(palette.textHint)
                background = makeKeyBg(palette.funcBg, palette.funcPressed)
                setPadding(0, 0, 0, 0)
                minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(34))
                setOnClickListener {
                    vibrate(this)
                    clipboardHistory.remove(item)
                    if (pinnedClipboard.remove(item)) savePinnedClipboard()
                    switchPanel(PanelMode.CLIPBOARD)
                }
            }
            row.addView(delBtn)
            col.addView(row)
        }
    }

    val scroll = ScrollView(this).apply {
        addView(col)
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
    }
    wrapper.addView(scroll)
    return wrapper
}
