#!/system/bin/sh
# ColorOS 16 / Android 16，供 ADB 或 Shizuku 的 shell uid 2000 运行。
umask 077
set -f

SCRIPT_PATH=/data/local/tmp/breeno2chatgpt.sh
PID_FILE=/data/local/tmp/breeno2chatgpt.pid
LOG_FILE=/data/local/tmp/breeno2chatgpt.log
CONF_FILE=/data/local/tmp/breeno2chatgpt.conf
VDISPLAY_DEX=/data/local/tmp/vdisplay.dex
STATE_DIR=/data/local/tmp/breeno2chatgpt.state
XHIGH_PID_FILE=$STATE_DIR/xhigh.pid
VDISPLAY_STATE_FILE=$STATE_DIR/vdisplay.state
VDISPLAY_STOP_FILE=$STATE_DIR/vdisplay.stop
DEBOUNCE_SEC=3
DEFAULT_DELAY=0.25
VOICE_SESSION_TX_CODE=3
VOICE_SESSION_FLAGS=4
CHATGPT_PKG=com.openai.chatgpt
SPEECH_ASSIST_PKG=com.heytap.speechassist
WAKEUP_PKG=com.oplus.ovoicemanager.wakeup
ASSISTANT_ROLE=android.app.role.ASSISTANT

normalize_target() {
    case "$1" in
        chatgpt_session|gemini_session|chatgpt_voice|chatgpt_vscreen|dot_call|off) printf '%s\n' "$1" ;;
        gemini) printf 'gemini_session\n' ;;
        *) printf '%s\n' "$2" ;;
    esac
}

valid_delay() {
    case "$1" in
        0.0[5-9]|0.[1-9]|0.[1-9][0-9]|1.[0-9]|1.[0-9][0-9]|2.0|2.00) return 0 ;;
        *) return 1 ;;
    esac
}

locked_target() {
    case "$1" in ''|chatgpt_voice) echo chatgpt_session ;; *) normalize_target "$1" chatgpt_session ;; esac
}

load_conf() {
    VOICE_TARGET= POWER_TARGET= LAUNCH_MODE= INTERCEPT_POWER_LONG_PRESS=1
    VOICE_UNLOCKED_TARGET= VOICE_LOCKED_TARGET= POWER_UNLOCKED_TARGET= POWER_LOCKED_TARGET=
    HANDOFF_DELAY=$DEFAULT_DELAY VOICE_XHIGH_MODE=app_xhigh
    if [ -f "$CONF_FILE" ]; then
        while IFS='=' read -r key val || [ -n "$key" ]; do
            case "$val" in
                \"*\") val=${val#\"}; val=${val%\"} ;;
                \'*\') val=${val#\'}; val=${val%\'} ;;
            esac
            case "$key" in
                VOICE_TARGET) VOICE_TARGET=$val ;;
                POWER_TARGET) POWER_TARGET=$val ;;
                LAUNCH_MODE) LAUNCH_MODE=$val ;;
                INTERCEPT_POWER_LONG_PRESS) INTERCEPT_POWER_LONG_PRESS=$val ;;
                VOICE_UNLOCKED_TARGET) VOICE_UNLOCKED_TARGET=$val ;;
                VOICE_LOCKED_TARGET) VOICE_LOCKED_TARGET=$val ;;
                POWER_UNLOCKED_TARGET) POWER_UNLOCKED_TARGET=$val ;;
                POWER_LOCKED_TARGET) POWER_LOCKED_TARGET=$val ;;
                HANDOFF_DELAY) HANDOFF_DELAY=$val ;;
                VOICE_XHIGH_MODE) VOICE_XHIGH_MODE=$val ;;
            esac
        done < "$CONF_FILE"
    fi
    VOICE_TARGET=${VOICE_TARGET:-$LAUNCH_MODE}
    if [ -z "$POWER_TARGET" ]; then
        case "$INTERCEPT_POWER_LONG_PRESS" in 0) POWER_TARGET=off ;; *) POWER_TARGET=$LAUNCH_MODE ;; esac
    fi
    VOICE_UNLOCKED_TARGET=$(normalize_target "${VOICE_UNLOCKED_TARGET:-$VOICE_TARGET}" chatgpt_voice)
    POWER_UNLOCKED_TARGET=$(normalize_target "${POWER_UNLOCKED_TARGET:-$POWER_TARGET}" chatgpt_voice)
    VOICE_LOCKED_TARGET=$(normalize_target "${VOICE_LOCKED_TARGET:-$(locked_target "$VOICE_TARGET")}" chatgpt_session)
    POWER_LOCKED_TARGET=$(normalize_target "${POWER_LOCKED_TARGET:-$(locked_target "$POWER_TARGET")}" chatgpt_session)
    valid_delay "$HANDOFF_DELAY" || HANDOFF_DELAY=$DEFAULT_DELAY
    case "$VOICE_XHIGH_MODE" in app_xhigh|voice_xhigh|off) ;; *) VOICE_XHIGH_MODE=app_xhigh ;; esac
}

atomic_write() {
    printf '%s\n' "$2" > "$1.tmp.$$" && mv -f "$1.tmp.$$" "$1"
}

save_conf() {
    atomic_write "$CONF_FILE" "VOICE_TARGET=\"$VOICE_UNLOCKED_TARGET\"
POWER_TARGET=\"$POWER_UNLOCKED_TARGET\"
VOICE_UNLOCKED_TARGET=\"$VOICE_UNLOCKED_TARGET\"
VOICE_LOCKED_TARGET=\"$VOICE_LOCKED_TARGET\"
POWER_UNLOCKED_TARGET=\"$POWER_UNLOCKED_TARGET\"
POWER_LOCKED_TARGET=\"$POWER_LOCKED_TARGET\"
HANDOFF_DELAY=\"$HANDOFF_DELAY\"
VOICE_XHIGH_MODE=\"$VOICE_XHIGH_MODE\""
}

