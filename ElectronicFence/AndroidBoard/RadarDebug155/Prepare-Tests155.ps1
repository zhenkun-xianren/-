[CmdletBinding()]
param(
 [Parameter(Mandatory=$true)][string]$Project,
 [Parameter(Mandatory=$true)][string]$Scratch,
 [Parameter(Mandatory=$true)][string]$PhoneApp
)
$ErrorActionPreference='Stop'
& "$PSScriptRoot\..\RadarDebug154\Prepare-Tests154.ps1" -Project $Project -Scratch $Scratch -PhoneApp $PhoneApp
$tests="$Scratch\app\src\test\java\com\sr71\radar"
foreach($name in 'DebugUiTest.kt','DownloadSettingsTest.kt'){
    Copy-Item -LiteralPath "$PSScriptRoot\$name" -Destination $tests -Force
}
