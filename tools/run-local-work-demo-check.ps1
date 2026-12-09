param(
    [string]$Serial = 'R3CX10HP8SX',
    [string]$Label = ('local-work-' + (Get-Date -Format 'yyyyMMdd-HHmmss'))
)
$ErrorActionPreference = 'Stop'
if ($Serial -notmatch '^[A-Za-z0-9._:-]{1,80}$' -or $Label -notmatch '^[A-Za-z0-9_-]{1,80}$') { throw 'Invalid serial or label' }
$workspace = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
$target = Join-Path $workspace "tmp/local-work-device/$Label"
New-Item -ItemType Directory -Path $target -Force | Out-Null
$adb = 'C:/Users/limmi/AppData/Local/Android/Sdk/platform-tools/adb.exe'
$worker = 'com.minyook.sllm2'
$supervisor = 'com.minyook.sllm2.supervisor'
function Check([string]$Package, [string]$Class, [string]$Name, [int]$Count, [switch]$Sensing) {
    $instrumentArgs = @('-s', $Serial, 'shell', 'am', 'instrument', '-w', '-e', 'class', $Class, '-e', 'testWorkTask', $Label)
    if ($Sensing) { $instrumentArgs += @('-e', 'runLocalSensing', '1') }
    $instrumentArgs += "$Package.test/androidx.test.runner.AndroidJUnitRunner"
    $result = & $adb @instrumentArgs
    $exit = $LASTEXITCODE
    $text = $result -join "`n"
    $text | Set-Content -Encoding utf8 (Join-Path $target "$Name.txt")
    if ($exit -ne 0 -or $text -notmatch "OK \($Count tests?\)" -or $text -match 'FAILURES!!!|INSTRUMENTATION_FAILED|Process crashed') {
        Write-Output $text
        throw "Failed device check: $Name"
    }
    Write-Output "PASS $Name"
}
$originalTimeout = ((& $adb -s $Serial shell settings get system screen_off_timeout) -join '').Trim()
try {
    if ($originalTimeout -match '^\d+$') { & $adb -s $Serial shell settings put system screen_off_timeout 600000 | Out-Null }
    & $adb -s $Serial shell input keyevent KEYCODE_WAKEUP | Out-Null
    Check $worker 'com.minyook.sllm2.GasScenarioUiTest' 'gas-ui' 2
    Check $worker 'com.minyook.sllm2.SeparatedWorkAppsTest#workerCreatesRequestAndCannotInvokeSupervisorProvider' 'worker-request' 1
    Check $supervisor 'com.minyook.sllm2.SeparatedWorkAppsTest#supervisorReadsWorkerRequestAndApproves' 'supervisor-approval' 1
    Check $worker 'com.minyook.sllm2.LocalSensingDeviceTest#realReceiverUpdatesLocalWorkAndExplainsSyntheticConcentrations' 'sensor-ap-workflow' 1 -Sensing
    Check $supervisor 'com.minyook.sllm2.SeparatedWorkAppsTest#supervisorSeesEvacuationAndClosesWork' 'supervisor-close' 1
} finally {
    if ($originalTimeout -match '^\d+$') { & $adb -s $Serial shell settings put system screen_off_timeout $originalTimeout | Out-Null }
}
Write-Output "Device results: $target"
