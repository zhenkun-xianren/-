[CmdletBinding()]
param(
 [Parameter(Mandatory=$true)][string]$Project,
 [Parameter(Mandatory=$true)][string]$Scratch,
 [Parameter(Mandatory=$true)][string]$PhoneApp,
 [Parameter(Mandatory=$true)][string]$Phone121
)
$ErrorActionPreference='Stop'
& "$PSScriptRoot\..\RadarDebug155\Prepare-Tests155.ps1" -Project $Project -Scratch $Scratch -PhoneApp $PhoneApp
$tests="$Scratch\app\src\test\java\com\sr71\radar"
$utf8=[Text.UTF8Encoding]::new($false)
$java="src\main\java\com\sr71\mobile"
foreach($file in 'Sr71Analysis.kt','Sr71Protocol.kt'){
    if([IO.File]::ReadAllText("$Phone121\$java\$file").Replace([string][char]13,'') -cne [IO.File]::ReadAllText("$PhoneApp\$java\$file").Replace([string][char]13,'')){throw 'Unexpected change in mobile radar libraries'}
}
if(!([IO.File]::ReadAllText("$Phone121\build.gradle").Contains('versionName "1.2.1"'))){throw 'Expected RadarView 1.2.1'}
$reader=[IO.File]::ReadAllText("$Phone121\$java\FrameReader.kt").Replace('com.sr71.radar','com.sr71.phonefixture').Replace('com.sr71.mobile','com.sr71.mobile121')
[IO.File]::WriteAllText("$tests\mobile\Reader121.kt",$reader,$utf8)
# The two footer buttons are now inside a row. Check the row in menu coordinates.
$debug=[IO.File]::ReadAllText("$tests\DebugUiTest.kt")
$debug=$debug.Replace('val fold=control("menu-fold")','val fold=control("menu-fold").parent as View')
[IO.File]::WriteAllText("$tests\DebugUiTest.kt",$debug,$utf8)
# Share the original offline board fixture, including its relay and PLC assertions.
$base=[IO.File]::ReadAllText("$tests\DistanceUiTest.kt")
$base=$base.Substring(0,$base.IndexOf('    @Test fun liveBoundaries')).Replace('class DistanceUiTest','class ObservationUiTest')
[IO.File]::WriteAllText("$tests\ObservationUiTest.kt",$base+[IO.File]::ReadAllText("$PSScriptRoot\ObservationUiTests.inc"),$utf8)
