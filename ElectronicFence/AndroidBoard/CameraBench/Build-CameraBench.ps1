[CmdletBinding()]
param(
 [Parameter(Mandatory)][string]$Model,
 [string]$Calibration,
 [string]$AndroidRuntime,
 [switch]$Offline,
 [switch]$IncludeEmulator
)
$ErrorActionPreference='Stop'
if((Get-FileHash -LiteralPath $Model -Algorithm SHA256).Hash -ne 'B14A370640205852AED8E7D0762B4A7983497CB1316248B3B87102F41AB6A9BB'){
 throw 'Unexpected model. Read README before continuing.'
}
$weights=Join-Path $PSScriptRoot 'app\local\model'
$profiles=Join-Path $PSScriptRoot 'app\local\calibration'
$record=Join-Path $profiles 'recorded.json'
New-Item -ItemType Directory -Path $weights,$profiles -Force | Out-Null
Copy-Item -LiteralPath $Model -Destination (Join-Path $weights 'yolov8n_416.onnx') -Force
if($Calibration){
 $data=Get-Content -LiteralPath $Calibration -Raw -Encoding UTF8|ConvertFrom-Json
 if($data.format -ne 'rear-range-v2' -or $data.points.Count -ne 3){throw 'Unrecognized calibration file'}
 Copy-Item -LiteralPath $Calibration -Destination $record -Force
}elseif(Test-Path -LiteralPath $record){
 throw 'Existing private profile. Specify -Calibration explicitly or use a fresh checkout.'
}
$opts=@('--no-daemon','--console=plain')
if($Offline){$opts+='--offline'}
if($IncludeEmulator){$opts+='-PincludeEmulator'}
if($AndroidRuntime){$opts+="-PandroidRuntime=$((Resolve-Path -LiteralPath $AndroidRuntime).Path)"}
Push-Location -LiteralPath $PSScriptRoot
try{
 & gradle.bat @opts :app:assembleDebug :app:testDebugUnitTest
 if($LASTEXITCODE){throw 'Build or tests failed'}
 Get-FileHash -LiteralPath '.\app\build\outputs\apk\debug\app-debug.apk'
}finally{Pop-Location}
