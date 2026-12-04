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
assert_equal "$(default_xhigh_x 1240)" 825
assert_equal "$(next_xhigh_x pro 825 1240)" 769
assert_equal "$(next_xhigh_x lower 825 1240)" 868
if next_xhigh_x lower 910 1240; then fail 'xhigh_x advanced into Pro zone'; fi
if printf '%s' "${slider_xml%</hierarchy>}" | parse_chatgpt_ui /dev/stdin; then fail 'accepted truncated dump'; fi

dashboard="$(printf '%s\n' "$dashboard_xml" | parse_chatgpt_ui /dev/stdin)"
assert_equal "$dashboard" 'effort [820,2480][920,2580] xhigh
dashboard xhigh'
ui_nodes="$(printf '%s\n' "$dashboard_xml" | sed 's/Extra High/Extra High Pro/' | parse_chatgpt_ui /dev/stdin)"
assert_equal "$(ui_value effort 3)" pro

# 验证分辨率 + 版本号绑定坐标缓存：同键命中，版本变更自动失效。
tmp_cache="./_tmp_test_coords.conf"
trap 'rm -f "$tmp_cache" "${tmp_cache}."*' EXIT
XHIGH_CACHE_FILE="$tmp_cache"
mock_ver=2632815
get_screen_dims() { printf '1240 2772\n'; }
get_chatgpt_version() { printf '%s\n' "$mock_ver"; }
load_xhigh_coords
assert_equal "$CACHED_START_X" ''
CACHED_START_X=1114; CACHED_START_Y=120
CACHED_EFFORT_X=687; CACHED_EFFORT_Y=2464
CACHED_XHIGH_X=825; CACHED_XHIGH_Y=2464
save_xhigh_coords
load_xhigh_coords
assert_equal "$CACHED_START_X:$CACHED_EFFORT_X:$CACHED_XHIGH_X" '1114:687:825'
mock_ver=2633000
load_xhigh_coords
assert_equal "$CACHED_START_X:$CACHED_EFFORT_X:$CACHED_XHIGH_X" '::'
rm -f "$tmp_cache"

# 在生产切换流程中模拟闪电连点 + 读到 Pro 自动左移 + app_xhigh 快路径防误点。
log_msg() { :; }
sleep() { :; }
wait_for_chatgpt_focus() { return 0; }
chatgpt_voice_active() { return "$voice_active_rc"; }
tap_chatgpt_xy() { taps="${taps}$1 $2,"; }
tap_chatgpt() { taps="${taps}$(point_in_bounds "$@"),"; }

effort_lower_xml='<hierarchy rotation="0"><node index="0" text="" class="android.widget.Button" package="com.openai.chatgpt" content-desc="调整强度。已选择即时。" enabled="true" bounds="[637,2414][737,2514]"/></hierarchy>'
effort_pro_xml='<hierarchy rotation="0"><node index="0" text="" class="android.widget.Button" package="com.openai.chatgpt" content-desc="调整强度。已选择 Pro。" enabled="true" bounds="[637,2414][737,2514]"/></hierarchy>'
effort_xhigh_xml='<hierarchy rotation="0"><node index="0" text="" class="android.widget.Button" package="com.openai.chatgpt" content-desc="调整强度。已选择极高。" enabled="true" bounds="[637,2414][737,2514]"/></hierarchy>'

# 1. voice_xhigh 已是 xhigh：零点击
voice_active_rc=1
wait_for_chatgpt_ui() {
    ui_nodes="$(printf '%s\n' "$effort_xhigh_xml" | parse_chatgpt_ui /dev/stdin)"
}
taps=''
ensure_chatgpt_voice_xhigh voice_xhigh
assert_equal "$taps" ''

# 2. app_xhigh 首次冷路径：点击主页 start 并缓存坐标，进语音已在 xhigh
rm -f "$tmp_cache"
ui_step=0
wait_for_chatgpt_ui() {
    ui_step=$((ui_step + 1))
    if [ "$ui_step" -eq 1 ]; then
        ui_nodes="$home"
    else
        ui_nodes="$(printf '%s\n' "$effort_xhigh_xml" | parse_chatgpt_ui /dev/stdin)"
    fi
}
taps=''
ensure_chatgpt_voice_xhigh app_xhigh
assert_equal "$taps" '948 120,'

# 3. app_xhigh 二次快路径：命中缓存秒点 948 120，零首次 dump；若语音已活跃则跳过盲点
wait_for_chatgpt_ui() {
    ui_nodes="$(printf '%s\n' "$effort_xhigh_xml" | parse_chatgpt_ui /dev/stdin)"
}
taps=''
ensure_chatgpt_voice_xhigh app_xhigh
assert_equal "$taps" '948 120,'
voice_active_rc=0
taps=''
ensure_chatgpt_voice_xhigh app_xhigh
assert_equal "$taps" ''
voice_active_rc=1

