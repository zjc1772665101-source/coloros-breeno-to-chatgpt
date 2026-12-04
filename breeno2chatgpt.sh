#!/system/bin/sh
# ==============================================================================
# breeno2chatgpt.sh — ColorOS 免 Root 双入口独立路由（语音唤醒 / 电源键 -> ChatGPT / Gemini）
# 实机验证：OnePlus Ace 2 (PHK110) / ColorOS 16.0.0 / Android 16 (SDK 36)
# 运行身份：ADB / Shizuku (shell uid 2000)，免 Root、零联网、100% 源码透明
# ==============================================================================

# ---------- 可按需修改的默认配置项 ----------
# 每个触发入口均可独立设置为以下目标之一：
#   chatgpt_session -> ChatGPT 原生锁屏浮层（息屏免解锁直接开麦，失败自动回退 /voice）
#   gemini_session  -> Gemini 原生锁屏浮层（息屏免解锁直接开麦，自动热切默认助理）
#   chatgpt_voice   -> ChatGPT 全屏语音通话（亮屏解锁，根据 VOICE_XHIGH_MODE 自动切 6 极高）
#   chatgpt_vscreen -> ChatGPT 锁屏极高（免解锁后台虚拟屏直连 6 极高纯语音，再触发一键挂断）
#   off             -> 不拦截，保留原厂小布助手

# 1. 语音唤醒（喊“你好小布 / 小布小布”）的默认目标（解锁亮屏 / 锁屏息屏独立可调）
VOICE_UNLOCKED_TARGET="chatgpt_voice"
VOICE_LOCKED_TARGET="chatgpt_session"

# 2. 长按电源键 0.5 秒的默认目标（不影响电源键+音量上关机；解锁亮屏 / 锁屏息屏独立可调）
POWER_UNLOCKED_TARGET="chatgpt_voice"
POWER_LOCKED_TARGET="chatgpt_session"

# 兼容旧版单字段变量（运行时自动同步为对应解锁态目标）
VOICE_TARGET="$VOICE_UNLOCKED_TARGET"
POWER_TARGET="$POWER_UNLOCKED_TARGET"

# 掐断小布后等待麦克风释放的时间（秒）。若偶发未收音，可调至 0.35 ~ 0.45
HANDOFF_DELAY="0.25"

# ChatGPT 全屏思考强度：首轮极高 / 秒开再切 / 原样打开官方语音页
DEFAULT_VOICE_XHIGH_MODE="app_xhigh"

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
XHIGH_PID_FILE="/data/local/tmp/breeno2chatgpt.xhigh.pid"
XHIGH_UI_FILE="/data/local/tmp/breeno2chatgpt.ui.xml"
XHIGH_CACHE_FILE="/data/local/tmp/breeno2chatgpt.coords.conf"
VDISPLAY_DEX="/data/local/tmp/vdisplay.dex"
VDISPLAY_PID_FILE="/data/local/tmp/breeno2chatgpt.vdisp.pid"
VDISPLAY_ID_FILE="/data/local/tmp/breeno2chatgpt.vdisp.id"
VDISPLAY_STOP_FILE="/data/local/tmp/breeno2chatgpt.vdisp.stop"
VDISPLAY_START_FILE="/data/local/tmp/breeno2chatgpt.vdisp.ts"
VDISPLAY_LOG_FILE="/data/local/tmp/breeno2chatgpt.vdisp.log"

normalize_target() {
    case "$1" in
        chatgpt_session|gemini_session|chatgpt_voice|chatgpt_vscreen|off) printf '%s\n' "$1" ;;
        gemini) printf 'gemini_session\n' ;;
        *) printf '%s\n' "${2:-off}" ;;
    esac
}

load_conf() {
    VOICE_XHIGH_MODE="$DEFAULT_VOICE_XHIGH_MODE"
    VOICE_TARGET=""
    POWER_TARGET=""
    VOICE_UNLOCKED_TARGET=""
    VOICE_LOCKED_TARGET=""
    POWER_UNLOCKED_TARGET=""
    POWER_LOCKED_TARGET=""
    if [ -f "$CONF_FILE" ]; then
        . "$CONF_FILE"
        # 兼容旧版配置字段平滑迁移
        if [ -z "${VOICE_TARGET:-}" ] && [ -n "${LAUNCH_MODE:-}" ]; then
            VOICE_TARGET="$LAUNCH_MODE"
        fi
        if [ -z "${POWER_TARGET:-}" ]; then
            if [ "${INTERCEPT_POWER_LONG_PRESS:-1}" = "0" ]; then
                POWER_TARGET="off"
            elif [ -n "${LAUNCH_MODE:-}" ]; then
                POWER_TARGET="$LAUNCH_MODE"
            fi
        fi
    fi

    # 若配置文件尚未含 4 场景字段，则从旧 VOICE_TARGET / POWER_TARGET 平滑迁移：
    # 旧目标为 chatgpt_voice 时，锁屏态自动智能迁为 chatgpt_session（锁屏免解锁浮层）。
    if [ -z "$VOICE_UNLOCKED_TARGET" ]; then
        VOICE_UNLOCKED_TARGET="${VOICE_TARGET:-chatgpt_voice}"
    fi
    if [ -z "$VOICE_LOCKED_TARGET" ]; then
        if [ -n "$VOICE_TARGET" ]; then
            if [ "$VOICE_TARGET" = "chatgpt_voice" ]; then
                VOICE_LOCKED_TARGET="chatgpt_session"
            else
                VOICE_LOCKED_TARGET="$VOICE_TARGET"
            fi
        else
            VOICE_LOCKED_TARGET="chatgpt_session"
        fi
    fi
    if [ -z "$POWER_UNLOCKED_TARGET" ]; then
        POWER_UNLOCKED_TARGET="${POWER_TARGET:-chatgpt_voice}"
    fi
    if [ -z "$POWER_LOCKED_TARGET" ]; then
        if [ -n "$POWER_TARGET" ]; then
            if [ "$POWER_TARGET" = "chatgpt_voice" ]; then
                POWER_LOCKED_TARGET="chatgpt_session"
            else
                POWER_LOCKED_TARGET="$POWER_TARGET"
            fi
        else
            POWER_LOCKED_TARGET="chatgpt_session"
        fi
    fi

    VOICE_UNLOCKED_TARGET="$(normalize_target "$VOICE_UNLOCKED_TARGET" chatgpt_voice)"
    VOICE_LOCKED_TARGET="$(normalize_target "$VOICE_LOCKED_TARGET" chatgpt_session)"
    POWER_UNLOCKED_TARGET="$(normalize_target "$POWER_UNLOCKED_TARGET" chatgpt_voice)"
    POWER_LOCKED_TARGET="$(normalize_target "$POWER_LOCKED_TARGET" chatgpt_session)"
    VOICE_TARGET="$VOICE_UNLOCKED_TARGET"
    POWER_TARGET="$POWER_UNLOCKED_TARGET"

    case "$VOICE_XHIGH_MODE" in
        app_xhigh|voice_xhigh|off) ;;
        *) VOICE_XHIGH_MODE="app_xhigh" ;;
    esac
}

