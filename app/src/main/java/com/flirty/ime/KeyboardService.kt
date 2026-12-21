package com.flirty.ime

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.Environment
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.abs

/** 撩撩输入法：拼音键盘 + 聊骚模式。 */
class KeyboardService : InputMethodService() {

    private lateinit var engine: PinyinEngine
    private lateinit var rootView: LinearLayout
    private lateinit var candidateBar: LinearLayout
    private lateinit var candidateScroll: HorizontalScrollView
    private lateinit var keysArea: LinearLayout

    private enum class ShiftState { OFF, ONCE, LOCKED }
    private enum class PanelMode { KEYBOARD, FLIRT, EMOJI, CLIPBOARD }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val composing = StringBuilder()
    private val selectedPrefix = StringBuilder()
    private val sessionPinyin = StringBuilder()
    private var lastCommitted = ""
    private var panelMode = PanelMode.KEYBOARD
    private var lastContext = ""
    private var englishMode = false
    private var numberMode = false
    private var symbolMode = false
    private var shiftState = ShiftState.OFF
    private var lastShiftTapTime = 0L
    private var aiBusy = false

    private val clipboardHistory = ArrayDeque<String>()
    private var clipListener: ClipboardManager.OnPrimaryClipChangedListener? = null

    private var backspaceRunnable: Runnable? = null
    private var flirtTopBtn: Button? = null
    private var emojiTopBtn: Button? = null
    private var clipTopBtn: Button? = null
    private var longPressRunnable: Runnable? = null
    private var keyPopup: PopupWindow? = null
    private var popupRowView: LinearLayout? = null
    private var popupItemViews: List<TextView> = emptyList()
    private var popupOptions: List<String> = emptyList()
    private var popupSelectedIndex: Int = 0

    private val keyHints: Map<Char, String> = mapOf(
        'q' to "1", 'w' to "2", 'e' to "3", 'r' to "4", 't' to "5",
        'y' to "6", 'u' to "7", 'i' to "8", 'o' to "9", 'p' to "0",
        'a' to "~", 's' to "!", 'd' to "@", 'f' to "#", 'g' to "%",
        'h' to "“", 'j' to "”", 'k' to "*", 'l' to "?",
        'z' to "(", 'x' to ")", 'c' to "-", 'v' to "_", 'b' to ":",
        'n' to ";", 'm' to "/"
    )

