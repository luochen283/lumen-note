# 拾光 — 装到真机（P5 产出）
#
# 本机当前**没有设备**（adb devices 为空，无模拟器，D-004 §6），
# 所以这个脚本的正确用法是「插上手机后直接跑」，而不是「跑完就算验证过」。
# 它做的事很少，但每一步都容易手敲错：
#   adb 的绝对路径（不在 PATH）、非 ASCII 工程路径、卸载与保留数据的选择。
#
# 用法：
#   powershell -File scripts\install-debug.ps1              # 覆盖安装（保留应用数据）
#   powershell -File scripts\install-debug.ps1 -Fresh       # 先卸载再装（清空数据，验首启用）
#   powershell -File scripts\install-debug.ps1 -Apk <路径>  # 装指定的包（默认用 dist/ 里的 debug 包）
#   powershell -File scripts\install-debug.ps1 -Logcat      # 装完顺带跟一段日志
#
# 解释器：用 Windows 自带的 `powershell.exe`（5.1），**不要写 pwsh**——本机没装 PowerShell 7。
#
# 退出码：0 = 安装成功；非 0 = 失败（找不到设备 / 没有 APK / adb 报错）。

[CmdletBinding()]
param(
    [string]$Apk,
    [switch]$Fresh,
    [switch]$Logcat
)

$ErrorActionPreference = 'Stop'

$Adb = 'D:\toolchain\android-sdk\platform-tools\adb.exe'
$Package = 'dev.lumen.note'
$Root = Split-Path -Parent $PSScriptRoot

if (-not (Test-Path -LiteralPath $Adb)) {
    throw "找不到 adb：$Adb（见 docs/03-环境事实与可达性证据.md §2）"
}

# 默认用 dist/ 的交付包；没有就退到 Gradle 的输出目录，省得先跑一遍 build。
if ([string]::IsNullOrWhiteSpace($Apk)) {
    $candidates = @(
        (Join-Path $Root 'dist\shiguang-0.1.0-debug.apk'),
        (Join-Path $Root 'app\build\outputs\apk\debug\app-debug.apk')
    )
    $Apk = $candidates | Where-Object { Test-Path -LiteralPath $_ } | Select-Object -First 1
}
if ([string]::IsNullOrWhiteSpace($Apk) -or -not (Test-Path -LiteralPath $Apk)) {
    throw "找不到 APK。先跑 pwsh -File scripts/build.ps1 -Target debug"
}

# 先确认连着设备：`adb install` 在没有设备时报的是「no devices」，
# 但那条错误夹在一堆 daemon 启动日志里，很容易被误判成安装失败。
$devices = & $Adb devices | Select-String -Pattern '\tdevice$' | ForEach-Object { $_.Line.Split("`t")[0] }
if (-not $devices) {
    Write-Host '没有已连接的设备。检查：' -ForegroundColor Yellow
    Write-Host '  1. USB 线插好、手机已开「USB 调试」' -ForegroundColor Yellow
    Write-Host '  2. 手机上点了「允许这台电脑调试」' -ForegroundColor Yellow
    Write-Host '  3. 跑一次 adb devices 看列表（显示 offline 时拔插一次线）' -ForegroundColor Yellow
    exit 1
}
Write-Host "设备：$($devices -join ', ')" -ForegroundColor Cyan

$apkInfo = Get-Item -LiteralPath $Apk
$hash = (Get-FileHash -LiteralPath $Apk -Algorithm SHA256).Hash.ToLower()
Write-Host ("APK ：{0}  {1:N0} B  sha256={2}" -f $apkInfo.Name, $apkInfo.Length, $hash)

if ($Fresh) {
    # 卸载会清空 filesDir（便签、快照、偏好全没）。只在验「首启补种」时用。
    Write-Host 'Fresh：先卸载（应用数据会被清空）' -ForegroundColor Yellow
    & $Adb uninstall $Package 2>&1 | Out-Null
}

Write-Host '安装中…' -ForegroundColor Cyan
$install = & $Adb install -r -d $Apk 2>&1
Write-Host $install
if ($LASTEXITCODE -ne 0 -or ($install -join "`n") -notmatch 'Success') {
    throw "安装失败。常见原因：签名不一致（先 -Fresh）、存储空间不足、Android 版本低于 minSdk 28"
}

# 装完立刻拉一次版本信息：确认装上的是这一版，而不是系统里残留的旧包。
$dump = & $Adb shell dumpsys package $Package | Select-String -Pattern 'versionName|versionCode' | Select-Object -First 2
Write-Host ("已装上：" + (($dump | ForEach-Object { $_.ToString().Trim() }) -join '  ')) -ForegroundColor Green

& $Adb shell am start -n "$Package/.MainActivity" 2>&1 | Out-Null
Write-Host '已启动。' -ForegroundColor Green

if ($Logcat) {
    Write-Host "`n跟日志（Ctrl+C 退出）。看这几类 tag：" -ForegroundColor Cyan
    Write-Host '  Shiguang             启动、分享入库、补排抓取'
    Write-Host '  Shiguang/Capture     提交与去重'
    Write-Host '  Shiguang/Net         抓取各阶段（带 traceId）'
    Write-Host '  Shiguang/Crash       崩溃落盘'
    Write-Host '  AndroidRuntime       Java 崩溃栈'
    & $Adb logcat -v time -s Shiguang:V 'Shiguang/Capture:V' 'Shiguang/Net:V' 'Shiguang/Crash:V' 'Shiguang/Db:V' AndroidRuntime:E
}