# 4. voice_xhigh 闪电连点：首次读到 Pro -> 自动向左微调(769) -> 闭环确认 xhigh
rm -f "$tmp_cache"
SCREEN_W=1240; SCREEN_H=2772
CACHED_EFFORT_X=''; CACHED_EFFORT_Y=''; CACHED_XHIGH_X=''; CACHED_XHIGH_Y=''
stay_pro=0
wait_for_chatgpt_ui() {
    case "$taps" in
        *'769 2464'*)
            if [ "$stay_pro" = 0 ]; then
                ui_nodes="$(printf '%s\n' "$effort_xhigh_xml" | parse_chatgpt_ui /dev/stdin)"
            else
                ui_nodes="$(printf '%s\n' "$effort_pro_xml" | parse_chatgpt_ui /dev/stdin)"
            fi
            ;;
        *'825 2464'*)
            ui_nodes="$(printf '%s\n' "$effort_pro_xml" | parse_chatgpt_ui /dev/stdin)"
            ;;
        *)
            ui_nodes="$(printf '%s\n' "$effort_lower_xml" | parse_chatgpt_ui /dev/stdin)"
            ;;
    esac
}
taps=''
ui_nodes="$(printf '%s\n' "$effort_lower_xml" | parse_chatgpt_ui /dev/stdin)"
ensure_voice_slider_xhigh 0
assert_equal "$taps" '687 2464,825 2464,620 1964,687 2464,769 2464,620 1964,'
assert_equal "$CACHED_XHIGH_X" '769'

# 5. 若一直停在 Pro，必须返回失败而不是误报成功
rm -f "$tmp_cache"
CACHED_EFFORT_X=''; CACHED_EFFORT_Y=''; CACHED_XHIGH_X=''; CACHED_XHIGH_Y=''
stay_pro=1
taps=''
ui_nodes="$(printf '%s\n' "$effort_lower_xml" | parse_chatgpt_ui /dev/stdin)"
if ensure_voice_slider_xhigh 0; then fail 'reported success while Pro remained'; fi
case "$taps" in
    *'825 2464'*'769 2464'*'713 2464'*) ;;
    *) fail "unexpected Pro fallback sequence: $taps" ;;
esac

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

# 测试 4 场景独立路由分流与旧版配置平滑迁移。
tmp_conf="./_tmp_test_routes.conf"
trap 'rm -f "$tmp_cache" "${tmp_cache}."* "$tmp_conf" "${tmp_conf}."*' EXIT
CONF_FILE="$tmp_conf"
printf 'VOICE_TARGET="chatgpt_voice"\nPOWER_TARGET="gemini_session"\nHANDOFF_DELAY="0.15"\n' > "$tmp_conf"
load_conf
assert_equal "$VOICE_UNLOCKED_TARGET:$VOICE_LOCKED_TARGET" 'chatgpt_voice:chatgpt_session'
assert_equal "$POWER_UNLOCKED_TARGET:$POWER_LOCKED_TARGET" 'gemini_session:gemini_session'

# 语音唤醒：解锁走全屏，锁屏走浮层
wakefulness=Awake; showing=false
resolve_route_target voice
assert_equal "$RESOLVED_TARGET:$ROUTE_SCREEN_STATE" 'chatgpt_voice:unlocked'
showing=true
resolve_route_target voice
assert_equal "$RESOLVED_TARGET:$ROUTE_SCREEN_STATE" 'chatgpt_session:locked'

# 电源键：解锁与锁屏同目标时直接零开销返回 any
resolve_route_target power
assert_equal "$RESOLVED_TARGET:$ROUTE_SCREEN_STATE" 'gemini_session:any'

# 独立调节后持久化再读回（含锁屏虚拟屏 chatgpt_vscreen）
POWER_UNLOCKED_TARGET="chatgpt_voice"
POWER_LOCKED_TARGET="chatgpt_vscreen"
save_conf
load_conf
assert_equal "$POWER_UNLOCKED_TARGET:$POWER_LOCKED_TARGET" 'chatgpt_voice:chatgpt_vscreen'
wakefulness=Awake; showing=false
resolve_route_target power
assert_equal "$RESOLVED_TARGET:$ROUTE_SCREEN_STATE" 'chatgpt_voice:unlocked'
showing=true
resolve_route_target power
assert_equal "$RESOLVED_TARGET:$ROUTE_SCREEN_STATE" 'chatgpt_vscreen:locked'

# 验证虚拟屏 8 秒启动保护期：刚启动 2 秒内的二次唤醒绝不误挂断，超过 8 秒才放行挂断
tmp_ts="./_tmp_test_vdisp.ts"
trap 'rm -f "$tmp_cache" "${tmp_cache}."* "$tmp_conf" "${tmp_conf}."* "$tmp_ts"' EXIT
VDISPLAY_START_FILE="$tmp_ts"
now_s="$(date +%s)"
printf '%s\n' "$((now_s - 2))" > "$tmp_ts"
vdisplay_in_grace_period || fail 'expected grace period at 2s'
printf '%s\n' "$((now_s - 9))" > "$tmp_ts"
if vdisplay_in_grace_period; then fail 'grace period should expire after 8s'; fi

printf 'PASS: single-line XML, coordinates, cache invalidation, flash xhigh/Pro feedback, 4-scene+vscreen routing, grace-period, lock-screen checks\n'
