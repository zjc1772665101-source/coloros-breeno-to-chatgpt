#!/system/bin/sh
# ==============================================================================
# breeno2chatgpt.sh — ColorOS 免 Root 双入口独立路由（语音唤醒 / 电源键 -> ChatGPT / Gemini）
# 实机验证：OnePlus Ace 2 (PHK110) / ColorOS 16.0.0 / Android 16 (SDK 36)
# 运行身份：ADB / Shizuku (shell uid 2000)，免 Root、零联网、100% 源码透明
# ==============================================================================

# ---------- 可按需修改的默认配置项 ----------
# 每个触发入口均可独立设置为以下 4 种目标之一：
#   chatgpt_session -> ChatGPT 原生锁屏浮层（息屏免解锁直接开麦，失败自动回退 /voice）
#   gemini_session  -> Gemini 原生锁屏浮层（息屏免解锁直接开麦，自动热切默认助理）
#   chatgpt_voice   -> ChatGPT 全屏语音通话（/voice 深度链接）
#   off             -> 不拦截，保留原厂小布助手

# 1. 语音唤醒（喊“你好小布 / 小布小布”）的默认目标
VOICE_TARGET="chatgpt_session"

# 2. 长按电源键 0.5 秒的默认目标（不影响电源键+音量上关机）
POWER_TARGET="gemini_session"

# 掐断小布后等待麦克风释放的时间（秒）。若偶发未收音，可调至 0.35 ~ 0.45
HANDOFF_DELAY="0.25"

# 触发防抖时间（秒），防止同一次唤醒连续命中多条日志而重复拉起
DEBOUNCE_SEC=3

# Android IVoiceInteractionManagerService.showSessionFromSession 的 Binder 事务号
# AOSP Android 14/15/16 默认均为 3
VOICE_SESSION_TX_CODE=3
# ----------------------------------------

SCRIPT_PATH="/data/local/tmp/breeno2chatgpt.sh"
PID_FILE="/data/local/tmp/breeno2chatgpt.pid"
LOG_FILE="/data/local/tmp/breeno2chatgpt.log"
CONF_FILE="/data/local/tmp/breeno2chatgpt.conf"

load_conf() {
    if [ -f "$CONF_FILE" ]; then
        . "$CONF_FILE"
        # 兼容旧版配置字段平滑迁移
        if [ -z "${VOICE_TARGET:-}" ] && [ -n "${LAUNCH_MODE:-}" ]; then
            VOICE_TARGET="$LAUNCH_MODE"
        fi
        if [ -z "${POWER_TARGET:-}" ]; then
            if [ "${INTERCEPT_POWER_LONG_PRESS:-1}" = "0" ]; then
                POWER_TARGET="off"
            else
                POWER_TARGET="${LAUNCH_MODE:-gemini_session}"
            fi
        fi
    fi
    # 兼容简写 gemini -> gemini_session
    [ "$VOICE_TARGET" = "gemini" ] && VOICE_TARGET="gemini_session"
    [ "$POWER_TARGET" = "gemini" ] && POWER_TARGET="gemini_session"
}

save_conf() {
    printf 'VOICE_TARGET="%s"\nPOWER_TARGET="%s"\nHANDOFF_DELAY="%s"\n' \
        "$VOICE_TARGET" "$POWER_TARGET" "$HANDOFF_DELAY" > "$CONF_FILE"
}

load_conf

log_msg() {
    ts="$(date '+%m-%d %H:%M:%S')"
    printf '[%s] %s\n' "$ts" "$1" >> "$LOG_FILE"
    lines="$(wc -l < "$LOG_FILE" 2>/dev/null || echo 0)"
    if [ "$lines" -gt 300 ] 2>/dev/null; then
        tail -n 150 "$LOG_FILE" > "${LOG_FILE}.tmp" && mv "${LOG_FILE}.tmp" "$LOG_FILE"
    fi
}

