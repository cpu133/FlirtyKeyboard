package com.flirty.ime

import android.annotation.SuppressLint
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.inputmethodservice.InputMethodService
import android.os.Handler
import android.os.Looper
import android.os.Environment
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** 撩撩输入法：拼音键盘 + 聊骚模式。 */
class KeyboardService : InputMethodService() {

    private lateinit var engine: PinyinEngine
    private lateinit var rootView: LinearLayout
    private lateinit var candidateBar: LinearLayout
    private lateinit var candidateScroll: HorizontalScrollView
    private lateinit var keysArea: LinearLayout

    private val mainHandler = Handler(Looper.getMainLooper())
    private val composing = StringBuilder()
    private var flirtMode = false
    private var lastContext = ""
    private var englishMode = false
    private var numberMode = false
    private var symbolMode = false
    private var capsMode = false

    private var backspaceRunnable: Runnable? = null

    override fun onCreate() {
        super.onCreate()
        engine = PinyinEngine(this)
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
            dp(44)
        ).apply {
            weight = if (w > 0) 0f else 1f
            setMargins(dp(2), dp(3), dp(2), dp(3))
        }
        layoutParams = p
        setOnClickListener {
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

    private fun performBackspace() {
        if (composing.isNotEmpty()) {
            composing.deleteCharAt(composing.length - 1)
            syncComposingToEditor()
            updateCandidates()
        } else {
            sendKeyDownUp(KeyEvent.KEYCODE_DEL)
        }
    }

    private fun sendKeyDownUp(keyCode: Int) {
        val ic = currentInputConnection ?: return
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, keyCode))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, keyCode))
    }

    private fun handleEnter() {
        if (composing.isNotEmpty()) {
            commitPinyin()
            return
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

    private fun buildKeyboard() {
        stopBackspaceRepeat()
        keysArea.removeAllViews()

        // 统一 3 行主键盘布局，每行不超过 10 个键，彻底避免挤压和裁切
        val rows: List<List<String>> = when {
            numberMode -> listOf(
                "1234567890".map { it.toString() },
                "-/:;()@#_".map { it.toString() },
                ".,!?\\*+".map { it.toString() }
            )
            symbolMode -> listOf(
                "，。、？！：；《》～".map { it.toString() },
                "（）—…·‘’“”'".map { it.toString() },
                ".,!?\"$&*".map { it.toString() }
            )
            else -> listOf("qwertyuiop", "asdfghjkl", "zxcvbnm").map { row ->
                row.map { ch -> if (capsMode) ch.uppercase() else ch.toString() }
            }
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

        // 底排功能键
        val bottom = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val sh = keyButton(
            label = "⇧",
            w = 42,
            isFunc = true,
            active = capsMode,
            textSp = 16f,
            textColor = if (capsMode) 0xFFFFD700.toInt() else 0xFFEFEFEF.toInt()
        ).apply {
            setOnClickListener {
                if (composing.isNotEmpty()) commitPinyin()
                capsMode = !capsMode
                if (symbolMode || numberMode) {
                    symbolMode = false
                    numberMode = false
                }
                buildKeyboard()
            }
        }
        bottom.addView(sh)

        val fb = keyButton(
            label = "撩",
            w = 42,
            isFunc = true,
            textSp = 15f,
            textColor = 0xFFFF6B9A.toInt()
        )
        bottom.addView(fb)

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
            w = 46,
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

        bottom.addView(keyButton("空格", w = 0, isFunc = false, textSp = 14f))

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
                Toast.makeText(this@KeyboardService, "AI 在想…", Toast.LENGTH_SHORT).show()
                Thread {
                    val (reply, err) = aiReply(conf, ctx)
                    mainHandler.post {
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
                if (composing.isNotEmpty()) commitPinyin()
                flirtMode = !flirtMode
                if (flirtMode) {
                    lastContext = readClipboard()
                    keysArea.removeAllViews()
                    keysArea.addView(
                        ScrollView(this).apply {
                            addView(buildFlirtPanel())
                            layoutParams = LinearLayout.LayoutParams(-1, dp(260))
                        }
                    )
                } else {
                    buildKeyboard()
                }
                updateCandidates()
            }
            "空格" -> {
                if (composing.isNotEmpty()) commitPinyin()
                else currentInputConnection?.commitText(" ", 1)
            }
            else -> {
                if (label.isEmpty()) return
                val ch = label[0]
                val isAsciiLetter = label.length == 1 && (ch in 'a'..'z' || ch in 'A'..'Z')
                if (capsMode && isAsciiLetter) {
                    if (composing.isNotEmpty()) commitPinyin()
                    currentInputConnection?.commitText(label.uppercase(), 1)
                } else if (englishMode || !isAsciiLetter) {
                    if (composing.isNotEmpty()) commitPinyin()
                    currentInputConnection?.commitText(label, 1)
                } else {
                    composing.append(ch.lowercaseChar())
                    syncComposingToEditor()
                    updateCandidates()
                }
            }
        }
    }

    private fun syncComposingToEditor() {
        if (composing.isNotEmpty()) {
            currentInputConnection?.setComposingText(composing.toString(), 1)
        } else {
            currentInputConnection?.finishComposingText()
        }
    }

    private fun commitTextAndClear(text: String) {
        currentInputConnection?.commitText(text, 1)
        composing.clear()
        updateCandidates()
    }

    private fun commitPinyin() {
        val cands = engine.candidates(composing.toString())
        val text = cands.firstOrNull() ?: composing.toString()
        commitTextAndClear(text)
    }

    private fun updateCandidates() {
        if (!::candidateBar.isInitialized) return
        candidateBar.removeAllViews()
        if (composing.isEmpty()) {
            if (flirtMode) {
                val hint = TextView(this).apply {
                    text = "💘 聊骚模式已开：点下方弹药，或点 ✕ 返回打字"
                    textSize = 13f
                    setTextColor(0xFF9A9AB0.toInt())
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(8), 0, dp(8), 0)
                }
                candidateBar.addView(hint, LinearLayout.LayoutParams(-2, -1))
            }
            return
        }

        val raw = composing.toString()
        // 拼音原文预览（点击可直接上屏英文拼音）
        candidateBar.addView(
            candButton(raw, textColor = 0xFF7DD3FC.toInt()) {
                commitTextAndClear(raw)
            }
        )

        val cands = engine.candidates(raw)
        for (c in cands) {
            candidateBar.addView(candButton(c) { commitTextAndClear(c) })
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
        composing.clear()
        lastContext = ""
        if (flirtMode && ::keysArea.isInitialized) {
            flirtMode = false
            buildKeyboard()
        }
        updateCandidates()
    }

    override fun onFinishInput() {
        super.onFinishInput()
        stopBackspaceRepeat()
        composing.clear()
        updateCandidates()
    }

    override fun onDestroy() {
        stopBackspaceRepeat()
        super.onDestroy()
    }
}
