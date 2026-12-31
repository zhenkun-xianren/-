[CmdletBinding()]
param([Parameter(Mandatory=$true)][string]$Project,
      [Parameter(Mandatory=$true)][string]$Scratch,
      [string]$ExitKit=(Join-Path $PSScriptRoot '..\RadarExit151'))
$ErrorActionPreference='Stop'
& "$ExitKit\Prepare-UiTest.ps1" -Project $Project -Scratch $Scratch
# Keep this preview on the isolated, hardware-free UI test copy.
& "$PSScriptRoot\Apply-TargetControls.ps1" -Project $Scratch
$src="$Scratch\app\src\main\java\com\sr71\radar"
$video="$src\VideoPane.kt"
$body=[IO.File]::ReadAllText($video)
if(!$body.Contains('this.url = url')){throw 'Unexpected video initialization'}
[IO.File]::WriteAllText($video,$body.Replace('this.url = url','this.url = ""'),[Text.UTF8Encoding]::new($false))
Copy-Item -LiteralPath "$PSScriptRoot\TargetUiTest.kt" -Destination "$Scratch\app\src\test\java\com\sr71\radar"
