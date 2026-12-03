# ColorOS Breeno to ChatGPT

**免 Root、100% 源码透明可审计** 的国行 ColorOS（OPPO / 一加 / 真我）AI 语音助理替换方案。

无需解锁 Bootloader、无需安装任何闭源 APK、无需额外常驻麦克风监听：直接复用手机芯片原厂低功耗硬件 DSP 语音唤醒（**“你好小布” / “小布小布”**）与 **长按电源键 0.5 秒**，在 **息屏锁屏** 与 **亮屏解锁** 状态下毫秒级掐断小布助手、释放麦克风，**免解锁直接弹出 ChatGPT 或 Gemini 的系统原生语音助理浮层并自动开麦对话**（支持在手机上一键热切换 ChatGPT ⇄ Gemini，自动同步默认数字助理，且不误伤手动点开桌面小布图标）。

---

## 核心特性

- **真正免 Root**：仅使用标准 ADB / Shizuku（`shell uid 2000`），不修改任何系统分区，随时一键停止、100% 还原原厂小布。
- **息屏锁屏直接开麦（无需解锁）**：绕开普通 Activity 无法穿透锁屏的限制，直接触发 Android 系统原生 `VoiceInteractionSession` 锁屏浮层。
- **零额外麦克风耗电**：不申请 `RECORD_AUDIO`，平时由手机原厂低功耗 DSP 听唤醒词；后台仅以阻塞方式过滤 5 个精准 `logcat` tag，空闲 CPU 占用几乎为 `0%`。
- **100% 源码透明、零联网**：守护脚本（[breeno2chatgpt.sh](breeno2chatgpt.sh)）和手机端控制面板（[controller/ChatGPT语音唤醒控制器.js](controller/ChatGPT语音唤醒控制器.js)）均在本地运行，脚本本身不发送网络请求。
- **4 场景独立路由（语音唤醒 / 电源键 × 解锁后 / 锁屏时）**：
  - 四个场景均可独立绑定 `ChatGPT 浮层` / `Gemini 浮层` / `ChatGPT 全屏（自动 6 极高）` / **`ChatGPT 锁屏极高（免解锁虚拟屏直连 6 极高）`** / `原厂小布`；
  - 锁屏选择 `ChatGPT 锁屏极高` 时，由 100% 开源的本地 `vdisplay.dex`（`uid 2000`）按需创建 `FLAG_ALWAYS_UNLOCKED` 虚拟屏，在主屏保持息屏的状态下直接建立 `6 极高` 语音通话并公放回复，**通话中再次触发自动一键挂断并销毁虚拟屏（待机零耗电）**；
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
    A["喊“你好小布” (DSP低功耗唤醒)\n或 长按电源键 0.5 秒"] --> B["ColorOS 触发 com.oplus.ovoicemanager.wakeup\n或 KEYLOG_SinglePowerKeyMonitor"]
    B --> C["breeno2chatgpt.sh (uid 2000)\n55ms 内捕获精准 logcat 特征"]
    C --> D{"3 秒防抖\n& 非手动点开小布?"}
    D -- "否" --> E["放行原厂小布"]
    D -- "是" --> F["am force-stop com.heytap.speechassist\n瞬间关闭小布并释放麦克风"]
    F --> G["等待 HANDOFF_DELAY (默认 0.25s)"]
    G --> H["service call voiceinteraction 3\n唤醒 ChatGPT 原生锁屏语音浮层并开麦"]
    H -- "若返回非 true" --> I["自动回退 https://chatgpt.com/voice"]
