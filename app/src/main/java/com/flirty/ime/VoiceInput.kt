package com.flirty.ime

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * 语音输入模块（从 KeyboardService 拆分）：
 * 权限引导、SpeechRecognizer 生命周期管理、实时部分结果展示与兜底上屏。
 */

internal fun KeyboardService.startVoiceInput() {
    if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
        try {
            val intent = Intent(this, VoicePermissionActivity::class.java).apply {
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_MULTIPLE_TASK or
                        Intent.FLAG_ACTIVITY_NO_ANIMATION
                )
            }
            startActivity(intent)
        } catch (e: Throwable) {
            Toast.makeText(this, "无法申请录音权限", Toast.LENGTH_SHORT).show()
        }
        return
    }
    if (!SpeechRecognizer.isRecognitionAvailable(this)) {
        Toast.makeText(this, "当前系统未安装语音识别服务", Toast.LENGTH_LONG).show()
        return
    }
    switchPanel(PanelMode.VOICE)
    beginSpeechListening()
}

internal fun KeyboardService.cancelVoiceDoneFallback() {
    voiceDoneFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
    voiceDoneFallbackRunnable = null
}

internal fun KeyboardService.stopVoiceRecognition() {
    cancelVoiceDoneFallback()
    try {
        speechRecognizer?.cancel()
        speechRecognizer?.destroy()
    } catch (_: Throwable) {
    }
    speechRecognizer = null
}

internal fun KeyboardService.beginSpeechListening() {
    stopVoiceRecognition()
    voiceLatestPartial = ""
    voiceStatusText?.text = "🎤 正在启动语音识别…"
    voicePartialText?.text = "请对着麦克风说话"

    val sr = SpeechRecognizer.createSpeechRecognizer(this)
    speechRecognizer = sr
    sr.setRecognitionListener(object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            voiceStatusText?.text = "🎤 正在聆听，请说话…"
        }

        override fun onBeginningOfSpeech() {
            voiceStatusText?.text = "🎤 识别中…"
        }

        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {
            voiceStatusText?.text = "⏳ 正在整理结果…"
        }

        override fun onError(error: Int) {
            cancelVoiceDoneFallback()
            val partial = voiceLatestPartial.trim()
            if (partial.isNotEmpty() && error in listOf(
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                )
            ) {
                stopVoiceRecognition()
                commitTextAndClear(partial, trackPrediction = false)
                switchPanel(PanelMode.KEYBOARD)
                return
            }
            val msg = when (error) {
                SpeechRecognizer.ERROR_NO_MATCH -> "未识别到语音，请重试"
                SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "说话超时，请重试"
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "网络异常，请检查网络"
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "缺少录音权限"
                else -> "语音识别失败 (code=$error)"
            }
            voiceStatusText?.text = "⚠️ $msg"
            stopVoiceRecognition()
        }

        override fun onResults(results: Bundle?) {
            cancelVoiceDoneFallback()
            val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
            val finalText = list?.firstOrNull()?.trim().orEmpty().ifEmpty { voiceLatestPartial.trim() }
            stopVoiceRecognition()
            if (finalText.isNotEmpty()) {
                commitTextAndClear(finalText, trackPrediction = false)
                switchPanel(PanelMode.KEYBOARD)
            } else {
                voiceStatusText?.text = "未识别到内容，请重试"
            }
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                ?.firstOrNull()?.trim().orEmpty()
            if (text.isNotEmpty()) {
                voiceLatestPartial = text
                voicePartialText?.text = text
            }
        }

        override fun onEvent(eventType: Int, params: Bundle?) {}
    })

    val targetLang = voiceLangOverride.ifEmpty { if (englishMode) "en-US" else "zh-CN" }
    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        putExtra(RecognizerIntent.EXTRA_LANGUAGE, targetLang)
        putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
    }
    try {
        sr.startListening(intent)
    } catch (e: Throwable) {
        voiceStatusText?.text = "无法启动语音识别: ${e.javaClass.simpleName}"
        stopVoiceRecognition()
    }
}

