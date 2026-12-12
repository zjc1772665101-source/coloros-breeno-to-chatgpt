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
assert_equal "$(normalize_target dot_call off)" dot_call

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
configure set-voice chatgpt_voice >/dev/null
assert_equal "$VOICE_UNLOCKED_TARGET/$VOICE_LOCKED_TARGET" chatgpt_voice/chatgpt_session
configure set-mode chatgpt_vscreen 0.20 >/dev/null
assert_equal "$VOICE_UNLOCKED_TARGET/$VOICE_LOCKED_TARGET/$HANDOFF_DELAY" chatgpt_vscreen/chatgpt_vscreen/0.20
for entry in voice power; do
    for scene in unlocked locked; do
        configure set-route "$entry" "$scene" dot_call >/dev/null
    done
done
load_conf
assert_equal "$VOICE_UNLOCKED_TARGET/$VOICE_LOCKED_TARGET/$POWER_UNLOCKED_TARGET/$POWER_LOCKED_TARGET" \
    dot_call/dot_call/dot_call/dot_call

printf 'LAUNCH_MODE="gemini"\nINTERCEPT_POWER_LONG_PRESS=0\n' > "$CONF_FILE"
load_conf
assert_equal "$VOICE_UNLOCKED_TARGET/$VOICE_LOCKED_TARGET/$POWER_UNLOCKED_TARGET/$POWER_LOCKED_TARGET" \
    gemini_session/gemini_session/off/off
printf "VOICE_TARGET='chatgpt_voice'\nPOWER_TARGET=\"gemini_session\"\nHANDOFF_DELAY=0.15" > "$CONF_FILE"
load_conf
assert_equal "$VOICE_UNLOCKED_TARGET/$VOICE_LOCKED_TARGET/$POWER_UNLOCKED_TARGET/$POWER_LOCKED_TARGET/$HANDOFF_DELAY" \
    chatgpt_voice/chatgpt_session/gemini_session/gemini_session/0.15

cmd() { fail "unexpected device command: $*"; }
timeout() {
    if [ "$1" = -k ]; then shift 2; fi
    shift
    "$@"
}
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
LAST_WAKE_MARKER=0 POWER_PASSTHROUGH_UNTIL=0 clock=100
load_debounce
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
TMPDIR=/nonexistent event 1000 "$theme" voice_atm_theme:voice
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
reject match_log_event "12-04 12:34:55.999 1000 530 532 I $theme"
reject match_log_event "12-03 23:59:59.999 1000 530 532 I $theme"
LOGCAT_SINCE='12-31 23:59:59.900'
match_log_event "01-01 00:00:00.001 1000 530 532 I $theme" || fail "Jan rollover"
LOGCAT_SINCE='01-01 00:00:00.001'
reject match_log_event "12-31 23:59:59.999 1000 530 532 I $theme"
LOGCAT_SINCE='12-04 12:34:56.250'
WAKEUP_UID=
reject match_log_event "$(line 450 10301 "$marker")"
reject match_log_event "$(line 450 1000 "$uid")"
WAKEUP_UID=10123
echo "PASS: safe config, legacy migration, 4 routes, five trusted log rules, spoofing/replay/manual launches"

handoffs=0
trigger_handoff() { handoffs=$((handoffs + 1)); last_handoff=$1; }
showing=true wakefulness=Awake
process_log_event "$(line 450 1000 "$long")"
process_log_event "$(line 451 1000 "$theme")"
assert_equal "$(cat "$STATE_DIR/last_trigger.power.ts"):$(cat "$STATE_DIR/last_trigger.voice.ts"):$handoffs" 100:100:2
load_debounce
clock=102
process_log_event "$(line 451 1000 "$long")"
process_log_event "$(line 451 1000 "$theme")"
assert_equal "$handoffs" 2
clock=103
process_log_event "$(line 452 1000 "$long")"
assert_equal "$handoffs" 3
showing=false clock=110
reject match_log_event "$(line 450 10123 "$marker")"
process_log_event "$(line 450 1000 "$long")"
assert_equal "$LAST_WAKE_MARKER:$POWER_PASSTHROUGH_UNTIL:$handoffs" 0:112:3
clock=111
process_log_event "$(line 450 10123 "$marker")"
process_log_event "$(line 450 1000 "$speech callingPackage: android")"
assert_equal "$LAST_WAKE_MARKER:$handoffs" 0:3
process_log_event "$(line 450 1000 "$theme")"
assert_equal "$last_handoff:$handoffs" voice_atm_theme:unlocked:4
echo "PASS: debounce persists from handoff completion across reconnect"

