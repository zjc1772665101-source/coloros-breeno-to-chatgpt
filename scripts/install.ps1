# 一键部署脚本（Windows PowerShell）
$ErrorActionPreference = "Stop"
$RootDir = Split-Path -Parent $PSScriptRoot
$Adb = if ($env:ADB_BIN) { $env:ADB_BIN } else { "adb" }
$Dex = Join-Path $RootDir "vdisplay\vdisplay.dex"
$Controller = Join-Path $RootDir "controller\ChatGPT语音唤醒控制器.js"

function Invoke-Adb {
    & $Adb @args
    if ($LASTEXITCODE -ne 0) {
        throw "adb $($args[0]) 执行失败，退出码 $LASTEXITCODE。"
    }
}

if (-not (Get-Command $Adb -CommandType Application -ErrorAction SilentlyContinue)) {
    throw "未找到 adb。请安装 Platform-Tools 或设置 ADB_BIN。"
}
if (-not (Test-Path -LiteralPath $Dex -PathType Leaf) -or (Get-Item -LiteralPath $Dex).Length -eq 0) {
    throw "缺少 $Dex，请先编译虚拟屏助手。"
}

$Devices = @(Invoke-Adb devices -l)
$Devices | ForEach-Object { Write-Host $_ }
$Ready = @(foreach ($Line in $Devices) {
    if ($Line -match '^(\S+)\s+device(?:\s|$)') { $Matches[1] }
})
$DeviceCount = @($Devices | Where-Object { $_ -match '^\S+\s+\S+' -and $_ -notmatch '^List of devices attached|^\*' }).Count
$Serial = $env:ANDROID_SERIAL
if (-not $Serial) {
    if ($DeviceCount -gt 1) { throw "检测到多台设备，请设置 ANDROID_SERIAL 后重试。" }
    if ($Ready.Count -eq 0) { throw "未检测到已授权的设备，请开启 USB 调试并在手机上点允许。" }
    $Serial = $Ready[0]
}
if ($Ready -cnotcontains $Serial) { throw "ANDROID_SERIAL 指定的设备未授权或未连接。" }
$DeviceArgs = @("-s", $Serial)

$TmpSh = [IO.Path]::GetTempFileName()
try {
    $Encoding = [Text.UTF8Encoding]::new($false)
    $Content = [IO.File]::ReadAllText((Join-Path $RootDir "breeno2chatgpt.sh"), $Encoding) -replace "`r`n", "`n"
    [IO.File]::WriteAllText($TmpSh, $Content, $Encoding)
    # 更新前由旧版本结束自己的守护和虚拟屏。
    Invoke-Adb @DeviceArgs shell 'if [ -f /data/local/tmp/breeno2chatgpt.sh ]; then sh /data/local/tmp/breeno2chatgpt.sh stop; fi'
    Invoke-Adb @DeviceArgs push $TmpSh /data/local/tmp/breeno2chatgpt.sh
} finally {
    Remove-Item -LiteralPath $TmpSh -ErrorAction SilentlyContinue
}
Invoke-Adb @DeviceArgs push $Dex /data/local/tmp/vdisplay.dex
Invoke-Adb @DeviceArgs shell 'mkdir -p /sdcard/脚本 /sdcard/Download'
Invoke-Adb @DeviceArgs push $Controller '/sdcard/脚本/ChatGPT语音唤醒控制器.js'
Invoke-Adb @DeviceArgs push $Controller '/sdcard/Download/ChatGPT语音唤醒控制器.js'
$VerifyRemote = @'
chmod 755 /data/local/tmp/breeno2chatgpt.sh &&
chmod 644 /data/local/tmp/vdisplay.dex &&
test -s /data/local/tmp/vdisplay.dex &&
sh -n /data/local/tmp/breeno2chatgpt.sh &&
echo SYNTAX=OK &&
sh /data/local/tmp/breeno2chatgpt.sh restart &&
status=$(sh /data/local/tmp/breeno2chatgpt.sh status) &&
printf "%s\n" "$status" &&
printf "%s\n" "$status" | grep -q "^STATUS=RUNNING "
'@
Invoke-Adb @DeviceArgs shell (($VerifyRemote -split "\r?\n") -join " ")
Write-Host "部署完成。请在 AutoJs6 中导入控制器，并按需创建桌面快捷方式。"
