#!/system/bin/sh
# ==============================================================================
# breeno2chatgpt.sh — ColorOS 免 Root 语音唤醒 & 电源键 -> ChatGPT 语音转发守护
# 实机验证：OnePlus Ace 2 (PHK110) / ColorOS 16.0.0 / Android 16 (SDK 36)
# 运行身份：ADB / Shizuku (shell uid 2000)，免 Root、零联网、100% 源码透明
# ==============================================================================

# ---------- 可按需修改的配置项 ----------
# 拉起模式：
#   chatgpt_session -> ChatGPT 原生锁屏 VoiceInteractionSession 浮层（自动同步默认助理，失败回退 /voice）
#   gemini_session  -> Gemini 原生锁屏 VoiceInteractionSession 浮层（自动同步默认助理，支持息屏开麦）
#   chatgpt_voice   -> 直接通过官方 /voice 深度链接打开 ChatGPT 全屏语音通话
LAUNCH_MODE="chatgpt_session"

# 掐断小布后等待麦克风释放的时间（秒）。如果偶发 ChatGPT 未录到声音，可调至 0.35 ~ 0.45
HANDOFF_DELAY="0.25"

# 触发防抖时间（秒），防止同一次唤醒连续命中多条日志而重复拉起
DEBOUNCE_SEC=3

# 是否同时接管“长按电源键 0.5 秒”转发到 ChatGPT（1=开启，0=关闭；不影响电源键+音量上关机）
INTERCEPT_POWER_LONG_PRESS=1

# Android IVoiceInteractionManagerService.showSessionFromSession 的 Binder 事务号
# AOSP Android 14/15/16 默认均为 3；如其他固件偏移不同，可按 README 排错章节查验后修改
VOICE_SESSION_TX_CODE=3
# ----------------------------------------

SCRIPT_PATH="/data/local/tmp/breeno2chatgpt.sh"
PID_FILE="/data/local/tmp/breeno2chatgpt.pid"
LOG_FILE="/data/local/tmp/breeno2chatgpt.log"
CONF_FILE="/data/local/tmp/breeno2chatgpt.conf"

# 允许外部配置文件覆盖顶部默认配置（方便手机端控制器热切换，无需修改主脚本）
[ -f "$CONF_FILE" ] && . "$CONF_FILE"

log_msg() {
    ts="$(date '+%m-%d %H:%M:%S')"
    printf '[%s] %s\n' "$ts" "$1" >> "$LOG_FILE"
    # 日志超过 300 行时自动截断保留最近 150 行，避免占用存储
    lines="$(wc -l < "$LOG_FILE" 2>/dev/null || echo 0)"
    if [ "$lines" -gt 300 ] 2>/dev/null; then
        tail -n 150 "$LOG_FILE" > "${LOG_FILE}.tmp" && mv "${LOG_FILE}.tmp" "$LOG_FILE"
    fi
}

get_wakeup_uid() {
    # 动态查询 ColorOS 硬件语音唤醒包 com.oplus.ovoicemanager.wakeup 的 UID
    uid="$(cmd package list packages -U com.oplus.ovoicemanager.wakeup 2>/dev/null \
        | grep -m1 'com.oplus.ovoicemanager.wakeup ' \
        | sed 's/.*uid:\([0-9][0-9]*\).*/\1/')"
    echo "$uid"
}

is_running() {
    [ -f "$PID_FILE" ] || return 1
    pid="$(cat "$PID_FILE" 2>/dev/null)"
    [ -n "$pid" ] || return 1
    kill -0 "$pid" 2>/dev/null
}

ensure_assistant_role() {
    target_pkg="$1"
    cur_role="$(cmd role get-role-holders android.app.role.ASSISTANT 2>/dev/null)"
    case "$cur_role" in
        *"$target_pkg"*)
            return 0
            ;;
        *)
            log_msg "同步系统默认数字助理 -> $target_pkg"
            cmd role add-role-holder --user 0 android.app.role.ASSISTANT "$target_pkg" >/dev/null 2>&1
            sleep 0.4
            ;;
    esac
}

invoke_voice_session() {
    # 调用 IVoiceInteractionManagerService.showSessionFromSession(
    #   IBinder token=null, Bundle args=null, int flags=7, String attributionTag=null
    # )
    # 注意：String 为 null 在 service call 中必须使用 i32 -1（而非 null）
    out="$(service call voiceinteraction "$VOICE_SESSION_TX_CODE" null i32 0 i32 7 i32 -1 2>&1)"
    case "$out" in
        *"00000000 00000001"*)
            return 0
            ;;
        *)
            log_msg "原生 VoiceSession 触发未返回 true: $out"
            return 1
            ;;
    esac
}

