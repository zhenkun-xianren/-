#requires -Version 7.0
[CmdletBinding()]
param([Parameter(Mandatory)][string]$Project)
$ErrorActionPreference='Stop'
$gradle="$Project/app/build.gradle"
$text=[IO.File]::ReadAllText($gradle)
if(!$text.Contains('versionCode 24') -or !$text.Contains('versionName "1.5.14"')){throw 'Expected SR71Radar 1.5.14'}
[IO.File]::WriteAllText($gradle,$text.Replace('versionCode 24','versionCode 25').Replace('versionName "1.5.14"','versionName "1.5.15"'),[Text.UTF8Encoding]::new($false))
foreach($file in 'RoadEvidence.kt','TravelPulse.kt'){
    Copy-Item -LiteralPath "$PSScriptRoot/$file" -Destination "$Project/app/src/main/java/com/sr71/radar/observer"
}
Copy-Item -LiteralPath "$PSScriptRoot/TravelPulseTest.kt" -Destination "$Project/app/src/test/java/com/sr71/radar"
