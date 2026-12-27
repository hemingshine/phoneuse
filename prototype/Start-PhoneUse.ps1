# Requires Windows PowerShell 5.1 or PowerShell 7. No background daemon.
$ErrorActionPreference='Stop'
$env:PSModulePath="$PSHOME\Modules;"+$env:PSModulePath
Import-Module "$PSHOME\Modules\Microsoft.PowerShell.Security\Microsoft.PowerShell.Security.psd1" -ErrorAction Stop
$env:ANDROID_HOME='E:\Android\Sdk'
$env:ANDROID_AVD_HOME='E:\Android\Avd'
$adb="$env:ANDROID_HOME\platform-tools\adb.exe"
$out='E:\Android\Setup\PhoneUseAgent'
$mutex=New-Object System.Threading.Mutex($false,'Local\PhoneUse_CN35_Start')
if(!$mutex.WaitOne(0)){return}
function Invoke-Device {
    $result=& $adb -s emulator-5572 @args
    if($LASTEXITCODE -ne 0){throw '模拟器连接失败，请重新启动 PhoneUse CN Pixel 8。'}
    $result
}
function Test-Ready {
    $ready=(& $adb -s emulator-5572 shell 'run-as dev.phoneuse.agent cat session.ready 2>/dev/null') -join ''
    if($ready -notmatch '^\d+$'){return $false}
    if($ready -ne ((& $adb -s emulator-5572 shell pidof dev.phoneuse.agent) -join '')){return $false}
    $idle=(& $adb -s emulator-5572 shell 'run-as dev.phoneuse.agent cat session.idle 2>/dev/null') -join ''
    if($idle -eq $ready){return $true}
    $line=(Invoke-Device shell dumpsys display | Select-String 'DisplayDeviceInfo\{"PhoneUse".*owner dev.phoneuse.agent') -join ''
    return ($line -match 'FLAG_TRUSTED' -and $line -match 'FLAG_OWN_FOCUS' -and $line -match 'FLAG_STEAL_TOP_FOCUS_DISABLED')
}
try{
    $attached=& $adb devices
    if(!($attached -match '^emulator-5572\s') -and !(Get-CimInstance Win32_Process -Filter "Name like 'qemu%'" | Where-Object {$_.CommandLine -match 'PhoneUse_CN_35'})){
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
        Invoke-Device shell am start -n dev.phoneuse.agent/demo.Console | Out-Null
        return
    }
    Start-Sleep 5
    foreach($name in 'agent','pad'){
        if(!((Invoke-Device shell pm path "dev.phoneuse.$name") -match '^package:')){
            if(!((Invoke-Device install --no-incremental "$out\$name.apk") -match 'Success')){throw '安装调试包失败。'}
        }
    }
    Invoke-Device shell pm grant dev.phoneuse.agent android.permission.POST_NOTIFICATIONS
    Invoke-Device shell appops set dev.phoneuse.agent SYSTEM_ALERT_WINDOW allow
    $saved=Invoke-Device shell 'run-as dev.phoneuse.agent ls no_backup/model.v1 2>/dev/null || echo absent'
    if($saved -ne 'no_backup/model.v1'){
    if(!(Test-Path "$out\deepseek.dpapi")){throw '模型尚未配置，请运行 prototype\configure.ps1。'}
    $secret=Get-Content "$out\deepseek.dpapi" | ConvertTo-SecureString
    try{
        [System.Net.NetworkCredential]::new('', $secret).Password | & $adb -s emulator-5572 shell -T "run-as dev.phoneuse.agent sh -c 'umask 077; cat > session.key'"
        if($LASTEXITCODE -ne 0){throw '模型配置载入失败。'}
    }finally{$secret.Dispose()}
    }
    try{
        Invoke-Device shell 'am instrument -w dev.phoneuse.agent/demo.Session >/data/local/tmp/phoneuse.session 2>&1 </dev/null &'
        for($i=0;$i -lt 30;$i++){
            Start-Sleep -Milliseconds 750
            if(Test-Ready){Start-Sleep 4; if(Test-Ready){return}}
        }
        throw '可信副屏未就绪，请重新打开 PhoneUse CN Pixel 8。'
    }finally{Invoke-Device shell 'run-as dev.phoneuse.agent rm -f session.key'}
}catch{
    ($_.Exception.Message+' '+$_.ScriptStackTrace) | Set-Content (Join-Path $out 'startup-error.txt') -Encoding utf8
    if($env:PHONEUSE_TEST -eq '1'){throw}
    Add-Type -AssemblyName PresentationFramework
    [System.Windows.MessageBox]::Show($_.Exception.Message,'PhoneUse') | Out-Null
}finally{$mutex.ReleaseMutex();$mutex.Dispose()}






