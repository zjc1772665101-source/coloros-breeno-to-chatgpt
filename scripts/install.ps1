# 一键部署脚本（Windows PowerShell）
$ErrorActionPreference = "Stop"

$RootDir = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path)
$Adb = if ($env:ADB_BIN) { $env:ADB_BIN } else { "adb" }

if (-not (Get-Command $Adb -ErrorAction SilentlyContinue)) {
    Write-Error "未找到 adb 命令。请先安装 Android Platform-Tools 并加入 PATH，或设置 `$env:ADB_BIN='C:\path\to\adb.exe'。"
    exit 1
}

Write-Host "==> 1. 检查已连接的 Android 设备..." -ForegroundColor Cyan
& $Adb devices -l
$devices = (& $Adb devices) | Where-Object { $_ -match "\tdevice$" }
if (-not $devices) {
    Write-Error "未检测到已授权的设备。请确认已开启 USB 调试并在手机上点允许。"
    exit 1
}

Write-Host "==> 2. 规范换行符 (LF) 并推送核心守护脚本..." -ForegroundColor Cyan
$srcSh = Join-Path $RootDir "breeno2chatgpt.sh"
$tmpSh = Join-Path $env:TEMP "breeno2chatgpt.lf.sh"
$content = [System.IO.File]::ReadAllText($srcSh, [System.Text.UTF8Encoding]::new($false)) -replace "`r`n", "`n"
[System.IO.File]::WriteAllText($tmpSh, $content, [System.Text.UTF8Encoding]::new($false))
try {
    & $Adb push $tmpSh /data/local/tmp/breeno2chatgpt.sh
} finally {
    Remove-Item $tmpSh -ErrorAction SilentlyContinue
}
$vdispDex = Join-Path $RootDir "vdisplay\vdisplay.dex"
if (Test-Path $vdispDex) {
    & $Adb push $vdispDex /data/local/tmp/vdisplay.dex
    & $Adb shell "chmod 644 /data/local/tmp/vdisplay.dex"
}

Write-Host "==> 3. 推送 AutoJs6 手机端控制器（/sdcard/脚本 与 /sdcard/Download）..." -ForegroundColor Cyan
$ctrlJs = Join-Path $RootDir "controller\ChatGPT语音唤醒控制器.js"
& $Adb shell "mkdir -p /sdcard/脚本 /sdcard/Download"
& $Adb push $ctrlJs "/sdcard/脚本/ChatGPT语音唤醒控制器.js"
& $Adb push $ctrlJs "/sdcard/Download/ChatGPT语音唤醒控制器.js"

Write-Host "==> 4. 校验语法并启动后台守护进程..." -ForegroundColor Cyan
& $Adb shell "chmod 755 /data/local/tmp/breeno2chatgpt.sh && sh -n /data/local/tmp/breeno2chatgpt.sh && echo SYNTAX=OK && sh /data/local/tmp/breeno2chatgpt.sh restart && sleep 0.5 && sh /data/local/tmp/breeno2chatgpt.sh status"

Write-Host ""
Write-Host "✅ 部署完成！现在可以拔掉数据线，试着喊“你好小布”或长按电源键 0.5 秒。" -ForegroundColor Green
Write-Host "💡 提示：在手机打开 AutoJs6，刷新 /sdcard/脚本，即可将「ChatGPT语音唤醒控制器.js」添加到桌面快捷方式。" -ForegroundColor Yellow