save_conf() {
    VOICE_TARGET="$VOICE_UNLOCKED_TARGET"
    POWER_TARGET="$POWER_UNLOCKED_TARGET"
    printf 'VOICE_TARGET="%s"\nPOWER_TARGET="%s"\nVOICE_UNLOCKED_TARGET="%s"\nVOICE_LOCKED_TARGET="%s"\nPOWER_UNLOCKED_TARGET="%s"\nPOWER_LOCKED_TARGET="%s"\nHANDOFF_DELAY="%s"\nVOICE_XHIGH_MODE="%s"\n' \
        "$VOICE_TARGET" "$POWER_TARGET" "$VOICE_UNLOCKED_TARGET" "$VOICE_LOCKED_TARGET" "$POWER_UNLOCKED_TARGET" "$POWER_LOCKED_TARGET" "$HANDOFF_DELAY" "$VOICE_XHIGH_MODE" > "${CONF_FILE}.$$" &&
        mv -f "${CONF_FILE}.$$" "$CONF_FILE"
}

resolve_route_target() {
    ROUTE_SCREEN_STATE="any"
    RESOLVED_TARGET="off"
    case "$1" in
        voice)
            u_target="$VOICE_UNLOCKED_TARGET"
            l_target="$VOICE_LOCKED_TARGET"
            ;;
        power)
            u_target="$POWER_UNLOCKED_TARGET"
            l_target="$POWER_LOCKED_TARGET"
            ;;
        *)
            return 0
            ;;
    esac
    if [ "$u_target" = "$l_target" ]; then
        RESOLVED_TARGET="$u_target"
        return 0
    fi
    if screen_is_unlocked; then
        ROUTE_SCREEN_STATE="unlocked"
        RESOLVED_TARGET="$u_target"
    else
        ROUTE_SCREEN_STATE="locked"
        RESOLVED_TARGET="$l_target"
    fi
}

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

launch_voice_link() {
    if ! voice_result="$(am start -a android.intent.action.VIEW -d 'https://chatgpt.com/voice' com.openai.chatgpt 2>&1)"; then
        log_msg "拉起 ChatGPT 全屏语音失败：$voice_result"
        return 1
    fi
}

screen_is_unlocked() {
    dumpsys -t 1 power 2>/dev/null | awk '
        /^[[:space:]]*mWakefulness=Awake[[:space:]]*$/ { awake = 1 }
        /Display Power: state=(OFF|DOZE)/ { off = 1 }
        END { exit !(awake && !off) }
    ' || return 1
    dumpsys -t 1 trust 2>/dev/null | awk '
        /\(current\)/ && /deviceLocked=(0|false)([,[:space:]]|$)/ { unlocked = 1 }
        END { exit !unlocked }
    ' || return 1
    dumpsys -t 1 window policy 2>/dev/null | awk '
        /^[[:space:]]*KeyguardServiceDelegate:?[[:space:]]*$/ { in_keyguard = 1 }
        in_keyguard && /^[[:space:]]*showing=false[[:space:]]*$/ { hidden = 1 }
        /(^|[[:space:]])(mKeyguardShowing|mShowingLockscreen|mKeyguardOccluded|inputRestricted|mDreamingLockscreen)=true([[:space:]]|$)/ { blocked = 1 }
        in_keyguard && /^[[:space:]]*(showing=true|screenState=SCREEN_STATE_OFF)[[:space:]]*$/ { blocked = 1 }
        END { exit !(hidden && !blocked) }
    '
}

# 拆开 uiautomator 的单行 XML。只输出 ChatGPT 的控件位置与识别到的档位。
parse_chatgpt_ui() {
    sed 's/<node /\
<node /g' "$1" | awk '
        function attr(node, name, prefix, value) {
            prefix = " " name "=\""
            if (!index(node, prefix)) return ""
            value = substr(node, index(node, prefix) + length(prefix))
            return substr(value, 1, index(value, "\"") - 1)
        }
        function level(label) {
            label = tolower(label)
            if (label ~ /(^|[^a-z])pro([^a-z]|$)/) return "pro"
            if (label ~ /极高|extra[ -]+high|xhigh/) return "xhigh"
            if (label ~ /即时|低|中|高|instant|low|medium|standard|high/) return "lower"
            return "unknown"
        }
        /<\/hierarchy>/ { complete = 1 }
        /^<node / {
            sub(/>.*/, "")
            if (attr($0, "package") != "com.openai.chatgpt" || attr($0, "enabled") == "false") next
            bounds = attr($0, "bounds")
            if (bounds !~ /^\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]$/) next
            desc = tolower(attr($0, "content-desc"))
            label = tolower(attr($0, "text"))
            if (desc ~ /^(调整强度|adjust effort|effort)([^a-z]|$)/) {
                effort = bounds; effort_level = level(desc); effort_count++
            } else if (desc ~ /^(开始语音对话|start voice( conversation| mode)?|voice)$/) {
                start = bounds; start_count++
            } else if (desc ~ /^(调整智能级别|adjust intelligence( level)?)$/) {
                slider = bounds; slider_count++
            } else if (desc ~ /^(关闭|close)$/) {
                close_button = bounds; close_count++
            }
            if (label ~ /^([0-9]+(\.[0-9]+)?[[:space:]]*)?(极高|pro|即时|低|中|高|instant|low|medium|standard|high|extra[ -]+high|xhigh)$/) {
                split(bounds, box, /[^0-9]+/)
                label_bottom[++labels] = box[5]
                label_level[labels] = level(label)
            }
        }
        END {
            if (!complete) exit 1
            if (effort_count == 1) print "effort", effort, effort_level
            if (effort_count == 1 && !slider_count) print "dashboard", effort_level
            if (start_count == 1) print "start", start
            if (slider_count == 1) {
                print "slider", slider
                split(slider, box, /[^0-9]+/)
                for (i = 1; i <= labels; i++) {
                    gap = box[3] - label_bottom[i]
                    if (gap >= 0 && gap <= 3 * (box[5] - box[3])) {
                        if (selected && selected != label_level[i]) ambiguous = 1
                        selected = label_level[i]
                    }
                }
                if (selected && !ambiguous) print "selected", selected
                if (close_count == 1) print "close", close_button
            }
        }
    '
}

