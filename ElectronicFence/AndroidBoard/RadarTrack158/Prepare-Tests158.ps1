[CmdletBinding()]
param(
 [Parameter(Mandatory=$true)][string]$Project,
 [Parameter(Mandatory=$true)][string]$Scratch,
 [Parameter(Mandatory=$true)][string]$PhoneApp,
 [Parameter(Mandatory=$true)][string]$Phone121,
 [Parameter(Mandatory=$true)][string]$Phone122
)
$ErrorActionPreference='Stop'
& "$PSScriptRoot\..\RadarTrack157\Prepare-Tests157.ps1" @PSBoundParameters
$tests="$Scratch\app\src\test\java\com\sr71\radar"
$base=[IO.File]::ReadAllText("$tests\DistanceUiTest.kt")
$base=$base.Substring(0,$base.IndexOf('    @Test fun liveBoundaries')).Replace('class DistanceUiTest','class FusionUiTest')
[IO.File]::WriteAllText("$tests\FusionUiTest.kt",$base+[IO.File]::ReadAllText("$PSScriptRoot\FusionUiTests.inc"),[Text.UTF8Encoding]::new($false))
