#requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Project,
    [string]$Library=$env:SR71_REPLAY_ROOT,
    [switch]$Offline
)
$ErrorActionPreference='Stop'
$project=(Resolve-Path -LiteralPath $Project).Path
$opts=@('-p',$project,'--console=plain')
if($Offline){$opts+='--offline'}
$gradle="$project\gradlew.bat"
& $gradle @opts :app:compileDebugKotlin :app:testDebugUnitTest
if($LASTEXITCODE){throw 'Build or unit tests failed.'}
$check=& "$PSScriptRoot\Test-FieldReplay.ps1" -Project $project -Library $Library
if($check.Status -cne 'PASS'){throw 'Field replay did not pass.'}
& $gradle @opts :app:assembleDebug
if($LASTEXITCODE){throw 'Packaging failed.'}
if((& "$PSScriptRoot\Get-ClassHash.ps1" "$project\app\build\tmp\kotlin-classes\debug") -ne $check.Compiled){
    throw 'Classes changed during packaging. Run the full build again.'
}
$apk="$project\app\build\outputs\apk\debug\app-debug.apk"
$apkHash=(Get-FileHash -LiteralPath $apk).Hash
$folder=Split-Path -LiteralPath $check.Report
$apkHash|Set-Content -LiteralPath "$folder\apk.sha256" -Encoding ASCII
Add-Content -LiteralPath $check.Report -Encoding utf8 -Value @('',"本次打包 APK SHA-256 为 $apkHash")