# 725‰ 对应第 4 格。所有微调位置都限制在已知 Pro 区域的左侧。
point_in_bounds() {
    printf '%s\n' "$1" | awk -v permille="${2:-500}" '
        /^\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]$/ {
            split($0, b, /[^0-9]+/)
            if (b[4] <= b[2] || b[5] <= b[3]) exit 1
            offset = (permille == "above" ? 500 : permille + 0)
            x = int(b[2] + (b[4] - b[2]) * offset / 1000 + 0.5)
            y = int((b[3] + b[5]) / 2)
            if (permille == "above") y = b[3] - 2 * (b[5] - b[3])
            if (y > 0) { print x, y; found = 1 }
        }
        END { if (!found) exit 1 }
    '
}

next_xhigh_position() {
    case "$1" in
        pro)   [ "$2" -gt 575 ] && printf '%s\n' "$(($2 - 50))" ;;
        lower) [ "$2" -lt 775 ] && printf '%s\n' "$(($2 + 50))" ;;
        *) return 1 ;;
    esac
}

get_screen_dims() {
    wm size 2>/dev/null | awk '
        /(Override|Physical) size:[[:space:]]*[0-9]+x[0-9]+/ {
            sub(/^.*size:[[:space:]]*/, "")
            sub(/[^0-9x].*$/, "")
            split($0, d, "x")
            w = d[1]; h = d[2]
        }
        END { if (w > 0 && h > 0) print w, h; else exit 1 }
    '
}

get_chatgpt_version() {
    dumpsys package com.openai.chatgpt 2>/dev/null | awk '
        /versionCode=/ {
            for (i = 1; i <= NF; i++) {
                if ($i ~ /^versionCode=[0-9]+$/) {
                    sub(/^versionCode=/, "", $i)
                    print $i
                    exit
                }
            }
        }
    '
}

is_valid_coord() {
    [ -n "$1" ] && [ -n "$2" ] && [ -n "$3" ] && [ -n "$4" ] || return 1
    case "$1$2$3$4" in
        *[!0-9]*) return 1 ;;
    esac
    [ "$1" -gt 0 ] && [ "$1" -lt "$3" ] && [ "$2" -gt 0 ] && [ "$2" -lt "$4" ]
}

load_xhigh_coords() {
    dims="$(get_screen_dims 2>/dev/null || printf '1240 2772')"
    set -- $dims
    SCREEN_W="${1:-1240}"
    SCREEN_H="${2:-2772}"
    chatgpt_ver="$(get_chatgpt_version 2>/dev/null || printf '0')"
    COORDS_KEY="${SCREEN_W}x${SCREEN_H}:${chatgpt_ver:-0}"
    CACHED_START_X=""
    CACHED_START_Y=""
    CACHED_EFFORT_X=""
    CACHED_EFFORT_Y=""
    CACHED_XHIGH_X=""
    CACHED_XHIGH_Y=""
    if [ -f "$XHIGH_CACHE_FILE" ]; then
        SAVED_COORDS_KEY=""
        . "$XHIGH_CACHE_FILE" 2>/dev/null || true
        if [ "$SAVED_COORDS_KEY" != "$COORDS_KEY" ]; then
            CACHED_START_X=""
            CACHED_START_Y=""
            CACHED_EFFORT_X=""
            CACHED_EFFORT_Y=""
            CACHED_XHIGH_X=""
            CACHED_XHIGH_Y=""
        fi
    fi
    is_valid_coord "$CACHED_START_X" "$CACHED_START_Y" "$SCREEN_W" "$SCREEN_H" || { CACHED_START_X=""; CACHED_START_Y=""; }
    is_valid_coord "$CACHED_EFFORT_X" "$CACHED_EFFORT_Y" "$SCREEN_W" "$SCREEN_H" || { CACHED_EFFORT_X=""; CACHED_EFFORT_Y=""; }
    is_valid_coord "$CACHED_XHIGH_X" "$CACHED_XHIGH_Y" "$SCREEN_W" "$SCREEN_H" || { CACHED_XHIGH_X=""; CACHED_XHIGH_Y=""; }
}

save_xhigh_coords() {
    [ -n "${COORDS_KEY:-}" ] || return 0
    printf 'SAVED_COORDS_KEY="%s"\nCACHED_START_X="%s"\nCACHED_START_Y="%s"\nCACHED_EFFORT_X="%s"\nCACHED_EFFORT_Y="%s"\nCACHED_XHIGH_X="%s"\nCACHED_XHIGH_Y="%s"\n' \
        "$COORDS_KEY" "$CACHED_START_X" "$CACHED_START_Y" "$CACHED_EFFORT_X" "$CACHED_EFFORT_Y" "$CACHED_XHIGH_X" "$CACHED_XHIGH_Y" \
        > "${XHIGH_CACHE_FILE}.$$" 2>/dev/null && mv -f "${XHIGH_CACHE_FILE}.$$" "$XHIGH_CACHE_FILE" 2>/dev/null || true
}

cache_bounds_point() {
    pt="$(point_in_bounds "$2")" || return 1
    set -- "$1" $pt
    case "$1" in
        start)
            CACHED_START_X="$2"
            CACHED_START_Y="$3"
            ;;
        effort)
            CACHED_EFFORT_X="$2"
            CACHED_EFFORT_Y="$3"
            ;;
        *) return 1 ;;
    esac
    save_xhigh_coords
}

