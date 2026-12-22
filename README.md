# FlirtyKeyboard（撩撩输入法）

一个会撩的 Android 中文输入法：拼音输入 + 聊骚面板 + AI 接话/润色，纯 Kotlin，无多余依赖。

## 功能

- **拼音输入**：全拼 + 分段拼音、整句 DP 候选、模糊音开关、用户词频学习、下一步词预测、中英混输
- **键位体验**：按键预览气泡、触觉反馈、光标移动键、符号/数字面板
- **表情与剪贴板**：Emoji / 颜文字面板、剪贴板历史（复制文本自动收录，可清空）
- **聊骚面板**：分类情话库、触发词神回复、智能改写
- **AI 能力**（需配置）：
  - 「点我让 AI 接话」：复制对方那句，一键生成撩人回复
  - 一次生成 3 条不同风格回复
  - 「润色当前输入」：一键润色已输入内容
- **设置页**：服务器地址 / 端口 / key / 模型 / 温度 / 撩度，App 内直接改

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