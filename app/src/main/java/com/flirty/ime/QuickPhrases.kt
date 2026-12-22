package com.flirty.ime

import android.content.Context
import org.json.JSONObject

/**
 * 快捷短语（常用语 / Text Expansion）：
 * 支持在设置页自定义「快捷码 -> 展开内容」（如 yx -> 邮箱、dz -> 地址、dh -> 手机号），
 * 打字时匹配快捷码自动展示在候选栏最前，一键上屏。
 */
object QuickPhrases {

    private const val PREF_KEY = "quick_phrases_json"

    fun load(context: Context): LinkedHashMap<String, String> {
        val prefs = context.applicationContext.getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(PREF_KEY, null)
        val map = LinkedHashMap<String, String>()
        if (raw.isNullOrBlank()) return map
        try {
            val obj = JSONObject(raw)
            for (k in obj.keys()) {
                val v = obj.optString(k, "")
                if (k.isNotBlank() && v.isNotBlank()) {
                    map[k.lowercase()] = v
                }
            }
        } catch (_: Throwable) {
        }
        return map
    }

    fun save(context: Context, phrases: Map<String, String>) {
        val obj = JSONObject()
        for ((k, v) in phrases) {
            val cleanKey = k.trim().lowercase()
            val cleanVal = v.trim()
            if (cleanKey.isNotEmpty() && cleanVal.isNotEmpty()) {
                obj.put(cleanKey, cleanVal)
            }
        }
        context.applicationContext
            .getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_KEY, obj.toString())
            .apply()
    }

    /** 匹配当前输入的快捷短语：精确匹配优先，其次前缀匹配（至少 2 字母）。 */
    fun match(phrases: Map<String, String>, input: String): List<String> {
        val key = input.trim().lowercase()
        if (key.isEmpty() || phrases.isEmpty()) return emptyList()
        val out = ArrayList<String>(4)
        phrases[key]?.let { out.add(it) }
        if (key.length >= 2) {
            for ((k, v) in phrases) {
                if (k.length > key.length && k.startsWith(key) && v !in out) {
                    out.add(v)
                    if (out.size >= 3) break
                }
            }
        }
        return out
    }
}
