package com.flirty.ime

import android.graphics.BitmapFactory
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Locale

internal fun KeyboardService.buildFlirtPanel(targetHeight: Int): View {
    val cfg = AiClient.loadConfig(this)
    val root = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(4), dp(3), dp(4), dp(3))
        layoutParams = LinearLayout.LayoutParams(-1, targetHeight)
    }

    // 1. 固定顶栏：3 个 Tab（AI回话 / AI帮写 / 情话库）+ 设置 + 收起
    val topRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, dp(34)).apply {
            setMargins(0, 0, 0, dp(4))
        }
    }
    val tabDefs = listOf(
        FlirtTab.REPLY to "🤖 回话",
        FlirtTab.WRITE to "✍️ 帮写",
        FlirtTab.PHRASES to "💘 情话"
    )
    for ((tab, title) in tabDefs) {
        val active = (flirtTab == tab)
        topRow.addView(Button(this).apply {
            text = title
            isAllCaps = false
            textSize = 13f
            includeFontPadding = false
            setTextColor(if (active) palette.textGold else palette.textPrimary)
            background = if (active) {
                makeKeyBg(palette.activeBg, palette.activePressed)
            } else {
                makeKeyBg(palette.funcBg, palette.funcPressed)
            }
            setPadding(dp(2), 0, dp(2), 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, dp(32), 1f).apply {
                setMargins(0, 0, dp(3), 0)
            }
            setOnClickListener {
                vibrate(this)
                if (flirtTab != tab) {
                    flirtTab = tab
                    switchPanel(PanelMode.FLIRT)
                }
            }
        })
    }
    topRow.addView(Button(this).apply {
        text = "⚙️"
        isAllCaps = false
        textSize = 14f
        includeFontPadding = false
        setTextColor(palette.textAccent)
        background = makeKeyBg(palette.funcBg, palette.funcPressed)
        setPadding(0, 0, 0, 0)
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(34), dp(32))
        setOnClickListener {
            vibrate(this)
            openSettings()
        }
    })
    // 收起态隐藏顶栏（Tab 行）；各 Tab 操作行末尾均有 ▴/▾ 开关
    if (!flirtCollapsed) root.addView(topRow)

    // 2. 当前 Tab 内容区（占满剩余高度，内部独立滚动；快捷编辑键已整合到顶部候选栏，不挤占下方内容区）
    val body: View = when (flirtTab) {
        FlirtTab.REPLY -> buildFlirtReplyTab(cfg)
        FlirtTab.WRITE -> buildFlirtWriteTab(cfg)
        FlirtTab.PHRASES -> buildFlirtPhrasesTab(cfg)
    }
    root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
    return root
}

/** 精简 1 行人设胶囊 + 撩度/温度快捷入口（点击右侧徽章直达设置）。 */
private fun KeyboardService.buildFlirtPersonaRow(cfg: AiConfig): View {
    val svc = this
    val rowWrap = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, dp(28)).apply {
            setMargins(0, 0, 0, dp(4))
        }
    }
    var currentPersona = cfg.persona
    val personaScroll = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(0, -1, 1f)
    }
    val personaRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val personaButtons = LinkedHashMap<String, Button>()
    fun refreshPills() {
        for ((k, b) in personaButtons) {
            val active = (k == currentPersona)
            b.setTextColor(if (active) palette.textGold else palette.textHint)
            b.background = if (active) {
                makeKeyBg(palette.activeBg, palette.activePressed)
            } else {
                makeKeyBg(palette.funcBg, palette.funcPressed)
            }
        }
    }
    for ((key, title) in AiClient.PERSONAS) {
        val pill = Button(this).apply {
            text = title
            isAllCaps = false
            textSize = 11.5f
            includeFontPadding = false
            setPadding(dp(8), 0, dp(8), 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-2, dp(26)).apply {
                setMargins(0, 0, dp(3), 0)
            }
            setOnClickListener {
                vibrate(this)
                currentPersona = key
                AiClient.setPersona(svc, key)
                refreshPills()
            }
        }
        personaButtons[key] = pill
        personaRow.addView(pill)
    }
    refreshPills()
    personaScroll.addView(personaRow)
    rowWrap.addView(personaScroll)

    val tempStr = String.format(Locale.US, "%.1f", cfg.temperature)
    rowWrap.addView(Button(this).apply {
        text = "🔥${cfg.flirtLevel}·T$tempStr"
        isAllCaps = false
        textSize = 11f
        includeFontPadding = false
        setTextColor(palette.textPink)
        background = makeKeyBg(palette.funcBg, palette.funcPressed)
        setPadding(dp(6), 0, dp(6), 0)
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(-2, dp(26)).apply {
            setMargins(dp(4), 0, 0, 0)
        }
        setOnClickListener {
            vibrate(this)
            openSettings()
        }
    })
    return rowWrap
}

