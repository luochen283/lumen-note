# 拾光 — 出包脚本（P5 产出）
#
# 为什么要有这个脚本：本项目的构建环境有三条硬约束，靠记忆每次手敲必然出错：
#   1. JAVA_HOME 必须显式指向 D:\toolchain\jdk21\...（系统 PATH 里没有 java）；
#   2. 工程在非 ASCII 路径下，必须先 Set-Location 到工程根再调 gradlew（D-006 K9）；
#   3. 证据口径要求「干净重跑」：测试与出包都要带 --rerun / --no-build-cache（D-001 §7）。
#
# 用法：
#   powershell -File scripts\build.ps1                  # 测试 + debug + release
#   powershell -File scripts\build.ps1 -SkipTests       # 只出包
#   powershell -File scripts\build.ps1 -Target debug    # 只出 debug
#   powershell -File scripts\build.ps1 -Clean           # 先 clean（APK 会变大，别每次都用）
#
# 解释器：用 Windows 自带的 `powershell.exe`（5.1），**不要写 pwsh**——
# 本机没有装 PowerShell 7，PATH 里没有 pwsh 这个名字（实测 2026-12-23）。
#
# 退出码：0 = 全部成功；非 0 = 任一步失败（不吞错误，CI 可用）。

[CmdletBinding()]
param(
    [ValidateSet('both', 'debug', 'release')]
    [string]$Target = 'both',
    [switch]$SkipTests,
    [switch]$Clean
)

$ErrorActionPreference = 'Stop'

# 环境事实（D-004 §2）：这两条路径在本机是固定的，写死比读环境变量可靠。
$JdkHome = 'D:\toolchain\jdk21\jdk-21.0.13.1+2'
$Root = Split-Path -Parent $PSScriptRoot
# 包名跟 app/build.gradle.kts 的 versionName 对齐（P9 之前叫 0.1.0；P11 = 1.1.0，P12 = 1.2.0）。
$Version = '1.5.0'

if (-not (Test-Path -LiteralPath $JdkHome)) {
    throw "找不到 JDK：$JdkHome（见 docs/03-环境事实与可达性证据.md §2）"
}
$env:JAVA_HOME = $JdkHome

Set-Location -LiteralPath $Root

function Invoke-Gradle {
    param([string[]]$Tasks)
    Write-Host "`n=== gradlew $($Tasks -join ' ') ===" -ForegroundColor Cyan
    # 在 Windows PowerShell 5.1 下，`$ErrorActionPreference='Stop'` 会把**原生程序写到 stderr
    # 的普通警告**当成终止错误抛出。Gradle 几乎每次都会往 stderr 写东西
    # （AGP 的 experimental 警告、kotlin 的 deprecation 提示），于是构建明明成功也会被中断。
    # 这与 D-006 K3 里 sdkmanager 那个坑同源：stderr 有输出不代表失败。
    # 唯一可靠的判据是 $LASTEXITCODE，所以这里临时放行 stderr，之后按退出码判定。
    $previous = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    try {
        & "$Root\gradlew.bat" @Tasks --console=plain
        $code = $LASTEXITCODE
    } finally {
        $ErrorActionPreference = $previous
    }
    if ($code -ne 0) {
        throw "构建失败（exit $code）：$($Tasks -join ' ')"
    }
}

