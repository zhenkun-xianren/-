#requires -Version 7.0
param([Parameter(Mandatory)][string]$Classes)
$ErrorActionPreference='Stop'
$base=(Resolve-Path -LiteralPath $Classes).Path
$hashes=foreach($file in (Get-ChildItem -File -Recurse -LiteralPath $base -Filter '*.class'|Sort-Object FullName)){
    $file.FullName.Substring($base.Length)+' '+(Get-FileHash -LiteralPath $file.FullName).Hash
}
if(!$hashes){throw 'No compiled classes'}
$alg=[Security.Cryptography.SHA256]::Create()
try { [BitConverter]::ToString($alg.ComputeHash([Text.Encoding]::UTF8.GetBytes(($hashes -join [char]10)))).Replace('-','') } finally {$alg.Dispose()}
