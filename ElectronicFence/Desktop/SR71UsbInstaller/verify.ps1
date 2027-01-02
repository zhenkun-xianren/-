[CmdletBinding()]
param([string[]]$Apk = @(), [switch]$CheckLanSession, [switch]$RequireApproved)
$ErrorActionPreference = 'Stop'
$files = @($Apk | ForEach-Object { (Resolve-Path -LiteralPath $_).Path })
if($RequireApproved){
    if(!$files.Count){throw 'Provide at least one release APK for catalogue verification.'}
    $files+='--require-approved'
}
if($CheckLanSession){$files+='--check-lan-session'}
Set-Location -LiteralPath $PSScriptRoot
$fx=Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319'
$wpf=Join-Path $fx 'WPF'
New-Item -ItemType Directory -Path 'work' -Force | Out-Null
& "$fx\csc.exe" /nologo /codepage:65001 /platform:x64 /target:exe /out:work\ReleaseSmoke.exe /r:System.Xaml.dll "/r:$wpf\PresentationFramework.dll" "/r:$wpf\PresentationCore.dll" "/r:$wpf\WindowsBase.dll" tests\ReleaseSmoke.cs
if($LASTEXITCODE -ne 0){throw 'Smoke harness compilation failed'}
& '.\work\ReleaseSmoke.exe' @files
if($LASTEXITCODE -ne 0){throw 'Release launch check failed'}
Write-Output 'Release smoke passed.'
