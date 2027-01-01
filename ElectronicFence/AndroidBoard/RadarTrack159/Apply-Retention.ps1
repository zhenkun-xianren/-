#requires -Version 7.0
[CmdletBinding()]
param([Parameter(Mandatory)][string]$Project)
$ErrorActionPreference='Stop'
$app=Join-Path $Project 'app'
$observer=Join-Path $app 'src/main/java/com/sr71/radar/observer'
$tests=Join-Path $app 'src/test/java/com/sr71/radar'
$gradle=Join-Path $app 'build.gradle'
$body=[IO.File]::ReadAllText($gradle)
if([regex]::Matches($body,'(?m)^\s*versionCode 18\s*$').Count -ne 1 -or
   [regex]::Matches($body,'(?m)^\s*versionName "1\.5\.8"\s*$').Count -ne 1){
    throw 'Expected the prepared 1.5.8 project'
}
if(([IO.File]::ReadAllText("$observer/StopHistory.kt") -replace '\r','') -cne
   ([IO.File]::ReadAllText("$PSScriptRoot/../RadarTrack158/StopHistory.kt") -replace '\r','')){
    throw 'Unexpected 1.5.8 track implementation'
}
Copy-Item -LiteralPath "$PSScriptRoot/StopHistory.kt" -Destination $observer -Force
Copy-Item -LiteralPath "$PSScriptRoot/BackgroundTest.kt" -Destination $tests
$body=$body.Replace('versionCode 18','versionCode 19').Replace('versionName "1.5.8"','versionName "1.5.9"')
[IO.File]::WriteAllText($gradle,$body,[Text.UTF8Encoding]::new($false))