log_msg() {
    (
        flock -x 7 || exit 1
        printf '[%s] %s\n' "$(date '+%m-%d %H:%M:%S')" "$1" >> "$LOG_FILE"
        if [ "$(wc -l < "$LOG_FILE")" -gt 300 ]; then
            tail -n 150 "$LOG_FILE" > "${LOG_FILE}.tmp.$$" && mv -f "${LOG_FILE}.tmp.$$" "$LOG_FILE"
        fi
    ) 7>>"$STATE_DIR/log.lock"
}

get_wakeup_uid() {
    timeout -k 0.1 1.5 cmd package list packages -U "$WAKEUP_PKG" 2>/dev/null |
        awk '$1 == "package:com.oplus.ovoicemanager.wakeup" && $2 ~ /^uid:[0-9]+$/ { sub(/^uid:/,"",$2); print $2; exit }'
}

process_args() {
    case "$1" in ''|0*|*[!0-9]*) return 1 ;; esac
    kill -0 "$1" 2>/dev/null || return 1
    args=$(COLUMNS=4096 ps -w -o args -p "$1" 2>/dev/null) ||
        args=$(COLUMNS=4096 ps -o args -p "$1" 2>/dev/null) || return 1
    printf '%s\n' "$args" | awk 'NR == 2 { print $0 " "; found = 1 } END { exit !found }'
}

is_script_process() {
    case "$(process_args "$1")" in
        "sh $SCRIPT_PATH $2 "*|"/system/bin/sh $SCRIPT_PATH $2 "*) return 0 ;;
        *) return 1 ;;
    esac
}

is_helper_process() {
    case "$(process_args "$1")" in
        app_process64" /system/bin VDisplayHelper $2 "*|/system/bin/app_process64" /system/bin VDisplayHelper $2 "*) return 0 ;;
        *) return 1 ;;
    esac
}

is_daemon_process() {
    is_script_process "$1" _daemon || is_helper_process "$1" daemon
}

remove_owned_pid() {
    if [ "$(cat "$1" 2>/dev/null)" = "$2" ]; then rm -f "$1"; fi
}

is_running() {
    daemon_pid=$(cat "$PID_FILE" 2>/dev/null)
    is_daemon_process "$daemon_pid"
}

stop_process() {
    check_process=$1 stop_pid=$2 stop_kind=$3 stop_ticks=$4
    "$check_process" "$stop_pid" "$stop_kind" || return 0
    [ "${5:-}" = term_sent ] || kill "$stop_pid" 2>/dev/null || :
    while [ "$stop_ticks" -gt 0 ] && "$check_process" "$stop_pid" "$stop_kind"; do
        sleep 0.1
        stop_ticks=$((stop_ticks - 1))
    done
    if "$check_process" "$stop_pid" "$stop_kind"; then
        kill -KILL "$stop_pid" 2>/dev/null || :
        sleep 0.1
    fi
    ! "$check_process" "$stop_pid" "$stop_kind"
}

ensure_assistant_role() {
    role_pkg=$1
    timeout -k 0.1 1.5 cmd role get-role-holders "$ASSISTANT_ROLE" 2>/dev/null | grep -Fxq -- "$role_pkg" && return 0
    log_msg "热切系统默认数字助理 -> $role_pkg"
    timeout -k 0.1 1.5 cmd role add-role-holder --user 0 "$ASSISTANT_ROLE" "$role_pkg" >/dev/null 2>&1 || return 1
    timeout -k 0.1 1.5 sh "$SCRIPT_PATH" _await-role "$role_pkg" && return 0
    log_msg "未确认默认数字助理：$role_pkg"
    return 1
}

wait_for_assistant_role() {
    while ! cmd role get-role-holders "$ASSISTANT_ROLE" 2>/dev/null | grep -Fxq -- "$1"; do
        sleep 0.15
    done
}

resolve_voice_interaction_component() {
    role_pkg=$1
    svc_comp=$(timeout -k 0.1 1.5 pm query-services -a android.service.voice.VoiceInteractionService "$role_pkg" 2>/dev/null | awk -v pkg="$role_pkg" '
        function emit() {
            if (in_svc && svc_pkg == pkg && svc_name != "" && enabled && has_perm) {
                print pkg "/" svc_name
                found = 1
                exit 0
            }
        }
        /^[[:space:]]*Service #/ { emit(); in_svc = 0; svc_name = ""; svc_pkg = ""; enabled = 1; has_perm = 0; next }
        /^[[:space:]]*ApplicationInfo:/ { emit(); in_svc = 0; next }
        /^[[:space:]]*ServiceInfo:/ { in_svc = 1; svc_name = ""; svc_pkg = ""; enabled = 1; has_perm = 0; next }
        in_svc && /^[[:space:]]*name=/ { sub(/^[[:space:]]*name=/, ""); sub(/\r$/, ""); svc_name = $0; next }
        in_svc && /^[[:space:]]*packageName=/ { sub(/^[[:space:]]*packageName=/, ""); sub(/\r$/, ""); svc_pkg = $0; next }
        in_svc && /enabled=false/ { enabled = 0; next }
        in_svc && /^[[:space:]]*permission=android\.permission\.BIND_VOICE_INTERACTION/ { has_perm = 1; next }
        END { if (!found) emit() }
    ')
    if [ -n "$svc_comp" ]; then
        printf '%s\n' "$svc_comp"
        return 0
    fi
    case "$role_pkg" in
        com.google.android.googlequicksearchbox) printf 'com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService\n' ;;
        "$CHATGPT_PKG") printf '%s/com.openai.feature.assistant.impl.AssistantVoiceInteractionService\n' "$CHATGPT_PKG" ;;
        *) return 1 ;;
    esac
}

