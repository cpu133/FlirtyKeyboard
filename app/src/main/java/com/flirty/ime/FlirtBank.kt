package com.flirty.ime

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 聊骚模式语料：触发词 -> 回复建议；分类弹药库；以及 AI 动态情话缓存与个人收藏持久化。 */
object FlirtBank {

    private const val PREF_FAV_PHRASES = "flirt_fav_phrases"
    private const val PREF_DYNAMIC_CACHE = "flirt_dynamic_cache"
    private const val MAX_FAVORITES = 80

    /** 关键词触发：对方消息里含这些词时，候选栏优先给神回复。 */
    val triggers: List<Pair<Regex, List<String>>> = listOf(
        Regex("在吗|在干嘛|在呢|干嘛呢|干什么|忙吗") to listOf(
            "在呀，刚在想一个人，原来是你",
            "在，等你消息等到手机都烫了",
            "本来无聊的，看到你消息就满了",
            "不忙，忙的是想你这件事，排期满了"
        ),
        Regex("晚安|睡了|去睡|困了") to listOf(
            "晚安，梦里见，记得给我留个位置",
            "睡吧，我替你守着月亮",
            "晚安，明天醒来第一句话想听你的",
            "快点睡，不然我要溜进你梦里检查了"
        ),
        Regex("早安|早起|起床") to listOf(
            "早安，今天的太阳是我派的，专门照你",
            "醒了吗？我的早安已经排队在你枕边了",
            "早起的人有早餐，早起的人有我的问候"
        ),
        Regex("吃[了吗饭]|饿|外卖|做饭") to listOf(
            "吃了，不过还是差点营养——差你请我吃",
            "吃什么不重要，重要的是跟谁吃，你说是吧",
            "等你一起吃饭，我就能多吃两碗",
            "以后你的外卖我承包了，备注写：多给点肉"
        ),
        Regex("哈哈|呵呵|笑|笑死") to listOf(
            "你笑的样子，我脑补出来了，好看",
            "笑一个，再笑一个，宠溺.jpg",
            "别光哈哈，打字让我看看你可爱",
            "你一笑，我这边的烦恼就集体退群了"
        ),
        Regex("想[你了]|想你|想我") to listOf(
            "这么巧，我的想法跟你撞车了",
            "想的话，就要说出来给我听",
            "我也想，想见你，不是想",
            "想我就对了，这题你答对了"
        ),
        Regex("喜欢|爱你|表白|心动") to listOf(
            "我也喜欢你，从你说出口之前就开始了",
            "那……我要不要负责一辈子？",
            "收到了，会好好保管，不退货那种",
            "我也对你心动，证据确凿，认罪认罚"
        ),
        Regex("累|辛苦|加班|难过|烦|不开心|哭|委屈|emo") to listOf(
            "过来，肩膀借你，租金是一个抱抱",
            "别怕，天塌下来我先顶着，你负责喊加油",
            "不烦，有我在，慢慢说",
            "今天辛苦了，奖励你一个不用还的拥抱"
        ),
        Regex("干嘛|啥|什么|为什么|怎么") to listOf(
            "在计算和你聊天的第几句话了",
            "在思考怎么回你，才显得我不太紧张",
            "在等你找我，被你猜中了"
        ),
        Regex("照片|selfie|自拍|好看|帅|美", RegexOption.IGNORE_CASE) to listOf(
            "好看是好看，就是有点费我的心跳",
            "你这张，建议永久收藏，署名：我",
            "别发了，再发我就要截图当壁纸了"
        ),
        Regex("生日|快乐|节日|新年|christmas|圣诞", RegexOption.IGNORE_CASE) to listOf(
            "生日快乐，愿望分我一个，不用谢",
            "节日快乐，礼物我准备小了——怕你拿不动",
            "今年的愿望：你的快乐归我管"
        ),
        Regex("有对象|男朋友|女朋友|单身|谈过") to listOf(
            "现在没有，等你了",
            "单身多年，就缺一个你这样的小学毕业式爱情",
            "谈过几次，经验值都攒着，等一个你"
        )
    )

