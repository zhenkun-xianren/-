[CmdletBinding()]
param([Parameter(Mandatory=$true)][string]$Project)
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath $Project).Path
$src="$root\app\src\main\java\com\sr71\radar"
$utf8=[Text.UTF8Encoding]::new($false)
function Replace-Entry([string]$body,[string]$before,[string]$after) {
    if([regex]::Matches($body,[regex]::Escape($before)).Count -ne 1){throw "Expected 1.5.4 input near $before"}
    $body.Replace($before,$after)
}
if((Test-Path "$src\RadarDebugMenu.kt") -or !(Test-Path "$src\RadarDebugLink.kt")){throw 'Start with the private 1.5.4 build.'}
$panel=[IO.File]::ReadAllText("$src\RadarDebugPanel.kt").Replace([string][char]13,'')
$baseline=[IO.File]::ReadAllText("$PSScriptRoot\..\RadarDebug154\RadarDebugPanel.kt").Replace([string][char]13,'')
if($panel -cne $baseline){throw 'Local panel differs from 1.5.4, refusing to overwrite.'}
$m=Replace-Entry ([IO.File]::ReadAllText("$src\MainActivity.kt")) 'debugPanel.visibility == View.VISIBLE -> debugPanel.fold()' 'debugPanel.visibility == View.VISIBLE -> debugPanel.back()'
$gradle=Replace-Entry ([IO.File]::ReadAllText("$root\app\build.gradle")) 'versionCode 14' 'versionCode 15'
$gradle=Replace-Entry $gradle 'versionName "1.5.4"' 'versionName "1.5.5"'
foreach($file in 'RadarDebugMenu.kt','RadarDebugPanel.kt','DownloadSettings.kt'){
    Copy-Item -LiteralPath "$PSScriptRoot\$file" -Destination $src -Force
}
[IO.File]::WriteAllText("$src\MainActivity.kt",$m,$utf8)
[IO.File]::WriteAllText("$root\app\build.gradle",$gradle,$utf8)