get_wakeup_uid() {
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
            log_msg "热切系统默认数字助理 -> $target_pkg"
            cmd role add-role-holder --user 0 android.app.role.ASSISTANT "$target_pkg" >/dev/null 2>&1
            sleep 0.45
            ;;
    esac
}

invoke_voice_session() {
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
    target="$1"
    case "$target" in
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
                log_msg "拉起 ChatGPT 全屏语音失败(rc=$rc): $out"
            fi
            ;;
        off|"")
            return 0
            ;;
        *)
            ensure_assistant_role "com.openai.chatgpt"
            invoke_voice_session >/dev/null 2>&1
            ;;
    esac
}

trigger_handoff() {
    reason="$1"
    target="$2"
    if [ -z "$target" ] || [ "$target" = "off" ]; then
        return 0
    fi
    log_msg "命中 [$reason] -> 停止小布并拉起 $target (delay=${HANDOFF_DELAY}s)"
    am force-stop com.heytap.speechassist >/dev/null 2>&1
    sleep "$HANDOFF_DELAY"
    launch_target "$target"
    log_msg "转发完成 ($target)"
}

run_daemon() {
    echo "$$" > "$PID_FILE"
    WAKEUP_UID="$(get_wakeup_uid)"
    log_msg "守护进程已启动 (PID=$$, UID=$(id -u), WAKEUP_UID=${WAKEUP_UID:-unknown}, VOICE=$VOICE_TARGET, POWER=$POWER_TARGET)"

    LAST_TRIGGER_EPOCH=0
    LAST_WAKE_MARKER=0

    cleanup() {
        log_msg "守护进程停止 (PID=$$)"
        rm -f "$PID_FILE"
        exit 0
    }
    trap cleanup INT TERM EXIT

    logcat -b system -b main -T 1 \
        -s ActivityTaskManager:D ActivityTaskManager:I ActivityManager:I PowerManagerService:I KEYLOG_SinglePowerKeyMonitor:V \
        2>/dev/null | while IFS= read -r line; do

        now="$(date +%s)"
        matched=""
        source_kind=""

        case "$line" in
            *"com.oplus.ovoicemanager.wakeup"*)
                LAST_WAKE_MARKER="$now"
                ;;
        esac

        case "$line" in
            *"Pkg=com.heytap.speechassist"*"LaunchedFromPackage=com.oplus.ovoicemanager.wakeup"*)
                matched="voice_atm_theme"
                source_kind="voice"
                ;;
            *"com.heytap.speechassist"*"from uid ${WAKEUP_UID} "*)
                if [ -n "$WAKEUP_UID" ]; then
                    matched="voice_atm_uid"
                    source_kind="voice"
                fi
                ;;
            *"ACTIVATE_SPEECH_ASSIST"*"com.heytap.speechassist/.core.SpeechService"*)
                diff_marker=$((now - LAST_WAKE_MARKER))
                if [ "$diff_marker" -ge 0 ] && [ "$diff_marker" -le 2 ]; then
                    matched="voice_speech_service"
                    source_kind="voice"
                else
                    case "$line" in
                        *"callingPackage: android"*)
                            matched="power_speech_service"
                            source_kind="power"
                            ;;
                    esac
                fi
                ;;
            *"PowerKey:onLongPress"*|*"Detect long press KEYCODE_POWER"*)
                matched="power_long_press"
                source_kind="power"
                ;;
        esac

        if [ -n "$matched" ]; then
            load_conf
            chosen_target="off"
            if [ "$source_kind" = "voice" ]; then
                chosen_target="$VOICE_TARGET"
            elif [ "$source_kind" = "power" ]; then
                chosen_target="$POWER_TARGET"
            fi

            if [ "$chosen_target" != "off" ] && [ -n "$chosen_target" ]; then
                diff_trig=$((now - LAST_TRIGGER_EPOCH))
                if [ "$diff_trig" -ge "$DEBOUNCE_SEC" ] || [ "$diff_trig" -lt 0 ]; then
                    LAST_TRIGGER_EPOCH="$now"
                    trigger_handoff "$matched" "$chosen_target"
                fi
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
        echo "STARTED (pid=$(cat "$PID_FILE"), voice=$VOICE_TARGET, power=$POWER_TARGET)"
    else
        echo "START_FAILED"
        tail -n 10 "$LOG_FILE" 2>/dev/null
        return 1
    fi
}

