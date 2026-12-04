# 一键部署脚本（Windows PowerShell）
$ErrorActionPreference = "Stop"
$RootDir = Split-Path -Parent $PSScriptRoot
$Adb = if ($env:ADB_BIN) { $env:ADB_BIN } else { "adb" }
$Dex = Join-Path $RootDir "vdisplay\vdisplay.dex"
$Controller = Join-Path $RootDir "controller\ChatGPT语音唤醒控制器.js"
$BootHelper = Join-Path $RootDir "controller\ChatGPT语音唤醒一键恢复.js"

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
$Stage = "$(Invoke-Adb @DeviceArgs shell 'umask 077; mkdir -p /data/local/tmp/breeno2chatgpt.state && mktemp -d /data/local/tmp/breeno2chatgpt.state/install.XXXXXXXX')".Trim()
if ($Stage -cnotmatch '^/data/local/tmp/breeno2chatgpt\.state/install\.[a-zA-Z0-9]+$') {
    throw "未取得有效的设备暂存路径。"
}

$TmpSh = [IO.Path]::GetTempFileName()
try {
    $Encoding = [Text.UTF8Encoding]::new($false)
    $Content = [IO.File]::ReadAllText((Join-Path $RootDir "breeno2chatgpt.sh"), $Encoding) -replace "`r`n", "`n"
    [IO.File]::WriteAllText($TmpSh, $Content, $Encoding)
    Invoke-Adb @DeviceArgs push $TmpSh "$Stage/breeno2chatgpt.sh.new"
} finally {
    Remove-Item -LiteralPath $TmpSh -ErrorAction SilentlyContinue
}
Invoke-Adb @DeviceArgs push $Dex "$Stage/vdisplay.dex.new"
& {
    $OutputEncoding = [Text.UTF8Encoding]::new($false)
    $Remote = [IO.File]::ReadAllText((Join-Path $PSScriptRoot "install-remote.sh")) -replace "`r`n", "`n"
    ($Remote + "`n# End of install commands") | & $Adb @DeviceArgs shell sh -s -- /data/local/tmp $Stage
    if ($LASTEXITCODE -ne 0) { throw "远端升级失败，退出码 $LASTEXITCODE。" }
}
Invoke-Adb @DeviceArgs shell 'mkdir -p /sdcard/脚本 /sdcard/Download'
Invoke-Adb @DeviceArgs push $Controller '/sdcard/脚本/ChatGPT语音唤醒控制器.js'
Invoke-Adb @DeviceArgs push $Controller '/sdcard/Download/ChatGPT语音唤醒控制器.js'
if (Test-Path -LiteralPath $BootHelper -PathType Leaf) {
    Invoke-Adb @DeviceArgs push $BootHelper '/sdcard/脚本/ChatGPT语音唤醒一键恢复.js'
    Invoke-Adb @DeviceArgs push $BootHelper '/sdcard/Download/ChatGPT语音唤醒一键恢复.js'
}
Write-Host "部署完成。请在 AutoJs6 中导入控制器与一键恢复脚本，按需创建快捷方式或开机任务。"
