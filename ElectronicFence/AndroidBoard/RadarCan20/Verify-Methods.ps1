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