show_status() {
    if is_running; then
        echo "STATUS=RUNNING pid=$(cat "$PID_FILE") voice=$VOICE_TARGET power=$POWER_TARGET delay=${HANDOFF_DELAY}s"
    else
        echo "STATUS=STOPPED voice=$VOICE_TARGET power=$POWER_TARGET delay=${HANDOFF_DELAY}s"
    fi
    echo "WAKEUP_UID=$(get_wakeup_uid)"
    echo "--- RECENT LOG ---"
    tail -n 12 "$LOG_FILE" 2>/dev/null || echo "(no logs yet)"
}

case "${1:-status}" in
    _daemon) run_daemon ;;
    start)   start_daemon ;;
    stop)    stop_daemon ;;
    restart) start_daemon ;;
    status)  show_status ;;
    test)
        test_target="${2:-$VOICE_TARGET}"
        [ "$test_target" = "voice" ] && test_target="$VOICE_TARGET"
        [ "$test_target" = "power" ] && test_target="$POWER_TARGET"
        log_msg "手动测试触发 (target=$test_target)"
        trigger_handoff "manual_test" "$test_target"
        echo "TEST_DONE (target=$test_target)"
        ;;
    set-voice)
        VOICE_TARGET="${2:-chatgpt_session}"
        [ "$VOICE_TARGET" = "gemini" ] && VOICE_TARGET="gemini_session"
        save_conf
        case "$VOICE_TARGET" in
            chatgpt_session) ensure_assistant_role "com.openai.chatgpt" ;;
            gemini_session)  ensure_assistant_role "com.google.android.googlequicksearchbox" ;;
        esac
        echo "CONFIG_SAVED: voice=$VOICE_TARGET power=$POWER_TARGET delay=$HANDOFF_DELAY"
        ;;
    set-power-target)
        POWER_TARGET="${2:-gemini_session}"
        [ "$POWER_TARGET" = "gemini" ] && POWER_TARGET="gemini_session"
        save_conf
        echo "CONFIG_SAVED: voice=$VOICE_TARGET power=$POWER_TARGET delay=$HANDOFF_DELAY"
        ;;
    set-delay)
        HANDOFF_DELAY="${2:-0.25}"
        save_conf
        echo "CONFIG_SAVED: voice=$VOICE_TARGET power=$POWER_TARGET delay=$HANDOFF_DELAY"
        ;;
    # 保留旧命令兼容
    set-mode)
        VOICE_TARGET="${2:-chatgpt_session}"
        [ "$VOICE_TARGET" = "gemini" ] && VOICE_TARGET="gemini_session"
        [ -n "${3:-}" ] && HANDOFF_DELAY="$3"
        save_conf
        echo "CONFIG_SAVED: voice=$VOICE_TARGET power=$POWER_TARGET delay=$HANDOFF_DELAY"
        ;;
    set-power)
        if [ "${2:-1}" = "0" ]; then
            POWER_TARGET="off"
        else
            [ "$POWER_TARGET" = "off" ] && POWER_TARGET="$VOICE_TARGET"
        fi
        save_conf
        echo "CONFIG_SAVED: voice=$VOICE_TARGET power=$POWER_TARGET delay=$HANDOFF_DELAY"
        ;;
    *)
        echo "用法: sh $SCRIPT_PATH {start|stop|restart|status|test [voice|power|target]|set-voice <target>|set-power-target <target>|set-delay <sec>}"
        ;;
esac
