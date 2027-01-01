$ErrorActionPreference='Stop'
function Read-Methods([string]$Dex) {
    $lines=& "$env:ANDROID_HOME\build-tools\34.0.0\dexdump.exe" -d $Dex
    if($LASTEXITCODE){throw 'dexdump failed'}
    $map=@{}
    $key=$null
    foreach ($line in $lines) {
        if($line -match '\|(\[[0-9a-f]+\] )(.+\S:\(.*)$') {
            $key=$Matches[2].Trim()
            if($map.ContainsKey($key)){throw "duplicate $key"}
            $map[$key]=[Collections.Generic.List[string]]::new()
        } elseif ($key -and $line -match '\|[0-9a-f]{4,}: (.+)$') {
            $map[$key].Add(($Matches[1] -replace ' // (?:method|field|type|string|proto)@[0-9a-f]+$',''))
        } else {$key=$null}
    }
    $map
}
$left=Read-Methods 'vendor.dex'
$right=Read-Methods 'classes3.dex'
$entry='com.sr71.radar.MainActivity.onCreate:(Landroid/os/Bundle;)V'
if(!$left.ContainsKey($entry) -or $left.Count -lt 100){throw "method count $($left.Count)"}
$changes=@($left.Keys |Where-Object { !$right.ContainsKey($_) -or ($left[$_] -join '|') -cne ($right[$_] -join '|')})
$more=@($right.Keys|Where-Object {!$left.ContainsKey($_)})
"Old methods=$($left.Count) modified=$($changes.Count) new=$($more.Count)"
$changes|Select-Object -First 8
$more |Sort-Object
if($changes.Count -ne 1 -or $changes[0] -cne $entry){throw 'Non-startup method changed'}
$orig=$left[$entry];$patched=$right[$entry]
if($orig.Count+1 -ne $patched.Count -or $patched[-2] -notmatch 'invoke-static/range.*CanStartup;.start:' -or $patched[-1] -ne 'return-void'){throw 'Invalid startup'}
$patched.RemoveAt($patched.Count-2)
if(($orig -join '|') -cne ($patched -join '|')){throw 'Startup method mismatch'}
if($more |Where-Object {$_ -notmatch '^com\.sr71\.radar\.(CanStartup\.|MainActivity\.sr71(ConfigureCan|AttachCan):)'}){throw 'Unexpected new method'}
'PASS: only one additional invoke in onCreate; original methods retained.'
function Assert-SingleCall([string]$Caller,[string]$Callee) {
    $body=$right["com.sr71.radar.$Caller"]
    $pattern='^invoke-.*?, Lcom/sr71/radar/'+[regex]::Escape($Callee)+'$'
    if(@($body | Where-Object {$_ -cmatch $pattern}).Count -ne 1){
        throw "Expected exactly one call from $Caller to $Callee"
    }
}
$activity='(Lcom/sr71/radar/MainActivity;)V'
Assert-SingleCall 'CanStartup.run:()V' "MainActivity;.sr71AttachCan:$activity"
Assert-SingleCall "MainActivity.sr71AttachCan:$activity" 'MainActivity;.openCan:()V'
Assert-SingleCall 'MainActivity.openCan:()V' 'SocketCan;.socketcanOpen:(Ljava/lang/String;)I'
Assert-SingleCall 'MainActivity.openCan:()V' 'MainActivity;.startRx:()V'
Assert-SingleCall 'MainActivity.openCan:()V' 'MainActivity;.startCanWatchdog:()V'
'PASS: CAN attachment, socket, receiver and watchdog calls verified.'
