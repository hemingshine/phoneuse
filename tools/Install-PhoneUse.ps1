#Requires -Version 5.1
[CmdletBinding(DefaultParameterSetName='InstallAndStart')]
param(
    [string]$Serial,
    [string]$Adb,
    [string]$ApkDir,
    [Parameter(ParameterSetName='Inspect')][switch]$CheckOnly,
    [Parameter(ParameterSetName='Install')][switch]$InstallOnly,
    [Parameter(ParameterSetName='Start')][switch]$StartOnly,
    [Parameter(ParameterSetName='InstallAndStart')]
    [Parameter(ParameterSetName='Start')][switch]$Configure
)
$ErrorActionPreference = 'Stop'
$PSNativeCommandUseErrorActionPreference = $false
$agent = 'dev.phoneuse.v2.agent'
$pad = 'dev.phoneuse.v2.pad'
if (!$Adb) {
    $onPath = Get-Command adb -CommandType Application -ErrorAction SilentlyContinue | Select-Object -First 1
    $candidates = @()
    if ($onPath) { $candidates += $onPath.Source }
    $sdk = @($env:ANDROID_HOME, $env:ANDROID_SDK_ROOT)
    if ($env:LOCALAPPDATA) { $sdk += (Join-Path $env:LOCALAPPDATA 'Android\Sdk') }
    if (Test-Path -LiteralPath 'E:\Android\Sdk' -PathType Container) { $sdk += 'E:\Android\Sdk' }
    foreach ($dir in $sdk) {
        if ($dir -and (Test-Path -LiteralPath $dir -PathType Container)) {
            $binary = if ($env:OS -eq 'Windows_NT') { 'adb.exe' } else { 'adb' }
            $candidates += (Join-Path $dir "platform-tools/$binary")
        }
    }
    $Adb = $candidates | Where-Object { Test-Path -LiteralPath $_ -PathType Leaf } | Select-Object -First 1
}
if (!$Adb -or !(Test-Path -LiteralPath $Adb -PathType Leaf)) {
    throw 'Android SDK Platform Tools not found. Provide -Adb <full path to adb.exe>.'
}
$available = @(& $Adb devices | ForEach-Object { if ($_ -match '^(\S+)\s+device\s*$') { $Matches[1] } })
if ($LASTEXITCODE -ne 0 -or !$available.Count) { throw 'Start an emulator and check adb devices.' }
if (!$Serial) {
    if ($available.Count -eq 1) { $Serial = $available[0] }
    else {
        Write-Host ('Connected devices: ' + ($available -join ', '))
        $Serial = Read-Host 'Enter the exact emulator serial'
    }
}
if ($Serial -notmatch '^[a-zA-Z0-9_.:\[\]-]+$' -or $available -cnotcontains $Serial) {
    throw 'Select an online emulator by its exact adb serial. No device was changed.'
}
function Invoke-PhoneAdb {
    $result = & $Adb -s $Serial @args
    if ($LASTEXITCODE -ne 0) { throw "ADB command failed on $Serial. Check the device and Android version." }
    $result
}
function Read-PhoneValue([string]$Command) {
    ((Invoke-PhoneAdb shell $Command) -join '').Trim()
}
function Get-InstalledDigest([string]$Package) {
    $path = Read-PhoneValue "pm path $Package 2>/dev/null | head -n 1"
    if (!$path) { return '' }
    if ($path -notmatch '^package:(/data/app/[A-Za-z0-9_./~+=-]+\.apk)$') { throw "Unexpected installation path for $Package." }
    $digest = Read-PhoneValue ("sha256sum " + $Matches[1])
    if ($digest -notmatch '^([0-9a-fA-F]{64})\s') { throw "Could not verify $Package." }
    $Matches[1]
}
function Test-ActiveSession {
    $ready = Read-PhoneValue "run-as $agent cat session.ready 2>/dev/null || true"
    $process = Read-PhoneValue "pidof $agent || true"
    if ($ready -notmatch '^\d+$' -or $ready -ne $process) { return $false }
    $idle = Read-PhoneValue "run-as $agent cat session.idle 2>/dev/null || true"
    if ($idle -eq $ready) { return $true }
    $display = (Invoke-PhoneAdb shell dumpsys display | Select-String 'DisplayDeviceInfo\{"PhoneUse V2".*owner dev\.phoneuse\.v2\.agent') -join ' '
    return ($display -match 'FLAG_TRUSTED' -and $display -match 'FLAG_OWN_FOCUS' -and $display -match 'FLAG_STEAL_TOP_FOCUS_DISABLED')
}
$api = [int](Read-PhoneValue 'getprop ro.build.version.sdk')
if ($api -lt 35) { throw "Android 15 (API 35) or newer required. This device is API $api." }
if ((Read-PhoneValue 'getprop sys.boot_completed') -ne '1') { throw 'Wait for Android to finish booting.' }
if ($Serial -notmatch '^emulator-\d+$' -and (Read-PhoneValue 'getprop ro.kernel.qemu') -ne '1' -and
    (Read-PhoneValue 'getprop ro.boot.qemu') -ne '1') {
    throw 'Not identified as an Android emulator. This installer does not target physical phones.'
}
Write-Host "PhoneUse V2 | $Serial | API $api"
$agentHash = Get-InstalledDigest $agent
$padHash = Get-InstalledDigest $pad
$active = $agentHash -and (Test-ActiveSession)
$owner = (Invoke-PhoneAdb shell dumpsys activity processes | Select-String 'ActiveInstrumentation') -join ' '
if ($CheckOnly) {
    [pscustomobject]@{Serial=$Serial; Api=$api; AgentInstalled=[bool]$agentHash; PadInstalled=[bool]$padHash; SessionReady=[bool]$active}
    return
}
if (!$StartOnly) {
    if (!$ApkDir) {
        $ApkDir = $PSScriptRoot
        if (!(Test-Path (Join-Path $ApkDir 'agent.apk'))) { $ApkDir = Join-Path $PSScriptRoot '..\build\phoneuse' }
    }
    $changes = @()
    foreach ($item in @(@('agent',$agent,$agentHash),@('pad',$pad,$padHash))) {
        $file = Join-Path $ApkDir ($item[0] + '.apk')
        if (!(Test-Path -LiteralPath $file -PathType Leaf)) { throw "Missing $file. Run gradlew.bat emulatorApks first." }
        $hash = (Get-FileHash -LiteralPath $file -Algorithm SHA256).Hash
        if ($item[2] -ne $hash) { $changes += [pscustomobject]@{Package=$item[1]; File=$file; Hash=$hash} }
    }
    if ($changes.Count -gt 0 -and $agentHash) {
        if ($active -or $owner -match 'dev\.phoneuse\.v2\.agent/demo\.Session' -or (Read-PhoneValue "run-as $agent ls no_backup/task.v1 2>/dev/null || true")) {
            throw 'A running session or saved task exists. Finish the task and exit the V2 session before upgrading.'
        }
    }
    foreach ($entry in $changes) {
        $installed = & $Adb -s $Serial install -r --no-incremental $entry.File
        if ($LASTEXITCODE -ne 0 -or !($installed -match 'Success')) {
            throw "Install failed. Android requires the same certificate for updates. No uninstall was attempted. $installed"
        }
        if ((Get-InstalledDigest $entry.Package) -ne $entry.Hash) { throw "Installed APK hash mismatch: $($entry.Package)" }
        Write-Host "Installed and verified $($entry.Package)"
    }
    if ($InstallOnly) { Write-Host 'Both APKs verified. Run with -StartOnly to start the agent.'; return }
} elseif (!$agentHash) { throw 'Install the V2 agent first.' }

