# FlirtyKeyboard（撩撩输入法）

一个会撩的 Android 中文输入法：拼音输入 + 聊骚面板 + AI 接话/润色，纯 Kotlin，无多余依赖。

## 功能

- **拼音输入**：26 键全拼 / 九宫格（9 键）T9 拼音一键切换、分段选词、整句 DP 候选、模糊音开关、用户词频学习、下一步词预测、中英混输
- **键位体验**：字母角标常用符号、长按滑动选符号/大小写、单次 Shift / 双击大写锁定、按键预览气泡、触觉反馈、空格滑动移动光标、符号/数字面板
- **表情与剪贴板**：Emoji / 颜文字面板、剪贴板历史（复制文本自动收录，可清空，支持一键带入 AI 回话）
- **聊骚面板**：分类情话库、触发词神回复、智能改写
- **AI 能力**（需配置）：
  - 「🤖 生成 3 条回复」：复制对方那句，一次生成 温柔 / 幽默 / 直球 3 条候选，点选上屏
  - 「✨ 润色当前输入」：读取当前输入框草稿，一键润色为 3 条高情商版本，点击直接替换
- **设置页**：服务器地址 / 端口 / key / 模型 / 温度 / 撩度 / 模糊音 / 默认 9 键布局，支持一键测试连接

## 安装

1. 下载 Release 里的 `FlirtyKeyboard-版本号.apk` 安装
2. 系统设置 → 输入法 → 启用「撩撩输入法」，在任意输入框切换使用

## AI 配置

两种方式任选：

- **App 内设置**：键盘上点 ⚙️ 设置，填服务器 / key / 模型
- **配置文件**：在以下任一路径放 `flirt_ai.conf`：
  - `/data/data/com.flirty.ime/files/flirt_ai.conf`
  - `Android/data/com.flirty.ime/files/flirt_ai.conf`
  - `Download/DSH-Go/flirt_ai.conf` 或 `Download/flirt_ai.conf`

格式：

```
url=https://your-endpoint/v1/chat/completions
key=sk-xxx
model=your-model
```

接口须兼容 OpenAI `/v1/chat/completions`。

## 构建

- 本地：`gradle assembleDebug`（JDK 17，AGP 8.1.4 / Gradle 8.4）
- 云端：push 到 `main` 或手动触发 Actions，自动构建并发 Release（附件为 `FlirtyKeyboard-版本号.apk`）

## 结构

```
app/src/main/java/com/flirty/ime/
  KeyboardService.kt   输入法主服务与键盘 UI
  PinyinEngine.kt      拼音引擎（词典 + DP 候选）
  AiClient.kt          AI 请求与偏好存储
  FlirtBank.kt         情话库 / 触发词 / 改写
  EmojiBank.kt         表情与颜文字
  SettingsActivity.kt  设置页
```