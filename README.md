# auralife-client-android

DSH 插件 [dsh-auralife](https://github.com/hsushjk/dsh-auralife) 的安卓客户端，协议与 [Windows 端](https://github.com/hsushjk/auralife-client-win) 一致

**系统要求**

- 本客户端使用 `Kotlin + Jetpack Compose`
- 理论最低系统要求：Android 8.0
- 推荐系统：Android 15+
- 兼容：arm64-v8a / armeabi-v7a / x86 / x86_64

**入口 / 连接**

- 服务端默认监听 `2332` 端口的前提下，地址栏可仅填 ip ：`192.168.1.5` → `http://192.168.1.5:2332`
- 支持https
- 登录态本地保存
- 自签证书会弹「指纹（SHA-256）确认」对话框，核对一致才信任并连接，其余连接仍走系统信任链

**聊天**

- 文字 / 表情 / 图片 / 语音 / 文件收发，对方打字时显示「正在输入…」
- 图片 / 语音 / 文件发送走内联 base64（服务端落盘），接收按 `mediaId` 走 `api/media` 下载并落盘缓存；文件气泡可下载到 `Downloads/AuraLife` 或直接打开
- 媒体缓存上限 300 MB，超了按最早访问时间自动删；设置页能看大小、一键清空；被服务端清掉显示「图片/语音已过期」
- 分片历史：首屏 `file=last`，翻到顶自动 `file=prev`，按 id 去重、不跳位；`history` 事件到达时裁掉过期消息
- 消息按天插「今天 / 昨天 / x月x日」分隔气泡
- 长按气泡：引用这条 / 复制文字 / 保存图片表情到相册（`Pictures/AuraLife`）/ 保存语音（`Music/AuraLife`）/ 收进表情库
- 语音条：点一下播放、波形按进度点亮、显示 `x″ / x″`
- 发送失败不静默：本地红色气泡显示原因，点「重试」重发、点「扔掉」丢弃
- 未读数 + 右下角「回到底部 ↓ N」；草稿停手 0.5 秒落盘；会话内搜索；图片点开全屏
- 常驻前台服务保活 + 新消息横幅（通知正文只显示 `[图片]` / `[表情]` / `[语音 Ns]`）
- 主线程卡顿或崩溃时自动生成诊断报告（主线程最近消息与全部线程栈），存于应用外部文件目录 `reports/`，最多保留 20 份

**导航**

- 聊天 / 空间 / 生命 / 记忆 / 设置 / 日志 —— 结构照网页端顶层导航；记忆、日志只有主人可见
- 生命页（2.0.0 起对齐网页端 7 个 tab）：总览（卡片 + 「现在」）、闹钟、内分泌、身体、执念、人格、器官（「Ta 自己长的」器官可进设置改 schema 参数）
- 空间页：`共 N 篇 · 今天 N 篇` + 日记条目 + 评论（发 / 回复，回复缩进；日记与评论只读，不允许删）
- 记忆页（2.0.0 起对齐网页端 4 个 tab）：事实 / 事件 / 联想 / 衰减（清晰度条、遗忘倒计时、冷箱汇总）
- 设置页含「数据」分节：一键下载服务端全量备份 zip（记忆含冷箱、聊天记录、媒体、设置、人格、用户）
- 日志页：`时间 [级别] 区域 文本` + 清空

> 亚克力是客户端本地渲染的玻璃效果；主题、背景图、填充方式与遮罩深浅均只保存在本机（不跟网页端同步，类似 B 站网页端与 App 主题互不互通），没设背景图时降级成渐变底。

**调试面板**

聊天页左上角头像连点 5 下提示、第 6 下打开。列记忆 / 列执念 / 列自我 / 列闹钟等只读操作不消耗模型额度，整理对话 / 记忆重放 / 叫 Ta 一次 / 写日记 / 跑社交会消耗模型额度（页面有标注）。

## 安装 / 编译

需要 JDK **21** 和 Android SDK 35。提供工具链脚本，装到 `%USERPROFILE%\tools` 和 `%USERPROFILE%\Android\Sdk`，不修改系统 PATH：

```
powershell -ExecutionPolicy Bypass -File _setup-toolchain.ps1
build.cmd
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

已有 JDK 21 和 SDK 的机器可以跳过第一步。`build.cmd` 会依次找 `%USERPROFILE%\tools\jdk21`、`JAVA_HOME`、Android Studio 自带的 JBR，SDK 则认 `ANDROID_HOME` 和 Android Studio 的默认目录。仓库自带 Gradle wrapper（8.13），第一次编译会自动下载 Gradle。

发布（签名）包：`gradlew assembleRelease`。签名信息从 `keystore.properties` 读，没有这个文件时 release 走默认未签名，debug 不受影响。

## 连接方式

| 你填的 | 实际请求的 |
| --- | --- |
| `192.168.1.5` | `http://192.168.1.5:2332` |
| `192.168.1.5:2332` | `http://192.168.1.5:2332` |
| `chat.example.com` | `http://chat.example.com:2332` |
| `https://chat.example.com` | `https://chat.example.com` |

## 数据

聊天记录和媒体都存**服务端**（见 dsh-auralife 的「数据」一节）。客户端本地只留：登录态、草稿、主题偏好、媒体缓存（`cacheDir/media`，LRU 300 MB）、诊断报告（`reports/`），删 app 数据即彻底清空本地。

## 使用的接口

`api/login`、`api/logout`、`api/state`、`api/messages`（GET/POST，`?file=last|prev` / `?before=`）、`api/media/<id>`、`api/typing`、`api/stream`、`api/stream-ticket`、`api/stickers`、`api/sticker/<md5>`，以及设置页整套：`api/config`、`api/models`、`api/status`、`api/logs`、`api/test`、`api/debug`、`api/memory*`、`api/wishes`、`api/organs*`、`api/diary*`、`api/guests*`、`api/avatar`、`api/background`、`api/voice/test`、`api/voice/edge`、`api/account/password`、`api/backup`。

## 目录结构

```text
auralife-client-android/
├── app/
│   ├── build.gradle.kts          应用模块
│   └── src/main/
│       ├── AndroidManifest.xml
│       └── java/dev/auralife/client/
│           ├── MainActivity.kt   入口 + 底部导航
│           ├── AuraApp.kt        全局异常与主线程卡顿诊断
│           ├── Diagnostics.kt    诊断报告生成
│           ├── LiveService.kt    前台服务保活
│           ├── Version.kt
│           ├── data/Prefs.kt     本地偏好
│           ├── data/Session.kt   登录态失效与登出流程
│           ├── net/              网络层
│           │   ├── AuraApi.kt    HTTP 接口 + SSE
│           │   ├── Live.kt       聊天状态 / 分片分页
│           │   ├── MessageStore.kt  消息去重合并
│           │   ├── Media.kt      媒体下载与缓存
│           │   ├── Images.kt     图片解码
│           │   ├── Reconnect.kt / ReconnectPolicy.kt  断线重连
│           │   ├── StreamTicket.kt / Tls.kt  SSE 票据 / 自签证书指纹
│           │   ├── SettingsApi.kt
│           │   ├── QuoteRules.kt 消息引用规则
│           │   └── Voice.kt      语音
│           └── ui/               Compose 界面
│               ├── ChatScreen.kt     聊天屏壳（顶栏 / 搜索 / 输入区 / 滚动锚定）
│               ├── ChatSend.kt      发送与对账（占位 / 重试前查重）
│               ├── ChatBubbles.kt   消息气泡族（表情 / 图片 / 语音 / 文件 / 失败占位）
│               ├── ChatMedia.kt     媒体（GIF 解码缓存 / 保存 / 打开文档）
│               ├── ChatRows.kt      行构建（Row 类型 / 日期分隔 / 搜索过滤）
│               ├── ChatDebug.kt     调试面板（动作目录与表单）
│               ├── ConnectScreen.kt  连接页
│               ├── SettingsScreen.kt / SettingsSections.kt
│               ├── MemoryScreen.kt / LogsScreen.kt / NavScreens.kt
│               ├── AppTheme.kt       主题效果
│               └── UiKit.kt          通用组件
├── icon/                          图标源
├── build.cmd                      编译
├── _setup-toolchain.ps1           安装 JDK 21 和 Android SDK
├── gradlew / gradlew.bat          Gradle wrapper
├── build.gradle.kts / settings.gradle.kts / gradle.properties
├── keystore.properties            签名配置
├── local.properties               Android SDK 路径（可选）
└── README.md
```
