[CmdletBinding()]
param(
    [Parameter(Mandatory=$true)][string[]]$Apk,
    [string]$Sdk = $env:ANDROID_SDK_ROOT,
    [string]$JavaHome = $env:JAVA_HOME
)
# Maintainer tool. Verify approved releases before adding their immutable digests to the offline catalogue.
$ErrorActionPreference='Stop'
$jar = Join-Path $Sdk 'build-tools\34.0.0\lib\apksigner.jar'
$aapt = Join-Path $Sdk 'build-tools\34.0.0\aapt2.exe'
$java = Join-Path $JavaHome 'bin\java.exe'
if((Get-FileHash -LiteralPath $jar).Hash -ne 'EEFDD6AED9DB9FB849E4C98A50D8741E19D1B674BA6547220BCB9C3ED152123A' -or
   (Get-FileHash -LiteralPath $aapt).Hash -ne '4C7300D84054AA5E970323166CD078C88CF653110E15A30FBE9F8FE55A6857C0'){throw 'Check SDK tool versions'}
$outFile = Join-Path $PSScriptRoot 'src\ApprovedApks.txt'
$entries=@()
if(Test-Path -LiteralPath $outFile){$entries=@(Get-Content -LiteralPath $outFile -Encoding UTF8)}
foreach($file in $Apk){
    $path=(Get-Item -LiteralPath $file).FullName
    $lock=[IO.File]::OpenRead($path)
    try {
        $badging= & $aapt dump badging $path
        if($LASTEXITCODE -ne 0 -or $badging[0] -cnotmatch "^package: name='(com\.sr71\.(?:radar|camerabench))' versionCode='(\d+)' versionName='([0-9.]+)'(?: |$)"){throw "Unexpected package: $path"}
        $id=$Matches[1]; $code=$Matches[2]; $name=$Matches[3]
        $report= & $java '-Duser.language=en' -jar $jar verify --print-certs $path
        $signers=@($report | Where-Object { $_ -match '^Signer #\d+ certificate SHA-256 digest:' })
        if($LASTEXITCODE -ne 0 -or $signers.Count -ne 1 -or $signers[0] -notmatch '^Signer #1 certificate SHA-256 digest: ([0-9a-f]{64})$'){throw "Invalid or multiple signatures: $path"}
        $cert=$Matches[1].ToUpperInvariant()
        if($cert -notin @('4FD4C4F4218B31DE7C0F811EE854A0002EA25C6360285804E90265367CB540C0','BB00E655BBA79A1E985E16BC79B6CA9F0EEEAE231880D1F58199E7167448E95B')){throw "Unrecognized signing certificate: $path"}
        $hash=(Get-FileHash -LiteralPath $path).Hash
        $suffix=if($id -ceq 'com.sr71.camerabench'){ " $id" }else{ '' }
        $entries+="$hash $cert $code $name$suffix"
        Write-Output "Verified $id $name ($code) $($cert.Substring(0,8))"
    } finally {$lock.Dispose()}
}
[IO.File]::WriteAllLines($outFile,[string[]]@($entries | Sort-Object -Unique),[Text.Encoding]::ASCII)