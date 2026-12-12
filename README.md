# ColorOS Breeno to ChatGPT

**免 Root、100% 源码透明可审计** 的国行 ColorOS（OPPO / 一加 / 真我）AI 语音助理替换方案。

无需解锁 Bootloader、无需安装任何闭源 APK、无需额外常驻麦克风监听：直接复用手机芯片原厂低功耗硬件 DSP 语音唤醒（**“你好小布” / “小布小布”**）与 **长按电源键 0.5 秒**，在 **息屏锁屏** 与 **亮屏解锁** 状态下毫秒级掐断小布助手、释放麦克风，**免解锁直接弹出 ChatGPT 或 Gemini 的系统原生语音助理浮层并自动开麦对话**（支持在手机上一键热切换 ChatGPT ⇄ Gemini，自动同步默认数字助理，且不误伤手动点开桌面小布图标）。

---

## 核心特性

- **真正免 Root**。仅使用标准 ADB / Shizuku（`shell uid 2000`），随时停止事件转发。数字助理角色和音频 AppOp 的恢复见「完全卸载与还原」。
- **息屏锁屏直接开麦（无需解锁）**：绕开普通 Activity 无法穿透锁屏的限制，直接触发 Android 系统原生 `VoiceInteractionSession` 锁屏浮层。
- **待机不额外开麦**。平时由手机原厂低功耗 DSP 听唤醒词。后台读取 `logcat` 的 4 个 tag，按发送者 UID 和事件规则归因。语音和电源键分别按单调时钟防抖，重连时沿用各自的防抖时间。
- **[Dot 电话](#dot-电话)**。在临时虚拟屏呼叫当前 Dot。安装可选的[离线挂断模块](#安装-dot-离线挂断模块)后，接通时说「挂断电话」即可结束。未安装时仍可使用控制器挂断。
- **100% 源码透明、零联网**：守护脚本（[breeno2chatgpt.sh](breeno2chatgpt.sh)）和手机端控制面板（[controller/ChatGPT语音唤醒控制器.js](controller/ChatGPT语音唤醒控制器.js)）均在本地运行，脚本本身不发送网络请求。
- **4 场景独立路由（语音唤醒 / 电源键 × 解锁后 / 锁屏时）**：
  - CLI 支持 6 个目标。控制器在解锁时提供全部 6 项，锁屏时隐藏 ChatGPT 全屏。
  - `ChatGPT 后台` / `ChatGPT 锁屏极高`（`chatgpt_vscreen`）按需创建临时虚拟屏，尽量保持主屏应用和锁屏状态。系统会核对极高档位，无法确认时会在控制器提示。Dot 电话不切换档位。
  - 不影响「电源键 + 音量上」正常关机/重启，手动点击桌面「小布助手」图标完全不拦截。
- **手机端一键脱离电脑管理**：首次部署后拔线即可常驻运行；搭配 `Shizuku` + `AutoJs6` 桌面快捷方式，随时一键启停、查看实时状态/日志、切换 ChatGPT/Gemini、调整交接延迟，手机重启后 5 秒即可脱离电脑恢复。

---

## 为什么传统方案不好用？本项目的技术原理

在国行 ColorOS 15/16（Android 15/16）上替换语音助理，通常会踩到以下四个典型坑：

| 常见坑点 | 实际限制 | 本项目解决方式 |
|---|---|---|
| 第三方独立热词 App 常驻听麦 | 走 CPU 持续录音，耗电高，且易被 ColorOS `o-kill` 杀后台 | 复用原厂 DSP 硬件唤醒（`com.oplus.ovoicemanager.wakeup`），零额外录音耗电；守护运行在 `uid 2000` (`PPID=1`)，抗普通 App 杀后台 |
| 执行 `cmd voiceinteraction show` | 报 `SecurityException`，强制要求系统特权 `ACCESS_VOICE_INTERACTION_SERVICE` | 直接调用 `IVoiceInteractionManagerService#3`（`showSessionFromSession`），免特权唤醒当前绑定的原生 `VoiceInteractionSession` |
| 拉起 `com.openai.voice.assistant.AssistantActivity` | 新版 ChatGPT（如 `1.2026.328`）已改为 `not exported`，`uid 2000` 启动直接报错 | 默认走原生 `VoiceInteractionSession`（`service call`），异常时自动回退官方公开深度链接 `https://chatgpt.com/voice` |
| 锁屏下用 `https://chatgpt.com/voice` | 拉起的是 `MainActivity`，未声明 `showWhenLocked`，解锁前被系统挂起无法开麦 | 原生 `VoiceInteractionSession` 窗口天然显示在锁屏之上，息屏喊完即可免解锁直接开麦对话 |

### 工作流程

```mermaid
flowchart LR
    A["语音唤醒或长按电源键"] --> B["logcat 可信 UID 与事件匹配"]
    B --> C["分别对语音和电源键防抖 3 秒，查询主屏锁定状态"]
    C --> D{"四场景路由"}
    D -->|原厂小布| E["放行原厂行为"]
    D -->|转发| F["停止小布并等待麦克风释放"]
    F --> G["ChatGPT / Gemini 原生浮层"]
    F --> H["ChatGPT 主屏语音"]
    F --> I["ChatGPT 虚拟屏语音"]
    F --> K["Dot 电话"]
    K --> L["可选离线口令挂断"]
    H --> J["DEX 按需使用 UiAutomation"]
    I --> J
```

---

## 实机验证环境与兼容边界

| 项目 | 已验证配置 |
|---|---|
| 机型 | OnePlus Ace 2 (`PHK110`, 国行版) |
| 系统 | ColorOS 16.0.0 / Android 16 (SDK 36) / 构建号 `PHK110_16.0.5.1301(CN01)` |
| 小布助手 | `com.heytap.speechassist` 13.4.3 |
| ChatGPT | `com.openai.chatgpt` 1.2026.328，Dot 电话测试使用 1.2026.335 中文界面 |
| 权限环境 | **未 Root**，Shizuku v13/v14 (`uid 2000`)。控制器需 AutoJs6 6.4.0+ |
| 既有版本实机结果 | 亮屏解锁语音唤醒 ✅ / 息屏锁屏免解锁直接开麦 ✅ / 长按电源键 ✅ / ChatGPT ⇄ Gemini 一键热切 ✅ / 手动点小布不误伤 ✅ |

> **兼容边界说明**：
> - 本方案专为 **国行 ColorOS（OPPO / 一加 / 真我）Android 14–16** 设计。
> - 若你的系统不是 Android 16，或 `service call voiceinteraction 3` 返回异常，请参考下方「[排错与自适配指南](#排错与自适配指南)」校准 `VOICE_SESSION_TX_CODE` 或 `logcat` 特征。
> - 非 ColorOS 机型（小米 HyperOS / vivo OriginOS）原理一致，只需替换脚本中的原厂唤醒包名与 `logcat` 匹配关键字即可。

---

## 仓库结构

```text
coloros-breeno-to-chatgpt/
├── breeno2chatgpt.sh                       # 手机端核心守护脚本（运行于 /data/local/tmp/）
├── dot-kws/                               # 可选的 Dot 离线口令识别、词表及构建脚本
├── vdisplay/
│   ├── VDisplayHelper.java                 # 100% 开源免解锁虚拟屏助手源码（uid 2000）
│   ├── build.sh                            # 本地重新编译脚本（javac + D8）
│   ├── VDisplayHelperTest.java             # 纯 JDK 离线测试
│   └── vdisplay.dex                        # 随仓库提供的预编译产物
├── controller/
│   ├── ChatGPT语音唤醒控制器.js             # AutoJs6 + Shizuku 手机端图形控制面板
│   └── ChatGPT语音唤醒一键恢复.js           # 免 Root 开机自动恢复 / 桌面一键静默启动脚本
├── docs/
│   └── HANDOVER.md                         # 架构设计、底层契约、踩坑实录与维护交接手册
├── scripts/
│   ├── install.ps1                         # Windows PowerShell 一键部署脚本
│   ├── install.sh                          # macOS / Linux / Git Bash 一键部署脚本
│   └── install-remote.sh                   # 两个安装入口共用的校验和回滚流程
├── tests/
│   └── test-xhigh.sh                       # Shell 配置、路由、日志及生命周期回归测试
├── LICENSE                                 # MIT 开源协议
└── README.md
```

---

## 保姆级使用教程

### 第一步：手机端准备（约 3 分钟）

1. **安装并登录 ChatGPT**，确保在你的网络环境下，手动打开 ChatGPT 的语音对话可以正常说话与回复。
2. **确认 ChatGPT 可被设为数字助理**。在手机 **设置 → 应用 → 默认应用 → 数字助理应用** 查看可选项。触发原生浮层时，脚本会切换并确认对应应用的助理角色，再请求语音会话。
3. **保持原厂小布语音唤醒开启**（我们借用它的低功耗硬件 DSP 听词）：
   - 打开 **设置 → 小布助手 → 语音唤醒**，确保“你好小布”或“小布小布”处于开启状态，并开启**息屏唤醒**。
   - 如需**长按电源键唤醒**：打开 **设置 → 系统与更新/其他设置 → 电源键 → 长按电源键**，选择 **语音助手（小布）**。
4. **开启 USB 调试**（仅首次部署需要）：
   - 打开 **设置 → 关于本机 → 版本信息**，连续点击 **版本号** 7 次开启开发者选项；
   - 进入 **开发者选项**，打开 **USB 调试**（建议顺手开启 **无线调试** 供 Shizuku 使用）。
5. **（强烈推荐）安装手机端脱离电脑工具**：
   - [Shizuku](https://shizuku.rikka.app/)（或 Shizuku-Next）：用于手机重启后脱离电脑恢复守护进程；
   - [AutoJs6 6.4.0+](https://github.com/SuperMonster003/AutoJs6)：通过 `shizuku` 接口执行控制命令，用于手机桌面一键启停、查日志与切换设置（安装后在 Shizuku 中授权给 AutoJs6）。
6. **防止 ChatGPT 被后台误杀**：
   - 长按 ChatGPT 图标 → 应用信息 → 耗电管理 → 开启 **允许完全后台行为** 与 **允许自启动**。

---

### 第二步：首次部署（有线连电脑）

将手机通过数据线连接电脑，确保电脑已安装 [Android Platform-Tools (adb)](https://developer.android.com/tools/releases/platform-tools) 并在手机上点击 **“允许 USB 调试”**。

#### 方式 A：一键部署脚本（推荐）

安装脚本先校验设备暂存文件，再备份并替换守护脚本和 DEX。重启或运行状态检查失败时，会尝试恢复上一组文件。

- **Windows（PowerShell）**：
  ```powershell
  git clone https://github.com/zjc1772665101-source/coloros-breeno-to-chatgpt.git
  cd coloros-breeno-to-chatgpt
  .\scripts\install.ps1
  ```
  *(如果 `adb.exe` 未加入系统 PATH，可先执行 `$env:ADB_BIN="D:\platform-tools\adb.exe"` 再运行脚本。)*

- **macOS / Linux / Windows Git Bash**：
  ```bash
  git clone https://github.com/zjc1772665101-source/coloros-breeno-to-chatgpt.git
  cd coloros-breeno-to-chatgpt
  bash scripts/install.sh
  ```

#### 方式 B：手动部署

> Windows Git Bash 用户请先执行 `export MSYS_NO_PATHCONV=1`，防止路径被自动改写；并确认 `breeno2chatgpt.sh` 使用 LF 换行。连接多台设备时，设置 `ANDROID_SERIAL` 或对每条命令使用 `adb -s <serial>`。

```bash
adb shell 'if [ -f /data/local/tmp/breeno2chatgpt.sh ]; then sh /data/local/tmp/breeno2chatgpt.sh stop; fi'
adb push breeno2chatgpt.sh /data/local/tmp/breeno2chatgpt.sh
adb push vdisplay/vdisplay.dex /data/local/tmp/vdisplay.dex
adb shell "mkdir -p /sdcard/脚本 /sdcard/Download"
adb push "controller/ChatGPT语音唤醒控制器.js" "/sdcard/脚本/ChatGPT语音唤醒控制器.js"
adb shell "chmod 755 /data/local/tmp/breeno2chatgpt.sh && chmod 644 /data/local/tmp/vdisplay.dex && sh -n /data/local/tmp/breeno2chatgpt.sh && sh /data/local/tmp/breeno2chatgpt.sh restart && sh /data/local/tmp/breeno2chatgpt.sh status"
```

看到类似如下输出即表示部署成功，此时**可以拔掉数据线**：

```text
STARTED (pid=16076, voice=chatgpt_voice, power=chatgpt_voice)
STATUS=RUNNING pid=16076 voice=chatgpt_voice power=chatgpt_voice delay=0.25s
ROUTES voice_unlocked=chatgpt_voice voice_locked=chatgpt_session power_unlocked=chatgpt_voice power_locked=chatgpt_session
VOICE_XHIGH_MODE=app_xhigh
VDISPLAY=IDLE
ASSISTANT_ROLE=
WAKEUP_UID=10075
```

---

### 第三步：手机端日常开关与管理（无需连电脑）

1. 在手机上打开 **AutoJs6**，首页默认目录（`/sdcard/脚本`）下拉刷新，即可看到 `ChatGPT语音唤醒控制器.js`（同时在 `/sdcard/Download/` 也保留了一份备份）。
2. 把已核对的脚本导入 AutoJs6 私有项目后再创建桌面快捷方式。`/sdcard/脚本` 和 `/sdcard/Download` 属于共享存储，拥有写权限的应用可替换其中的脚本。
3. 以后点击桌面图标即可打开 **无框物理液态玻璃控制中心（AGSL GPU Shader）**：
   - **自定义壁纸与实时光学折射**。点右上角「背景」从相册选图，或切换玻璃卡片的「极清透」「轻磨砂 (推荐)」「奶油柔焦」效果。背景原图保持清晰，也可恢复纯净单色背景。
   - **主状态卡**显示运行状态、PID 和四场景路由摘要。主按钮在「启动四场景助理转发」与「停止助理转发」之间切换，右侧按钮按虚拟屏状态显示「重启」「取消启动」「挂断语音」或「正在挂断...」。
   - **语音唤醒和长按电源键**各有「解锁后」与「锁屏时」页签。两页都可选择 ChatGPT 浮层、Gemini 浮层、ChatGPT 后台（锁屏时显示为「ChatGPT 锁屏极高」）、Dot 电话和原厂小布，解锁后还可选 ChatGPT 全屏。用「测试解锁」或「测试锁屏」触发选定路由。测试按钮不会改变真实锁屏状态。
   - **ChatGPT 思考强度（xhigh）**可选「首轮极高」「秒开再切」或「默认 /voice」。
   - **体验微调 & 运行日志**：原生滑块调节麦克风交接延迟（`0.10s ~ 0.60s`），一屏查看并复制实时日志。

#### ChatGPT 全屏自动选择 `6 极高（xhigh）`

在 ChatGPT `1.2026.328` 的原生语音浮层中，系统入口使用默认的 `即时（Instant）` 语音档位，浮层没有强度滑块。直接打开官方 `/voice` 时由 ChatGPT 决定初始档位，通常是 `即时`。亮屏解锁后，全屏语音可以用以下两种方式选择 `6 极高`。

| 控制面板选项 | 解锁后全屏 | 锁屏虚拟屏 |
|---|---|---|
| **首轮极高**（`app_xhigh`，默认） | 打开 ChatGPT 首页，确认空白新聊天后才点击语音并核对档位。 | 同样从空白新聊天进入，保持主屏锁定。 |
| **秒开再切**（`voice_xhigh`） | 先打开官方 `/voice`，再用实时控件切档。 | 在虚拟屏打开 `/voice` 再切档。 |
| **默认 /voice**（`off`） | 直接打开官方 `/voice`，档位由应用决定。 | 使用「首轮极高」流程。 |

DEX 按需连接 `UiAutomation`，以约 110ms 的节奏观察控件树。引擎确认底部「调整强度」的选中档位后才报告切换成功。遇到 Pro 或档位无法确认时，会尝试恢复安全低档。无法确认新聊天时，「首轮极高」流程会停止。缺少 DEX 或 `app_process64` 时，主屏语音直接打开 `/voice`，虚拟屏目标回退到 ChatGPT 原生浮层。

虚拟屏处于 `STARTING` 时有 12 秒重复触发保护，初始化尚未完成时也会略过重复触发。状态为 `ACTIVE` 时再次触发虚拟屏路由可挂断。控制器可直接挂断或取消。`status` 显示 `VDISPLAY=STARTING|ACTIVE|STOPPING|IDLE`，运行时附带 PID 和显示 ID，有原因时另输出 `VDISPLAY_REASON`。若系统仍有语音服务或检查未完成，`stop-vdisplay` 会以 `VDISPLAY_STOP_UNCONFIRMED` 退出。

---

### 第四步：手机重启后如何恢复（0 点击全自动 / 1 键静默恢复，无需连电脑）

- **脚本文件永久保留**：`/data/local/tmp/breeno2chatgpt.sh`、`vdisplay.dex` 与两个 AutoJs6 脚本均不会因重启丢失。
- **方案 A：0 点击全自动恢复（推荐，需 Shizuku-Next + AutoJs6）**：
  1. 在 **Shizuku-Next** 设置中开启 **「开机自动启动」**（已授 `WRITE_SECURE_SETTINGS` 权限，重启连 Wi-Fi 后自动开无线调试并拉起服务）；
  2. 在 **AutoJs6** 中找到 `ChatGPT语音唤醒一键恢复.js`（建议导入私有目录后操作）→ 菜单 → **定时任务** → 选 **「特定事件触发 → 开机启动」**，并允许 AutoJs6 自启动与完全后台行为；
  3. 以后每次手机重启连上 Wi-Fi，AutoJs6 会自动触发恢复脚本，静默唤醒 Shizuku-Next 并幂等拉起常驻热引擎，完成后自动退出（零后台常驻耗电）。
- **方案 B：1 键恢复（不开机自启或未连 Wi-Fi 时）**：
  - 点击桌面 **ChatGPT语音唤醒一键恢复** 快捷方式，或直接打开 **ChatGPT语音唤醒控制器** 点 **「唤醒 Shizuku 并启动」**，自动唤醒 Shizuku-Next 并一键拉起热引擎（原版 Shizuku 未响应广播时会自动跳转 Shizuku 页面）。

---

### 第五步：完全卸载与还原

先在控制器里点 **「停止助理转发」**，或通过 ADB 执行：

```bash
adb shell "sh /data/local/tmp/breeno2chatgpt.sh stop && rm -rf /data/local/tmp/breeno2chatgpt.state && rm -f /data/local/tmp/breeno2chatgpt.* /data/local/tmp/vdisplay.dex /data/local/tmp/vdisplay.dex.bak"
```

然后按需移除两份控制器脚本。停止转发和卸载均会保留系统当前的默认数字助理及 ChatGPT 的 `PLAY_AUDIO` AppOp 设置。浮层转发切换过的数字助理可在手机设置中手动恢复。虚拟屏会把 ChatGPT 的 `PLAY_AUDIO` 设为 `allow`，若此前使用系统默认值，可运行 `adb shell cmd appops set com.openai.chatgpt PLAY_AUDIO default` 恢复。

---

## 命令行参考（ADB / Shizuku 终端）

### Dot 电话

在 AutoJs6 控制器中选择语音或电源键，再选择解锁或锁屏，点击「Dot 电话」。它会在临时虚拟屏打开 ChatGPT 的 `/dots`，呼叫当前 Dot。首次使用请先在 ChatGPT 中完成 Dot 设置和麦克风授权。通话会使用现有 Dot 上下文，不执行新聊天或极高档位切换。

接通后说 **「挂断电话」**。需先安装下方的离线模块。控制器可随时点「取消启动」或「挂断语音」，也可执行 `stop-vdisplay`。通话期间系统可能暂停「你好小布」唤醒。按钮识别基于 Android 中文版 1.2026.335，无法确认时停止，不自动改拨普通语音。

#### 安装 Dot 离线挂断模块

基础安装脚本只安装守护程序与控制器。另在项目根目录执行以下命令。本模块针对 ARM64 Android 16，构建需 JDK 及配置好 `ANDROID_SDK_ROOT` 的 Android SDK 36、Build Tools 36.0.0。Windows 可用 Git Bash。更新模块时先结束通话。

```bash
bash dot-kws/build.sh
export MSYS_NO_PATHCONV=1
adb shell 'umask 077; mkdir -p /data/local/tmp/breeno-dot-kws'
adb push dot-kws/build/payload/. /data/local/tmp/breeno-dot-kws/
```

构建脚本下载并校验 sherpa-onnx 1.12.23、WenetSpeech 3.3M 中文关键词模型和 Kotlin 运行库。更新本版守护程序时请同步更新识别模块。仅在 Dot 虚拟屏呼叫界面和本轮服务均确认后，独立进程开始加载模型。确认 ChatGPT 使用麦克风且通话仍属本轮后才开始采音。识别在本地完成，不保存录音。Dot 通话本身仍通过网络传输语音。口令没有声纹验证，附近的人或扬声器也可能触发。

若 12 秒后仍未开麦，控制器会显示 `DOT_WAITING_MIC`，最多等到第 45 秒，超时后保留手动挂断。日志 `DOT_TIMING` 中的 `tap`、`service`、`micObserved` 都从本轮触发开始计时，单位为毫秒，依次表示点击返回、确认通话界面和服务、观察到录音权限正在使用。它们无法判断对方何时回答。

刷新控制器或执行 `status` 查看状态。`DOT_CALL_STARTED` 表示已进入呼叫界面，`DOT_LISTENING` 表示离线识别就绪，`DOT_MANUAL_ONLY` 表示请用控制器挂断，`DOT_VOICE_HANGUP` 表示已通过口令结束。通话结束或移交主屏后识别进程退出。若要临时停用，在模块目录创建空文件 `disabled`，将其改名即可恢复，下次通话生效。

例如 `sh /data/local/tmp/breeno2chatgpt.sh set-route power locked dot_call`，将最后的目标换成 `off` 可恢复原厂电源键行为。

```bash
sh /data/local/tmp/breeno2chatgpt.sh start                       # 启动后台守护
sh /data/local/tmp/breeno2chatgpt.sh stop                        # 停止守护和事件转发
sh /data/local/tmp/breeno2chatgpt.sh restart                     # 重启守护
sh /data/local/tmp/breeno2chatgpt.sh stop-vdisplay               # 挂断或取消虚拟屏通话
sh /data/local/tmp/breeno2chatgpt.sh status                      # 查看状态、4 场景路由、UID 与最近日志
sh /data/local/tmp/breeno2chatgpt.sh test voice unlocked         # 测试语音唤醒·解锁后目标（可省略 unlocked/locked 自动按当前锁屏态测试）
sh /data/local/tmp/breeno2chatgpt.sh test power locked           # 测试长按电源键·锁屏时目标
sh /data/local/tmp/breeno2chatgpt.sh set-route voice unlocked chatgpt_voice    # 设置语音·解锁后目标
sh /data/local/tmp/breeno2chatgpt.sh set-route voice locked chatgpt_vscreen    # 设置语音·锁屏时为免解锁虚拟屏 6 极高（再触发一键挂断）
sh /data/local/tmp/breeno2chatgpt.sh set-route voice locked chatgpt_session    # 设置语音·锁屏时目标（原生锁屏浮层）
sh /data/local/tmp/breeno2chatgpt.sh set-route power unlocked chatgpt_voice    # 设置电源键·解锁后目标
sh /data/local/tmp/breeno2chatgpt.sh set-route power locked gemini_session     # 设置电源键·锁屏时目标
sh /data/local/tmp/breeno2chatgpt.sh set-voice chatgpt_session   # 兼容旧命令：同时设置语音的解锁与锁屏目标
sh /data/local/tmp/breeno2chatgpt.sh set-power-target gemini_session  # 兼容旧命令：同时设置电源键的解锁与锁屏目标
sh /data/local/tmp/breeno2chatgpt.sh set-delay 0.25              # 调整麦克风交接延迟（0.05–2.00 秒）
sh /data/local/tmp/breeno2chatgpt.sh set-xhigh app_xhigh          # 首轮极高（默认）
sh /data/local/tmp/breeno2chatgpt.sh set-xhigh voice_xhigh        # 秒开再切
sh /data/local/tmp/breeno2chatgpt.sh set-xhigh off                # 默认 /voice
sh /data/local/tmp/breeno2chatgpt.sh test-xhigh                   # 按当前设置触发全屏语音
```

`set-xhigh` 在守护停止时也能保存，下一次唤醒即可生效。`status` 显示 `VOICE_XHIGH_MODE` 和最近日志。`test-xhigh` 返回后，自动调整可能仍在后台运行。

---

## 本机重编与回归测试

> 如需了解完整的系统架构、ChatGPT APK / Android 16 Binder 底层契约、性能演进账本、踩坑实录与后续接手指南，请参阅 **[docs/HANDOVER.md](docs/HANDOVER.md)**。

指定 R8/D8 JAR，或使用 `D8_BIN`、`ANDROID_SDK_ROOT` / `ANDROID_HOME` 下的 `build-tools`、PATH 中的 `d8`。编译成功后 `build.sh` 才替换 DEX。

```bash
R8_JAR=/path/to/r8.jar sh vdisplay/build.sh
out=$(mktemp -d)
javac --release 11 -encoding UTF-8 -d "$out" vdisplay/VDisplayHelper.java vdisplay/VDisplayHelperTest.java
java -cp "$out" VDisplayHelperTest
sh -n breeno2chatgpt.sh
sh tests/test-xhigh.sh
```

---

## 排错与自适配指南

### 1. 喊完“你好小布”后，直接连着说话前半句被截断怎么办？
所有“借原厂唤醒转发”方案在掐断小布、交接麦克风时都存在约 `0.3–1.0s` 的音频焦点切换空窗。推荐**两段式习惯**：
> 喊 **“你好小布”** → 停顿半秒听到 ChatGPT 提示音（或看到波形）→ 再说出你的问题。

如果偶尔出现 ChatGPT 弹出但未录到声音，可在控制器中把 **麦克风交接延迟** 从 `0.25s` 调大到 `0.35s` 或 `0.40s`。

### 2. 息屏锁屏下没有弹出 ChatGPT 原生浮层？
请按以下顺序自查：
1. 确认 **设置 → 默认应用 → 数字助理应用** 已选中 **ChatGPT**；
2. 电脑连 ADB 执行下面两条验证命令：
   ```bash
   # ① 校验接口偏移：返回内容中应包含 com.openai.chatgpt
   adb shell "service call voiceinteraction 19"

   # ② 直接测试锁屏原生浮层：成功应返回 Parcel(00000000 00000001)
   adb shell "service call voiceinteraction 3 null i32 0 i32 4 i32 -1"
   ```
   - 如果 ① 未返回 `com.openai.chatgpt`，说明默认助理未生效，或当前 Android 版本的 `IVoiceInteractionManagerService` 事务号不同；可在对应版本 AOSP `IVoiceInteractionManagerService.aidl` 中核对 `showSessionFromSession` 编号并修改脚本顶部的 `VOICE_SESSION_TX_CODE`。
   - 如果 ② 返回 `00000000 00000000`（false），先手动点开一次 ChatGPT 让其进程保活，再复测。

### 3. 喊“你好小布”没有任何拦截反应？
查看日志确认是否命中：
```bash
adb shell "sh /data/local/tmp/breeno2chatgpt.sh status"
```
- 如果日志没有任何“命中唤醒”记录，说明你当前固件版本的唤醒日志关键字有差异。可连着电脑执行以下只读抓包命令，同时喊一声“你好小布”，对照输出修改脚本中 `run_daemon()` 的关键字即可：
  ```bash
  adb shell "logcat -b system -b main -v uid | grep -iE 'speechassist|ovoicemanager|PowerKey'"
  ```

### 4. AutoJs6 运行控制器提示 Shizuku 执行失败？
1. 打开 Shizuku App，确认顶部显示 **“Shizuku 正在运行”**；
2. 点击 **“已授权应用”**，确认 **AutoJs6** 开关已打开；
3. 在 ColorOS 开发者选项中，如开启了“权限监控”导致 Shizuku 异常，可尝试关闭 **禁止权限监控**。

---

## 安全与隐私声明

- 守护程序与控制器不上传录音。可选的 Dot 离线挂断模块使用系统 shell 的录音权限，通话期间在本机识别口令，不保存音频。构建时会下载依赖。ChatGPT、Dot 和 Gemini 的在线语音由相应应用处理。
- `logcat` 规则只处理 `ActivityTaskManager`、`ActivityManager`、`PowerManagerService` 和 `KEYLOG_SinglePowerKeyMonitor`。运行日志保留触发规则、路由和诊断结果，超过 300 行自动截断。
- 所有操作均在 `shell (uid 2000)` 权限边界内完成。恢复系统助理角色和音频 AppOp 的操作见卸载步骤。

---

## 致谢

- 感谢 [joeyandu/ColorGoogle](https://github.com/joeyandu/ColorGoogle) 公开的 GPL 架构文档与 `IVoiceInteractionManagerService.showSessionFromSession` 思路启发；
- 感谢 [Shizuku](https://shizuku.rikka.app/) 与 [SuperMonster003/AutoJs6](https://github.com/SuperMonster003/AutoJs6) 提供的免 Root 生态能力。

---

## License

[MIT](LICENSE)
