package com.flirty.ime

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.BitmapFactory
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.inputmethodservice.InputMethodService
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.InputType
import android.text.SpannableString
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import kotlin.math.abs

/** 智撩输入法：拼音键盘 + 聊骚模式。 */
internal enum class PanelMode { KEYBOARD, FLIRT, EMOJI, CLIPBOARD, CANDIDATES, EDIT, VOICE }
internal enum class FlirtTab { REPLY, WRITE, PHRASES }

class KeyboardService : InputMethodService() {

    internal lateinit var engine: PinyinEngine
    internal lateinit var strokeEngine: StrokeEngine
    private lateinit var rootView: LinearLayout
    internal lateinit var candidateBar: LinearLayout
    internal lateinit var candidateScroll: HorizontalScrollView
    /** 组合拼音行容器（左对齐拼音 + 编辑态分词符 ' + 右侧收起键盘 ⌨）：点按/拖动拼音直接定位光标。 */
    internal lateinit var pinyinRow: LinearLayout
    internal lateinit var pinyinLine: TextView
    internal lateinit var pinyinSepBtn: Button
    internal lateinit var pinyinHideBtn: Button
    internal lateinit var pinyinDivider: View
    internal var pinyinEditing = false
    internal lateinit var keysArea: LinearLayout
    internal fun isCandidateBarReady(): Boolean = ::candidateBar.isInitialized
    internal fun isKeysAreaReady(): Boolean = ::keysArea.isInitialized

    internal enum class ShiftState { OFF, ONCE, LOCKED }
    internal enum class InputLayout(val prefValue: String, val label: String) {
        QWERTY("qwerty", "26键全拼"),
        T9("t9", "9键九宫格"),
        STROKE("stroke", "五笔画");

        companion object {
            fun fromPref(v: String?, legacyT9: Boolean): InputLayout = when (v) {
                "t9" -> T9
                "stroke" -> STROKE
                "qwerty" -> QWERTY
                else -> if (legacyT9) T9 else QWERTY
            }
        }
    }