    /** 分类弹药库，供「撩」面板点选。 */
    val categories: List<Pair<String, List<String>>> = listOf(
        "土味情话" to listOf(
            "你知道我为什么感冒吗？因为我对你没有抵抗力",
            "你猜我想去哪？你的心里",
            "我最近超重了，因为心里装了个你",
            "属什么的？属我心的",
            "你有点缺德——缺我的德",
            "我发现你这个人，很不对劲——对我的心跳不对劲",
            "你知道我的缺点吗？缺点你",
            "我姓福，幸福的福，也属于你"
        ),
        "日常关心" to listOf(
            "降温了，别只要风度不要温度",
            "记得吃饭，不然我担心到睡不着",
            "早点睡，熬夜的话眼角纹会找我告状",
            "今天累不累？报告一下，我来心疼",
            "下雨了带伞，没带就来我这边，我这边有你",
            "天冷了，多穿点，我的关心当秋裤穿"
        ),
        "幽默接梗" to listOf(
            "你这消息发得，正好发到我心巴上",
            "收到，已收藏，可循环播放那种",
            "就离谱，我还没聊够你又要出现",
            "完了，聊你聊上瘾了算工伤吗",
            "你消息回这么慢，是在攒截图发朋友圈吗",
            "我怀疑你是wifi，不然我怎么一直想连你"
        ),
        "暧昧升级" to listOf(
            "我们这样聊，算不算异地恋",
            "下次见面，我请你喝奶茶，你请我开心",
            "我这个人没什么原则，就是对你没原则",
            "要不要试试，把我从列表聊成特别关注",
            "我数到三，你就从朋友变成我的特别关心",
            "以后我的备注，想听你亲口说一个"
        ),
        "夸奖" to listOf(
            "你今天的声音，听起来比昨天更想让人聊通宵",
            "你这人，连打字都这么好看",
            "你的品味我服了，比如选中了我",
            "别人说好看不算好看，你说好看才算",
            "你认真说话的样子，最犯规"
        ),
        "撒娇卖乖" to listOf(
            "求投喂，今日份的开心额度用完了",
            "理理我，不然我要满地打滚了",
            "你回消息这么慢，是在考验我的耐心吗——是的，我认输",
            "给我留一盏语音的门，好不好"
        ),
        "约见面" to listOf(
            "周末有空吗？我带奶茶，你带笑",
            "那家店的甜点不错，就差一个你",
            "见一面吧，隔着屏幕聊天，费电",
            "走，去看电影，你选片，我选座——挨着你"
        ),
        "深夜情感" to listOf(
            "深夜的月亮和我，都醒着，你也是吗",
            "这个点还没睡，是在等谁的消息？我举手了",
            "深夜适合说真话：我想你了，行了吧"
        )
    )

    private val recentRewrites = LinkedHashSet<String>()
    private var rewriteRot = 0

    /** 智能改写：把对方复制的话变成撩版回复；线程安全轮转 + FIFO 淘汰避免重复。 */
    @Synchronized
    fun rewrite(context: String): List<String> {
        if (context.isBlank()) return emptyList()
        val s = context.trim().take(30)
        val templates = ArrayList<() -> String>()
        templates.add { "你说「$s」，我反复读了五遍，每遍都心跳" }
        templates.add { "收到「$s」，已设为今日份开心来源" }
        templates.add { "就喜欢看你说话的样子，连标点都可爱" }
        templates.add { "「$s」——记下了，以后拿这句跟你耍赖" }
        templates.add { "「$s」？重复一遍，我用听的，不，用想的" }
        templates.add { "你这句我截屏了，证据：你主动找我说话" }
        if (Regex("[?？]|吗|呢|什么|怎么|哪").containsMatchIn(context)) {
            templates.add(0) { "别问啦，问就是想你，标准答案" }
            templates.add(0) { "这题我会：答案是你，解释也是你" }
        }
        val trig = matchTriggers(context)
        val out = ArrayList<String>()
        out.addAll(trig.shuffled().take(2))
        // 轮转起点 + 跳过最近用过的；若已耗尽则按 FIFO 淘汰旧记录避免返回空列表
        var i = rewriteRot
        var guard = 0
        while (out.size < 5 && guard < templates.size * 2) {
            val t = templates[i % templates.size].invoke()
            if (t !in recentRewrites && t !in out) out.add(t)
            i++
            guard++
        }
        if (out.size < 3) {
            val toDrop = (recentRewrites.size / 2).coerceAtLeast(1)
            val it = recentRewrites.iterator()
            var dropped = 0
            while (it.hasNext() && dropped < toDrop) {
                it.next()
                it.remove()
                dropped++
            }
            guard = 0
            while (out.size < 5 && guard < templates.size) {
                val t = templates[i % templates.size].invoke()
                if (t !in out) out.add(t)
                i++
                guard++
            }
        }
        rewriteRot = i % templates.size
        for (item in out) {
            recentRewrites.remove(item)
            recentRewrites.add(item)
        }
        val it = recentRewrites.iterator()
        while (recentRewrites.size > 60 && it.hasNext()) {
            it.next()
            it.remove()
        }
        return out.distinct().take(6)
    }

