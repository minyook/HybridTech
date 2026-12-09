param(
    [string]$Serial = 'R3CX10HP8SX',
    [string]$RunLabel = 'sis-20261207-offline',
    [int]$Repeats = 3,
    [string]$Ids = '',
    [switch]$Offline,
    [string]$Fixture = 'presentation-sis-20261207.json'
)
$ErrorActionPreference = 'Stop'
$workspace = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
if ($RunLabel -notmatch '^[a-zA-Z0-9_-]+$') { throw 'Invalid run label' }
if ($Fixture -notmatch '^[a-zA-Z0-9_-]+\.json$') { throw 'Invalid fixture name' }
if ($Ids -and $Ids -notmatch '^[a-zA-Z0-9_-]+(?:,[a-zA-Z0-9_-]+)*$') { throw 'Ids must be one quoted comma-separated string.' }
$adb = 'C:/Users/limmi/AppData/Local/Android/Sdk/platform-tools/adb.exe'
$package = 'com.minyook.sllm2'
$target = Join-Path $workspace "tmp/final-review-20261207/$RunLabel"
New-Item -ItemType Directory -Path $target -Force | Out-Null
function Device([string[]]$Arguments) {
    $value = & $adb -s $Serial @Arguments
    if ($LASTEXITCODE -ne 0) { throw "ADB failed: $($Arguments -join ' ')" }
    return ($value -join "`n").Trim()
}
$network = @{
    wifi = Device @('shell','settings','get','global','wifi_on')
    mobileData = Device @('shell','settings','get','global','mobile_data')
}
$deviceApk = (Device @('shell','pm','path',$package)).Split("`n")[0].Replace('package:','').Trim()
$metadata = @{
    originalNetwork = $network
    device = Device @('shell','getprop','ro.product.model')
    android = Device @('shell','getprop','ro.build.version.release')
    firmware = Device @('shell','getprop','ro.build.display.id')
    installedApkSha256 = Device @('shell','sha256sum',$deviceApk)
    testApkSha256 = (Get-FileHash -LiteralPath (Join-Path $workspace 'app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk') -Algorithm SHA256).Hash
    offlineRequested = [bool]$Offline
    repeats = $Repeats
    ids = $Ids
    fixture = $Fixture
}
$metadata | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $target 'host-metadata.json') -Encoding utf8
Device @('shell','am','force-stop',$package) | Out-Null
Device @('shell','run-as',$package,'mkdir','-p','files/presentation-evaluation') | Out-Null
$backup = "files/presentation-evaluation/history-before-$RunLabel.xml"
Device @('shell','run-as',$package,'cp','shared_prefs/local_chat_history.xml',$backup) | Out-Null
$completed = $false
try {
    if ($Offline) {
        Device @('shell','svc','wifi','disable') | Out-Null
        Device @('shell','svc','data','disable') | Out-Null
    }
    $arguments = @('-s',$Serial,'shell','am','instrument','-w','-r',
        '-e','class','com.minyook.sllm2.SmartIntersectionPresentationEvaluationTest',
        '-e','runPresentationEvaluation','true','-e','runLabel',$RunLabel,'-e','repeats',"$Repeats",'-e','fixture',$Fixture)
    if ($Ids) { $arguments += @('-e','ids',$Ids) }
    $arguments += 'com.minyook.sllm2.test/androidx.test.runner.AndroidJUnitRunner'
    & $adb @arguments > (Join-Path $target 'instrumentation.log') 2>&1
    if ($LASTEXITCODE -ne 0) { throw 'Instrumentation command failed' }
    $testLog = Get-Content -Raw -LiteralPath (Join-Path $target 'instrumentation.log')
    if ($testLog -notmatch 'OK \(\d+ tests?\)' -or $testLog -match 'FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed') {
        throw 'Android instrumentation did not complete successfully. See instrumentation.log.'
    }
    $completed = $true
} finally {
    # End the process before restoring prefs so cached test chats cannot overwrite them.
    Device @('shell','am','force-stop',$package) | Out-Null
    Device @('shell','run-as',$package,'cp',$backup,'shared_prefs/local_chat_history.xml') | Out-Null
    if ($Offline) {
        if ($network.wifi -eq '1') { Device @('shell','svc','wifi','enable') | Out-Null }
        if ($network.mobileData -eq '1') { Device @('shell','svc','data','enable') | Out-Null }
    }
    $metadata['restoredNetwork'] = @{
        wifi = Device @('shell','settings','get','global','wifi_on')
        mobileData = Device @('shell','settings','get','global','mobile_data')
    }
    $metadata['historySnapshotRestored'] = $true
    $metadata['instrumentationCommandCompleted'] = $completed
    $metadata | ConvertTo-Json -Depth 5 | Set-Content -LiteralPath (Join-Path $target 'host-metadata.json') -Encoding utf8
    & $adb -s $Serial logcat -d -v threadtime -s SisPresentationEval FieldGuardAnswerLatency FieldGuardGenerationLatency > (Join-Path $target 'app-timing.log')
    Device @('shell','am','start','-n',"$package/.MainActivity") | Out-Null
}
Write-Output "Results recorded on device: files/presentation-evaluation/$RunLabel"
Write-Output "Host metadata: $target"