(
    kill() { [ "$*" = "-0 445" ]; }
    ps() {
        assert_equal "$COLUMNS" 4096
        if [ "$1" = -w ]; then
            [ "${fallback_ps:-0}" = 0 ] || return 1
            shift
        else
            [ "${fallback_ps:-0}" = 1 ] || fail "missing ps -w"
        fi
        assert_equal "$*" "-o args -p 445"
        printf 'COMMAND\n/system/bin/app_process64 /system/bin VDisplayHelper vscreen %0200d\n' 1
    }
    COLUMNS=10
    is_helper_process 445 vscreen || fail "wide ps command was not recognized"
    fallback_ps=1
    is_helper_process 445 vscreen || fail "ps compatibility fallback failed"
)

(
    VDISPLAY_DEX=$work_dir/fixture.dex
    app_process64() { :; }
    : > "$VDISPLAY_DEX"
    reject helper_available
    reject daemon_dex_ready
    printf 'fixture\n' > "$VDISPLAY_DEX"
    helper_available
    daemon_dex_ready
)

is_running() { return 1; }
is_helper_process() { [ "$1:$2" = 445:vscreen ]; }
log_msg() { :; }
get_wakeup_uid() { echo 10123; }
helper_available() { return 1; }
am() { assert_equal "$*" "force-stop com.heytap.speechassist"; }
launch_chatgpt_session() { fallback=1; }
clock_epoch=1000
monotonic_seconds() { printf '%s\n' "$clock_epoch"; }
cmd() { [ "$*" = "role get-role-holders $ASSISTANT_ROLE" ] && echo com.openai.chatgpt; }
write_state() {
    atomic_write "$VDISPLAY_STATE_FILE" "STATE=$1
PID=445
DISPLAY=$2
STARTED=$((clock_epoch - $3))
REASON=${4:-fixture}"
}
(
    write_state STOPPING 19 2
    status=$(show_status)
    assert_equal "$(printf '%s\n' "$status" | awk '/^VDISPLAY=/ {print}')" 'VDISPLAY=STOPPING pid=445 display=19'
    assert_equal "$(printf '%s\n' "$status" | awk '/^VDISPLAY_REASON=/ {print}')" VDISPLAY_REASON=fixture
    assert_equal "$(printf '%s\n' "$status" | awk '/^ASSISTANT_ROLE=/ {print}')" ASSISTANT_ROLE=com.openai.chatgpt
    write_state ENDED 19 9 HANGUP_UNCONFIRMED
    dumpsys() {
        echo 'ACTIVITY MANAGER SERVICES (dumpsys activity services)'
        [ "$active" = 0 ] || echo 'ServiceRecord com.openai.voice.webrtc.VoiceModeForegroundService'
    }
    active=1
    assert_equal "$(stop_vdisplay 2>&1 || :)" VDISPLAY_STOP_UNCONFIRMED
    [ -f "$VDISPLAY_STATE_FILE" ] || fail "unconfirmed state erased"
    active=0
    if stop_vdisplay; then
        assert_equal "$vdisplay_stop_result" VDISPLAY_IDLE
    else
        fail "could not recheck ended voice service"
    fi
    [ ! -e "$VDISPLAY_STATE_FILE" ] || fail "inactive state remains"
    write_state ACTIVE 19 9
    helper_live=1 sleeps=0
    is_helper_process() { [ "$helper_live" = 1 ] && [ "$1:$2" = 445:vscreen ]; }
    sleep() { assert_equal "$1" 0.15; sleeps=$((sleeps + 1)); }
    stop_process() {
        assert_equal "$*" "is_helper_process 445 vscreen 15"
        helper_live=0
    }
    reject stop_vdisplay 2>"$work_dir/stop.err"
    assert_equal "$sleeps:$(cat "$work_dir/stop.err")" 44:VDISPLAY_STOP_UNCONFIRMED
    read_vdisplay_state
    assert_equal "$vstate:$vreason" STOPPING:HANGUP_UNCONFIRMED
)
(
write_state STARTING 0 7
stop_vdisplay() { stopped=1; }
stopped=0
launch_chatgpt_vscreen
assert_equal "$stopped" 0
assert_equal "$(show_status | awk '/^VDISPLAY=/ {print}')" 'VDISPLAY=STARTING pid=445 display=0'
write_state STARTING 0 11
launch_chatgpt_vscreen
assert_equal "$stopped" 0
write_state STARTING 0 12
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
reject launch_chatgpt_vscreen dot_call
assert_equal "$fallback" 0
launch_chatgpt_vscreen
assert_equal "$fallback" 1
write_state ACTIVE 19 3 DOT_LISTENING
stopped=0
launch_chatgpt_vscreen dot_call
assert_equal "$stopped" 1
assert_equal "$(show_status | awk '/^VDISPLAY_REASON=/ {print}')" VDISPLAY_REASON=DOT_LISTENING
write_state ENDED 19 9
)
echo "PASS: virtual display state, startup grace, repeat-to-stop, fallback"

