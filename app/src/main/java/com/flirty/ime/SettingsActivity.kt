package com.flirty.ime

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** 撩撩输入法设置页：配置 AI 服务器、端口、API Key、模型、温度、撩骚程度及输入法偏好。 */
class SettingsActivity : Activity() {

    companion object {
        private const val REQ_EXPORT_BACKUP = 1001
        private const val REQ_IMPORT_BACKUP = 1002
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var serverInput: EditText
    private lateinit var portInput: EditText
    private lateinit var keyInput: EditText
    private lateinit var modelInput: EditText
    private lateinit var urlPreview: TextView
    private lateinit var tempLabel: TextView
    private lateinit var tempSeek: SeekBar
    private lateinit var flirtLabel: TextView
    private lateinit var flirtSeek: SeekBar
    private var selectedPersona: String = "default"
    private lateinit var personaBtns: Map<String, Button>
    private lateinit var fuzzySwitch: Switch
    private lateinit var hapticSwitch: Switch
    private lateinit var ctxSwitch: Switch
    private lateinit var tradSwitch: Switch
    private var selectedShuangpin: String = "none"
    private lateinit var shuangpinBtns: Map<String, Button>
    private var selectedLayout: String = "qwerty"
    private lateinit var layoutBtns: Map<String, Button>
    private var selectedTheme: String = "system"
    private lateinit var themeBtns: Map<String, Button>
    private var selectedHeight: String = "normal"
    private lateinit var heightBtns: Map<String, Button>
    private var selectedOneHand: String = "off"
    private lateinit var oneHandBtns: Map<String, Button>
    private var syncedPersona: String = "default"
    private var syncedLayout: String = "qwerty"
    private var syncedOneHand: String = "off"
    private val quickPhrases = LinkedHashMap<String, String>()
    private lateinit var phraseListContainer: LinearLayout
    private lateinit var testBtn: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF141420.toInt()
        window.navigationBarColor = 0xFF141420.toInt()

        val cfg = AiClient.loadConfig(this)
        selectedPersona = cfg.persona
        syncedPersona = selectedPersona
        val prefs = getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
        val fuzzyEnabled = prefs.getBoolean("fuzzy_pinyin", false)
        val hapticEnabled = prefs.getBoolean("haptic_enabled", true)
        val ctxAiEnabled = prefs.getBoolean("ctx_ai", false)
        val tradEnabled = prefs.getBoolean("traditional_mode", false)
        selectedShuangpin = prefs.getString("shuangpin_scheme", "none") ?: "none"
        selectedLayout = prefs.getString("input_layout", null)
            ?: if (prefs.getBoolean("layout_t9", false)) "t9" else "qwerty"
        syncedLayout = selectedLayout
        selectedTheme = prefs.getString("theme_mode", "system") ?: "system"
        selectedHeight = prefs.getString("key_height", "normal") ?: "normal"
        selectedOneHand = prefs.getString("one_hand_mode", "off") ?: "off"
        syncedOneHand = selectedOneHand
        quickPhrases.clear()
        quickPhrases.putAll(QuickPhrases.load(this))

        val scroll = ScrollView(this).apply {
            setBackgroundColor(0xFF141420.toInt())
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(20), dp(16), dp(28))
        }
        scroll.addView(root)

        // 标题
        root.addView(TextView(this).apply {
            text = "⚙️ 慧聊输入法设置"
            textSize = 22f
            setTextColor(0xFFFFFFFF.toInt())
            setPadding(0, 0, 0, dp(4))
        })
        root.addView(TextView(this).apply {
            text = "配置 AI 模型接口、生成温度与撩骚尺度"
            textSize = 13f
            setTextColor(0xFF9A9AB0.toInt())
            setPadding(0, 0, 0, dp(16))
        })

        // 卡片 1：AI 接口配置
        val serverCard = cardContainer()
        serverCard.addView(cardTitle("🤖 AI 服务器与密钥"))

        serverCard.addView(fieldLabel("服务器地址 (Host 或完整 URL)"))
        serverInput = styledEditText(
            initial = cfg.server,
            hint = "如 http://cpu133.duckdns.org 或 https://api.openai.com",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        )
        serverCard.addView(serverInput)

        serverCard.addView(fieldLabel("端口号（可选，地址已含端口可留空）"))
        portInput = styledEditText(
            initial = cfg.port,
            hint = "如 47830",
            inputType = InputType.TYPE_CLASS_NUMBER
        )
        serverCard.addView(portInput)

