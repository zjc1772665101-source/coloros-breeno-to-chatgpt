# 架构设计、底层契约与维护交接手册（HANDOVER）

> 本文件供项目作者与后续接手的维护者 / AI 代理在 5 分钟内恢复全部工程上下文。内容涵盖设计红线、已验证的 APK / Android 16 Binder 底层契约、踩坑实录、性能演进基准、状态机与重启恢复机制，以及本地构建与真机回归流程。

---

## 1. 基线环境与核心不变量（红线）

### 1.1 已验证真机基线

| 维度 | 基线配置 |
|---|---|
| 机型与屏幕 | OnePlus Ace 2 (`PHK110` 国行)，`1240×2772 @ 560dpi`（逻辑尺寸 `354.3×792.0dp`） |
| 系统版本 | ColorOS 16.0.0 / Android 16 (SDK 36)，构建号 `PHK110_16.0.5.1301(CN01)` |
| 运行权限 | **免 Root**，`shell uid 2000`（ADB / Shizuku-Next `14.0.42-next`） |
| 关键应用版本 | `com.openai.chatgpt` `1.2026.328` (`versionCode=2632815`) · `com.heytap.speechassist` `13.4.3` · `org.autojs.autojs6` `6.8.0` |
| 原厂唤醒包 | `com.oplus.ovoicemanager.wakeup`（示例 UID `10075`，运行时动态获取） |

### 1.2 不可突破的工程红线

1. **严格免 Root、100% 源码透明**：仅依赖标准 `shell (uid 2000)` 权限与标准 JDK 11 编译（[VDisplayHelper.java](../vdisplay/VDisplayHelper.java) 不引入 `android.jar`，所有 Android 框架 API 均采用纯反射）。
2. **平时待机零耗电底线**：
   - 待机期间必须 **0 虚拟屏、0 WakeLock、0 性能 Boost、0 `UiAutomation`、~0% CPU**（常驻 Java 守护仅阻塞在 `logcat` 管道，进程状态 `S`）。
   - **明确放弃的方案**：后台常驻挂着一个开着 ChatGPT 的虚拟屏（会持续占内存/渲染管线且触发应用保活耗电）。
3. **绝不误选 `6 Pro`**：
   - 旧版滑块曾使用 5 档布局。切换只使用文案精确、唯一且可执行无障碍点击的「极高」选项，选后复核面板关闭时的实际档位。
   - Work 配置须精确核对 `GPT-6.2 Sol / 极高`。未核验的面板布局只允许用可识别的关闭控件。读到 Pro 时返回 `EffortResult.UNSAFE`，仅在任务、窗口及本轮语音服务均已绑定时执行挂断。
4. **绝不串旧对话**：
   - `app_xhigh` 路径进入 ChatGPT `MainActivity` 后，必须满足 `homeFrames >= 2` 且持续 `FRESH_HOME_STABLE_MS = 180ms` 未见旧聊天标记（`新聊天`/`编辑菜单`/`朗读`/`分享` 等）才允许点击「开始语音对话」；若检测到旧聊天则先点击「新聊天」再重新校验。
   - 两次首页观测须属于同一窗口且树完整。点前清空 UIA 缓存，并扩大树的覆盖范围复检。离屏父节点的可见子节点仍会被检查。
5. **不干扰用户主屏与日常使用**：
   - 虚拟屏带 `FLAG_OWN_FOCUS | FLAG_STEAL_TOP_FOCUS_DISABLED`，绝不抢主屏焦点、不切走用户前台应用、锁屏下保持主屏息屏；
   - 手动点击桌面「小布助手」图标与「电源键 + 音量上」关机菜单均不拦截。