/** 通用结果/情话条目卡片：左侧点击上屏（或替换草稿），右侧 ☆/★ 一键收藏到个人情话库。 */
private fun KeyboardService.flirtPhraseCard(
    displayLabel: String,
    commitText: String,
    replaceEditor: Boolean = false,
    bgColor: Int = palette.funcBg,
    pressedColor: Int = palette.funcPressed,
    onLongClick: (() -> Unit)? = null,
    onFavChanged: (() -> Unit)? = null
): View {
    val svc = this
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(0, dp(2), 0, dp(2))
        }
    }
    val mainBtn = Button(this).apply {
        text = displayLabel
        isAllCaps = false
        textSize = 14f
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setTextColor(palette.textPrimary)
        background = makeKeyBg(bgColor, pressedColor)
        minHeight = 0; minimumHeight = 0
        setPadding(dp(10), dp(7), dp(8), dp(7))
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
            setMargins(0, 0, dp(3), 0)
        }
        setOnClickListener {
            vibrate(this)
            if (replaceEditor) {
                replaceCurrentEditorText(commitText)
            } else {
                commitTextAndClear(commitText, trackPrediction = false)
            }
        }
        if (onLongClick != null) {
            setOnLongClickListener {
                vibrate(this)
                onLongClick()
                true
            }
        }
    }
    var fav = FlirtBank.isFavorite(this, commitText)
    val favBtn = Button(this).apply {
        text = if (fav) "★" else "☆"
        isAllCaps = false
        textSize = 15f
        includeFontPadding = false
        setTextColor(if (fav) palette.textGold else palette.textHint)
        background = makeKeyBg(palette.funcBg, palette.funcPressed)
        setPadding(0, 0, 0, 0)
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
        setOnClickListener {
            vibrate(this)
            fav = FlirtBank.toggleFavorite(svc, commitText)
            text = if (fav) "★" else "☆"
            setTextColor(if (fav) palette.textGold else palette.textHint)
            Toast.makeText(
                svc,
                if (fav) "已收藏到「⭐ 收藏」" else "已取消收藏",
                Toast.LENGTH_SHORT
            ).show()
            onFavChanged?.invoke()
        }
    }
    row.addView(mainBtn)
    row.addView(favBtn)
    return row
}

/** 统一 AI 加载中卡片：旋转 ProgressBar + 动态读秒 + 一键取消，支持重绘后保留已耗时。 */
private fun KeyboardService.aiLoadingCard(
    actionTitle: String,
    detail: String = "模型思考中，请稍候",
    startMs: Long = System.currentTimeMillis(),
    onCancel: (() -> Unit)? = null
): Pair<View, () -> Unit> {
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = makeKeyBg(palette.aiCardBg, palette.aiCardBg)
        setPadding(dp(12), dp(10), dp(10), dp(10))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(0, dp(3), 0, dp(4))
        }
    }
    card.addView(ProgressBar(this, null, android.R.attr.progressBarStyleSmall).apply {
        isIndeterminate = true
        layoutParams = LinearLayout.LayoutParams(dp(22), dp(22)).apply {
            setMargins(0, 0, dp(10), 0)
        }
    })
    val textCol = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    }
    val titleTv = TextView(this).apply {
        text = "🤖 AI 正在${actionTitle}…"
        textSize = 13.5f
        setTextColor(palette.textGold)
    }
    val initSec = ((System.currentTimeMillis() - startMs) / 1000L).coerceAtLeast(0L)
    val subTv = TextView(this).apply {
        text = "已耗时 ${initSec}s · $detail"
        textSize = 11.5f
        setTextColor(palette.textHint)
        setPadding(0, dp(2), 0, 0)
    }
    textCol.addView(titleTv)
    textCol.addView(subTv)
    card.addView(textCol)
    if (onCancel != null) {
        card.addView(Button(this).apply {
            text = "取消"
            isAllCaps = false
            textSize = 12f
            includeFontPadding = false
            setTextColor(palette.dangerText)
            background = makeKeyBg(palette.funcBg, palette.funcPressed)
            setPadding(dp(8), 0, dp(8), 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-2, dp(28)).apply {
                setMargins(dp(6), 0, 0, 0)
            }
            setOnClickListener {
                vibrate(this)
                onCancel()
            }
        })
    }

    var stopped = false
    val tick = object : Runnable {
        override fun run() {
            if (stopped) return
            val sec = ((System.currentTimeMillis() - startMs) / 1000L).coerceAtLeast(0L)
            subTv.text = "已耗时 ${sec}s · $detail"
            mainHandler.postDelayed(this, 1000L)
        }
    }
    mainHandler.postDelayed(tick, 1000L)
    val stopTimer = {
        stopped = true
        mainHandler.removeCallbacks(tick)
    }
    card.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {}
        override fun onViewDetachedFromWindow(v: View) {
            stopTimer()
        }
    })
    return card to stopTimer
}

