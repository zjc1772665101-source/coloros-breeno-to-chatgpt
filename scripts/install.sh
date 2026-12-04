#!/usr/bin/env bash
set -euo pipefail
export MSYS_NO_PATHCONV=1

root_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
adb_bin=${ADB_BIN:-adb}
dex="$root_dir/vdisplay/vdisplay.dex"
controller="$root_dir/controller/ChatGPT语音唤醒控制器.js"
boot_helper="$root_dir/controller/ChatGPT语音唤醒一键恢复.js"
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

host_path() {
    if command -v cygpath >/dev/null 2>&1; then cygpath -m "$1"; else printf '%s\n' "$1"; fi
}

tmp_sh=$(mktemp)
stage=
cleanup_stage() {
    rm -f -- "$tmp_sh"
    if [ -n "$stage" ]; then
        "$adb_bin" -s "$serial" shell "rm -rf '$stage'" >/dev/null 2>&1 || :
    fi
}
trap cleanup_stage EXIT
tr -d '\r' < "$root_dir/breeno2chatgpt.sh" > "$tmp_sh"
stage_prefix=/data/local/tmp/breeno2chatgpt.state/install.
stage=$("$adb_bin" -s "$serial" shell 'umask 077; mkdir -p /data/local/tmp/breeno2chatgpt.state && mktemp -d /data/local/tmp/breeno2chatgpt.state/install.XXXXXXXX' | tr -d '\r')
case "$stage" in "$stage_prefix"*) suffix=${stage#"$stage_prefix"} ;; *) suffix= ;; esac
case "$suffix" in ''|*[!a-zA-Z0-9]*) stage=; echo "未取得有效的设备暂存路径。" >&2; exit 1 ;; esac
"$adb_bin" -s "$serial" push "$(host_path "$tmp_sh")" "$stage/breeno2chatgpt.sh.new"
"$adb_bin" -s "$serial" push "$(host_path "$dex")" "$stage/vdisplay.dex.new"
tr -d '\r' < "$root_dir/scripts/install-remote.sh" | "$adb_bin" -s "$serial" shell sh -s -- /data/local/tmp "$stage"
stage=
"$adb_bin" -s "$serial" shell 'mkdir -p /sdcard/脚本 /sdcard/Download'
"$adb_bin" -s "$serial" push "$(host_path "$controller")" "/sdcard/脚本/ChatGPT语音唤醒控制器.js"
"$adb_bin" -s "$serial" push "$(host_path "$controller")" "/sdcard/Download/ChatGPT语音唤醒控制器.js"
if [ -f "$boot_helper" ]; then
    "$adb_bin" -s "$serial" push "$(host_path "$boot_helper")" "/sdcard/脚本/ChatGPT语音唤醒一键恢复.js"
    "$adb_bin" -s "$serial" push "$(host_path "$boot_helper")" "/sdcard/Download/ChatGPT语音唤醒一键恢复.js"
fi

echo "部署完成。请在 AutoJs6 中导入控制器与一键恢复脚本，按需创建快捷方式或开机任务。"