(
    is_helper_process() { [ "$1:$2" = 445:daemon ]; }
    VDISPLAY_STOP_FILE=$work_dir/daemon.stop
    write_state ACTIVE 19 1
    for response_code in 1 124 137; do
        daemon_ctrl() { return "$response_code"; }
        assert_equal "$(stop_vdisplay 2>&1 || :)" VDISPLAY_STOP_UNCONFIRMED
        [ ! -e "$VDISPLAY_STOP_FILE" ] || fail "ambiguous stop wrote a marker"
    done
    daemon_ctrl() { return 2; }
    sleep() { write_state ENDED 20 2; }
    assert_equal "$(stop_vdisplay 2>&1 || :)" VDISPLAY_STOP_UNCONFIRMED
    assert_equal "$(cat "$VDISPLAY_STOP_FILE")" '445:19:999'
)
echo "PASS: DEX size, ambiguous control timeout and generation-scoped stop fallback"

# Linux 的真实 flock、/proc 配合替身 logcat 验证 CLI 生命周期。
if [ "$(uname -s)" = Linux ] && command -v flock >/dev/null 2>&1; then
    (
        test_root=$work_dir/cli
        mkdir -p "$test_root/bin"
        daemon_script=$test_root/breeno2chatgpt.sh
        sed -e "s|/data/local/tmp/|$test_root/|g" breeno2chatgpt.sh > "$daemon_script"
        cat > "$test_root/bin/logcat" <<'EOF'
#!/bin/sh
printf '%s\n' "$*" > "$LOGCAT_CAPTURE"
printf '%s\n' "$TMPDIR" > "$LOGCAT_CAPTURE.tmpdir"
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
if [ -e "/proc/$$/fd/8" ] || [ -e "/proc/$$/fd/9" ]; then exit 99; fi
printf '%s\n' "$*" >> "$AM_CAPTURE"
EOF
        cat > "$test_root/bin/app_process64" <<'EOF'
#!/bin/sh
if [ -e "/proc/$$/fd/8" ] || [ -e "/proc/$$/fd/9" ]; then exit 99; fi
echo "$$" > "$HELPER_CAPTURE"
exec sleep 60
EOF
        chmod +x "$test_root/bin/logcat" "$test_root/bin/cmd" "$test_root/bin/service" "$test_root/bin/am" \
            "$test_root/bin/app_process64"
        PATH=$test_root/bin:$PATH LOGCAT_CAPTURE=$test_root/logcat.args
        ROLE_FIXTURE=$test_root/role SERVICE_CAPTURE=$test_root/service.args AM_CAPTURE=$test_root/am.args
        HELPER_CAPTURE=$test_root/helper.pid
        export PATH LOGCAT_CAPTURE ROLE_FIXTURE SERVICE_CAPTURE AM_CAPTURE HELPER_CAPTURE
        long_args=$(printf '%0150d' 7)
        sh -c 'sleep 0.5; :' "$long_args" &
        args_pid=$!
        COLUMNS=10 process_args "$args_pid" | grep -q "$long_args"
        kill "$args_pid" 2>/dev/null || :
        trap 'sh "$daemon_script" stop >/dev/null 2>&1 || :' EXIT
        TMPDIR=/nonexistent sh "$daemon_script" start | grep -q '^STARTED '
        old_pid=$(cat "$test_root/breeno2chatgpt.pid")
        for wait_try in 1 2 3 4 5 6 7 8 9 10; do
            [ -s "$LOGCAT_CAPTURE" ] && [ -s "$LOGCAT_CAPTURE.tmpdir" ] && break
            sleep 0.1
        done
        grep -Eq '^-b system -b main -v uid -T [0-9-]+ [0-9:]+\.000 ' "$LOGCAT_CAPTURE"
        assert_equal "$(cat "$LOGCAT_CAPTURE.tmpdir")" "$test_root/breeno2chatgpt.state"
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
        : > "$test_root/vdisplay.dex"
        sh "$daemon_script" test chatgpt_vscreen | grep -q '^TEST_DONE '
        [ ! -e "$HELPER_CAPTURE" ] || fail "empty DEX launched app_process64"
        : > "$SERVICE_CAPTURE"
        printf 'fixture\n' > "$test_root/vdisplay.dex"
        sh "$daemon_script" test-xhigh | grep -q '^TEST_DONE '
        for wait_try in 1 2 3 4 5 6 7 8 9 10; do
            [ -s "$HELPER_CAPTURE" ] && break
            sleep 0.1
        done
        helper_pid=$(cat "$HELPER_CAPTURE")
        sh "$daemon_script" stop | grep -q '^STOPPED '
        if kill -0 "$helper_pid" 2>/dev/null; then
            helper_stat=$(ps -o stat= -p "$helper_pid" 2>/dev/null) || helper_stat=
            case "$helper_stat" in
                ''|Z*) ;; # WSL may retain an exited orphan as a zombie until PID 1 reaps it.
                *) fail "timeout left its helper alive ($helper_stat)" ;;
            esac
        fi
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