default_xhigh_x() {
    printf '%s\n' "$(( (${1:-1240} * 665 + 500) / 1000 ))"
}

next_xhigh_x() {
    level_kind="$1"
    cur_x="$2"
    w="${3:-1240}"
    min_x=$(( w * 520 / 1000 ))
    max_x=$(( w * 740 / 1000 ))
    step_left=$(( (w * 45 + 500) / 1000 ))
    step_right=$(( (w * 35 + 500) / 1000 ))
    case "$level_kind" in
        pro)
            new_x=$(( cur_x - step_left ))
            [ "$new_x" -ge "$min_x" ] && printf '%s\n' "$new_x"
            ;;
        lower)
            new_x=$(( cur_x + step_right ))
            [ "$new_x" -le "$max_x" ] && printf '%s\n' "$new_x"
            ;;
        *) return 1 ;;
    esac
}

chatgpt_is_focused() {
    dumpsys -t 1 window displays 2>/dev/null | awk '
        /Display: mDisplayId=/ { main_display = /mDisplayId=0([[:space:]]|$)/ }
        main_display && /^[[:space:]]*mCurrentFocus=.*[[:space:]]com\.openai\.chatgpt\// { focused = 1 }
        END { exit !focused }
    '
}

wait_for_chatgpt_focus() {
    focus_deadline=$(( $(xhigh_now) + ${1:-400} ))
    while xhigh_owned && [ "$(xhigh_now)" -lt "$focus_deadline" ]; do
        chatgpt_is_focused && return 0
        sleep 0.08
    done
    return 1
}

chatgpt_voice_active() {
    dumpsys -t 1 activity services com.openai.chatgpt 2>/dev/null | grep -q 'VoiceModeForegroundService'
}

xhigh_owned() {
    IFS= read -r owner_pid 2>/dev/null < "$XHIGH_PID_FILE" && [ "$owner_pid" = "$$" ]
}

stop_xhigh_worker() {
    previous_xhigh_pid=""
    IFS= read -r worker_pid 2>/dev/null < "$XHIGH_PID_FILE" || return 0
    case "$worker_pid" in ''|0*|*[!0-9]*) return 0 ;; esac
    if xhigh_is_worker "$worker_pid"; then
        kill "$worker_pid" 2>/dev/null && previous_xhigh_pid="$worker_pid"
    fi
    return 0
}

xhigh_is_worker() {
    case "$(tr '\000' ' ' 2>/dev/null < "/proc/$1/cmdline")" in
        "sh $SCRIPT_PATH _xhigh "*|"/system/bin/sh $SCRIPT_PATH _xhigh "*) return 0 ;;
    esac
    return 1
}

# /proc/uptime 提供单调时钟。uiautomator 等不到空闲时也受轮询时限约束。
xhigh_now() {
    IFS=' .' read -r up_seconds up_fraction up_rest < /proc/uptime || return 1
    printf '%s\n' "$((up_seconds * 100 + 1${up_fraction} - 100))"
}

stop_ui_dump() {
    if [ -n "$dump_pid" ]; then
        kill -KILL "$dump_pid" 2>/dev/null
        wait "$dump_pid" 2>/dev/null
        dump_pid=""
    fi
}

wait_for_chatgpt_ui() {
    ui_deadline=$(( $(xhigh_now) + ${2:-1200} ))
    while xhigh_owned && [ "$(xhigh_now)" -lt "$ui_deadline" ]; do
        : > "$XHIGH_UI_FILE" || return 1
        uiautomator dump "$XHIGH_UI_FILE" >/dev/null 2>&1 &
        dump_pid=$!
        dump_deadline=$(( $(xhigh_now) + 800 ))
        [ "$dump_deadline" -gt "$ui_deadline" ] && dump_deadline="$ui_deadline"
        while kill -0 "$dump_pid" 2>/dev/null; do
            if ! xhigh_owned || [ "$(xhigh_now)" -ge "$dump_deadline" ]; then
                stop_ui_dump
                break
            fi
            sleep 0.15
        done
        if [ -n "$dump_pid" ]; then
            wait "$dump_pid" 2>/dev/null
            dump_pid=""
        fi
        xhigh_owned || return 1
        ui_nodes="$(parse_chatgpt_ui "$XHIGH_UI_FILE")" || ui_nodes=""
        if printf '%s\n' "$ui_nodes" | grep -Eq "^($1) "; then
            return 0
        fi
        sleep 0.25
    done
    return 1
}

ui_value() {
    printf '%s\n' "$ui_nodes" | awk -v key="$1" -v col="${2:-2}" '$1 == key { print $col; exit }'
}

tap_chatgpt_xy() {
    [ -n "$1" ] && [ -n "$2" ] || return 1
    case "$1$2" in
        *[!0-9]*) return 1 ;;
    esac
    [ "$1" -gt 0 ] && [ "$2" -gt 0 ] || return 1
    screen_is_unlocked && chatgpt_is_focused && xhigh_owned || return 1
    input -d 0 tap "$1" "$2"
}

tap_chatgpt() {
    tap_point="$(point_in_bounds "$@")" || return 1
    set -- $tap_point
    tap_chatgpt_xy "$1" "$2"
}

flash_tap_slider_xhigh() {
    ex="$1"
    ey="$2"
    tx="$3"
    ty="$4"
    close_x=$(( ${SCREEN_W:-1240} / 2 ))
    close_y=$(( ty - 500 ))
    [ "$close_y" -le 200 ] && close_y=$(( ty / 2 ))
    tap_chatgpt_xy "$ex" "$ey" || return 1
    sleep 0.38
    tap_chatgpt_xy "$tx" "$ty" || return 1
    sleep 0.25
    tap_chatgpt_xy "$close_x" "$close_y" || return 1
    sleep 0.25
}