/** 统一 AI 错误提示卡片，留在结果区避免 Toast 一闪而过。 */
private fun KeyboardService.aiErrorCard(message: String): View = TextView(this).apply {
    text = "❌ $message"
    textSize = 12.5f
    setTextColor(palette.dangerText)
    background = makeKeyBg(palette.funcBg, palette.funcBg)
    setPadding(dp(10), dp(8), dp(10), dp(8))
    layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
        setMargins(0, dp(3), 0, dp(4))
    }
}

/** 统一收起/展开顶栏开关：展开态显示 ▴（向上收起），收起态显示 ▾（向下展开）。 */
private fun KeyboardService.flirtCollapseToggleBtn(heightPx: Int = -2): Button = Button(this).apply {
    text = if (flirtCollapsed) "▾" else "▴"
    isAllCaps = false
    textSize = 13f
    includeFontPadding = false
    setTextColor(palette.textAccent)
    background = makeKeyBg(palette.funcBg, palette.funcPressed)
    setPadding(0, if (heightPx == -2) dp(7) else 0, 0, if (heightPx == -2) dp(7) else 0)
    minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
    gravity = Gravity.CENTER
    layoutParams = LinearLayout.LayoutParams(dp(32), heightPx).apply {
        setMargins(dp(3), 0, 0, 0)
    }
    setOnClickListener {
        vibrate(this)
        flirtCollapsed = !flirtCollapsed
        switchPanel(PanelMode.FLIRT)
    }
}