        serverCard.addView(fieldLabel("API Key"))
        val keyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        var keyVisible = false
        keyInput = styledEditText(
            initial = cfg.apiKey,
            hint = "sk-...",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                setMargins(0, dp(4), dp(6), dp(10))
            }
        }
        val toggleKeyBtn = Button(this).apply {
            text = "显示"
            isAllCaps = false
            textSize = 13f
            setTextColor(0xFF7DD3FC.toInt())
            background = roundedBg(0xFF2D2D46.toInt(), 8)
            setPadding(dp(10), 0, dp(10), 0)
            minWidth = 0
            minimumWidth = 0
            layoutParams = LinearLayout.LayoutParams(-2, dp(42)).apply {
                setMargins(0, dp(4), 0, dp(10))
            }
            setOnClickListener {
                keyVisible = !keyVisible
                keyInput.inputType = if (keyVisible) {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                } else {
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                }
                keyInput.setSelection(keyInput.text.length)
                text = if (keyVisible) "隐藏" else "显示"
            }
        }
        keyRow.addView(keyInput)
        keyRow.addView(toggleKeyBtn)
        serverCard.addView(keyRow)

        serverCard.addView(fieldLabel("模型名称 (Model)"))
        val modelRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        modelInput = styledEditText(
            initial = cfg.model,
            hint = AiClient.DEFAULT_MODEL,
            inputType = InputType.TYPE_CLASS_TEXT
        ).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                setMargins(0, dp(4), dp(6), dp(10))
            }
        }
        lateinit var fetchModelsBtn: Button
        fetchModelsBtn = Button(this).apply {
            text = "获取模型"
            isAllCaps = false
            textSize = 13f
            setTextColor(0xFF7DD3FC.toInt())
            background = roundedBg(0xFF2D2D46.toInt(), 8)
            setPadding(dp(10), 0, dp(10), 0)
            minWidth = 0
            minimumWidth = 0
            layoutParams = LinearLayout.LayoutParams(-2, dp(42)).apply {
                setMargins(0, dp(4), 0, dp(10))
            }
            setOnClickListener {
                val cur = currentFormConfig()
                if (cur.server.isBlank()) {
                    Toast.makeText(this@SettingsActivity, "请先填写服务器地址", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                fetchModelsBtn.isEnabled = false
                fetchModelsBtn.text = "获取中…"
                Thread {
                    val (models, err) = AiClient.fetchModels(cur)
                    mainHandler.post {
                        if (isFinishing || isDestroyed) return@post
                        fetchModelsBtn.isEnabled = true
                        fetchModelsBtn.text = "获取模型"
                        if (models.isNotEmpty()) {
                            showModelPickerDialog(models)
                        } else {
                            Toast.makeText(
                                this@SettingsActivity,
                                err ?: "未获取到可用模型",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                }.start()
            }
        }
        modelRow.addView(modelInput)
        modelRow.addView(fetchModelsBtn)
        serverCard.addView(modelRow)

        urlPreview = TextView(this).apply {
            textSize = 11.5f
            setTextColor(0xFF7DD3FC.toInt())
            setPadding(dp(2), dp(2), dp(2), dp(4))
        }
        serverCard.addView(urlPreview)
        root.addView(serverCard)

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                refreshUrlPreview()
            }
        }
        serverInput.addTextChangedListener(watcher)
        portInput.addTextChangedListener(watcher)
        refreshUrlPreview()

        // 卡片 2：模型温度与撩骚程度
        val styleCard = cardContainer()
        styleCard.addView(cardTitle("🎛️ 生成参数与撩骚程度"))

        val initTempStep = Math.round(cfg.temperature * 10f).coerceIn(0, 15)
        tempLabel = TextView(this).apply {
            text = formatTempLabel(initTempStep / 10f)
            textSize = 14f
            setTextColor(0xFFEFEFEF.toInt())
            setPadding(0, dp(6), 0, dp(4))
        }
        styleCard.addView(tempLabel)

        tempSeek = SeekBar(this).apply {
            max = 15 // 0.0 .. 1.5
            progress = initTempStep
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    tempLabel.text = formatTempLabel(progress / 10f)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        styleCard.addView(tempSeek)
        styleCard.addView(helperNote("温度越低回复越稳重保守，越高越天马行空（推荐 0.7 - 1.0）"))

        val initFlirtProgress = (cfg.flirtLevel - 1).coerceIn(0, 4)
        flirtLabel = TextView(this).apply {
            text = "撩骚程度：${AiClient.flirtLevelLabel(cfg.flirtLevel)}"
            textSize = 14f
            setTextColor(0xFFFF6B9A.toInt())
            setPadding(0, dp(12), 0, dp(4))
        }
        styleCard.addView(flirtLabel)

        flirtSeek = SeekBar(this).apply {
            max = 4 // 1 .. 5
            progress = initFlirtProgress
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    flirtLabel.text = "撩骚程度：${AiClient.flirtLevelLabel(progress + 1)}"
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        styleCard.addView(flirtSeek)
        styleCard.addView(helperNote("同时影响「AI 3条回复」与「一键润色」的风格尺度"))

        styleCard.addView(fieldLabel("AI 人设预设"))
        val pScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(0, dp(4), 0, dp(4))
            }
        }
        val pRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val pMap = LinkedHashMap<String, Button>()
        for ((key, title) in AiClient.PERSONAS) {
            val b = Button(this).apply {
                text = title
                isAllCaps = false
                textSize = 13f
                setPadding(dp(12), 0, dp(12), 0)
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(-2, dp(36)).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                setOnClickListener {
                    selectedPersona = key
                    refreshPersonaButtons()
                }
            }
            pMap[key] = b
            pRow.addView(b)
        }
        personaBtns = pMap
        refreshPersonaButtons()
        pScroll.addView(pRow)
        styleCard.addView(pScroll)
        root.addView(styleCard)

        // 卡片 3：输入法偏好
        val imeCard = cardContainer()
        imeCard.addView(cardTitle("⌨️ 输入法偏好"))
        val fuzzyRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        fuzzyRow.addView(TextView(this).apply {
            text = "开启模糊音"
            textSize = 14f
            setTextColor(0xFFEFEFEF.toInt())
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        val fuzzyDetailBtn = Button(this).apply {
            text = "详细设置 ›"
            isAllCaps = false
            textSize = 12.5f
            setTextColor(0xFF7DD3FC.toInt())
            background = roundedBg(0xFF2B2B44.toInt(), 8)
            setPadding(dp(10), 0, dp(10), 0)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(-2, dp(32)).apply {
                setMargins(0, 0, dp(8), 0)
            }
            setOnClickListener {
                getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
                    .edit().putBoolean("fuzzy_pinyin", fuzzySwitch.isChecked).apply()
                startActivity(Intent(this@SettingsActivity, FuzzySettingsActivity::class.java))
            }
        }
        fuzzyRow.addView(fuzzyDetailBtn)
        fuzzySwitch = Switch(this).apply {
            isChecked = fuzzyEnabled
        }
        fuzzyRow.addView(fuzzySwitch)
        imeCard.addView(fuzzyRow)

        val hapticRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        hapticRow.addView(TextView(this).apply {
            text = "按键震动反馈"
            textSize = 14f
            setTextColor(0xFFEFEFEF.toInt())
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        hapticSwitch = Switch(this).apply {
            isChecked = hapticEnabled
        }
        hapticRow.addView(hapticSwitch)
        imeCard.addView(hapticRow)

        val ctxRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        ctxRow.addView(TextView(this).apply {
            text = "上下文联想（AI 续写按钮）"
            textSize = 14f
            setTextColor(0xFFEFEFEF.toInt())
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        ctxSwitch = Switch(this).apply {
            isChecked = ctxAiEnabled
        }
        ctxRow.addView(ctxSwitch)
        imeCard.addView(ctxRow)

        val tradRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(4))
        }
        tradRow.addView(TextView(this).apply {
            text = "繁体中文输出（简 / 繁切换）"
            textSize = 14f
            setTextColor(0xFFEFEFEF.toInt())
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        tradSwitch = Switch(this).apply {
            isChecked = tradEnabled
        }
        tradRow.addView(tradSwitch)
        imeCard.addView(tradRow)

        imeCard.addView(fieldLabel("双拼方案（26键中文模式生效）"))
        val spRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(0, dp(4), 0, dp(4))
            }
        }
        val spOptions = listOf("none" to "全拼", "xiaohe" to "小鹤", "zrm" to "自然码", "mspy" to "微软")
        val spMap = LinkedHashMap<String, Button>()
        for ((key, title) in spOptions) {
            val b = Button(this).apply {
                text = title
                isAllCaps = false
                textSize = 12.5f
                setPadding(0, 0, 0, 0)
                minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                    setMargins(dp(2), 0, dp(2), 0)
                }
                setOnClickListener {
                    selectedShuangpin = key
                    refreshShuangpinButtons()
                }
            }
            spMap[key] = b
            spRow.addView(b)
        }
        shuangpinBtns = spMap
        refreshShuangpinButtons()
        imeCard.addView(spRow)

        imeCard.addView(fieldLabel("默认键盘布局"))
        val layoutRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(0, dp(4), 0, dp(4))
            }
        }
        val layoutOptions = listOf("qwerty" to "26键全拼", "t9" to "9键九宫格", "stroke" to "五笔画")
        val btnMap = LinkedHashMap<String, Button>()
        for ((key, title) in layoutOptions) {
            val b = Button(this).apply {
                text = title
                isAllCaps = false
                textSize = 13f
                setPadding(0, 0, 0, 0)
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                setOnClickListener {
                    selectedLayout = key
                    refreshLayoutButtons()
                }
            }
            btnMap[key] = b
            layoutRow.addView(b)
        }
        layoutBtns = btnMap
        refreshLayoutButtons()
        imeCard.addView(layoutRow)

        imeCard.addView(fieldLabel("键盘主题"))
        val themeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(0, dp(4), 0, dp(4))
            }
        }
        val themeOptions = listOf("system" to "跟随系统", "light" to "浅色", "dark" to "深色")
        val tMap = LinkedHashMap<String, Button>()
        for ((key, title) in themeOptions) {
            val b = Button(this).apply {
                text = title
                isAllCaps = false
                textSize = 13f
                setPadding(0, 0, 0, 0)
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                setOnClickListener {
                    selectedTheme = key
                    refreshThemeButtons()
                }
            }
            tMap[key] = b
            themeRow.addView(b)
        }
        themeBtns = tMap
        refreshThemeButtons()
        imeCard.addView(themeRow)

        imeCard.addView(fieldLabel("键盘高度"))
        val heightRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(0, dp(4), 0, dp(4))
            }
        }
        val hMap = LinkedHashMap<String, Button>()
        for ((key, title) in listOf("compact" to "紧凑", "normal" to "标准", "tall" to "加高")) {
            val b = Button(this).apply {
                text = title
                isAllCaps = false
                textSize = 13f
                setPadding(0, 0, 0, 0)
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                setOnClickListener {
                    selectedHeight = key
                    refreshHeightButtons()
                }
            }
            hMap[key] = b
            heightRow.addView(b)
        }
        heightBtns = hMap
        refreshHeightButtons()
        imeCard.addView(heightRow)

        imeCard.addView(fieldLabel("单手模式"))
        val oneHandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(0, dp(4), 0, dp(4))
            }
        }
        val ohMap = LinkedHashMap<String, Button>()
        for ((key, title) in listOf("off" to "全宽", "left" to "左手模式", "right" to "右手模式")) {
            val b = Button(this).apply {
                text = title
                isAllCaps = false
                textSize = 13f
                setPadding(0, 0, 0, 0)
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                setOnClickListener {
                    selectedOneHand = key
                    refreshOneHandButtons()
                }
            }
            ohMap[key] = b
            oneHandRow.addView(b)
        }
        oneHandBtns = ohMap
        refreshOneHandButtons()
        imeCard.addView(oneHandRow)
        root.addView(imeCard)

        // 卡片 4：快捷短语 / 常用语（Text Expansion）
        val phraseCard = cardContainer()
        phraseCard.addView(cardTitle("⚡ 快捷短语（常用语）"))
        phraseCard.addView(helperNote("输入快捷码（如 yx / dz / dh）时，候选栏首位直接展开为完整内容"))

        val addRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(0, dp(4), 0, dp(4))
            }
        }
        val codeInput = styledEditText("", "快捷码如 yx", InputType.TYPE_CLASS_TEXT).apply {
            layoutParams = LinearLayout.LayoutParams(dp(92), -2).apply {
                setMargins(0, 0, dp(6), 0)
            }
        }
        val valInput = styledEditText("", "展开内容（邮箱/地址/话术）", InputType.TYPE_CLASS_TEXT).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                setMargins(0, 0, dp(6), 0)
            }
        }
        val addBtn = Button(this).apply {
            text = "添加"
            isAllCaps = false
            textSize = 13f
            setTextColor(0xFFFFFFFF.toInt())
            background = roundedBg(0xFF3A3A60.toInt(), 8)
            setPadding(dp(10), 0, dp(10), 0)
            minWidth = 0
            minimumWidth = 0
            layoutParams = LinearLayout.LayoutParams(-2, dp(42))
            setOnClickListener {
                val c = codeInput.text.toString().trim().lowercase()
                val v = valInput.text.toString().trim()
                if (c.isEmpty() || v.isEmpty()) {
                    Toast.makeText(this@SettingsActivity, "请填写快捷码和展开内容", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                quickPhrases[c] = v
                QuickPhrases.save(this@SettingsActivity, quickPhrases)
                codeInput.setText("")
                valInput.setText("")
                refreshQuickPhraseList()
            }
        }
        addRow.addView(codeInput)
        addRow.addView(valInput)
        addRow.addView(addBtn)
        phraseCard.addView(addRow)

        phraseListContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        phraseCard.addView(phraseListContainer)
        refreshQuickPhraseList()
        root.addView(phraseCard)

        // 卡片 5：数据备份与恢复（配置 + 快捷短语 + 个人自学习词频）
        val backupCard = cardContainer()
        backupCard.addView(cardTitle("📦 数据备份与恢复"))
        backupCard.addView(helperNote("一键导出/导入全部 AI 配置、偏好、快捷短语及个人词频自学习数据"))
        val backupRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(0, dp(6), 0, dp(2))
            }
        }
        val exportBtn = Button(this).apply {
            text = "📤 导出备份"
            isAllCaps = false
            textSize = 13.5f
            setTextColor(0xFFFFFFFF.toInt())
            background = roundedBg(0xFF2E4057.toInt(), 8)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                setMargins(0, 0, dp(6), 0)
            }
            setOnClickListener {
                saveAll()
                val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "application/json"
                    putExtra(Intent.EXTRA_TITLE, "flirty_keyboard_backup.json")
                }
                try {
                    startActivityForResult(intent, REQ_EXPORT_BACKUP)
                } catch (_: Throwable) {
                    Toast.makeText(this@SettingsActivity, "无法打开系统文件选择器", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val importBtn = Button(this).apply {
            text = "📥 导入恢复"
            isAllCaps = false
            textSize = 13.5f
            setTextColor(0xFFFFFFFF.toInt())
            background = roundedBg(0xFF3A3A60.toInt(), 8)
            layoutParams = LinearLayout.LayoutParams(0, dp(40), 1f).apply {
                setMargins(dp(6), 0, 0, 0)
            }
            setOnClickListener {
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                    putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
                }
                try {
                    startActivityForResult(intent, REQ_IMPORT_BACKUP)
                } catch (_: Throwable) {
                    Toast.makeText(this@SettingsActivity, "无法打开系统文件选择器", Toast.LENGTH_SHORT).show()
                }
            }
        }
        backupRow.addView(exportBtn)
        backupRow.addView(importBtn)
        backupCard.addView(backupRow)

        val userDictBtn = Button(this).apply {
            text = "📚 管理个人自学习词库（查看 / 删除 / 清空） ›"
            isAllCaps = false
            textSize = 13f
            setTextColor(0xFF7DD3FC.toInt())
            background = roundedBg(0xFF282842.toInt(), 8)
            layoutParams = LinearLayout.LayoutParams(-1, dp(38)).apply {
                setMargins(0, dp(8), 0, dp(2))
            }
            setOnClickListener {
                startActivity(Intent(this@SettingsActivity, UserDictActivity::class.java))
            }
        }
        backupCard.addView(userDictBtn)
        root.addView(backupCard)

        // 操作按钮行
        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(0, dp(10), 0, dp(8))
            }
        }
        val saveBtn = Button(this).apply {
            text = "💾 保存配置"
            isAllCaps = false
            textSize = 15f
            setTextColor(0xFFFFFFFF.toInt())
            background = roundedBg(0xFFE04D80.toInt(), 10)
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                setMargins(0, 0, dp(6), 0)
            }
            setOnClickListener {
                saveAll()
                Toast.makeText(this@SettingsActivity, "配置已保存", Toast.LENGTH_SHORT).show()
            }
        }
        testBtn = Button(this).apply {
            text = "🔌 测试连接"
            isAllCaps = false
            textSize = 15f
            setTextColor(0xFFFFFFFF.toInt())
            background = roundedBg(0xFF3A3A60.toInt(), 10)
            layoutParams = LinearLayout.LayoutParams(0, dp(46), 1f).apply {
                setMargins(dp(6), 0, 0, 0)
            }
            setOnClickListener {
                val cur = saveAll()
                testBtn.isEnabled = false
                testBtn.text = "测试中…"
                Thread {
                    val (ok, msg) = AiClient.testConnection(cur)
                    mainHandler.post {
                        if (isFinishing || isDestroyed) return@post
                        testBtn.isEnabled = true
                        testBtn.text = "🔌 测试连接"
                        Toast.makeText(
                            this@SettingsActivity,
                            if (ok) "✅ $msg" else "❌ $msg",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }.start()
            }
        }
        btnRow.addView(saveBtn)
        btnRow.addView(testBtn)
        root.addView(btnRow)

        val sysImeBtn = Button(this).apply {
            text = "打开系统输入法设置（启用/切换慧聊输入法）"
            isAllCaps = false
            textSize = 13.5f
            setTextColor(0xFF7DD3FC.toInt())
            background = roundedBg(0xFF222236.toInt(), 10)
            layoutParams = LinearLayout.LayoutParams(-1, dp(42)).apply {
                setMargins(0, dp(4), 0, dp(12))
            }
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
                } catch (_: Throwable) {
                    Toast.makeText(this@SettingsActivity, "请在系统设置中手动启用输入法", Toast.LENGTH_SHORT).show()
                }
            }
        }
        root.addView(sysImeBtn)

        root.addView(TextView(this).apply {
            text = "慧聊输入法 v${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})"
            textSize = 12f
            setTextColor(0xFF7A7A95.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(8))
        })

        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        val prefs = getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
        if (::fuzzySwitch.isInitialized) {
            fuzzySwitch.isChecked = prefs.getBoolean("fuzzy_pinyin", fuzzySwitch.isChecked)
        }
        if (::ctxSwitch.isInitialized) {
            ctxSwitch.isChecked = prefs.getBoolean("ctx_ai", ctxSwitch.isChecked)
        }
        if (::tradSwitch.isInitialized) {
            tradSwitch.isChecked = prefs.getBoolean("traditional_mode", tradSwitch.isChecked)
        }
        // 同步键盘端快捷切换过的偏好（仅当外部 prefs 发生变化时更新，避免覆盖本页未保存操作）
        val livePersona = prefs.getString("ai_persona", "default").orEmpty().ifEmpty { "default" }
        if (livePersona != syncedPersona) {
            syncedPersona = livePersona
            selectedPersona = livePersona
            if (::personaBtns.isInitialized) refreshPersonaButtons()
        }
        val liveLayout = prefs.getString("input_layout", null)
            ?: if (prefs.getBoolean("layout_t9", false)) "t9" else "qwerty"
        if (liveLayout != syncedLayout) {
            syncedLayout = liveLayout
            selectedLayout = liveLayout
            if (::layoutBtns.isInitialized) refreshLayoutButtons()
        }
        val liveOneHand = prefs.getString("one_hand_mode", "off") ?: "off"
        if (liveOneHand != syncedOneHand) {
            syncedOneHand = liveOneHand
            selectedOneHand = liveOneHand
            if (::oneHandBtns.isInitialized) refreshOneHandButtons()
        }
    }

    private fun currentFormConfig(): AiConfig = AiConfig(
        server = serverInput.text.toString().trim(),
        port = portInput.text.toString().trim(),
        apiKey = keyInput.text.toString().trim(),
        model = modelInput.text.toString().trim().ifEmpty { AiClient.DEFAULT_MODEL },
        temperature = tempSeek.progress / 10f,
        flirtLevel = flirtSeek.progress + 1,
        persona = selectedPersona
    )

    private fun saveAll(): AiConfig {
        val cfg = currentFormConfig()
        AiClient.saveConfig(this, cfg)
        val prefsEdit = getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE).edit()
            .putBoolean("fuzzy_pinyin", fuzzySwitch.isChecked)
            .putBoolean("haptic_enabled", hapticSwitch.isChecked)
            .putBoolean("ctx_ai", ctxSwitch.isChecked)
            .putBoolean("traditional_mode", tradSwitch.isChecked)
            .putString("shuangpin_scheme", selectedShuangpin)
            .putString("input_layout", selectedLayout)
            .putBoolean("layout_t9", selectedLayout == "t9")
            .putString("theme_mode", selectedTheme)
            .putString("key_height", selectedHeight)
            .putString("one_hand_mode", selectedOneHand)
        if (selectedOneHand != "off") {
            prefsEdit.putBoolean("split_keyboard", false)
        }
        prefsEdit.apply()
        syncedPersona = selectedPersona
        syncedLayout = selectedLayout
        syncedOneHand = selectedOneHand
        QuickPhrases.save(this, quickPhrases)
        return cfg
    }

    private fun refreshPersonaButtons() {
        for ((key, btn) in personaBtns) {
            val active = (key == selectedPersona)
            btn.background = roundedBg(if (active) 0xFFE04D80.toInt() else 0xFF2B2B44.toInt(), 8)
            btn.setTextColor(if (active) 0xFFFFFFFF.toInt() else 0xFFC8C8DC.toInt())
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val prefs = getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
        when (requestCode) {
            REQ_EXPORT_BACKUP -> {
                try {
                    val obj = JSONObject()
                    obj.put("schema_version", 1)
                    for ((k, v) in prefs.all) {
                        // 默认脱敏：不将明文 API Key 写入普通备份文件
                        if (k == "ai_key") continue
                        when (v) {
                            null -> Unit
                            is Set<*> -> {
                                val arr = JSONArray()
                                for (item in v) {
                                    if (item is String) arr.put(item)
                                }
                                obj.put(
                                    k,
                                    JSONObject().put("__type", "string_set").put("values", arr)
                                )
                            }
                            else -> obj.put(k, v)
                        }
                    }
                    val os = contentResolver.openOutputStream(uri)
                        ?: throw java.io.IOException("无法打开导出文件流")
                    os.use { out ->
                        out.write(obj.toString(2).toByteArray(Charsets.UTF_8))
                    }
                    Toast.makeText(this, "✅ 备份导出成功（已自动隐藏 API Key）", Toast.LENGTH_SHORT).show()
                } catch (e: Throwable) {
                    Toast.makeText(this, "❌ 导出失败: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
            REQ_IMPORT_BACKUP -> {
                try {
                    val input = contentResolver.openInputStream(uri)
                        ?: throw java.io.IOException("无法打开备份文件流")
                    val raw = input.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val obj = JSONObject(raw)
                    if (obj.length() == 0) {
                        Toast.makeText(this, "❌ 备份文件为空", Toast.LENGTH_LONG).show()
                        return
                    }
                    val existingApiKey = prefs.getString("ai_key", null)
                    val editor = prefs.edit().clear()
                    val floatKeys = setOf("ai_temp")
                    val intKeys = setOf("ai_flirt_level")
                    val longKeys = setOf("backup_restored_at")
                    var importedApiKey = false
                    for (k in obj.keys()) {
                        if (k == "schema_version") continue
                        if (k == "ai_key") importedApiKey = true
                        val v = obj.get(k)
                        when {
                            v is JSONObject && v.optString("__type") == "string_set" -> {
                                val arr = v.optJSONArray("values")
                                val set = LinkedHashSet<String>()
                                if (arr != null) {
                                    for (i in 0 until arr.length()) {
                                        set.add(arr.optString(i, ""))
                                    }
                                }
                                editor.putStringSet(k, set)
                            }
                            v is JSONArray -> {
                                val set = LinkedHashSet<String>()
                                for (i in 0 until v.length()) {
                                    set.add(v.optString(i, ""))
                                }
                                editor.putStringSet(k, set)
                            }
                            k in floatKeys && v is Number -> editor.putFloat(k, v.toFloat())
                            k in intKeys && v is Number -> editor.putInt(k, v.toInt())
                            k in longKeys && v is Number -> editor.putLong(k, v.toLong())
                            v is Boolean -> editor.putBoolean(k, v)
                            v is Int -> editor.putInt(k, v)
                            v is Long -> editor.putLong(k, v)
                            v is Double -> editor.putFloat(k, v.toFloat())
                            v is String -> editor.putString(k, v)
                        }
                    }
                    if (!importedApiKey && !existingApiKey.isNullOrEmpty()) {
                        editor.putString("ai_key", existingApiKey)
                    }
                    editor.putLong("backup_restored_at", System.currentTimeMillis())
                    editor.apply()
                    Toast.makeText(this, "✅ 配置与词库已恢复", Toast.LENGTH_SHORT).show()
                    recreate()
                } catch (e: Throwable) {
                    Toast.makeText(this, "❌ 导入失败: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun refreshShuangpinButtons() {
        for ((key, btn) in shuangpinBtns) {
            val active = (key == selectedShuangpin)
            btn.background = roundedBg(if (active) 0xFF7C3AED.toInt() else 0xFF2B2B44.toInt(), 8)
            btn.setTextColor(if (active) 0xFFFFFFFF.toInt() else 0xFFC8C8DC.toInt())
        }
    }

    private fun refreshLayoutButtons() {
        for ((key, btn) in layoutBtns) {
            val active = (key == selectedLayout)
            btn.background = roundedBg(if (active) 0xFFE04D80.toInt() else 0xFF2B2B44.toInt(), 8)
            btn.setTextColor(if (active) 0xFFFFFFFF.toInt() else 0xFFC8C8DC.toInt())
        }
    }

    private fun refreshThemeButtons() {
        for ((key, btn) in themeBtns) {
            val active = (key == selectedTheme)
            btn.background = roundedBg(if (active) 0xFF2563EB.toInt() else 0xFF2B2B44.toInt(), 8)
            btn.setTextColor(if (active) 0xFFFFFFFF.toInt() else 0xFFC8C8DC.toInt())
        }
    }

    private fun refreshHeightButtons() {
        for ((key, btn) in heightBtns) {
            val active = (key == selectedHeight)
            btn.background = roundedBg(if (active) 0xFF0D9488.toInt() else 0xFF2B2B44.toInt(), 8)
            btn.setTextColor(if (active) 0xFFFFFFFF.toInt() else 0xFFC8C8DC.toInt())
        }
    }

    private fun refreshOneHandButtons() {
        for ((key, btn) in oneHandBtns) {
            val active = (key == selectedOneHand)
            btn.background = roundedBg(if (active) 0xFF7C3AED.toInt() else 0xFF2B2B44.toInt(), 8)
            btn.setTextColor(if (active) 0xFFFFFFFF.toInt() else 0xFFC8C8DC.toInt())
        }
    }

    private fun refreshQuickPhraseList() {
        phraseListContainer.removeAllViews()
        if (quickPhrases.isEmpty()) {
            phraseListContainer.addView(helperNote("暂无快捷短语，添加后打字输入快捷码即可一键展开"))
            return
        }
        for ((code, content) in quickPhrases.toList()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg(0xFF282840.toInt(), 8)
                setPadding(dp(10), dp(6), dp(6), dp(6))
                layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                    setMargins(0, dp(3), 0, dp(3))
                }
            }
            row.addView(TextView(this).apply {
                text = "$code  →  $content"
                textSize = 13.5f
                setTextColor(0xFFEFEFEF.toInt())
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            row.addView(Button(this).apply {
                text = "删除"
                isAllCaps = false
                textSize = 12f
                setTextColor(0xFFFF8A8A.toInt())
                background = roundedBg(0xFF3A2838.toInt(), 6)
                setPadding(dp(8), 0, dp(8), 0)
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                layoutParams = LinearLayout.LayoutParams(-2, dp(30))
                setOnClickListener {
                    quickPhrases.remove(code)
                    QuickPhrases.save(this@SettingsActivity, quickPhrases)
                    refreshQuickPhraseList()
                }
            })
            phraseListContainer.addView(row)
        }
    }

    private fun showModelPickerDialog(models: List<String>) {
        val current = modelInput.text.toString().trim()
        var chosenIdx = models.indexOf(current).let { if (it >= 0) it else 0 }
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("选择模型（共 ${models.size} 个）")
            .setSingleChoiceItems(models.toTypedArray(), chosenIdx) { _, which ->
                chosenIdx = which
            }
            .setPositiveButton("确认") { _, _ ->
                val picked = models.getOrNull(chosenIdx) ?: return@setPositiveButton
                modelInput.setText(picked)
                Toast.makeText(this, "已选择模型：$picked", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun refreshUrlPreview() {
        val resolved = AiConfig(
            server = serverInput.text.toString().trim(),
            port = portInput.text.toString().trim(),
            apiKey = "",
            model = AiClient.DEFAULT_MODEL,
            temperature = 0.85f,
            flirtLevel = 3
        ).resolvedUrl()
        urlPreview.text = if (resolved.isNotEmpty()) {
            "最终请求地址：$resolved"
        } else {
            "最终请求地址：（填写服务器地址后自动预览）"
        }
    }

    private fun formatTempLabel(t: Float): String =
        String.format(Locale.US, "模型温度 (Temperature)：%.1f", t)

    private fun dp(v: Int) = (resources.displayMetrics.density * v).toInt()

    private fun roundedBg(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun cardContainer() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = roundedBg(0xFF202034.toInt(), 12)
        setPadding(dp(14), dp(12), dp(14), dp(12))
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(0, 0, 0, dp(12))
        }
    }

    private fun cardTitle(t: String) = TextView(this).apply {
        text = t
        textSize = 15.5f
        setTextColor(0xFFFF6B9A.toInt())
        setPadding(0, 0, 0, dp(8))
    }

    private fun fieldLabel(t: String) = TextView(this).apply {
        text = t
        textSize = 13f
        setTextColor(0xFFC8C8DC.toInt())
        setPadding(0, dp(4), 0, dp(2))
    }

    private fun helperNote(t: String) = TextView(this).apply {
        text = t
        textSize = 11.5f
        setTextColor(0xFF8A8AA6.toInt())
        setPadding(0, dp(2), 0, dp(4))
    }

    private fun styledEditText(initial: String, hint: String, inputType: Int) = EditText(this).apply {
        setText(initial)
        this.hint = hint
        this.inputType = inputType
        textSize = 14f
        setTextColor(0xFFFFFFFF.toInt())
        setHintTextColor(0xFF6E6E8A.toInt())
        background = roundedBg(0xFF2B2B44.toInt(), 8)
        setPadding(dp(10), dp(10), dp(10), dp(10))
        isSingleLine = true
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(0, dp(4), 0, dp(10))
        }
    }
}