6. **兼容契约不得破坏**：
   - 保持 [breeno2chatgpt.sh](../breeno2chatgpt.sh) 全部 CLI 子命令/输出格式与 [ChatGPT语音唤醒控制器.js](../controller/ChatGPT语音唤醒控制器.js) 的解析正则 100% 兼容。
   - **必须保留 `daemon_dex_ready()` 对 `[ -s "$VDISPLAY_DEX" ]`（文件非空）的检查**：[tests/test-xhigh.sh](../tests/test-xhigh.sh) 中存在 0 字节假 `vdisplay.dex` 夹具测试 Shell 降级路径。

---

## 2. 总体架构与组件职责

```mermaid
flowchart TD
    HW["硬件 DSP 唤醒 (你好小布) / 长按电源键"] --> LC["logcat 4 Tag 监听"]
    LC --> DM["VDisplayHelper daemon (uid 2000 常驻休眠热引擎)"]
    CLI["breeno2chatgpt.sh CLI / 控制面板 / 一键恢复脚本"] <-->|"抽象 LocalServerSocket (breeno2chatgpt.ctrl)\n双向 UID 校验 + 退出码 0/1/2"| DM
    CLI -. "无非空 DEX 或绑定失败时自动降级" .-> SH["breeno2chatgpt.sh _daemon (纯 Shell 守护)"]
    DM --> DQ["有界分发队列 (解耦 logcat 读取与执行)"]
    DQ --> RT{"4 场景路由 (语音/电源 × 解锁/锁屏)"}
    RT -->|off| PASS["直接放行 (0 WakeLock / 0 Boost)"]
    RT -->|chatgpt_session / gemini_session| VIS["Binder 直连 IRoleManager + IVoiceInteractionManagerService#3"]
    RT -->|chatgpt_voice| MAIN["主屏全屏 app_xhigh / voice_xhigh / off"]
    RT -->|chatgpt_vscreen| VS["按需 3/8 同 dp 隐形虚拟屏 + 并行异步杀小布 + 事件驱动 UIA"]
    RT -->|dot_call| DOT["临时虚拟屏打开 /dots，核对当前 Dot 与唯一通话入口"]
    DOT --> CALL["确认通话界面和 AgentVoiceForegroundService"]
    CALL --> KWS["可选的本地挂断识别，按本轮通话生命周期运行"]
    VS --> ACT["当代语音 UI、极高与前台服务确认 -> 释放 UIA / Boost / WakeLock"]
```

### 仓库文件索引

| 文件 | 职责 |
|---|---|
| [vdisplay/VDisplayHelper.java](../vdisplay/VDisplayHelper.java) | 核心 Java 热引擎：`daemon` 常驻守护、`ctrl` 控制客户端、`vscreen`/`vscreen_test` 虚拟屏会话、`app_xhigh`/`voice_xhigh` 主屏辅助、单所有者 `PerfController`、事件驱动 `UiaSession`、纯静态 `RouteConfig`/`LogMatcher` |
| [vdisplay/vdisplay.dex](../vdisplay/vdisplay.dex) | 纯 JDK 11 + D8 预编译产物（约 105KB），随仓库提供 |
| [vdisplay/build.sh](../vdisplay/build.sh) | 本地重编脚本（校验 `javac --release 11` + D8 打包，成功才替换 DEX） |
| [vdisplay/VDisplayHelperTest.java](../vdisplay/VDisplayHelperTest.java) | 纯 JDK 离线单元测试（标签解析、防 Pro 滑块、防串旧聊天、窗口焦点、安全点击/挂断、3/8 同 dp 分辨率、`RouteConfig`、`LogMatcher`、`beforeTapStart`） |
| [breeno2chatgpt.sh](../breeno2chatgpt.sh) | CLI 入口、配置管理、生命周期锁与纯 Shell 降级守护（**必须保持 LF 换行**） |
| [controller/ChatGPT语音唤醒控制器.js](../controller/ChatGPT语音唤醒控制器.js) | AutoJs6 AGSL 液态玻璃控制中心（含 Shizuku 未连接时的一键唤醒并启动热引擎） |
| [controller/ChatGPT语音唤醒一键恢复.js](../controller/ChatGPT语音唤醒一键恢复.js) | 无界面免 Root 开机自动恢复 / 桌面一键静默恢复脚本（跑完即退出） |
| [scripts/install.sh](../scripts/install.sh) / [install.ps1](../scripts/install.ps1) / [install-remote.sh](../scripts/install-remote.sh) | 原子暂存校验、自动备份与失败回滚的一键部署脚本 |
| [tests/test-xhigh.sh](../tests/test-xhigh.sh) | 配置、路由、防伪造日志、防抖持久化、虚拟屏状态机、CLI 生命周期与安装回滚回归测试（同时兼容 Linux/Git Bash 与 Android 16 原生 `mksh`） |

