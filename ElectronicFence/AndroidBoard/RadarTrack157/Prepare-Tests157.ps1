[CmdletBinding()]
param(
 [Parameter(Mandatory=$true)][string]$Project,
 [Parameter(Mandatory=$true)][string]$Scratch,
 [Parameter(Mandatory=$true)][string]$PhoneApp,
 [Parameter(Mandatory=$true)][string]$Phone121,
 [Parameter(Mandatory=$true)][string]$Phone122
)
$ErrorActionPreference='Stop'
& "$PSScriptRoot\..\RadarObserve156\Prepare-Tests156.ps1" -Project $Project -Scratch $Scratch -PhoneApp $PhoneApp -Phone121 $Phone121
$tests="$Scratch\app\src\test\java\com\sr71\radar"
$utf8=[Text.UTF8Encoding]::new($false)
$java="src\main\java\com\sr71\mobile"
foreach($file in 'Sr71Analysis.kt','Sr71Protocol.kt'){
    if([IO.File]::ReadAllText("$Phone122\$java\$file").Replace([string][char]13,'') -cne [IO.File]::ReadAllText("$Phone121\$java\$file").Replace([string][char]13,'')){throw 'Unexpected change in mobile radar libraries'}
}
if(!([IO.File]::ReadAllText("$Phone122\build.gradle").Contains('versionName "1.2.2"'))){throw 'Expected RadarView 1.2.2'}
$reader=[IO.File]::ReadAllText("$Phone122\$java\FrameReader.kt").Replace('com.sr71.radar','com.sr71.phonefixture').Replace('com.sr71.mobile','com.sr71.mobile122')
[IO.File]::WriteAllText("$tests\mobile\Reader122.kt",$reader,$utf8)
foreach($test in 'DistanceUiTest','ObservationUiTest'){
    $f="$tests\$test.kt"
    $body=[IO.File]::ReadAllText($f).Replace('sensors.forEach {put(it,"regionAppliedSeq",1)}','').Replace('tap(1150f,367f)','tap(1120f,367f)')
    [IO.File]::WriteAllText($f,$body,$utf8)
}
$base=[IO.File]::ReadAllText("$tests\DistanceUiTest.kt")
$base=$base.Substring(0,$base.IndexOf('    @Test fun liveBoundaries')).Replace('class DistanceUiTest','class TrackUiTest')
[IO.File]::WriteAllText("$tests\TrackUiTest.kt",$base+[IO.File]::ReadAllText("$PSScriptRoot\TrackUiTests.inc"),$utf8)