call_voice_session_once() {
    VOICE_SESSION_LAST_OUT=$(timeout -k 0.5 5 service call voiceinteraction "$VOICE_SESSION_TX_CODE" null i32 0 i32 "$VOICE_SESSION_FLAGS" i32 -1 2>&1) || return 1
    case "$VOICE_SESSION_LAST_OUT" in
        *"00000000 00000001"*) return 0 ;;
        *) return 1 ;;
    esac
}

repair_voice_interaction_binding() {
    svc_comp=$(resolve_voice_interaction_component "$1") || return 1
    log_msg "检测到 VoiceInteractionService 未绑定，自动修复 -> $svc_comp"
    timeout -k 0.1 1.5 settings put secure assistant "$svc_comp" >/dev/null 2>&1 || :
    timeout -k 0.1 1.5 settings put secure voice_interaction_service "$svc_comp" >/dev/null 2>&1 || return 1
    return 0
}

invoke_voice_session() {
    ensure_assistant_role "$1" || return 1
    if call_voice_session_once; then return 0; fi
    if repair_voice_interaction_binding "$1"; then
        retry=0
        while [ "$retry" -lt 8 ]; do
            sleep 0.15
            if call_voice_session_once; then return 0; fi
            retry=$((retry + 1))
        done
    fi
    log_msg "原生 VoiceSession 未返回 true：${VOICE_SESSION_LAST_OUT:-}"
    return 1
}

launch_voice_link() {
    if out=$(timeout -k 0.5 5 am start -a android.intent.action.VIEW -d 'https://chatgpt.com/voice' "$CHATGPT_PKG" 2>&1); then
        case "$out" in *Error:*|*Exception*) ;; *) return 0 ;; esac
    fi
    log_msg "拉起 ChatGPT 全屏语音失败：$out"
    return 1
}

screen_is_unlocked() {
    timeout -k 0.1 2 dumpsys -t 1 power 2>/dev/null | awk '
        /^[[:space:]]*mWakefulness=Awake[[:space:]]*$/ { awake = 1 }
        /Display Power: state=(OFF|DOZE)/ { off = 1 }
        END { exit !(awake && !off) }' || return 1
    timeout -k 0.1 2 dumpsys -t 1 trust 2>/dev/null | awk '
        /\(current\)/ && /deviceLocked=(0|false)([,[:space:]]|$)/ { unlocked = 1 }
        END { exit !unlocked }' || return 1
    timeout -k 0.1 2 dumpsys -t 1 window policy 2>/dev/null | awk '
        /^[[:space:]]*KeyguardServiceDelegate:?[[:space:]]*$/ { indent = match($0, /[^[:space:]]/); keyguard = 1; next }
        keyguard && NF && match($0, /[^[:space:]]/) <= indent { keyguard = 0 }
        keyguard && /^[[:space:]]*showing=false[[:space:]]*$/ { hidden = 1 }
        /(^|[[:space:]])(mKeyguardShowing|mShowingLockscreen|mKeyguardOccluded|inputRestricted|mDreamingLockscreen)=true([[:space:]]|$)/ { blocked = 1 }
        keyguard && /^[[:space:]]*(showing=true|screenState=SCREEN_STATE_OFF)[[:space:]]*$/ { blocked = 1 }
        END { exit !(hidden && !blocked) }'
}

resolve_route_target() {
    ROUTE_SCREEN_STATE=any
    case "$1" in
        voice) u_target=$VOICE_UNLOCKED_TARGET l_target=$VOICE_LOCKED_TARGET ;;
        power) u_target=$POWER_UNLOCKED_TARGET l_target=$POWER_LOCKED_TARGET ;;
    esac
    if [ "$u_target" = "$l_target" ]; then RESOLVED_TARGET=$u_target
    elif screen_is_unlocked; then ROUTE_SCREEN_STATE=unlocked RESOLVED_TARGET=$u_target
    else ROUTE_SCREEN_STATE=locked RESOLVED_TARGET=$l_target
    fi
}

helper_available() {
    [ -s "$VDISPLAY_DEX" ] && command -v app_process64 >/dev/null 2>&1
}

daemon_dex_ready() {
    helper_available
}

daemon_ctrl() {
    daemon_dex_ready || return 2
    timeout -k 0.5 8 env CLASSPATH="$VDISPLAY_DEX" app_process64 /system/bin VDisplayHelper ctrl "$@" 2>/dev/null
}

stop_xhigh_worker() {
    worker_pid=$(cat "$XHIGH_PID_FILE" 2>/dev/null)
    stop_process is_script_process "$worker_pid" _xhigh 25 || return 1
    remove_owned_pid "$XHIGH_PID_FILE" "$worker_pid"
}

run_xhigh_worker() {
    # 先由启动者发布 PID，再允许工作进程触碰 UiAutomation。
    for attempt in 1 2 3 4 5; do
        [ "$(cat "$XHIGH_PID_FILE" 2>/dev/null)" = "$$" ] && break
        sleep 0.1
    done
    [ "$(cat "$XHIGH_PID_FILE" 2>/dev/null)" = "$$" ] || return 1
    worker_mode=$1 timeout_pid=
    trap 'remove_owned_pid "$XHIGH_PID_FILE" "$$"' EXIT
    trap 'trap "" INT TERM; stop_xhigh_timeout "$timeout_pid"; exit 1' INT TERM
    timeout -k 1.5 22 env CLASSPATH="$VDISPLAY_DEX" app_process64 /system/bin VDisplayHelper "$worker_mode" \
        > "$STATE_DIR/xhigh.log" 2>&1 8>&- 9>&- &
    timeout_pid=$!
    rc=0
    wait "$timeout_pid" || rc=$?
    timeout_pid=
    detail=$(grep -E 'EFFORT_|MAIN_|VOICE_LOCKED|SLIDER_|FRESH_|START_FAILED' "$STATE_DIR/xhigh.log" | tail -n 1)
    log_msg "ChatGPT 全屏辅助操作结束（$worker_mode, rc=$rc${detail:+, $detail}）"
    return "$rc"
}