---

## 3. 已验证的底层契约（逆向与真机探测一手结论）

### 3.1 ChatGPT Android `1.2026.328` (`versionCode=2632815`) 静态核验结论

经 JADX 与 Dalvik 字节码交叉核验，确认以下平台限制（升级 ChatGPT 后如行为变化可按此复核）：

1. **公开深链 `/voice` 无思考强度参数**：
   - `ChatGptDeeplinkActivity` → `Lr0v.g` 仅读取 `q`、`prompt`、`hidden`、`mode`、`voice_id`、`voice_picker`、`available_voice_ids`、`voice_source`（仅识别 `wingman_home_takeover`）、`voice_landing` 与广告元数据。
   - 根路径 Work 分支（`/`, `/app` 且 `surface=work|tpp`）读取的 `model` 与 `service_tier` **到不了 `/voice`**，且不解析 `reasoning_effort`/`thinking_effort`/`xhigh`。
   - `getQueryParameters` 后接 `singleOrNull`，同名参数重复传递会被丢弃。
2. **系统原生语音浮层（`VoiceInteractionSession`）**：
   - 默认总是 `Instant`（即时）档位，且浮层 UI 不提供五档思考强度滑块，无法通过免 Root 手段让浮层进入 `6 极高`。
3. **免 Root 实现首轮 `6 极高` 的唯一实证路线**：
   - `app_xhigh`（默认、最快）：打开 ChatGPT 首页 `MainActivity` → 确认为空白新聊天 → 点击「开始语音对话」，自然继承上一次选定的 `6 极高` 并实时核验；
   - `voice_xhigh`（直达语音）：副屏先确认小布停止，再打开 `https://chatgpt.com/voice`。只有可核验的旧版语义选项允许切换。已观测到语音但强度待核验时，以 `STARTING` 和 `EFFORT_XHIGH_UNCONFIRMED` 保留会话，控制器仍可请求停止。

### 3.2 ColorOS 16 / Android 16 (`uid 2000`) Binder 直连契约

以下接口均在 PHK110 真机实测 `uid 2000` 可直接反射调用（`prewarmServices()` 启动时一次性缓存 `Method` 与代理）：

