param([Parameter(Mandatory=$true)][ValidateSet('V1','V2')][string]$Version)
$ErrorActionPreference = 'Stop'
$adb = 'E:\Android\Sdk\platform-tools\adb.exe'
$serial = 'emulator-5572'
$folder = if ($Version -eq 'V2') { 'prototype-v2' } else { 'prototype' }
$other = if ($Version -eq 'V2') { 'dev.phoneuse.agent' } else { 'dev.phoneuse.v2.agent' }
$otherVersion = if ($Version -eq 'V2') { 'V1' } else { 'V2' }
$scriptPath = Join-Path $PSScriptRoot "$folder\Start-PhoneUse.ps1"

function Invoke-PhoneUseDevice {
    $result = & $adb -s $serial @args
    if ($LASTEXITCODE -ne 0) { throw '无法核实模拟器状态，未切换版本。' }
    $result
}

function Test-PhoneUseIdle {
    # Both markers must belong to this live process. A suspended task may also
    # have released its display, so check for its checkpoint separately.
    $ready = ((Invoke-PhoneUseDevice shell run-as $other cat session.ready) -join '').Trim()
    $idle = ((Invoke-PhoneUseDevice shell run-as $other cat session.idle) -join '').Trim()
    $files = Invoke-PhoneUseDevice shell run-as $other ls no_backup
    $live = ((Invoke-PhoneUseDevice shell pidof $other) -join '').Trim()
    return ($live -match '^\d+$' -and $live -eq $ready -and $live -eq $idle -and
        -not ($files -match '^task\.v1(?:\.|$)'))
}

$lock = New-Object System.Threading.Mutex($false,'Local\PhoneUse_CN35_VersionSwitch')
$acquired = $false
try {
    try { $acquired = $lock.WaitOne(0) } catch [System.Threading.AbandonedMutexException] { $acquired = $true }
    if (!$acquired) { throw '已有版本正在启动，请等启动完成后再切换。' }
    if (!(Test-Path -LiteralPath $scriptPath -PathType Leaf)) { throw "找不到 $Version 的启动脚本 $scriptPath" }
    Write-Host "正在启动 PhoneUse $Version，请等待模拟器和控制台就绪。"
    $devices = & $adb devices
    if ($LASTEXITCODE -ne 0) { throw 'ADB 未就绪，请检查 Android SDK。' }
    # With no running device, let the selected version handle cold boot.
    if ($devices -match '^emulator-5572\s+device\s*$') {
        if ((Invoke-PhoneUseDevice emu avd name | Select-Object -First 1).Trim() -ne 'PhoneUse_CN_35') {
            throw '端口 5572 指向其他设备，已取消启动。'
        }
        $sessions = (Invoke-PhoneUseDevice shell dumpsys activity processes | Select-String 'ActiveInstrumentation') -join ' '
        if ($sessions.Contains("$other/demo.Session")) {
            try { $safe = Test-PhoneUseIdle } catch { $safe = $false }
            if (!$safe) { throw "$otherVersion 正在执行、保留了待续任务或未能核实空闲。请先在 $otherVersion 中完成任务，再切换。" }
            Write-Host "正在关闭空闲的 $otherVersion 会话，保留应用数据。"
            Invoke-PhoneUseDevice shell am force-stop $other
            for ($i=0; $i -lt 15; $i++) {
                Start-Sleep -Milliseconds 200
                $sessions = (Invoke-PhoneUseDevice shell dumpsys activity processes | Select-String 'ActiveInstrumentation') -join ' '
                if (!$sessions.Contains("$other/demo.Session")) { break }
            }
            if ($sessions.Contains("$other/demo.Session")) { throw "$otherVersion 尚未释放自动化服务，请稍后重试。" }
        }
    }
    & $scriptPath
} finally {
    if ($acquired) { $lock.ReleaseMutex() }
    $lock.Dispose()
}
