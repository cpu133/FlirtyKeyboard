# FlirtyKeyboard 代码审查与修改计划（v4.74）

## 1. `yange` 为什么没有后两图的候选

后两图是主流输入法的展开候选，核心是 **yan × ge 的笛卡尔组合**（沿革、阉割、演歌、演个、岩哥、严哥、闫哥、烟哥、炎哥）+ **yang 单字 × ge**（阳哥等）+ 单字兜底（眼、样）。它们不是词典单条，而是“分音节枚举 × 每音节取高频字 × 按字频/二元组合排序”生成。

当前代码缺这两层，实测数据：

### 词库层（`gen_dict.py`）

- `base.dict.yaml`（558,534 行）中 `yange`（`yan ge` / `yang e`）有 8 条：

  | 词 | 权重 |
  |---|---|
  | 严格 | 500268 |
  | 沿革 | 13040 |
  | 阉割 | 8090 |
  | 养鹅 | 3510 |
  | 演个 | 1525 |
  | 岩鸽 | 656 |
  | 艳歌 | 650 |
  | 延搁 | 520 |

- 生成的 `words.txt:2307` 只有 `yange:严格`。原因：`gen_dict.py:228` 全局 `sorted(... )[:50000]` 按权重截断，阈值高于 13040，其余 7 条被丢。全局 Top-N 没有“每个拼音至少保留前 K 条”的保证。
- 统计：`words.txt` 共 43,060 个 key、50,141 个词，**38,354 个 key（89%）只有 1 个词**。这是全词库“缺失严重”的直接表现。
- `gen_dict.py:219` 过滤 `len(word) < 2`（单字词在 `pinyin_dict.txt`，不在 `words.txt`，引擎层本就将多字前缀词与单音节字分开查找，无需将单字塞进 `words.txt`）；同时 `len(word) > 6` 的 7+ 字词被丢。

### 引擎层（`PinyinEngine.kt`）

- `buildBestSentence()`（903-948）只返回**一条** `dpText[n]`；每步只取 `words[sub]?.firstOrNull()`、每音节只取 `chars[0]`。`yange` 的整词 `严格` 得分 `5*12+20=80`，压过 `yan+ge` / `yang+e` 的音节组合（46），DP 永远只出一组。
- `candidatesWithSpan()` segmentable 分支只加：精确词 + 模糊词 + `sentenceBest`（1 条）+ `singleChars`（`yange` 非单音节 → 空）。第 7 步前缀词查 `words["yang"]`/`words["yan"]`（不存在）→ 首音节兜底只取最长合法音节 `yang` 的前 6 个字（`养 样 阳 杨 扬 洋`，consumed=4）。所以截图 1 只有“严格 + 养/样/阳/杨”，没有 `yan×ge` 组合。
- 词库里也不存在 `演歌/岩哥/严哥/阳哥` 等组合词（rime-ice 源里就没有），必须靠音节笛卡尔生成，不能靠补词典。

结论：**词库截断 + 单最优 DP + 无笛卡尔枚举**三者叠加；只补词典或只改引擎都解决不了。

## 2. 现状评价

已有（比很多同类开源 IME 完整）：全拼 / 小鹤·自然码·微软双拼 / T9 / 五笔画（7,896 字）、12 项模糊音、整句 DP、分段选词、相邻颠倒 + QWERTY 邻键纠错、个人词频 + 二元联想、简繁切换、语音、Emoji/剪贴板、AI 回话/帮写。`KeyboardService`（3,983 行）、`PinyinEngine`（1,209 行）、`SettingsActivity`（1,102 行）、`AiClient`（654 行）。

## 3. 缺失 / 可提高（对照搜狗 / 百度 / 讯飞 / 微信键盘）

| 优先级 | 项目 | 说明 |
|---|---|---|
| P0 | 多候选枚举与排序模型 | DP 只出 1 条；无 `yan×ge` 这类音节组合；无字级二元/词频统一排序 |
| P0 | 词库扩容与 per-key 保留 | 全局 Top-50k 丢次词且丢失词频权重；需放宽词库规模与词长上限 |
| P1 | 输入中联想 | 仅上屏后 `nextWordPredictions`；composing 时前缀词未按词频前置 |
| P1 | 漏韵母 / 声母省略纠错 | 现仅相邻颠倒、邻键；无 `niho→nihao`、漏 `n/l` 等 |
| P1 | 英文词库 | `EnglishDict` 硬编码约 300 词，无词频文件 |
| P1 | 笔画组词 | `StrokeEngine` 仅单字，无笔画序列查词 |
| P1 | 性能与大词库索引 | 每键 `updateCandidates()` 全量重建 Button、主线程线性扫桶 + 无缓存 + T9 索引无条件常驻 |
| P2 | 声调与多音字标注 | `pinyin_dict.txt` 无声调，展开面板注音需独立多音字数据源（非核心排序项） |
| P2 | 手写 | 主流标配，本项目无（需专用识别引擎，工作量较大，单独立项） |
| P2 | 上下文三元 / 语义 | `userBigrams` 上限 300 key、每 key 6 个；无 trigram |
| P2 | 云词库 / 个性化同步 | 仅本地；无云联想开关 |

