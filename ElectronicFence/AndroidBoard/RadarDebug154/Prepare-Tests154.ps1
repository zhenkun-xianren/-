[CmdletBinding()]
param(
 [Parameter(Mandatory=$true)][string]$Project,
 [Parameter(Mandatory=$true)][string]$Scratch,
 [Parameter(Mandatory=$true)][string]$PhoneApp
)
$ErrorActionPreference='Stop'
if(!([IO.File]::ReadAllText("$PhoneApp\build.gradle").Contains('versionName "1.2.0"'))){throw 'Need RadarView 1.2.0'}
$utf8=[Text.UTF8Encoding]::new($false)
$versions=@{
    'FrameReader.kt'='771DDC27922EB800CB0D915A855D5AE1B4A51B96DA20A110EF43CDECB6B7ECD6'
    'Sr71Analysis.kt'='316A37C7565B669C018EBBAB66767A2F8AE156C934EE1219EDBCAD3749658AF4'
    'Sr71Protocol.kt'='DAC61E62396DA8DD2006F2DF2E4FFE75DEDD22D0A4F2D0BFABD14B63B065EEAE'
}
& "$PSScriptRoot\..\RadarDistance153\Prepare-Ui153.ps1" -Project $Project -Scratch $Scratch
$tests="$Scratch\app\src\test\java\com\sr71\radar"
$fixture="$tests\mobile"
New-Item -ItemType Directory -Path $fixture|Out-Null
foreach($name in $versions.Keys) {
    $src=[IO.File]::ReadAllText("$PhoneApp\src\main\java\com\sr71\mobile\$name").Replace([string][char]13,'')
    $digest=[Convert]::ToHexString([Security.Cryptography.SHA256]::HashData($utf8.GetBytes($src)))
    if($digest -ne $versions[$name]){throw "Unexpected mobile source: $name"}
    # Only change package/import names in the test copy to avoid board class collisions.
    [IO.File]::WriteAllText("$fixture\$name",$src.Replace('com.sr71.radar','com.sr71.phonefixture'),$utf8)
}
$panel="$Scratch\app\src\main\java\com\sr71\radar\RadarDebugPanel.kt"
$text=[IO.File]::ReadAllText($panel)
$where='RadarDebugLink({ DebugNetwork.address(app) }, { SystemClock.elapsedRealtime() })'
if(!$text.Contains($where)){throw 'Check connection factory'}
# Exercise the real button against a loopback-only, OS-assigned port. Never bind a LAN port during tests.
[IO.File]::WriteAllText($panel,$text.Replace($where,'RadarDebugLink({ java.net.InetAddress.getByName("127.0.0.1") as java.net.Inet4Address }, { SystemClock.elapsedRealtime() }, 0)'),$utf8)
foreach($file in 'DebugProtocolTest.kt','DebugUiTest.kt'){
    Copy-Item -LiteralPath "$PSScriptRoot\$file" -Destination $tests
}
