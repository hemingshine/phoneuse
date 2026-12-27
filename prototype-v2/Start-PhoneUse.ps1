param([switch]$UseExistingConfig)
# Requires Windows PowerShell 5.1 or PowerShell 7. No background daemon.
$ErrorActionPreference='Stop'
$env:PSModulePath="$PSHOME\Modules;"+$env:PSModulePath
Import-Module "$PSHOME\Modules\Microsoft.PowerShell.Security\Microsoft.PowerShell.Security.psd1" -ErrorAction Stop
$env:ANDROID_HOME='E:\Android\Sdk'
$env:ANDROID_AVD_HOME='E:\Android\Avd'
$adb="$env:ANDROID_HOME\platform-tools\adb.exe"
$out=(Join-Path $PSScriptRoot 'build-local')
$mutex=New-Object System.Threading.Mutex($false,'Local\PhoneUse_CN35_V2_Start')
if(!$mutex.WaitOne(0)){return}
function Invoke-Device {
    $result=& $adb -s emulator-5572 @args
    if($LASTEXITCODE -ne 0){throw '模拟器连接失败，请重新启动 V2 启动脚本。'}
    $result
}
function Test-Ready {
    $ready=(& $adb -s emulator-5572 shell 'run-as dev.phoneuse.v2.agent cat session.ready 2>/dev/null') -join ''
    if($ready -notmatch '^\d+$'){return $false}
    if($ready -ne ((& $adb -s emulator-5572 shell pidof dev.phoneuse.v2.agent) -join '')){return $false}
    $idle=(& $adb -s emulator-5572 shell 'run-as dev.phoneuse.v2.agent cat session.idle 2>/dev/null') -join ''
    if($idle -eq $ready){return $true}
    $line=(Invoke-Device shell dumpsys display | Select-String 'DisplayDeviceInfo\{"PhoneUse V2".*owner dev.phoneuse.v2.agent') -join ''
    return ($line -match 'FLAG_TRUSTED' -and $line -match 'FLAG_OWN_FOCUS' -and $line -match 'FLAG_STEAL_TOP_FOCUS_DISABLED')
}
try{
    $attached=& $adb devices
    if(!($attached -match '^emulator-5572\s') -and !(Test-Path "$env:ANDROID_AVD_HOME\PhoneUse_CN_35.avd\hardware-qemu.ini.lock")){
        Start-Process -FilePath "$env:ANDROID_HOME\emulator\emulator.exe" -ArgumentList '-avd PhoneUse_CN_35 -port 5572 -no-snapshot -no-boot-anim -timezone Asia/Shanghai -dns-server 223.6.6.6,114.114.115.115' -WorkingDirectory "$env:ANDROID_HOME\emulator" -WindowStyle Hidden
    }
    $until=(Get-Date).AddMinutes(3)
    do{
        if((Get-Date) -gt $until){throw '等待模拟器开机超时。'}
        Start-Sleep -Milliseconds 800
        $attached=& $adb devices
        $booted=$false
        if($attached -match '^emulator-5572\s+device'){
            try{
                $booted=((Invoke-Device shell getprop sys.boot_completed) -eq '1') -and
                    ((Invoke-Device shell getprop sys.user.0.ce_available) -eq 'true')
            }catch{$booted=$false}
        }
    }until($booted)
    if((Invoke-Device emu avd name | Select-Object -First 1).Trim() -ne 'PhoneUse_CN_35'){throw '端口 5572 被其他设备占用。'}
    if(Test-Ready){
        Invoke-Device shell am start -n dev.phoneuse.v2.agent/demo.Console | Out-Null
        return
    }
    $owner=(Invoke-Device shell dumpsys activity processes | Select-String 'ActiveInstrumentation') -join ' '
    if($owner -match 'dev\.phoneuse\.agent[/\s}]'){throw '原版会话仍在运行。请先从原版退出会话，避免争用系统自动化服务。'}
    Start-Sleep 5
    foreach($name in 'agent','pad'){
        if(!((Invoke-Device shell "pm path dev.phoneuse.v2.$name 2>/dev/null || echo absent") -match '^package:')){
            if(!((Invoke-Device install --no-incremental "$out\$name.apk") -match 'Success')){throw '安装调试包失败。'}
        }
    }
    Invoke-Device shell pm grant dev.phoneuse.v2.agent android.permission.POST_NOTIFICATIONS
    Invoke-Device shell appops set dev.phoneuse.v2.agent SYSTEM_ALERT_WINDOW allow
    $saved=Invoke-Device shell 'run-as dev.phoneuse.v2.agent ls no_backup/model.v1 2>/dev/null || echo absent'
    if($saved -ne 'no_backup/model.v1'){
    $configFile=Join-Path $out 'deepseek.dpapi'
    if($UseExistingConfig -and !(Test-Path $configFile)){$configFile='E:\Android\Setup\PhoneUseAgent\deepseek.dpapi'}
    if(!(Test-Path $configFile)){throw '模型尚未配置，请运行 prototype-v2\configure.ps1。'}
    $secret=Get-Content -LiteralPath $configFile | ConvertTo-SecureString
    try{
        [System.Net.NetworkCredential]::new('', $secret).Password | & $adb -s emulator-5572 shell -T "run-as dev.phoneuse.v2.agent sh -c 'umask 077; cat > session.key'"
        if($LASTEXITCODE -ne 0){throw '模型配置载入失败。'}
    }finally{$secret.Dispose()}
    }
    try{
        Invoke-Device shell 'am instrument -w dev.phoneuse.v2.agent/demo.Session >/data/local/tmp/phoneuse-v2.session 2>&1 </dev/null &'
        for($i=0;$i -lt 30;$i++){
            Start-Sleep -Milliseconds 750
            if(Test-Ready){Start-Sleep 4; if(Test-Ready){return}}
        }
        throw '可信副屏未就绪，请重新打开 V2 启动脚本。'
    }finally{Invoke-Device shell 'run-as dev.phoneuse.v2.agent rm -f session.key'}
}catch{
    ($_.Exception.Message+' '+$_.ScriptStackTrace) | Set-Content (Join-Path $out 'startup-error.txt') -Encoding utf8
    if($env:PHONEUSE_TEST -eq '1'){throw}
    Add-Type -AssemblyName PresentationFramework
    [System.Windows.MessageBox]::Show($_.Exception.Message,'PhoneUse V2') | Out-Null
}finally{$mutex.ReleaseMutex();$mutex.Dispose()}