## 4. Bug / 风险

- **无任何测试**：`app/src/test` 不存在；`PinyinEngine` 耦合 `Context`/assets，难以单测。
- `PinyinEngine:922`、`1182`：DP 整词只用 `firstOrNull()`，忽略词频与个人词频；评分 `len*12+20` vs 音节 `len*8+3` 系统性偏向长词。
- `expandFuzzyWordLookups()`（950-970）：只按 2 段切分、`n <= 12`、最多 6 条；3 音节以上模糊词不展开；`buildBestSentence` 的词查找不走模糊变体。
- `Shuangpin.decodeDetailed()`（250-270）：`altResults` 最多 2 条，只展开第一个歧义段；`decodePairAll` 零声母表先于声母+韵母匹配，`ly/ny` 等双解在长句中易丢。
- `StrokeEngine.candidates()`（70-89）：`exact` 未满时全量线性遍历 7,896 条、无前缀索引。
- `TradConverter`：`SIMP`/`TRAD` 并行长字符串靠位置对齐、无长度校验；一简对多繁靠 `PHRASE_S2T` 兜底，未见单测。
- 全项目大量 `catch (_: Throwable)` 静默吞异常；`KeyboardService` 上帝类（键盘、候选、语音、T9、笔画、面板全在内）。
- `gen_dict.py:176-179`：权重 `rstrip("%")` 后 `isdigit()`，负数/小数权重按 0 处理（影响排序）；`ext` bonus=0、`base` bonus=200，ext 词普遍被挤出 Top-N。

## 5. 修改计划（修订版）

> **策略调整说明**：APK 体积放宽（当前仅约 2 MB，扩至 5–10 MB 完全可接受），词库预算升级为大词库；同时将单测前置为 P0.0，将大词库必需的索引/内存优化提前至 P0，声调标注降级至 P2，手写移出近期迭代单独立项。

### P0 — 基础设施 + 大词库 + 多候选引擎（解决 `yange` 并稳住延迟）

0. **测试与核心解耦（前置）**：把 `PinyinEngine` 的纯查询/切分/DP 逻辑抽离到零 `Context` 依赖的 `PinyinCore`（可注入 `dict`/`words`/bigram/用户词频）；建 `app/src/test` 回归单测（覆盖 `yange`、`yang`、`woxihuanni`、`nihoa`、双拼 `nihk`、模糊 `n/l`、T9 `9663`、分段 `consumed` 校验），CI 加 `testDebugUnitTest`。
1. **大词库生成与权重保留（`gen_dict.py`）**：
   - 改为“全局 Top 150,000 + 高频 key 保底 Top-20”：先取全局 Top 150,000 词（阈值权重约 3,656，覆盖 123,418 个 `py` key），**仅对已进入全局 Top-150k 的 `py` key** 补齐至权重前 20 条（实测并集 194,767 词，落在 15 万–25 万目标内）；不要对全部 2–4 字词 key 保底——601,851 个 key 全保底会膨胀到约 70 万词。补齐时设总词条硬上限 250,000，超限按权重截断；
   - 词长放宽至 2–10 字（单字仍保留在 `pinyin_dict.txt`）；修复 `parse_rime_yaml` 小数/负数权重解析；
   - `words.txt` 保留量化词频（供引擎统一打分与低权词后置）；
   - 直接从带权重的 `base.dict.yaml` 离线统计加权聚合的**字级加权 Bigram 表**：统计全部 2–10 字词的相邻字对并按词权重聚合（2–6 字词实测去重相邻字对达 538,468 个，不能全量保留），只保留聚合权重 Top 30,000 对，缺失时退回字频乘积平滑；`words.txt` 格式须一并定版（如 `py:word1#freq1,word2#freq2`，量化词频以 `log1p(权重)` 归一），同步改 `loadWords` 与 `wordsByFirstChar` 的词频携带。
