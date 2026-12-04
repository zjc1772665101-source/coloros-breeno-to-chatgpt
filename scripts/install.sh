#!/usr/bin/env bash
set -euo pipefail
export MSYS_NO_PATHCONV=1

root_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
adb_bin=${ADB_BIN:-adb}
dex="$root_dir/vdisplay/vdisplay.dex"
controller="$root_dir/controller/ChatGPT语音唤醒控制器.js"
command -v "$adb_bin" >/dev/null || { echo "未找到 adb。请安装 Platform-Tools 或设置 ADB_BIN。" >&2; exit 1; }
[ -s "$dex" ] || { echo "缺少 $dex，请先编译虚拟屏助手。" >&2; exit 1; }

devices=$("$adb_bin" devices -l)
printf '%s\n' "$devices"
ready=$(printf '%s\n' "$devices" | awk '$2 == "device" { print $1 }')
count=$(printf '%s\n' "$devices" | awk 'listed && NF > 1 { n++ } /^List of devices attached/ { listed=1 } END { print n+0 }')
serial=${ANDROID_SERIAL:-}
if [ -z "$serial" ]; then
    if [ "$count" -gt 1 ]; then echo "检测到多台设备，请设置 ANDROID_SERIAL 后重试。" >&2; exit 1; fi
    if [ -z "$ready" ]; then echo "未检测到已授权的设备，请开启 USB 调试并在手机上点允许。" >&2; exit 1; fi
    serial=$ready
fi
printf '%s\n' "$ready" | grep -Fxq -- "$serial" || { echo "ANDROID_SERIAL 指定的设备未授权或未连接。" >&2; exit 1; }

tmp_sh=$(mktemp)
trap 'rm -f -- "$tmp_sh"' EXIT
tr -d '\r' < "$root_dir/breeno2chatgpt.sh" > "$tmp_sh"
# 更新前由旧版本结束自己的守护和虚拟屏。
"$adb_bin" -s "$serial" shell 'if [ -f /data/local/tmp/breeno2chatgpt.sh ]; then sh /data/local/tmp/breeno2chatgpt.sh stop; fi'
"$adb_bin" -s "$serial" push "$tmp_sh" /data/local/tmp/breeno2chatgpt.sh
"$adb_bin" -s "$serial" push "$dex" /data/local/tmp/vdisplay.dex
"$adb_bin" -s "$serial" shell 'mkdir -p /sdcard/脚本 /sdcard/Download'
"$adb_bin" -s "$serial" push "$controller" "/sdcard/脚本/ChatGPT语音唤醒控制器.js"
"$adb_bin" -s "$serial" push "$controller" "/sdcard/Download/ChatGPT语音唤醒控制器.js"

"$adb_bin" -s "$serial" shell '
chmod 755 /data/local/tmp/breeno2chatgpt.sh &&
chmod 644 /data/local/tmp/vdisplay.dex &&
test -s /data/local/tmp/vdisplay.dex &&
sh -n /data/local/tmp/breeno2chatgpt.sh &&
echo SYNTAX=OK &&
sh /data/local/tmp/breeno2chatgpt.sh restart &&
status=$(sh /data/local/tmp/breeno2chatgpt.sh status) &&
printf "%s\n" "$status" &&
printf "%s\n" "$status" | grep -q "^STATUS=RUNNING "
'
echo "部署完成。请在 AutoJs6 中导入控制器，并按需创建桌面快捷方式。"