(
    install_root=$work_dir/install
    mkdir "$install_root"
    export CALLS=$install_root/calls
    old_script=$install_root/breeno2chatgpt.sh
    old_dex=$install_root/vdisplay.dex
    stage=.
    if command -v flock >/dev/null 2>&1; then
        mkdir "$install_root/breeno2chatgpt.state"
        stage="$install_root/breeno2chatgpt.state/install.fixture"
        mkdir "$stage"
    fi
    stage_path=$stage
    if [ "$stage" = . ]; then stage_path=$install_root; fi
    new_script=$stage_path/breeno2chatgpt.sh.new
    new_dex=$stage_path/vdisplay.dex.new
    cat > "$old_script" <<'EOF'
#!/bin/sh
[ ! -e "/proc/$$/fd/7" ] || exit 90
printf 'old:%s\n' "$1" >> "$CALLS"
[ "$1" != stop ]
EOF
    printf 'old dex\n' > "$old_dex"
    printf 'new dex\n' > "$new_dex"
    printf 'if (\n' > "$new_script"
    reject sh scripts/install-remote.sh "$install_root" "$stage" 2>/dev/null
    [ ! -e "$CALLS" ] || fail "stopped old daemon with an invalid staged script"
    stage_script() {
        cat > "$new_script" <<'EOF'
#!/bin/sh
[ ! -e "/proc/$$/fd/7" ] || exit 90
printf 'new:%s\n' "$1" >> "$CALLS"
case "$1" in
    restart) [ "${FAIL_START:-0}" = 0 ] ;;
    status) printf 'STATUS=%s voice=chatgpt_voice\n' "${RUN_STATUS:-RUNNING}" ;;
