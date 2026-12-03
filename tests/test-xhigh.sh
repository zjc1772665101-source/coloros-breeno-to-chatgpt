#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
# 载入生产函数，跳过 Android CLI 分派。
eval "$(sed '/^load_conf$/,$d' breeno2chatgpt.sh)"

fail() { printf 'FAIL: %s\n' "$*" >&2; exit 1; }
assert_equal() { [ "$1" = "$2" ] || fail "expected [$2], got [$1]"; }

# 按实机提供的控件属性和 1240×2772 bounds 重建单行 dump，覆盖其他包同名节点。
home_xml='<?xml version="1.0" encoding="UTF-8" standalone="yes" ?><hierarchy rotation="0"><node index="0" text="" class="android.view.View" package="com.openai.chatgpt" content-desc="" enabled="true" bounds="[0,0][1240,2772]"><node index="0" text="" package="com.other" content-desc="开始语音对话" bounds="[0,0][80,80]"/><node index="1" text="" class="android.widget.Button" package="com.openai.chatgpt" content-desc="开始语音对话" enabled="true" bounds="[901,73][995,167]"/></node></hierarchy>'
slider_xml='<?xml version="1.0" encoding="UTF-8" standalone="yes" ?><hierarchy rotation="0"><node index="0" text="" class="android.view.View" package="com.openai.chatgpt" content-desc="关闭" enabled="true" bounds="[0,0][1240,2772]"><node index="0" text="6 Pro" class="android.widget.TextView" package="com.openai.chatgpt" content-desc="" enabled="true" bounds="[520,2210][720,2300]"/><node index="1" text="" class="android.widget.SeekBar" package="com.openai.chatgpt" content-desc="调整智能级别" enabled="true" bounds="[165,2360][1075,2570]"/></node></hierarchy>'
dashboard_xml='<hierarchy rotation="0"><node index="0" text="" class="android.widget.Button" package="com.openai.chatgpt" content-desc="Adjust effort. Selected Extra High." enabled="true" bounds="[820,2480][920,2580]"/></hierarchy>'

home="$(printf '%s\n' "$home_xml" | parse_chatgpt_ui /dev/stdin)"
ui_nodes="$home"
assert_equal "$(point_in_bounds "$(ui_value start)")" '948 120'
ui_nodes="$(printf '%s\n' "$home_xml" | sed 's/\[901,73\]\[995,167\]/[1067,73][1161,167]/' | parse_chatgpt_ui /dev/stdin)"
assert_equal "$(point_in_bounds "$(ui_value start)")" '1114 120'

ui_nodes="$(printf '%s\n' "$slider_xml" | parse_chatgpt_ui /dev/stdin)"
assert_equal "$(ui_value selected)" pro
slider="$(ui_value slider)"
assert_equal "$(point_in_bounds "$slider" 725)" '825 2465'
assert_equal "$(point_in_bounds "$slider" 930)" '1011 2465'
assert_equal "$(point_in_bounds "$slider" above)" '620 1940'
assert_equal "$(point_in_bounds '[100,1000][600,1100]' 725)" '463 1050'
assert_equal "$(point_in_bounds "$(ui_value close)")" '620 1386'
assert_equal "$(next_xhigh_position pro 725)" 675
assert_equal "$(next_xhigh_position lower 725)" 775
if next_xhigh_position lower 775; then fail 'advanced toward Pro'; fi
if printf '%s' "${slider_xml%</hierarchy>}" | parse_chatgpt_ui /dev/stdin; then fail 'accepted truncated dump'; fi

dashboard="$(printf '%s\n' "$dashboard_xml" | parse_chatgpt_ui /dev/stdin)"
assert_equal "$dashboard" 'effort [820,2480][920,2580] xhigh
dashboard xhigh'
ui_nodes="$(printf '%s\n' "$dashboard_xml" | sed 's/Extra High/Extra High Pro/' | parse_chatgpt_ui /dev/stdin)"
assert_equal "$(ui_value effort 3)" pro

# 在生产切换流程中模拟一次误读 Pro、向左补偿、确认极高并收起。
log_msg() { :; }
tap_chatgpt() { taps="${taps}$(point_in_bounds "$@"),"; }
wait_for_chatgpt_ui() {
    case "$1" in
        'effort|start|selected') ui_nodes="$home"; return ;;
        'effort|selected'|dashboard) ui_nodes="$dashboard"; return ;;
    esac
    selected_text='6 Pro'
    if [ "$taps" = '870 2530,825 2465,779 2465,' ] && [ "$stay_pro" = 0 ]; then
        selected_text='6 极高'
    fi
    ui_nodes="$(printf '%s\n' "$slider_xml" | sed "s/6 Pro/$selected_text/" | parse_chatgpt_ui /dev/stdin)"
}

taps=''
ensure_chatgpt_voice_xhigh voice_xhigh
assert_equal "$taps" ''
ensure_chatgpt_voice_xhigh app_xhigh
assert_equal "$taps" '948 120,'

stay_pro=0
taps=''
ui_nodes='effort [820,2480][920,2580] lower'
ensure_voice_slider_xhigh
assert_equal "$taps" '870 2530,825 2465,779 2465,620 1386,'

stay_pro=1
taps=''
ui_nodes='effort [820,2480][920,2580] lower'
if ensure_voice_slider_xhigh; then fail 'reported success while Pro remained'; fi
assert_equal "$taps" '870 2530,825 2465,779 2465,734 2465,688 2465,'

# 测试原厂/无安全凭据时也依赖窗口策略检查，以挡住滑动锁屏。
dumpsys() {
    case "$3" in
        power) printf ' mWakefulness=%s\n Display Power: state=ON\n' "$wakefulness" ;;
        trust) printf ' User "Owner" (id=0) (current): deviceLocked=0\n User "Other" (id=10): deviceLocked=1\n' ;;
        window) printf ' KeyguardServiceDelegate\n  showing=%s\n  inputRestricted=false\n' "$showing" ;;
    esac
}
wakefulness=Awake
showing=false
screen_is_unlocked
showing=true
if screen_is_unlocked; then fail 'allowed swipe lock screen'; fi
showing=false
wakefulness=Asleep
if screen_is_unlocked; then fail 'allowed asleep screen'; fi

printf 'PASS: single-line XML, coordinates, xhigh/Pro feedback, lock-screen checks\n'
