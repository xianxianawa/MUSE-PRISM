# 阶段四稳定性测试 §1：导航反复切换 + 内存采样（ADR-031 播放器优先结构）
# 用法：pwsh -File scripts/stress-nav.ps1 -Serial emulator-5554 -Rounds 20
# 结构：播放页(根) → ≡ 菜单 → [曲库|最近播放|发现|音乐来源|插件|设置] → back → back → 播放页
param(
    [string]$Serial = "emulator-5554",
    [int]$Rounds = 20,
    [string]$Adb = "D:\Android\sdk\platform-tools\adb.exe"
)
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
$ErrorActionPreference = "Continue"

function Adb { & $Adb -s $Serial @args 2>&1 | ForEach-Object { [string]$_ } }
function Dump {
    Adb shell uiautomator dump /sdcard/ui.xml | Out-Null
    Adb pull /sdcard/ui.xml "$env:TEMP\stress-ui.xml" | Out-Null
    Get-Content "$env:TEMP\stress-ui.xml" -Raw -Encoding utf8
}
function Center($xml, $pattern) {
    $m = [regex]::Match($xml, $pattern)
    if (-not $m.Success) { return $null }
    $cx = [int](([int]$m.Groups[1].Value + [int]$m.Groups[3].Value) / 2)
    $cy = [int](([int]$m.Groups[2].Value + [int]$m.Groups[4].Value) / 2)
    return @($cx, $cy)
}
function Tap($xy) { if ($xy) { Adb shell input tap $xy[0] $xy[1] | Out-Null; return $true }; return $false }
function Pss {
    $raw = (Adb shell dumpsys meminfo com.muse.android) -join "`n"
    [int]([regex]::Match($raw, 'TOTAL PSS:\s+(\d+)').Groups[1].Value) / 1024
}
function Alive { (Adb shell pidof com.muse.android).Trim() -ne "" }

$menuItems = @('曲库', '最近播放', '发现', '音乐来源', '插件', '设置')

Write-Host "=== 阶段四 §1 导航压力（播放器优先结构）==="
Write-Host "设备 $Serial  轮数 $Rounds  $(Get-Date -Format 'HH:mm:ss')"
Adb shell am force-stop com.muse.android | Out-Null
Start-Sleep 1
Adb logcat -c | Out-Null
Adb logcat -c -b crash | Out-Null
Adb shell am start -n com.muse.android/.MainActivity | Out-Null
Start-Sleep 12
$base = Pss
Write-Host "  启动基线 PSS: $base MB"

$crashed = $false; $max = $base; $navFail = 0
$t0 = Get-Date
for ($i = 1; $i -le $Rounds; $i++) {
    $target = $menuItems[($i - 1) % $menuItems.Count]
    # 播放页 → 菜单
    if (-not (Tap (Center (Dump) 'content-desc="菜单"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'))) { $navFail++; }
    Start-Sleep -Milliseconds 1500
    # 菜单 → 目标页
    if (-not (Tap (Center (Dump) ('text="' + [regex]::Escape($target) + '"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"')))) { $navFail++ }
    Start-Sleep -Milliseconds 2500
    # 二级页滚一屏（曲库 / 最近播放 / 发现有列表）
    if ($target -in @('曲库', '最近播放', '发现')) {
        Adb shell input swipe 540 1800 540 800 300 | Out-Null
        Start-Sleep -Milliseconds 1200
    }
    # back → 菜单 → back → 播放页
    Adb shell input keyevent 4 | Out-Null
    Start-Sleep -Milliseconds 1200
    Adb shell input keyevent 4 | Out-Null
    Start-Sleep -Milliseconds 1500
    # 确认回到播放页（菜单按钮可见）
    if (-not (Dump).Contains('content-desc="菜单"')) { $navFail++; Adb shell am start -n com.muse.android/.MainActivity | Out-Null; Start-Sleep 3 }

    if ($i % 5 -eq 0) {
        if (-not (Alive)) { $crashed = $true; Write-Host "  ✗ 第 $i 轮进程消失"; break }
        $p = Pss; if ($p -gt $max) { $max = $p }
        Write-Host ("  第 {0,3} 轮（{1}）  PSS {2,4} MB   t={3:N0}s" -f $i, $target, $p, ((Get-Date) - $t0).TotalSeconds)
    }
}

$crashLog = (Adb logcat -d -b crash) -join "`n"
$anrs = ([regex]::Matches($crashLog, 'ANR in com\.muse')).Count
$fatals = ([regex]::Matches($crashLog, 'FATAL EXCEPTION')).Count
Write-Host ""
Write-Host "=== 结果 ==="
Write-Host "  存活 $(-not $crashed) | ANR $anrs | FATAL $fatals | 导航失败 $navFail | 基线 $base MB | 峰值 $max MB | 增长 $($max - $base) MB | 耗时 $([int]((Get-Date) - $t0).TotalSeconds)s"
if ($fatals -gt 0) {
    Write-Host "=== FATAL 详情 ==="
    ($crashLog -split "`n") | Where-Object { $_ -match 'FATAL|Exception|at com\.muse' } | Select-Object -First 20 | ForEach-Object { "  " + $_.Substring(0, [Math]::Min(160, $_.Length)) }
}
