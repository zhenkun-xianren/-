[CmdletBinding()]
param(
    [Parameter(Mandatory=$true)][string]$Archive,
    [Parameter(Mandatory=$true)][string]$Destination,
    [string]$ExitKit=(Join-Path $PSScriptRoot '..\RadarExit151'),
    [switch]$Offline
)
$ErrorActionPreference='Stop'
$Archive=(Resolve-Path -LiteralPath $Archive).Path
$Destination=$ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Destination)
if ((Get-FileHash -LiteralPath $Archive).Hash -ne '5D659DBF0263144C1052243AC2DE4BCF9BD9716C382C8DFBAFBEE4E38844A658') {
    throw 'Expected the original 1.5.1 source archive.'
}
if (Test-Path -LiteralPath $Destination) { throw 'Use a new build directory to keep existing projects intact.' }
Expand-Archive -LiteralPath $Archive -DestinationPath $Destination
$project=Join-Path $Destination 'SR71Radar'
$src=Join-Path $project 'app\src\main\java\com\sr71\radar'
& "$ExitKit\Apply-Exit.ps1" -Project $project
& "$PSScriptRoot\Apply-TargetControls.ps1" -Project $project

# Verify production startup, pre-existing interfaces, and absence of preview substitutions.
$main=[IO.File]::ReadAllText("$src\MainActivity.kt")
$video=[IO.File]::ReadAllText("$src\VideoPane.kt")
$can=[IO.File]::ReadAllText("$src\SocketCan.kt")
if (!$main.Contains('WatchdogService.ensureRunning(this)') -or !$main.Contains('recFront.start()') -or
    !$main.Contains('ExitControls.addTo(functionRow)') -or !$main.Contains('alarmSelection.candidates(') -or
    !$video.Contains('this.url = url') -or !$can.Contains('System.loadLibrary("sr71_socketcan")') -or
    [IO.File]::ReadAllText("$project\app\build.gradle").Contains('robolectric')) {
    throw 'Unexpected preview code or missing board initialization.'
}
$opts=@('-p',$project,'--console=plain')
if ($Offline) { $opts+='--offline' }
& "$project\gradlew.bat" @opts :app:assembleDebug :app:testDebugUnitTest
if ($LASTEXITCODE) { throw "Gradle failed ($LASTEXITCODE)." }
$apk=Join-Path $project 'app\build\outputs\apk\debug\app-debug.apk'
$tools=Join-Path $env:ANDROID_HOME 'build-tools\34.0.0'
& "$tools\apksigner.bat" verify --print-certs $apk
if ($LASTEXITCODE) { throw 'APK signature verification failed.' }
$info=(& "$tools\aapt.exe" dump badging $apk | Select-String '^package:').Line
if ($LASTEXITCODE -or !$info -or !$info.StartsWith("package: name='com.sr71.radar' versionCode='12' versionName='1.5.2'")) {
    throw 'APK identity mismatch.'
}
$info
Get-FileHash -LiteralPath $apk