    override fun onCreate() {
        super.onCreate()
        engine = PinyinEngine(this) {
            mainHandler.post {
                if (composing.isNotEmpty()) updateCandidates()
            }
        }
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            val listener = ClipboardManager.OnPrimaryClipChangedListener {
                captureCurrentClipboard()
            }
            cm.addPrimaryClipChangedListener(listener)
            clipListener = listener
            captureCurrentClipboard()
        } catch (_: Throwable) {
        }
    }

    private fun recordClipboardText(text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        clipboardHistory.remove(cleaned)
        clipboardHistory.addFirst(cleaned)
        while (clipboardHistory.size > 20) {
            clipboardHistory.removeLast()
        }
    }

    private fun captureCurrentClipboard(): String {
        val text = readClipboard()
        if (text.isNotBlank()) recordClipboardText(text)
        return text
    }

    private fun topBarButton(
        label: String,
        w: Int,
        textSp: Float = 15f,
        textColor: Int = 0xFFEFEFEF.toInt(),
        onClick: () -> Unit
    ): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = textSp
        setTextColor(textColor)
        background = makeKeyBg(0xFF25253A.toInt(), 0xFF3A3A58.toInt())
        setPadding(0, 0, 0, 0)
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        gravity = Gravity.CENTER
        includeFontPadding = false
        layoutParams = LinearLayout.LayoutParams(dp(w), dp(34)).apply {
            setMargins(dp(2), 0, dp(2), 0)
        }
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            onClick()
        }
    }

    override fun onCreateInputView(): View {
        rootView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF1A1A28.toInt())
            setPadding(dp(3), dp(4), dp(3), dp(6))
        }

        // 候选栏 + 收起键
        candidateScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
        }
        candidateBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        candidateScroll.addView(
            candidateBar,
            LinearLayout.LayoutParams(-2, -1)
        )

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val flirtBtn = topBarButton("撩", w = 38, textSp = 15f, textColor = 0xFFFF6B9A.toInt()) {
            switchPanel(if (panelMode == PanelMode.FLIRT) PanelMode.KEYBOARD else PanelMode.FLIRT)
        }
        flirtTopBtn = flirtBtn
        topRow.addView(flirtBtn)

        val emojiBtn = topBarButton("😊", w = 36, textSp = 15f) {
            switchPanel(if (panelMode == PanelMode.EMOJI) PanelMode.KEYBOARD else PanelMode.EMOJI)
        }
        emojiTopBtn = emojiBtn
        topRow.addView(emojiBtn)

        val clipBtn = topBarButton("📋", w = 36, textSp = 14f) {
            switchPanel(if (panelMode == PanelMode.CLIPBOARD) PanelMode.KEYBOARD else PanelMode.CLIPBOARD)
        }
        clipTopBtn = clipBtn
        topRow.addView(clipBtn)

        val csParams = LinearLayout.LayoutParams(0, dp(38), 1f)
        topRow.addView(candidateScroll, csParams)

        val hideBtn = Button(this).apply {
            text = "▼"
            isAllCaps = false
            textSize = 14f
            setTextColor(0xFF9A9AB0.toInt())
            background = makeKeyBg(0xFF1A1A28.toInt(), 0xFF33334D.toInt())
            setPadding(0, 0, 0, 0)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(34))
            setOnClickListener { requestHideSelf(0) }
        }
        topRow.addView(hideBtn)
        rootView.addView(topRow, LinearLayout.LayoutParams(-1, dp(38)))

        // 键盘区
        keysArea = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rootView.addView(keysArea, LinearLayout.LayoutParams(-1, -2))
        buildKeyboard()

        updateCandidates()
        return rootView
    }

    private fun dp(v: Int) = (resources.displayMetrics.density * v).toInt()

    private fun makeKeyBg(normalColor: Int, pressedColor: Int): StateListDrawable {
        val radius = dp(6).toFloat()
        val normal = GradientDrawable().apply {
            setColor(normalColor)
            cornerRadius = radius
        }
        val pressed = GradientDrawable().apply {
            setColor(pressedColor)
            cornerRadius = radius
        }
        return StateListDrawable().apply {
            addState(intArrayOf(android.R.attr.state_pressed), pressed)
            addState(intArrayOf(), normal)
        }
    }

    private data class AiConf(val url: String, val key: String, val model: String)

    /**
     * 从应用私有目录读取 AI 配置（避免硬编码密钥与分区存储权限问题）。
     * 配置路径：<filesDir>/flirt_ai.conf 或 <externalFilesDir>/flirt_ai.conf
     * 格式：
     * url=https://your-endpoint/v1/chat/completions
     * key=sk-xxx
     * model=your-model
     */
    private fun aiConf(): AiConf? {
        val sd = Environment.getExternalStorageDirectory()
        val candidates = listOfNotNull(
            File(filesDir, "flirt_ai.conf"),
            getExternalFilesDir(null)?.let { File(it, "flirt_ai.conf") },
            File(sd, "Download/DSH-Go/flirt_ai.conf"),
            File(sd, "Download/flirt_ai.conf")
        )
        val file = candidates.firstOrNull { it.exists() && it.canRead() } ?: return null
        return try {
            val content = file.readText()
            var url: String? = null
            var key: String? = null
            var model = "qwen4-35b-a3b-unbound-balanced"
            for (line in content.lineSequence()) {
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                val eq = trimmed.indexOf('=')
                if (eq <= 0) continue
                val k = trimmed.substring(0, eq).trim()
                val v = trimmed.substring(eq + 1).trim()
                when (k) {
                    "url" -> if (v.isNotEmpty()) url = v
                    "key" -> if (v.isNotEmpty()) key = v
                    "model" -> if (v.isNotEmpty()) model = v
                }
            }
            if (url != null && key != null) AiConf(url, key, model) else null
        } catch (_: Throwable) {
            null
        }
    }

    /** 返回 Pair(回复内容, 错误信息)。使用 JSONObject 构造和解析，防止转义/注入问题。 */
    private fun aiReply(conf: AiConf, context: String): Pair<String?, String?> {
        var conn: HttpURLConnection? = null
        return try {
            val payload = JSONObject().apply {
                put("model", conf.model)
                put(
                    "messages",
                    JSONArray().put(
                        JSONObject().apply {
                            put("role", "user")
                            put(
                                "content",
                                "对方说：$context。请用撩一点、自然的语气回一句中文，不超过30字，不要解释。"
                            )
                        }
                    )
                )
            }
            conn = (URL(conf.url).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 15000
                readTimeout = 30000
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
                setRequestProperty("Authorization", "Bearer ${conf.key}")
            }
            conn.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bodyText = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                return null to "AI 请求失败 (HTTP $code)"
            }
            val root = JSONObject(bodyText)
            val reply = root.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
                .trim()
            if (reply.isNotEmpty()) reply to null else null to "AI 返回为空"
        } catch (e: Throwable) {
            logError("aiReply", e)
            null to "AI 请求异常: ${e.javaClass.simpleName}"
        } finally {
            conn?.disconnect()
        }
    }

    private fun logError(tag: String, e: Throwable) {
        try {
            File(filesDir, "ime_error.log").appendText(
                "${System.currentTimeMillis()} $tag: $e\n${e.stackTraceToString()}\n"
            )
        } catch (_: Throwable) {
        }
    }

    private fun readClipboard(): String = try {
        val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val clip = cm.primaryClip
        if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(this).toString()
        } else {
            ""
        }
    } catch (_: Throwable) {
        ""
    }

    private fun keyButton(
        label: String,
        w: Int = 0,
        isFunc: Boolean = false,
        active: Boolean = false,
        textSp: Float = 18f,
        textColor: Int = 0xFFEFEFEF.toInt()
    ): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = textSp
        setTextColor(textColor)
        setPadding(0, 0, 0, 0)
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        gravity = Gravity.CENTER
        includeFontPadding = false
        maxLines = 1
        background = when {
            active -> makeKeyBg(0xFF4B4B78.toInt(), 0xFF5D5D90.toInt())
            isFunc -> makeKeyBg(0xFF25253A.toInt(), 0xFF3A3A58.toInt())
            else -> makeKeyBg(0xFF32324A.toInt(), 0xFF4B4B6E.toInt())
        }
        val p = LinearLayout.LayoutParams(
            if (w > 0) dp(w) else 0,
            dp(46)
        ).apply {
            weight = if (w > 0) 0f else 1f
            setMargins(dp(2), dp(3), dp(2), dp(3))
        }
        layoutParams = p
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
            try {
                onKey(label)
            } catch (e: Throwable) {
                logError("key:$label", e)
                Toast.makeText(this@KeyboardService, "出错: ${e.message ?: e}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun backspaceButton(): Button = keyButton("⌫", w = 48, isFunc = true, textSp = 17f).apply {
        setOnClickListener(null)
        setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    performBackspace()
                    stopBackspaceRepeat()
                    val r = object : Runnable {
                        override fun run() {
                            performBackspace()
                            mainHandler.postDelayed(this, 65L)
                        }
                    }
                    backspaceRunnable = r
                    mainHandler.postDelayed(r, 380L)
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

    private fun stopBackspaceRepeat() {
        backspaceRunnable?.let { mainHandler.removeCallbacks(it) }
        backspaceRunnable = null
    }

    private fun hasComposing(): Boolean = composing.isNotEmpty() || selectedPrefix.isNotEmpty()

    private fun performBackspace() {
        when {
            composing.isNotEmpty() -> {
                composing.deleteCharAt(composing.length - 1)
                if (sessionPinyin.isNotEmpty()) {
                    sessionPinyin.deleteCharAt(sessionPinyin.length - 1)
                }
                syncComposingToEditor()
                updateCandidates()
            }
            selectedPrefix.isNotEmpty() -> {
                selectedPrefix.deleteCharAt(selectedPrefix.length - 1)
                if (selectedPrefix.isEmpty()) sessionPinyin.clear()
                syncComposingToEditor()
                updateCandidates()
            }
            else -> {
                if (lastCommitted.isNotEmpty()) {
                    lastCommitted = ""
                    updateCandidates()
                }
                sendKeyDownUp(KeyEvent.KEYCODE_DEL)
            }
        }
    }

    private fun sendKeyDownUp(keyCode: Int) {
        val ic = currentInputConnection ?: return
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private fun handleEnter() {
        if (hasComposing()) {
            commitPinyin()
            return
        }
        if (lastCommitted.isNotEmpty()) {
            lastCommitted = ""
            updateCandidates()
        }
        val ic = currentInputConnection ?: return
        val editorInfo = currentInputEditorInfo
        val imeOptions = editorInfo?.imeOptions ?: 0
        val actionId = imeOptions and EditorInfo.IME_MASK_ACTION
        val noEnterAction = (imeOptions and EditorInfo.IME_FLAG_NO_ENTER_ACTION) != 0
        val handled = if (!noEnterAction && actionId in listOf(
                EditorInfo.IME_ACTION_GO,
                EditorInfo.IME_ACTION_SEARCH,
                EditorInfo.IME_ACTION_SEND,
                EditorInfo.IME_ACTION_NEXT,
                EditorInfo.IME_ACTION_DONE
            )
        ) {
            ic.performEditorAction(actionId)
        } else {
            false
        }
        if (!handled) {
            sendKeyDownUp(KeyEvent.KEYCODE_ENTER)
        }
    }

    private fun cancelLongPress() {
        longPressRunnable?.let { mainHandler.removeCallbacks(it) }
        longPressRunnable = null
    }

    private fun dismissKeyPopup() {
        try {
            keyPopup?.dismiss()
        } catch (_: Throwable) {
        }
        keyPopup = null
        popupRowView = null
        popupItemViews = emptyList()
        popupOptions = emptyList()
        popupSelectedIndex = 0
    }

    private fun highlightPopupItem(index: Int) {
        if (popupItemViews.isEmpty()) return
        val clamped = index.coerceIn(0, popupItemViews.lastIndex)
        popupSelectedIndex = clamped
        val radius = dp(6).toFloat()
        for ((i, tv) in popupItemViews.withIndex()) {
            if (i == clamped) {
                tv.background = GradientDrawable().apply {
                    setColor(0xFF5B5B94.toInt())
                    cornerRadius = radius
                }
                tv.setTextColor(0xFFFFFFFF.toInt())
            } else {
                tv.background = null
                tv.setTextColor(0xFFD0D0E4.toInt())
            }
        }
    }

    private fun showKeyPopup(anchor: View, options: List<String>) {
        if (options.isEmpty() || !::rootView.isInitialized) return
        dismissKeyPopup()

        val itemW = dp(42)
        val itemH = dp(40)
        val pad = dp(4)
        val popupW = itemW * options.size + pad * 2
        val popupH = itemH + pad * 2

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(pad, pad, pad, pad)
            background = GradientDrawable().apply {
                setColor(0xFF282842.toInt())
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), 0xFF4C4C78.toInt())
            }
        }

        val views = ArrayList<TextView>(options.size)
        for (opt in options) {
            val tv = TextView(this).apply {
                text = opt
                textSize = 18f
                gravity = Gravity.CENTER
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(itemW, itemH)
            }
            views.add(tv)
            row.addView(tv)
        }

        val popup = PopupWindow(row, popupW, popupH, false).apply {
            isTouchable = false
            isFocusable = false
            setBackgroundDrawable(ColorDrawable(0))
            elevation = dp(8).toFloat()
        }

        val anchorLoc = IntArray(2)
        val rootLoc = IntArray(2)
        anchor.getLocationInWindow(anchorLoc)
        rootView.getLocationInWindow(rootLoc)

        val minX = rootLoc[0] + dp(4)
        val maxX = (rootLoc[0] + rootView.width - popupW - dp(4)).coerceAtLeast(minX)
        val x = (anchorLoc[0] + anchor.width / 2 - popupW / 2).coerceIn(minX, maxX)
        val y = (anchorLoc[1] - popupH - dp(6)).coerceAtLeast(0)

        keyPopup = popup
        popupRowView = row
        popupItemViews = views
        popupOptions = options
        highlightPopupItem(0)

        try {
            popup.showAtLocation(rootView, Gravity.TOP or Gravity.START, x, y)
        } catch (_: Throwable) {
            dismissKeyPopup()
        }
    }

    private fun updatePopupSelection(rawX: Float) {
        val row = popupRowView ?: return
        if (popupOptions.isEmpty() || row.width <= 0) return
        val rowLoc = IntArray(2)
        row.getLocationOnScreen(rowLoc)
        val idx = (((rawX - rowLoc[0]) / row.width) * popupOptions.size)
            .toInt()
            .coerceIn(0, popupOptions.lastIndex)
        if (idx != popupSelectedIndex) {
            highlightPopupItem(idx)
        }
    }

    private fun showPreviewBubble(anchor: View, label: String) {
        if (label.isEmpty() || !::rootView.isInitialized) return
        dismissKeyPopup()

        val bubbleW = dp(48)
        val bubbleH = dp(52)
        val tv = TextView(this).apply {
            text = label
            textSize = 24f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = GradientDrawable().apply {
                setColor(0xFF3C3C60.toInt())
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), 0xFF5A5A8C.toInt())
            }
        }

        val popup = PopupWindow(tv, bubbleW, bubbleH, false).apply {
            isTouchable = false
            isFocusable = false
            setBackgroundDrawable(ColorDrawable(0))
            elevation = dp(8).toFloat()
        }

        val anchorLoc = IntArray(2)
        val rootLoc = IntArray(2)
        anchor.getLocationInWindow(anchorLoc)
        rootView.getLocationInWindow(rootLoc)

        val minX = rootLoc[0] + dp(4)
        val maxX = (rootLoc[0] + rootView.width - bubbleW - dp(4)).coerceAtLeast(minX)
        val x = (anchorLoc[0] + anchor.width / 2 - bubbleW / 2).coerceIn(minX, maxX)
        val y = (anchorLoc[1] - bubbleH - dp(6)).coerceAtLeast(0)

        keyPopup = popup
        try {
            popup.showAtLocation(rootView, Gravity.TOP or Gravity.START, x, y)
        } catch (_: Throwable) {
            dismissKeyPopup()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachLongPressTouch(
        view: View,
        previewLabel: String,
        optionsProvider: () -> List<String>,
        onTap: () -> Unit,
        onLongPressChosen: (String) -> Unit
    ) {
        var downRawX = 0f
        var downRawY = 0f
        var popupShown = false
        var cancelled = false

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    downRawX = event.rawX
                    downRawY = event.rawY
                    popupShown = false
                    cancelled = false
                    cancelLongPress()
                    showPreviewBubble(v, previewLabel)
                    val r = Runnable {
                        if (cancelled) return@Runnable
                        popupShown = true
                        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                        showKeyPopup(v, optionsProvider())
                    }
                    longPressRunnable = r
                    mainHandler.postDelayed(r, 320L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (popupShown) {
                        updatePopupSelection(event.rawX)
                    } else if (!cancelled && (abs(event.rawX - downRawX) > dp(28) || abs(event.rawY - downRawY) > dp(28))) {
                        cancelled = true
                        v.isPressed = false
                        cancelLongPress()
                        dismissKeyPopup()
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    cancelLongPress()
                    if (popupShown) {
                        val chosen = popupOptions.getOrNull(popupSelectedIndex)
                        dismissKeyPopup()
                        if (chosen != null) onLongPressChosen(chosen)
                    } else {
                        dismissKeyPopup()
                        if (!cancelled) onTap()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    cancelled = true
                    cancelLongPress()
                    dismissKeyPopup()
                    true
                }
                else -> false
            }
        }
    }

    private fun letterKeyView(lowerCh: Char): View {
        val isUpper = shiftState != ShiftState.OFF
        val displayLetter = if (isUpper) lowerCh.uppercase() else lowerCh.toString()
        val hint = keyHints[lowerCh].orEmpty()

        val container = FrameLayout(this).apply {
            background = makeKeyBg(0xFF32324A.toInt(), 0xFF4B4B6E.toInt())
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
        }

        if (hint.isNotEmpty()) {
            container.addView(
                TextView(this).apply {
                    text = hint
                    textSize = 9.5f
                    setTextColor(0xFF8E8EA8.toInt())
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    includeFontPadding = false
                    setPadding(0, dp(2), 0, 0)
                },
                FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
            )
        }

        container.addView(
            TextView(this).apply {
                text = displayLetter
                textSize = 18f
                setTextColor(0xFFEFEFEF.toInt())
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                includeFontPadding = false
                setPadding(0, 0, 0, dp(5))
            },
            FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        )

        attachLongPressTouch(
            view = container,
            previewLabel = displayLetter,
            optionsProvider = {
                buildList {
                    if (hint.isNotEmpty()) add(hint)
                    add(lowerCh.uppercase())
                    add(lowerCh.toString())
                }
            },
            onTap = {
                try {
                    onKey(displayLetter)
                } catch (e: Throwable) {
                    logError("key:$displayLetter", e)
                    Toast.makeText(
                        this@KeyboardService,
                        "出错: ${e.message ?: e}",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            },
            onLongPressChosen = { chosen ->
                try {
                    if (composing.isNotEmpty()) commitPinyin()
                    currentInputConnection?.commitText(chosen, 1)
                    if (shiftState == ShiftState.ONCE) {
                        shiftState = ShiftState.OFF
                        buildKeyboard()
                    }
                } catch (e: Throwable) {
                    logError("longpress:$chosen", e)
                }
            }
        )

        return container
    }

    private fun updateTopBarButtons() {
        val showToolIcons = !hasComposing()
        flirtTopBtn?.apply {
            text = if (panelMode == PanelMode.FLIRT) "✕" else "撩"
            background = if (panelMode == PanelMode.FLIRT) {
                makeKeyBg(0xFF4B4B78.toInt(), 0xFF5D5D90.toInt())
            } else {
                makeKeyBg(0xFF25253A.toInt(), 0xFF3A3A58.toInt())
            }
        }
        emojiTopBtn?.apply {
            visibility = if (showToolIcons) View.VISIBLE else View.GONE
            background = if (panelMode == PanelMode.EMOJI) {
                makeKeyBg(0xFF4B4B78.toInt(), 0xFF5D5D90.toInt())
            } else {
                makeKeyBg(0xFF25253A.toInt(), 0xFF3A3A58.toInt())
            }
        }
        clipTopBtn?.apply {
            visibility = if (showToolIcons) View.VISIBLE else View.GONE
            background = if (panelMode == PanelMode.CLIPBOARD) {
                makeKeyBg(0xFF4B4B78.toInt(), 0xFF5D5D90.toInt())
            } else {
                makeKeyBg(0xFF25253A.toInt(), 0xFF3A3A58.toInt())
            }
        }
    }

    private fun switchPanel(target: PanelMode) {
        if (composing.isNotEmpty()) commitPinyin()
        stopBackspaceRepeat()
        cancelLongPress()
        dismissKeyPopup()
        val targetHeight = keysArea.height.takeIf { it >= dp(160) } ?: dp(216)
        panelMode = target
        when (target) {
            PanelMode.KEYBOARD -> buildKeyboard()
            PanelMode.FLIRT -> {
                if (lastContext.isEmpty()) lastContext = captureCurrentClipboard()
                else captureCurrentClipboard()
                keysArea.removeAllViews()
                keysArea.addView(
                    ScrollView(this).apply {
                        addView(buildFlirtPanel())
                        layoutParams = LinearLayout.LayoutParams(-1, targetHeight)
                    }
                )
            }
            PanelMode.EMOJI -> {
                keysArea.removeAllViews()
                keysArea.addView(buildEmojiPanel(targetHeight))
            }
            PanelMode.CLIPBOARD -> {
                captureCurrentClipboard()
                keysArea.removeAllViews()
                keysArea.addView(buildClipboardPanel(targetHeight))
            }
        }
        updateTopBarButtons()
        updateCandidates()
    }

    private fun buildEmojiPanel(panelHeight: Int): View {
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
            setTextColor(0xFF7DD3FC.toInt())
            background = makeKeyBg(0xFF25253A.toInt(), 0xFF3A3A58.toInt())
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
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        background = makeKeyBg(0x00000000, 0xFF3A3A58.toInt())
                        layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f)
                        setOnClickListener {
                            performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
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
        col.addView(sectionLabel("🎭 颜文字"))
        for (chunk in EmojiBank.kaomoji.chunked(3)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for (kao in chunk) {
                val cell = TextView(this).apply {
                    text = kao
                    textSize = 13f
                    setTextColor(0xFFEFEFEF.toInt())
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    maxLines = 1
                    background = makeKeyBg(0xFF25253A.toInt(), 0xFF3A3A58.toInt())
                    layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                        setMargins(dp(2), dp(2), dp(2), dp(2))
                    }
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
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

        val scroll = ScrollView(this).apply {
            addView(col)
            layoutParams = LinearLayout.LayoutParams(-1, 0, 1f)
        }
        wrapper.addView(scroll)
        return wrapper
    }

    private fun buildClipboardPanel(panelHeight: Int): View {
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
            setTextColor(0xFF7DD3FC.toInt())
            background = makeKeyBg(0xFF25253A.toInt(), 0xFF3A3A58.toInt())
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
            setTextColor(0xFFFF8A8A.toInt())
            background = makeKeyBg(0xFF25253A.toInt(), 0xFF3A3A58.toInt())
            setPadding(0, 0, 0, 0)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(56), dp(34))
            setOnClickListener {
                clipboardHistory.clear()
                switchPanel(PanelMode.CLIPBOARD)
            }
        }
        header.addView(clearBtn)
        wrapper.addView(header)

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), 0, dp(4), dp(6))
        }
        if (clipboardHistory.isEmpty()) {
            col.addView(TextView(this).apply {
                text = "暂无剪贴板记录，复制文本后会自动出现在这里"
                textSize = 14f
                setTextColor(0xFF8E8EA8.toInt())
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(36), dp(12), dp(12))
            })
        } else {
            for (item in clipboardHistory) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                        setMargins(0, dp(2), 0, dp(2))
                    }
                }
                val textBtn = TextView(this).apply {
                    text = item
                    textSize = 14f
                    setTextColor(0xFFEFEFEF.toInt())
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                    background = makeKeyBg(0xFF25253A.toInt(), 0xFF3A3A58.toInt())
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                        setMargins(0, 0, dp(4), 0)
                    }
                    setOnClickListener {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        commitTextAndClear(item)
                    }
                }
                row.addView(textBtn)

                val askBtn = Button(this).apply {
                    text = "撩"
                    isAllCaps = false
                    textSize = 13f
                    setTextColor(0xFFFF6B9A.toInt())
                    background = makeKeyBg(0xFF2D2542.toInt(), 0xFF453666.toInt())
                    setPadding(0, 0, 0, 0)
                    minWidth = 0
                    minimumWidth = 0
                    minHeight = 0
                    minimumHeight = 0
                    gravity = Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(36))
                    setOnClickListener {
                        lastContext = item
                        switchPanel(PanelMode.FLIRT)
                    }
                }
                row.addView(askBtn)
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

    private fun punctKeyView(primary: String, alt: String, w: Int = 36): View {
        val btn = TextView(this).apply {
            text = primary
            textSize = 18f
            setTextColor(0xFFEFEFEF.toInt())
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = makeKeyBg(0xFF32324A.toInt(), 0xFF4B4B6E.toInt())
            layoutParams = LinearLayout.LayoutParams(dp(w), dp(46)).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
        }

        attachLongPressTouch(
            view = btn,
            previewLabel = primary,
            optionsProvider = { listOf(alt, primary) },
            onTap = {
                if (composing.isNotEmpty()) commitPinyin()
                currentInputConnection?.commitText(primary, 1)
            },
            onLongPressChosen = { chosen ->
                if (composing.isNotEmpty()) commitPinyin()
                currentInputConnection?.commitText(chosen, 1)
            }
        )
        return btn
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun spaceKeyView(): View {
        val btn = TextView(this).apply {
            text = "空格"
            textSize = 14f
            setTextColor(0xFFEFEFEF.toInt())
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = makeKeyBg(0xFF32324A.toInt(), 0xFF4B4B6E.toInt())
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
        }

        val triggerSlop = dp(14).toFloat()
        val stepPx = dp(12).toFloat().coerceAtLeast(1f)
        var downRawX = 0f
        var lastCursorX = 0f
        var draggingCursor = false

        btn.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    downRawX = event.rawX
                    lastCursorX = event.rawX
                    draggingCursor = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!hasComposing()) {
                        if (!draggingCursor && abs(event.rawX - downRawX) >= triggerSlop) {
                            draggingCursor = true
                            lastCursorX = event.rawX
                            btn.text = "◀ 光标 ▶"
                            v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                        }
                        if (draggingCursor) {
                            var dx = event.rawX - lastCursorX
                            while (dx >= stepPx) {
                                sendKeyDownUp(KeyEvent.KEYCODE_DPAD_RIGHT)
                                lastCursorX += stepPx
                                dx = event.rawX - lastCursorX
                            }
                            while (dx <= -stepPx) {
                                sendKeyDownUp(KeyEvent.KEYCODE_DPAD_LEFT)
                                lastCursorX -= stepPx
                                dx = event.rawX - lastCursorX
                            }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    if (draggingCursor) {
                        btn.text = "空格"
                        draggingCursor = false
                    } else {
                        onKey("空格")
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    if (draggingCursor) {
                        btn.text = "空格"
                        draggingCursor = false
                    }
                    true
                }
                else -> false
            }
        }
        return btn
    }

    private fun buildKeyboard() {
        stopBackspaceRepeat()
        cancelLongPress()
        dismissKeyPopup()
        keysArea.removeAllViews()

        if (!numberMode && !symbolMode) {
            val letterRows = listOf("qwertyuiop", "asdfghjkl", "zxcvbnm")
            for ((ri, row) in letterRows.withIndex()) {
                val r = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    // 第 2 行 9 键左右各留约半键缩进，与第 1 行 10 键保持等宽对齐
                    if (ri == 1) setPadding(dp(16), 0, dp(16), 0)
                }
                if (ri == letterRows.size - 1) {
                    val shiftLabel = if (shiftState == ShiftState.LOCKED) "⇪" else "⇧"
                    val sh = keyButton(
                        label = shiftLabel,
                        w = 46,
                        isFunc = true,
                        active = shiftState != ShiftState.OFF,
                        textSp = 17f,
                        textColor = if (shiftState != ShiftState.OFF) 0xFFFFD700.toInt() else 0xFFEFEFEF.toInt()
                    ).apply {
                        if (shiftState == ShiftState.LOCKED) {
                            background = makeKeyBg(0xFF6363A6.toInt(), 0xFF7474BA.toInt())
                        }
                        setOnClickListener {
                            if (composing.isNotEmpty()) commitPinyin()
                            val now = System.currentTimeMillis()
                            shiftState = when (shiftState) {
                                ShiftState.OFF -> {
                                    lastShiftTapTime = now
                                    ShiftState.ONCE
                                }
                                ShiftState.ONCE -> {
                                    if (now - lastShiftTapTime <= 350L) {
                                        ShiftState.LOCKED
                                    } else {
                                        ShiftState.OFF
                                    }
                                }
                                ShiftState.LOCKED -> ShiftState.OFF
                            }
                            buildKeyboard()
                        }
                    }
                    r.addView(sh)
                }
                for (ch in row) {
                    r.addView(letterKeyView(ch))
                }
                if (ri == letterRows.size - 1) {
                    r.addView(backspaceButton())
                }
                keysArea.addView(r, LinearLayout.LayoutParams(-1, -2))
            }
        } else {
            // 数字/符号统一 3 行主键盘布局，每行不超过 10 个键，避免挤压和裁切
            val rows: List<List<String>> = if (numberMode) {
                listOf(
                    "1234567890".map { it.toString() },
                    "-/:;()@#_".map { it.toString() },
                    ".,!?\\*+".map { it.toString() }
                )
            } else {
                listOf(
                    "，。、？！：；《》～".map { it.toString() },
                    "（）—…·‘’“”'".map { it.toString() },
                    ".,!?\"$&*".map { it.toString() }
                )
            }

            for ((ri, row) in rows.withIndex()) {
                val r = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                for (label in row) {
                    r.addView(keyButton(label))
                }
                if (ri == rows.size - 1) {
                    r.addView(backspaceButton())
                }
                keysArea.addView(r, LinearLayout.LayoutParams(-1, -2))
            }
        }

        // 底排功能键：符 | 123 | , | 空格 | . | 中/EN | ⏎
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val sb = keyButton(
            label = "符",
            w = 42,
            isFunc = true,
            active = symbolMode,
            textSp = 14f,
            textColor = if (symbolMode) 0xFFFFD700.toInt() else 0xFFEFEFEF.toInt()
        ).apply {
            setOnClickListener {
                if (composing.isNotEmpty()) commitPinyin()
                symbolMode = !symbolMode
                numberMode = false
                buildKeyboard()
            }
        }
        bottom.addView(sb)

        val nb = keyButton(
            label = "123",
            w = 44,
            isFunc = true,
            active = numberMode,
            textSp = 13f,
            textColor = if (numberMode) 0xFFFFD700.toInt() else 0xFFEFEFEF.toInt()
        ).apply {
            setOnClickListener {
                if (composing.isNotEmpty()) commitPinyin()
                numberMode = !numberMode
                symbolMode = false
                buildKeyboard()
            }
        }
        bottom.addView(nb)

        val commaPrimary = if (englishMode) "," else "，"
        val commaAlt = if (englishMode) "，" else ","
        bottom.addView(punctKeyView(commaPrimary, commaAlt, w = 36))

        bottom.addView(spaceKeyView())

        val periodPrimary = if (englishMode) "." else "。"
        val periodAlt = if (englishMode) "。" else "."
        bottom.addView(punctKeyView(periodPrimary, periodAlt, w = 36))

        val lb = keyButton(
            label = if (englishMode) "EN" else "中",
            w = 42,
            isFunc = true,
            active = englishMode,
            textSp = 14f,
            textColor = if (englishMode) 0xFF7DD3FC.toInt() else 0xFFEFEFEF.toInt()
        ).apply {
            setOnClickListener {
                if (composing.isNotEmpty()) commitPinyin()
                englishMode = !englishMode
                symbolMode = false
                numberMode = false
                buildKeyboard()
            }
        }
        bottom.addView(lb)

        val enterBtn = keyButton("⏎", w = 48, isFunc = true, textSp = 17f).apply {
            setOnClickListener { handleEnter() }
        }
        bottom.addView(enterBtn)

        keysArea.addView(bottom, LinearLayout.LayoutParams(-1, -2))
    }

    private fun buildFlirtPanel(): View {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        val close = Button(this).apply {
            text = "✕ 收起聊骚面板"
            isAllCaps = false
            textSize = 15f
            setTextColor(0xFFFF6B9A.toInt())
            background = makeKeyBg(0xFF25253A.toInt(), 0xFF3A3A58.toInt())
            setPadding(0, 0, 0, 0)
            minHeight = 0
            minimumHeight = 0
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-1, dp(38)).apply {
                setMargins(0, 0, 0, dp(4))
            }
            setOnClickListener { onKey("撩") }
        }
        col.addView(close)

        // AI 按钮放最上面，保证一眼可见
        col.addView(sectionLabel("🤖 AI 回复"))
        val aiBtn = phraseButton("点我让 AI 接话").apply {
            setOnClickListener {
                if (aiBusy) {
                    Toast.makeText(this@KeyboardService, "AI 正在思考中，请稍候…", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val ctx = lastContext.ifEmpty { readClipboard() }.also { lastContext = it }
                if (ctx.isEmpty()) {
                    Toast.makeText(this@KeyboardService, "先复制对方那句，再点 AI 回复", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val conf = aiConf()
                if (conf == null) {
                    Toast.makeText(
                        this@KeyboardService,
                        "未找到 AI 配置，请在应用 filesDir/flirt_ai.conf 配置 url/key",
                        Toast.LENGTH_LONG
                    ).show()
                    return@setOnClickListener
                }
                aiBusy = true
                text = "🤖 AI 思考中…"
                isEnabled = false
                Thread {
                    val (reply, err) = aiReply(conf, ctx)
                    mainHandler.post {
                        aiBusy = false
                        text = "点我让 AI 接话"
                        isEnabled = true
                        if (reply != null) {
                            currentInputConnection?.commitText(reply, 1)
                            Toast.makeText(this@KeyboardService, reply, Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(
                                this@KeyboardService,
                                err ?: "AI 没回，再点一次",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }.start()
            }
        }
        col.addView(aiBtn)

        // 触发词回复（来自剪贴板里对方刚说的话）
        val triggerReplies = FlirtBank.matchTriggers(lastContext)
        if (lastContext.isNotEmpty()) {
            col.addView(sectionLabel("📋 对方：${lastContext.take(24)}"))
        }
        if (triggerReplies.isNotEmpty()) {
            col.addView(sectionLabel("⚡ 神回复"))
            for (s in triggerReplies.shuffled()) col.addView(phraseButton(s))
        }
        if (lastContext.isNotEmpty()) {
            col.addView(sectionLabel("✍️ 智能改写"))
            for (s in FlirtBank.rewrite(lastContext)) col.addView(phraseButton(s))
        }
        for ((name, phrases) in FlirtBank.categories) {
            col.addView(sectionLabel("💘 $name"))
            for (s in phrases.shuffled()) col.addView(phraseButton(s))
        }
        // 底部版本号
        col.addView(TextView(this).apply {
            text = "v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
            setTextColor(0xFF8A8AA0.toInt())
            textSize = 11f
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(2))
        })
        return col
    }

    private fun sectionLabel(t: String) = TextView(this).apply {
        text = t
        textSize = 13f
        setTextColor(0xFFFF6B9A.toInt())
        setPadding(dp(4), dp(8), dp(4), dp(2))
    }

    private fun phraseButton(s: String) = Button(this).apply {
        text = s
        isAllCaps = false
        textSize = 15f
        gravity = Gravity.CENTER_VERTICAL or Gravity.START
        setTextColor(0xFFEFEFEF.toInt())
        background = makeKeyBg(0xFF25253A.toInt(), 0xFF3A3A58.toInt())
        minHeight = 0
        minimumHeight = 0
        setPadding(dp(10), dp(8), dp(10), dp(8))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(0, dp(2), 0, dp(2))
        }
        setOnClickListener {
            commitTextAndClear(s)
        }
    }

    private fun onKey(label: String) {
        when (label) {
            "撩" -> {
                switchPanel(if (panelMode == PanelMode.FLIRT) PanelMode.KEYBOARD else PanelMode.FLIRT)
            }
            "空格" -> {
                if (hasComposing()) commitPinyin()
                else {
                    lastCommitted = ""
                    currentInputConnection?.commitText(" ", 1)
                    updateCandidates()
                }
            }
            else -> {
                if (label.isEmpty()) return
                val ch = label[0]
                val isAsciiLetter = label.length == 1 && (ch in 'a'..'z' || ch in 'A'..'Z')
                if (shiftState != ShiftState.OFF && isAsciiLetter) {
                    if (hasComposing()) commitPinyin()
                    commitTextAndClear(label.uppercase(), trackPrediction = false)
                    if (shiftState == ShiftState.ONCE) {
                        shiftState = ShiftState.OFF
                        buildKeyboard()
                    }
                } else if (englishMode || !isAsciiLetter) {
                    if (hasComposing()) commitPinyin()
                    commitTextAndClear(label, trackPrediction = false)
                } else {
                    val lower = ch.lowercaseChar()
                    composing.append(lower)
                    sessionPinyin.append(lower)
                    syncComposingToEditor()
                    updateCandidates()
                }
            }
        }
    }

    private fun syncComposingToEditor() {
        if (hasComposing()) {
            currentInputConnection?.setComposingText(
                selectedPrefix.toString() + composing.toString(),
                1
            )
        } else {
            currentInputConnection?.finishComposingText()
        }
    }

    private fun commitTextAndClear(text: String, trackPrediction: Boolean = false) {
        currentInputConnection?.commitText(text, 1)
        selectedPrefix.clear()
        composing.clear()
        sessionPinyin.clear()
        lastCommitted = if (trackPrediction) text else ""
        updateCandidates()
    }

    private fun selectCandidate(cand: Candidate) {
        val curPy = composing.toString()
        val consumed = cand.consumed.coerceIn(1, curPy.length.coerceAtLeast(1))
        if (consumed >= curPy.length) {
            val finalText = selectedPrefix.toString() + cand.text
            val fullPy = sessionPinyin.toString().ifEmpty { curPy }
            engine.recordSelection(fullPy, finalText, lastCommitted)
            commitTextAndClear(finalText, trackPrediction = true)
        } else {
            val consumedPy = curPy.substring(0, consumed)
            engine.recordSelection(consumedPy, cand.text)
            selectedPrefix.append(cand.text)
            composing.delete(0, consumed)
            syncComposingToEditor()
            updateCandidates()
        }
    }

    private fun commitPinyin() {
        if (!hasComposing()) return
        if (composing.isEmpty()) {
            val finalText = selectedPrefix.toString()
            val fullPy = sessionPinyin.toString()
            if (fullPy.isNotEmpty()) engine.recordSelection(fullPy, finalText, lastCommitted)
            commitTextAndClear(finalText, trackPrediction = true)
            return
        }
        val best = engine.candidatesWithSpan(composing.toString()).firstOrNull()
        val finalText = selectedPrefix.toString() + (best?.text ?: composing.toString())
        val fullPy = sessionPinyin.toString().ifEmpty { composing.toString() }
        engine.recordSelection(fullPy, finalText, lastCommitted)
        commitTextAndClear(finalText, trackPrediction = true)
    }

    private fun updateCandidates() {
        if (!::candidateBar.isInitialized) return
        updateTopBarButtons()
        candidateBar.removeAllViews()
        if (!hasComposing()) {
            val hintText = when (panelMode) {
                PanelMode.FLIRT -> "💘 聊骚模式：点下方弹药，或点 ✕ 返回"
                PanelMode.EMOJI -> "😊 表情与颜文字：点选上屏"
                PanelMode.CLIPBOARD -> "📋 剪贴板历史：点文本粘贴，点「撩」回话"
                PanelMode.KEYBOARD -> null
            }
            if (hintText != null) {
                val hint = TextView(this).apply {
                    text = hintText
                    textSize = 13f
                    setTextColor(0xFF9A9AB0.toInt())
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), 0, dp(8), 0)
                }
                candidateBar.addView(hint, LinearLayout.LayoutParams(-2, -1))
                return
            }

            // 键盘空闲态：提供「模糊音」快捷开关 + 选词后下一词联想
            val fuzzyOn = engine.fuzzyPinyin
            candidateBar.addView(
                candButton(
                    label = if (fuzzyOn) "模糊:开" else "模糊:关",
                    textColor = if (fuzzyOn) 0xFFFFD700.toInt() else 0xFF8E8EA8.toInt()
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

            if (lastCommitted.isNotEmpty()) {
                val preds = engine.nextWordPredictions(lastCommitted)
                for (p in preds) {
                    candidateBar.addView(
                        candButton(p, textColor = 0xFFEFEFEF.toInt()) {
                            engine.recordSelection("", p, lastCommitted)
                            commitTextAndClear(p, trackPrediction = true)
                        }
                    )
                }
            }
            candidateScroll.post { candidateScroll.scrollTo(0, 0) }
            return
        }

        val rawDisplay = selectedPrefix.toString() + composing.toString()
        // 组合原文预览（点击可直接上屏当前组合原文）
        candidateBar.addView(
            candButton(rawDisplay, textColor = 0xFF7DD3FC.toInt()) {
                commitTextAndClear(rawDisplay, trackPrediction = false)
            }
        )

        if (composing.isNotEmpty()) {
            val cands = engine.candidatesWithSpan(composing.toString())
            for (c in cands) {
                candidateBar.addView(candButton(c.text) { selectCandidate(c) })
            }
        }
        candidateScroll.post { candidateScroll.scrollTo(0, 0) }
    }

    private fun candButton(
        label: String,
        textColor: Int = 0xFFEFEFEF.toInt(),
        click: () -> Unit
    ) = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = 16f
        setTextColor(textColor)
        background = makeKeyBg(0x00000000, 0xFF33334D.toInt())
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        gravity = Gravity.CENTER
        includeFontPadding = false
        setPadding(dp(10), 0, dp(10), 0)
        layoutParams = LinearLayout.LayoutParams(-2, -1)
        setOnClickListener { click() }
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        stopBackspaceRepeat()
        cancelLongPress()
        dismissKeyPopup()
        composing.clear()
        selectedPrefix.clear()
        sessionPinyin.clear()
        lastCommitted = ""
        lastContext = ""
        if (panelMode != PanelMode.KEYBOARD && ::keysArea.isInitialized) {
            panelMode = PanelMode.KEYBOARD
            buildKeyboard()
        }
        updateTopBarButtons()
        updateCandidates()
    }

    override fun onFinishInput() {
        super.onFinishInput()
        stopBackspaceRepeat()
        cancelLongPress()
        dismissKeyPopup()
        composing.clear()
        selectedPrefix.clear()
        sessionPinyin.clear()
        lastCommitted = ""
        updateCandidates()
    }

    override fun onDestroy() {
        stopBackspaceRepeat()
        cancelLongPress()
        dismissKeyPopup()
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipListener?.let { cm.removePrimaryClipChangedListener(it) }
            clipListener = null
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }
}
