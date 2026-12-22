package com.flirty.ime

import android.app.Activity
import android.app.AlertDialog
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject

/** 个人自学习词库管理页：支持按关键词检索、单条删除与一键清空中文/英文个人词频。 */
class UserDictActivity : Activity() {

    private data class CnEntry(val pinyin: String, val word: String, val freq: Int)

    private var activeTab = 0 // 0 = 中文, 1 = 英文
    private var queryText = ""
    private var cachedCnAll: List<CnEntry> = emptyList()
    private var cachedEnAll: List<Pair<String, Int>> = emptyList()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var filterRunnable: Runnable? = null
    private lateinit var tabCnBtn: Button
    private lateinit var tabEnBtn: Button
    private lateinit var listContainer: LinearLayout
    private lateinit var countNote: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        activeTab = savedInstanceState?.getInt("active_tab", 0) ?: 0
        queryText = savedInstanceState?.getString("query_text", "").orEmpty()
        window.statusBarColor = 0xFF1E1E30.toInt()
        window.navigationBarColor = 0xFF141420.toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF141420.toInt())
        }

        // 顶栏
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF1E1E30.toInt())
            setPadding(dp(8), dp(12), dp(12), dp(12))
        }
        topBar.addView(Button(this).apply {
            text = "←"
            textSize = 20f
            setTextColor(0xFFFFFFFF.toInt())
            background = null
            setPadding(dp(8), 0, dp(12), 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            setOnClickListener { finish() }
        })
        topBar.addView(TextView(this).apply {
            text = "个人自学习词库"
            textSize = 18f
            setTextColor(0xFFFFFFFF.toInt())
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        topBar.addView(Button(this).apply {
            text = "清空当前"
            isAllCaps = false
            textSize = 13f
            setTextColor(0xFFFF8A8A.toInt())
            background = roundedBg(0xFF3A2838.toInt(), 8)
            setPadding(dp(10), 0, dp(10), 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            layoutParams = LinearLayout.LayoutParams(-2, dp(34))
            setOnClickListener { confirmClearCurrent() }
        })
        root.addView(topBar, LinearLayout.LayoutParams(-1, -2))

        // Tab 切换行
        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(16), dp(10), dp(16), dp(6))
        }
        tabCnBtn = Button(this).apply {
            isAllCaps = false
            textSize = 13.5f
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                setMargins(0, 0, dp(4), 0)
            }
            setOnClickListener {
                activeTab = 0
                refreshList()
            }
        }
        tabEnBtn = Button(this).apply {
            isAllCaps = false
            textSize = 13.5f
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                setMargins(dp(4), 0, 0, 0)
            }
            setOnClickListener {
                activeTab = 1
                refreshList()
            }
        }
        tabRow.addView(tabCnBtn)
        tabRow.addView(tabEnBtn)
        root.addView(tabRow)

        // 搜索框
        val searchBox = EditText(this).apply {
            hint = "搜索词条或拼音…"
            if (queryText.isNotEmpty()) setText(queryText)
            inputType = InputType.TYPE_CLASS_TEXT
            textSize = 14f
            isSingleLine = true
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0xFF7A7A95.toInt())
            background = roundedBg(0xFF232338.toInt(), 8)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(dp(16), dp(2), dp(16), dp(6))
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    queryText = s?.toString()?.trim().orEmpty()
                    filterRunnable?.let { mainHandler.removeCallbacks(it) }
                    val r = Runnable { refreshList() }
                    filterRunnable = r
                    mainHandler.postDelayed(r, 120L)
                }
            })
        }
        root.addView(searchBox)

        countNote = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFF8E8EA8.toInt())
            setPadding(dp(18), dp(2), dp(18), dp(6))
        }
        root.addView(countNote)

        val scroll = ScrollView(this)
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(2), dp(16), dp(24))
        }
        scroll.addView(listContainer)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))

        setContentView(root)
        reloadDataCache()
        refreshList()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("active_tab", activeTab)
        outState.putString("query_text", queryText)
    }

    override fun onDestroy() {
        filterRunnable?.let { mainHandler.removeCallbacks(it) }
        filterRunnable = null
        super.onDestroy()
    }

    private fun reloadDataCache() {
        cachedCnAll = loadCnEntries()
        cachedEnAll = EnglishDict.listUserWords(this)
    }

    private fun loadCnEntries(): List<CnEntry> {
        val raw = getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
            .getString("user_freq_json", null) ?: return emptyList()
        val list = ArrayList<CnEntry>()
        try {
            val root = JSONObject(raw)
            for (py in root.keys()) {
                val inner = root.optJSONObject(py) ?: continue
                for (w in inner.keys()) {
                    list.add(CnEntry(py, w, inner.optInt(w, 1)))
                }
            }
        } catch (_: Throwable) {
        }
        return list.sortedWith(compareByDescending<CnEntry> { it.freq }.thenBy { it.pinyin })
    }

    private fun deleteCnEntry(entry: CnEntry) {
        val prefs = getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
        val raw = prefs.getString("user_freq_json", null) ?: return
        try {
            val root = JSONObject(raw)
            val inner = root.optJSONObject(entry.pinyin)
            if (inner != null) {
                inner.remove(entry.word)
                if (inner.length() == 0) root.remove(entry.pinyin)
                prefs.edit()
                    .putString("user_freq_json", root.toString())
                    .putLong("backup_restored_at", System.currentTimeMillis())
                    .apply()
            }
        } catch (_: Throwable) {
        }
    }

    private fun confirmClearCurrent() {
        val label = if (activeTab == 0) "全部中文自学习词频" else "全部英文自学习词频"
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("确认清空")
            .setMessage("确定要清空$label 吗？系统内置词库不受影响。")
            .setPositiveButton("清空") { _, _ ->
                val prefs = getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
                if (activeTab == 0) {
                    prefs.edit()
                        .remove("user_freq_json")
                        .remove("user_bigrams_json")
                        .putLong("backup_restored_at", System.currentTimeMillis())
                        .apply()
                } else {
                    EnglishDict.clearUserWords(this)
                    prefs.edit()
                        .putLong("backup_restored_at", System.currentTimeMillis())
                        .apply()
                }
                Toast.makeText(this, "已清空$label", Toast.LENGTH_SHORT).show()
                reloadDataCache()
                refreshList()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun refreshList() {
        val cnAll = cachedCnAll
        val enAll = cachedEnAll
        tabCnBtn.text = "中文词 (${cnAll.size})"
        tabEnBtn.text = "英文词 (${enAll.size})"
        tabCnBtn.background = roundedBg(if (activeTab == 0) 0xFFE04D80.toInt() else 0xFF2B2B44.toInt(), 8)
        tabCnBtn.setTextColor(if (activeTab == 0) 0xFFFFFFFF.toInt() else 0xFFC8C8DC.toInt())
        tabEnBtn.background = roundedBg(if (activeTab == 1) 0xFF2563EB.toInt() else 0xFF2B2B44.toInt(), 8)
        tabEnBtn.setTextColor(if (activeTab == 1) 0xFFFFFFFF.toInt() else 0xFFC8C8DC.toInt())

        listContainer.removeAllViews()
        val q = queryText.lowercase()
        if (activeTab == 0) {
            val shown = if (q.isEmpty()) cnAll else cnAll.filter {
                it.word.contains(q, ignoreCase = true) || it.pinyin.contains(q, ignoreCase = true)
            }
            countNote.text = "共 ${shown.size} 条（删除后回到输入框即刻生效）"
            if (shown.isEmpty()) {
                addEmptyHint(if (q.isEmpty()) "暂无中文自学习词条，正常打字选词后会自动积累" else "未找到匹配「$queryText」的词条")
                return
            }
            for (entry in shown.take(200)) {
                addItemRow(
                    title = entry.word,
                    subtitle = "${entry.pinyin} · 频次 ${entry.freq}"
                ) {
                    deleteCnEntry(entry)
                    Toast.makeText(this, "已删除「${entry.word}」", Toast.LENGTH_SHORT).show()
                    reloadDataCache()
                    refreshList()
                }
            }
        } else {
            val shown = if (q.isEmpty()) enAll else enAll.filter {
                it.first.contains(q, ignoreCase = true)
            }
            countNote.text = "共 ${shown.size} 条（删除后回到输入框即刻生效）"
            if (shown.isEmpty()) {
                addEmptyHint(if (q.isEmpty()) "暂无英文自学习词条，在 EN 模式打字后会自动积累" else "未找到匹配「$queryText」的英文词")
                return
            }
            for ((word, freq) in shown.take(200)) {
                addItemRow(
                    title = word,
                    subtitle = "频次 $freq"
                ) {
                    EnglishDict.removeUserWord(this, word)
                    getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
                        .edit().putLong("backup_restored_at", System.currentTimeMillis()).apply()
                    Toast.makeText(this, "已删除「$word」", Toast.LENGTH_SHORT).show()
                    reloadDataCache()
                    refreshList()
                }
            }
        }
    }

    private fun addEmptyHint(msg: String) {
        listContainer.addView(TextView(this).apply {
            text = msg
            textSize = 13.5f
            setTextColor(0xFF8A8AA6.toInt())
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(36), dp(12), dp(12))
        })
    }

    private fun addItemRow(title: String, subtitle: String, onDelete: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(0xFF202034.toInt(), 8)
            setPadding(dp(12), dp(8), dp(8), dp(8))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(0, dp(3), 0, dp(3))
            }
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        }
        textCol.addView(TextView(this).apply {
            text = title
            textSize = 15f
            setTextColor(0xFFFFFFFF.toInt())
        })
        textCol.addView(TextView(this).apply {
            text = subtitle
            textSize = 11.5f
            setTextColor(0xFF9A9AB0.toInt())
        })
        row.addView(textCol)
        row.addView(Button(this).apply {
            text = "删除"
            isAllCaps = false
            textSize = 12f
            setTextColor(0xFFFF8A8A.toInt())
            background = roundedBg(0xFF3A2838.toInt(), 6)
            setPadding(dp(10), 0, dp(10), 0)
            minWidth = 0; minimumWidth = 0; minHeight = 0; minimumHeight = 0
            layoutParams = LinearLayout.LayoutParams(-2, dp(30))
            setOnClickListener { onDelete() }
        })
        listContainer.addView(row)
    }

    private fun dp(v: Int) = (resources.displayMetrics.density * v).toInt()

    private fun roundedBg(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }
}
