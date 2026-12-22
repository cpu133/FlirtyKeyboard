package com.flirty.ime

import android.content.Context

/**
 * 五笔画输入引擎：
 * 1=横(一) 2=竖(丨) 3=撇(丿) 4=点/捺(丶) 5=折(┐) *=任意单笔画通配符
 * 资产文件 stroke_dict.txt 按字频降序排列，格式为「字:笔画数字串」。
 */
class StrokeEngine(
    context: Context,
    private val onLoaded: (() -> Unit)? = null
) {

    private val appContext = context.applicationContext

    @Volatile
    private var entries: List<Pair<String, String>> = emptyList()

    val idleSuggestions: List<String> = listOf(
        "我", "你", "在", "这", "不", "是", "一", "的", "了", "好", "有", "个"
    )

    init {
        Thread({
            try {
                val list = ArrayList<Pair<String, String>>(4000)
                appContext.assets.open("stroke_dict.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        val sep = line.indexOf(':')
                        if (sep == 1 && sep < line.length - 1) {
                            list.add(line.substring(0, 1) to line.substring(sep + 1))
                        }
                    }
                }
                entries = list
                onLoaded?.invoke()
            } catch (_: Throwable) {
            }
        }, "StrokeDictLoader").start()
    }

    /** 将数字笔画串转为可读符号，如 "312" -> "丿一丨"。 */
    fun formatStrokes(pattern: String): String = buildString(pattern.length) {
        for (c in pattern) {
            append(
                when (c) {
                    '1' -> '一'
                    '2' -> '丨'
                    '3' -> '丿'
                    '4' -> '丶'
                    '5' -> '┐'
                    '*' -> '*'
                    else -> c
                }
            )
        }
    }

    private fun matchesPrefix(code: String, pattern: String): Boolean {
        if (code.length < pattern.length) return false
        for (i in pattern.indices) {
            val p = pattern[i]
            if (p != '*' && code[i] != p) return false
        }
        return true
    }

    /** 按字频返回匹配候选：精确笔画长度优先，其次前缀匹配。 */
    fun candidates(pattern: String, limit: Int = 24): List<String> {
        if (pattern.isEmpty()) return idleSuggestions.take(limit)
        val data = entries
        if (data.isEmpty()) return emptyList()

        val exact = ArrayList<String>(limit)
        val prefix = ArrayList<String>(limit)
        val pLen = pattern.length

        for ((ch, code) in data) {
            if (!matchesPrefix(code, pattern)) continue
            if (code.length == pLen) {
                if (exact.size < limit) exact.add(ch)
            } else if (exact.size + prefix.size < limit) {
                prefix.add(ch)
            }
            if (exact.size >= limit) break
        }
        return (exact + prefix).take(limit)
    }
}