ensure_voice_slider_xhigh() {
    fast_try="${1:-0}"
    screen_w="${SCREEN_W:-1240}"
    effort_bounds="$(ui_value effort)"
    if [ "$fast_try" = "0" ] && [ -n "$effort_bounds" ]; then
        cache_bounds_point effort "$effort_bounds" >/dev/null 2>&1 || true
        if [ "$(ui_value effort 3)" = "xhigh" ]; then
            log_msg "ChatGPT 语音已在 6 极高"
            return 0
        fi
    fi

    target_x="${CACHED_XHIGH_X:-$(default_xhigh_x "$screen_w")}"
    if [ "$fast_try" = "1" ] && [ -n "$CACHED_EFFORT_X" ] && [ -n "$CACHED_EFFORT_Y" ]; then
        target_y="${CACHED_XHIGH_Y:-$CACHED_EFFORT_Y}"
        log_msg "走秒切快路径：闪电点选第 4 格 (${target_x},${target_y})"
        flash_tap_slider_xhigh "$CACHED_EFFORT_X" "$CACHED_EFFORT_Y" "$target_x" "$target_y" || return 1
        if wait_for_chatgpt_ui 'effort' 1000; then
            effort_bounds="$(ui_value effort)"
            cache_bounds_point effort "$effort_bounds" >/dev/null 2>&1 || true
            if [ "$(ui_value effort 3)" = "xhigh" ]; then
                CACHED_XHIGH_X="$target_x"
                CACHED_XHIGH_Y="$target_y"
                save_xhigh_coords
                log_msg "ChatGPT 语音已切换到 6 极高（秒切命中）"
                return 0
            fi
            log_msg "快路径校验为 $(ui_value effort 3)，进入闭环微调"
        else
            log_msg "快路径校验等待强度按钮超时，转入常规识别"
        fi
    fi

    if [ -z "$(ui_value effort)" ]; then
        wait_for_chatgpt_ui 'effort' 1200 || { log_msg "等待语音强度按钮加载超时"; return 1; }
    fi
    effort_bounds="$(ui_value effort)"
    cache_bounds_point effort "$effort_bounds" >/dev/null 2>&1 || true
    effort_pt="$(point_in_bounds "$effort_bounds")" || return 1
    set -- $effort_pt
    ex="$1"
    ey="$2"
    effort_level="$(ui_value effort 3)"
    if [ "$effort_level" = "xhigh" ]; then
        log_msg "ChatGPT 语音已在 6 极高"
        return 0
    fi

    # 若快路径刚读到 Pro，立刻先向左回退一步再重切；否则先用基准/缓存第 4 格位置。
    if [ "$effort_level" = "pro" ]; then
        log_msg "ChatGPT 语音读到 Pro，向左微调重试"
        target_x="$(next_xhigh_x pro "$target_x" "$screen_w")" || return 1
    fi

    attempts=0
    while [ "$attempts" -lt 3 ]; do
        log_msg "检测到语音强度=${effort_level}，闪电切至 6 极高 (try=$((attempts + 1)), x=${target_x})"
        flash_tap_slider_xhigh "$ex" "$ey" "$target_x" "$ey" || return 1
        attempts=$((attempts + 1))
        wait_for_chatgpt_ui 'effort' 1000 || { log_msg "闪电切档后回读强度按钮超时"; return 1; }
        effort_bounds="$(ui_value effort)"
        cache_bounds_point effort "$effort_bounds" >/dev/null 2>&1 || true
        effort_pt="$(point_in_bounds "$effort_bounds")" || return 1
        set -- $effort_pt
        ex="$1"
        ey="$2"
        effort_level="$(ui_value effort 3)"
        if [ "$effort_level" = "xhigh" ]; then
            CACHED_XHIGH_X="$target_x"
            CACHED_XHIGH_Y="$ey"
            save_xhigh_coords
            log_msg "ChatGPT 语音已切换到 6 极高"
            return 0
        fi
        if [ "$effort_level" = "pro" ]; then
            log_msg "ChatGPT 语音读到 Pro，向左微调重试"
        fi
        target_x="$(next_xhigh_x "$effort_level" "$target_x" "$screen_w")" || return 1
    done
    return 1
}

ensure_chatgpt_voice_xhigh() {
    load_xhigh_coords
    wait_for_chatgpt_focus 400 || true
    if [ "$1" = "app_xhigh" ]; then
        if ! chatgpt_voice_active && [ -n "$CACHED_START_X" ] && [ -n "$CACHED_START_Y" ]; then
            sleep 0.25
            if tap_chatgpt_xy "$CACHED_START_X" "$CACHED_START_Y"; then
                log_msg "首轮极速点击主页语音入口 (${CACHED_START_X},${CACHED_START_Y})"
                sleep 1.1
                if wait_for_chatgpt_ui 'effort|start' 1000; then
                    if [ -n "$(ui_value effort)" ]; then
                        ensure_voice_slider_xhigh 0
                        return $?
                    fi
                    if [ -n "$(ui_value start)" ]; then
                        log_msg "主页首帧未就绪，使用实时坐标补点开始语音"
                        cache_bounds_point start "$(ui_value start)" >/dev/null 2>&1 || true
                        tap_chatgpt "$(ui_value start)" || return 1
                        sleep 1.0
                        wait_for_chatgpt_ui 'effort' 1200 || { log_msg "补点开始语音后等待强度按钮超时"; return 1; }
                        ensure_voice_slider_xhigh 0
                        return $?
                    fi
                fi
            fi
        fi

        sleep 0.4
        wait_for_chatgpt_ui 'effort|start' 1200 || { log_msg "等待 ChatGPT 主页或语音界面超时"; return 1; }
        if [ -z "$(ui_value effort)" ]; then
            cache_bounds_point start "$(ui_value start)" >/dev/null 2>&1 || true
            tap_chatgpt "$(ui_value start)" || return 1
            sleep 1.0
            wait_for_chatgpt_ui 'effort' 1200 || { log_msg "点击开始语音后等待强度按钮超时"; return 1; }
        fi
        ensure_voice_slider_xhigh 0
        return $?
    fi

    # voice_xhigh（秒开再切）：有缓存直接走闪电快路径，首次则先识别 effort 再闪电切并缓存。
    if [ -n "$CACHED_EFFORT_X" ] && [ -n "$CACHED_EFFORT_Y" ]; then
        sleep 1.0
        ensure_voice_slider_xhigh 1
        return $?
    fi
    sleep 1.0
    wait_for_chatgpt_ui 'effort' 1200 || { log_msg "等待 /voice 强度按钮加载超时"; return 1; }
    ensure_voice_slider_xhigh 0
}

