#!/bin/sh
set -eu
cd "$(dirname "$0")/.."

work_dir=$(mktemp -d)
trap 'rm -rf -- "$work_dir"' EXIT
trap 'exit 1' INT TERM
# 载入生产函数，用临时路径和替身执行 Android 专用命令。
eval "$(sed '/^# CLI$/,$d' breeno2chatgpt.sh)"
STATE_DIR=$work_dir
CONF_FILE=$work_dir/config
VDISPLAY_STATE_FILE=$work_dir/vdisplay.state
VDISPLAY_STOP_FILE=$work_dir/vdisplay.stop
LOG_FILE=$work_dir/log

fail() { printf 'FAIL: %s\n' "$*" >&2; exit 1; }
assert_equal() { [ "$1" = "$2" ] || fail "expected [$2], got [$1]"; }
reject() { if "$@"; then fail "unexpected success: $*"; fi; }

cat > "$CONF_FILE" <<EOF
IGNORED=\$(touch "$work_dir/injected")
LOG_FILE="$work_dir/injected"
POWER_TARGET='\$(touch "$work_dir/injected")'
HANDOFF_DELAY="0.20; touch $work_dir/injected"
VOICE_UNLOCKED_TARGET='gemini_session'
VOICE_LOCKED_TARGET="chatgpt_vscreen"
VOICE_XHIGH_MODE=\`touch "$work_dir/injected"\`
EOF
load_conf
[ ! -e "$work_dir/injected" ] || fail "config executed"
assert_equal "$LOG_FILE" "$work_dir/log"
assert_equal "$VOICE_UNLOCKED_TARGET/$VOICE_LOCKED_TARGET/$POWER_UNLOCKED_TARGET/$HANDOFF_DELAY/$VOICE_XHIGH_MODE" \
    gemini_session/chatgpt_vscreen/chatgpt_voice/0.25/app_xhigh
for delay in 0.05 0.09 0.10 1.99 2.00; do valid_delay "$delay" || fail "rejected delay $delay"; done
for delay in 0.04 2.01 1 1e0 -0.10 '0.25 ' '0.100' '0.25;false'; do reject valid_delay "$delay"; done
before=$(cat "$CONF_FILE")
reject configure set-delay '2.01' 2>/dev/null
reject configure set-mode chatgpt_voice '0.04' 2>/dev/null
assert_equal "$(cat "$CONF_FILE")" "$before"
configure set-delay 0.10 >/dev/null
load_conf
assert_equal "$HANDOFF_DELAY" 0.10

printf 'LAUNCH_MODE="gemini"\nINTERCEPT_POWER_LONG_PRESS=0\n' > "$CONF_FILE"
load_conf
assert_equal "$VOICE_UNLOCKED_TARGET/$VOICE_LOCKED_TARGET/$POWER_UNLOCKED_TARGET/$POWER_LOCKED_TARGET" \
    gemini_session/gemini_session/off/off
printf "VOICE_TARGET='chatgpt_voice'\nPOWER_TARGET=\"gemini_session\"\nHANDOFF_DELAY=0.15" > "$CONF_FILE"
load_conf
assert_equal "$VOICE_UNLOCKED_TARGET/$VOICE_LOCKED_TARGET/$POWER_UNLOCKED_TARGET/$POWER_LOCKED_TARGET/$HANDOFF_DELAY" \
    chatgpt_voice/chatgpt_session/gemini_session/gemini_session/0.15

cmd() { fail "unexpected device command: $*"; }
configure set-route voice locked chatgpt_voice >/dev/null
configure set-route voice unlocked chatgpt_vscreen >/dev/null
configure set-route power unlocked off >/dev/null
configure set-route power locked gemini_session >/dev/null
load_conf
dumpsys() {
    case "$3" in
        power) printf ' mWakefulness=%s\n Display Power: state=ON\n' "$wakefulness" ;;
        trust) printf ' User (current): deviceLocked=0\n Other: deviceLocked=1\n' ;;
        window) printf ' KeyguardServiceDelegate:\n  showing=%s\n OtherDelegate:\n  showing=true\n' "$showing" ;;
    esac
}
wakefulness=Awake showing=false
resolve_route_target voice
assert_equal "$RESOLVED_TARGET:$ROUTE_SCREEN_STATE" chatgpt_vscreen:unlocked
resolve_route_target power
assert_equal "$RESOLVED_TARGET:$ROUTE_SCREEN_STATE" off:unlocked
showing=true
resolve_route_target voice
assert_equal "$RESOLVED_TARGET:$ROUTE_SCREEN_STATE" chatgpt_voice:locked
resolve_route_target power
assert_equal "$RESOLVED_TARGET:$ROUTE_SCREEN_STATE" gemini_session:locked
showing=false wakefulness=Asleep
reject screen_is_unlocked

WAKEUP_UID=10123 LOGCAT_SINCE='12-04 12:34:56.250'
LAST_TRIGGER_EPOCH=0 LAST_WAKE_MARKER=0 clock=100
monotonic_seconds() { printf '%s\n' "$clock"; }
line() { printf '12-04 12:34:56.%s  %s  530  532 I %s\n' "$1" "$2" "$3"; }
event() {
    match_log_event "$(line "${4:-450}" "$1" "$2")" || fail "unmatched event: $2"
    assert_equal "$matched:$source_kind" "$3"
}
theme="ActivityTaskManager: Pkg=com.heytap.speechassist LaunchedFromPackage=$WAKEUP_PKG"
uid='ActivityTaskManager: START com.heytap.speechassist from uid 10123 result 0'
marker="ActivityManager: START $WAKEUP_PKG wake marker"
speech='ActivityManager: ACTIVATE_SPEECH_ASSIST cmp=com.heytap.speechassist/.core.SpeechService'
long='KEYLOG_SinglePowerKeyMonitor: Detect long press KEYCODE_POWER'
event 1000 "$theme" voice_atm_theme:voice
event system "$uid" voice_atm_uid:voice
reject match_log_event "$(line 450 10123 "$marker")"
event 1000 "$speech" voice_speech_service:voice
LAST_WAKE_MARKER=0
event 1000 "$speech callingPackage: android" power_speech_service:power
event 1000 "$long" power_long_press:power
event 1000 'PowerManagerService: PowerKey:onLongPress' power_long_press:power
reject match_log_event "$(line 450 10301 "$marker")"
reject match_log_event "$(line 450 1000 "$speech callingPackage: com.android.launcher")"
reject match_log_event "$(line 450 1000 "$speech callingPackage: android.fake")"
reject match_log_event "$(line 450 1000 'ActivityTaskManager: START com.heytap.speechassist from uid 10090 result 0')"
for event_text in "$theme" "$uid" "$speech callingPackage: android" "$long"; do
    reject match_log_event "$(line 450 10301 "$event_text")"
    reject match_log_event "$(line 450 10123 "$event_text")"
    reject match_log_event "$(line 249 1000 "$event_text")"
    reject match_log_event "$(line 250 1000 "$event_text")"
done
reject match_log_event "$(line 450 1000 "${long#*:}")"
WAKEUP_UID=
reject match_log_event "$(line 450 10301 "$marker")"
reject match_log_event "$(line 450 1000 "$uid")"
WAKEUP_UID=10123
echo "PASS: safe config, legacy migration, 4 routes, five trusted log rules, spoofing/replay/manual launches"

handoffs=0
trigger_handoff() { handoffs=$((handoffs + 1)); clock=$((clock + 2)); }
showing=true wakefulness=Awake
process_log_event "$(line 450 1000 "$long")"
assert_equal "$(cat "$STATE_DIR/last_trigger.ts"):$LAST_WAKE_MARKER:$handoffs" 102:0:1
LAST_TRIGGER_EPOCH=0
load_debounce
clock=104
process_log_event "$(line 451 1000 "$long")"
assert_equal "$handoffs" 1
clock=105
process_log_event "$(line 452 1000 "$long")"
assert_equal "$handoffs" 2
echo "PASS: debounce persists from handoff completion across reconnect"

is_running() { return 1; }
is_helper_process() { [ "$1:$2" = 445:vscreen ]; }
log_msg() { :; }
get_wakeup_uid() { echo 10123; }
helper_available() { return 1; }
launch_chatgpt_session() { fallback=1; }
clock_epoch=$(date +%s)
date() { [ "$*" = +%s ] && printf '%s\n' "$clock_epoch"; }
write_state() {
    atomic_write "$VDISPLAY_STATE_FILE" "STATE=$1
PID=445
DISPLAY=$2
STARTED=$((clock_epoch - $3))
REASON=fixture"
}
write_state STARTING 0 7
stop_vdisplay() { stopped=1; }
stopped=0
launch_chatgpt_vscreen
assert_equal "$stopped" 0
assert_equal "$(show_status | awk '/^VDISPLAY=/ {print}')" 'VDISPLAY=STARTING pid=445 display=0'
write_state STARTING 0 8
launch_chatgpt_vscreen
assert_equal "$stopped" 1
write_state ACTIVE 19 2
stopped=0
launch_chatgpt_vscreen
assert_equal "$stopped" 1
assert_equal "$(show_status | awk '/^VDISPLAY=/ {print}')" 'VDISPLAY=ACTIVE pid=445 display=19'
write_state ENDED 19 9
assert_equal "$(show_status | awk '/^VDISPLAY=/ {print}')" VDISPLAY=IDLE
fallback=0
launch_chatgpt_vscreen
assert_equal "$fallback" 1
echo "PASS: virtual display state, startup grace, repeat-to-stop, fallback"

# Linux 的真实 flock、/proc 和 FIFO 配合替身 logcat 验证 CLI 生命周期。
if [ "$(uname -s)" = Linux ] && command -v flock >/dev/null 2>&1; then
    (
        test_root=$work_dir/cli
        mkdir -p "$test_root/bin"
        daemon_script=$test_root/breeno2chatgpt.sh
        sed -e "s|/data/local/tmp/|$test_root/|g" breeno2chatgpt.sh > "$daemon_script"
        cat > "$test_root/bin/logcat" <<'EOF'
#!/bin/sh
printf '%s\n' "$*" > "$LOGCAT_CAPTURE"
exec sleep 60
EOF
        cat > "$test_root/bin/cmd" <<'EOF'
#!/bin/sh
case "$1:$2" in
    package:list) printf 'package:com.oplus.ovoicemanager.wakeup uid:10123\n' ;;
    role:add-role-holder)
        if [ "${MOCK_DENY_ROLE:-0}" = 0 ]; then printf '%s\n' "$6" > "$ROLE_FIXTURE"; fi ;;
    role:get-role-holders) if [ -f "$ROLE_FIXTURE" ]; then cat "$ROLE_FIXTURE"; fi ;;
    *) exit 1 ;;
esac
EOF
        cat > "$test_root/bin/service" <<'EOF'
#!/bin/sh
printf '%s\n' "$*" >> "$SERVICE_CAPTURE"
echo 'Result: Parcel(00000000 00000001)'
EOF
        cat > "$test_root/bin/am" <<'EOF'
#!/bin/sh
printf '%s\n' "$*" >> "$AM_CAPTURE"
EOF
        chmod +x "$test_root/bin/"*
        PATH=$test_root/bin:$PATH LOGCAT_CAPTURE=$test_root/logcat.args
        ROLE_FIXTURE=$test_root/role SERVICE_CAPTURE=$test_root/service.args AM_CAPTURE=$test_root/am.args
        export PATH LOGCAT_CAPTURE ROLE_FIXTURE SERVICE_CAPTURE AM_CAPTURE
        trap 'sh "$daemon_script" stop >/dev/null 2>&1 || :' EXIT
        sh "$daemon_script" start | grep -q '^STARTED '
        old_pid=$(cat "$test_root/breeno2chatgpt.pid")
        for wait_try in 1 2 3 4 5 6 7 8 9 10; do
            [ -s "$LOGCAT_CAPTURE" ] && break
            sleep 0.1
        done
        grep -Eq '^-b system -b main -v uid -T [0-9-]+ [0-9:]+\.000 ' "$LOGCAT_CAPTURE"
        sh "$daemon_script" set-route voice locked chatgpt_voice > "$test_root/set-route.out" &
        config_one=$!
        sh "$daemon_script" set-route power unlocked gemini_session > "$test_root/set-route-power.out" &
        config_two=$!
        wait "$config_one"
        wait "$config_two"
        sh "$daemon_script" status | grep -q '^ROUTES .*voice_locked=chatgpt_voice power_unlocked=gemini_session '
        sh "$daemon_script" restart | grep -q '^STARTED '
        new_pid=$(cat "$test_root/breeno2chatgpt.pid")
        [ "$old_pid" != "$new_pid" ]
        sh "$daemon_script" stop | grep -q '^STOPPED '
        [ ! -e "$test_root/breeno2chatgpt.pid" ]
        sh "$daemon_script" status | grep -q '^STATUS=STOPPED '
        sh "$daemon_script" test chatgpt_session | grep -q '^TEST_DONE '
        assert_equal "$(cat "$SERVICE_CAPTURE")" 'call voiceinteraction 3 null i32 0 i32 4 i32 -1'
        assert_equal "$(cat "$ROLE_FIXTURE")" 'com.openai.chatgpt'
        printf '%s\n' com.other.assistant > "$ROLE_FIXTURE"
        MOCK_DENY_ROLE=1 sh "$daemon_script" test chatgpt_session | grep -q '^TEST_DONE '
        assert_equal "$(wc -l < "$SERVICE_CAPTURE" | tr -d ' ')" 1
        grep -q 'https://chatgpt.com/voice' "$AM_CAPTURE"
    )
    echo "PASS: CLI lifecycle, logcat ownership, concurrent config, verified assistant role and flags=4"
fi