read_vdisplay_state() {
    vstate= vpid= vdisplay= vstarted= vreason=
    [ -f "$VDISPLAY_STATE_FILE" ] || return 1
    while IFS='=' read -r state_key state_value; do
        case "$state_key" in
            STATE) vstate=$state_value ;;
            PID) vpid=$state_value ;;
            DISPLAY) vdisplay=$state_value ;;
            STARTED) vstarted=$state_value ;;
            REASON) vreason=$state_value ;;
        esac
    done < "$VDISPLAY_STATE_FILE"
    case "$vstate" in STARTING|ACTIVE|STOPPING|ENDED) ;; *) return 1 ;; esac
    case "$vpid" in ''|0*|*[!0-9]*) return 1 ;; esac
    case "$vdisplay" in ''|*[!0-9]*) vdisplay= ;; esac
}

vdisplay_is_running() {
    read_vdisplay_state && [ "$vstate" != ENDED ] &&
        { is_helper_process "$vpid" vscreen || is_helper_process "$vpid" daemon; }
}

vdisplay_in_grace_period() {
    case "$vstarted" in ''|0*|*[!0-9]*) return 1 ;; esac
    age=$(($(monotonic_seconds) - vstarted))
    [ "$age" -ge 0 ] && { [ "$vreason" = INITIALIZING ] || [ "$age" -lt 12 ]; }
}

stop_vdisplay_ctrl() {
    ctrl_rc=0
    ctrl_res=$(daemon_ctrl STOP_VDISPLAY) || ctrl_rc=$?
    case "$ctrl_res" in
        VDISPLAY_STOPPED|VDISPLAY_IDLE) vdisplay_stop_result=$ctrl_res; return 0 ;;
        VDISPLAY_STOP_UNCONFIRMED) return 1 ;;
    esac
    [ "$ctrl_rc" -eq 2 ] && return 2
    return 1
}

stop_vdisplay() {
    vdisplay_stop_result=VDISPLAY_IDLE
    if ! vdisplay_is_running; then
        # The resident engine registers the session in memory before writing STARTING.
        if is_running && is_helper_process "$daemon_pid" daemon; then
            ctrl_stop_rc=0
            stop_vdisplay_ctrl || ctrl_stop_rc=$?
            case "$ctrl_stop_rc" in
                0) return 0 ;;
                1) echo VDISPLAY_STOP_UNCONFIRMED >&2; return 1 ;;
            esac
        fi
        [ "$vreason" = HANGUP_UNCONFIRMED ] || return 0
        if services=$(timeout -k 0.1 2 dumpsys activity services "$CHATGPT_PKG" 2>&1); then
            case "$services" in
                *VoiceModeForegroundService*|*AgentVoiceForegroundService*|*"DUMP TIMEOUT"*|*"Permission Denial"*|*"Error"*|*"Exception"*) ;;
                *"ACTIVITY MANAGER SERVICES"*) rm -f "$VDISPLAY_STATE_FILE" "$VDISPLAY_STOP_FILE" && return 0 ;;
            esac
        fi
        echo VDISPLAY_STOP_UNCONFIRMED >&2
        return 1
    fi
    stopped_vpid=$vpid stopped_display=${vdisplay:-0} stopped_started=$vstarted
    if is_helper_process "$stopped_vpid" daemon; then
        ctrl_stop_rc=0
        stop_vdisplay_ctrl || ctrl_stop_rc=$?
        [ "$ctrl_stop_rc" -ne 0 ] || return 0
        if [ "$ctrl_stop_rc" -ne 2 ] || [ "$stopped_display" -le 0 ] || [ -z "$stopped_started" ]; then
            echo VDISPLAY_STOP_UNCONFIRMED >&2
            return 1
        fi
        stop_identity=$stopped_vpid:$stopped_display:$stopped_started
        atomic_write "$VDISPLAY_STOP_FILE" "$stop_identity" || return 1
        ticks=44
        while [ "$ticks" -gt 0 ]; do
            if ! read_vdisplay_state || [ "$vstate" = ENDED ] ||
                [ "$vpid:$vdisplay:$vstarted" != "$stop_identity" ]; then break; fi
            sleep 0.15
            ticks=$((ticks - 1))
        done
        if read_vdisplay_state && [ "$vpid:$vdisplay:$vstarted:$vstate" = "$stop_identity:ENDED" ] &&
            [ "$vreason" != HANGUP_UNCONFIRMED ]; then
            vdisplay_stop_result=VDISPLAY_STOPPED
            return 0
        fi
        log_msg "未确认常驻热引擎虚拟屏语音已挂断（${vreason:-无结束回执}）"
        echo "VDISPLAY_STOP_UNCONFIRMED" >&2
        return 1
    fi
    atomic_write "$VDISPLAY_STOP_FILE" "$vpid" || return 1
    ticks=44
    while [ "$ticks" -gt 0 ] && is_helper_process "$vpid" vscreen; do
        sleep 0.15
        ticks=$((ticks - 1))
    done
    if is_helper_process "$vpid" vscreen; then
        log_msg "虚拟屏未在 6.6s 内退出，发送 TERM"
        stop_process is_helper_process "$vpid" vscreen 15 || :
    fi
    # 区分优雅挂断和被强制回收，供 CLI 和控制器报告。
    if ! is_helper_process "$stopped_vpid" vscreen && read_vdisplay_state &&
        [ "$vpid:$vstate" = "$stopped_vpid:ENDED" ] && [ "$vreason" != HANGUP_UNCONFIRMED ]; then
        vdisplay_stop_result=VDISPLAY_STOPPED
        return 0
    fi
    log_msg "未确认虚拟屏语音已挂断（${vreason:-无结束回执}）"
    if ! is_helper_process "$stopped_vpid" vscreen; then
        atomic_write "$VDISPLAY_STATE_FILE" "STATE=STOPPING