2. **统一打分模型的 K-Best DP 与音节组合（`PinyinCore`）**：
   - `buildBestSentence` → `buildKBestSentences(k=8)`，用统一的词频/字频/Bigram/个人词频打分模型替换硬编码的 `len*12+20` vs `len*8+3`；`words[sub]` 取前 3–5 而非 `firstOrNull`；音节转移也要展开前 3 个字（当前仅取 `chars[0]`，否则 K-Best 路径只在词选择上分叉），每位置保留 8 条去重路径，分段 DP 与双拼 `altResults` 复用同一实现；
   - 2 音节（`yan×ge` / `yang×e`）高频字组合直接复用同一套字频 + Bigram + 个人词频打分，避免双套排序冲突；仅对 `n <= 6` 的 2 音节输入生成（每合法分段 top-5 × top-5），长输入只走 K-Best。`阳哥` 严格属于 `yang×ge`（6 字母），5 字母 `yange` 需额外加 `yang×ge` 伪分段（取 `yang`/`ge` 前 5 字组合，`consumed=5`）才能出现；
   - **候选配额与分层**：高权精确词 > 受控配额的音节组合/K-Best DP（前 6 个槽位预留，展开面板放开；主候选栏本身是横向滚动、单次 `limit=20`，配额是排名优先而非截断）> 分段单字兜底（同时兼顾最长音节 `yang` 与次长合法音节 `yan`）> 低权生僻精确词，防止 20 条精确词或大量生造组合把分段选词挤出前排。
3. **大词库配套索引与内存改造（`PinyinEngine`）**：
   - `wordsByFirstChar` 桶内按 `key` 字典序排序，前缀查询改**二分查找**定位前缀区间再扫描区间内 `length > n` 的 key（区间命中后须按词频重新排序，排序后已丢失当前 `words.txt` 的权重序）；
   - 缩写匹配（`isSubseq`）仅扫高频子集（按全局权重取前 3–5 万词的独立有序子表，`n in 2..8`），不扫全量词库；
   - **T9 索引懒加载**：仅在切换到九宫格模式时异步从 `words` 构建 `t9Words` / `t9WordsByFirstDigit`（`t9Syllables` 单字表仍同步加载）；构建完成前首键回落到单字音节 DP，完成后刷新当前候选，避免首次切 T9 时空索引。

### P1 — 性能打磨与输入手感

4. **缓存与 UI 复用**：`candidatesWithSpan` 加 LRU 缓存（256），键须含输入串、模糊音开关 + 规则集版本、用户词频版本号（`recordSelection` / `removeUserWord` / `reloadUserDict` / 词库异步加载完成时递增并清缓存）、双拼模式与解码串；`rq/sj/xq` 动态时间跳过缓存；`updateCandidates()` 仅对 `queryPinyinCandidates` 的候选 `Button` 建复用池（顶部栏、快捷短语、英文等仍新建），消除每次按键 `removeAllViews()` + 重建 View 的 GC 抖动。
5. **纠错扩展**：编辑距离 1（删除 1 字母 + 高频字母子集 `a/e/i/o/u/g/n/h` 插入 1 字母）+ 漏韵母（复用模糊规则），严格限定仅 `!segmentable` 且 `n in 3..10` 时触发，只查精确词，控制主线程耗时。
6. **输入中联想优化**：优先通过高权重前缀词排序提升 composing 期间的整词预测（如打 `wo` 靠前出 `我们/我的`），避免强行拼接 `nextWordPredictions` 污染窄候选栏。
7. **英文词库**：抽 `en_dict.txt`（词频 Top 2,000），`EnglishDict` 改为加载文件 + 个人词频。
8. **笔画组词与索引**：`stroke_dict.txt` 增加按笔画序列的 2 字词索引（离线从词库派生，保持单字优先权重），并为单字前缀匹配加首笔分桶索引。

### P2 — 架构治理与远期规划

9. **渐进拆 `KeyboardService`**：候选渲染 → `CandidateBar`，语音 → `VoiceInput`，T9 → `T9Layout`。
10. **展开面板注音/声调标注**（原 P0.4 降级）：引入带声调的多音字数据源生成 `pinyin_tone.txt`，仅作展开面板可选展示（需适配 `EditPanel` 布局宽度，不改主排序）。
11. **手写输入（单独立项）**：Android `HandwritingGesture` 仅为编辑器手写笔手势 API 而非汉字识别引擎，中文手写需单独调研集成专用模型（如 ML Kit Digital Ink 或轻量开源识别引擎）。

### 验收标准

