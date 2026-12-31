param([switch]$Test, [string]$VendorDir, [string]$MakeNsis)
$ErrorActionPreference = 'Stop'
if ($MakeNsis) { $MakeNsis=(Resolve-Path -LiteralPath $MakeNsis).Path }
if ($VendorDir) { $VendorDir=(Resolve-Path -LiteralPath $VendorDir).Path }
Set-Location -LiteralPath $PSScriptRoot
$framework = "$env:WINDIR\Microsoft.NET\Framework\v4.0.30319"
$wpf = "$framework\WPF"
if (!(Test-Path -LiteralPath 'work')) { New-Item -ItemType Directory -Path 'work' | Out-Null }
$payload='src\vendor.zip'
if ($VendorDir) {
 # Only the 16 pinned SDK and driver files may enter this package.
 Add-Type -AssemblyName System.IO.Compression
 Add-Type -AssemblyName System.IO.Compression.FileSystem
 $payload='work\vendor.zip'
 $entries=Get-Content -LiteralPath 'src\vendor.files.sha256'
 if ($entries.Count -ne 16) { throw 'Incomplete vendor manifest' }
 $stream=[IO.File]::Create((Join-Path $PSScriptRoot $payload))
 $archive=[IO.Compression.ZipArchive]::new($stream,[IO.Compression.ZipArchiveMode]::Create)
 try {
  foreach ($entry in $entries) {
   if ($entry -notmatch '^([0-9a-fA-F]{64})  ((cx|zlg)/[a-zA-Z0-9./]+)$' -or $entry.Contains('..')) { throw 'Bad vendor manifest entry' }
   $hash=$Matches[1]; $name=$Matches[2]
   $path=Join-Path $VendorDir $name
   if ((Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $hash) { throw "Unexpected vendor file: $name" }
   [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive,$path,$name) | Out-Null
  }
 } finally { $archive.Dispose() }
} elseif (Test-Path -LiteralPath $payload -PathType Leaf) {
 $expected=(Get-Content -LiteralPath 'src\vendor.sha256' -Raw).Trim()
 if ((Get-FileHash -LiteralPath $payload -Algorithm SHA256).Hash -ne $expected) { throw 'Wrong vendor.zip' }
} elseif ($Test) {
 $payload=$null
 Write-Output 'Source-only tests: skipping the native SDK and driver package checks.'
} else {
 throw 'Missing licensed vendor files. Provide src\vendor.zip or pass -VendorDir <directory>. See README.md.'
}
$flags=@('/nologo','/codepage:65001','/optimize+','/platform:x86','/target:winexe','/win32icon:src\app.ico','/win32manifest:src\app.manifest',
'/resource:src\app.ico,icon','/resource:src\Panel.xaml,view',
'/r:Microsoft.CSharp.dll','/r:System.Xaml.dll','/r:System.IO.Compression.dll',"/r:$wpf\PresentationFramework.dll","/r:$wpf\PresentationCore.dll","/r:$wpf\WindowsBase.dll")
$source=(Get-ChildItem -LiteralPath 'src' -Filter '*.cs').FullName
if ($payload) { $flags+="/resource:$payload,payload" }
if ($Test) {
 $flags+=@('/define:TEST','/main:SR71.Tests','/out:work\Tests.exe','/target:exe')
 $source+=(Get-Item -LiteralPath tests\Tests.cs).FullName
} else {
 $flags+='/out:work\SR71-Wizard.exe'
}
& "$framework\csc.exe" @flags @source
if ($LASTEXITCODE -ne 0) { throw 'Compilation failed' }
if ($Test) {
 & '.\work\Tests.exe'
 if ($LASTEXITCODE -ne 0) { throw 'Tests failed' }
 if ($MakeNsis) {
  foreach ($release in 0,528039,528040,533320) {
   & $MakeNsis /V2 "/DTEST_RELEASE=$release" 'src\Preflight.nsi'
   if ($LASTEXITCODE -ne 0) { throw 'Preflight test build failed' }
   $testProcess=Start-Process -FilePath "$PSScriptRoot\work\PreflightTest.exe" -WindowStyle Hidden -PassThru -Wait
   $expected=if ($release -lt 528040) { 10 } else { 0 }
   if ($testProcess.ExitCode -ne $expected) { throw "Unexpected preflight result for $release" }
   Write-Output "Preflight Release=$release OK"
  }
 }
} elseif ($MakeNsis) {
 & $MakeNsis /V2 'src\Preflight.nsi'
 if ($LASTEXITCODE -ne 0) { throw 'Portable launcher build failed' }
} else {
 Write-Warning 'Built work\SR71-Wizard.exe only. To package the single-file EXE with startup checks, pass -MakeNsis <path to makensis.exe>.'
}