| 系统服务 | 调用方法 | 实测耗时 | 关键注意事项 |
|---|---|---:|---|
| `IPowerManager` | `setPowerMode(3 /* FIXED_PERFORMANCE */, bool)`、`setPowerMode(5 /* LAUNCH */, bool)`、`setPowerBoost(0 /* INTERACTION */, ms)`、`acquireWakeLock`/`releaseWakeLock` | ~0ms | 由单所有者 `PerfController`（带世代令牌 `gen`）统一管理，防止旧定时回调误关新会话；`off` 路由绝不触发 |
| `IWindowManager` | `isKeyguardLocked()` | ~0ms | 配合 `DisplayManagerGlobal.getDisplayInfo(0).state == 2`（`STATE_ON`）替代 3 次 `dumpsys` |
| `DisplayManagerGlobal` | `getDisplayInfo(0)` | ~0ms | 获取主屏 `logicalWidth/logicalHeight/logicalDensityDpi`，用于计算精确 3/8 同 dp 虚拟屏规格 |
| `IDisplayManager` | `createVirtualDisplay(...)` / `releaseVirtualDisplay(...)` | ~11–44ms | **去掉 `FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS`** 避免拉起副屏桌面 |
| `IActivityTaskManager` | `startActivityAsUser(null, "com.android.shell", null, intent, null, null, null, 0, 0, null, optionsBundle, 0)` | ~40–55ms | 虚拟屏必加 `FLAG_ACTIVITY_NEW_TASK | FLAG_ACTIVITY_NO_ANIMATION` (`0x10010000`) + `ActivityOptions.setLaunchDisplayId(display)` |
| `IActivityManager` | `forceStopPackage(pkg, 0)` | 4ms（空闲）/ **510ms（撞转场）** | **必须异步并行执行**，详见第 4 节踩坑 #2 |
| `IActivityManager` | `getServices(2000, 0)` | ~1ms | **必须设大上限且判 `INACTIVE` 时复核 `dumpsys`**，详见第 4 节踩坑 #1 |
| `IVoiceInteractionManagerService` | `showSessionFromSession(null, null, 4, null)`（CLI 回退 `service call voiceinteraction 3 ...`） | ~5ms | 需先由 `IRoleManager` 确认目标包为 `android.app.role.ASSISTANT` |
| `IRoleManager` | `getRoleHoldersAsUser("android.app.role.ASSISTANT", 0)` | ~1ms | 切助理后轮询读回超时必须返回 `false`，不得假阳性放行 |

### 3.3 `logcat` 6 条可信触发规则与防伪造策略

监听 `-b system -b main -v uid` 的 4 个 Tag：`ActivityTaskManager:D`、`ActivityManager:I`、`PowerManagerService:I`、`KEYLOG_SinglePowerKeyMonitor:V`。

| 规则名 | 来源 | 触发条件（均须 `sender` 为 `1000` 或 `system` 且时间戳严后于游标） | 备注 |
|---|---|---|---|
| `voice_pms_wakeup` | `voice` | `PowerManagerService` 包含 `Waking up` + `uid=<WAKEUP_UID>` + `WakeupService` | 仅常驻热引擎启用，息屏抢跑 **35–50ms**；异步杀小布延迟 100ms 待 `FloatSpeechActivity` 现身后一锅端 |
| `voice_atm_theme` | `voice` | `Pkg=com.heytap.speechassist` + `LaunchedFromPackage=com.oplus.ovoicemanager.wakeup` | 亮/息屏主语音唤醒规则 |
| `voice_atm_uid` | `voice` | `com.heytap.speechassist` + `from uid <WAKEUP_UID> ` | 备用语音规则 |
| `voice_speech_service` | `voice` | `ACTIVATE_SPEECH_ASSIST` + `SpeechService`，且 2 秒内存在可信 `WAKEUP_PKG` 标记（且不在电源键穿透窗口内） | 服务直启兜底 |
| `power_long_press` | `power` | `PowerKey:onLongPress` 或 `Detect long press KEYCODE_POWER` | 同时开启 2 秒 `powerPassthroughUntil` |
| `power_speech_service` | `power` | `ACTIVATE_SPEECH_ASSIST` + `SpeechService` + `callingPackage: android` | 电源键长按服务兜底 |

- **防重放与防抖**：`voice` 与 `power` 各自独立按单调时钟防抖 3 秒，时间戳持久化在 `$STATE_DIR/last_trigger.<kind>.ts`，支持 12 月/1 月跨年游标判定。

### 3.4 控制面 Socket 协议（`breeno2chatgpt.ctrl`）