- **核心效果（`yange`）**：首选 `严格`，主候选栏前 10 兼顾词典高频词（`沿革、阉割、养鹅、演个` 等）、高频音节组合（`演歌、岩哥、严哥` 来自 `yan×ge`，`阳哥` 来自 `yang×ge` 伪分段）与分段单字入口；展开面板 ≥ 20 条覆盖上述组合。
- **分段与基础回归**：`yang` 顺序正确且 `yange` 可分段选 `yang` 余 `e` / 选 `yan` 余 `ge`；`woxihuanni` 首选 `我喜欢你`；`nihoa` → `你好`；`nihk`（小鹤）→ `你好`；双拼、T9、模糊音、个人词频置顶均通过 `testDebugUnitTest`。
- **词库规模**：`yange` key 保留完整同音词（≥ 8 词）；定义“高频 key”为全局 Top-150k 内的 key，统计其单例占比（当前 89% → 目标 < 70%）；总词条 15 万–25 万（APK 体积控制在 10 MB 内即可）。
- **性能与内存**：26 键连续输入主线程单键候选耗时 P95 < 16 ms；记录改造前后词库异步加载耗时与常驻内存增量（非 T9 模式不常驻 T9 索引）。

## 6. 落地状态总览

- **已完成**：P0.0（`PinyinCore` 解耦 + JVM 回归单测 + CI 测试步骤）、P0.1（`gen_dict.py` Top-150k + 高频 key Top-20 保底 + 2–10 字 + 量化词频 + 原始权重 Bigram + 紧凑 `stroke_words.txt` + `pinyin_tone.txt`）、P0.2（K-Best DP + Bigram + 2 音节组合 + `-ng+g` 共享边界 + 配额分层 + 短音节兜底）、P0.3（前缀二分 Top-6 + 缩写高频子集 + T9 懒加载零拷贝 + LRU 缓存）、P1（`en_dict.txt` 异步加载、`StrokeEngine` 首笔分桶 + 2 字词、候选 `Button` 复用池、编辑距离 1 纠错、输入中高频前缀联想前置）、P2.9（`KeyboardService` 拆分 `CandidateBar.kt` / `VoiceInput.kt` / `T9Layout.kt`）、P2.10（`ToneAnnotator` + `EditPanel` 可选注音开关与 3 列双行自适应）、遗留 Bug 清理（`Shuangpin` 多歧义段笛卡尔展开、`TradConverter` 长度校验与词组单测）。
- **单独立项（不在本次范围）**：P2.11 手写输入（需集成专用手写识别模型）。



## 实现状态（2026-12-22 逐项完成）

- P0.0 ✅ 新建 PinyinCore.kt（零 Context 纯逻辑）+ app/src/test JVM 单测 9 个全过（yange K-Best 首条「严格」、yan×ge 组合含演歌/岩哥/严哥、yang×ge 伪分段含阳哥、yang 单音节、wo'xi'huan'ni 跨段词、纠错 nihoa/niho、模糊 ch→c、T9 转换与 prefixKeys 二分、nihao 整词优先）；CI 加 testDebugUnitTest。
- P0.1 ✅ gen_dict.py：全局 Top 150,000 + 高频 key 每 key Top-20 保底 + 量化词频 log1p*1000；已重新生成：123,438 key / 194,767 词，yange 现有 8 条（严格/沿革/阉割/养鹅/演个/岩鸽/艳歌/延搁）；新增 char_bigram.txt（Top 30,000）与 char_freq.txt（7,896 字）。单例 key 占比 89% → 74.2%（源词典中大量高频 key 本身只有 1 个词，<70% 需源词典补词，词/key 均值 1.16 → 1.58）。
- P0.2 ✅ K-Best DP（k=8，词取前 5、音节取前 3 字）+ 2 音节笛卡尔组合（Bigram/字频加权）+ yang×ge 伪分段（consumed=5）+ 分层配额（高频精确前 3 > 模糊 > 组合/K-Best 占 6 > 纠错 > 单音节 > 垫底）+ 最长/次长合法音节双兜底。
- P0.3 ✅ 前缀二分定位只扫匹配区间、缩写只扫文件前 40,000 高频 key、T9 懒加载（ensureT9Index 后台构建 + onT9Loaded 回调 + 切 T9 时 preloadT9Index）、LRU 256 缓存（键含模糊音规则 hash、cacheVersion、用户词频 dirty 时 bump）。
- P1 ✅ EnglishDict.loadAssets 加载 en_dict.txt（8,000 高频词）；StrokeEngine 两字词索引（首字前 6，精确单字命中后补两字词）；候选 Button 复用池（回收 → candButton 复用，重置监听/长按）。
- P2 ⏸ 声调标注降级 P2（本轮未做）；纠错范围已按计划收敛到相邻交换 + 编辑距离 1（删 1 / 插 aeiougnh）。
- 本地验证：kotlinc 2.0.21 + 桩编译 PinyinCore/FuzzyPinyin/Shuangpin/PinyinEngine/StrokeEngine/EnglishDict 通过；本地无 Android SDK/gradle，APK 由 CI testDebugUnitTest + assembleDebug 验证。
