param([Parameter(Mandatory)][string]$Board,[switch]$CheckAuto)
$ErrorActionPreference='Stop'
$phone=Split-Path -Parent $PSScriptRoot
$hostJava=Join-Path $Board 'app\src\main\java\com\sr71'
$mobileJava=Join-Path $phone 'app\src\main\java\com\sr71'
$out=Join-Path $phone 'build\link'
New-Item -ItemType Directory -Path $out -Force|Out-Null
if((Get-Content "$hostJava\link\DistanceWire.java" -Raw).Replace([string][char]13,'') -cne (Get-Content "$mobileJava\link\DistanceWire.java" -Raw).Replace([string][char]13,'')){throw 'Different protocol sources'}
$files=@('Box','Presence','Review','Profile','DistanceReading','RangeHost','Calibrator')|ForEach-Object {Join-Path $hostJava "camerabench\$_.java"}
& javac -encoding UTF-8 -d $out @files "$hostJava\link\DistanceWire.java" "$hostJava\link\CalState.java" "$mobileJava\distance\DistanceClient.java" "$Board\tests\DistanceFixture.java" "$PSScriptRoot\LinkTest.java"
if($LASTEXITCODE){throw 'Compilation failed'}
& java -cp $out com.sr71.distance.LinkTest
if($LASTEXITCODE){throw 'Loopback failed'}
if($CheckAuto){
 $ip=([Net.NetworkInformation.NetworkInterface]::GetAllNetworkInterfaces() | Where-Object { $_.OperationalStatus -eq 'Up' } | ForEach-Object { $_.GetIPProperties().UnicastAddresses } | ForEach-Object { $_.Address.IPAddressToString } | Where-Object {$_ -match '^(10\.|172\.(1[6-9]|2\d|3[01])\.|192\.168\.)'} | Select-Object -First 1)
 if(!$ip){throw 'No private local interface'}
 & java -cp $out com.sr71.distance.LinkTest $ip
 if($LASTEXITCODE){throw 'Local discovery failed'}
}