launch_target() {
    case "$LAUNCH_MODE" in
        chatgpt_session)
            ensure_assistant_role "com.openai.chatgpt"
            if ! invoke_voice_session; then
                log_msg "自动回退到 ChatGPT /voice 深度链接"
                am start -a android.intent.action.VIEW -d "https://chatgpt.com/voice" com.openai.chatgpt >/dev/null 2>&1
            fi
            ;;
        gemini_session|gemini)
            ensure_assistant_role "com.google.android.googlequicksearchbox"
            if ! invoke_voice_session; then
                log_msg "自动回退到 Gemini 主入口"
                am start -n com.google.android.apps.bard/.shellapp.BardEntryPointActivity >/dev/null 2>&1
            fi
            ;;
        chatgpt_voice)
            out="$(am start -a android.intent.action.VIEW -d "https://chatgpt.com/voice" com.openai.chatgpt 2>&1)"
            rc=$?
            if [ "$rc" -ne 0 ]; then
                log_msg "拉起 ChatGPT 语音失败(rc=$rc): $out"
            fi
            ;;
        *)
            ensure_assistant_role "com.openai.chatgpt"
            invoke_voice_session >/dev/null 2>&1
            ;;
    esac
}

trigger_handoff() {
    reason="$1"
    log_msg "命中唤醒 [$reason] -> 停止小布并转发 (mode=$LAUNCH_MODE, delay=${HANDOFF_DELAY}s)"
    # 1. 立即强制停止小布助手，第一时间释放麦克风与关闭小布浮窗
    am force-stop com.heytap.speechassist >/dev/null 2>&1
    # 2. 等待音频焦点与麦克风彻底释放
    sleep "$HANDOFF_DELAY"
    # 3. 拉起目标 AI 语音
    launch_target
    log_msg "转发完成"
}

run_daemon() {
    echo "$$" > "$PID_FILE"
    WAKEUP_UID="$(get_wakeup_uid)"
    log_msg "守护进程已启动 (PID=$$, UID=$(id -u), WAKEUP_UID=${WAKEUP_UID:-unknown}, MODE=$LAUNCH_MODE, POWER=$INTERCEPT_POWER_LONG_PRESS)"

    LAST_TRIGGER_EPOCH=0
    LAST_WAKE_MARKER=0

    cleanup() {
        log_msg "守护进程停止 (PID=$$)"
        rm -f "$PID_FILE"
        exit 0
    }
    trap cleanup INT TERM EXIT

    # 仅过滤 5 个精准 tag，空闲 CPU 几乎为 0%；-T 1 跳过历史旧日志
    logcat -b system -b main -T 1 \
        -s ActivityTaskManager:D ActivityTaskManager:I ActivityManager:I PowerManagerService:I KEYLOG_SinglePowerKeyMonitor:V \
        2>/dev/null | while IFS= read -r line; do

        now="$(date +%s)"
        matched=""

        # 规则 0：记录硬件语音唤醒包活跃时间戳（供兜底路径判定）
        case "$line" in
            *"com.oplus.ovoicemanager.wakeup"*)
                LAST_WAKE_MARKER="$now"
                ;;
        esac

        # 规则 1（最快主路径，息屏/锁屏约 55ms 内命中）：
        # ActivityTaskManager 启动小布且来源为硬件语音唤醒服务（不误伤桌面手动打开小布）
        case "$line" in
            *"Pkg=com.heytap.speechassist"*"LaunchedFromPackage=com.oplus.ovoicemanager.wakeup"*)
                matched="voice_atm_theme"
                ;;
            *"com.heytap.speechassist"*"from uid ${WAKEUP_UID} "*)
                if [ -n "$WAKEUP_UID" ]; then
                    matched="voice_atm_uid"
                fi
                ;;
            # 规则 2（亮屏兜底语音路径 + 系统电源键路径）
            *"ACTIVATE_SPEECH_ASSIST"*"com.heytap.speechassist/.core.SpeechService"*)
                [ -f "$CONF_FILE" ] && . "$CONF_FILE"
                diff_marker=$((now - LAST_WAKE_MARKER))
                if [ "$diff_marker" -ge 0 ] && [ "$diff_marker" -le 2 ]; then
                    matched="voice_speech_service"
                elif [ "$INTERCEPT_POWER_LONG_PRESS" = "1" ]; then
                    case "$line" in
                        *"callingPackage: android"*)
                            matched="power_speech_service"
                            ;;
                    esac
                fi
                ;;
            # 规则 3（长按电源键 0.5 秒最快路径）
            *"PowerKey:onLongPress"*|*"Detect long press KEYCODE_POWER"*)
                [ -f "$CONF_FILE" ] && . "$CONF_FILE"
                if [ "$INTERCEPT_POWER_LONG_PRESS" = "1" ]; then
                    matched="power_long_press"
                fi
                ;;
        esac

        if [ -n "$matched" ]; then
            diff_trig=$((now - LAST_TRIGGER_EPOCH))
            if [ "$diff_trig" -ge "$DEBOUNCE_SEC" ] || [ "$diff_trig" -lt 0 ]; then
                LAST_TRIGGER_EPOCH="$now"
                [ -f "$CONF_FILE" ] && . "$CONF_FILE"
                trigger_handoff "$matched"
            fi
        fi
    done
}

