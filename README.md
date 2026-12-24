# FlirtyKeyboard（智撩输入法）

[![GitHub Downloads](https://img.shields.io/github/downloads/cpu133/FlirtyKeyboard/total?label=Total%20Downloads&color=ff6b9a)](https://github.com/cpu133/FlirtyKeyboard/releases)
[![Latest Release](https://img.shields.io/github/v/release/cpu133/FlirtyKeyboard?label=Latest&color=2563eb)](https://github.com/cpu133/FlirtyKeyboard/releases/latest)
[![Platform](https://img.shields.io/badge/Android-7.0%2B-3ddc84)](#安装)

一个会撩、轻巧且可作主力使用的 Android 中文输入法：支持 **26 键全拼 / 双拼（小鹤·自然码·微软）/ 拆分键盘 / 9 键九宫格 / 五笔画**、**截屏 & 选图识图 AI 回话**、**AI 帮写（润色 / 互译 / 扩写 / 缩写 / 续写）** 与 **AI 动态现编情话库**，纯 Kotlin 实现，无多余第三方依赖。

## 界面预览

| 26 键全拼与前缀候选 | AI 回话（剪贴板 / 截屏 / 选图） | AI 帮写（实时加载与读秒） |
| :---: | :---: | :---: |
| ![26键全拼](docs/screenshots/keyboard_qwerty.png) | ![AI回话](docs/screenshots/ai_reply.png) | ![AI帮写加载中](docs/screenshots/ai_write_loading.png) |

| AI 帮写扩写结果（一键收藏） | 动态情话库（AI 换一批 + 收藏） |
| :---: | :---: |
| ![AI帮写结果](docs/screenshots/ai_write_result.png) | ![动态情话库](docs/screenshots/ai_phrases.png) |

<details>
<summary>⚙️ 展开查看完整设置页（AI 接口 / 模型拉取 / 人设 / 模糊拼音 / 快捷短语 / 备份）</summary>

<p align="center">
  <img src="docs/screenshots/settings.png" width="320" alt="智撩输入法设置页" />
</p>

</details>

## 核心功能

- **多布局输入**（空闲候选栏或设置页一键切换）：
  - **26 键全拼 / 双拼 & 拆分键盘**：支持 **全拼 / 小鹤双拼 / 自然码 / 微软双拼**、手动分词符 `'`、分段选词、整句 DP 候选、部分输入前缀/缩写词提前（如 `zhich`→`支持`）、**智能拼写纠错**（相邻字母颠倒/邻键误触，如 `nihoa`→`你好`、`mieyou`→`没有`）、**12 项细粒度模糊拼音设置**（`z=zh, c=ch, s=sh, an=ang, en=eng, in=ing, l=n, f=h, r=l, k=g, ian=iang, uan=uang`）、**简 / 繁一键切换**（含高频一简对多繁词组纠偏）、日期时间快捷码（`rq`/`sj`/`xq`）、个人词频自学习（持久化 + 长按删词 + 独立管理页）、选词后下一词联想（含词库首字兜底）、中英混输（空格选首选汉字，回车直出拼音原文）；支持大屏 **左右拆分键盘**（双拇指左右双空格）
  - **9 键九宫格（T9）**：整句 T9 拼音（支持模糊音）+ 左侧动态音节筛选栏 + 9 键英文连按（multi-tap）+ 长按直选数字/字母
  - **五笔画（Wubihua）**：`一 丨 丿 丶 ┐` + `*` 通配符匹配，5 列 × 4 行经典布局，7,896 规范字笔画库
  - **3×4 大号九宫格数字键盘 & 中英双页全符号面板**：计算器式大键布局，符号面板支持「中符 / 英符」分页切换（完整覆盖 32 个 ASCII 编程符号与中文标点）+ 最近使用符号条
  - **英文模式候选补全与纠错**：EN 模式下实时提供高频英文词候选、个人英文词自学习与轻度拼写纠错（相邻交换 / 编辑距离 1，保留大小写格式），密码框自动关闭
  - **语音输入（听写）**：顶栏 `🎤` 一键调用 Android 原生 `SpeechRecognizer`，实时流式识别中/英文并支持重说或完成上屏
- **高质量离线词库**：
  - 基于开源 **雾凇拼音（`rime-ice`）** + **`rime-stroke`** 构建：8,105 级规范单字（含完整多音字）、5 万+ 高频热词与微信口语词、7,896 字五笔画库
  - 紧凑行格式流式加载，后台异步构建索引，不阻塞主线程
- **主力日常手感与编辑效率**：
  - **输入框自动适配与隐私保护**：手机号/验证码框自动切数字键盘；邮箱/网址框自动切英文；**密码框自动关闭预览气泡、不记录词频、不收录剪贴板**
  - **候选栏多行展开（`▾` / `▴`）**：点击展开最多 60 条候选的自适应网格选字面板
  - **编辑工具面板**：全选、复制、剪切、粘贴、行首/行尾、上下左右方向键与「选择」框选模式
  - **快捷短语（常用语）**：自定义 `快捷码 → 展开内容`（如 `yx` → 邮箱、`dz` → 地址），输入即在候选栏首位高亮展开
  - **高效手势与多级撤销**：字母顶部角标上滑/长按选 `[大写, 符号, 小写]`、单次 Shift / 双击 Caps Lock、空格左右滑动移动光标、退格左滑按词删除 + **候选栏多级撤销误删（最多 5 步）**
  - **智能标点与英文增强**：`（）` `“”` `《》` `「」` `()` `[]` `{}` 等自动成对上屏并光标居中（兼容 WebView）；英文句首自动大写、双击空格自动变 `. `
  - **主题、尺寸与横屏适配**：支持 **浅色 / 深色 / 跟随系统** 主题、**紧凑 / 标准 / 加高** 三档键高、横屏/分屏自动紧凑重排、**左手 / 右手单手模式**（带侧边换手与全宽按钮）
- **表情、颜文字与持久化剪贴板**：
  - 分类 Emoji 与 **65+ 分类颜文字** 面板（支持 **「最近使用」置顶** 与内置退格键）
  - **持久化剪贴板历史**（自动保存最近 30 条 + 置顶保留，支持「全部 / 置顶 / 数字 / 链接 / 搜输入框词」筛选、短信验证码自动浮现首位一键填入、点击粘贴、一键带入 AI 回话）
- **聊骚面板 & AI 能力**（兼容 OpenAI 接口及无 Key 本地 Ollama/vLLM；固定顶栏 3 Tab 分页，所有 AI 请求自带 **旋转加载圈 + 动态读秒 + 一键取消 + 瞬断自动重试** 与错误卡片反馈）：
  - **🤖 回话 Tab**：精简人设胶囊（`默认自然 / 幽默暖男 / 高冷拉扯 / 甜妹撒娇 / 职场高情商`）+ 撩度/温度快捷入口；支持 **📋 剪贴板回复**（温柔 / 幽默 / 直球 3 条）、**📸 截屏回话**（Android 14+ 默认全屏授权、自动跳过首帧黑屏）与 **🖼️ 选图回话**（免存储权限从相册挑图），带缩略图/进度回显且切回聊天框自动展开结果
  - **✍️ 帮写 Tab**：针对当前输入框草稿一键 **✨ 润色**、**🌐 中英互译**、**✍️ 扩写**、**✂️ 缩写**，以及可在设置页开启的 **🖋️ 上下文续写**
  - **💘 动态情话 Tab**：横向场景分类胶囊（`⭐ 收藏`、`🔥 顺着聊`、土味情话、日常关心、幽默接梗、暧昧升级、夸奖、撒娇卖乖、约见面、深夜情感），支持按当前场景/人设/撩度 **🔄 AI 换一批**（自动本地缓存、离线回落词库）；任意卡片可一键 **☆/★ 收藏**，`⭐ 收藏` 支持 **＋ 收录输入框** 自建私藏情话与长按删除
- **内置设置页（`SettingsActivity`）与数据备份**：
  - 配置服务器地址、端口号、API Key、模型名称，支持 **一键拉取服务端 `/v1/models` 列表弹窗选模型**、实时 URL 预览与 **一键测试连接**
  - 支持调节 **模型温度（0.0–1.5）**、**撩骚程度（1–5 档）**、**AI 人设**、**上下文联想（AI 续写按钮）开关**、**主题 / 键高 / 单手 / 默认布局 / 按键震动开关 / 12 项模糊拼音详细设置 / 快捷短语**
  - **配置与个人词库管理及备份**：内置 **个人自学习词库管理页**（检索 / 单条删除 / 清空），并基于系统文件选择器（SAF）一键备份/恢复 `flirty_keyboard_backup.json`（完整覆盖恢复，含个人词频、剪贴板、收藏情话、AI 缓存情话与全部设置，恢复后立即热重载）

## 安装

1. 下载 GitHub Releases 中的 `FlirtyKeyboard-版本号.apk` 安装
2. 打开桌面「智撩输入法」图标（或系统设置 → 输入法）启用并切换为「智撩输入法」

## AI 配置

两种方式任选：

- **App 内设置（推荐）**：打开桌面图标或点击键盘聊骚面板右上角 `⚙️ 设置`，填写服务器地址、端口、Key、模型、温度、撩度与人设，点「测试连接」验证。
- **配置文件兜底**：在以下任一路径放置 `flirt_ai.conf`：
  - `/data/data/com.flirty.ime/files/flirt_ai.conf`
  - `Android/data/com.flirty.ime/files/flirt_ai.conf`
  - `Download/DSH-Go/flirt_ai.conf` 或 `Download/flirt_ai.conf`

格式（接口须兼容 OpenAI `/v1/chat/completions`）：

```ini
url=https://your-endpoint/v1/chat/completions
key=sk-xxx
model=your-model
```

## 使用限制与注意事项

- **模型能力要求**：
  - 文本功能（「剪贴板回复」「润色」「互译」「扩写」「缩写」「续写」「AI 换一批情话」）兼容任意支持 OpenAI `/v1/chat/completions` 格式的文本模型。
  - **「📸 截屏回话 / 🖼️ 选图回话」要求所配置模型支持多模态视觉（Vision / `image_url`）输入**（例如 Qwen-VL / Qwen3.5+ 多模态 / GPT-4o / Gemini 等）；若配置的是纯文本模型，接口通常会返回 HTTP 400/422 提示不支持图片。
- **思考型（Reasoning）模型说明**：
  - 思考型模型响应相对较慢（客户端已将读取超时放宽至 60s），且可能消耗较多推理 token；客户端已内置 `<think>` 标签剥离与正文为空自动扩容重试（最高 `max_tokens = 1600`），如仍偶发超时或返回为空，建议适当调低温度或更换响应更快的非深度思考模型。
- **截屏权限与系统限制**：
  - 截屏使用 Android 官方 `MediaProjection` 机制（免 Root），受 Android 14+ 安全策略限制，每次点击截屏需在系统弹窗中确认授权，抓取有效画面帧后会自动释放权限并关闭前台服务（已自动跳过首帧黑屏缓冲）。
  - 若目标应用开启了防截屏标记（`FLAG_SECURE`，如部分银行/隐私页面），系统录屏会返回黑屏，此时可改用手机系统截屏后点击面板中的 **「🖼️ 选图回话」**。
- **语音输入依赖**：
  - 语音输入基于 Android 系统内置 `SpeechRecognizer`，首次使用会申请麦克风权限（`RECORD_AUDIO`），且要求设备已安装系统语音识别服务（如 Google 语音服务或厂商内置语音引擎）。
- **隐私与网络**：
  - 所有拼音、笔画与个人词频学习均在本地离线完成；仅在手动点击 AI 按钮时才会将对应文本或单次截屏发往你自行配置的模型服务器。
  - 截屏会自动缩放为 720p JPEG（约 80–150KB）以降低流量与推理延迟。

## 词库更新

内置一键同步脚本（仅依赖 Python 3 标准库），可随时同步最新 `rime-ice` 热词与 `rime-stroke` 笔画库：

```bash
python gen_dict.py              # 默认同步 Top 50,000 高频词
python gen_dict.py --top 60000  # 自定义词库上限
```

## 构建与发布

- 本地：`gradle assembleDebug`（JDK 17，AGP 8.1.4 / Gradle 8.4）
- 云端：推送至 `main` 或手动触发 GitHub Actions，自动构建并按 `app/build.gradle` 中的 `versionName` 发布 Release（如 `FlirtyKeyboard v4.1`）；支持通过 GitHub Secrets（`KEYSTORE_BASE64` / `KEYSTORE_PASSWORD` / `KEY_ALIAS` / `KEY_PASSWORD`）注入固定签名证书，保证后续版本可直接覆盖安装免卸载

## 项目结构

```text
gen_dict.py                           开源词库一键同步脚本（rime-ice + rime-stroke）
app/src/main/assets/
  pinyin_dict.txt                     8105 规范单字表（含多音字与字频）
  words.txt                           5 万+ 高频热词与微信口语词库
  stroke_dict.txt                     7,896 字五笔画词库
app/src/main/java/com/flirty/ime/
  KeyboardService.kt                  输入法主服务与全套键盘/语音主控逻辑
  FlirtPanel.kt                       AI 回话 / 帮写 / 动态情话三 Tab 面板
  EditPanel.kt                        编辑工具面板与多行展开候选网格面板
  ClipboardPanel.kt                   持久化剪贴板历史与分类/关键词筛选面板
  EmojiPanel.kt                       Emoji 与分类颜文字面板
  PinyinEngine.kt                     全拼 / 双拼 / T9 引擎、整句 DP、拼写纠错、个人词频学习、联想
  Shuangpin.kt                        小鹤 / 自然码 / 微软双拼解码与偏移映射
  TradConverter.kt                    简繁转换（含高频一简对多繁词组纠偏表）
  FuzzyPinyin.kt                      12 项细粒度模糊拼音规则引擎
  FuzzySettingsActivity.kt            模糊拼音独立设置页
  UserDictActivity.kt                 个人自学习中英文词库检索与管理页
  EnglishDict.kt                      英文模式高频词补全、自学习与轻量拼写纠错
  StrokeEngine.kt                     五笔画 + 通配符匹配引擎
  AiClient.kt                         AI 配置、模型列表拉取、人设、回话/帮写/动态情话/视觉识图
  ScreenCaptureActivity.kt            单次截屏透明授权中转页（独立 taskAffinity）
  ScreenCaptureService.kt             Android 14+ mediaProjection 单帧截屏前台服务（自动跳黑帧）
  ImagePickActivity.kt                免权限相册选图透明中转页（SAF 图片压缩与识图）
  VoicePermissionActivity.kt          语音输入麦克风权限透明中转页
  ThemeColors.kt                      浅色 / 深色 / 跟随系统配色方案
  QuickPhrases.kt                     快捷短语（常用语）管理与匹配
  FlirtBank.kt                        动态情话缓存 / 个人收藏 / 本地词库 / 触发词 / 智能改写
  EmojiBank.kt                        Emoji 与颜文字库
  SettingsActivity.kt                 App 内设置页与 JSON 备份/恢复
```