- 抽象 Unix 域套接字 `LocalServerSocket("breeno2chatgpt.ctrl")`：
  - 服务端：`setSoTimeout(3000)`、单行上限 256 字节、仅允许 `peerUid == myUid || peerUid == 0`；绑定失败立即中止守护进程（**绝不先写 PID**）；
  - 客户端 `VDisplayHelper ctrl <CMD>`：同样校验服务端 `getPeerCredentials().getUid()`，并严格区分退出码：
    - `0`：成功；
    - `1`：服务端已连接并受理，但返回 `ERR` 或超时（**Shell 严禁回退重复派发第二次交接**）；
    - `2`：连接失败或对端 UID 校验未通过（未受理，Shell 才允许回退）。
  - 支持 `PING`、`STOP_VDISPLAY`、`TEST <target>` 和 `SHUTDOWN`，应答格式沿用 `PONG pid=<pid>`、`VDISPLAY_STOPPED|VDISPLAY_IDLE|VDISPLAY_STOP_UNCONFIRMED`、`TEST_DONE (target=...)` 和 `SHUTDOWN_OK`。停机时先暂停分发，确认语音及资源回收后才关闭服务。未确认时返回 `VDISPLAY_STOP_UNCONFIRMED` 并保留守护进程供后续查询。

---

### Dot 电话的验证边界

