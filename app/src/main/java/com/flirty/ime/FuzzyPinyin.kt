package com.flirty.ime

import android.content.Context

data class FuzzyRule(
    val key: String,
    val label: String,
    val defaultEnabled: Boolean
)

/**
 * 细粒度 12 项模糊拼音规则：
 * z=zh, c=ch, s=sh, an=ang, en=eng, in=ing, l=n, f=h, r=l, k=g, ian=iang, uan=uang
 */
object FuzzyPinyin {

    const val KEY_Z_ZH = "z_zh"
    const val KEY_C_CH = "c_ch"
    const val KEY_S_SH = "s_sh"
    const val KEY_AN_ANG = "an_ang"
    const val KEY_EN_ENG = "en_eng"
    const val KEY_IN_ING = "in_ing"
    const val KEY_L_N = "l_n"
    const val KEY_F_H = "f_h"
    const val KEY_R_L = "r_l"
    const val KEY_K_G = "k_g"
    const val KEY_IAN_IANG = "ian_iang"
    const val KEY_UAN_UANG = "uan_uang"

    val ALL_RULES: List<FuzzyRule> = listOf(
        FuzzyRule(KEY_Z_ZH, "z = zh", true),
        FuzzyRule(KEY_C_CH, "c = ch", true),
        FuzzyRule(KEY_S_SH, "s = sh", true),
        FuzzyRule(KEY_AN_ANG, "an = ang", false),
        FuzzyRule(KEY_EN_ENG, "en = eng", true),
        FuzzyRule(KEY_IN_ING, "in = ing", true),
        FuzzyRule(KEY_L_N, "l = n", false),
        FuzzyRule(KEY_F_H, "f = h", false),
        FuzzyRule(KEY_R_L, "r = l", false),
        FuzzyRule(KEY_K_G, "k = g", false),
        FuzzyRule(KEY_IAN_IANG, "ian = iang", false),
        FuzzyRule(KEY_UAN_UANG, "uan = uang", false)
    )

    private fun prefKey(ruleKey: String) = "fuzzy_rule_$ruleKey"

    fun loadEnabledRules(context: Context): Set<String> {
        val prefs = context.applicationContext.getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
        val out = HashSet<String>()
        for (rule in ALL_RULES) {
            if (prefs.getBoolean(prefKey(rule.key), rule.defaultEnabled)) {
                out.add(rule.key)
            }
        }
        return out
    }

    fun isRuleEnabled(context: Context, rule: FuzzyRule): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getBoolean(prefKey(rule.key), rule.defaultEnabled)
    }

    fun setRuleEnabled(context: Context, ruleKey: String, enabled: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(prefKey(ruleKey), enabled).apply()
    }

    /** 按已启用的模糊音规则展开单个音节的所有合法变体。 */
    fun expandSyllable(syl: String, enabledRules: Set<String>): List<String> {
        if (syl.isEmpty() || enabledRules.isEmpty()) return listOf(syl)

        // 1. 声母模糊展开
        val initials = LinkedHashSet<String>()
        initials.add(syl)
        when {
            syl.startsWith("zh") -> if (KEY_Z_ZH in enabledRules) initials.add("z" + syl.substring(2))
            syl.startsWith("ch") -> if (KEY_C_CH in enabledRules) initials.add("c" + syl.substring(2))
            syl.startsWith("sh") -> if (KEY_S_SH in enabledRules) initials.add("s" + syl.substring(2))
            syl.startsWith("z") && syl.length > 1 -> if (KEY_Z_ZH in enabledRules) initials.add("zh" + syl.substring(1))
            syl.startsWith("c") && syl.length > 1 -> if (KEY_C_CH in enabledRules) initials.add("ch" + syl.substring(1))
            syl.startsWith("s") && syl.length > 1 -> if (KEY_S_SH in enabledRules) initials.add("sh" + syl.substring(1))
            syl.startsWith("n") && syl.length > 1 -> if (KEY_L_N in enabledRules) initials.add("l" + syl.substring(1))
            syl.startsWith("l") && syl.length > 1 -> {
                if (KEY_L_N in enabledRules) initials.add("n" + syl.substring(1))
                if (KEY_R_L in enabledRules) initials.add("r" + syl.substring(1))
            }
            syl.startsWith("r") && syl.length > 1 -> if (KEY_R_L in enabledRules) initials.add("l" + syl.substring(1))
            syl.startsWith("f") && syl.length > 1 -> if (KEY_F_H in enabledRules) initials.add("h" + syl.substring(1))
            syl.startsWith("h") && syl.length > 1 -> if (KEY_F_H in enabledRules) initials.add("f" + syl.substring(1))
            syl.startsWith("k") && syl.length > 1 -> if (KEY_K_G in enabledRules) initials.add("g" + syl.substring(1))
            syl.startsWith("g") && syl.length > 1 -> if (KEY_K_G in enabledRules) initials.add("k" + syl.substring(1))
        }

        // 2. 韵母模糊展开（先匹配 ian/iang、uan/uang，再匹配普通 an/ang，避免误串联）
        val all = LinkedHashSet<String>()
        for (v in initials) {
            all.add(v)
            when {
                v.endsWith("iang") -> if (KEY_IAN_IANG in enabledRules) all.add(v.dropLast(1))
                v.endsWith("ian") -> if (KEY_IAN_IANG in enabledRules) all.add(v + "g")
                v.endsWith("uang") -> if (KEY_UAN_UANG in enabledRules) all.add(v.dropLast(1))
                v.endsWith("uan") -> if (KEY_UAN_UANG in enabledRules) all.add(v + "g")
                v.endsWith("ang") -> if (KEY_AN_ANG in enabledRules) all.add(v.dropLast(1))
                v.endsWith("an") -> if (KEY_AN_ANG in enabledRules) all.add(v + "g")
                v.endsWith("eng") -> if (KEY_EN_ENG in enabledRules) all.add(v.dropLast(1))
                v.endsWith("en") -> if (KEY_EN_ENG in enabledRules) all.add(v + "g")
                v.endsWith("ing") -> if (KEY_IN_ING in enabledRules) all.add(v.dropLast(1))
                v.endsWith("in") -> if (KEY_IN_ING in enabledRules) all.add(v + "g")
            }
        }
        return all.toList()
    }
}