    /** 根据对方最近消息挑触发回复；没有命中返回空。 */
    fun matchTriggers(context: String): List<String> {
        val out = ArrayList<String>()
        for ((re, replies) in triggers) {
            if (re.containsMatchIn(context)) {
                out.addAll(replies)
                if (out.size >= 6) break
            }
        }
        return out
    }

    /** 读取用户收藏/自建的情话列表（按最新在前）。 */
    fun loadFavorites(ctx: Context): MutableList<String> {
        val raw = ctx.getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(PREF_FAV_PHRASES, null) ?: return mutableListOf()
        val list = mutableListOf<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty() && s !in list) list.add(s)
            }
        } catch (_: Throwable) {
        }
        return list
    }

    private fun saveFavorites(ctx: Context, list: List<String>) {
        val arr = JSONArray()
        for (s in list.take(MAX_FAVORITES)) arr.put(s)
        ctx.getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(PREF_FAV_PHRASES, arr.toString())
            .apply()
    }

    fun isFavorite(ctx: Context, text: String): Boolean =
        text.trim() in loadFavorites(ctx)

    /** 切换收藏状态；返回切换后是否已收藏。 */
    fun toggleFavorite(ctx: Context, text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        val list = loadFavorites(ctx)
        val added = if (clean in list) {
            list.remove(clean)
            false
        } else {
            list.add(0, clean)
            true
        }
        saveFavorites(ctx, list)
        return added
    }

    /** 手动新增/置顶一条自建情话。 */
    fun addFavorite(ctx: Context, text: String): Boolean {
        val clean = text.trim()
        if (clean.isEmpty()) return false
        val list = loadFavorites(ctx)
        list.remove(clean)
        list.add(0, clean)
        saveFavorites(ctx, list)
        return true
    }

    fun removeFavorite(ctx: Context, text: String): Boolean {
        val clean = text.trim()
        val list = loadFavorites(ctx)
        val removed = list.remove(clean)
        if (removed) saveFavorites(ctx, list)
        return removed
    }

    /** 读取某分类下最近一次 AI 动态生成的情话缓存。 */
    fun loadDynamicForCategory(ctx: Context, category: String): List<String> {
        val raw = ctx.getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
            .getString(PREF_DYNAMIC_CACHE, null) ?: return emptyList()
        return try {
            val obj = JSONObject(raw)
            val arr = obj.optJSONArray(category) ?: return emptyList()
            val out = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty() && s !in out) out.add(s)
            }
            out
        } catch (_: Throwable) {
            emptyList()
        }
    }

    /** 保存某分类下 AI 最新生成的情话到本地缓存（自动随 JSON 备份导出）。 */
    fun saveDynamicForCategory(ctx: Context, category: String, items: List<String>) {
        val prefs = ctx.getSharedPreferences(AiClient.PREFS_NAME, Context.MODE_PRIVATE)
        val obj = try {
            JSONObject(prefs.getString(PREF_DYNAMIC_CACHE, null) ?: "{}")
        } catch (_: Throwable) {
            JSONObject()
        }
        val arr = JSONArray()
        for (s in items.map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(10)) {
            arr.put(s)
        }
        obj.put(category, arr)
        prefs.edit().putString(PREF_DYNAMIC_CACHE, obj.toString()).apply()
    }
}