```

---

## 实机验证环境与兼容边界

| 项目 | 已验证配置 |
|---|---|
| 机型 | OnePlus Ace 2 (`PHK110`, 国行版) |
| 系统 | ColorOS 16.0.0 / Android 16 (SDK 36) / 构建号 `PHK110_16.0.5.1301(CN01)` |
| 小布助手 | `com.heytap.speechassist` 13.4.3 |
| ChatGPT | `com.openai.chatgpt` 1.2026.328 |
| 权限环境 | **未 Root**，Shizuku v13/v14 (`uid 2000`) + AutoJs6 6.3.0 |
| 验证结果 | 亮屏解锁语音唤醒 ✅ / 息屏锁屏免解锁直接开麦 ✅ / 长按电源键 ✅ / ChatGPT ⇄ Gemini 一键热切 ✅ / 手动点小布不误伤 ✅ |

> **兼容边界说明**：
> - 本方案专为 **国行 ColorOS（OPPO / 一加 / 真我）Android 14–16** 设计。
> - 若你的系统不是 Android 16，或 `service call voiceinteraction 3` 返回异常，请参考下方「[排错与自适配指南](#排错与自适配指南)」校准 `VOICE_SESSION_TX_CODE` 或 `logcat` 特征。
> - 非 ColorOS 机型（小米 HyperOS / vivo OriginOS）原理一致，只需替换脚本中的原厂唤醒包名与 `logcat` 匹配关键字即可。

---

## 仓库结构

```text
coloros-breeno-to-chatgpt/
├── breeno2chatgpt.sh                       # 手机端核心守护脚本（运行于 /data/local/tmp/）
├── vdisplay/
│   ├── VDisplayHelper.java                 # 100% 开源免解锁虚拟屏助手源码（uid 2000）
│   ├── build.sh                            # 本地重新编译脚本（javac + D8）
│   └── vdisplay.dex                        # 预编译精简产物（~15KB，运行于 /data/local/tmp/）
├── controller/
│   └── ChatGPT语音唤醒控制器.js             # AutoJs6 + Shizuku 手机端图形控制面板
├── scripts/
│   ├── install.ps1                         # Windows PowerShell 一键部署脚本
│   └── install.sh                          # macOS / Linux / Git Bash 一键部署脚本
├── LICENSE                                 # MIT 开源协议
└── README.md
```

---

## 保姆级使用教程

### 第一步：手机端准备（约 3 分钟）

1. **安装并登录 ChatGPT**，确保在你的网络环境下，手动打开 ChatGPT 的语音对话可以正常说话与回复。
2. **将 ChatGPT 设为系统默认数字助理**（关键！原生锁屏语音浮层依赖此项）：
   - 打开手机 **设置 → 应用 → 默认应用 → 数字助理应用** → 选择 **ChatGPT**。
3. **保持原厂小布语音唤醒开启**（我们借用它的低功耗硬件 DSP 听词）：
   - 打开 **设置 → 小布助手 → 语音唤醒**，确保“你好小布”或“小布小布”处于开启状态，并开启**息屏唤醒**。
   - 如需**长按电源键唤醒**：打开 **设置 → 系统与更新/其他设置 → 电源键 → 长按电源键**，选择 **语音助手（小布）**。
4. **开启 USB 调试**（仅首次部署需要）：
   - 打开 **设置 → 关于本机 → 版本信息**，连续点击 **版本号** 7 次开启开发者选项；
   - 进入 **开发者选项**，打开 **USB 调试**（建议顺手开启 **无线调试** 供 Shizuku 使用）。
5. **（强烈推荐）安装手机端脱离电脑工具**：
   - [Shizuku](https://shizuku.rikka.app/)（或 Shizuku-Next）：用于手机重启后脱离电脑恢复守护进程；
   - [AutoJs6](https://github.com/SuperMonster003/AutoJs6)：用于手机桌面一键启停、查日志与切换设置（安装后在 Shizuku 中授权给 AutoJs6）。
6. **防止 ChatGPT 被后台误杀**：
   - 长按 ChatGPT 图标 → 应用信息 → 耗电管理 → 开启 **允许完全后台行为** 与 **允许自启动**。

---

### 第二步：首次部署（有线连电脑）

将手机通过数据线连接电脑，确保电脑已安装 [Android Platform-Tools (adb)](https://developer.android.com/tools/releases/platform-tools) 并在手机上点击 **“允许 USB 调试”**。

#### 方式 A：一键部署脚本（推荐）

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

#### 方式 B：手动 4 行 ADB 命令

> Windows Git Bash 用户请先执行 `export MSYS_NO_PATHCONV=1`，防止路径被自动改写；且必须保证 `breeno2chatgpt.sh` 为 **LF (`\n`)** 换行符。

```bash
adb push breeno2chatgpt.sh /data/local/tmp/breeno2chatgpt.sh
adb shell "mkdir -p /sdcard/脚本 /sdcard/Download"
adb push "controller/ChatGPT语音唤醒控制器.js" "/sdcard/脚本/ChatGPT语音唤醒控制器.js"
adb shell "chmod 755 /data/local/tmp/breeno2chatgpt.sh && sh /data/local/tmp/breeno2chatgpt.sh restart && sh /data/local/tmp/breeno2chatgpt.sh status"
```

看到类似如下输出即表示部署成功，此时**可以拔掉数据线**：

```text
STARTED (pid=16076, voice=chatgpt_session, power=gemini_session)
STATUS=RUNNING pid=16076 voice=chatgpt_session power=gemini_session delay=0.25s
VOICE_XHIGH_MODE=app_xhigh
WAKEUP_UID=10075
```

---

### 第三步：手机端日常开关与管理（无需连电脑）

1. 在手机上打开 **AutoJs6**，首页默认目录（`/sdcard/脚本`）下拉刷新，即可看到 `ChatGPT语音唤醒控制器.js`（同时在 `/sdcard/Download/` 也保留了一份备份）。
2. **强烈建议**：在 AutoJs6 中点该脚本右侧菜单 `⋮`（或长按）→ **创建快捷方式**，把它放到手机桌面。
3. 以后点击桌面图标即可打开 **无框物理液态玻璃控制中心（AGSL GPU Shader）**：
   - **自定义壁纸与实时光学折射**：点右上角 **「背景」** 可从手机相册选图，支持 **清晰 / 轻柔焦 / 深柔焦** 切换，玻璃卡片实时对背后壁纸进行 Snell 边缘折射、微量色散、体散射与水面焦散渲染（滚动同步跟随）；同时支持 **深色 / 浅色** 纯净单色模式一键切换；
   - **主状态大卡**：实时显示运行状态、PID 与 4 场景（解锁后 / 锁屏时）路由摘要，支持一键启停与重启；
   - **语音唤醒 & 长按电源键 4 场景独立路由**：每张入口卡片内置 **「解锁后 / 锁屏时」** 液态玻璃分段胶囊，可分别为每个场景绑定 `ChatGPT 浮层` / `Gemini 浮层` / `ChatGPT 全屏` / `原厂小布`，并按当前选中场景一键「测试」；
   - **ChatGPT 全屏 · 思考强度（xhigh）**：任选「首轮极高」「秒开再切」或「原样 /voice」，内置按分辨率与 ChatGPT 版本号绑定的坐标缓存提速，供两个入口的 `ChatGPT 全屏` 路由共用；
   - **体验微调 & 运行日志**：原生滑块调节麦克风交接延迟（`0.10s ~ 0.60s`），一屏查看并复制实时日志。

#### ChatGPT 全屏自动选择 `6 极高（xhigh）`

在 ChatGPT `1.2026.328` 的原生语音浮层中，系统入口使用默认的 `即时（Instant）` 语音档位，浮层没有强度滑块。直接打开官方 `/voice` 时由 ChatGPT 决定初始档位，通常是 `即时`。亮屏解锁后，全屏语音可以用以下两种方式选择 `6 极高`。

| 控制面板选项 | 启动和选择档位的方式 |
|---|---|
| **首轮极高**（`app_xhigh`，默认） | 打开 ChatGPT 主界面，通过分辨率+版本号绑定缓存坐标快速点击右上角语音按钮进入对话（首次自动学习，后续 ~1s 秒进）。若主聊天页已选 `6 极高`，首轮即沿用该档位，后台再静默核对兜底。 |
| **秒开再切**（`voice_xhigh`） | 先打开官方 `/voice`，加载就绪后以 0.6s 闪电连点切至第 4 格并收起（避开滑块自动收起竞态），再回读常驻底部强度按钮闭环确认 `6 极高`（读到 Pro 自动向左微调）。 |
| **原样 /voice**（`off`） | 直接打开官方 `/voice`，由应用决定档位。 |

所有自动调整均以常驻底部「调整强度」按钮的无障碍状态文案做最终闭环校验，绝不误留在 `Pro`。锁屏场景建议直接绑定 `ChatGPT 浮层` 或 `Gemini 浮层` 实现免解锁直接开麦，解锁后绑定 `ChatGPT 全屏` 获取 `6 极高` 深度思考。

---

### 第四步：手机重启后如何恢复（5 秒，无需连电脑）

- **脚本文件永久保留**：`/data/local/tmp/breeno2chatgpt.sh` 与 `/sdcard/脚本/ChatGPT语音唤醒控制器.js` 不会因重启丢失。
- **后台守护会随重启退出**（免 Root 的正常系统限制），重启手机后只需两步恢复：
  1. 打开 **Shizuku**（通过无线调试启动服务）；
  2. 点击桌面的 **ChatGPT语音唤醒控制器** 快捷方式 → 点 **“▶ 开启”**。

---

### 第五步：完全卸载与还原

如需彻底移除，只需先在控制器里点 **关闭转发**，或通过 ADB 执行：

```bash
adb shell "sh /data/local/tmp/breeno2chatgpt.sh stop && rm -f /data/local/tmp/breeno2chatgpt.*"
```

然后按需删除手机 `/sdcard/脚本/ChatGPT语音唤醒控制器.js` 与 `/sdcard/Download/ChatGPT语音唤醒控制器.js` 即可，系统不留任何改动。

---

## 命令行参考（ADB / Shizuku 终端）

```bash
sh /data/local/tmp/breeno2chatgpt.sh start                       # 启动后台守护
sh /data/local/tmp/breeno2chatgpt.sh stop                        # 停止守护（恢复原厂小布）
sh /data/local/tmp/breeno2chatgpt.sh restart                     # 重启守护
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
sh /data/local/tmp/breeno2chatgpt.sh set-delay 0.25              # 调整麦克风交接延迟（秒）
sh /data/local/tmp/breeno2chatgpt.sh set-xhigh app_xhigh          # 首轮极高（默认）
sh /data/local/tmp/breeno2chatgpt.sh set-xhigh voice_xhigh        # 秒开再切
sh /data/local/tmp/breeno2chatgpt.sh set-xhigh off                # 原样 /voice
sh /data/local/tmp/breeno2chatgpt.sh test-xhigh                   # 按当前设置触发全屏语音
```

`set-xhigh` 在守护停止时也能保存，下一次唤醒即可生效。`status` 显示 `VOICE_XHIGH_MODE` 和最近日志。`test-xhigh` 返回后，自动调整可能仍在后台运行。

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
   adb shell "service call voiceinteraction 3 null i32 0 i32 7 i32 -1"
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
  adb shell "logcat -b system -b main -T 1 | grep -iE 'speechassist|ovoicemanager|PowerKey'"
  ```

