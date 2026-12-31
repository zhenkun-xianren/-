[CmdletBinding()]
param([Parameter(Mandatory=$true)][string]$Project,
      [Parameter(Mandatory=$true)][string]$Scratch,
      [string]$ExitKit=(Join-Path $PSScriptRoot '..\RadarExit151'))
$ErrorActionPreference='Stop'
& "$ExitKit\Prepare-UiTest.ps1" -Project $Project -Scratch $Scratch
$src="$Scratch\app\src\main\java\com\sr71\radar"
# A 1.5.2 board build already contains the feature. Keep the 1.5.1 preview entry as well.
if (!(Test-Path -LiteralPath "$src\TargetSelection.kt")) {
    & "$PSScriptRoot\Apply-TargetControls.ps1" -Project $Scratch
} elseif (!(Test-Path -LiteralPath "$src\RadarTargetPanel.kt") -or
          ![IO.File]::ReadAllText("$src\MainActivity.kt").Contains('alarmSelection.candidates(')) {
    throw 'Incomplete board project.'
}
$video="$src\VideoPane.kt"
$body=[IO.File]::ReadAllText($video)
if(!$body.Contains('this.url = url')){throw 'Unexpected video initialization'}
[IO.File]::WriteAllText($video,$body.Replace('this.url = url','this.url = ""'),[Text.UTF8Encoding]::new($false))
Copy-Item -LiteralPath "$PSScriptRoot\TargetUiTest.kt" -Destination "$Scratch\app\src\test\java\com\sr71\radar"