esac
EOF
    }
    stage_script
    FAIL_START=1 reject sh scripts/install-remote.sh "$install_root" "$stage" >/dev/null 2>&1
    assert_equal "$(cat "$old_dex")" 'old dex'
    cmp "$old_script" "$old_script.bak"
    assert_equal "$(tail -n 1 "$CALLS")" old:restart
    stage_script
    printf 'new dex\n' > "$new_dex"
    RUN_STATUS=STOPPED reject sh scripts/install-remote.sh "$install_root" "$stage" >/dev/null 2>&1
    cmp "$old_dex" "$old_dex.bak"
    assert_equal "$(tail -n 1 "$CALLS")" old:restart
    stage_script
    printf 'new dex\n' > "$new_dex"
    receipt=$(sh scripts/install-remote.sh "$install_root" "$stage" 2>&1)
    printf '%s\n' "$receipt" | grep -q '旧版本停止失败'
    printf '%s\n' "$receipt" | grep -q '^STATUS=RUNNING '
    assert_equal "$(cat "$old_dex")" 'new dex'
    assert_equal "$(cat "$old_dex.bak")" 'old dex'
    if [ "$stage" != . ]; then [ ! -d "$stage" ] || fail "successful staging directory was retained"; fi
)
echo "PASS: installer validates staging, keeps backups, continues after old stop failure and rolls back failed readiness"

(
    repair_root=$work_dir/vis-repair
    mkdir -p "$repair_root"
    settings_log=$repair_root/settings.log
    calls_file=$repair_root/service_calls
    printf '0\n' > "$calls_file"
    cmd() {
        if [ "$1" = role ] && [ "$2" = get-role-holders ]; then
            printf 'com.google.android.googlequicksearchbox\n'
            return 0
        fi
        fail "unexpected cmd: $*"
    }
    pm() {
        cat <<'EOF'
1 services found:
  Service #0:
    ServiceInfo:
      name=com.google.android.voiceinteraction.GsaVoiceInteractionService
      packageName=com.google.android.googlequicksearchbox
      enabled=true exported=true
      permission=android.permission.BIND_VOICE_INTERACTION
      ApplicationInfo:
        name=com.google.android.apps.gsa.binaries.velvet.app.VelvetMultiprocessRoot_Application
        packageName=com.google.android.googlequicksearchbox
EOF
    }
    settings() {
        printf '%s\n' "$*" >> "$settings_log"
        return 0
    }
    sleep() { :; }
    service() {
        n=$(cat "$calls_file")
        n=$((n + 1))
        printf '%s\n' "$n" > "$calls_file"
        if [ "$n" -lt 3 ]; then
            printf 'Result: Parcel(00000000 00000000)\n'
        else
            printf 'Result: Parcel(00000000 00000001)\n'
        fi
    }
    assert_equal "$(resolve_voice_interaction_component com.google.android.googlequicksearchbox)" \
        'com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService'
    invoke_voice_session com.google.android.googlequicksearchbox
    assert_equal "$(cat "$calls_file")" 3
    grep -Fxq 'put secure voice_interaction_service com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService' "$settings_log"
)
echo "PASS: invoke_voice_session repairs empty voice_interaction_service and retries until ready"
