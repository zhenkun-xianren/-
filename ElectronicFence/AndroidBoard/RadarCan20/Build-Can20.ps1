#requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Apk,
    [Parameter(Mandatory)][string]$Destination,
    [Parameter(Mandatory)][string]$KeyStore,
    [string]$KeyAlias = 'androiddebugkey'
)
$ErrorActionPreference='Stop'
$apkPath=(Resolve-Path -LiteralPath $Apk).Path
$hash=(Get-FileHash -LiteralPath $apkPath).Hash
switch($hash){
    '851490A882B9BAD8C456AFF930DC4AC574B7F84EE0C3A017062396DF168381D7' { $version='2.0'; $code=13 }
    '8DEB44D101B8A2212B63E36244419C92F69C71B7D2F8DFA9ACAEB5B9F42CB221' { $version='2.0.1'; $code=14 }
    default { throw 'Expected the verified four-radar 2.0 or personnel detection 2.0.1 APK.' }
}
$result="SR71Radar-$version-CAN.apk"
$keys=(Resolve-Path -LiteralPath $KeyStore).Path
$dest=$ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Destination)
if(Test-Path -LiteralPath $dest){throw 'Use a new empty build path'}
$bt="$env:ANDROID_HOME\build-tools\34.0.0"
$android="$env:ANDROID_HOME\platforms\android-34\android.jar"
$external="$env:ANDROID_HOME\cmdline-tools\latest\lib\external"
$libs=foreach($path in 'com\android\tools\smali\smali-dexlib2','com\google\guava\guava','com\google\guava\failureaccess'){
    (Get-ChildItem -LiteralPath "$external\$path" -Recurse -Filter '*.jar' | Sort-Object FullName -Descending | Select-Object -First 1).FullName
}
$cp=$libs -join ';'
function Assert-Step([string]$Step){if($LASTEXITCODE -ne 0){throw "$Step failed ($LASTEXITCODE)"}}
New-Item -ItemType Directory -Path $dest |Out-Null
Push-Location -LiteralPath $dest
try{
    New-Item -ItemType Directory -Path 'compiler','helper','dex' |Out-Null
    Copy-Item -LiteralPath $apkPath -Destination original.apk
    if((Get-FileHash -LiteralPath original.apk).Hash -ne $hash){throw 'Input changed while copying'}
    & "$bt\apksigner.bat" verify original.apk
    Assert-Step 'Original signature'
    $zip=[IO.Compression.ZipFile]::OpenRead("$dest\original.apk")
    try{[IO.Compression.ZipFileExtensions]::ExtractToFile($zip.GetEntry('classes3.dex'),"$dest\vendor.dex")}
    finally{$zip.Dispose()}
    & "$env:JAVA_HOME\bin\javac.exe" -encoding UTF-8 --release 8 -classpath $android -d helper "$PSScriptRoot\CompileOnly.java" "$PSScriptRoot\CanStartup.java" "$PSScriptRoot\CanStartupTest.java"
    Assert-Step 'Helper compilation'
    & "$env:JAVA_HOME\bin\java.exe" -cp "helper;$android" com.sr71.radar.CanStartupTest
    Assert-Step 'Startup tests'
    & "$bt\d8.bat" --min-api 23 --lib $android --classpath helper --output dex helper\com\sr71\radar\CanStartup.class
    Assert-Step 'D8'
    & "$env:JAVA_HOME\bin\javac.exe" -proc:none -encoding UTF-8 -classpath $cp -d compiler "$PSScriptRoot\PatchCan.java" "$PSScriptRoot\Repack.java"
    Assert-Step 'Adapter compiler'
    & "$env:JAVA_HOME\bin\java.exe" -cp "compiler;$cp" PatchCan vendor.dex dex\classes.dex classes3.dex
    Assert-Step 'DEX integration'
    & "$PSScriptRoot\Verify-Methods.ps1"
    & "$env:JAVA_HOME\bin\java.exe" -cp compiler Repack
    Assert-Step 'Resource copy'
    & "$bt\zipalign.exe" -p 4 unsigned.apk aligned.apk
    Assert-Step 'Alignment'
    if(!$env:SR71_KS_PASS){throw 'Set SR71_KS_PASS locally for the authorized signing key'}
    & "$bt\apksigner.bat" sign --ks $keys --ks-key-alias $KeyAlias --ks-pass env:SR71_KS_PASS --key-pass env:SR71_KS_PASS --out $result aligned.apk
    Assert-Step 'Signing'
    & "$bt\apksigner.bat" verify --print-certs $result |Select-String 'SHA-256'
    Assert-Step 'Final signature'
    & "$bt\zipalign.exe" -c -p 4 $result
    Assert-Step 'Final alignment'
    & "$env:JAVA_HOME\bin\java.exe" -cp compiler Repack $result
    Assert-Step 'Payload comparison'
    $info=(& "$bt\aapt.exe" dump badging $result|Select-String '^package:').Line
    if($LASTEXITCODE -or !$info.StartsWith("package: name='com.sr71.radar' versionCode='$code' versionName='$version'")){throw 'Wrong application'}
    $info
    (Get-FileHash -LiteralPath $result).Hash
}finally{Pop-Location}