PID=$stopped_vpid
DISPLAY=$stopped_display
STARTED=$stopped_started
REASON=HANGUP_UNCONFIRMED"
    fi
    echo "VDISPLAY_STOP_UNCONFIRMED" >&2
    return 1
}

launch_chatgpt_session() {
    invoke_voice_session "$CHATGPT_PKG" || launch_voice_link
}

launch_chatgpt_vscreen() {
    if vdisplay_is_running; then
        if [ "$vstate" = STARTING ] && vdisplay_in_grace_period; then
            log_msg "虚拟屏建连中，忽略 12 秒保护期内的重复触发"
            return 0
        fi
        log_msg "再次触发 -> 结束虚拟屏（$vstate）"
        stop_vdisplay
        return
    fi
    if [ "$vreason" = HANGUP_UNCONFIRMED ]; then stop_vdisplay || return 1; fi
    if ! helper_available; then
        [ "${1:-}" != dot_call ] || { log_msg "Dot 电话需要 vdisplay.dex"; return 1; }
        log_msg "警告：缺少 vdisplay.dex 或 app_process64，回退到 ChatGPT 原生浮层"
        timeout -k 0.5 5 am force-stop "$SPEECH_ASSIST_PKG" >/dev/null 2>&1 && launch_chatgpt_session
        return $?
    fi
    vmode=$VOICE_XHIGH_MODE
    [ "$vmode" = voice_xhigh ] || vmode=app_xhigh
    [ "${1:-}" != dot_call ] || vmode=dot_call
    atomic_write "$VDISPLAY_STOP_FILE" "" || return 1
    log_msg "启动虚拟屏（auto, $vmode）"
    CLASSPATH=$VDISPLAY_DEX nohup app_process64 /system/bin VDisplayHelper vscreen "$vmode" \
        0 0 0 "$VDISPLAY_STATE_FILE" "$VDISPLAY_STOP_FILE" \
        </dev/null >"$STATE_DIR/vdisplay.log" 2>&1 8>&- 9>&- &
    started_pid=$!
    attempt=0
    while [ "$attempt" -lt 60 ]; do
        if read_vdisplay_state && [ "$vpid" = "$started_pid" ]; then
            case "$vstate" in
                STARTING|ACTIVE) [ "${vdisplay:-0}" -gt 0 ] && return 0 ;;
                STOPPING|ENDED) break ;;
            esac
        fi
        kill -0 "$started_pid" 2>/dev/null || break
        sleep 0.05
        attempt=$((attempt + 1))
    done
    # $! 是这一轮尚未完成握手的子进程。
    kill "$started_pid" 2>/dev/null || :
    stop_process is_helper_process "$started_pid" vscreen 15 || :
    log_msg "虚拟屏启动失败：未收到状态握手"
    return 1
}

launch_target() {
    stop_xhigh_worker || return 1
    case "$1" in chatgpt_vscreen|dot_call) ;; *) stop_vdisplay || return 1 ;; esac
    case "$1" in
        chatgpt_vscreen|dot_call) launch_chatgpt_vscreen "$1" ;;
        chatgpt_session) launch_chatgpt_session ;;
        gemini_session)
            invoke_voice_session com.google.android.googlequicksearchbox ||
                timeout -k 0.5 5 am start -n com.google.android.apps.bard/.shellapp.BardEntryPointActivity >/dev/null 2>&1
            ;;
        chatgpt_voice)
            if [ "$VOICE_XHIGH_MODE" = off ]; then launch_voice_link
            elif ! helper_available; then
                log_msg "警告：缺少 vdisplay.dex 或 app_process64，直接打开 ChatGPT /voice"
                launch_voice_link
            else
                nohup sh "$SCRIPT_PATH" _xhigh "$VOICE_XHIGH_MODE" </dev/null >/dev/null 2>&1 8>&- 9>&- &
                atomic_write "$XHIGH_PID_FILE" "$!"
            fi
            ;;
    esac
}

with_dispatch_lock() {
    { flock -x 8 9>&- && "$@" 8>&- 9>&-; } 8>>"$STATE_DIR/dispatch.lock"
}

trigger_handoff() {
    [ "$2" != off ] || return 0
    with_dispatch_lock do_handoff "$@"
}

do_handoff() {
    log_msg "命中 [$1] -> 停止小布并拉起 $2 (delay=${HANDOFF_DELAY}s)"
    if { [ "$2" = chatgpt_vscreen ] || [ "$2" = dot_call ]; } && ! vdisplay_is_running; then
        # 独立 Java helper 持有 WakeLock，在允许点麦前自行确认小布的停止回执。
        if ! launch_target "$2"; then
            log_msg "转发失败 ($2)"
            return 1
        fi
        log_msg "转发完成 ($2)"
        return 0
    fi
    timeout -k 0.5 5 am force-stop com.heytap.speechassist >/dev/null 2>&1 || return 1
    case "$2" in chatgpt_vscreen|dot_call) ;; *) sleep "$HANDOFF_DELAY" ;; esac
    launch_target "$2" || { log_msg "转发失败 ($2)"; return 1; }
    log_msg "转发完成 ($2)"
}

monotonic_seconds() {
    IFS=' .' read -r seconds rest < /proc/uptime && printf '%s\n' "$seconds"
}

