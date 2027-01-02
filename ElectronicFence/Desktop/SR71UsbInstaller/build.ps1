[CmdletBinding()]
param(
    [switch] $Test,
    [string] $Sdk = $env:ANDROID_SDK_ROOT,
    [string] $SampleApk,
    [switch] $CheckUsb
)
$ErrorActionPreference = 'Stop'
if ($SampleApk) { $SampleApk = (Resolve-Path -LiteralPath $SampleApk).Path }
if (!$Sdk) { $Sdk = Join-Path $PSScriptRoot '..\BuildEnv\AndroidSDK' }
$Sdk = (Resolve-Path -LiteralPath $Sdk).Path
Set-Location -LiteralPath $PSScriptRoot
$framework = Join-Path $env:WINDIR 'Microsoft.NET\Framework64\v4.0.30319'
$wpf = Join-Path $framework 'WPF'
New-Item -ItemType Directory -Path 'work' -Force | Out-Null
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
Add-Type -AssemblyName System.Drawing
$payload = [IO.Path]::Combine($PSScriptRoot, 'work', 'tools.zip')
$components = @(
    @('platform-tools\adb.exe', 'adb.exe', 'BAE5CE98846B19CAA74A34900850CAA8B21D01976932B2AD83BAEB5DE5651AEE'),
    @('platform-tools\AdbWinApi.dll', 'AdbWinApi.dll', 'ED20ABFB8B423029A2278D3947C1A1235774AFD1B0E0E08405591E6F1D237A49'),
    @('platform-tools\AdbWinUsbApi.dll', 'AdbWinUsbApi.dll', 'AC658211AC7991CE581F4F2EFFF86358ABDCA8EB1BC0F38D7686CBF4215F7C1F'),
    @('build-tools\34.0.0\aapt2.exe', 'aapt2.exe', '4C7300D84054AA5E970323166CD078C88CF653110E15A30FBE9F8FE55A6857C0'),
    @('platform-tools\NOTICE.txt', 'NOTICE-platform.txt'),
    @('build-tools\34.0.0\NOTICE.txt', 'NOTICE-build.txt')
)
$stream = [IO.File]::Create($payload)
$archive = [IO.Compression.ZipArchive]::new($stream,[IO.Compression.ZipArchiveMode]::Create)
try {
    foreach ($part in $components) {
        $path = Join-Path $Sdk $part[0]
        if ($part.Count -eq 3 -and (Get-FileHash -LiteralPath $path -Algorithm SHA256).Hash -ne $part[2]) {
            throw "Unexpected Android SDK tool. Verify vendor version and hash before updating build.ps1: $path"
        }
        [IO.Compression.ZipFileExtensions]::CreateEntryFromFile($archive,$path,$part[1]) | Out-Null
    }
} finally { $archive.Dispose(); $stream.Dispose() }

$bmp = [Drawing.Bitmap]::new(96,96)
$g = [Drawing.Graphics]::FromImage($bmp)
$g.SmoothingMode = [Drawing.Drawing2D.SmoothingMode]::AntiAlias
$bg = [Drawing.SolidBrush]::new([Drawing.Color]::FromArgb(0,122,104))
$pen = [Drawing.Pen]::new([Drawing.Color]::White,5)
$pen.LineJoin = [Drawing.Drawing2D.LineJoin]::Round
$pen.StartCap = $pen.EndCap = [Drawing.Drawing2D.LineCap]::Round
$g.FillRectangle($bg,0,22,96,52)
$g.FillRectangle($bg,22,0,52,96)
foreach($x in @(0,52)){foreach($y in @(0,52)){$g.FillEllipse($bg,$x,$y,44,44)}}
$g.DrawRectangle($pen,23,17,50,62)
$g.DrawLine($pen,48,29,48,55)
$g.DrawLine($pen,36,44,48,56)
$g.DrawLine($pen,60,44,48,56)
$g.DrawLine($pen,41,68,55,68)
$buf=[IO.MemoryStream]::new()
$bmp.Save($buf,[Drawing.Imaging.ImageFormat]::Png)
$ico=[IO.BinaryWriter]::new([IO.File]::Create((Join-Path $PSScriptRoot 'work\app.ico')))
$ico.Write([byte[]]@(0,0,1,0,1,0,96,96,0,0,1,0,32,0))
$ico.Write([int]$buf.Length); $ico.Write([int]22); $ico.Write($buf.ToArray())
$ico.Dispose(); $buf.Dispose(); $g.Dispose(); $bmp.Dispose(); $pen.Dispose(); $bg.Dispose()

$flags=@('/nologo','/langversion:5','/codepage:65001','/optimize+','/platform:x64','/win32icon:work\app.ico','/win32manifest:src\app.manifest',
    '/resource:src\ApprovedApks.txt,approved','/resource:src\Main.xaml,view','/resource:work\tools.zip,sdk','/r:System.Xaml.dll','/r:System.IO.Compression.dll','/r:System.Drawing.dll',
    "/r:$wpf\PresentationFramework.dll","/r:$wpf\PresentationCore.dll","/r:$wpf\WindowsBase.dll")
$source=@((Get-ChildItem -LiteralPath 'src' -Filter '*.cs').FullName)
if ($Test) {
    $flags+=@('/target:exe','/main:RadarUsb.Tests','/out:work\Tests.exe')
    $source+=@('tests\Tests.cs','tests\SwapTests.cs','tests\WirelessTests.cs','tests\RotationTests.cs','tests\DualTests.cs')
} else { $flags+=@('/target:winexe','/out:SR71Radar-USB.exe') }
& "$framework\csc.exe" @flags @source
if ($LASTEXITCODE -ne 0) { throw 'Compilation failed' }
if ($Test) {
    $options=@()
    if ($SampleApk) { $options+=$SampleApk }
    if ($CheckUsb) { $options+='--check-usb' }
    & '.\work\Tests.exe' @options
    if ($LASTEXITCODE -ne 0) { throw 'Tests failed' }
} else { Get-FileHash -LiteralPath '.\SR71Radar-USB.exe' | Format-List }
