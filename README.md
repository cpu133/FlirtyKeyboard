# FlirtyKeyboard（撩撩输入法）

一个会撩、轻巧且功能齐全的 Android 中文输入法：支持 **26 键全拼 / 9 键九宫格 / 五笔画** 三种输入布局 + 聊骚面板 + AI 接话/润色，纯 Kotlin 实现，无多余第三方依赖。

## 核心功能

- **多布局输入**（空闲候选栏或设置页一键切换）：
  - **26 键全拼**：分段选词、整句 DP 候选、模糊音开关、个人词频自学习（持久化）、选词后下一词联想、中英混输
  - **9 键九宫格（T9）**：整句 T9 拼音 + 左侧动态音节筛选栏 + 9 键英文连按（multi-tap）+ 长按直选数字/字母
  - **五笔画（Wubihua）**：`一 丨 丿 丶 ┐` + `*` 通配符匹配，5 列 × 4 行经典布局，7,896 规范字笔画库
- **高质量离线词库**：
  - 基于开源 **雾凇拼音（`rime-ice`）** + **`rime-stroke`** 构建：8,105 级规范单字（含完整多音字）、5 万+ 高频热词与微信口语词、7,896 字五笔画库
  - 紧凑行格式流式加载，后台异步构建索引，不阻塞主线程
- **顺手的键位体验**：
  - 26 键字母顶部常用符号角标，长按弹出 `[大写, 符号, 小写]` 滑动选框（默认选中符号）
  - 单次 Shift（首字母大写自动弹回）/ 双击 Caps Lock 锁定大写
  - 空格键左右滑动精细移动光标、退格键长按连删、按键放大预览气泡与轻触震动反馈
  - 独立 3 行数字面板与 3 行符号面板，中/英文 `,` `.` 自动切换且支持长按互切
- **表情与剪贴板**：
  - 分类 Emoji / 颜文字面板（内置退格键）
  - 剪贴板历史（自动收录最近 20 条，支持点击粘贴、一键清空、一键带入 AI 回话）
- **聊骚面板 & AI 能力**（需配置 OpenAI 兼容接口）：
  - 分类情话库、触发词神回复、智能改写
  - **「🤖 生成 3 条回复」**：读取对方消息，一次生成 `温柔 / 幽默 / 直球` 3 条候选，点选上屏
  - **「✨ 润色当前输入」**：读取输入框草稿，一键改写为 3 条高情商版本，点击直接替换
- **内置设置页（`SettingsActivity`）**：
  - 配置服务器地址、端口号、API Key、模型名称，支持实时 URL 预览与 **一键测试连接**
  - 支持调节 **模型温度（0.0–1.5）**、**撩骚程度（1–5 档）**、**模糊音开关**、**默认键盘布局**

## 安装

1. 下载 GitHub Releases 中的 `FlirtyKeyboard-版本号.apk` 安装
2. 打开桌面「撩撩输入法」图标（或系统设置 → 输入法）启用并切换为「撩撩输入法」

## AI 配置

两种方式任选：

- **App 内设置（推荐）**：打开桌面图标或点击键盘聊骚面板右上角 `⚙️ 设置`，填写服务器地址、端口、Key、模型、温度与撩度，点「测试连接」验证。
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

## 词库更新

内置一键同步脚本（仅依赖 Python 3 标准库），可随时同步最新 `rime-ice` 热词与 `rime-stroke` 笔画库：

```bash
python gen_dict.py              # 默认同步 Top 50,000 高频词
python gen_dict.py --top 60000  # 自定义词库上限
```

## 构建与发布

- 本地：`gradle assembleDebug`（JDK 17，AGP 8.1.4 / Gradle 8.4）
- 云端：推送至 `main` 或手动触发 GitHub Actions，自动构建并按 `app/build.gradle` 中的 `versionName` 发布 Release（如 `FlirtyKeyboard v2.6`）

## 项目结构

```text
gen_dict.py                           开源词库一键同步脚本（rime-ice + rime-stroke）
app/src/main/assets/
  pinyin_dict.txt                     8105 规范单字表（含多音字与字频）
  words.txt                           5 万+ 高频热词与微信口语词库
  stroke_dict.txt                     7,896 字五笔画词库
app/src/main/java/com/flirty/ime/
  KeyboardService.kt                  输入法主服务与 26键/9键/笔画/表情/剪贴板 UI
  PinyinEngine.kt                     全拼 / T9 引擎、整句 DP、模糊音、个人词频学习、联想
  StrokeEngine.kt                     五笔画 + 通配符匹配引擎
  AiClient.kt                         AI 配置、3 风格回复生成、草稿润色、连接测试
  FlirtBank.kt                        情话库 / 触发词 / 智能改写
  EmojiBank.kt                        Emoji 与颜文字库
  SettingsActivity.kt                 App 内设置页
```
