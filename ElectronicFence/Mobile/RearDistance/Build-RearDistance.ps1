[CmdletBinding()]
param([string]$AndroidRuntime,[switch]$Offline)
$ErrorActionPreference='Stop'
$opts=@('--no-daemon','--console=plain')
if($Offline){$opts+='--offline'}
if($AndroidRuntime){$opts+="-PandroidRuntime=$((Resolve-Path -LiteralPath $AndroidRuntime).Path)"}
Push-Location -LiteralPath $PSScriptRoot
try {
    & gradle.bat @opts :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
    if($LASTEXITCODE){throw 'Build or tests failed'}
    Get-FileHash -LiteralPath '.\app\build\outputs\apk\debug\app-debug.apk'
} finally {Pop-Location}
