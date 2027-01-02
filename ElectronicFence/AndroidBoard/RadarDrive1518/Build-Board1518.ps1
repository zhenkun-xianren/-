[CmdletBinding()]
param(
 [Parameter(Mandatory=$true)][string]$Archive,
 [Parameter(Mandatory=$true)][string]$Destination,
 [Parameter(Mandatory=$true)][string]$PreviousProject,
 [string]$Library=$env:SR71_REPLAY_ROOT,
 [switch]$Offline
)
$ErrorActionPreference='Stop'
$Archive=(Resolve-Path -LiteralPath $Archive).Path
$Destination=$ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Destination)
if ((Get-FileHash -LiteralPath $Archive).Hash -ne '5D659DBF0263144C1052243AC2DE4BCF9BD9716C382C8DFBAFBEE4E38844A658'){throw 'Wrong archive'}
if(Test-Path $Destination){throw 'Choose an empty new path.'}
Expand-Archive -LiteralPath $Archive -DestinationPath $Destination
$project="$Destination\SR71Radar"
& "$PSScriptRoot\..\RadarExit151\Apply-Exit.ps1" -Project $project
& "$PSScriptRoot\..\RadarTargetControls\Apply-TargetControls.ps1" -Project $project
& "$PSScriptRoot\..\RadarDistance153\Apply-Distance.ps1" -Project $project
& "$PSScriptRoot\..\RadarDebug154\Apply-Debug.ps1" -Project $project
& "$PSScriptRoot\..\RadarDebug155\Apply-Menu.ps1" -Project $project
& "$PSScriptRoot\..\RadarObserve156\Apply-Observe.ps1" -Project $project
& "$PSScriptRoot\..\RadarTrack157\Apply-Track.ps1" -Project $project
& "$PSScriptRoot\..\RadarTrack158\Apply-Fusion.ps1" -Project $project
& "$PSScriptRoot\..\RadarTrack159\Apply-Retention.ps1" -Project $project
& "$PSScriptRoot\..\RadarAlert1510\Apply-Alert.ps1" -Project $project
& "$PSScriptRoot\..\RadarOcclusion1511\Apply-Occlusion.ps1" -Project $project
& "$PSScriptRoot\..\RadarStill1512\Apply-Still.ps1" -Project $project
& "$PSScriptRoot\..\RadarMotion1513\Apply-Motion.ps1" -Project $project
& "$PSScriptRoot\..\RadarDrive1514\Apply-Drive.ps1" -Project $project
& "$PSScriptRoot\..\RadarDrive1515\Apply-Arc.ps1" -Project $project
& "$PSScriptRoot\..\RadarCamera1516\Apply-Camera.ps1" -Project $project
& "$PSScriptRoot\..\RadarCamera1517\Apply-Diagnostics.ps1" -Project $project
& "$PSScriptRoot\Apply-DriveView.ps1" -Project $project
& "$PSScriptRoot\..\RadarRegression\Build-VerifiedDebug.ps1" -Project $project -Library $Library -Offline:$Offline
& "$PSScriptRoot\Test-RadarParity.ps1" -Project $project -Library $Library -PreviousProject $PreviousProject
$apk="$project\app\build\outputs\apk\debug\app-debug.apk"
$tools="$env:ANDROID_HOME\build-tools\34.0.0"
& "$tools\apksigner.bat" verify --verbose --print-certs $apk
if($LASTEXITCODE){throw 'Invalid signature.'}
$info=(& "$tools\aapt.exe" dump badging $apk | Select-String '^package:').Line
if ($LASTEXITCODE -or !$info -or !$info.StartsWith("package: name='com.sr71.radar' versionCode='28' versionName='1.5.18'")) {throw 'Wrong application.'}
$info
Get-FileHash $apk