function Get-ApkEvidence {
    param([string]$Path, [string]$Label)
    if (-not (Test-Path -LiteralPath $Path)) {
        throw "没有产出 APK：$Path"
    }
    $f = Get-Item -LiteralPath $Path
    $hash = (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToLower()
    Write-Host ("{0,-8} {1,12:N0} B  {2}  {3}" -f $Label, $f.Length, $f.LastWriteTime.ToString('yyyy-MM-dd HH:mm:ss'), $hash)
    return [pscustomobject]@{
        Label  = $Label
        File   = $f
        Bytes  = $f.Length
        Mtime  = $f.LastWriteTime
        Sha256 = $hash
    }
}

if ($Clean) {
    Invoke-Gradle @(':app:clean')
}

# 测试门：必须是 --rerun --no-build-cache，否则会拿到缓存里的旧结果（D-006 K17）。
if (-not $SkipTests) {
    Invoke-Gradle @(':app:testDebugUnitTest', '--rerun', '--no-build-cache')

    $results = Join-Path $Root 'app\build\test-results\testDebugUnitTest'
    $rows = foreach ($xml in Get-ChildItem -LiteralPath $results -Filter *.xml) {
        $raw = Get-Content -LiteralPath $xml.FullName -Raw
        $m = [regex]::Match($raw, '<testsuite[^>]*tests="(\d+)"[^>]*failures="(\d+)"[^>]*errors="(\d+)"[^>]*timestamp="([^"]+)"')
        if (-not $m.Success) { continue }
        [pscustomobject]@{
            Suite  = $xml.BaseName -replace '^TEST-', ''
            Tests  = [int]$m.Groups[1].Value
            Failed = [int]$m.Groups[2].Value
            Errors = [int]$m.Groups[3].Value
            Stamp  = $m.Groups[4].Value
        }
    }
    $total = ($rows | Measure-Object -Property Tests -Sum).Sum
    $bad = ($rows | Measure-Object -Property Failed -Sum).Sum + ($rows | Measure-Object -Property Errors -Sum).Sum
    Write-Host ("`n测试：{0} 用例，失败/错误 {1}" -f $total, $bad) -ForegroundColor $(if ($bad -eq 0) { 'Green' } else { 'Red' })
    if ($bad -ne 0) { throw "测试有失败：$bad 条" }
    # 打印最早/最晚的内部时间戳，用来人工核对「这次真的跑了」而不是缓存回放。
    $stamps = $rows | Sort-Object Stamp
    Write-Host "XML 内部时间戳：$($stamps[0].Stamp) .. $($stamps[-1].Stamp)"
    Write-Host "当前时刻：$((Get-Date).ToUniversalTime().ToString('yyyy-MM-ddTHH:mm:ss.fffZ'))"
}

$built = @()
if ($Target -eq 'both' -or $Target -eq 'debug') {
    Invoke-Gradle @(':app:assembleDebug')
    $built += Get-ApkEvidence -Path (Join-Path $Root 'app\build\outputs\apk\debug\app-debug.apk') -Label 'debug'
}
if ($Target -eq 'both' -or $Target -eq 'release') {
    Invoke-Gradle @(':app:assembleRelease')
    # 1.0.0 起 release 用 1.0 发布 keystore 签名（app/build.gradle.kts 读 ../shiguang-signing/signing.properties）：
    # 签出来叫 app-release.apk；找不到就是没配上签名，直接报错，不能把 unsigned 当 release 发。
    $signedApk = Join-Path $Root 'app\build\outputs\apk\release\app-release.apk'
    if (-not (Test-Path -LiteralPath $signedApk)) {
        throw "没有签名版 release：$signedApk（检查 ../shiguang-signing/signing.properties）"
    }
    $built += Get-ApkEvidence -Path $signedApk -Label 'release'
}

# 拷进 dist/ 并写 SHA256SUMS.txt。
# 用「摘要 + 两空格 + 文件名」的 GNU 格式：既方便人读，也能被 sha256sum -c 直接校验。
$dist = Join-Path $Root 'dist'
New-Item -ItemType Directory -Force -Path $dist | Out-Null

$lines = @()
foreach ($item in $built) {
    $name = switch ($item.Label) {
        'debug' { "shiguang-$Version-debug.apk" }
        'release' { "shiguang-$Version-release.apk" }
    }
    Copy-Item -LiteralPath $item.File.FullName -Destination (Join-Path $dist $name) -Force
    $lines += "$($item.Sha256)  $name"
}

if ($lines.Count -gt 0) {
    # 追加而不是覆盖：一次只出 debug 时不该把 release 的摘要抹掉。
    $sumFile = Join-Path $dist 'SHA256SUMS.txt'
    $existing = if (Test-Path -LiteralPath $sumFile) {
        Get-Content -LiteralPath $sumFile | Where-Object { $_ -match '\S' }
    } else { @() }
    $merged = @()
    # 只保留「这次没重出的包」的旧行。
    #
    # 不要写成 `if ($lines -notmatch [regex]::Escape($nm))`：$-notmatch 用在数组上返回
    # 「不匹配的那些元素」，-Target both 时它非空、恒为真，旧行就会永远保留下来，
    # 同一文件名的旧 hash 一行行攒下去（K29）。先把新行里的文件名抽出来再比。
    $newNames = @($lines | ForEach-Object { ($_ -split '\s+', 2)[1] })
    foreach ($old in $existing) {
        $nm = ($old -split '\s+', 2)[1]
        if ($newNames -notcontains $nm) { $merged += $old }
    }
    $merged += $lines
    # 用 UTF8(no BOM) 写：Windows PowerShell 5.1 的 `-Encoding utf8` 会加 BOM，
    # 而带 BOM 的 SHA256SUMS 在 `sha256sum -c` 下第一行永远校验失败（BOM 被当成文件名的一部分）。
    $sorted = @($merged | Sort-Object)
    [System.IO.File]::WriteAllLines($sumFile, $sorted, (New-Object System.Text.UTF8Encoding($false)))
    Write-Host "`n已写入 $sumFile" -ForegroundColor Green
}

Write-Host "`n完成。安装：powershell -File scripts\install-debug.ps1" -ForegroundColor Green
