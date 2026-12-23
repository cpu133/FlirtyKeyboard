package com.flirty.ime

import android.content.Context

/**
 * 轻量多音字声调标注器（供展开候选面板可选注音，不参与主候选排序）：
 * - 数据源 assets/pinyin_tone.txt（格式：字:带声调拼音1,带声调拼音2）
 * - 支持结合当前输入拼音对多音字消歧（如长 -> cháng / zhǎng，阳 -> yáng）
 */
object ToneAnnotator {

    @Volatile
    private var charTones: Map<Char, List<String>> = emptyMap()

    @Volatile
    private var loaded: Boolean = false

    fun ensureLoaded(ctx: Context, onLoaded: (() -> Unit)? = null) {
        if (loaded) return
        val appCtx = ctx.applicationContext
        Thread({
            if (loaded) return@Thread
            try {
                val map = HashMap<Char, List<String>>(8192)
                appCtx.assets.open("pinyin_tone.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        val sep = line.indexOf(':')
                        if (sep == 1 && sep < line.length - 1) {
                            val readings = line.substring(sep + 1).split(',').filter { it.isNotEmpty() }
                            if (readings.isNotEmpty()) map[line[0]] = readings
                        }
                    }
                }
                charTones = map
                loaded = true
                onLoaded?.invoke()
            } catch (_: Throwable) {
            }
        }, "ToneDictLoader").apply { isDaemon = true }.start()
    }

    /** 仅用于单元测试注入自定义声调表。 */
    internal fun setTableForTest(table: Map<Char, List<String>>) {
        charTones = table
        loaded = true
    }

    /** 去除声调符号，将带调拼音还原为纯 ASCII 音节（用于多音字匹配）。 */
    fun stripTone(tonePinyin: String): String = buildString(tonePinyin.length) {
        for (c in tonePinyin) {
            append(
                when (c) {
                    'ā', 'á', 'ǎ', 'à' -> 'a'
                    'ē', 'é', 'ě', 'è' -> 'e'
                    'ī', 'í', 'ǐ', 'ì' -> 'i'
                    'ō', 'ó', 'ǒ', 'ò' -> 'o'
                    'ū', 'ú', 'ǔ', 'ù' -> 'u'
                    'ǖ', 'ǘ', 'ǚ', 'ǜ', 'ü' -> 'v'
                    'ń', 'ň', 'ǹ' -> 'n'
                    'ḿ' -> 'm'
                    else -> c.lowercaseChar()
                }
            )
        }
    }

    /** 查询单个汉字的带声调拼音；若提供上下文拼音串，则优先匹配读音落在上下文中的多音字读法。 */
    fun readingFor(ch: Char, contextPy: String = ""): String? {
        val list = charTones[ch] ?: return null
        if (list.size == 1 || contextPy.isEmpty()) return list.first()
        val lowerCtx = contextPy.lowercase().replace("'", "")
        for (r in list) {
            val plain = stripTone(r)
            if (plain.isNotEmpty() && lowerCtx.contains(plain)) return r
        }
        return list.first()
    }

    /** 为 1–2 字中文候选生成紧凑注音（如 "yáng" / "yáng gē"）；3 字以上或无声调数据时返回 null。 */
    fun annotate(text: String, contextPy: String = ""): String? {
        if (text.isEmpty() || text.length > 2) return null
        val parts = ArrayList<String>(text.length)
        for (ch in text) {
            val r = readingFor(ch, contextPy) ?: return null
            parts.add(r)
        }
        return parts.joinToString(" ")
    }
}
