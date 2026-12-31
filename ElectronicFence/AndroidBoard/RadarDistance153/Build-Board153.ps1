[CmdletBinding()]
param(
 [Parameter(Mandatory=$true)][string]$Archive,
 [Parameter(Mandatory=$true)][string]$Destination,
 [string]$ExitKit=(Join-Path $PSScriptRoot '..\RadarExit151'),
 [string]$TargetKit=(Join-Path $PSScriptRoot '..\RadarTargetControls'),
 [switch]$Offline
)
$ErrorActionPreference='Stop'
$Archive=(Resolve-Path -LiteralPath $Archive).Path
$Destination=$ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Destination)
if ((Get-FileHash -LiteralPath $Archive).Hash -ne '5D659DBF0263144C1052243AC2DE4BCF9BD9716C382C8DFBAFBEE4E38844A658') { throw 'Unexpected source archive' }
if(Test-Path $Destination){throw 'Choose a new directory.'}
Expand-Archive -LiteralPath $Archive -DestinationPath $Destination
$project=Join-Path $Destination 'SR71Radar'
& "$ExitKit\Apply-Exit.ps1" -Project $project
& "$TargetKit\Apply-TargetControls.ps1" -Project $project
& "$PSScriptRoot\Apply-Distance.ps1" -Project $project
$opts=@('-p',$project,'--console=plain')
if($Offline){$opts+='--offline'}
& "$project\gradlew.bat" @opts :app:assembleDebug :app:testDebugUnitTest
if($LASTEXITCODE){throw 'Build or tests failed.'}
$apk="$project\app\build\outputs\apk\debug\app-debug.apk"
$tools="$env:ANDROID_HOME\build-tools\34.0.0"
& "$tools\apksigner.bat" verify --verbose --print-certs $apk
if($LASTEXITCODE){throw 'Invalid signature.'}
$info=(& "$tools\aapt.exe" dump badging $apk | Select-String '^package:').Line
if ($LASTEXITCODE -or !$info -or !$info.StartsWith("package: name='com.sr71.radar' versionCode='13' versionName='1.5.3'")) {throw 'Wrong application.'}
$info
Get-FileHash $apk