run_xhigh_worker() {
    dump_pid=""
    umask 077
    # 父进程用 $! 发布真实的独立 shell PID；不依赖后台子 shell 的 $$。
    for check in 1 2 3 4 5; do
        xhigh_owned && break
        sleep 0.1
    done
    xhigh_owned || return 1
    trap 'stop_ui_dump; if xhigh_owned && [ -f "$XHIGH_UI_FILE" ]; then : > "$XHIGH_UI_FILE"; fi' EXIT
    trap 'exit 1' INT TERM

    # 等被取代的任务退出并停止它正在跑的 dump，再复用 XML。
    if [ -n "$2" ]; then
        for check in 1 2 3 4 5; do
            xhigh_is_worker "$2" || break
            sleep 0.2
        done
        xhigh_is_worker "$2" && return 1
    fi
    xhigh_owned || return 1

    # 优先走 110ms UiAutomation 实时控件树引擎（不卡动画、强制新建空白会话、无需死坐标缓存）
    if [ -f "$VDISPLAY_DEX" ] && command -v app_process64 >/dev/null 2>&1; then
        : > "$XHIGH_UI_FILE"
        CLASSPATH="$VDISPLAY_DEX" app_process64 /system/bin VDisplayHelper "$1" > "$XHIGH_UI_FILE" 2>&1 &
        dump_pid=$!
        wait "$dump_pid" 2>/dev/null
        rc=$?
        dump_pid=""
        out="$(cat "$XHIGH_UI_FILE" 2>/dev/null || true)"
        if [ "$rc" -eq 0 ]; then
            case "$out" in
                *EFFORT_ALREADY_XHIGH*) log_msg "ChatGPT 语音已在 6 极高（$1）" ;;
                *EFFORT_SWITCHED_XHIGH*|*EFFORT_CONFIRMED_XHIGH*) log_msg "ChatGPT 语音已切换到 6 极高（$1）" ;;
                *MAIN_LOCKED_FALLBACK_VOICE*|*VOICE_LOCKED_SKIP_TAP*) log_msg "未确认亮屏解锁，已安全打开 /voice 并跳过点按" ;;
                *) log_msg "ChatGPT 全屏已完成 6 极高确认（$1）" ;;
            esac
            return 0
        fi
        err_hint="$(printf '%s\n' "$out" | grep -E 'EFFORT_NOT_FOUND|APP_XHIGH_ENTER_TIMEOUT|SLIDER_OPEN_TIMEOUT|MAIN_FLOW_ERROR|SLIDER_READ_PRO' | tail -n 1)"
        log_msg "ChatGPT 全屏未能确认 6 极高（$1${err_hint:+: $err_hint}），停止自动点按"
        return 1
    fi

    if [ "$1" = "app_xhigh" ]; then
        if ! screen_is_unlocked; then
            log_msg "ChatGPT 全屏未确认亮屏解锁，回退 /voice 并跳过自动点按"
            xhigh_owned && launch_voice_link
            return
        fi
        xhigh_owned && am start -a android.intent.action.VIEW -d 'https://chatgpt.com/' com.openai.chatgpt >/dev/null 2>&1 || return 1
    else
        launch_voice_link || return 1
        if ! screen_is_unlocked; then
            log_msg "ChatGPT /voice 未确认亮屏解锁，跳过自动点按"
            return 0
        fi
    fi
    if ! ensure_chatgpt_voice_xhigh "$1"; then
        log_msg "ChatGPT 全屏未能确认 6 极高（$1），停止自动点按"
        return 1
    fi
}

get_screen_density() {
    wm density 2>/dev/null | awk '
        /(Override|Physical) density:[[:space:]]*[0-9]+/ {
            sub(/^.*density:[[:space:]]*/, "")
            sub(/[^0-9].*$/, "")
            d = $0
        }
        END { if (d > 0) print d; else print 560 }
    '
}

vdisplay_is_running() {
    [ -f "$VDISPLAY_PID_FILE" ] || return 1
    vpid="$(cat "$VDISPLAY_PID_FILE" 2>/dev/null)"
    case "$vpid" in ''|0*|*[!0-9]*) return 1 ;; esac
    kill -0 "$vpid" 2>/dev/null || return 1
    case "$(tr '\000' ' ' 2>/dev/null < "/proc/$vpid/cmdline")" in
        *VDisplayHelper*) return 0 ;;
    esac
    return 1
}

stop_vdisplay() {
    if vdisplay_is_running; then
        vpid="$(cat "$VDISPLAY_PID_FILE" 2>/dev/null)"
        : > "$VDISPLAY_STOP_FILE" 2>/dev/null || true
        i=0
        while [ "$i" -lt 15 ]; do
            kill -0 "$vpid" 2>/dev/null || break
            sleep 0.15
            i=$((i + 1))
        done
        if kill -0 "$vpid" 2>/dev/null; then
            kill "$vpid" 2>/dev/null || true
            sleep 0.2
            kill -KILL "$vpid" 2>/dev/null || true
        fi
    fi
    rm -f "$VDISPLAY_PID_FILE" "$VDISPLAY_ID_FILE" "$VDISPLAY_STOP_FILE" "$VDISPLAY_START_FILE"
}

vdisplay_in_grace_period() {
    [ -f "$VDISPLAY_START_FILE" ] || return 1
    start_ts="$(cat "$VDISPLAY_START_FILE" 2>/dev/null)"
    case "$start_ts" in ''|*[!0-9]*) return 1 ;; esac
    now_ts="$(date +%s)"
    age=$((now_ts - start_ts))
    [ "$age" -ge 0 ] && [ "$age" -lt 8 ]
}

