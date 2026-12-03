#!/usr/bin/env bash
# 一键部署脚本（macOS / Linux / Windows Git Bash）
set -euo pipefail

export MSYS_NO_PATHCONV=1

ROOT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ADB_BIN="${ADB_BIN:-adb}"

if ! command -v "$ADB_BIN" >/dev/null 2>&1; then
    echo "❌ 未找到 adb 命令，请先安装 Android Platform-Tools 并加入 PATH，或设置 ADB_BIN=/path/to/adb"
    exit 1
fi

echo "==> 1. 检查已连接的 Android 设备..."
"$ADB_BIN" devices -l
DEVICE_COUNT=$("$ADB_BIN" devices | awk 'NR>1 && $2=="device" {c++} END {print c+0}')
if [ "$DEVICE_COUNT" -lt 1 ]; then
    echo "❌ 未检测到已授权的设备。请确认：1) 开启 USB 调试；2) 数据线连接电脑；3) 在手机上点“允许 USB 调试”。"
    exit 1
fi

echo "==> 2. 规范换行符 (LF) 并推送核心守护脚本..."
TMP_SH="$(mktemp)"
trap 'rm -f "$TMP_SH"' EXIT
tr -d '\r' < "$ROOT_DIR/breeno2chatgpt.sh" > "$TMP_SH"
"$ADB_BIN" push "$TMP_SH" /data/local/tmp/breeno2chatgpt.sh
if [ -f "$ROOT_DIR/vdisplay/vdisplay.dex" ]; then
    "$ADB_BIN" push "$ROOT_DIR/vdisplay/vdisplay.dex" /data/local/tmp/vdisplay.dex
    "$ADB_BIN" shell "chmod 644 /data/local/tmp/vdisplay.dex"
fi

echo "==> 3. 推送 AutoJs6 手机端控制器（/sdcard/脚本 与 /sdcard/Download）..."
"$ADB_BIN" shell 'mkdir -p /sdcard/脚本 /sdcard/Download'
"$ADB_BIN" push "$ROOT_DIR/controller/ChatGPT语音唤醒控制器.js" "/sdcard/脚本/ChatGPT语音唤醒控制器.js"
"$ADB_BIN" push "$ROOT_DIR/controller/ChatGPT语音唤醒控制器.js" "/sdcard/Download/ChatGPT语音唤醒控制器.js"

echo "==> 4. 校验语法并启动后台守护进程..."
"$ADB_BIN" shell '
chmod 755 /data/local/tmp/breeno2chatgpt.sh
sh -n /data/local/tmp/breeno2chatgpt.sh && echo "SYNTAX=OK"
sh /data/local/tmp/breeno2chatgpt.sh restart
sleep 0.5
sh /data/local/tmp/breeno2chatgpt.sh status
'

echo ""
echo "✅ 部署完成！现在可以拔掉数据线，试着喊“你好小布”或长按电源键 0.5 秒。"
echo "💡 提示：在手机打开 AutoJs6，刷新 /sdcard/脚本，即可将「ChatGPT语音唤醒控制器.js」添加到桌面快捷方式。"