match_log_event() {
    matched= source_kind=
    case "$1" in
        *"$WAKEUP_PKG"*|*com.heytap.speechassist*|*"PowerKey:onLongPress"*|*"Detect long press KEYCODE_POWER"*) ;;
        *) return 1 ;;
    esac
    set -- $1
    [ "$#" -ge 7 ] || return 1
    day=$1 time=$2 sender=$3
    shift 6
    record=$*
    case "${record%%:*}" in
        ActivityTaskManager|ActivityManager|PowerManagerService|KEYLOG_SinglePowerKeyMonitor) ;;
        *) return 1 ;;
    esac
    case "$day $time" in
        [0-9][0-9]-[0-9][0-9]' '[0-9][0-9]:[0-9][0-9]:[0-9][0-9].[0-9][0-9][0-9]) ;;
        *) return 1 ;;
    esac
    # Logcat omits the year. The Dec/Jan boundary is local to this cursor.
    case "${LOGCAT_SINCE%%-*}:${day%%-*}" in
        12:01) ;;
        01:12) return 1 ;;
        *) [ "$day $time" \> "$LOGCAT_SINCE" ] || return 1 ;;
    esac
    msg=${record#*:}
    case "$sender" in
        1000|system) ;;
        *) [ -n "$WAKEUP_UID" ] && [ "$sender" = "$WAKEUP_UID" ] || return 1
           case "$msg" in
               *"$WAKEUP_PKG"*) LAST_WAKE_MARKER=$(monotonic_seconds) ;;
           esac
           return 1 ;;
    esac
    now=$(monotonic_seconds)
    case "$msg" in
        *"Pkg=com.heytap.speechassist"*"LaunchedFromPackage=$WAKEUP_PKG"*) matched=voice_atm_theme ;;
        *ACTIVATE_SPEECH_ASSIST*com.heytap.speechassist/.core.SpeechService*)
            case "$msg " in *"callingPackage: android "*|*"callingPackage: android,"*) matched=power_speech_service ;; esac
            diff_marker=$((now - LAST_WAKE_MARKER))
            if [ "$matched" != power_speech_service ] || [ "$now" -ge "$POWER_PASSTHROUGH_UNTIL" ]; then
                if [ "$LAST_WAKE_MARKER" -gt 0 ] && [ "$diff_marker" -ge 0 ] && [ "$diff_marker" -le 2 ]; then
                    matched=voice_speech_service
                fi
            fi
            ;;
        *"PowerKey:onLongPress"*|*"Detect long press KEYCODE_POWER"*)
            LAST_WAKE_MARKER=0
            POWER_PASSTHROUGH_UNTIL=$((now + 2))
            matched=power_long_press
            ;;
        *com.heytap.speechassist*"from uid $WAKEUP_UID "*) [ -z "$WAKEUP_UID" ] || matched=voice_atm_uid ;;
        *"$WAKEUP_PKG"*) LAST_WAKE_MARKER=$now ;;
    esac
    case "$matched" in
        voice_pms_wakeup|voice_atm_theme|voice_atm_uid) source_kind=voice; LAST_WAKE_MARKER=$now ;;
        voice_*) source_kind=voice; LAST_WAKE_MARKER=0 ;;
        power_*) source_kind=power; LAST_WAKE_MARKER=0 ;;
        *) return 1 ;;
    esac
}

load_debounce() {
    LAST_VOICE_TRIGGER=$(read_trigger voice)
    LAST_POWER_TRIGGER=$(read_trigger power)
}

read_trigger() {
    last=$(cat "$STATE_DIR/last_trigger.$1.ts" 2>/dev/null) || last=
    case "$last" in ''|*[!0-9]*) last=-10 ;; esac
    printf '%s\n' "$last"
}

process_log_event() {
    match_log_event "$1" || return 0
    case "$source_kind" in voice) last=$LAST_VOICE_TRIGGER ;; power) last=$LAST_POWER_TRIGGER ;; esac
    elapsed=$((now - last))
    [ "$elapsed" -lt 0 ] || [ "$elapsed" -ge "$DEBOUNCE_SEC" ] || return 0
    load_conf
    resolve_route_target "$source_kind"
    if [ "$RESOLVED_TARGET" != off ]; then
        trigger_handoff "$matched:$ROUTE_SCREEN_STATE" "$RESOLVED_TARGET" || :
        now=$(monotonic_seconds)
    fi
    case "$source_kind" in voice) LAST_VOICE_TRIGGER=$now ;; power) LAST_POWER_TRIGGER=$now ;; esac
    atomic_write "$STATE_DIR/last_trigger.$source_kind.ts" "$now"
}

kill_daemon_children() {
    sig=${2:-TERM}
    for child in $(ps -A -o pid,ppid 2>/dev/null | awk -v parent="$1" '$2 == parent && $1 ~ /^[1-9][0-9]*$/ {print $1}'); do
        kill "-$sig" "$child" 2>/dev/null || :
    done
}

stop_xhigh_timeout() {
    [ -n "${1:-}" ] || return 0
    kill_daemon_children "$1" TERM
    ticks=15
    while [ "$ticks" -gt 0 ] && kill -0 "$1" 2>/dev/null; do
        sleep 0.1
        ticks=$((ticks - 1))
    done
    if kill -0 "$1" 2>/dev/null; then
        kill_daemon_children "$1" KILL
        kill -KILL "$1" 2>/dev/null || :
    fi
    wait "$1" 2>/dev/null || :
}

cleanup() {
    trap - INT TERM EXIT
    kill_daemon_children "$$"
    remove_owned_pid "$PID_FILE" "$$"
    log_msg "守护进程停止 (PID=$$)"
}