launch_chatgpt_vscreen() {
    if vdisplay_is_running; then
        if vdisplay_in_grace_period || ! chatgpt_voice_active; then
            log_msg "锁屏极高正在启动建连中，忽略重复触发信号"
            return 0
        fi
        log_msg "锁屏极高语音通话中，再次触发 -> 自动挂断并释放虚拟屏"
        stop_vdisplay
        return 0
    fi
    if [ ! -f "$VDISPLAY_DEX" ]; then
        log_msg "未找到 $VDISPLAY_DEX，自动回退到 ChatGPT 原生锁屏浮层"
        ensure_assistant_role "com.openai.chatgpt"
        invoke_voice_session >/dev/null 2>&1 || true
        return 0
    fi
    dims="$(get_screen_dims 2>/dev/null || printf '1240 2772')"
    set -- $dims
    vw="${1:-1240}"
    vh="${2:-2772}"
    vdpi="$(get_screen_density 2>/dev/null || printf '560')"
    vmode="$VOICE_XHIGH_MODE"
    [ "$vmode" = "voice_xhigh" ] || vmode="app_xhigh"
    rm -f "$VDISPLAY_STOP_FILE" "$VDISPLAY_ID_FILE"
    date +%s > "$VDISPLAY_START_FILE"
    log_msg "拉起免解锁虚拟屏 ChatGPT 6 极高 (${vw}x${vh}@${vdpi}, mode=${vmode})"
    CLASSPATH="$VDISPLAY_DEX" nohup app_process64 /system/bin VDisplayHelper vscreen \
        "$vmode" "$vw" "$vh" "$vdpi" "$VDISPLAY_ID_FILE" "$VDISPLAY_STOP_FILE" \
        </dev/null > "$VDISPLAY_LOG_FILE" 2>&1 &
    printf '%s\n' "$!" > "$VDISPLAY_PID_FILE"
}

launch_target() {
    target="$1"
    stop_xhigh_worker
    if [ "$target" != "chatgpt_vscreen" ] && vdisplay_is_running; then
        stop_vdisplay
    fi
    case "$target" in
        chatgpt_vscreen)
            launch_chatgpt_vscreen
            ;;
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
            case "$VOICE_XHIGH_MODE" in
                off) launch_voice_link ;;
                *)
                    nohup sh "$SCRIPT_PATH" _xhigh "$VOICE_XHIGH_MODE" "$previous_xhigh_pid" \
                        </dev/null >/dev/null 2>&1 &
                    printf '%s\n' "$!" > "$XHIGH_PID_FILE"
                    ;;
            esac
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
    log_msg "守护进程已启动 (PID=$$, UID=$(id -u), WAKEUP_UID=${WAKEUP_UID:-unknown}, V=${VOICE_UNLOCKED_TARGET}/${VOICE_LOCKED_TARGET}, P=${POWER_UNLOCKED_TARGET}/${POWER_LOCKED_TARGET})"

    LAST_TRIGGER_EPOCH=0
    LAST_WAKE_MARKER=0

    cleanup() {
        trap - INT TERM EXIT
        log_msg "守护进程停止 (PID=$$)"
        rm -f "$PID_FILE"
        exit 0
    }
    trap cleanup INT TERM EXIT

    while true; do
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
                diff_trig=$((now - LAST_TRIGGER_EPOCH))
                if [ "$diff_trig" -ge "$DEBOUNCE_SEC" ] || [ "$diff_trig" -lt 0 ]; then
                    load_conf
                    resolve_route_target "$source_kind"
                    chosen_target="$RESOLVED_TARGET"
                    if [ "$chosen_target" != "off" ] && [ -n "$chosen_target" ]; then
                        LAST_TRIGGER_EPOCH="$now"
                        route_tag="$matched"
                        if [ "$ROUTE_SCREEN_STATE" != "any" ]; then
                            route_tag="${matched}:${ROUTE_SCREEN_STATE}"
                        fi
                        trigger_handoff "$route_tag" "$chosen_target"
                        # 转发完成后刷新防抖基准，防止同一次唤醒的次级 logcat 延迟 2 秒造成二次误触发
                        LAST_TRIGGER_EPOCH="$(date +%s)"
                    fi
                fi
            fi
        done
        log_msg "logcat 监听断开，1 秒后自动重连"
        sleep 1
    done
}

stop_daemon() {
    if is_running; then
        pid="$(cat "$PID_FILE")"
        pkill -P "$pid" 2>/dev/null || true
        kill "$pid" 2>/dev/null || true
        stop_xhigh_worker
        stop_vdisplay
        sleep 0.2
        rm -f "$PID_FILE"
        echo "STOPPED (pid=$pid)"
    else
        stop_xhigh_worker
        stop_vdisplay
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
        echo "STATUS=RUNNING pid=$(cat "$PID_FILE") voice=$VOICE_UNLOCKED_TARGET power=$POWER_UNLOCKED_TARGET delay=${HANDOFF_DELAY}s"
    else
        echo "STATUS=STOPPED voice=$VOICE_UNLOCKED_TARGET power=$POWER_UNLOCKED_TARGET delay=${HANDOFF_DELAY}s"
    fi
    echo "ROUTES voice_unlocked=$VOICE_UNLOCKED_TARGET voice_locked=$VOICE_LOCKED_TARGET power_unlocked=$POWER_UNLOCKED_TARGET power_locked=$POWER_LOCKED_TARGET"
    echo "VOICE_XHIGH_MODE=$VOICE_XHIGH_MODE"
    if vdisplay_is_running; then
        echo "VDISPLAY=ACTIVE pid=$(cat "$VDISPLAY_PID_FILE" 2>/dev/null) display=$(cat "$VDISPLAY_ID_FILE" 2>/dev/null)"
    else
        echo "VDISPLAY=IDLE"
    fi
    echo "WAKEUP_UID=$(get_wakeup_uid)"
    echo "--- RECENT LOG ---"
    tail -n 12 "$LOG_FILE" 2>/dev/null || echo "(no logs yet)"
}