### 4. AutoJs6 运行控制器提示 Shizuku 执行失败？
1. 打开 Shizuku App，确认顶部显示 **“Shizuku 正在运行”**；
2. 点击 **“已授权应用”**，确认 **AutoJs6** 开关已打开；
3. 在 ColorOS 开发者选项中，如开启了“权限监控”导致 Shizuku 异常，可尝试关闭 **禁止权限监控**。

---

## 安全与隐私声明

- 本项目全部代码公开透明，**零联网、零统计、零广告、零录音权限**。
- `logcat` 仅在手机本地实时匹配固定的 5 个系统 tag 关键字，不上传、不持久化任何用户对话内容；本地运行日志仅记录触发时间戳与命中规则名，且超过 300 行自动截断。
- 所有操作均在用户空间与 `shell (uid 2000)` 权限边界内完成，不触碰系统分区，卸载即完全复原。

---

## 致谢

- 感谢 [joeyandu/ColorGoogle](https://github.com/joeyandu/ColorGoogle) 公开的 GPL 架构文档与 `IVoiceInteractionManagerService.showSessionFromSession` 思路启发；
- 感谢 [Shizuku](https://shizuku.rikka.app/) 与 [SuperMonster003/AutoJs6](https://github.com/SuperMonster003/AutoJs6) 提供的免 Root 生态能力。

---

## License

[MIT](LICENSE)