/** Tab 1：AI 回话（剪贴板回话 + 截屏/选图识图 + 宽敞回复卡片区）。 */
private fun KeyboardService.buildFlirtReplyTab(cfg: AiConfig): View {
    val svc = this
    val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    // 收起态连人设行一起隐藏（收起/展开开关在操作行末尾）
    if (!flirtCollapsed) wrap.addView(buildFlirtPersonaRow(cfg))

    val resultsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun renderReplyItems(items: List<Pair<String, String>>) {
        resultsBox.removeAllViews()
        for ((style, text) in items) {
            resultsBox.addView(
                flirtPhraseCard(
                    displayLabel = "【$style】$text",
                    commitText = text,
                    replaceEditor = false,
                    bgColor = palette.aiCardBg,
                    pressedColor = palette.aiCardPressed
                )
            )
        }
    }

    // 1 排 3 个核心操作：剪贴板回话 / 截屏回话 / 选图回话
    val opRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(0, 0, 0, dp(4))
        }
    }
    val replyBusy = aiBusy && aiBusyTab == FlirtTab.REPLY
    val replyBtn = Button(this).apply {
        text = if (replyBusy) "⏳ 思考中…" else "📋 剪贴回"
        isAllCaps = false
        textSize = 12.5f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        isEnabled = !aiBusy
        setTextColor(if (replyBusy) palette.textGold else palette.textPrimary)
        background = makeKeyBg(palette.aiReplyBg, palette.aiReplyPressed)
        setPadding(dp(2), dp(7), dp(2), dp(7))
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
            setMargins(0, 0, dp(3), 0)
        }
    }
    val screenBtn = Button(this).apply {
        text = if (ScreenReplyBus.busy) "📸 识图中" else "📸 截屏回"
        isAllCaps = false
        textSize = 12.5f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        isEnabled = !ScreenReplyBus.busy && !aiBusy
        alpha = if (aiBusy) 0.45f else 1f
        setTextColor(palette.textPrimary)
        background = makeKeyBg(palette.activeBg, palette.activePressed)
        setPadding(dp(2), dp(7), dp(2), dp(7))
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
            setMargins(0, 0, dp(3), 0)
        }
        setOnClickListener {
            vibrate(this)
            openScreenCapture()
        }
    }
    val pickImgBtn = Button(this).apply {
        text = if (ScreenReplyBus.busy) "🖼️ 识图中" else "🖼️ 选图回"
        isAllCaps = false
        textSize = 12.5f
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
        isEnabled = !ScreenReplyBus.busy && !aiBusy
        alpha = if (aiBusy) 0.45f else 1f
        setTextColor(palette.textPrimary)
        background = makeKeyBg(palette.activeBg, palette.activePressed)
        setPadding(dp(2), dp(7), dp(2), dp(7))
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        setOnClickListener {
            vibrate(this)
            openImagePicker()
        }
    }
    replyBtn.setOnClickListener {
        vibrate(replyBtn)
        if (aiBusy) {
            Toast.makeText(this, "AI 正在思考中，请稍候…", Toast.LENGTH_SHORT).show()
            return@setOnClickListener
        }
        // 每次点击前先同步最新剪贴板，若剪贴板有新内容则自动覆盖旧的 lastContext
        captureCurrentClipboard()
        val ctx = lastContext
        if (ctx.isEmpty()) {
            Toast.makeText(this, "先复制对方那句，再点生成回复", Toast.LENGTH_SHORT).show()
            return@setOnClickListener
        }
        val liveCfg = AiClient.loadConfig(this)
        if (!liveCfg.isConfigured()) {
            Toast.makeText(this, "请先点右上角 ⚙️ 设置填写服务器地址", Toast.LENGTH_LONG).show()
            return@setOnClickListener
        }
        aiBusy = true
        aiBusyTab = FlirtTab.REPLY
        aiBusyAction = "生成回复"
        aiBusyStartedAt = System.currentTimeMillis()
        aiBusyModel = liveCfg.model
        lastReplyError = null
        val reqSeq = aiRequestSeq.incrementAndGet()
        val cancelTag = "flirt-$reqSeq"
        activeAiCancelTag = cancelTag
        switchPanel(PanelMode.FLIRT)
        aiExecutor.execute {
            val (list, err) = AiClient.generateReplies(liveCfg, ctx, cancelTag = cancelTag)
            mainHandler.post {
                if (aiRequestSeq.get() != reqSeq) return@post
                activeAiCancelTag = null
                aiBusy = false
                aiBusyTab = null
                if (list.isNotEmpty()) {
                    // 清空旧的截屏/选图结果，防止切 Tab 或重开面板时旧图回复覆盖新剪贴板回复
                    ScreenReplyBus.latestReplies = emptyList()
                    ScreenReplyBus.latestError = null
                    ScreenReplyBus.statusText = ""
                    ScreenReplyBus.lastThumbBytes = null
                    ScreenReplyBus.unread = false
                    ScreenReplyBus.autoOpenFlirt = false
                    lastReplyError = null
                    lastReplyResults = list
                } else {
                    val msg = err ?: "AI 调用失败，再点一次"
                    lastReplyError = msg
                    Toast.makeText(svc, msg, Toast.LENGTH_LONG).show()
                }
                updateTopBarButtons()
                if (panelMode == PanelMode.FLIRT && isKeysAreaReady()) {
                    switchPanel(PanelMode.FLIRT)
                }
            }
        }
    }
    opRow.addView(replyBtn)
    opRow.addView(screenBtn)
    opRow.addView(pickImgBtn)
    opRow.addView(flirtCollapseToggleBtn())
    wrap.addView(opRow)

    val scroll = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
    }
    val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    // 识图状态与缩略图回显卡
    if (ScreenReplyBus.busy || ScreenReplyBus.statusText.isNotEmpty() || ScreenReplyBus.lastThumbBytes != null) {
        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = makeKeyBg(palette.funcBg, palette.funcBg)
            setPadding(dp(8), dp(5), dp(8), dp(5))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(0, 0, 0, dp(4))
            }
        }
        val thumbBytes = ScreenReplyBus.lastThumbBytes
        if (thumbBytes != null && thumbBytes.isNotEmpty()) {
            val bmp = try {
                BitmapFactory.decodeByteArray(thumbBytes, 0, thumbBytes.size)
            } catch (_: Throwable) {
                null
            }
            if (bmp != null) {
                statusCard.addView(ImageView(this).apply {
                    setImageBitmap(bmp)
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(52)).apply {
                        setMargins(0, 0, dp(8), 0)
                    }
                })
            }
        }
        statusCard.addView(TextView(this).apply {
            text = ScreenReplyBus.statusText.ifEmpty {
                if (ScreenReplyBus.busy) "🤖 AI 正在识图思考中…" else "📸 已截取画面"
            }
            textSize = 12.5f
            setTextColor(if (ScreenReplyBus.latestError != null) palette.dangerText else palette.textAccent)
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        if (!ScreenReplyBus.busy) {
            statusCard.addView(Button(this).apply {
                text = "清除"
                isAllCaps = false
                textSize = 11.5f
                setTextColor(palette.textHint)
                background = makeKeyBg(palette.keyBg, palette.keyPressed)
                setPadding(dp(8), 0, dp(8), 0)
                minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
                layoutParams = LinearLayout.LayoutParams(-2, dp(28))
                setOnClickListener {
                    ScreenReplyBus.clearAll()
                    lastReplyResults = emptyList()
                    lastReplyError = null
                    switchPanel(PanelMode.FLIRT)
                }
            })
        }
        content.addView(statusCard)
    }

    // 优先展示进行中的 AI 加载态，其次错误态 / 识图回复 / 上次剪贴板 AI 回复
    val replyErr = lastReplyError
    if (replyBusy) {
        val (loadingView, _) = aiLoadingCard(
            aiBusyAction.ifEmpty { "生成回复" },
            "模型：$aiBusyModel",
            aiBusyStartedAt
        ) {
            cancelActiveAiRequest()
            switchPanel(PanelMode.FLIRT)
        }
        resultsBox.addView(loadingView)
    } else if (replyErr != null && ScreenReplyBus.latestReplies.isEmpty()) {
        resultsBox.addView(aiErrorCard(replyErr))
    } else if (ScreenReplyBus.latestReplies.isNotEmpty()) {
        renderReplyItems(ScreenReplyBus.latestReplies)
    } else if (lastReplyResults.isNotEmpty()) {
        renderReplyItems(lastReplyResults)
    }
    content.addView(resultsBox)

    // 剪贴板预览 + 无 AI 结果时的零延迟本地神回复兜底
    val hasAiReplies = ScreenReplyBus.latestReplies.isNotEmpty() || lastReplyResults.isNotEmpty()
    if (lastContext.isNotEmpty()) {
        content.addView(TextView(this).apply {
            text = "📋 对方：${lastContext.take(28)}${if (lastContext.length > 28) "…" else ""}"
            textSize = 12f
            setTextColor(palette.textHint)
            setPadding(dp(4), dp(4), dp(4), dp(2))
        })
        if (!hasAiReplies && !replyBusy) {
            val quick = FlirtBank.matchTriggers(lastContext).shuffled().take(3)
                .ifEmpty { FlirtBank.rewrite(lastContext).take(3) }
            for (s in quick) {
                content.addView(flirtPhraseCard(displayLabel = "⚡ $s", commitText = s))
            }
        }
    } else if (!hasAiReplies && !replyBusy && !ScreenReplyBus.busy) {
        content.addView(TextView(this).apply {
            text = "💡 复制对方消息后点「剪贴板回复」，或直接「截屏 / 选图回话」"
            textSize = 12.5f
            setTextColor(palette.textHint)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(22), dp(8), dp(8))
        })
    }

    scroll.addView(content)
    wrap.addView(scroll)
    return wrap
}

