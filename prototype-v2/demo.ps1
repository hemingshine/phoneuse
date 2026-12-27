param([string]$Serial='emulator-5572',[switch]$Run,[switch]$SkipBuild)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$env:JAVA_HOME='E:\Android\Android Studio\jbr'
$env:Path="$env:JAVA_HOME\bin;E:\Android\Sdk\build-tools\36.0.0;E:\Android\Sdk\platform-tools;$env:Path"
$k='E:\Android\Android Studio\plugins\Kotlin\kotlinc'
$android='E:\Android\Sdk\platforms\android-36\android.jar'
$cor="$k\lib\kotlinx-coroutines-core-jvm.jar"
$out=(Join-Path $PSScriptRoot 'build-local')
New-Item -ItemType Directory -Force $out | Out-Null
Push-Location $out
try {
if(!$SkipBuild){
$files=@((Get-ChildItem "$PSScriptRoot\src\*.kt").FullName) + (Resolve-Path "$PSScriptRoot\..\pad\src\main\kotlin\demo\Pad.kt").Path
java "-Dkotlin.home=$k" -cp "$k\lib\*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -jvm-target 17 -classpath "$cor;$android" -d agent.jar $files
d8.bat --lib $android --min-api 35 --output . agent.jar "$k\lib\kotlin-stdlib.jar" $cor
if(!(Test-Path debug.p12)){keytool -genkeypair -keystore debug.p12 -alias demo -storepass labtest -keyalg RSA -validity 365 -dname 'CN=PhoneUse Debug'}
foreach($name in 'pad','agent'){
 if($name -eq 'agent'){
  aapt2.exe compile --dir "$PSScriptRoot\res" -o icons.zip
  aapt2.exe link -I $android --manifest "$PSScriptRoot\agent.xml" -o raw.apk icons.zip
 }else{aapt2.exe link -I $android --manifest "$PSScriptRoot\$name.xml" -o raw.apk}
 jar uf raw.apk classes.dex
 zipalign.exe -f 4 raw.apk aligned.apk
 apksigner.bat sign --ks debug.p12 --ks-pass pass:labtest --out "$name.apk" aligned.apk
}
}
if($Run){
if($Serial -notmatch '^emulator-\d+$' -or (adb.exe -s $Serial emu avd name | Select-Object -First 1).Trim() -ne 'PhoneUse_CN_35'){throw 'Requires PhoneUse_CN_35'}
$owner=(adb.exe -s $Serial shell dumpsys activity instrumentation) -join ' '
if($owner -match 'dev\.phoneuse\.agent[/\s}]'){throw '原版会话仍在运行。请先从原版退出会话，避免争用系统自动化服务。'}
foreach($name in 'pad','agent'){adb.exe -s $Serial install -r --no-incremental "$name.apk"}
adb.exe -s $Serial shell pm grant dev.phoneuse.v2.agent android.permission.POST_NOTIFICATIONS
adb.exe -s $Serial shell appops set dev.phoneuse.v2.agent SYSTEM_ALERT_WINDOW allow
if(Test-Path "$out\deepseek.dpapi"){
 $secret=Get-Content "$out\deepseek.dpapi" | ConvertTo-SecureString
 [System.Net.NetworkCredential]::new('', $secret).Password | adb.exe -s $Serial shell -T "run-as dev.phoneuse.v2.agent sh -c 'umask 077; cat > session.key'"
 $secret.Dispose()
}
adb.exe -s $Serial shell "am instrument -w dev.phoneuse.v2.agent/demo.Session >/data/local/tmp/phoneuse-v2.session 2>&1 </dev/null &"
Start-Sleep -Seconds 2
$state=adb.exe -s $Serial shell dumpsys activity activities
if(($state -join ' ') -notmatch 'dev.phoneuse.v2.agent/demo.Console'){throw 'Session did not start. Check logcat -s PhoneUse'}
}
}finally{Pop-Location}

