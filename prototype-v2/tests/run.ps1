param([switch]$CompileOnly)
$ErrorActionPreference='Stop'
$PSNativeCommandUseErrorActionPreference=$true
$java='E:\Android\Android Studio\jbr\bin\java.exe'
$k='E:\Android\Android Studio\plugins\Kotlin\kotlinc'
$cor="$k\lib\kotlinx-coroutines-core-jvm.jar"
$out=Join-Path $PSScriptRoot '..\build-local'
New-Item -ItemType Directory -Force $out | Out-Null
& $java "-Dkotlin.home=$k" -cp "$k\lib\*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -jvm-target 17 -classpath $cor -d "$out\checks.jar" "$PSScriptRoot\..\src\Operations.kt" "$PSScriptRoot\..\src\Review.kt" "$PSScriptRoot\..\src\CollectionRun.kt" "$PSScriptRoot\..\src\ToolLoop.kt" "$PSScriptRoot\..\src\Projection.kt" "$PSScriptRoot\..\src\Exploration.kt" "$PSScriptRoot\..\src\Strategy.kt" "$PSScriptRoot\..\src\Approval.kt" "$PSScriptRoot\..\src\ControlMenu.kt" "$PSScriptRoot\..\src\StateEvidence.kt" "$PSScriptRoot\..\src\ModelProtocol.kt" "$PSScriptRoot\..\src\LauncherDirectory.kt" "$PSScriptRoot\..\src\ProgressBoard.kt" "$PSScriptRoot\..\src\CollectionProof.kt" "$PSScriptRoot\..\src\ExecutionPolicy.kt" "$PSScriptRoot\..\src\PageEvidence.kt" "$PSScriptRoot\..\src\ObservationPolicy.kt" "$PSScriptRoot\V2Checks.kt" "$PSScriptRoot\Checks.kt"
if($LASTEXITCODE){throw "Kotlin compilation failed"}
if($CompileOnly){return}
& $java -cp "$out\checks.jar;$cor;$k\lib\kotlin-stdlib.jar" demo.ChecksKt