/** Tab 2：AI 帮写（对当前输入框草稿一键润色 / 互译 / 扩写 / 缩写 / 续写）。 */
private fun KeyboardService.buildFlirtWriteTab(cfg: AiConfig): View {
    val svc = this
    val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    // 收起态连人设行一起隐藏（收起/展开开关在操作行末尾）
    if (!flirtCollapsed) wrap.addView(buildFlirtPersonaRow(cfg))

    val resultsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    fun renderWriteItems(items: List<Pair<String, String>>, replaceEditor: Boolean) {
        resultsBox.removeAllViews()
        for ((style, text) in items) {
            resultsBox.addView(
                flirtPhraseCard(
                    displayLabel = "【$style】$text",
                    commitText = text,
                    replaceEditor = replaceEditor,
                    bgColor = palette.aiCardBg,
                    pressedColor = palette.aiCardPressed
                )
            )
        }
    }

    val writeBusy = aiBusy && aiBusyTab == FlirtTab.WRITE
    fun writeBtn(
        label: String,
        busy: String,
        actionTitle: String,
        bg: Int,
        pressed: Int,
        call: (AiConfig, String, String?) -> Pair<List<Pair<String, String>>, String?>,
        replaceEditor: Boolean
    ): Button = Button(this).apply {
        val isThisBusy = writeBusy && aiBusyAction == actionTitle
        text = if (isThisBusy) busy else label
        isAllCaps = false
        textSize = 12.5f
        includeFontPadding = false
        isEnabled = !aiBusy
        alpha = if (!aiBusy || isThisBusy) 1f else 0.4f
        setTextColor(if (isThisBusy) palette.textGold else palette.textPrimary)
        background = makeKeyBg(bg, pressed)
        setPadding(dp(2), dp(7), dp(2), dp(7))
        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
            setMargins(dp(1), 0, dp(1), 0)
        }
        setOnClickListener {
            vibrate(this)
            if (aiBusy) {
                Toast.makeText(svc, "AI 正在思考中，请稍候…", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val draft = readCurrentEditorText()
            if (draft.isEmpty()) {
                Toast.makeText(svc, "先在输入框打一句草稿，再点这个按钮", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val liveCfg = AiClient.loadConfig(svc)
            if (!liveCfg.isConfigured()) {
                Toast.makeText(svc, "请先点右上角 ⚙️ 设置填写服务器地址", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            aiBusy = true
            aiBusyTab = FlirtTab.WRITE
            aiBusyAction = actionTitle
            aiBusyStartedAt = System.currentTimeMillis()
            aiBusyModel = liveCfg.model
            lastWriteError = null
            val reqSeq = aiRequestSeq.incrementAndGet()
            val cancelTag = "flirt-$reqSeq"
            activeAiCancelTag = cancelTag
            switchPanel(PanelMode.FLIRT)
            aiExecutor.execute {
                val (list, err) = call(liveCfg, draft, cancelTag)
                mainHandler.post {
                    if (aiRequestSeq.get() != reqSeq) return@post
                    activeAiCancelTag = null
                    aiBusy = false
                    aiBusyTab = null
                    if (list.isNotEmpty()) {
                        lastWriteError = null
                        lastWriteResults = list
                        lastWriteReplace = replaceEditor
                    } else {
                        val msg = err ?: "AI 调用失败，再点一次"
                        lastWriteError = msg
                        Toast.makeText(svc, msg, Toast.LENGTH_LONG).show()
                    }
                    if (panelMode == PanelMode.FLIRT && isKeysAreaReady()) {
                        switchPanel(PanelMode.FLIRT)
                    }
                }
            }
        }
    }

    val btnRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(0, 0, 0, dp(4))
        }
    }
    val bPolish = writeBtn("✨润色", "⏳润色", "润色草稿", palette.aiPolishBg, palette.aiPolishPressed, AiClient::polishDraft, true)
    val bTrans = writeBtn("🌐互译", "⏳翻译", "中英互译", palette.activeBg, palette.activePressed, AiClient::translateDraft, true)
    val bExpand = writeBtn("✍️扩写", "⏳扩写", "扩写草稿", palette.aiPolishBg, palette.aiPolishPressed, AiClient::expandDraft, true)
    val bShorten = writeBtn("✂️缩写", "⏳缩写", "精简缩写", palette.aiReplyBg, palette.aiReplyPressed, AiClient::shortenDraft, true)
    btnRow.addView(bPolish)
    btnRow.addView(bTrans)
    btnRow.addView(bExpand)
    btnRow.addView(bShorten)
    if (ctxAiEnabled) {
        val bCont = writeBtn("🖋️续写", "⏳续写", "续写下文", palette.activeBg, palette.activePressed, AiClient::continueDraft, false)
        btnRow.addView(bCont)
    }
    btnRow.addView(flirtCollapseToggleBtn())
    wrap.addView(btnRow)

    val scroll = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
    }
    val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    val draftPreview = readCurrentEditorText()
    if (draftPreview.isNotEmpty()) {
        content.addView(TextView(this).apply {
            text = "📝 当前草稿：${draftPreview.take(30)}${if (draftPreview.length > 30) "…" else ""}"
            textSize = 12f
            setTextColor(palette.textHint)
            setPadding(dp(4), dp(2), dp(4), dp(4))
        })
    }
    val writeErr = lastWriteError
    if (writeBusy) {
        val (loadingView, _) = aiLoadingCard(
            aiBusyAction.ifEmpty { "处理草稿" },
            "模型：$aiBusyModel",
            aiBusyStartedAt
        ) {
            cancelActiveAiRequest()
            switchPanel(PanelMode.FLIRT)
        }
        resultsBox.addView(loadingView)
    } else if (writeErr != null) {
        resultsBox.addView(aiErrorCard(writeErr))
    } else if (lastWriteResults.isNotEmpty()) {
        renderWriteItems(lastWriteResults, lastWriteReplace)
    } else {
        content.addView(TextView(this).apply {
            text = if (draftPreview.isEmpty()) {
                "💡 先在输入框写一句话，再点上方「润色 / 互译 / 扩写 / 缩写」"
            } else {
                "💡 点上方按钮即可一键改写当前草稿，点选结果直接替换"
            }
            textSize = 12.5f
            setTextColor(palette.textHint)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(20), dp(8), dp(8))
        })
    }
    content.addView(resultsBox)
    scroll.addView(content)
    wrap.addView(scroll)
    return wrap
}

/** Tab 3：动态情话库（横向分类胶囊 + AI 换一批 + 本地缓存 + 个人收藏/收录）。 */
private fun KeyboardService.buildFlirtPhrasesTab(cfg: AiConfig): View {
    val svc = this
    val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val favCat = "⭐ 收藏"
    val smartCat = "🔥 顺着聊"
    val allCats = buildList {
        add(favCat)
        add(smartCat)
        for ((name, _) in FlirtBank.categories) add(name)
    }
    if (selectedFlirtCat !in allCats) selectedFlirtCat = allCats.first()

    // 1. 固定分类胶囊行
    val catScroll = HorizontalScrollView(this).apply {
        isHorizontalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(-1, dp(28)).apply {
            setMargins(0, 0, 0, dp(4))
        }
    }
    val catRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    for (cat in allCats) {
        val active = (cat == selectedFlirtCat)
        catRow.addView(Button(this).apply {
            text = cat
            isAllCaps = false
            textSize = 12f
            includeFontPadding = false
            setTextColor(if (active) palette.textGold else palette.textPrimary)
            background = if (active) {
                makeKeyBg(palette.activeBg, palette.activePressed)
            } else {
                makeKeyBg(palette.funcBg, palette.funcPressed)
            }
            setPadding(dp(9), 0, dp(9), 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-2, dp(26)).apply {
                setMargins(0, 0, dp(3), 0)
            }
            setOnClickListener {
                vibrate(this)
                if (selectedFlirtCat != cat) {
                    selectedFlirtCat = cat
                    switchPanel(PanelMode.FLIRT)
                }
            }
        })
    }
    catScroll.addView(catRow)
    if (!flirtCollapsed) wrap.addView(catScroll)

    // 2. 固定操作条（收藏页：收录输入框；其他页：AI 换一批）
    val listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val infoLabel = TextView(this).apply {
        textSize = 11.5f
        setTextColor(palette.textHint)
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    }
    val barRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(-1, dp(30)).apply {
            setMargins(dp(2), 0, dp(2), dp(4))
        }
    }
    barRow.addView(infoLabel)

    fun renderCurrentCategory() {
        listBox.removeAllViews()
        when (selectedFlirtCat) {
            favCat -> {
                val favs = FlirtBank.loadFavorites(this)
                infoLabel.text = "⭐ 已收藏 ${favs.size} 条（长按可删除）"
                if (favs.isEmpty()) {
                    listBox.addView(TextView(this).apply {
                        text = "还没有收藏情话\n在其他分类点右侧 ☆ 收藏，或点上方「＋ 收录输入框」自建"
                        textSize = 12.5f
                        setTextColor(palette.textHint)
                        gravity = Gravity.CENTER
                        setPadding(dp(12), dp(24), dp(12), dp(8))
                    })
                } else {
                    for (s in favs) {
                        listBox.addView(
                            flirtPhraseCard(
                                displayLabel = s,
                                commitText = s,
                                onLongClick = {
                                    FlirtBank.removeFavorite(this, s)
                                    Toast.makeText(this, "已从收藏移除", Toast.LENGTH_SHORT).show()
                                    renderCurrentCategory()
                                },
                                onFavChanged = { renderCurrentCategory() }
                            )
                        )
                    }
                }
            }
            smartCat -> {
                val aiCached = FlirtBank.loadDynamicForCategory(this, smartCat)
                val ctx = lastContext
                infoLabel.text = when {
                    aiCached.isNotEmpty() -> "✨ AI 动态现编（${AiClient.personaLabel(cfg.persona)}·撩${cfg.flirtLevel}）"
                    ctx.isNotEmpty() -> "📋 顺着对方：${ctx.take(14)}${if (ctx.length > 14) "…" else ""}"
                    else -> "💡 复制对方消息后点「🔄 AI 换一批」现编"
                }
                val merged = LinkedHashSet<String>()
                merged.addAll(aiCached)
                if (ctx.isNotEmpty()) {
                    merged.addAll(FlirtBank.matchTriggers(ctx).shuffled().take(4))
                    merged.addAll(FlirtBank.rewrite(ctx).take(4))
                }
                if (merged.isEmpty()) {
                    for ((_, ps) in FlirtBank.categories.shuffled().take(3)) {
                        merged.addAll(ps.shuffled().take(2))
                    }
                }
                for (s in merged) {
                    listBox.addView(flirtPhraseCard(displayLabel = s, commitText = s))
                }
            }
            else -> {
                val aiCached = FlirtBank.loadDynamicForCategory(this, selectedFlirtCat)
                val builtIn = FlirtBank.categories.firstOrNull { it.first == selectedFlirtCat }?.second.orEmpty()
                infoLabel.text = if (aiCached.isNotEmpty()) {
                    "✨ AI 现编 ${aiCached.size} 条（已缓存，点右侧再换）"
                } else {
                    "📚 本地词库 ${builtIn.size} 条（可点右侧 AI 现编）"
                }
                val shown = LinkedHashSet<String>()
                for (s in aiCached) {
                    if (shown.add(s)) {
                        listBox.addView(
                            flirtPhraseCard(
                                displayLabel = "✨ $s",
                                commitText = s,
                                bgColor = palette.aiCardBg,
                                pressedColor = palette.aiCardPressed
                            )
                        )
                    }
                }
                for (s in builtIn.shuffled()) {
                    if (shown.add(s)) {
                        listBox.addView(flirtPhraseCard(displayLabel = s, commitText = s))
                    }
                }
            }
        }
    }

    if (selectedFlirtCat == favCat) {
        barRow.addView(Button(this).apply {
            text = "＋ 收录输入框"
            isAllCaps = false
            textSize = 12f
            includeFontPadding = false
            setTextColor(palette.textGold)
            background = makeKeyBg(palette.activeBg, palette.activePressed)
            setPadding(dp(10), 0, dp(10), 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-2, dp(28))
            setOnClickListener {
                vibrate(this)
                val draft = readCurrentEditorText()
                if (draft.isEmpty()) {
                    Toast.makeText(svc, "先在输入框打一句情话，再点收录", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                FlirtBank.addFavorite(svc, draft)
                Toast.makeText(svc, "✅ 已收录到个人情话库", Toast.LENGTH_SHORT).show()
                renderCurrentCategory()
            }
        })
    } else {
        val phrasesBusy = aiBusy && aiBusyTab == FlirtTab.PHRASES
        val genBtn = Button(this).apply {
            text = if (phrasesBusy) "⏳ 现编中…" else "🔄 AI 换一批"
            isAllCaps = false
            textSize = 12f
            includeFontPadding = false
            isEnabled = !aiBusy
            setTextColor(if (phrasesBusy) palette.textGold else palette.textPrimary)
            background = makeKeyBg(palette.aiReplyBg, palette.aiReplyPressed)
            setPadding(dp(10), 0, dp(10), 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-2, dp(28))
        }
        genBtn.setOnClickListener {
            vibrate(genBtn)
            if (aiBusy) {
                Toast.makeText(this, "AI 正在思考中，请稍候…", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val liveCfg = AiClient.loadConfig(this)
            if (!liveCfg.isConfigured()) {
                Toast.makeText(this, "请先点右上角 ⚙️ 配置 AI 服务器地址", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            val targetCat = selectedFlirtCat
            if (targetCat == smartCat) captureCurrentClipboard()
            val ctxForAi = if (targetCat == smartCat) lastContext else ""
            val sceneName = if (targetCat == smartCat) "顺着对方消息自然接话撩人" else targetCat
            aiBusy = true
            aiBusyTab = FlirtTab.PHRASES
            aiBusyAction = "现编「$targetCat」"
            aiBusyStartedAt = System.currentTimeMillis()
            aiBusyModel = liveCfg.model
            lastPhrasesError = null
            val reqSeq = aiRequestSeq.incrementAndGet()
            val cancelTag = "flirt-$reqSeq"
            activeAiCancelTag = cancelTag
            switchPanel(PanelMode.FLIRT)
            aiExecutor.execute {
                val (items, err) = AiClient.generateFlirtPhrases(liveCfg, sceneName, ctxForAi, count = 5, cancelTag = cancelTag)
                mainHandler.post {
                    if (aiRequestSeq.get() != reqSeq) return@post
                    activeAiCancelTag = null
                    aiBusy = false
                    aiBusyTab = null
                    if (items.isNotEmpty()) {
                        lastPhrasesError = null
                        FlirtBank.saveDynamicForCategory(svc, targetCat, items)
                    } else {
                        val msg = err ?: "生成失败，请重试"
                        lastPhrasesError = msg
                        Toast.makeText(svc, msg, Toast.LENGTH_LONG).show()
                    }
                    if (panelMode == PanelMode.FLIRT && isKeysAreaReady()) {
                        switchPanel(PanelMode.FLIRT)
                    }
                }
            }
        }
        barRow.addView(genBtn)
    }
    barRow.addView(flirtCollapseToggleBtn(dp(28)))
    wrap.addView(barRow)

    renderCurrentCategory()
    val phrasesErr = lastPhrasesError
    if (aiBusy && aiBusyTab == FlirtTab.PHRASES) {
        val (loadingView, _) = aiLoadingCard(
            aiBusyAction.ifEmpty { "现编情话" },
            "模型：$aiBusyModel",
            aiBusyStartedAt
        ) {
            cancelActiveAiRequest()
            switchPanel(PanelMode.FLIRT)
        }
        listBox.addView(loadingView, 0)
    } else if (phrasesErr != null && selectedFlirtCat != favCat) {
        listBox.addView(aiErrorCard(phrasesErr), 0)
    }
    val scroll = ScrollView(this).apply {
        isVerticalScrollBarEnabled = false
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
    }
    scroll.addView(listBox)
    wrap.addView(scroll)
    return wrap
}
