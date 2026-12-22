package com.flirty.ime

import android.content.Context
import android.content.res.Configuration

/** 键盘配色方案（支持深色、浅色、跟随系统）。 */
data class KeyboardPalette(
    val isDark: Boolean,
    val rootBg: Int,
    val keyBg: Int,
    val keyPressed: Int,
    val funcBg: Int,
    val funcPressed: Int,
    val activeBg: Int,
    val activePressed: Int,
    val lockedBg: Int,
    val lockedPressed: Int,
    val textPrimary: Int,
    val textHint: Int,
    val textAccent: Int,
    val textGold: Int,
    val textPink: Int,
    val popupBg: Int,
    val popupStroke: Int,
    val popupHighlight: Int,
    val popupText: Int,
    val bubbleBg: Int,
    val bubbleStroke: Int,
    val aiReplyBg: Int,
    val aiReplyPressed: Int,
    val aiPolishBg: Int,
    val aiPolishPressed: Int,
    val aiCardBg: Int,
    val aiCardPressed: Int,
    val dangerText: Int
)

object ThemeColors {

    val DARK = KeyboardPalette(
        isDark = true,
        rootBg = 0xFF1A1A28.toInt(),
        keyBg = 0xFF32324A.toInt(),
        keyPressed = 0xFF4B4B6E.toInt(),
        funcBg = 0xFF25253A.toInt(),
        funcPressed = 0xFF3A3A58.toInt(),
        activeBg = 0xFF4B4B78.toInt(),
        activePressed = 0xFF5D5D90.toInt(),
        lockedBg = 0xFF6363A6.toInt(),
        lockedPressed = 0xFF7474BA.toInt(),
        textPrimary = 0xFFEFEFEF.toInt(),
        textHint = 0xFF8E8EA8.toInt(),
        textAccent = 0xFF7DD3FC.toInt(),
        textGold = 0xFFFFD700.toInt(),
        textPink = 0xFFFF6B9A.toInt(),
        popupBg = 0xFF282842.toInt(),
        popupStroke = 0xFF4C4C78.toInt(),
        popupHighlight = 0xFF5B5B94.toInt(),
        popupText = 0xFFD0D0E4.toInt(),
        bubbleBg = 0xFF3C3C60.toInt(),
        bubbleStroke = 0xFF5A5A8C.toInt(),
        aiReplyBg = 0xFF422848.toInt(),
        aiReplyPressed = 0xFF5D3866.toInt(),
        aiPolishBg = 0xFF283A52.toInt(),
        aiPolishPressed = 0xFF395273.toInt(),
        aiCardBg = 0xFF2F284A.toInt(),
        aiCardPressed = 0xFF493E70.toInt(),
        dangerText = 0xFFFF8A8A.toInt()
    )

    val LIGHT = KeyboardPalette(
        isDark = false,
        rootBg = 0xFFECEEF3.toInt(),
        keyBg = 0xFFFFFFFF.toInt(),
        keyPressed = 0xFFD8DDE8.toInt(),
        funcBg = 0xFFD4D9E6.toInt(),
        funcPressed = 0xFFBEC5D6.toInt(),
        activeBg = 0xFFBFD0F5.toInt(),
        activePressed = 0xFFA7BFEF.toInt(),
        lockedBg = 0xFF91AEEC.toInt(),
        lockedPressed = 0xFF7A9BE6.toInt(),
        textPrimary = 0xFF1F2230.toInt(),
        textHint = 0xFF767C8F.toInt(),
        textAccent = 0xFF1A6ED8.toInt(),
        textGold = 0xFFD97706.toInt(),
        textPink = 0xFFE11D6C.toInt(),
        popupBg = 0xFFFFFFFF.toInt(),
        popupStroke = 0xFFC5CCD9.toInt(),
        popupHighlight = 0xFF2563EB.toInt(),
        popupText = 0xFF2A2E3B.toInt(),
        bubbleBg = 0xFFFFFFFF.toInt(),
        bubbleStroke = 0xFFB8C0D0.toInt(),
        aiReplyBg = 0xFFFCE4EC.toInt(),
        aiReplyPressed = 0xFFF8BBD0.toInt(),
        aiPolishBg = 0xFFE3F2FD.toInt(),
        aiPolishPressed = 0xFFBBDEFB.toInt(),
        aiCardBg = 0xFFFFFFFF.toInt(),
        aiCardPressed = 0xFFE5EAF5.toInt(),
        dangerText = 0xFFD32F2F.toInt()
    )

    fun resolvePalette(context: Context): KeyboardPalette {
        val mode = context.applicationContext
            .getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
            .getString("theme_mode", "system") ?: "system"
        return when (mode) {
            "dark" -> DARK
            "light" -> LIGHT
            else -> {
                val nightFlags = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                if (nightFlags == Configuration.UI_MODE_NIGHT_YES) DARK else LIGHT
            }
        }
    }
}
