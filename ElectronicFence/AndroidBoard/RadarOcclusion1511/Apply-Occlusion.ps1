#requires -Version 7.0
[CmdletBinding()]
param([Parameter(Mandatory)][string]$Project)
$ErrorActionPreference='Stop'
$app=Join-Path $Project 'app'
$src=Join-Path $app 'src/main/java/com/sr71/radar/observer'
$tests=Join-Path $app 'src/test/java/com/sr71/radar'
$gradle=Join-Path $app 'build.gradle'
$file=Join-Path $src 'StopHistory.kt'
$utf=[Text.UTF8Encoding]::new($false)
function Replace-OcclusionBlock([string]$Path,[string]$Old,[string]$New) {
    $body=[IO.File]::ReadAllText($Path).Replace([string][char]13,'')
    $old=$Old.Replace([string][char]13,'')
    if([regex]::Matches($body,[regex]::Escape($old)).Count -ne 1){throw "Unexpected base block in $Path"}
    [IO.File]::WriteAllText($Path,$body.Replace($old,$New.Replace([string][char]13,'')),$utf)
}
if(([IO.File]::ReadAllText($file) -replace '\r','') -cne
   ([IO.File]::ReadAllText("$PSScriptRoot/../RadarTrack159/StopHistory.kt") -replace '\r','')){
    throw 'Expected 1.5.10 observer'
}
Replace-OcclusionBlock $gradle 'versionCode 20' 'versionCode 21'
Replace-OcclusionBlock $gradle 'versionName "1.5.10"' 'versionName "1.5.11"'
Copy-Item -LiteralPath "$PSScriptRoot/ReflectorHistory.kt" -Destination $src
Copy-Item -LiteralPath "$PSScriptRoot/OcclusionTest.kt" -Destination $tests
Replace-OcclusionBlock $file '    private val radius = 0.50' @'
    private val radius = 0.50
    private val reflectors = ReflectorHistory()
'@
Replace-OcclusionBlock $file '        val starts=mutableMapOf<Int,P.RadarTarget>()' @'
        // Test both possible ways of inheriting a pedestrian: continuing ID and unique reappearance.
        // Do this before running either the old velocity history or reconnect on the restored point.
        reflectors.begin(now)
        for (p in points) {
            val id=p.objId
            if (labels.getValue(id).first!=A.LABEL_STATIC) continue
            val prior=next[id]?.lastPerson() ?: anchors[id]?.takeIf { options[id]==1 && id !in next }
                ?: continue
            if (reflectors.restored(p,prior.x,prior.y,prior.t,points)) {
                next[id]=Track()
                options.remove(id)
            }
        }
        val starts=mutableMapOf<Int,P.RadarTarget>()
'@
Replace-OcclusionBlock $file '        tracks = next' @'
        reflectors.learn(hits,now)
        tracks = next
'@