run_daemon() {
    trap cleanup EXIT
    trap 'exit 0' INT TERM
    atomic_write "$PID_FILE" "$$" || return 1
    WAKEUP_UID=$(get_wakeup_uid)
    log_msg "守护进程已启动 (PID=$$, WAKEUP_UID=${WAKEUP_UID:-unknown})"
    while true; do
        [ -n "$WAKEUP_UID" ] || WAKEUP_UID=$(get_wakeup_uid)
        load_debounce
        LAST_WAKE_MARKER=0 POWER_PASSTHROUGH_UNTIL=0
        LOGCAT_SINCE=$(date '+%m-%d %H:%M:%S.%N')
        LOGCAT_FLOOR=${LOGCAT_SINCE%.*}
        millis=${LOGCAT_SINCE##*.}
        case "$millis" in
            [0-9][0-9][0-9]*) rest=${millis#???}; LOGCAT_SINCE=$LOGCAT_FLOOR.${millis%"$rest"} ;;
            *) LOGCAT_SINCE=$LOGCAT_FLOOR.999 ;;
        esac
        logcat -b system -b main -v uid -T "$LOGCAT_FLOOR.000" \
            -s ActivityTaskManager:D ActivityManager:I PowerManagerService:I KEYLOG_SinglePowerKeyMonitor:V \
            2>/dev/null | while IFS= read -r line; do process_log_event "$line"; done
        log_msg "logcat 监听断开，1 秒后自动重连"
        sleep 1
    done
}

stop_sessions() {
    stop_xhigh_worker
    xhigh_stopped=$?
    stop_vdisplay && [ "$xhigh_stopped" -eq 0 ]
}

stop_daemon() {
    with_dispatch_lock stop_daemon_and_sessions
}

stop_daemon_and_sessions() {
    is_running && was_running=1 || was_running=0
    if [ "$was_running" = 1 ]; then
        if is_helper_process "$daemon_pid" daemon; then
            shutdown_rc=0
            shutdown_reply=$(daemon_ctrl SHUTDOWN) || shutdown_rc=$?
            if [ "$shutdown_reply" != SHUTDOWN_OK ] && [ "$shutdown_rc" -ne 2 ]; then
                echo VDISPLAY_STOP_UNCONFIRMED >&2
                return 1
            fi
            stop_process is_daemon_process "$daemon_pid" daemon 30 || return 1
        else
            kill_daemon_children "$daemon_pid"
            kill "$daemon_pid" 2>/dev/null || :
            stop_process is_script_process "$daemon_pid" _daemon 20 term_sent || return 1
        fi
    fi
    remove_owned_pid "$PID_FILE" "$daemon_pid"
    stop_sessions || return 1
    if [ "$was_running" = 1 ]; then echo "STOPPED (pid=$daemon_pid)"; else echo NOT_RUNNING; fi
}

start_daemon() {
    stop_daemon >/dev/null || return 1
    if daemon_dex_ready; then
        wakeup_uid=$(get_wakeup_uid)
        CLASSPATH=$VDISPLAY_DEX nohup app_process64 /system/bin VDisplayHelper daemon \
            "$CONF_FILE" "$LOG_FILE" "$PID_FILE" "$STATE_DIR" "$wakeup_uid" \
            </dev/null >"$STATE_DIR/daemon.log" 2>&1 8>&- 9>&- &
        started_daemon=$!
        attempt=0
        while [ "$attempt" -lt 30 ]; do
            if is_running && [ "$daemon_pid" = "$started_daemon" ]; then
                ping_out=$(daemon_ctrl PING) || ping_out=
                if [ "$ping_out" = "PONG pid=$started_daemon" ]; then
                    echo "STARTED (pid=$daemon_pid, voice=$VOICE_UNLOCKED_TARGET, power=$POWER_UNLOCKED_TARGET)"
                    return 0
                fi
            fi
            kill -0 "$started_daemon" 2>/dev/null || break
            sleep 0.1
            attempt=$((attempt + 1))
        done
        kill "$started_daemon" 2>/dev/null || :
        stop_process is_helper_process "$started_daemon" daemon 20 || :
        log_msg "常驻热引擎启动超时，自动回退 Shell 守护"
    fi
    nohup sh "$SCRIPT_PATH" _daemon </dev/null >/dev/null 2>&1 8>&- 9>&- &
    started_daemon=$!
    for attempt in 1 2 3 4 5 6 7 8 9 10; do
        if is_running && [ "$daemon_pid" = "$started_daemon" ]; then
            echo "STARTED (pid=$daemon_pid, voice=$VOICE_UNLOCKED_TARGET, power=$POWER_UNLOCKED_TARGET)"
            return 0
        fi
        kill -0 "$started_daemon" 2>/dev/null || break
        sleep 0.1
    done
    kill "$started_daemon" 2>/dev/null || :
    stop_process is_script_process "$started_daemon" _daemon 20 || :
    echo START_FAILED >&2
    return 1
}

show_status() {
    if is_running; then printf 'STATUS=RUNNING pid=%s ' "$daemon_pid"; else printf 'STATUS=STOPPED '; fi
    echo "voice=$VOICE_UNLOCKED_TARGET power=$POWER_UNLOCKED_TARGET delay=${HANDOFF_DELAY}s"
    echo "ROUTES voice_unlocked=$VOICE_UNLOCKED_TARGET voice_locked=$VOICE_LOCKED_TARGET power_unlocked=$POWER_UNLOCKED_TARGET power_locked=$POWER_LOCKED_TARGET"
    echo "VOICE_XHIGH_MODE=$VOICE_XHIGH_MODE"
    if vdisplay_is_running; then
        echo "VDISPLAY=$vstate pid=$vpid display=${vdisplay:--}"
    else echo VDISPLAY=IDLE
    fi
    [ -z "$vreason" ] || echo "VDISPLAY_REASON=$vreason"
    role=$(timeout -k 0.1 1.5 cmd role get-role-holders "$ASSISTANT_ROLE" 2>/dev/null | awk 'NR == 1 { sub(/\r$/, ""); print }') || role=
    printf 'ASSISTANT_ROLE=%s\n' "$role"
    echo "WAKEUP_UID=$(get_wakeup_uid)"
    echo "--- RECENT LOG ---"
    tail -n 12 "$LOG_FILE" 2>/dev/null || echo "(no logs yet)"
}