stop_daemon() {
    if is_running; then
        pid="$(cat "$PID_FILE")"
        pkill -P "$pid" 2>/dev/null || true
        kill "$pid" 2>/dev/null || true
        sleep 0.2
        rm -f "$PID_FILE"
        echo "STOPPED (pid=$pid)"
    else
        rm -f "$PID_FILE"
        echo "NOT_RUNNING"
    fi
}

start_daemon() {
    stop_daemon >/dev/null 2>&1
    nohup sh "$SCRIPT_PATH" _daemon </dev/null >/dev/null 2>&1 &
    sleep 0.4
    if is_running; then
        echo "STARTED (pid=$(cat "$PID_FILE"), mode=$LAUNCH_MODE)"
    else
        echo "START_FAILED"
        tail -n 10 "$LOG_FILE" 2>/dev/null
        return 1
    fi
}

show_status() {
    if is_running; then
        echo "STATUS=RUNNING pid=$(cat "$PID_FILE") mode=$LAUNCH_MODE delay=${HANDOFF_DELAY}s power=$INTERCEPT_POWER_LONG_PRESS"
    else
        echo "STATUS=STOPPED mode=$LAUNCH_MODE delay=${HANDOFF_DELAY}s power=$INTERCEPT_POWER_LONG_PRESS"
    fi
    echo "WAKEUP_UID=$(get_wakeup_uid)"
    echo "--- RECENT LOG ---"
    tail -n 12 "$LOG_FILE" 2>/dev/null || echo "(no logs yet)"
}

save_conf() {
    printf 'LAUNCH_MODE="%s"\nHANDOFF_DELAY="%s"\nINTERCEPT_POWER_LONG_PRESS="%s"\n' \
        "$LAUNCH_MODE" "$HANDOFF_DELAY" "$INTERCEPT_POWER_LONG_PRESS" > "$CONF_FILE"
}

case "${1:-status}" in
    _daemon) run_daemon ;;
    start)   start_daemon ;;
    stop)    stop_daemon ;;
    restart) start_daemon ;;
    status)  show_status ;;
    test)
        log_msg "手动测试触发 (mode=$LAUNCH_MODE)"
        trigger_handoff "manual_test"
        echo "TEST_DONE (mode=$LAUNCH_MODE)"
        ;;
    set-mode)
        LAUNCH_MODE="${2:-chatgpt_session}"
        [ -n "$3" ] && HANDOFF_DELAY="$3"
        save_conf
        case "$LAUNCH_MODE" in
            chatgpt_session) ensure_assistant_role "com.openai.chatgpt" ;;
            gemini_session|gemini) ensure_assistant_role "com.google.android.googlequicksearchbox" ;;
        esac
        echo "CONFIG_SAVED: mode=$LAUNCH_MODE delay=$HANDOFF_DELAY power=$INTERCEPT_POWER_LONG_PRESS"
        ;;
    set-power)
        INTERCEPT_POWER_LONG_PRESS="${2:-1}"
        save_conf
        echo "CONFIG_SAVED: mode=$LAUNCH_MODE delay=$HANDOFF_DELAY power=$INTERCEPT_POWER_LONG_PRESS"
        ;;
    *)
        echo "用法: sh $SCRIPT_PATH {start|stop|restart|status|test|set-mode <mode> [delay]|set-power <0|1>}"
        ;;
esac