internal fun KeyboardService.buildVoicePanel(panelHeight: Int): View {
    val svc = this
    val wrapper = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(dp(12), dp(8), dp(12), dp(8))
        layoutParams = LinearLayout.LayoutParams(-1, panelHeight)
    }
    val status = TextView(this).apply {
        text = "🎤 正在聆听…"
        textSize = 15f
        setTextColor(palette.textPink)
        gravity = Gravity.CENTER
        setPadding(0, dp(4), 0, dp(6))
    }
    voiceStatusText = status
    wrapper.addView(status)

    val partial = TextView(this).apply {
        text = "请对着麦克风说话"
        textSize = 16f
        setTextColor(palette.textPrimary)
        gravity = Gravity.CENTER
        maxLines = 3
        ellipsize = TextUtils.TruncateAt.END
        background = makeKeyBg(palette.keyBg, palette.keyBg)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        layoutParams = LinearLayout.LayoutParams(-1, 0, 1f).apply {
            setMargins(0, dp(4), 0, dp(8))
        }
    }
    voicePartialText = partial
    wrapper.addView(partial)

    val btnRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        layoutParams = LinearLayout.LayoutParams(-1, -2)
    }
    val cancelBtn = Button(this).apply {
        text = "✕ 取消"
        isAllCaps = false
        textSize = 13f
        setTextColor(palette.textPrimary)
        background = makeKeyBg(palette.funcBg, palette.funcPressed)
        setPadding(dp(4), 0, dp(4), 0)
        minWidth = 0; minimumWidth = 0; maxLines = 1; includeFontPadding = false
        layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
            setMargins(0, 0, dp(4), 0)
        }
        setOnClickListener {
            stopVoiceRecognition()
            switchPanel(PanelMode.KEYBOARD)
        }
    }
    val retryBtn = Button(this).apply {
        text = "🔄 重说"
        isAllCaps = false
        textSize = 13f
        setTextColor(palette.textAccent)
        background = makeKeyBg(palette.funcBg, palette.funcPressed)
        setPadding(dp(4), 0, dp(4), 0)
        minWidth = 0; minimumWidth = 0; maxLines = 1; includeFontPadding = false
        layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
            setMargins(dp(4), 0, dp(4), 0)
        }
        setOnClickListener {
            beginSpeechListening()
        }
    }
    val doneBtn = Button(this).apply {
        text = "✔ 完成上屏"
        isAllCaps = false
        textSize = 13f
        setTextColor(palette.textPrimary)
        background = makeKeyBg(palette.activeBg, palette.activePressed)
        setPadding(dp(4), 0, dp(4), 0)
        minWidth = 0; minimumWidth = 0; maxLines = 1; includeFontPadding = false
        layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply {
            setMargins(dp(4), 0, 0, 0)
        }
        setOnClickListener {
            val sr = speechRecognizer
            if (sr != null) {
                voiceStatusText?.text = "⏳ 正在整理最终结果…"
                try {
                    sr.stopListening()
                } catch (_: Throwable) {
                }
                // 等待语音引擎返回带标点/纠错的 onResults；若 900ms 内未返回则兜底上屏 partial
                cancelVoiceDoneFallback()
                val fallback = Runnable {
                    val partialText = voiceLatestPartial.trim()
                    if (partialText.isNotEmpty()) {
                        stopVoiceRecognition()
                        commitTextAndClear(partialText, trackPrediction = false)
                        switchPanel(PanelMode.KEYBOARD)
                    } else if (panelMode == PanelMode.VOICE) {
                        voiceStatusText?.text = "⚠️ 未识别到内容，请点「重说」"
                    }
                }
                voiceDoneFallbackRunnable = fallback
                mainHandler.postDelayed(fallback, 900L)
            } else if (voiceLatestPartial.isNotEmpty()) {
                val text = voiceLatestPartial.trim()
                stopVoiceRecognition()
                commitTextAndClear(text, trackPrediction = false)
                switchPanel(PanelMode.KEYBOARD)
            } else {
                Toast.makeText(svc, "暂未识别到内容，请先说话或点「重说」", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val curLang = voiceLangOverride.ifEmpty { if (englishMode) "en-US" else "zh-CN" }
    val langBtn = Button(this).apply {
        text = if (curLang.startsWith("en")) "🌐 EN" else "🌐 中文"
        isAllCaps = false
        textSize = 13f
        setTextColor(palette.textGold)
        background = makeKeyBg(palette.funcBg, palette.funcPressed)
        setPadding(dp(8), 0, dp(8), 0)
        minWidth = 0; minimumWidth = 0
        layoutParams = LinearLayout.LayoutParams(-2, dp(42)).apply {
            setMargins(0, 0, dp(4), 0)
        }
        setOnClickListener {
            val active = voiceLangOverride.ifEmpty { if (englishMode) "en-US" else "zh-CN" }
            voiceLangOverride = if (active.startsWith("en")) "zh-CN" else "en-US"
            text = if (voiceLangOverride.startsWith("en")) "🌐 EN" else "🌐 中文"
            beginSpeechListening()
        }
    }
    btnRow.addView(langBtn)
    btnRow.addView(cancelBtn)
    btnRow.addView(retryBtn)
    btnRow.addView(doneBtn)
    wrapper.addView(btnRow)
    return wrapper
}
