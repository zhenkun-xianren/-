[CmdletBinding()]
param(
    [string]$Sdk=$env:ANDROID_SDK_ROOT,
    [string]$Jdk=$env:JAVA_HOME,
    [Parameter(Mandatory=$true)][string]$KeyStore
)
$ErrorActionPreference='Stop'
$jar=Join-Path $Sdk 'platforms\android-34\android.jar'
$tools=Join-Path $Sdk 'build-tools\34.0.0'
$out=Join-Path $PSScriptRoot 'out'
if(!(Test-Path -LiteralPath $KeyStore) -or !$env:ORIENTATION_KEY_PASS){throw 'Set ORIENTATION_KEY_PASS and supply the signing keystore.'}
$KeyStore=(Resolve-Path -LiteralPath $KeyStore).Path
function Invoke-CheckedTool {
    param([string]$File,[string[]]$Arguments)
    & $File @Arguments
    if($LASTEXITCODE -ne 0){ throw "Failed $File ($LASTEXITCODE)" }
}
$build=Join-Path $out ([guid]::NewGuid().ToString('N'))
foreach($d in 'classes','test','dex'){New-Item -ItemType Directory -Path (Join-Path $build $d) -Force|Out-Null}
$java=Join-Path $Jdk 'bin\java.exe'
$javac=Join-Path $Jdk 'bin\javac.exe'
Push-Location -LiteralPath $PSScriptRoot
try {
    Invoke-CheckedTool $javac @('-encoding','UTF-8','--release','8','-d',"$build\test",'src\RotationPolicy.java','tests\PolicyTest.java')
    Invoke-CheckedTool $java @('-cp',"$build\test",'com.sr71.bootorientation.PolicyTest')
    $src=@((Get-ChildItem -LiteralPath 'src' -Filter '*.java').FullName)
    Invoke-CheckedTool $javac (@('-encoding','UTF-8','--release','8','-classpath',$jar,'-d',"$build\classes")+$src)
    $classes=@((Get-ChildItem -LiteralPath "$build\classes" -Recurse -Filter '*.class').FullName)
    Invoke-CheckedTool $java (@('-cp',"$tools\lib\d8.jar",'com.android.tools.r8.D8','--release','--lib',$jar,'--min-api','26','--output',"$build\dex")+$classes)
    Invoke-CheckedTool "$tools\aapt2.exe" @('compile','--dir','res','-o',"$build\res.zip")
    Invoke-CheckedTool "$tools\aapt2.exe" @('link','--manifest','AndroidManifest.xml','-I',$jar,'-o',"$build\base.apk","$build\res.zip")
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $zip=[IO.Compression.ZipFile]::Open("$build\base.apk",[IO.Compression.ZipArchiveMode]::Update)
    try{[IO.Compression.ZipFileExtensions]::CreateEntryFromFile($zip,"$build\dex\classes.dex",'classes.dex')|Out-Null}finally{$zip.Dispose()}
    Invoke-CheckedTool "$tools\zipalign.exe" @('-f','4',"$build\base.apk","$build\aligned.apk")
    $apk="$out\BootOrientation-1.0.0.apk"
    Invoke-CheckedTool $java @('-jar',"$tools\lib\apksigner.jar",'sign','--ks',$KeyStore,'--ks-key-alias','orientation','--ks-pass','env:ORIENTATION_KEY_PASS','--out',$apk,"$build\aligned.apk")
    Invoke-CheckedTool $java @('-jar',"$tools\lib\apksigner.jar",'verify','--verbose',$apk)
    Invoke-CheckedTool "$tools\aapt2.exe" @('dump','permissions',$apk)
    Get-FileHash -LiteralPath $apk -Algorithm SHA256 |Format-List
} finally { Pop-Location }