    internal val mainHandler = Handler(Looper.getMainLooper())
    internal val composing = StringBuilder()
    internal val selectedPrefix = StringBuilder()
    internal val selectedPrefixSimp = StringBuilder()
    internal val sessionPinyin = StringBuilder()
    internal var sessionDirty = false
    internal var prevCommitted = ""
    internal var lastCommitted = ""
        set(value) {
            field = value
            if (value.isEmpty()) prevCommitted = ""
        }
    internal var voiceLangOverride = ""
    internal var panelMode = PanelMode.KEYBOARD
    internal var lastContext = ""
    internal var englishMode = false
    private var numberMode = false
    private var symbolMode = false
    private var symbolPage: Int = 0
    internal var inputLayout = InputLayout.QWERTY
    internal val t9Mode: Boolean get() = inputLayout == InputLayout.T9
    internal val strokeMode: Boolean get() = inputLayout == InputLayout.STROKE
    internal val t9LockedSyls = ArrayList<String>(2)
    internal var t9LockedSyl = ""
        set(value) {
            field = value
            if (value.isEmpty()) t9LockedSyls.clear()
        }
    internal var shiftState = ShiftState.OFF
    internal var lastShiftTapTime = 0L
    internal var aiBusy = false
    internal var aiBusyTab: FlirtTab? = null
    internal var aiBusyAction: String = ""
    internal var aiBusyStartedAt: Long = 0L
    internal var aiBusyModel: String = ""
    internal val aiExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "FlirtyAiWorker").apply { isDaemon = true }
    }
    internal val aiRequestSeq = AtomicInteger(0)
    internal var activeAiCancelTag: String? = null
    internal var lastReplyError: String? = null
    internal var lastWriteError: String? = null
    internal var lastPhrasesError: String? = null
    internal var refreshExpandedCandidates: (() -> Unit)? = null
    internal var palette: KeyboardPalette = ThemeColors.DARK
    private var lastOrientation: Int = Configuration.ORIENTATION_UNDEFINED
    private var lastScreenWidthDp: Int = 0
    private var lastScreenHeightDp: Int = 0
    private var lastFontScale: Float = 1f
    private var keyHeightMode: String = "normal"
    internal var oneHandMode: String = "off"
    private var hapticEnabled: Boolean = true
    private var lastBackupRestoredAt: Long = 0L
    internal val recentEmojis = ArrayDeque<String>()
    internal var isPasswordField = false
    private var savedNormalEnglishMode = false
    private var autoForcedMode = false
    internal var quickPhrases: Map<String, String> = emptyMap()
    internal var editSelecting = false
    private data class UndoEntry(val text: String, val cursorPos: Int)
    private val undoStack = ArrayDeque<UndoEntry>()
    internal var clipboardFilterMode: String = "all"
    internal var clipboardKeyword: String = ""
    internal var lastSpaceTapTime = 0L
    internal var splitMode: Boolean = false
    internal var ctxAiEnabled: Boolean = false
    internal var shuangpinScheme: ShuangpinScheme = ShuangpinScheme.NONE
    internal var traditionalMode: Boolean = false
    private val recentSymbols = ArrayDeque<String>()
    internal var flirtTab: FlirtTab = FlirtTab.REPLY
    internal var flirtCollapsed = false
    internal var selectedFlirtCat: String = "土味情话"
    internal var lastReplyResults: List<Pair<String, String>> = emptyList()
    internal var lastWriteResults: List<Pair<String, String>> = emptyList()
    internal var lastWriteReplace: Boolean = true
    private var editorSelStart: Int = -1
    private var editorSelEnd: Int = -1
    private var editorCandStart: Int = -1
    private var editorCandEnd: Int = -1
    /** 组合串内光标相对偏移（0..selectedPrefix+composing）；-1 表示未知，退回编辑器上报/末尾。 */
    private var composingCursorRel: Int = -1
    /** 最近一次本端调用 setComposingText 的时间戳（uptimeMillis），用于忽略滞后异步回调导致的误清空。 */
    private var lastComposingSyncAtMs: Long = 0L

    private val pairedPunct: Map<String, String> = mapOf(
        "（" to "（）",
        "“" to "“”",
        "《" to "《》",
        "「" to "「」",
        "【" to "【】",
        "(" to "()",
        "[" to "[]",
        "{" to "{}"
    )

    internal var t9SideBar: LinearLayout? = null
    internal var t9ClearOrBangBtn: Button? = null
    internal var multiTapDigit: Char = '\u0000'
    internal var multiTapIndex: Int = 0
    internal var multiTapRunnable: Runnable? = null

    internal val clipboardHistory = ArrayDeque<String>()
    internal val pinnedClipboard = LinkedHashSet<String>()
    private var lastClipSnapshot: String = ""
    internal var pendingOtpCode: String = ""
    internal var pendingOtpTime: Long = 0L
    private var clipListener: ClipboardManager.OnPrimaryClipChangedListener? = null

    private var backspaceRunnable: Runnable? = null
    private var spaceVoiceRunnable: Runnable? = null
    private var flirtTopBtn: Button? = null
    private var emojiTopBtn: Button? = null
    private var clipTopBtn: Button? = null
    private var expandCandBtn: Button? = null
    private var expandDivider: View? = null
    private var hideTopBtn: Button? = null
    internal var speechRecognizer: SpeechRecognizer? = null
    internal var voiceStatusText: TextView? = null
    internal var voicePartialText: TextView? = null
    internal var voiceLatestPartial: String = ""
    internal var voiceDoneFallbackRunnable: Runnable? = null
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
        palette = ThemeColors.resolvePalette(this)
        lastOrientation = resources.configuration.orientation
        lastScreenWidthDp = resources.configuration.screenWidthDp
        lastScreenHeightDp = resources.configuration.screenHeightDp
        lastFontScale = resources.configuration.fontScale
        quickPhrases = QuickPhrases.load(this)
        val prefs = getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
        keyHeightMode = prefs.getString("key_height", "normal") ?: "normal"
        oneHandMode = prefs.getString("one_hand_mode", "off") ?: "off"
        hapticEnabled = prefs.getBoolean("haptic_enabled", true)
        splitMode = prefs.getBoolean("split_keyboard", false)
        ctxAiEnabled = prefs.getBoolean("ctx_ai", false)
        shuangpinScheme = ShuangpinScheme.fromPref(prefs.getString("shuangpin_scheme", "none"))
        traditionalMode = prefs.getBoolean("traditional_mode", false)
        lastBackupRestoredAt = prefs.getLong("backup_restored_at", 0L)
        loadRecentEmojis(prefs.getString("recent_emojis", "").orEmpty())
        loadRecentSymbols(prefs.getString("recent_symbols", "").orEmpty())
        loadPinnedClipboard()
        loadClipboardHistory()
        Thread({ EnglishDict.loadAssets(this) }, "EnglishDictLoader").apply { isDaemon = true }.start()
        EnglishDict.loadUserWords(this)
        inputLayout = InputLayout.fromPref(
            prefs.getString("input_layout", null),
            prefs.getBoolean("layout_t9", false)
        )
        engine = PinyinEngine(this,
            onWordsLoaded = {
                mainHandler.post {
                    if (composing.isNotEmpty() && !strokeMode) updateCandidates()
                }
            },
            onT9Loaded = {
                mainHandler.post {
                    if (composing.isNotEmpty() && t9Mode) updateCandidates()
                }
            }
        )
        strokeEngine = StrokeEngine(this) {
            mainHandler.post {
                if (composing.isNotEmpty() && strokeMode) updateCandidates()
            }
        }
        ScreenReplyBus.onUpdate = {
            mainHandler.post {
                updateTopBarButtons()
                if (panelMode == PanelMode.FLIRT && ::keysArea.isInitialized) {
                    if (ScreenReplyBus.latestReplies.isNotEmpty() || ScreenReplyBus.busy) {
                        flirtTab = FlirtTab.REPLY
                        flirtCollapsed = false
                    }
                    switchPanel(PanelMode.FLIRT)
                }
            }
        }
        ScreenReplyBus.onRequestShowKeyboard = {
            val reopen = Runnable {
                if (ScreenReplyBus.autoOpenFlirt && !isPasswordField && ::keysArea.isInitialized) {
                    flirtTab = FlirtTab.REPLY
                    switchPanel(PanelMode.FLIRT)
                }
                try {
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.P) {
                        requestShowSelf(0)
                    } else {
                        showWindow(true)
                    }
                } catch (_: Throwable) {
                }
            }
            mainHandler.postDelayed(reopen, 280L)
            mainHandler.postDelayed(reopen, 650L)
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

    internal fun vibrate(v: View, type: Int = HapticFeedbackConstants.KEYBOARD_TAP) {
        if (hapticEnabled) {
            v.performHapticFeedback(type)
        }
    }

    private fun loadRecentEmojis(raw: String) {
        recentEmojis.clear()
        if (raw.isBlank()) return
        for (item in raw.split("\u001F")) {
            if (item.isNotEmpty() && item !in recentEmojis) recentEmojis.addLast(item)
            if (recentEmojis.size >= 14) break
        }
    }

    internal fun recordRecentEmoji(emoji: String) {
        if (emoji.isBlank()) return
        recentEmojis.remove(emoji)
        recentEmojis.addFirst(emoji)
        while (recentEmojis.size > 14) recentEmojis.removeLast()
        getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString("recent_emojis", recentEmojis.joinToString("\u001F"))
            .apply()
    }

    private fun loadRecentSymbols(raw: String) {
        recentSymbols.clear()
        if (raw.isBlank()) return
        for (item in raw.split("\u001F")) {
            if (item.isNotEmpty() && item !in recentSymbols) recentSymbols.addLast(item)
            if (recentSymbols.size >= 12) break
        }
    }

    private fun recordRecentSymbol(sym: String) {
        if (sym.isBlank() || sym.length > 4) return
        if (sym.all { it in 'a'..'z' || it in 'A'..'Z' || it in '0'..'9' }) return
        recentSymbols.remove(sym)
        recentSymbols.addFirst(sym)
        while (recentSymbols.size > 12) recentSymbols.removeLast()
        getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString("recent_symbols", recentSymbols.joinToString("\u001F"))
            .apply()
    }

    internal fun maybeTraditional(text: String): String =
        if (traditionalMode) TradConverter.toTraditional(text) else text

    internal fun queryPinyinCandidates(raw: String, limit: Int = 20): List<Candidate> = when {
        t9Mode && !englishMode -> engine.t9CandidatesWithSpan(raw, t9LockedSyl, limit)
        shuangpinScheme != ShuangpinScheme.NONE && !englishMode -> engine.shuangpinCandidatesWithSpan(shuangpinScheme, raw, limit)
        else -> engine.candidatesWithSpan(raw, limit)
    }

    private fun currentEditorCursorPos(): Int {
        if (editorSelStart >= 0 && editorSelEnd >= 0) return minOf(editorSelStart, editorSelEnd)
        return try {
            currentInputConnection?.getExtractedText(ExtractedTextRequest(), 0)?.selectionStart ?: -1
        } catch (_: Throwable) {
            -1
        }
    }

    internal fun pushUndoDeleted(text: String, cursorPos: Int = currentEditorCursorPos()) {
        if (text.isEmpty()) return
        undoStack.addFirst(UndoEntry(text, cursorPos))
        while (undoStack.size > 5) undoStack.removeLast()
    }

    internal fun peekUndoDeleted(): String = undoStack.firstOrNull()?.text.orEmpty()

    internal fun restoreTopUndo() {
        if (undoStack.isEmpty()) return
        val entry = undoStack.removeFirst()
        if (entry.text.isEmpty()) return
        val ic = currentInputConnection
        if (ic != null && entry.cursorPos >= 0) {
            val totalLen = try {
                ic.getExtractedText(ExtractedTextRequest(), 0)?.text?.length ?: -1
            } catch (_: Throwable) {
                -1
            }
            if (totalLen >= 0 && entry.cursorPos <= totalLen) {
                try {
                    ic.setSelection(entry.cursorPos, entry.cursorPos)
                } catch (_: Throwable) {
                }
            }
        }
        commitTextAndClear(entry.text, trackPrediction = false, preserveUndo = true)
    }

    internal fun undoStackSize(): Int = undoStack.size

    internal fun clearUndoStack() {
        undoStack.clear()
    }

    private fun cancelSpaceVoice() {
        spaceVoiceRunnable?.let { mainHandler.removeCallbacks(it) }
        spaceVoiceRunnable = null
    }

    internal fun cancelActiveAiRequest() {
        aiRequestSeq.incrementAndGet()
        activeAiCancelTag?.let { AiClient.cancelRequest(it) }
        activeAiCancelTag = null
        aiBusy = false
        aiBusyTab = null
    }

    private fun loadClipboardHistory() {
        clipboardHistory.clear()
        val raw = getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
            .getString("clipboard_history_json", null) ?: return
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty() && s !in clipboardHistory) clipboardHistory.addLast(s)
                if (clipboardHistory.size >= 30) break
            }
        } catch (_: Throwable) {
        }
    }

    internal fun saveClipboardHistory() {
        val arr = JSONArray()
        for (s in clipboardHistory.take(30)) arr.put(s)
        getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString("clipboard_history_json", arr.toString())
            .apply()
    }

    private fun loadPinnedClipboard() {
        pinnedClipboard.clear()
        val raw = getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
            .getString("clipboard_pinned_json", null) ?: return
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty()) pinnedClipboard.add(s)
            }
        } catch (_: Throwable) {
        }
    }

    internal fun savePinnedClipboard() {
        val arr = JSONArray()
        for (s in pinnedClipboard.take(20)) arr.put(s)
        getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString("clipboard_pinned_json", arr.toString())
            .apply()
    }

    /** 从刚复制的短信/文本中识别 4~8 位数字验证码，供候选栏首位一键填入。 */
    private fun extractOtpCode(text: String): String? {
        val s = text.trim()
        if (s.isEmpty() || s.length > 140) return null
        if (Regex("^\\d{4,8}$").matches(s)) return s
        val hasOtpKeyword = Regex("验证码|校验码|动态码|确认码|安全码|短信码|口令|code|otp|verify|pin", RegexOption.IGNORE_CASE)
            .containsMatchIn(s)
        if (!hasOtpKeyword) return null
        val m = Regex("(?<!\\d)(\\d{4,8})(?!\\d)").find(s) ?: return null
        val code = m.groupValues[1]
        // 排除常见年份误判（如 2025/2026）
        if (code.length == 4 && (code.startsWith("19") || code.startsWith("20"))) {
            val next = Regex("(?<!\\d)(\\d{4,8})(?!\\d)").find(s, m.range.last + 1)
            return next?.groupValues?.get(1)
        }
        return code
    }

    private fun recordClipboardText(text: String) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        clipboardHistory.remove(cleaned)
        clipboardHistory.addFirst(cleaned)
        while (clipboardHistory.size > 30) {
            clipboardHistory.removeLast()
        }
        saveClipboardHistory()
        val otp = extractOtpCode(cleaned)
        if (otp != null) {
            pendingOtpCode = otp
            pendingOtpTime = System.currentTimeMillis()
            mainHandler.post {
                if (!hasComposing() && panelMode == PanelMode.KEYBOARD && ::candidateBar.isInitialized) {
                    updateCandidates()
                }
            }
        }
    }

    internal fun captureCurrentClipboard(): String {
        if (isPasswordField) return ""
        val text = readClipboard().trim()
        if (text.isNotEmpty()) {
            recordClipboardText(text)
            // 当系统剪贴板出现新内容（或尚未有上下文）时自动同步到 lastContext；
            // 若用户刚从剪贴板历史手动点「撩」选中了某条旧记录，而剪贴板未变，则保留手动选择
            if (text != lastClipSnapshot || lastContext.isEmpty()) {
                lastClipSnapshot = text
                lastContext = text
            }
        }
        return text
    }

    private fun topBarButton(
        label: String,
        w: Int,
        textSp: Float = 15f,
        textColor: Int = palette.textPrimary,
        onClick: () -> Unit
    ): Button = Button(this).apply {
        text = label
        isAllCaps = false
        textSize = textSp
        setTextColor(textColor)
        background = makeKeyBg(palette.funcBg, palette.funcPressed)
        setPadding(0, 0, 0, 0)
        minWidth = 0
        minimumWidth = 0
        minHeight = 0
        minimumHeight = 0
        gravity = Gravity.CENTER
        includeFontPadding = false
        layoutParams = LinearLayout.LayoutParams(dp(w), dp(34)).apply {
            setMargins(dp(3), dp(2), dp(3), dp(2))
        }
        setOnClickListener {
            vibrate(this)
            onClick()
        }
    }

    override fun onCreateInputView(): View {
        palette = ThemeColors.resolvePalette(this)
        rootView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.rootBg)
            setPadding(dp(3), dp(4), dp(3), dp(6))
        }

        // 候选栏 + 展开键 + 收起键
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

        // 顶栏统一规格：圆角浅灰底容器；AI 按钮为紫色星芒 + 紫色 AI 字标，其余为彩色 emoji
        val aiSparkle = getDrawable(R.drawable.ic_ai_sparkle)?.mutate()?.apply {
            setBounds(0, 0, dp(14), dp(14))
        }
        val flirtBtn = topBarButton("AI", w = 46, textSp = 13f, textColor = 0xFF7C6CF6.toInt()) {
            switchPanel(if (panelMode == PanelMode.FLIRT) PanelMode.KEYBOARD else PanelMode.FLIRT)
        }.apply {
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(5), 0, dp(5), 0)
            compoundDrawablePadding = dp(2)
            setCompoundDrawablesRelative(aiSparkle, null, null, null)
            tag = aiSparkle
        }
        flirtTopBtn = flirtBtn
        topRow.addView(flirtBtn)

        val emojiBtn = topBarButton("😊", w = 38, textSp = 15f) {
            switchPanel(if (panelMode == PanelMode.EMOJI) PanelMode.KEYBOARD else PanelMode.EMOJI)
        }
        emojiTopBtn = emojiBtn
        topRow.addView(emojiBtn)

        val clipBtn = topBarButton("📋", w = 38, textSp = 15f) {
            switchPanel(if (panelMode == PanelMode.CLIPBOARD) PanelMode.KEYBOARD else PanelMode.CLIPBOARD)
        }
        clipTopBtn = clipBtn
        topRow.addView(clipBtn)

        val csParams = LinearLayout.LayoutParams(0, dp(38), 1f)
        topRow.addView(candidateScroll, csParams)

        val expDiv = View(this).apply {
            setBackgroundColor(palette.funcBg)
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(dp(1).coerceAtLeast(1), dp(18)).apply {
                setMargins(dp(2), 0, dp(2), 0)
            }
        }
        expandDivider = expDiv
        topRow.addView(expDiv)

        val expandBtn = Button(this).apply {
            text = "▾"
            isAllCaps = false
            textSize = 16f
            setTextColor(palette.textAccent)
            background = makeKeyBg(0x00000000, palette.funcPressed)
            setPadding(0, 0, 0, 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            gravity = Gravity.CENTER
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            visibility = View.GONE
            setOnClickListener {
                vibrate(this)
                switchPanel(if (panelMode == PanelMode.CANDIDATES) PanelMode.KEYBOARD else PanelMode.CANDIDATES)
            }
        }
        expandCandBtn = expandBtn
        topRow.addView(expandBtn)

        val hideBtn = Button(this).apply {
            text = "⌨"
            isAllCaps = false
            textSize = 14f
            setTextColor(palette.textHint)
            background = makeKeyBg(0x00000000, palette.funcPressed)
            setPadding(0, 0, 0, 0)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            gravity = Gravity.CENTER
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
            setOnClickListener {
                vibrate(this)
                requestHideSelf(0)
            }
        }
        hideTopBtn = hideBtn
        topRow.addView(hideBtn)

        // 拼音组合行（候选栏上方）：点按/拖动任意字母直接定位光标｜；编辑态露出分词符 '；最右放 ⌨ 收起键盘
        pinyinLine = TextView(this).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            includeFontPadding = false
            isSingleLine = true
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.START
            textSize = 12f
            setTextColor(palette.textHint)
            setPadding(dp(10), 0, dp(6), 0)
            background = makeKeyBg(0x00000000, palette.funcPressed)
            setOnTouchListener { v, ev ->
                val tv = v as TextView
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                        val total = composingTotal()
                        if (total <= 0) return@setOnTouchListener false
                        val enteringShuangpinEdit = !pinyinEditing && !t9Mode && !englishMode &&
                            shuangpinScheme != ShuangpinScheme.NONE
                        val lay = tv.layout
                        val targetRel = if (enteringShuangpinEdit) {
                            // 双拼首次点按时当前展示的是解码全拼，长度与原始键串不同；先切到原始键串末尾再精确定位
                            total
                        } else if (lay != null) {
                            val xInText = (ev.x - tv.totalPaddingLeft).coerceAtLeast(0f)
                            val rawOff = lay.getOffsetForHorizontal(0, xInText)
                            val pipeIdx = tv.text.indexOf('｜')
                            val logical = if (pipeIdx >= 0 && rawOff > pipeIdx) rawOff - 1 else rawOff
                            ComposingCursor.clamp(logical, total)
                        } else {
                            total
                        }
                        val needRefresh = !pinyinEditing || targetRel != composingCursorOffset()
                        if (ev.actionMasked == MotionEvent.ACTION_DOWN) vibrate(tv)
                        pinyinEditing = true
                        if (needRefresh) {
                            placeComposingCursor(targetRel)
                            refreshPinyinStrip()
                        }
                        true
                    }
                    else -> false
                }
            }
        }
        pinyinSepBtn = Button(this).apply {
            text = "'"
            isAllCaps = false
            textSize = 15f
            setTextColor(palette.textGold)
            background = makeKeyBg(0x00000000, palette.funcPressed)
            setPadding(dp(10), 0, dp(10), 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            gravity = Gravity.CENTER
            includeFontPadding = false
            visibility = View.GONE
            setOnClickListener {
                vibrate(this)
                val total = composingTotal()
                val insertRel = ComposingCursor.insertPosition(composingCursorOffset(), selectedPrefix.length, total)
                val compIdx = insertRel - selectedPrefix.length
                if (!ComposingCursor.canInsertApostrophe(composing, compIdx)) return@setOnClickListener
                if (insertRel < total) {
                    composing.insert(compIdx, '\'')
                    if (selectedPrefix.isEmpty() && !sessionDirty && compIdx <= sessionPinyin.length) {
                        sessionPinyin.insert(compIdx, '\'')
                    } else {
                        sessionDirty = true
                    }
                    syncComposingAndPlaceCursor(insertRel + 1)
                } else {
                    composing.append('\'')
                    if (!sessionDirty) sessionPinyin.append('\'')
                    syncComposingToEditor()
                    rememberComposingCursor(composingTotal())
                }
                updateCandidates()
            }
        }
        pinyinHideBtn = Button(this).apply {
            text = "⌨"
            isAllCaps = false
            textSize = 14f
            setTextColor(palette.textHint)
            background = makeKeyBg(0x00000000, palette.funcPressed)
            setPadding(dp(8), 0, dp(8), 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            gravity = Gravity.CENTER
            includeFontPadding = false
            setOnClickListener {
                vibrate(this)
                requestHideSelf(0)
            }
        }
        pinyinRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            addView(pinyinLine, LinearLayout.LayoutParams(0, -1, 1f))
            addView(pinyinSepBtn, LinearLayout.LayoutParams(-2, -1))
            addView(pinyinHideBtn, LinearLayout.LayoutParams(dp(36), -1))
        }
        pinyinDivider = View(this).apply {
            setBackgroundColor(palette.funcBg)
            visibility = View.GONE
        }
        rootView.addView(pinyinRow, LinearLayout.LayoutParams(-1, dp(24)))
        rootView.addView(pinyinDivider, LinearLayout.LayoutParams(-1, 1))
        rootView.addView(topRow, LinearLayout.LayoutParams(-1, dp(38)))

        // 键盘区
        keysArea = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rootView.addView(keysArea, LinearLayout.LayoutParams(-1, -2))
        buildKeyboard()

        updateCandidates()
        return rootView
    }

    internal fun dp(v: Int) = (resources.displayMetrics.density * v).toInt()

    internal fun keyH(): Int {
        val isLand = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val baseDp = when (keyHeightMode) {
            "compact" -> if (isLand) 33 else 42
            "tall" -> if (isLand) 40 else 52
            else -> if (isLand) 36 else 46
        }
        return dp(baseDp)
    }

    internal fun makeKeyBg(normalColor: Int, pressedColor: Int): StateListDrawable {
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

    internal fun openImagePicker() {
        val liveCfg = AiClient.loadConfig(this)
        if (!liveCfg.isConfigured()) {
            Toast.makeText(this, "请先点右上角 ⚙️ 设置填写支持视觉的模型与服务器", Toast.LENGTH_LONG).show()
            return
        }
        if (ScreenReplyBus.busy) {
            Toast.makeText(this, "AI 识图正在处理中，请稍候…", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(this, ImagePickActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION
                )
            }
            startActivity(intent)
        } catch (e: Throwable) {
            logError("openImagePicker", e)
            Toast.makeText(this, "无法打开相册: ${e.message ?: e}", Toast.LENGTH_SHORT).show()
        }
    }

    internal fun openScreenCapture() {
        val liveCfg = AiClient.loadConfig(this)
        if (!liveCfg.isConfigured()) {
            Toast.makeText(this, "请先点右上角 ⚙️ 设置填写支持视觉的模型与服务器", Toast.LENGTH_LONG).show()
            return
        }
        if (ScreenReplyBus.busy) {
            Toast.makeText(this, "截屏 AI 正在处理中，请稍候…", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val intent = Intent(this, ScreenCaptureActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION
                )
            }
            startActivity(intent)
            requestHideSelf(0)
        } catch (e: Throwable) {
            logError("openScreenCapture", e)
            Toast.makeText(this, "无法启动截屏: ${e.message ?: e}", Toast.LENGTH_SHORT).show()
        }
    }

    internal fun openSettings() {
        try {
            val intent = Intent(this, SettingsActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(intent)
            requestHideSelf(0)
        } catch (e: Throwable) {
            logError("openSettings", e)
            Toast.makeText(this, "无法打开设置页: ${e.message ?: e}", Toast.LENGTH_SHORT).show()
        }
    }

    internal fun readCurrentEditorText(): String {
        val ic = currentInputConnection ?: return ""
        val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)?.text?.toString()
        if (!extracted.isNullOrBlank()) return extracted.trim()
        val before = ic.getTextBeforeCursor(200, 0)?.toString().orEmpty()
        val after = ic.getTextAfterCursor(200, 0)?.toString().orEmpty()
        return (before + after).trim()
    }

    internal fun replaceCurrentEditorText(newText: String) {
        val ic = currentInputConnection ?: return
        ic.finishComposingText()
        val extracted = ic.getExtractedText(ExtractedTextRequest(), 0)?.text
        if (extracted != null && extracted.isNotEmpty()) {
            ic.setSelection(0, extracted.length)
            ic.commitText(newText, 1)
        } else {
            val before = ic.getTextBeforeCursor(500, 0)?.length ?: 0
            val after = ic.getTextAfterCursor(500, 0)?.length ?: 0
            if (before > 0 || after > 0) {
                ic.deleteSurroundingText(before, after)
            }
            ic.commitText(newText, 1)
        }
        selectedPrefix.clear()
        selectedPrefixSimp.clear()
        composing.clear()
        sessionPinyin.clear()
        sessionDirty = false
        clearComposingCursor()
        lastCommitted = newText
        updateCandidates()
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

    /** 中/EN 模式按钮文字：当前模式半边黑色（深色主题白色）加粗强调，另一半与斜杠浅灰（"中"=0..1，"/"=1..2，"EN"=2..4）。 */
    internal fun modeLabelSpan(): CharSequence {
        val text = "中/EN"
        val sp = SpannableString(text)
        val activeColor = if (palette.isDark) 0xFFFFFFFF.toInt() else 0xFF111111.toInt()
        val flags = android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        if (englishMode) {
            sp.setSpan(ForegroundColorSpan(palette.textHint), 0, 2, flags)
            sp.setSpan(StyleSpan(android.graphics.Typeface.BOLD), 2, text.length, flags)
            sp.setSpan(ForegroundColorSpan(activeColor), 2, text.length, flags)
        } else {
            sp.setSpan(StyleSpan(android.graphics.Typeface.BOLD), 0, 1, flags)
            sp.setSpan(ForegroundColorSpan(activeColor), 0, 1, flags)
            sp.setSpan(ForegroundColorSpan(palette.textHint), 1, text.length, flags)
        }
        return sp
    }

    internal fun keyButton(
        label: String,
        w: Int = 0,
        isFunc: Boolean = false,
        active: Boolean = false,
        textSp: Float = 18f,
        textColor: Int = palette.textPrimary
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
            active -> makeKeyBg(palette.activeBg, palette.activePressed)
            isFunc -> makeKeyBg(palette.funcBg, palette.funcPressed)
            else -> makeKeyBg(palette.keyBg, palette.keyPressed)
        }
        val p = LinearLayout.LayoutParams(
            if (w > 0) dp(w) else 0,
            keyH()
        ).apply {
            weight = if (w > 0) 0f else 1f
            setMargins(dp(2), dp(3), dp(2), dp(3))
        }
        layoutParams = p
        setOnClickListener {
            vibrate(this)
            try {
                onKey(label)
            } catch (e: Throwable) {
                logError("key:$label", e)
                Toast.makeText(this@KeyboardService, "出错: ${e.message ?: e}", Toast.LENGTH_SHORT).show()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    internal fun backspaceButton(): Button = keyButton("⌫", w = 48, isFunc = true, textSp = 17f).apply {
        setOnClickListener(null)
        var downRawX = 0f
        var lastSwipeX = 0f
        var swiped = false
        var repeated = false
        var deletedOnDown = false
        val swipeBuffer = StringBuilder()

        setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    downRawX = event.rawX
                    lastSwipeX = event.rawX
                    swiped = false
                    repeated = false
                    swipeBuffer.clear()
                    // 组合态禁用左滑删词，按下立即退格；空闲态延后到 UP / 长按连删 / 左滑触发，避免纯左滑多删 1 字
                    if (hasComposing()) {
                        deletedOnDown = true
                        performBackspace()
                    } else {
                        deletedOnDown = false
                    }
                    stopBackspaceRepeat()
                    val r = object : Runnable {
                        override fun run() {
                            if (swiped) return
                            repeated = true
                            performBackspace()
                            mainHandler.postDelayed(this, 65L)
                        }
                    }
                    backspaceRunnable = r
                    mainHandler.postDelayed(r, 380L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!hasComposing() && !repeated) {
                        val movedLeft = downRawX - event.rawX
                        if (!swiped && movedLeft > dp(24)) {
                            swiped = true
                            stopBackspaceRepeat()
                            lastSwipeX = event.rawX
                            vibrate(v, HapticFeedbackConstants.LONG_PRESS)
                            val chunk = deleteWordChunkBeforeCursor()
                            if (chunk.isNotEmpty()) swipeBuffer.insert(0, chunk)
                        } else if (swiped) {
                            while (lastSwipeX - event.rawX >= dp(24)) {
                                lastSwipeX -= dp(24)
                                val chunk = deleteWordChunkBeforeCursor()
                                if (chunk.isNotEmpty()) swipeBuffer.insert(0, chunk)
                            }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    stopBackspaceRepeat()
                    if (swiped && swipeBuffer.isNotEmpty()) {
                        pushUndoDeleted(swipeBuffer.toString(), currentEditorCursorPos())
                        updateCandidates()
                    } else if (!swiped && !repeated && !deletedOnDown) {
                        performBackspace()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    stopBackspaceRepeat()
                    if (swiped && swipeBuffer.isNotEmpty()) {
                        pushUndoDeleted(swipeBuffer.toString(), currentEditorCursorPos())
                        updateCandidates()
                    }
                    true
                }
                else -> false
            }
        }
    }

    /** 左滑退格时按词/标点边界删除前文一小段，返回被删除的文本以便撤销。 */
    private fun deleteWordChunkBeforeCursor(): String {
        val ic = currentInputConnection ?: return ""
        val before = ic.getTextBeforeCursor(24, 0)?.toString().orEmpty()
        if (before.isEmpty()) return ""
        var count = 0
        var i = before.length - 1
        // 先跳过末尾空白
        while (i >= 0 && before[i].isWhitespace()) {
            count++; i--
        }
        if (i >= 0) {
            val isAscii = before[i] in 'a'..'z' || before[i] in 'A'..'Z' || before[i] in '0'..'9'
            if (isAscii) {
                while (i >= 0 && (before[i] in 'a'..'z' || before[i] in 'A'..'Z' || before[i] in '0'..'9')) {
                    count++; i--
                }
            } else {
                // 中文按最多 4 字或遇到标点/空白截断
                var taken = 0
                while (i >= 0 && taken < 4 && !before[i].isWhitespace() &&
                    before[i] !in "，。？！、；：,.?!;:\n"
                ) {
                    count++; taken++; i--
                }
                if (count == 0) count = 1
            }
        }
        if (count <= 0) count = 1
        val deleted = before.takeLast(count)
        ic.deleteSurroundingText(count, 0)
        return deleted
    }

    internal fun startBackspaceRepeat() {
        stopBackspaceRepeat()
        val r = object : Runnable {
            override fun run() {
                performBackspace()
                mainHandler.postDelayed(this, 65L)
            }
        }
        backspaceRunnable = r
        mainHandler.postDelayed(r, 380L)
    }

    internal fun stopBackspaceRepeat() {
        backspaceRunnable?.let { mainHandler.removeCallbacks(it) }
        backspaceRunnable = null
    }

    internal fun hasComposing(): Boolean = composing.isNotEmpty() || selectedPrefix.isNotEmpty()

    internal fun composingTotal(): Int = selectedPrefix.length + composing.length

    internal fun rememberComposingCursor(rel: Int) {
        val total = composingTotal()
        composingCursorRel = if (total == 0) -1 else ComposingCursor.clamp(rel, total)
    }

    internal fun clearComposingCursor() {
        composingCursorRel = -1
    }

    /**
     * 返回光标在当前组合串（selectedPrefix + composing）中的相对偏移。
     * 优先用内部记录（插入/退格/方向键后立即更新，不等编辑器异步回报），
     * 其次用 onUpdateSelection 的候选区上报，最后退回末尾。
     */
    internal fun composingCursorOffset(): Int {
        val total = composingTotal()
        if (total == 0) return 0
        if (composingCursorRel in 0..total) return composingCursorRel
        if (
            !strokeMode &&
            editorCandStart >= 0 &&
            editorCandEnd >= editorCandStart &&
            editorCandEnd - editorCandStart == total &&
            editorSelStart == editorSelEnd &&
            editorSelStart in editorCandStart..editorCandEnd
        ) {
            val rel = editorSelStart - editorCandStart
            composingCursorRel = rel
            return rel
        }
        return total
    }

    /**
     * 把光标放到组合串的相对位置（夹紧在组合区内），并同步编辑器选区。
     * @param afterSync 为 true 表示刚调用完 setComposingText（editorCandEnd 尚未收到异步回调），
     *                  此时只要 editorCandStart >= 0 即可直接以 editorCandStart + target 定位，避免光标跳回末尾。
     */
    private fun placeComposingCursor(rel: Int, afterSync: Boolean = false): Boolean {
        val total = composingTotal()
        if (total == 0) {
            clearComposingCursor()
            return false
        }
        val target = ComposingCursor.clamp(rel, total)
        composingCursorRel = target
        if (editorCandStart < 0) return false
        if (!afterSync && editorCandEnd - editorCandStart != total) return false
        val pos = editorCandStart + target
        val moved = try {
            currentInputConnection?.setSelection(pos, pos)
        } catch (_: Throwable) {
            false
        }
        if (moved == true) {
            editorSelStart = pos
            editorSelEnd = pos
            editorCandEnd = editorCandStart + total
        }
        return moved == true
    }

    /** 原子化同步组合文本并把光标定位到相对偏移 targetRel（防止 setComposingText 把光标重置到末尾）。 */
    internal fun syncComposingAndPlaceCursor(targetRel: Int) {
        val ic = currentInputConnection
        val total = composingTotal()
        val clamped = ComposingCursor.clamp(targetRel, total)
        composingCursorRel = if (total == 0) -1 else clamped
        if (ic == null) return
        ic.beginBatchEdit()
        try {
            syncComposingToEditor()
            if (total > 0 && editorCandStart >= 0 && clamped < total) {
                val pos = editorCandStart + clamped
                val moved = try {
                    ic.setSelection(pos, pos)
                } catch (_: Throwable) {
                    false
                }
                if (moved) {
                    editorSelStart = pos
                    editorSelEnd = pos
                    editorCandEnd = editorCandStart + total
                }
            }
        } finally {
            ic.endBatchEdit()
        }
    }

    /** 在组合区内移动光标（不越出拼音区）；无组合时返回 false。 */
    internal fun moveComposingCursor(delta: Int): Boolean {
        if (!hasComposing() || strokeMode || delta == 0) return false
        val total = composingTotal()
        val newRel = ComposingCursor.move(composingCursorOffset(), delta, total)
        if (editorCandStart >= 0 && editorCandEnd - editorCandStart == total) {
            placeComposingCursor(newRel)
            if (pinyinEditing) refreshPinyinStrip()
            return true
        }
        // 编辑器尚未回报候选区：只发方向键让编辑器移动，相对偏移等 onUpdateSelection 回报后再记，
        // 避免预记的 rel 与编辑器真实光标位置错位
        sendKeyDownUp(if (delta > 0) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT)
        return true
    }

    internal fun performBackspace() {
        when {
            composing.isNotEmpty() -> {
                // 优先按 onUpdateSelection 追踪的组合区相对光标位置删除（如 che|shi 删 e），默认删末尾
                val total = selectedPrefix.length + composing.length
                val relCursor = composingCursorOffset()
                if (relCursor == 0) {
                    // 光标位于组合串最前：删除组合串之前的正文字符
                    sendKeyDownUp(KeyEvent.KEYCODE_DEL)
                    return
                }
                val delIdx = relCursor - 1
                if (delIdx < selectedPrefix.length) {
                    selectedPrefix.deleteCharAt(delIdx)
                    if (delIdx < selectedPrefixSimp.length) selectedPrefixSimp.deleteCharAt(delIdx)
                    sessionDirty = true
                    if (selectedPrefix.isEmpty()) {
                        selectedPrefixSimp.clear()
                        sessionPinyin.clear()
                    }
                } else {
                    val compIdx = delIdx - selectedPrefix.length
                    composing.deleteCharAt(compIdx)
                    if (selectedPrefix.isEmpty() && !sessionDirty && compIdx < sessionPinyin.length) {
                        sessionPinyin.deleteCharAt(compIdx)
                    } else if (!sessionDirty && compIdx == composing.length && sessionPinyin.isNotEmpty()) {
                        sessionPinyin.deleteCharAt(sessionPinyin.length - 1)
                    } else {
                        sessionDirty = true
                    }
                }
                if (t9Mode && !englishMode) {
                    reconcileT9Lock()
                } else if (t9LockedSyl.isNotEmpty() && composing.length < t9LockedSyl.length) {
                    t9LockedSyl = ""
                }
                // 原子同步组合串并将光标停留在删除处（删除前一字）以便连续退格
                syncComposingAndPlaceCursor(ComposingCursor.cursorAfterDelete(delIdx, composingTotal()))
                updateT9SideBar()
                updateCandidates()
                if (panelMode == PanelMode.CANDIDATES) {
                    if (hasComposing()) refreshExpandedCandidates?.invoke() else switchPanel(PanelMode.KEYBOARD)
                }
            }
            selectedPrefix.isNotEmpty() -> {
                // 光标在已选汉字区内时删光标前一字（光标停在删除处），否则删末尾；光标在最前删正文
                val relCursor = composingCursorOffset()
                if (relCursor == 0) {
                    sendKeyDownUp(KeyEvent.KEYCODE_DEL)
                    return
                }
                val delIdx = if (relCursor < selectedPrefix.length) relCursor - 1
                    else selectedPrefix.length - 1
                selectedPrefix.deleteCharAt(delIdx)
                if (delIdx < selectedPrefixSimp.length) {
                    selectedPrefixSimp.deleteCharAt(delIdx)
                }
                sessionDirty = true
                if (selectedPrefix.isEmpty()) {
                    selectedPrefixSimp.clear()
                    sessionPinyin.clear()
                    sessionDirty = false
                }
                syncComposingAndPlaceCursor(ComposingCursor.cursorAfterDelete(delIdx, composingTotal()))
                updateT9SideBar()
                updateCandidates()
                if (panelMode == PanelMode.CANDIDATES) {
                    if (hasComposing()) refreshExpandedCandidates?.invoke() else switchPanel(PanelMode.KEYBOARD)
                }
            }
            else -> {
                cancelMultiTap(commit = false)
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

    internal fun sendNavKey(keyCode: Int) {
        val ic = currentInputConnection ?: return
        if (editSelecting) {
            val now = System.currentTimeMillis()
            ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0, KeyEvent.META_SHIFT_ON))
            ic.sendKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0, KeyEvent.META_SHIFT_ON))
        } else {
            sendKeyDownUp(keyCode)
        }
    }

    internal fun handleEnter() {
        cancelMultiTap(commit = true)
        if (hasComposing()) {
            // 回车：26 键未选汉字时直接上屏拼音原文，已选一段或其它模式走首选
            commitUnselected(isEnter = true)
            return
        }
        if (lastCommitted.isNotEmpty() || undoStack.isNotEmpty()) {
            lastCommitted = ""
            clearUndoStack()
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
            if (englishMode && !isPasswordField && !numberMode && !symbolMode && shiftState == ShiftState.OFF) {
                shiftState = ShiftState.ONCE
                buildKeyboard()
            }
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
                    setColor(palette.popupHighlight)
                    cornerRadius = radius
                }
                tv.setTextColor(0xFFFFFFFF.toInt())
            } else {
                tv.background = null
                tv.setTextColor(palette.popupText)
            }
        }
    }

    private fun showKeyPopup(anchor: View, options: List<String>, defaultIndex: Int = 0) {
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
                setColor(palette.popupBg)
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), palette.popupStroke)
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
        highlightPopupItem(defaultIndex)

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
        if (isPasswordField || label.isEmpty() || !::rootView.isInitialized) return
        dismissKeyPopup()

        val bubbleW = dp(48)
        val bubbleH = dp(52)
        val tv = TextView(this).apply {
            text = label
            textSize = 24f
            setTextColor(palette.textPrimary)
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = GradientDrawable().apply {
                setColor(palette.bubbleBg)
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), palette.bubbleStroke)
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
    internal fun attachLongPressTouch(
        view: View,
        previewLabel: String,
        optionsProvider: () -> List<String>,
        defaultIndex: Int = 0,
        swipeUpLabel: String? = null,
        onSwipeUp: (() -> Unit)? = null,
        onTap: () -> Unit,
        onLongPressChosen: (String) -> Unit
    ) {
        var downRawX = 0f
        var downRawY = 0f
        var lastRawX = 0f
        var popupOpenRawX = 0f
        var popupShown = false
        var popupDragged = false
        var swipedUp = false
        var cancelled = false

        view.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    vibrate(v)
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastRawX = event.rawX
                    popupShown = false
                    popupDragged = false
                    swipedUp = false
                    cancelled = false
                    cancelLongPress()
                    showPreviewBubble(v, previewLabel)
                    val r = Runnable {
                        if (cancelled || swipedUp) return@Runnable
                        popupShown = true
                        popupDragged = false
                        popupOpenRawX = lastRawX
                        vibrate(v, HapticFeedbackConstants.LONG_PRESS)
                        showKeyPopup(v, optionsProvider(), defaultIndex)
                    }
                    longPressRunnable = r
                    mainHandler.postDelayed(r, 320L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    lastRawX = event.rawX
                    if (popupShown) {
                        if (!popupDragged && abs(event.rawX - popupOpenRawX) > dp(10)) {
                            popupDragged = true
                        }
                        if (popupDragged) {
                            updatePopupSelection(event.rawX)
                        }
                    } else if (!cancelled && !swipedUp && onSwipeUp != null &&
                        (downRawY - event.rawY) > dp(22) && abs(event.rawX - downRawX) < dp(28)
                    ) {
                        // 向上轻滑：直接切换预览为角标符号/数字，松手即上屏
                        swipedUp = true
                        cancelLongPress()
                        vibrate(v)
                        if (!swipeUpLabel.isNullOrEmpty()) {
                            showPreviewBubble(v, swipeUpLabel)
                        }
                    } else if (!cancelled && !swipedUp && (abs(event.rawX - downRawX) > dp(28) || abs(event.rawY - downRawY) > dp(28))) {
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
                    } else if (swipedUp && onSwipeUp != null) {
                        dismissKeyPopup()
                        onSwipeUp()
                    } else {
                        dismissKeyPopup()
                        if (!cancelled) onTap()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    cancelled = true
                    swipedUp = false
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
            background = makeKeyBg(palette.keyBg, palette.keyPressed)
            layoutParams = LinearLayout.LayoutParams(0, keyH(), 1f).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
        }

        if (hint.isNotEmpty()) {
            container.addView(
                TextView(this).apply {
                    text = hint
                    textSize = 9.5f
                    setTextColor(palette.textHint)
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
                setTextColor(palette.textPrimary)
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
                    add(lowerCh.uppercase())
                    if (hint.isNotEmpty()) add(hint)
                    add(lowerCh.toString())
                }
            },
            defaultIndex = if (hint.isNotEmpty()) 1 else 0,
            swipeUpLabel = hint.ifEmpty { null },
            onSwipeUp = if (hint.isNotEmpty()) {
                {
                    try {
                        if (hasComposing()) commitUnselected()
                        commitSmartPunctOrText(hint)
                        if (shiftState == ShiftState.ONCE) {
                            shiftState = ShiftState.OFF
                            buildKeyboard()
                        }
                    } catch (e: Throwable) {
                        logError("swipeup:$hint", e)
                    }
                }
            } else null,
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
                    if (hasComposing()) commitUnselected()
                    commitSmartPunctOrText(chosen)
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

    internal fun updateTopBarButtons(hasActivePredictions: Boolean = activePredictionWords().isNotEmpty()) {
        // 组合态与有效联想态隐藏顶栏图标，候选栏整行让给候选词；无联想词时保留顶栏图标
        val showToolIcons = !hasComposing() && !hasActivePredictions
        flirtTopBtn?.apply {
            // 非组合态（含空闲与联想态）及 AI 面板打开时保持 AI 按钮可见，兼顾一键唤起与未读角标；仅打字组合态隐藏
            visibility = if (!hasComposing() || panelMode == PanelMode.FLIRT) View.VISIBLE else View.GONE
            text = when {
                panelMode == PanelMode.FLIRT -> "✕"
                ScreenReplyBus.busy -> "⏳"
                ScreenReplyBus.unread && ScreenReplyBus.latestReplies.isNotEmpty() -> "AI·${ScreenReplyBus.latestReplies.size}"
                else -> "AI"
            }
            val showSparkle = panelMode != PanelMode.FLIRT && !ScreenReplyBus.busy
            val sparkle = if (showSparkle) tag as? android.graphics.drawable.Drawable else null
            setCompoundDrawablesRelative(sparkle, null, null, null)
            setTextColor(if (ScreenReplyBus.unread && panelMode != PanelMode.FLIRT) palette.textGold else 0xFF7C6CF6.toInt())
            background = if (panelMode == PanelMode.FLIRT) {
                makeKeyBg(palette.activeBg, palette.activePressed)
            } else {
                makeKeyBg(palette.funcBg, palette.funcPressed)
            }
        }
        emojiTopBtn?.apply {
            visibility = if (showToolIcons) View.VISIBLE else View.GONE
            background = if (panelMode == PanelMode.EMOJI) {
                makeKeyBg(palette.activeBg, palette.activePressed)
            } else {
                makeKeyBg(palette.funcBg, palette.funcPressed)
            }
        }
        clipTopBtn?.apply {
            visibility = if (showToolIcons) View.VISIBLE else View.GONE
            background = if (panelMode == PanelMode.CLIPBOARD) {
                makeKeyBg(palette.activeBg, palette.activePressed)
            } else {
                makeKeyBg(palette.funcBg, palette.funcPressed)
            }
        }
        expandDivider?.apply {
            visibility = if (hasComposing()) View.VISIBLE else View.GONE
            setBackgroundColor(palette.funcBg)
        }
        expandCandBtn?.apply {
            visibility = if (hasComposing()) View.VISIBLE else View.GONE
            text = if (panelMode == PanelMode.CANDIDATES) "▴" else "▾"
            setTextColor(palette.textAccent)
            background = if (panelMode == PanelMode.CANDIDATES) {
                makeKeyBg(palette.activeBg, palette.activePressed)
            } else {
                makeKeyBg(0x00000000, palette.funcPressed)
            }
        }
        hideTopBtn?.apply {
            // 右侧单按钮互斥：打字态显示展开候选 ▾，空闲态显示收起键盘 ▼，避免两个下箭头并排混淆
            visibility = if (hasComposing()) View.GONE else View.VISIBLE
            setTextColor(palette.textHint)
            background = makeKeyBg(0x00000000, palette.funcPressed)
        }
    }

    internal fun switchPanel(target: PanelMode) {
        val keepComposing = (target == PanelMode.CANDIDATES) ||
            (panelMode == PanelMode.CANDIDATES && target == PanelMode.KEYBOARD)
        if (!keepComposing && hasComposing()) commitPinyin()
        if (target != PanelMode.VOICE) {
            stopVoiceRecognition()
            voiceStatusText = null
            voicePartialText = null
        }
        if (target != PanelMode.EDIT) editSelecting = false
        if (target != PanelMode.CANDIDATES) refreshExpandedCandidates = null
        stopBackspaceRepeat()
        cancelSpaceVoice()
        cancelLongPress()
        dismissKeyPopup()
        val targetHeight = keysArea.height.takeIf { it >= dp(160) } ?: dp(216)
        panelMode = target
        when (target) {
            PanelMode.KEYBOARD -> buildKeyboard()
            PanelMode.FLIRT -> {
                captureCurrentClipboard()
                if (ScreenReplyBus.busy || ScreenReplyBus.unread || ScreenReplyBus.autoOpenFlirt) {
                    flirtTab = FlirtTab.REPLY
                }
                if (flirtTab == FlirtTab.REPLY && !ScreenReplyBus.busy) {
                    ScreenReplyBus.unread = false
                    ScreenReplyBus.autoOpenFlirt = false
                }
                keysArea.removeAllViews()
                keysArea.addView(buildFlirtPanel(targetHeight))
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
            PanelMode.CANDIDATES -> {
                keysArea.removeAllViews()
                keysArea.addView(buildExpandedCandidatesPanel(targetHeight))
            }
            PanelMode.EDIT -> {
                editSelecting = false
                keysArea.removeAllViews()
                keysArea.addView(buildEditPanel(targetHeight))
            }
            PanelMode.VOICE -> {
                keysArea.removeAllViews()
                keysArea.addView(buildVoicePanel(targetHeight))
            }
        }
        updateTopBarButtons()
        updateCandidates()
    }

    // 语音输入逻辑已拆分至 VoiceInput.kt

    private fun punctKeyView(primary: String, alt: String, w: Int = 36): View {
        val btn = TextView(this).apply {
            text = primary
            textSize = 18f
            setTextColor(palette.textPrimary)
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = makeKeyBg(palette.keyBg, palette.keyPressed)
            layoutParams = LinearLayout.LayoutParams(dp(w), keyH()).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
        }

        attachLongPressTouch(
            view = btn,
            previewLabel = primary,
            optionsProvider = { listOf(alt, primary) },
            onTap = {
                cancelMultiTap(commit = true)
                if (hasComposing()) commitUnselected()
                val out = if (primary == "。" && isAfterDigit()) "." else primary
                commitTextAndClear(out, trackPrediction = false)
            },
            onLongPressChosen = { chosen ->
                cancelMultiTap(commit = true)
                if (hasComposing()) commitUnselected()
                commitTextAndClear(chosen, trackPrediction = false)
            }
        )
        return btn
    }

    /** 构建空格键右下角极简浅灰单色麦克风角标（随主题色着色，不抢主文字居中视觉）。 */
    private fun micCornerBadge(sizeDp: Int = 12): android.widget.ImageView =
        android.widget.ImageView(this).apply {
            val icon = getDrawable(R.drawable.ic_mic)?.mutate()?.apply {
                setTint(palette.textHint)
            }
            setImageDrawable(icon)
            alpha = 0.72f
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            visibility = if (isPasswordField) View.GONE else View.VISIBLE
            layoutParams = FrameLayout.LayoutParams(
                dp(sizeDp),
                dp(sizeDp),
                Gravity.END or Gravity.BOTTOM
            ).apply {
                setMargins(0, 0, dp(5), dp(4))
            }
        }

    @SuppressLint("ClickableViewAccessibility")
    private fun spaceKeyView(): View {
        val container = FrameLayout(this).apply {
            background = makeKeyBg(palette.keyBg, palette.keyPressed)
            layoutParams = LinearLayout.LayoutParams(0, keyH(), 1f).apply {
                setMargins(dp(3), dp(3), dp(3), dp(3))
            }
        }
        val labelTv = TextView(this).apply {
            text = "空格"
            textSize = 14f
            setTextColor(palette.textPrimary)
            gravity = Gravity.CENTER
            includeFontPadding = false
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }
        val micBadge = micCornerBadge(sizeDp = 12)
        container.addView(labelTv)
        container.addView(micBadge)

        val triggerSlop = dp(14).toFloat()
        val stepPx = dp(12).toFloat().coerceAtLeast(1f)
        var downRawX = 0f
        var lastCursorX = 0f
        var draggingCursor = false
        var voiceTriggered = false

        container.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    v.isPressed = true
                    downRawX = event.rawX
                    lastCursorX = event.rawX
                    draggingCursor = false
                    voiceTriggered = false
                    cancelSpaceVoice()
                    if (!hasComposing() && !isPasswordField) {
                        val r = Runnable {
                            if (!draggingCursor) {
                                voiceTriggered = true
                                v.isPressed = false
                                vibrate(v, HapticFeedbackConstants.LONG_PRESS)
                                startVoiceInput()
                            }
                        }
                        spaceVoiceRunnable = r
                        mainHandler.postDelayed(r, 450L)
                    }
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!voiceTriggered) {
                        if (!draggingCursor && abs(event.rawX - downRawX) >= triggerSlop) {
                            cancelSpaceVoice()
                            draggingCursor = true
                            lastCursorX = event.rawX
                            labelTv.text = "◀ 光标 ▶"
                            micBadge.visibility = View.GONE
                            vibrate(v)
                        }
                        if (draggingCursor) {
                            var dx = event.rawX - lastCursorX
                            while (dx >= stepPx) {
                                // 组合态把光标夹在拼音区内移动，空闲态移动正文光标
                                if (!hasComposing() || !moveComposingCursor(1)) {
                                    sendKeyDownUp(KeyEvent.KEYCODE_DPAD_RIGHT)
                                }
                                lastCursorX += stepPx
                                dx = event.rawX - lastCursorX
                            }
                            while (dx <= -stepPx) {
                                if (!hasComposing() || !moveComposingCursor(-1)) {
                                    sendKeyDownUp(KeyEvent.KEYCODE_DPAD_LEFT)
                                }
                                lastCursorX -= stepPx
                                dx = event.rawX - lastCursorX
                            }
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    v.isPressed = false
                    cancelSpaceVoice()
                    if (draggingCursor) {
                        labelTv.text = "空格"
                        if (!isPasswordField) micBadge.visibility = View.VISIBLE
                        draggingCursor = false
                    } else if (!voiceTriggered) {
                        onKey("空格")
                    }
                    voiceTriggered = false
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.isPressed = false
                    cancelSpaceVoice()
                    voiceTriggered = false
                    if (draggingCursor) {
                        labelTv.text = "空格"
                        if (!isPasswordField) micBadge.visibility = View.VISIBLE
                        draggingCursor = false
                    }
                    true
                }
                else -> false
            }
        }
        return container
    }

    internal fun switchInputLayout(target: InputLayout, enableEnglish: Boolean? = null) {
        if (hasComposing()) commitPinyin()
        cancelMultiTap(commit = true)
        inputLayout = target
        if (enableEnglish != null) englishMode = enableEnglish
        t9LockedSyl = ""
        numberMode = false
        symbolMode = false
        getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
            .edit()
            .putString("input_layout", target.prefValue)
            .putBoolean("layout_t9", target == InputLayout.T9)
            .apply()
        if (target == InputLayout.T9) engine.preloadT9Index()
        buildKeyboard()
        updateCandidates()
        Toast.makeText(this, "已切换为${target.label}", Toast.LENGTH_SHORT).show()
    }

    // 九宫格（T9）布局逻辑已拆分至 T9Layout.kt

    /** 五笔画输入法 5列×4行 布局（对齐参考图，右下角「发送」跨两行）。 */
    private fun buildStrokeKeyboard() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // 左列（56dp）：123 / #@¥ / ABC / 😊
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(56), -2)
        }
        leftCol.addView(keyButton("123", w = 0, isFunc = true, textSp = 15f).apply {
            layoutParams = LinearLayout.LayoutParams(-1, keyH()).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
            setOnClickListener {
                vibrate(this)
                if (hasComposing()) commitPinyin()
                numberMode = true
                symbolMode = false
                buildKeyboard()
            }
        })
        leftCol.addView(keyButton("#@¥", w = 0, isFunc = true, textSp = 14f).apply {
            layoutParams = LinearLayout.LayoutParams(-1, keyH()).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
            setOnClickListener {
                vibrate(this)
                if (hasComposing()) commitPinyin()
                symbolMode = true
                numberMode = false
                buildKeyboard()
            }
        })
        leftCol.addView(keyButton("ABC", w = 0, isFunc = true, textSp = 14f).apply {
            layoutParams = LinearLayout.LayoutParams(-1, keyH()).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
            setOnClickListener {
                vibrate(this)
                switchInputLayout(InputLayout.QWERTY, enableEnglish = true)
            }
        })
        leftCol.addView(keyButton("😊", w = 0, isFunc = true, textSp = 18f).apply {
            layoutParams = LinearLayout.LayoutParams(-1, keyH()).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
            setOnClickListener {
                vibrate(this)
                switchPanel(PanelMode.EMOJI)
            }
        })
        body.addView(leftCol)

        // 中间 3 列（weight 1）：
        // 行1：一 丨 丿
        // 行2：丶 ┐ *
        // 行3：， 。 ?!、
        // 行4：空格（支持滑动移光标）
        val centerCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }

        fun strokeKey(display: String, code: Char): View = keyButton(
            label = display,
            w = 0,
            isFunc = false,
            textSp = 22f
        ).apply {
            setOnClickListener {
                vibrate(this)
                composing.append(code)
                syncComposingToEditor()
                rememberComposingCursor(composingTotal())
                updateCandidates()
            }
        }

        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row1.addView(strokeKey("一", '1'))
        row1.addView(strokeKey("丨", '2'))
        row1.addView(strokeKey("丿", '3'))
        centerCol.addView(row1, LinearLayout.LayoutParams(-1, -2))

        val row2 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row2.addView(strokeKey("丶", '4'))
        row2.addView(strokeKey("┐", '5'))
        row2.addView(strokeKey("*", '*'))
        centerCol.addView(row2, LinearLayout.LayoutParams(-1, -2))

        val row3 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row3.addView(punctKeyView("，", ",", w = 0).apply {
            layoutParams = LinearLayout.LayoutParams(0, keyH(), 1f).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
        })
        row3.addView(punctKeyView("。", ".", w = 0).apply {
            layoutParams = LinearLayout.LayoutParams(0, keyH(), 1f).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
        })
        val multiPunct = TextView(this).apply {
            text = "?!、"
            textSize = 16f
            setTextColor(palette.textPrimary)
            gravity = Gravity.CENTER
            includeFontPadding = false
            background = makeKeyBg(palette.keyBg, palette.keyPressed)
            layoutParams = LinearLayout.LayoutParams(0, keyH(), 1f).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
        }
        attachLongPressTouch(
            view = multiPunct,
            previewLabel = "？",
            optionsProvider = { listOf("！", "？", "、") },
            defaultIndex = 1,
            onTap = {
                if (hasComposing()) commitUnselected()
                commitTextAndClear("？", trackPrediction = false)
            },
            onLongPressChosen = { chosen ->
                if (hasComposing()) commitUnselected()
                commitTextAndClear(chosen, trackPrediction = false)
            }
        )
        row3.addView(multiPunct)
        centerCol.addView(row3, LinearLayout.LayoutParams(-1, -2))

        val row4 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row4.addView(spaceKeyView())
        centerCol.addView(row4, LinearLayout.LayoutParams(-1, -2))
        body.addView(centerCol)

        // 右列（64dp）：⌫ / ^_^ / 发送（跨 2 行）
        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(64), -2)
        }
        rightCol.addView(backspaceButton().apply {
            layoutParams = LinearLayout.LayoutParams(-1, keyH()).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
        })
        rightCol.addView(keyButton("^_^", w = 0, isFunc = true, textSp = 15f).apply {
            layoutParams = LinearLayout.LayoutParams(-1, keyH()).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
            setOnClickListener {
                vibrate(this)
                switchPanel(PanelMode.EMOJI)
            }
        })
        rightCol.addView(keyButton("发送", w = 0, isFunc = true, textSp = 15f).apply {
            layoutParams = LinearLayout.LayoutParams(-1, keyH() * 2 + dp(6)).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
            setOnClickListener {
                vibrate(this)
                handleEnter()
            }
        })
        body.addView(rightCol)

        keysArea.addView(body, LinearLayout.LayoutParams(-1, -2))
    }

    private fun applyOneHandWrapper() {
        if (oneHandMode == "off" || keysArea.childCount == 0) return
        val kbBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 0.84f)
        }
        val children = ArrayList<View>(keysArea.childCount)
        for (i in 0 until keysArea.childCount) children.add(keysArea.getChildAt(i))
        keysArea.removeAllViews()
        for (c in children) kbBox.addView(c)

        val sideStrip = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(0, -1, 0.16f)
            setPadding(dp(2), dp(4), dp(2), dp(4))
        }
        val flipBtn = Button(this).apply {
            text = if (oneHandMode == "right") "◀" else "▶"
            isAllCaps = false
            textSize = 16f
            setTextColor(palette.textAccent)
            background = makeKeyBg(palette.funcBg, palette.funcPressed)
            setPadding(0, 0, 0, 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply {
                setMargins(dp(2), dp(4), dp(2), dp(4))
            }
            setOnClickListener {
                vibrate(this)
                oneHandMode = if (oneHandMode == "right") "left" else "right"
                getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
                    .edit().putString("one_hand_mode", oneHandMode).apply()
                buildKeyboard()
            }
        }
        val fullBtn = Button(this).apply {
            text = "全宽"
            isAllCaps = false
            textSize = 12f
            setTextColor(palette.textPrimary)
            background = makeKeyBg(palette.funcBg, palette.funcPressed)
            setPadding(0, 0, 0, 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply {
                setMargins(dp(2), dp(4), dp(2), dp(4))
            }
            setOnClickListener {
                vibrate(this)
                oneHandMode = "off"
                getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
                    .edit().putString("one_hand_mode", "off").apply()
                buildKeyboard()
                updateCandidates()
            }
        }
        sideStrip.addView(flipBtn)
        sideStrip.addView(fullBtn)

        val hRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        if (oneHandMode == "right") {
            hRow.addView(sideStrip)
            hRow.addView(kbBox)
        } else {
            hRow.addView(kbBox)
            hRow.addView(sideStrip)
        }
        keysArea.addView(hRow, LinearLayout.LayoutParams(-1, -2))
    }

    /** 大号 3×4 九宫格数字键盘（计算器式布局，输验证码/手机号/金额更顺手）。 */
    private fun buildNumberKeyboard() {
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // 左列（54dp）：+ / - / * / /
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(54), -2)
        }
        for (sym in listOf("+", "-", "*", "/")) {
            leftCol.addView(keyButton(sym, w = 0, isFunc = true, textSp = 19f).apply {
                layoutParams = LinearLayout.LayoutParams(-1, keyH()).apply {
                    setMargins(dp(2), dp(3), dp(2), dp(3))
                }
            })
        }
        body.addView(leftCol)

        // 中间 3×4 大号数字区
        val centerCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        val numRows = listOf(
            listOf("1", "2", "3"),
            listOf("4", "5", "6"),
            listOf("7", "8", "9")
        )
        for (row in numRows) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            for (d in row) {
                r.addView(keyButton(d, w = 0, isFunc = false, textSp = 22f))
            }
            centerCol.addView(r, LinearLayout.LayoutParams(-1, -2))
        }
        val row4 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        row4.addView(keyButton("返回", w = 0, isFunc = true, textSp = 14f, textColor = palette.textAccent).apply {
            setOnClickListener {
                vibrate(this)
                numberMode = false
                symbolMode = false
                buildKeyboard()
                updateCandidates()
            }
        })
        row4.addView(keyButton("0", w = 0, isFunc = false, textSp = 22f))
        row4.addView(keyButton(".", w = 0, isFunc = false, textSp = 22f))
        centerCol.addView(row4, LinearLayout.LayoutParams(-1, -2))
        body.addView(centerCol)

        // 右列（60dp）：⌫ / 空格 / 跨两行 ⏎
        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(dp(60), -2)
        }
        rightCol.addView(backspaceButton().apply {
            layoutParams = LinearLayout.LayoutParams(-1, keyH()).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
        })
        val numSpaceKey = FrameLayout(this).apply {
            background = makeKeyBg(palette.funcBg, palette.funcPressed)
            layoutParams = LinearLayout.LayoutParams(-1, keyH()).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
            addView(TextView(this@KeyboardService).apply {
                text = "空格"
                textSize = 14f
                setTextColor(palette.textPrimary)
                gravity = Gravity.CENTER
                includeFontPadding = false
                layoutParams = FrameLayout.LayoutParams(-1, -1)
            })
            addView(micCornerBadge(sizeDp = 11))
            setOnClickListener {
                vibrate(this)
                onKey("空格")
            }
            setOnLongClickListener {
                if (!isPasswordField) {
                    vibrate(this, HapticFeedbackConstants.LONG_PRESS)
                    startVoiceInput()
                    true
                } else {
                    false
                }
            }
        }
        rightCol.addView(numSpaceKey)
        rightCol.addView(keyButton("⏎", w = 0, isFunc = true, textSp = 20f).apply {
            layoutParams = LinearLayout.LayoutParams(-1, keyH() * 2 + dp(6)).apply {
                setMargins(dp(2), dp(3), dp(2), dp(3))
            }
            setOnClickListener {
                vibrate(this)
                handleEnter()
            }
        })
        body.addView(rightCol)

        keysArea.addView(body, LinearLayout.LayoutParams(-1, -2))
    }

    internal fun buildKeyboard() {
        stopBackspaceRepeat()
        cancelSpaceVoice()
        cancelLongPress()
        cancelMultiTap(commit = true, rebuildOnShiftReset = false)
        dismissKeyPopup()
        t9SideBar = null
        t9ClearOrBangBtn = null
        keysArea.removeAllViews()

        if (numberMode && !symbolMode) {
            buildNumberKeyboard()
            applyOneHandWrapper()
            return
        }

        if (!numberMode && !symbolMode && strokeMode) {
            buildStrokeKeyboard()
            applyOneHandWrapper()
            return
        }

        if (!numberMode && !symbolMode && !t9Mode && splitMode) {
            // 拆分键盘为双拇指全宽布局，与单手模式互斥，不套单手容器
            buildSplitKeyboard()
            return
        }

        if (!numberMode && !symbolMode && t9Mode) {
            buildT9MainRows()
        } else if (!numberMode && !symbolMode) {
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
                        textColor = if (shiftState != ShiftState.OFF) palette.textGold else palette.textPrimary
                    ).apply {
                        if (shiftState == ShiftState.LOCKED) {
                            background = makeKeyBg(palette.lockedBg, palette.lockedPressed)
                        }
                        setOnClickListener {
                            if (hasComposing()) commitPinyin()
                            val now = System.currentTimeMillis()
                            shiftState = when (shiftState) {
                                ShiftState.OFF -> {
                                    lastShiftTapTime = now
                                    ShiftState.ONCE
                                }
                                ShiftState.ONCE -> {
                                    if (now - lastShiftTapTime <= 600L) {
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
            // 符号模式顶部：中符 / 英符分页切换 + 最近使用符号快捷条
            val topSymBar = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(-1, dp(32)).apply {
                    setMargins(dp(2), dp(1), dp(2), dp(2))
                }
            }
            fun symTabBtn(title: String, pageIdx: Int): Button = Button(this).apply {
                val active = (symbolPage == pageIdx)
                text = title
                isAllCaps = false
                textSize = 12f
                includeFontPadding = false
                setTextColor(if (active) palette.textGold else palette.textHint)
                background = if (active) {
                    makeKeyBg(palette.activeBg, palette.activePressed)
                } else {
                    makeKeyBg(palette.funcBg, palette.funcPressed)
                }
                setPadding(dp(8), 0, dp(8), 0)
                minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(-2, dp(28)).apply {
                    setMargins(dp(2), 0, dp(2), 0)
                }
                setOnClickListener {
                    vibrate(this)
                    if (symbolPage != pageIdx) {
                        symbolPage = pageIdx
                        buildKeyboard()
                    }
                }
            }
            topSymBar.addView(symTabBtn("中符", 0))
            topSymBar.addView(symTabBtn("英符", 1))
            if (recentSymbols.isNotEmpty()) {
                val recentScroll = HorizontalScrollView(this).apply {
                    isHorizontalScrollBarEnabled = false
                    layoutParams = LinearLayout.LayoutParams(0, -1, 1f).apply {
                        setMargins(dp(4), 0, 0, 0)
                    }
                }
                val recentRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                recentRow.addView(TextView(this).apply {
                    text = "🕒"
                    textSize = 12f
                    setTextColor(palette.textHint)
                    setPadding(dp(2), 0, dp(4), 0)
                })
                for (sym in recentSymbols) {
                    recentRow.addView(Button(this).apply {
                        text = sym
                        isAllCaps = false
                        textSize = 15f
                        includeFontPadding = false
                        setTextColor(palette.textPrimary)
                        background = makeKeyBg(palette.funcBg, palette.funcPressed)
                        setPadding(dp(10), 0, dp(10), 0)
                        minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
                        gravity = Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(-2, dp(28)).apply {
                            setMargins(dp(2), 0, dp(2), 0)
                        }
                        setOnClickListener {
                            vibrate(this)
                            commitSmartPunctOrText(sym)
                        }
                    })
                }
                recentScroll.addView(recentRow)
                topSymBar.addView(recentScroll)
            }
            keysArea.addView(topSymBar)

            // 符号分页：Page 0 中文常用符号；Page 1 完整英文/编程符号（含 = [] {} \ | < > ^ ` ~ @ # _ 等）
            val rows: List<List<String>> = if (symbolPage == 1) {
                listOf(
                    "!@#\$%^&*()".map { it.toString() },
                    "-_=+[]{}\\|".map { it.toString() },
                    ":;\"'<>/`?~".map { it.toString() }
                )
            } else {
                listOf(
                    "，。、？！：；《》～".map { it.toString() },
                    "（）【】「」“”—…·".map { it.toString() },
                    "‘’￥@#&*+-".map { it.toString() }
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
            textColor = if (symbolMode) palette.textGold else palette.textPrimary
        ).apply {
            setOnClickListener {
                if (hasComposing()) commitPinyin()
                symbolMode = !symbolMode
                if (symbolMode) symbolPage = if (englishMode) 1 else 0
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
            textColor = if (numberMode) palette.textGold else palette.textPrimary
        ).apply {
            setOnClickListener {
                if (hasComposing()) commitPinyin()
                numberMode = !numberMode
                symbolMode = false
                buildKeyboard()
            }
        }
        bottom.addView(nb)

        if (t9Mode && !numberMode && !symbolMode) {
            val switch26 = keyButton("26键", w = 46, isFunc = true, textSp = 13f, textColor = palette.textAccent).apply {
                setOnClickListener { toggleT9Layout() }
            }
            bottom.addView(switch26)
            bottom.addView(spaceKeyView())
        } else {
            val commaPrimary = if (englishMode) "," else "，"
            val commaAlt = if (englishMode) "，" else ","
            bottom.addView(punctKeyView(commaPrimary, commaAlt, w = 36))

            bottom.addView(spaceKeyView())

            val periodPrimary = if (englishMode) "." else "。"
            val periodAlt = if (englishMode) "。" else "."
            bottom.addView(punctKeyView(periodPrimary, periodAlt, w = 36))
        }

        val lb = keyButton(
            label = "中/EN",
            w = 38,
            isFunc = true,
            active = englishMode,
            textSp = 12f,
            textColor = palette.textPrimary
        ).apply {
            text = modeLabelSpan()
            setOnClickListener {
                if (hasComposing()) commitPinyin()
                englishMode = !englishMode
                voiceLangOverride = ""
                if (!englishMode) shiftState = ShiftState.OFF
                symbolMode = false
                numberMode = false
                buildKeyboard()
                if (englishMode) maybeAutoCapEnglish()
            }
        }
        bottom.addView(lb)

        val enterBtn = keyButton("⏎", w = 44, isFunc = true, textSp = 18f, textColor = palette.textGold).apply {
            background = makeKeyBg(palette.activeBg, palette.activePressed)
            setOnClickListener { handleEnter() }
        }
        bottom.addView(enterBtn)

        keysArea.addView(bottom, LinearLayout.LayoutParams(-1, -2))
        applyOneHandWrapper()
    }

    /** 拆分键盘：26 键布局拆成左右两半、中间留缝，双拇指分别打字。 */
    private fun buildSplitKeyboard() {
        val gap = dp(24)
        val container = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val leftCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(0, 0, gap / 2, 0) }
        }
        val rightCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(gap / 2, 0, 0, 0) }
        }
        fun letterRow(parent: LinearLayout, chars: String) {
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            for (ch in chars) r.addView(letterKeyView(ch))
            parent.addView(r, LinearLayout.LayoutParams(-1, -2))
        }
        letterRow(leftCol, "qwert")
        letterRow(leftCol, "asdf")
        val lastLeft = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        lastLeft.addView(keyButton(
            label = if (shiftState == ShiftState.LOCKED) "⇪" else "⇧",
            w = 40, isFunc = true,
            active = shiftState != ShiftState.OFF, textSp = 15f,
            textColor = if (shiftState != ShiftState.OFF) palette.textGold else palette.textPrimary
        ).apply {
            if (shiftState == ShiftState.LOCKED) background = makeKeyBg(palette.lockedBg, palette.lockedPressed)
            setOnClickListener {
                if (hasComposing()) commitPinyin()
                val now = System.currentTimeMillis()
                shiftState = when (shiftState) {
                    ShiftState.OFF -> { lastShiftTapTime = now; ShiftState.ONCE }
                    ShiftState.ONCE -> if (now - lastShiftTapTime <= 600L) ShiftState.LOCKED else ShiftState.OFF
                    ShiftState.LOCKED -> ShiftState.OFF
                }
                buildKeyboard()
            }
        })
        for (ch in "zxc") lastLeft.addView(letterKeyView(ch))
        leftCol.addView(lastLeft, LinearLayout.LayoutParams(-1, -2))

        letterRow(rightCol, "yuiop")
        letterRow(rightCol, "ghjkl")
        val lastRight = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (ch in "vbnm") lastRight.addView(letterKeyView(ch))
        lastRight.addView(backspaceButton())
        rightCol.addView(lastRight, LinearLayout.LayoutParams(-1, -2))

        container.addView(leftCol)
        container.addView(rightCol)
        keysArea.addView(container, LinearLayout.LayoutParams(-1, -2))

        // 底排：左半 [符 123 ， 空格]，右半 [空格 。 EN ⏎]
        val bottomLeft = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(0, 0, gap / 2, 0) }
        }
        val bottomRight = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { setMargins(gap / 2, 0, 0, 0) }
        }
        bottomLeft.addView(keyButton(
            label = "符", w = 36, isFunc = true, active = symbolMode, textSp = 12f,
            textColor = if (symbolMode) palette.textGold else palette.textPrimary
        ).apply {
            setOnClickListener {
                if (hasComposing()) commitPinyin()
                symbolMode = !symbolMode
                if (symbolMode) symbolPage = if (englishMode) 1 else 0
                numberMode = false
                buildKeyboard()
            }
        })
        bottomLeft.addView(keyButton(
            label = "123", w = 38, isFunc = true, active = numberMode, textSp = 11f,
            textColor = if (numberMode) palette.textGold else palette.textPrimary
        ).apply {
            setOnClickListener {
                if (hasComposing()) commitPinyin()
                numberMode = !numberMode
                symbolMode = false
                buildKeyboard()
            }
        })
        bottomLeft.addView(punctKeyView(if (englishMode) "," else "，", if (englishMode) "，" else ",", w = 30))
        bottomLeft.addView(spaceKeyView())
        bottomRight.addView(spaceKeyView())
        bottomRight.addView(punctKeyView(if (englishMode) "." else "。", if (englishMode) "。" else ".", w = 30))
        bottomRight.addView(keyButton(
            label = "中/EN", w = 38, isFunc = true, active = englishMode, textSp = 12f,
            textColor = palette.textPrimary
        ).apply {
            text = modeLabelSpan()
            setOnClickListener {
                if (hasComposing()) commitPinyin()
                englishMode = !englishMode
                voiceLangOverride = ""
                if (!englishMode) shiftState = ShiftState.OFF
                symbolMode = false
                numberMode = false
                buildKeyboard()
                if (englishMode) maybeAutoCapEnglish()
            }
        })
        bottomRight.addView(keyButton("⏎", w = 40, isFunc = true, textSp = 16f, textColor = palette.textGold).apply {
            background = makeKeyBg(palette.activeBg, palette.activePressed)
            setOnClickListener { handleEnter() }
        })
        val bottomRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bottomRow.addView(bottomLeft)
        bottomRow.addView(bottomRight)
        keysArea.addView(bottomRow, LinearLayout.LayoutParams(-1, -2))
    }

    internal fun sectionLabel(t: String) = TextView(this).apply {
        text = t
        textSize = 13f
        setTextColor(palette.textPink)
        setPadding(dp(4), dp(8), dp(4), dp(2))
    }

    internal fun maybeAutoCapEnglish() {
        if (!englishMode || isPasswordField || numberMode || symbolMode || shiftState != ShiftState.OFF) return
        val before = currentInputConnection?.getTextBeforeCursor(6, 0)?.toString().orEmpty()
        if (before.isEmpty() ||
            before.endsWith("\n") ||
            before.endsWith("。") || before.endsWith("！") || before.endsWith("？") ||
            Regex("[.!?。！？]\\s+$").containsMatchIn(before)
        ) {
            shiftState = ShiftState.ONCE
            if (::keysArea.isInitialized && panelMode == PanelMode.KEYBOARD) {
                buildKeyboard()
            }
        }
    }

    private fun isAfterDigit(): Boolean {
        val before = currentInputConnection?.getTextBeforeCursor(1, 0)?.toString().orEmpty()
        return before.isNotEmpty() && before[0] in '0'..'9'
    }

    private fun commitSmartPunctOrText(text: String) {
        val normalized = if (isAfterDigit()) {
            when (text) {
                "。" -> "."
                "：" -> ":"
                else -> text
            }
        } else {
            text
        }
        if (!isPasswordField) recordRecentSymbol(normalized)
        val pair = if (!isPasswordField) pairedPunct[normalized] else null
        if (pair != null) {
            val ic = currentInputConnection
            val posBefore = when {
                editorSelStart >= 0 && editorSelEnd >= 0 -> minOf(editorSelStart, editorSelEnd)
                else -> ic?.getExtractedText(ExtractedTextRequest(), 0)?.selectionStart ?: -1
            }
            commitTextAndClear(pair, trackPrediction = false)
            // 优先通过 setSelection 将光标置入成对标点中间，兼容 WebView/Compose；失败时回落方向键
            if (ic != null && posBefore >= 0) {
                val targetPos = posBefore + 1
                val moved = try {
                    ic.setSelection(targetPos, targetPos)
                } catch (_: Throwable) {
                    false
                }
                if (!moved) sendKeyDownUp(KeyEvent.KEYCODE_DPAD_LEFT)
            } else {
                sendKeyDownUp(KeyEvent.KEYCODE_DPAD_LEFT)
            }
        } else {
            commitTextAndClear(normalized, trackPrediction = false)
        }
    }

    internal fun isEnglishComposingMode(): Boolean =
        englishMode && !isPasswordField && !t9Mode && !strokeMode && !numberMode && !symbolMode

    private fun onKey(label: String) {
        when (label) {
            "AI" -> {
                switchPanel(if (panelMode == PanelMode.FLIRT) PanelMode.KEYBOARD else PanelMode.FLIRT)
            }
            "空格" -> {
                cancelMultiTap(commit = true)
                if (hasComposing()) {
                    if (isEnglishComposingMode()) {
                        val raw = composing.toString()
                        if (!isPasswordField) EnglishDict.recordWord(this, raw)
                        commitTextAndClear("$raw ", trackPrediction = false)
                        lastSpaceTapTime = System.currentTimeMillis()
                    } else {
                        // 中文拼音模式下按空格（方案 A）：有中文/快捷短语/日期时间等有效候选上屏首选，否则上屏拼音原文
                        commitUnselected()
                        lastSpaceTapTime = 0L
                    }
                } else {
                    val now = System.currentTimeMillis()
                    lastCommitted = ""
                    clearUndoStack()
                    val ic = currentInputConnection
                    val before = ic?.getTextBeforeCursor(2, 0)?.toString().orEmpty()
                    if (englishMode && !isPasswordField && now - lastSpaceTapTime <= 400L &&
                        before.length == 2 && before[1] == ' ' && before[0].isLetterOrDigit()
                    ) {
                        ic?.deleteSurroundingText(1, 0)
                        ic?.commitText(". ", 1)
                        lastSpaceTapTime = 0L
                        maybeAutoCapEnglish()
                    } else {
                        ic?.commitText(" ", 1)
                        lastSpaceTapTime = now
                        if (englishMode && (before.endsWith(".") || before.endsWith("!") || before.endsWith("?"))) {
                            maybeAutoCapEnglish()
                        }
                    }
                    updateCandidates()
                }
            }
            else -> {
                if (label.isEmpty()) return
                lastSpaceTapTime = 0L
                val ch = label[0]
                val isAsciiLetter = label.length == 1 && (ch in 'a'..'z' || ch in 'A'..'Z')
                if (isAsciiLetter && isEnglishComposingMode()) {
                    clearUndoStack()
                    val outCh = if (shiftState != ShiftState.OFF) ch.uppercaseChar() else ch.lowercaseChar()
                    val total = composingTotal()
                    val insertRel = ComposingCursor.insertPosition(
                        composingCursorOffset(), selectedPrefix.length, total
                    )
                    if (insertRel < total) {
                        composing.insert(insertRel - selectedPrefix.length, outCh)
                        syncComposingAndPlaceCursor(insertRel + 1)
                    } else {
                        composing.append(outCh)
                        syncComposingToEditor()
                        rememberComposingCursor(composingTotal())
                    }
                    updateCandidates()
                    if (shiftState == ShiftState.ONCE) {
                        shiftState = ShiftState.OFF
                        buildKeyboard()
                    }
                } else if (shiftState != ShiftState.OFF && isAsciiLetter) {
                    if (hasComposing()) commitUnselected()
                    commitTextAndClear(label.uppercase(), trackPrediction = false)
                    if (shiftState == ShiftState.ONCE) {
                        shiftState = ShiftState.OFF
                        buildKeyboard()
                    }
                } else if (englishMode || !isAsciiLetter) {
                    // 标点/符号终止键（方案 A）：有中文候选选第一个，无中文候选上屏拼音字母
                    if (hasComposing()) commitUnselected()
                    commitSmartPunctOrText(label)
                } else {
                    clearUndoStack()
                    val lower = ch.lowercaseChar()
                    val total = composingTotal()
                    val insertRel = ComposingCursor.insertPosition(
                        composingCursorOffset(), selectedPrefix.length, total
                    )
                    if (insertRel < total) {
                        val compIdx = insertRel - selectedPrefix.length
                        composing.insert(compIdx, lower)
                        if (selectedPrefix.isEmpty() && !sessionDirty && compIdx <= sessionPinyin.length) {
                            sessionPinyin.insert(compIdx, lower)
                        } else {
                            sessionDirty = true
                        }
                        syncComposingAndPlaceCursor(insertRel + 1)
                    } else {
                        composing.append(lower)
                        if (!sessionDirty) sessionPinyin.append(lower)
                        syncComposingToEditor()
                        rememberComposingCursor(composingTotal())
                    }
                    updateCandidates()
                }
            }
        }
    }

    internal fun syncComposingToEditor() {
        lastComposingSyncAtMs = android.os.SystemClock.uptimeMillis()
        if (hasComposing()) {
            val text = if (strokeMode) {
                strokeEngine.formatStrokes(composing.toString())
            } else {
                selectedPrefix.toString() + composing.toString()
            }
            currentInputConnection?.setComposingText(text, 1)
        } else {
            currentInputConnection?.finishComposingText()
        }
    }

    internal fun commitTextAndClear(
        text: String,
        trackPrediction: Boolean = false,
        predictionKey: String = text,
        preserveUndo: Boolean = false
    ) {
        currentInputConnection?.commitText(text, 1)
        selectedPrefix.clear()
        selectedPrefixSimp.clear()
        composing.clear()
        sessionPinyin.clear()
        sessionDirty = false
        clearComposingCursor()
        t9LockedSyl = ""
        t9LockedSyls.clear()
        if (!preserveUndo) clearUndoStack()
        if (trackPrediction && !isPasswordField && predictionKey.isNotEmpty()) {
            prevCommitted = lastCommitted
            lastCommitted = predictionKey
        } else {
            prevCommitted = ""
            lastCommitted = ""
        }
        if (panelMode == PanelMode.CANDIDATES) {
            refreshExpandedCandidates = null
            panelMode = PanelMode.KEYBOARD
            buildKeyboard()
        } else {
            updateT9SideBar()
        }
        updateCandidates()
    }

    internal fun selectCandidate(cand: Candidate) {
        val curPy = composing.toString()
        val consumed = cand.consumed.coerceIn(1, curPy.length.coerceAtLeast(1))
        val outText = maybeTraditional(cand.text)
        if (consumed >= curPy.length) {
            val finalText = selectedPrefix.toString() + outText
            val finalSimp = selectedPrefixSimp.toString() + cand.text
            if (!isPasswordField) {
                if (t9Mode && !englishMode) {
                    if (selectedPrefixSimp.isNotEmpty()) {
                        engine.recordT9Selection(curPy, cand.text)
                    }
                    if (!sessionDirty && sessionPinyin.isNotEmpty()) {
                        engine.recordT9Selection(sessionPinyin.toString(), finalSimp, lastCommitted, prevCommitted)
                    } else if (selectedPrefixSimp.isEmpty()) {
                        engine.recordT9Selection(curPy, cand.text, lastCommitted, prevCommitted)
                    }
                } else {
                    val curLearnPy = if (shuangpinScheme != ShuangpinScheme.NONE && !englishMode) {
                        engine.decodeShuangpin(shuangpinScheme, curPy).replace("'", "")
                    } else {
                        curPy.replace("'", "")
                    }
                    if (selectedPrefixSimp.isNotEmpty()) {
                        engine.recordSelection(curLearnPy, cand.text)
                    }
                    if (!sessionDirty && sessionPinyin.isNotEmpty()) {
                        val fullPy = if (shuangpinScheme != ShuangpinScheme.NONE && !englishMode) {
                            engine.decodeShuangpin(shuangpinScheme, sessionPinyin.toString()).replace("'", "")
                        } else {
                            sessionPinyin.toString().replace("'", "")
                        }
                        engine.recordSelection(fullPy, finalSimp, lastCommitted, prevCommitted)
                    } else if (selectedPrefixSimp.isEmpty()) {
                        engine.recordSelection(curLearnPy, cand.text, lastCommitted, prevCommitted)
                    }
                }
            }
            // 使用简体词条 finalSimp 作为联想键，确保繁体模式下仍能命中内置联想词库
            commitTextAndClear(finalText, trackPrediction = true, predictionKey = finalSimp)
        } else {
            val consumedPy = curPy.substring(0, consumed)
            if (!isPasswordField) {
                if (t9Mode && !englishMode) {
                    engine.recordT9Selection(consumedPy, cand.text)
                } else {
                    val learnPy = if (shuangpinScheme != ShuangpinScheme.NONE && !englishMode) {
                        engine.decodeShuangpin(shuangpinScheme, consumedPy).replace("'", "")
                    } else {
                        consumedPy.replace("'", "")
                    }
                    engine.recordSelection(learnPy, cand.text)
                }
            }
            selectedPrefix.append(outText)
            selectedPrefixSimp.append(cand.text)
            composing.delete(0, consumed)
            t9LockedSyl = ""
            // 分段选词后光标回到剩余拼音末尾，继续输入/编辑剩余部分
            syncComposingToEditor()
            rememberComposingCursor(composingTotal())
            updateT9SideBar()
            updateCandidates()
        }
    }

    /**
     * 终止键（空格/回车/标点）上屏（方案 A）：
     * - 回车：26 键拼音组合态直接上屏已选前缀 + 拼音字母原文；
     * - 空格/标点：命中精确快捷短语、日期时间快捷码、中文候选或精确大小写英文词时走 commitPinyin，
     *   无有效候选时直接上屏拼音字母原文；
     * - 已选一段汉字（非回车）或 T9/笔画/英文模式走 commitPinyin。
     */
    internal fun commitUnselected(isEnter: Boolean = false) {
        if (!hasComposing()) return
        val isLetterPinyin = !t9Mode && !strokeMode && !isEnglishComposingMode()
        val hasPreferredCand = if (isLetterPinyin && selectedPrefix.isEmpty() && composing.isNotEmpty() && !isEnter) {
            val rawLower = composing.toString().lowercase()
            val hasExactQuick = !isPasswordField && quickPhrases.containsKey(rawLower)
            val isDateTimeShortcut = rawLower in setOf("rq", "riqi", "sj", "shijian", "xq", "xingqi")
            if (hasExactQuick || isDateTimeShortcut) {
                true
            } else {
                val top = queryPinyinCandidates(composing.toString(), limit = 1).firstOrNull()
                top != null && (
                    top.text.any { it in '\u4e00'..'\u9fff' } ||
                        top.text.equals(rawLower, ignoreCase = true)
                    )
            }
        } else {
            false
        }
        if (!TerminatorCommit.commitRaw(isLetterPinyin, selectedPrefix.length, composing.length, hasPreferredCand, isEnter)) {
            commitPinyin()
            return
        }
        val raw = if (shuangpinScheme != ShuangpinScheme.NONE) {
            val decoded = engine.decodeShuangpin(shuangpinScheme, composing.toString())
                .replace("'", "")
            decoded.ifEmpty { composing.toString() }
        } else {
            composing.toString()
        }
        commitTextAndClear(selectedPrefix.toString() + raw, trackPrediction = false)
    }

    internal fun commitPinyin() {
        if (!hasComposing()) return
        if (isEnglishComposingMode()) {
            val raw = composing.toString()
            if (!isPasswordField) EnglishDict.recordWord(this, raw)
            commitTextAndClear(raw, trackPrediction = false)
            return
        }
        if (strokeMode) {
            val rawBest = strokeEngine.candidates(composing.toString()).firstOrNull()
            val outBest = if (rawBest != null) maybeTraditional(rawBest) else strokeEngine.formatStrokes(composing.toString())
            commitTextAndClear(outBest, trackPrediction = true, predictionKey = rawBest ?: outBest)
            return
        }
        if (composing.isEmpty()) {
            val finalText = selectedPrefix.toString()
            val finalSimp = selectedPrefixSimp.toString().ifEmpty { finalText }
            if (!isPasswordField && !sessionDirty && sessionPinyin.isNotEmpty()) {
                val full = sessionPinyin.toString()
                if (t9Mode && !englishMode) {
                    engine.recordT9Selection(full, finalSimp, lastCommitted, prevCommitted)
                } else {
                    val learnPy = if (shuangpinScheme != ShuangpinScheme.NONE && !englishMode) {
                        engine.decodeShuangpin(shuangpinScheme, full).replace("'", "")
                    } else {
                        full.replace("'", "")
                    }
                    engine.recordSelection(learnPy, finalSimp, lastCommitted, prevCommitted)
                }
            }
            commitTextAndClear(finalText, trackPrediction = true, predictionKey = finalSimp)
            return
        }
        // 精确快捷短语优先上屏
        if (!t9Mode && !isPasswordField) {
            val exactQuick = quickPhrases[composing.toString().lowercase()]
            if (exactQuick != null) {
                commitTextAndClear(selectedPrefix.toString() + exactQuick, trackPrediction = false)
                return
            }
        }
        val curPy = composing.toString()
        val best = queryPinyinCandidates(curPy).firstOrNull()
        val bestText = best?.text ?: curPy
        val finalText = selectedPrefix.toString() + maybeTraditional(bestText)
        val finalSimp = selectedPrefixSimp.toString() + bestText
        if (best != null && !isPasswordField) {
            if (t9Mode && !englishMode) {
                if (selectedPrefixSimp.isNotEmpty()) engine.recordT9Selection(curPy, best.text)
                if (!sessionDirty && sessionPinyin.isNotEmpty()) {
                    engine.recordT9Selection(sessionPinyin.toString(), finalSimp, lastCommitted, prevCommitted)
                } else if (selectedPrefixSimp.isEmpty()) {
                    engine.recordT9Selection(curPy, best.text, lastCommitted, prevCommitted)
                }
            } else {
                val curLearnPy = if (shuangpinScheme != ShuangpinScheme.NONE && !englishMode) {
                    engine.decodeShuangpin(shuangpinScheme, curPy).replace("'", "")
                } else {
                    curPy.replace("'", "")
                }
                if (selectedPrefixSimp.isNotEmpty()) engine.recordSelection(curLearnPy, best.text)
                if (!sessionDirty && sessionPinyin.isNotEmpty()) {
                    val fullPy = if (shuangpinScheme != ShuangpinScheme.NONE && !englishMode) {
                        engine.decodeShuangpin(shuangpinScheme, sessionPinyin.toString()).replace("'", "")
                    } else {
                        sessionPinyin.toString().replace("'", "")
                    }
                    engine.recordSelection(fullPy, finalSimp, lastCommitted, prevCommitted)
                } else if (selectedPrefixSimp.isEmpty()) {
                    engine.recordSelection(curLearnPy, best.text, lastCommitted, prevCommitted)
                }
            }
        }
        commitTextAndClear(finalText, trackPrediction = true, predictionKey = finalSimp)
    }

    internal val candButtonPool = ArrayDeque<Button>(32)
    internal val candButtonTag = Any()

    // 候选栏渲染逻辑已拆分至 CandidateBar.kt

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        stopVoiceRecognition()
        stopBackspaceRepeat()
        cancelSpaceVoice()
        cancelLongPress()
        cancelMultiTap(commit = true)
        dismissKeyPopup()
        if (hasComposing()) {
            currentInputConnection?.finishComposingText()
        }
        composing.clear()
        selectedPrefix.clear()
        selectedPrefixSimp.clear()
        sessionPinyin.clear()
        sessionDirty = false
        clearComposingCursor()
        t9LockedSyl = ""
        lastCommitted = ""
        if (!restarting) {
            lastContext = ""
            symbolPage = 0
        }
        if (pendingOtpCode.isNotEmpty() && System.currentTimeMillis() - pendingOtpTime > 180_000L) {
            pendingOtpCode = ""
        }
        editorSelStart = -1
        editorSelEnd = -1
        editorCandStart = -1
        editorCandEnd = -1

        // 同步设置页偏好（主题、键高、单手模式、模糊音、默认布局、快捷短语）
        val newPalette = ThemeColors.resolvePalette(this)
        val themeChanged = newPalette != palette
        palette = newPalette
        quickPhrases = QuickPhrases.load(this)

        val prefs = getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
        val newHeight = prefs.getString("key_height", "normal") ?: "normal"
        val newOneHand = prefs.getString("one_hand_mode", "off") ?: "off"
        val newSplit = if (newOneHand != "off") false else prefs.getBoolean("split_keyboard", false)
        val newCtxAi = prefs.getBoolean("ctx_ai", false)
        val sizingChanged = (newHeight != keyHeightMode) || (newOneHand != oneHandMode) || (newSplit != splitMode)
        keyHeightMode = newHeight
        oneHandMode = newOneHand
        splitMode = newSplit
        ctxAiEnabled = newCtxAi
        shuangpinScheme = ShuangpinScheme.fromPref(prefs.getString("shuangpin_scheme", "none"))
        traditionalMode = prefs.getBoolean("traditional_mode", false)
        hapticEnabled = prefs.getBoolean("haptic_enabled", true)
        val restoredAt = prefs.getLong("backup_restored_at", 0L)
        if (restoredAt != lastBackupRestoredAt) {
            lastBackupRestoredAt = restoredAt
            engine.reloadUserDict()
            EnglishDict.loadUserWords(this)
            loadPinnedClipboard()
            loadClipboardHistory()
            loadRecentEmojis(prefs.getString("recent_emojis", "").orEmpty())
            loadRecentSymbols(prefs.getString("recent_symbols", "").orEmpty())
        }
        clearUndoStack()
        lastSpaceTapTime = 0L
        engine.reloadFuzzyRules()
        val savedLayout = InputLayout.fromPref(
            prefs.getString("input_layout", null),
            prefs.getBoolean("layout_t9", false)
        )

        // 根据输入框 inputType 自动适配数字/密码/邮箱/网址模式 + 密码隐私保护
        val inputType = attribute?.inputType ?: 0
        val klass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        val password = (klass == InputType.TYPE_CLASS_TEXT && variation in listOf(
            InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
        )) || (klass == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
        val numeric = klass == InputType.TYPE_CLASS_NUMBER ||
            klass == InputType.TYPE_CLASS_PHONE ||
            klass == InputType.TYPE_CLASS_DATETIME
        val asciiField = klass == InputType.TYPE_CLASS_TEXT && variation in listOf(
            InputType.TYPE_TEXT_VARIATION_URI,
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
        )

        val prevLayout = inputLayout
        val prevNumber = numberMode
        val prevSymbol = symbolMode
        val prevEnglish = englishMode

        if (password || numeric || asciiField) {
            if (!autoForcedMode) {
                savedNormalEnglishMode = englishMode
                autoForcedMode = true
            }
            isPasswordField = password
            numberMode = numeric
            symbolMode = false
            if (password && !numeric) {
                englishMode = true
                inputLayout = InputLayout.QWERTY
            } else if (asciiField) {
                englishMode = true
                inputLayout = InputLayout.QWERTY
            } else {
                inputLayout = savedLayout
            }
        } else {
            isPasswordField = false
            if (autoForcedMode) {
                englishMode = savedNormalEnglishMode
                numberMode = false
                symbolMode = false
                autoForcedMode = false
            }
            inputLayout = savedLayout
        }

        val prevShift = shiftState
        if (!englishMode && shiftState != ShiftState.OFF) {
            shiftState = ShiftState.OFF
        }
        val needRebuild = themeChanged ||
            sizingChanged ||
            panelMode != PanelMode.KEYBOARD ||
            prevLayout != inputLayout ||
            prevNumber != numberMode ||
            prevSymbol != symbolMode ||
            prevEnglish != englishMode ||
            prevShift != shiftState

        if (::rootView.isInitialized && themeChanged) {
            rootView.setBackgroundColor(palette.rootBg)
        }
        if (ScreenReplyBus.autoOpenFlirt && !isPasswordField && ::keysArea.isInitialized) {
            flirtTab = FlirtTab.REPLY
            flirtCollapsed = false
            switchPanel(PanelMode.FLIRT)
        } else if (needRebuild && ::keysArea.isInitialized) {
            panelMode = PanelMode.KEYBOARD
            buildKeyboard()
        }
        if (englishMode && !isPasswordField && !numberMode && !symbolMode) {
            maybeAutoCapEnglish()
        }
        updateT9SideBar()
        updateTopBarButtons()
        updateCandidates()
    }

    override fun onUpdateSelection(
        oldSelStart: Int,
        oldSelEnd: Int,
        newSelStart: Int,
        newSelEnd: Int,
        candidatesStart: Int,
        candidatesEnd: Int
    ) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        editorSelStart = newSelStart
        editorSelEnd = newSelEnd
        editorCandStart = candidatesStart
        editorCandEnd = candidatesEnd
        // 用户点按/方向键把光标移入组合区时，记住相对偏移供下一次插入/退格定位
        val total = composingTotal()
        val withinSyncWindow = (android.os.SystemClock.uptimeMillis() - lastComposingSyncAtMs) <= 300L
        if (total > 0 && candidatesStart >= 0 && candidatesEnd - candidatesStart == total &&
            newSelStart == newSelEnd && newSelStart in candidatesStart..candidatesEnd
        ) {
            val newRel = newSelStart - candidatesStart
            val changed = (newRel != composingCursorRel)
            composingCursorRel = newRel
            if (changed && pinyinEditing) refreshPinyinStrip()
        } else if (
            ComposingCursor.shouldForgetOnUpdate(
                composingCursorRel, total, candidatesStart, candidatesEnd, newSelStart, newSelEnd, withinSyncWindow
            )
        ) {
            // 光标移出组合区或非本端同步窗口内跨度失效：清掉旧偏移，避免下次退格/插入删错位置
            clearComposingCursor()
            if (pinyinEditing) refreshPinyinStrip()
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val newPalette = ThemeColors.resolvePalette(this)
        val themeChanged = newPalette != palette
        val layoutChanged = newConfig.orientation != lastOrientation ||
            newConfig.screenWidthDp != lastScreenWidthDp ||
            newConfig.screenHeightDp != lastScreenHeightDp ||
            newConfig.fontScale != lastFontScale
        lastOrientation = newConfig.orientation
        lastScreenWidthDp = newConfig.screenWidthDp
        lastScreenHeightDp = newConfig.screenHeightDp
        lastFontScale = newConfig.fontScale
        if (themeChanged || layoutChanged) {
            palette = newPalette
            dismissKeyPopup()
            if (::rootView.isInitialized) rootView.setBackgroundColor(palette.rootBg)
            if (::keysArea.isInitialized) {
                if (panelMode == PanelMode.KEYBOARD) buildKeyboard() else switchPanel(panelMode)
            }
            updateTopBarButtons()
            updateCandidates()
        }
    }

    override fun onWindowHidden() {
        super.onWindowHidden()
        stopVoiceRecognition()
        stopBackspaceRepeat()
        cancelSpaceVoice()
        cancelLongPress()
        dismissKeyPopup()
        cancelMultiTap(commit = true)
        if (hasComposing()) {
            currentInputConnection?.finishComposingText()
            composing.clear()
            selectedPrefix.clear()
            selectedPrefixSimp.clear()
            sessionPinyin.clear()
            sessionDirty = false
            clearComposingCursor()
            t9LockedSyl = ""
            updateT9SideBar()
            updateCandidates()
        }
    }

    override fun onFinishInput() {
        super.onFinishInput()
        stopVoiceRecognition()
        stopBackspaceRepeat()
        cancelSpaceVoice()
        cancelLongPress()
        cancelMultiTap(commit = true)
        dismissKeyPopup()
        if (hasComposing()) {
            currentInputConnection?.finishComposingText()
        }
        composing.clear()
        selectedPrefix.clear()
        selectedPrefixSimp.clear()
        sessionPinyin.clear()
        sessionDirty = false
        clearComposingCursor()
        t9LockedSyl = ""
        lastCommitted = ""
        updateT9SideBar()
        updateCandidates()
    }

    override fun onDestroy() {
        ScreenReplyBus.onUpdate = null
        ScreenReplyBus.onRequestShowKeyboard = null
        cancelActiveAiRequest()
        try {
            aiExecutor.shutdownNow()
        } catch (_: Throwable) {
        }
        if (::engine.isInitialized) {
            engine.shutdown()
        }
        stopVoiceRecognition()
        voiceStatusText = null
        voicePartialText = null
        stopBackspaceRepeat()
        cancelSpaceVoice()
        cancelLongPress()
        cancelMultiTap(commit = false)
        dismissKeyPopup()
        mainHandler.removeCallbacksAndMessages(null)
        try {
            val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
            clipListener?.let { cm.removePrimaryClipChangedListener(it) }
            clipListener = null
        } catch (_: Throwable) {
        }
        super.onDestroy()
    }
}
