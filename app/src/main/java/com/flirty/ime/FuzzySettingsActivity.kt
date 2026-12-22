package com.flirty.ime

import android.app.Activity
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** 模糊拼音独立设置页：支持总开关 + 12 项细粒度声母/韵母开关。 */
class FuzzySettingsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = 0xFF1E1E30.toInt()
        window.navigationBarColor = 0xFF141420.toInt()

        val prefs = getSharedPreferences(AiClient.PREFS_NAME, MODE_PRIVATE)
        val masterEnabled = prefs.getBoolean("fuzzy_pinyin", false)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF141420.toInt())
        }

        // 顶栏：← 模糊拼音设置
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xFF1E1E30.toInt())
            setPadding(dp(8), dp(12), dp(16), dp(12))
        }
        val backBtn = Button(this).apply {
            text = "←"
            textSize = 20f
            setTextColor(0xFFFFFFFF.toInt())
            background = null
            setPadding(dp(8), 0, dp(12), 0)
            minWidth = 0
            minimumWidth = 0
            minHeight = 0
            minimumHeight = 0
            setOnClickListener { finish() }
        }
        topBar.addView(backBtn)
        topBar.addView(TextView(this).apply {
            text = "模糊拼音设置"
            textSize = 18f
            setTextColor(0xFFFFFFFF.toInt())
        })
        root.addView(topBar, LinearLayout.LayoutParams(-1, -2))

        val scroll = ScrollView(this)
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(24))
        }
        scroll.addView(col)

        val ruleSwitches = ArrayList<Switch>()

        // 总开关卡片
        val masterCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(0xFF202034.toInt(), 12)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                setMargins(0, 0, 0, dp(12))
            }
        }
        masterCard.addView(TextView(this).apply {
            text = "启用模糊拼音"
            textSize = 16f
            setTextColor(0xFFFF6B9A.toInt())
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
        })
        val masterSwitch = Switch(this).apply {
            isChecked = masterEnabled
            setOnCheckedChangeListener { _, isChecked ->
                prefs.edit().putBoolean("fuzzy_pinyin", isChecked).apply()
                for (sw in ruleSwitches) sw.isEnabled = isChecked
            }
        }
        masterCard.addView(masterSwitch)
        col.addView(masterCard)

        // 12 项细粒度规则列表卡片
        val listCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(0xFF202034.toInt(), 12)
            setPadding(dp(16), dp(4), dp(16), dp(4))
        }

        for ((idx, rule) in FuzzyPinyin.ALL_RULES.withIndex()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(14), 0, dp(14))
            }
            row.addView(TextView(this).apply {
                text = rule.label
                textSize = 16f
                setTextColor(0xFFEFEFEF.toInt())
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            val sw = Switch(this).apply {
                isChecked = FuzzyPinyin.isRuleEnabled(this@FuzzySettingsActivity, rule)
                isEnabled = masterEnabled
                setOnCheckedChangeListener { _, isChecked ->
                    FuzzyPinyin.setRuleEnabled(this@FuzzySettingsActivity, rule.key, isChecked)
                }
            }
            ruleSwitches.add(sw)
            row.addView(sw)
            listCard.addView(row)

            if (idx < FuzzyPinyin.ALL_RULES.lastIndex) {
                listCard.addView(View(this).apply {
                    setBackgroundColor(0xFF2D2D46.toInt())
                    layoutParams = LinearLayout.LayoutParams(-1, dp(1))
                })
            }
        }
        col.addView(listCard)

        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun dp(v: Int) = (resources.displayMetrics.density * v).toInt()

    private fun roundedBg(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }
}