if ($active) {
    if ($Configure) { throw 'Exit the current session before changing the model key.' }
    Invoke-PhoneAdb shell am start -n "$agent/demo.Console" | Out-Null
    return
}
if ($owner -match 'dev\.phoneuse(?:\.v2)?\.agent/demo\.Session') { throw 'Exit the previous PhoneUse session first.' }
Invoke-PhoneAdb shell pm grant $agent android.permission.POST_NOTIFICATIONS
Invoke-PhoneAdb shell appops set $agent SYSTEM_ALERT_WINDOW allow
Invoke-PhoneAdb shell run-as $agent id | Out-Null
$hasKey = Read-PhoneValue "run-as $agent ls no_backup/model.v1 2>/dev/null || true"
$inputKey = $Configure -or !$hasKey
try {
    if ($inputKey) {
        $secret = Read-Host 'DeepSeek API key for this emulator' -AsSecureString
        try {
            if ($secret.Length -lt 16 -or $secret.Length -gt 512) { throw 'Invalid key length.' }
            [System.Net.NetworkCredential]::new('', $secret).Password |
                & $Adb -s $Serial shell -T "run-as $agent sh -c 'umask 077; cat > session.key'"
            if ($LASTEXITCODE -ne 0) { throw 'Could not supply the model key.' }
        } finally { $secret.Dispose() }
    }
    Invoke-PhoneAdb shell "am instrument -w $agent/demo.Session >/data/local/tmp/phoneuse-v2.session 2>&1 </dev/null &" | Out-Null
    for ($n=0; $n -lt 35; $n++) {
        Start-Sleep -Milliseconds 750
        if (Test-ActiveSession) {
            Start-Sleep -Seconds 1
            if (Test-ActiveSession) { Write-Host "PhoneUse V2 ready on $Serial"; return }
        }
    }
    throw 'Session startup failed. Check the emulator for trusted virtual display support and inspect adb logcat -s PhoneUse.'
} finally {
    if ($inputKey) { Invoke-PhoneAdb shell "run-as $agent rm -f session.key" | Out-Null }
}

