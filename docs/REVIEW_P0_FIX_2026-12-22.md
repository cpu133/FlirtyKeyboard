# 复查：P0 修复提交（a8dc6d5）

> 范围：`a8dc6d5 fix(p0): raise DP maxWordLen to 24, cap typo DP, unify T9 scoring, strip en_dict BOM, dedupe TradConverter, harden backup & debounce user dict saves`
> + 前置两提交 `e725d19`（`KEY_N_L` → `KEY_L_N`）、`e596d44`（小鹤 `nihc` / 自然码 `nihk`）。
> 工作区干净（`git status` 无未提交改动）；`docs/REVIEW_2026-12-22.md` 已随 `a8dc6d5` 入库。
> 本地仍无 Gradle / Kotlin 编译器 / Android SDK，结论以静态核对 + Python 对拍为准，**未本地跑通 `testDebugUnitTest`**，需 CI 兜底。

## 1. 逐项兑现

| 计划项 | 状态 | 证据 / 说明 |
|---|---|---|
| B1 DP 上限 12 → 24 | ✅ | `PinyinCore.kt:193`（`buildKBestSentences`）与 `:511`（`buildBestT9Sentence`）均 `minOf(24, n - i)`。新测 `longPinyinWordOver12CharsHitByDpAndT9` 用 14 字母 `zhonghuarenmin` 验全拼 DP + T9 DP。残余：`words.txt` 仍有 **187 个 > 24 字母** key（如 `quanmianjianshexiaokangshehui`），整词精确查找兜底，DP 子段仍拿不到；24 是性能折中，可接受 |
| B2 纠错 DP 收敛 | ✅（有取舍，见 §2.1） | `PinyinCore.kt:434-458`：交换先 O(1) 查 `words` / 单音节 `dict`，未命中且 `n ≤ 8` 时只收集最多 2 个 `dpFallbacks`，循环后统一跑 k=1 DP；不再每个交换都跑 DP |
| B4 T9 打分统一 | ✅ | `PinyinCore.kt:519,539` 词用 `wordScore`、单字用 `charScore`、均加 `bigramScore * 0.15`，与全拼同量纲；新测 `t9SentenceRespectsUserFreq`：`nihao` 个人词频 5 使 `泥嚎`（8000）压过 `你好`（11000），`wordScore` 中 `userCount * 2.0`（`:170`）起作用。单字不再只取 `firstOrNull`，改查前 2 个音节 × 前 2 个字（`:536,546`） |
| B3 `en_dict` BOM | ✅ | 资产首行去 BOM（`git show` 首字节已为 `the`）；`EnglishDict.kt:68` 读入再 `removePrefix("\uFEFF")` 双保险；新测 `enDictAssetHasNoBomAndStartsWithThe` 验字节 + 首行。注：该测用相对路径 `src/main/assets/...`，依赖 Gradle 单元测试工作目录为 `app/` 模块，CI 下成立 |
| B5 简繁去重 | ✅ | Python 对拍 `HEAD~1`：旧表 2624 字符 / 2565 唯一，新表 2565 / 2565 对齐；旧表重复字无一处繁体冲突（`old conflicting simp: {}`）、映射与首次出现完全一致——纯清理，无语义变化。新测 `uniqueSimpCount()` 锁定不回归 |
| B6 备份加固 | ✅ | `SettingsActivity.kt`：导出加 `schema_version: 1`、跳过 `ai_key`（默认脱敏，Toast 说明）；流为 null 时抛异常走失败 Toast（不再静默成功）；导入保留旧 `ai_key`（备份无 key 时不清空），`schema_version` 跳过不写入 prefs |
| B7 落盘防抖 | ✅ | `PinyinEngine.kt:178` `newSingleThreadScheduledExecutor` + `pendingSave` 取消重排，1.5 s 合并写盘；`shutdown()` 先 cancel 再 `getAndSet` flush 脏数据再 `shutdown()`；`persistUserDictNow()` 抽出共用快照逻辑，500 key / 300 bigram 上限不变 |

## 2. 新引入 / 仍存问题

### 2.1 纠错召回略降（可接受，需留意）
`PinyinCore.kt:453` DP fallback 只在 `out.isEmpty()` 时执行：第一个交换命中 1 个词后，
后续交换即使能 DP 出整句也不会再跑；且 `n > 8` 时完全无 DP fallback（旧版 n ≤ 12 都跑）。
换取的是单键开销大幅下降。现有 `typoSwapAndInsertFindNiHao` 仍覆盖 `nihoa` / `niho`。
**建议**：补一个 `n=9` 交换只命中单音节、期望 DP 整句的用例，确认取舍符合预期；
若召回不足，放宽为 `out.size < 2 && n ≤ 10`。

### 2.2 防抖竞态无害但非严格
`saveUserDictAsync()` 设 `userDictDirty=true` 后调度；若旧任务已在执行，`getAndSet(false)`
可能由旧任务消费新脏标记——但旧任务随即读 `userFreq` 快照（`synchronized`），读到的是
最新数据，新任务再 `getAndSet` 得 false 不重复写。`shutdown()` 与任务并发时可能双写，
幂等无害。进程在 1.5 s 内被系统杀死（无 `onDestroy`）会丢最后一笔，旧版队列式也有同样问题。

### 2.3 未动 / 未覆盖
- `EnglishDict` 仍只有前缀 + 编辑距离 1，无词组联想；`words` / `byFirstChar` 两字段
  非原子替换（`EnglishDict.kt:74-75`），加载瞬间候选可能短暂混用新旧，实际无感。
- `AiClient.parseThreeOptions`、`resolvedUrl` 仍无单测（计划 P0.5 未做）。
- `KeyboardService` 仍 3,060 行；P1（常用字空闲行、手动词库、trigram）尚未开始。
- 测试总数 18 → **21**（+3），但仍无引擎集成测试（`PinyinEngine` / `KeyboardService`）。

## 3. 结论

**P0 七项全部落地，无明显新 bug，回归风险集中在纠错召回（§2.1）。**
下一步按原计划进 P1：常用字空闲行 → 手动用户词库 → 纠错替换/漏韵母 → trigram。