configure() {
    load_conf
    case "$1" in
        set-route)
            entry=${2:-} scene=${3:-}
            norm=$(normalize_target "${4:-}" "")
            [ -n "$norm" ] || return 2
            case "$entry:$scene" in
                voice:unlocked) VOICE_UNLOCKED_TARGET=$norm ;;
                voice:locked) VOICE_LOCKED_TARGET=$norm ;;
                power:unlocked) POWER_UNLOCKED_TARGET=$norm ;;
                power:locked) POWER_LOCKED_TARGET=$norm ;;
                *) return 2 ;;
            esac
            save_conf && echo "CONFIG_SAVED: route=${entry}_${scene}=$norm"
            return ;;
        set-xhigh)
            case "${2:-}" in app_xhigh|voice_xhigh|off) VOICE_XHIGH_MODE=$2 ;; *) return 2 ;; esac
            save_conf && echo "CONFIG_SAVED: VOICE_XHIGH_MODE=$VOICE_XHIGH_MODE"
            return ;;
        set-voice|set-mode)
            VOICE_UNLOCKED_TARGET=$(normalize_target "${2:-}" chatgpt_session)
            VOICE_LOCKED_TARGET=$(locked_target "$VOICE_UNLOCKED_TARGET")
            if [ "$1" = set-mode ]; then HANDOFF_DELAY=${3:-$HANDOFF_DELAY}; fi ;;
        set-power-target)
            POWER_UNLOCKED_TARGET=$(normalize_target "${2:-}" gemini_session)
            POWER_LOCKED_TARGET=$POWER_UNLOCKED_TARGET ;;
        set-power)
            if [ "${2:-1}" = 0 ]; then POWER_UNLOCKED_TARGET=off POWER_LOCKED_TARGET=off
            else
                [ "$POWER_UNLOCKED_TARGET" != off ] || POWER_UNLOCKED_TARGET=$VOICE_UNLOCKED_TARGET
                [ "$POWER_LOCKED_TARGET" != off ] || POWER_LOCKED_TARGET=$VOICE_LOCKED_TARGET
            fi ;;
        set-delay) HANDOFF_DELAY=${2:-$DEFAULT_DELAY} ;;
    esac
    valid_delay "$HANDOFF_DELAY" || { echo "无效延迟：请输入 0.05–2.00 秒的小数" >&2; return 2; }
    save_conf && echo "CONFIG_SAVED: voice=$VOICE_UNLOCKED_TARGET/$VOICE_LOCKED_TARGET power=$POWER_UNLOCKED_TARGET/$POWER_LOCKED_TARGET delay=$HANDOFF_DELAY"
}

manual_test() {
    case "$1:${2:-}" in
        voice:unlocked) test_target=$VOICE_UNLOCKED_TARGET ;;
        voice:locked) test_target=$VOICE_LOCKED_TARGET ;;
        power:unlocked) test_target=$POWER_UNLOCKED_TARGET ;;
        power:locked) test_target=$POWER_LOCKED_TARGET ;;
        voice:|power:) resolve_route_target "$1"; test_target=$RESOLVED_TARGET ;;
        *) test_target=$(normalize_target "$1" "$VOICE_UNLOCKED_TARGET") ;;
    esac
    if [ "$test_target" != off ] && is_running && is_helper_process "$daemon_pid" daemon; then
        ctrl_rc=0
        daemon_ctrl TEST "$test_target" >/dev/null || ctrl_rc=$?
        if [ "$ctrl_rc" -eq 0 ]; then
            echo "TEST_DONE (target=$test_target mode=$VOICE_XHIGH_MODE)"
            return 0
        fi
        # rc=1 表示常驻引擎已受理该命令但业务失败或回执超时，严禁二次重复派发！仅 rc=2（未连上控制口）允许回退。
        if [ "$ctrl_rc" -ne 2 ]; then
            return 1
        fi
    fi
    trigger_handoff manual_test "$test_target" && echo "TEST_DONE (target=$test_target mode=$VOICE_XHIGH_MODE)"
}

# CLI
if [ "${1:-}" = _await-role ]; then wait_for_assistant_role "$2"; exit $?; fi
mkdir -p "$STATE_DIR" || exit 1
if [ -z "${TMPDIR:-}" ] || [ ! -d "$TMPDIR" ] || [ ! -w "$TMPDIR" ]; then export TMPDIR="$STATE_DIR"; fi
load_conf
case "${1:-status}" in
    _daemon) run_daemon ;;
    _xhigh) run_xhigh_worker "$2" ;;
    start|restart) { flock -x 9 && start_daemon; } 9>>"$STATE_DIR/lifecycle.lock" ;;
    stop) { flock -x 9 && stop_daemon; } 9>>"$STATE_DIR/lifecycle.lock" ;;
    stop-vdisplay) with_dispatch_lock stop_vdisplay && echo "$vdisplay_stop_result" ;;
    status) show_status ;;
    test) manual_test "${2:-voice}" "${3:-}" ;;
    test-xhigh) manual_test chatgpt_voice ;;
    set-route|set-xhigh|set-voice|set-power-target|set-delay|set-mode|set-power)
        { flock -x 6 && configure "$@"; } 6>>"$STATE_DIR/config.lock" ;;
    *) echo "用法: sh $SCRIPT_PATH {start|stop|restart|status|test|test-xhigh|stop-vdisplay|set-route|set-xhigh|set-voice|set-power-target|set-delay|set-mode|set-power}" >&2; exit 2 ;;
esac