load_conf
case "${1:-status}" in
    _xhigh)  run_xhigh_worker "$2" "${3:-}" ;;
    _daemon) run_daemon ;;
    start)   start_daemon ;;
    stop)    stop_daemon ;;
    stop-vdisplay)
        stop_vdisplay
        echo "VDISPLAY_STOPPED"
        ;;
    restart) start_daemon ;;
    status)  show_status ;;
    test-xhigh)
        log_msg "手动测试 ChatGPT 全屏思考强度 ($VOICE_XHIGH_MODE)"
        trigger_handoff "manual_xhigh_test" "chatgpt_voice"
        echo "TEST_DONE (target=chatgpt_voice mode=$VOICE_XHIGH_MODE)"
        ;;
    test)
        test_entry="${2:-voice}"
        test_scene="${3:-}"
        case "$test_entry:$test_scene" in
            voice:unlocked) test_target="$VOICE_UNLOCKED_TARGET" ;;
            voice:locked)   test_target="$VOICE_LOCKED_TARGET" ;;
            power:unlocked) test_target="$POWER_UNLOCKED_TARGET" ;;
            power:locked)   test_target="$POWER_LOCKED_TARGET" ;;
            voice:)         resolve_route_target voice; test_target="$RESOLVED_TARGET" ;;
            power:)         resolve_route_target power; test_target="$RESOLVED_TARGET" ;;
            *)              test_target="$(normalize_target "$test_entry" "$VOICE_UNLOCKED_TARGET")" ;;
        esac
        log_msg "手动测试触发 (entry=$test_entry scene=${test_scene:-auto} target=$test_target)"
        trigger_handoff "manual_test" "$test_target"
        echo "TEST_DONE (target=$test_target)"
        ;;
    set-route)
        entry="${2:-}"
        scene="${3:-}"
        raw_target="${4:-}"
        case "$raw_target" in
            chatgpt_session|gemini_session|gemini|chatgpt_voice|chatgpt_vscreen|off)
                norm_target="$(normalize_target "$raw_target" off)"
                ;;
            *)
                echo "用法: sh $SCRIPT_PATH set-route <voice|power> <unlocked|locked> <chatgpt_session|gemini_session|chatgpt_voice|chatgpt_vscreen|off>" >&2
                exit 2
                ;;
        esac
        case "$entry:$scene" in
            voice:unlocked) VOICE_UNLOCKED_TARGET="$norm_target" ;;
            voice:locked)   VOICE_LOCKED_TARGET="$norm_target" ;;
            power:unlocked) POWER_UNLOCKED_TARGET="$norm_target" ;;
            power:locked)   POWER_LOCKED_TARGET="$norm_target" ;;
            *)
                echo "用法: sh $SCRIPT_PATH set-route <voice|power> <unlocked|locked> <chatgpt_session|gemini_session|chatgpt_voice|off>" >&2
                exit 2
                ;;
        esac
        save_conf || exit 1
        case "$norm_target" in
            chatgpt_session) ensure_assistant_role "com.openai.chatgpt" ;;
            gemini_session)  ensure_assistant_role "com.google.android.googlequicksearchbox" ;;
        esac
        echo "CONFIG_SAVED: route=${entry}_${scene}=${norm_target}"
        ;;
    set-voice)
        norm_target="$(normalize_target "${2:-chatgpt_session}" chatgpt_session)"
        VOICE_UNLOCKED_TARGET="$norm_target"
        VOICE_LOCKED_TARGET="$norm_target"
        save_conf
        case "$norm_target" in
            chatgpt_session) ensure_assistant_role "com.openai.chatgpt" ;;
            gemini_session)  ensure_assistant_role "com.google.android.googlequicksearchbox" ;;
        esac
        echo "CONFIG_SAVED: voice=$VOICE_UNLOCKED_TARGET/$VOICE_LOCKED_TARGET power=$POWER_UNLOCKED_TARGET/$POWER_LOCKED_TARGET delay=$HANDOFF_DELAY"
        ;;
    set-power-target)
        norm_target="$(normalize_target "${2:-gemini_session}" gemini_session)"
        POWER_UNLOCKED_TARGET="$norm_target"
        POWER_LOCKED_TARGET="$norm_target"
        save_conf
        echo "CONFIG_SAVED: voice=$VOICE_UNLOCKED_TARGET/$VOICE_LOCKED_TARGET power=$POWER_UNLOCKED_TARGET/$POWER_LOCKED_TARGET delay=$HANDOFF_DELAY"
        ;;
    set-delay)
        HANDOFF_DELAY="${2:-0.25}"
        save_conf
        echo "CONFIG_SAVED: voice=$VOICE_UNLOCKED_TARGET/$VOICE_LOCKED_TARGET power=$POWER_UNLOCKED_TARGET/$POWER_LOCKED_TARGET delay=$HANDOFF_DELAY"
        ;;
    set-xhigh)
        case "${2:-}" in
            app_xhigh|voice_xhigh|off) VOICE_XHIGH_MODE="$2" ;;
            *) echo "用法: sh $SCRIPT_PATH set-xhigh <app_xhigh|voice_xhigh|off>" >&2; exit 2 ;;
        esac
        save_conf || exit 1
        echo "CONFIG_SAVED: VOICE_XHIGH_MODE=$VOICE_XHIGH_MODE"
        ;;
    # 保留旧命令兼容
    set-mode)
        norm_target="$(normalize_target "${2:-chatgpt_session}" chatgpt_session)"
        VOICE_UNLOCKED_TARGET="$norm_target"
        VOICE_LOCKED_TARGET="$norm_target"
        [ -n "${3:-}" ] && HANDOFF_DELAY="$3"
        save_conf
        echo "CONFIG_SAVED: voice=$VOICE_UNLOCKED_TARGET/$VOICE_LOCKED_TARGET power=$POWER_UNLOCKED_TARGET/$POWER_LOCKED_TARGET delay=$HANDOFF_DELAY"
        ;;
    set-power)
        if [ "${2:-1}" = "0" ]; then
            POWER_UNLOCKED_TARGET="off"
            POWER_LOCKED_TARGET="off"
        else
            [ "$POWER_UNLOCKED_TARGET" = "off" ] && POWER_UNLOCKED_TARGET="$VOICE_UNLOCKED_TARGET"
            [ "$POWER_LOCKED_TARGET" = "off" ] && POWER_LOCKED_TARGET="$VOICE_LOCKED_TARGET"
        fi
        save_conf
        echo "CONFIG_SAVED: voice=$VOICE_UNLOCKED_TARGET/$VOICE_LOCKED_TARGET power=$POWER_UNLOCKED_TARGET/$POWER_LOCKED_TARGET delay=$HANDOFF_DELAY"
        ;;
    *)
        echo "用法: sh $SCRIPT_PATH {start|stop|restart|status|test [voice|power [unlocked|locked]]|test-xhigh|set-route <voice|power> <unlocked|locked> <target>|set-xhigh <app_xhigh|voice_xhigh|off>|set-voice <target>|set-power-target <target>|set-delay <sec>}"
        ;;
esac