- `dot_call` 使用 ChatGPT 当前 Dot 的上下文。普通语音使用的 `VoiceModeForegroundService` 无法证明 Dot 已开麦，也无法确认 Dot 已经挂断。测试普通语音和 Dot 时分别检查对应的服务。
- `DOT_CALL_STARTED` 只代表已看到通话控件和本轮前台服务。接听可能晚几秒。比较启动耗时时，分别记录打开页面、通话服务启动、ChatGPT 实际开麦和离线识别开始采音。不要把点击回执或 `TEST_DONE` 当作接通。
- [离线挂断模块](../README.md#安装-dot-离线挂断模块)需要独立构建。使用 `VOICE_RECOGNITION`，真机验证时检查两路录音均未被系统静音。PHK110 上第二路使用 `VOICE_COMMUNICATION` 时曾导致第一路静音。系统原厂唤醒在通话期间可能暂停。
- 回归时覆盖缺少模块、呼叫中取消、接通后口令挂断、手动挂断、通话转到主屏和自然结束。结束后检查 `VDISPLAY`、录音状态和识别子进程。切勿把聊天文本、用户标识、带参数的深链或原始音频写入诊断日志。

## 4. 关键踩坑实录（切勿重踩！）

1. **`IActivityManager.getServices(200, 0)` 截断误判坑**：
   - 现象：PHK110 运行服务实测达 **293 个**，传 `maxNum=200` 导致已启动并正在录音的 `VoiceModeForegroundService` 被截断漏检，引发 5 秒超时 `VOICE_NOT_STARTED` 及 `confirmHangup` 假确认。
   - 解法：改为 `MAX_RUNNING_SERVICES = 2000`；命中 `ACTIVE` 仍走 1ms Binder 直连，但凡判 `INACTIVE`（含挂断确认、通话保活结束、建连定期复核）必须用 `dumpsys -t 1 activity services com.openai.chatgpt` 二次验证。
2. **真实唤醒同步 `forceStopPackage(com.heytap.speechassist)` 510ms 硬卡死坑**：
   - 现象：`manual_test` 下 `forceStopPackage` 仅 4ms，但真实喊“你好小布”命中 `voice_atm_theme` 时小布 `FloatSpeechActivity` 正处于启动态，同步调用 `forceStopPackage` 会正面撞上 `Activity top resumed state loss timeout`，硬卡 **510ms** 才开始建屏。
   - 解法：`chatgpt_vscreen` 路径先零阻塞建虚拟屏并直连拉起 `ChatGPT/.MainActivity`，紧接着在后台线程 `b2c-stop-breeno` 异步执行 `forceStopPackage`，仅在点击「开始语音对话」前 `await` 确认麦克风已释放（510ms 完全藏在首页渲染背后）。
3. **虚拟屏 `FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS` 触发副屏桌面 + 475ms 转场动画坑**：
   - 现象：带该标志建虚拟屏会让系统先拉起 `SecondaryDisplayLauncher`，覆盖 ChatGPT 时白播 475ms 转场动画。
   - 解法：去掉 `FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS`，并在 `startActivityDirect` 对 `display > 0` 附加 `FLAG_ACTIVITY_NO_ANIMATION`，转场从 475ms 压至 **9ms**（整体直降近 1 秒）。
4. **ColorOS 拦截副屏唤醒导致息屏 CPU 降频**：
   - 现象：ColorOS 日志 `PowerManagerServiceExtImpl: interceptWakeDisplayGroupNoUpdateLocked: ignore groupId=1`，息屏下小核降频让冷启 `app_process64` + Shell `fork` 暴慢 8.3 倍（0.36s → 3.0s）。
   - 解法：常驻休眠 Java 热引擎（零 JVM 冷启）+ 启动期 `PARTIAL_WAKE_LOCK` + 单所有者 `PerfController`（`MODE_LAUNCH` + `MODE_FIXED_PERFORMANCE`，带 6.5s 硬定时保护），进入 `ACTIVE`/清理/停机瞬间立即释放；守护启动时一次性将 `com.openai.chatgpt` 加入系统 Doze 白名单避免息屏内存压缩。
5. **常驻进程 `MainLooper` 与短命线程坑**：
   - 现象：原独立进程在工作线程里直接 `Looper.prepareMainLooper()`；改为常驻进程后若在短命子线程调用，后续系统回调发到主 Looper 会命中已死线程。
   - 解法：`ensureMainLooper()` 启动常驻 `b2c-main-looper` 守护线程（空闲 epoll 阻塞 0% CPU）。
6. **快速取消时的 WakeLock 泄漏与清理中误返 `IDLE` 坑（Codex 审查捕获）**：
   - 解法：构造 `VscreenSession` 后先 `attachResources(pm, wl, boostGen)` 再发布 `activeVscreen`；严格区分 `cleanupStarted`（防重入）与 `finished`（`isDone()`），`stopActiveVscreen()` 等待 6.6s 超时不清空引用并返回 `VDISPLAY_STOP_UNCONFIRMED`；按会话代次 `sessionGenSeq` 门控 `vdisplay.state` 写入，防止旧会话 `ENDED` 覆盖新会话。
7. **Compose 语音按钮 `ACTION_CLICK` 空转坑**：
   - 现象：非 `isClickable()` 节点盲试 `ACTION_CLICK` 会白耗 ~16ms 并触发 `event=accessibility` 后才回退 `injectTap`。
   - 解法：`tapNode` 优先用同一窗口内的可点击节点，也允许尺寸受限且完整包住原控件的祖先。已尝试语义动作时只观察结果。坐标回退要求当代窗口和控件位置仍有效。
8. **Windows / Git Bash 开发环境坑**：
   - Git Bash 调用 `adb` 必须 `export MSYS_NO_PATHCONV=1`，防止 `/data/local/tmp/...` 被改写成 Windows 路径；
   - [breeno2chatgpt.sh](../breeno2chatgpt.sh) 必须保持纯 **LF** 换行（`.gitattributes` 已约束），否则 Android `mksh` 报语法错误。

---

## 5. 真·息屏（`mWakefulness=Dozing`）性能演进账本

| 里程碑 Commit | 改动要点 | 真·息屏端到端耗时 | 关键分段 |
|---|---|---:|---|
| `0d4f150`（优化前基线） | Shell 守护每次冷启 `app_process64` + 多次 `fork`/`dumpsys` + `720×1600@320` + 副屏桌面动画 | **8.30s** | 冷启+Shell ~3.0s / 建屏渲染 ~3.6s / WebRTC ~1.7s |
| `f7defce`（阶段 1） | 常驻休眠 Java 热引擎 + 全 Binder 直连 + `PerfBoost` + Doze 白名单 + 1/2 同 dp (`620×1386@280`) | **3.37s** | `open=58ms start=153ms fresh=3357ms active=3372ms` |
| `f7defce`（阶段 2） | 去掉 `FLAG_SHOULD_SHOW_SYSTEM_DECORATIONS` + 加 `FLAG_ACTIVITY_NO_ANIMATION` + 修 `getServices(2000)` | **1.94s ~ 2.22s**（测试） / 4.17s（真实喊话撞 510ms 小布锁死） | 转场动画 475ms → 9ms |
| `f06790e`（当前主线） | 异步并行杀小布（消灭 510ms 锁死）+ 3/8 同 dp (`464×1040@210`) + 事件驱动 UIA + 精准 180ms 稳定窗 + `WakeupService` 提前抢跑 + 全边界计时 | **1.99s ~ 2.36s**（含触发至释放全部临时资源的完整边界） | `open=27ms start=81ms uia=112ms home=840ms tap=1027ms fresh=1996ms active=2048ms` |

> 当前剩余 ~2.0 秒中，约 **0.85s** 为 ChatGPT 自身 `MainActivity` 首页渲染、**0.18s** 为防串旧对话安全稳定窗、**0.95s** 为点下语音到 WebRTC 建连录音；本项目的调度与建屏本身已压至 **< 0.1s**。

当前代码中的 `TIMING active` 记录当代语音 UI、档位与匹配前台服务均已确认的时刻。`FRESH_DIAG frame1` 为副屏首次成功 acquire 的图像，`tVoiceSvc` 为首次读到匹配的前台服务。实际录音和 WebRTC 建连时刻需要独立的真机证据。

---

## 6. 免 Root 重启自动恢复机制（0 点击 + 1 键双通道）

- **系统侧持久化**：
  - 脚本与配置存放于 `/data/local/tmp/breeno2chatgpt.{sh,conf}` 与 `/data/local/tmp/vdisplay.dex`，重启保留；
  - 三个关键包加入 Doze 白名单：`com.openai.chatgpt`、`moe.shizuku.privileged.api`、`org.autojs.autojs6`（命令：`dumpsys deviceidle whitelist +<pkg>`）。
- **免 Root 0 点击自动恢复链条**：
  1. **Shizuku-Next (`14.0.42-next`)** 拥有 `WRITE_SECURE_SETTINGS` 权限，在 Shizuku 设置开启「开机自动启动」后，重启连上 Wi-Fi 即可自动打开无线调试并启动 `shizuku_server`；同时支持公开广播 `moe.shizuku.privileged.api.START`（`ManualStartReceiver`）后台唤起；
  2. **AutoJs6 (`6.8.0`)** 为 [ChatGPT语音唤醒一键恢复.js](../controller/ChatGPT语音唤醒一键恢复.js) 配置「定时任务 → 特定事件触发 → 开机启动（`BOOT_COMPLETED`）」；开机后自动广播唤起 Shizuku-Next、最多等待 120s、幂等执行 `breeno2chatgpt.sh start` 后立刻退出（0 常驻耗电）；
  3. **手动兜底**：桌面点击「一键恢复」图标，或在主控制面板 Shizuku 未连接时点击 **「唤醒 Shizuku 并启动」**，自动唤起 Shizuku-Next 并启动热引擎（15s 超时自动跳至 Shizuku 页面）。

---

## 7. 后续接手开发、测试与排错标准流程

### 7.1 本地编译与全量离线测试

```bash
# 1. 重编 vdisplay.dex（需 JDK 11+ 与 R8/D8 JAR，无需 android.jar）
R8_JAR=/path/to/r8.jar sh vdisplay/build.sh

# 2. 运行纯 JDK 离线单元测试
out=$(mktemp -d)
javac --release 11 -encoding UTF-8 -d "$out" vdisplay/VDisplayHelper.java vdisplay/VDisplayHelperTest.java
java -cp "$out" VDisplayHelperTest
rm -rf "$out"

# 3. 校验 Shell 换行/语法、离线 Shell 回归与 JS 语法
grep -q $'\r' breeno2chatgpt.sh && { echo "CRLF detected"; exit 1; } || echo "LF OK"
sh -n breeno2chatgpt.sh
bash -n scripts/install.sh
sh tests/test-xhigh.sh
node --check "controller/ChatGPT语音唤醒一键恢复.js"
```

### 7.2 部署与真机 Android 16 原生 `mksh` 回归

```bash
export MSYS_NO_PATHCONV=1   # Windows Git Bash 必设
ADB_BIN=/path/to/adb bash scripts/install.sh

# 在真机原生 mksh 上复跑全套 Shell 测试并清理临时目录
adb shell 'rm -rf /data/local/tmp/_b2c_reg && mkdir -p /data/local/tmp/_b2c_reg/tests /data/local/tmp/_b2c_reg/scripts'
adb push breeno2chatgpt.sh /data/local/tmp/_b2c_reg/breeno2chatgpt.sh
adb push tests/test-xhigh.sh /data/local/tmp/_b2c_reg/tests/test-xhigh.sh
adb push scripts/install-remote.sh /data/local/tmp/_b2c_reg/scripts/install-remote.sh
adb shell 'sh /data/local/tmp/_b2c_reg/tests/test-xhigh.sh; rc=$?; rm -rf /data/local/tmp/_b2c_reg; exit $rc'
```

### 7.3 真机诊断与零残留检查常用命令

```bash
# 查看守护状态、四场景路由与最近 TIMING 打点
adb shell 'sh /data/local/tmp/breeno2chatgpt.sh status'
adb shell 'tail -n 30 /data/local/tmp/breeno2chatgpt.state/daemon.log'

# 控制口连通性测试
adb shell 'CLASSPATH=/data/local/tmp/vdisplay.dex app_process64 /system/bin VDisplayHelper ctrl PING'

# 核查待机零资源残留（0 虚拟屏、0 语音服务、0 活跃 WakeLock）
adb shell 'dumpsys display | grep -i Breeno2ChatGPT || echo NO_VDISPLAY_OK'
adb shell 'dumpsys activity services com.openai.chatgpt | grep -i VoiceModeForegroundService || echo NO_VOICE_SVC_OK'
adb shell 'dumpsys power | grep -E "Wake Locks:" -A 8 | grep -i breeno2chatgpt || echo NO_ACTIVE_WAKELOCK_OK'
```

### 7.4 未来系统 / App 升级后的快速自检表

| 若发生以下变化 | 优先检查与调整位置 |
|---|---|
| ChatGPT 改版导致按钮文案或滑块变化 | [VDisplayHelper.java](../vdisplay/VDisplayHelper.java) 中的 `walkNode()`（匹配「开始语音对话」「调整强度」「调整智能级别」「新聊天」「关闭」「结束」等中英文文案）与 `parseLevel()` / `isSliderLabelText()` |
| Android 升级导致 `VoiceInteractionSession` 失效 | `VOICE_SESSION_TX_CODE`（当前 Android 16 为 `3`，对应 `showSessionFromSession`）与 `getIVoiceInteractionManagerService()` 反射方法名 |
| ColorOS 升级导致语音唤醒无拦截反应 | 抓只读日志 `logcat -b system -b main -v uid \| grep -iE 'speechassist\|ovoicemanager\|PowerKey\|WakeupService'`，核对 `LogMatcher.match()` 与 `breeno2chatgpt.sh` 的 `match_log_event()` |
| ChatGPT 未来官方新增深链思考强度参数 | 复核新版 APK `ChatGptDeeplinkActivity` 路由分支；若原生支持 `xhigh` 参数即可大幅简化 `enterFreshChatVoice` 与滑块逻辑 |
