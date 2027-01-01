[CmdletBinding()]
param([Parameter(Mandatory=$true)][string]$Project)
$ErrorActionPreference='Stop'
$src="$Project\app\src\main\java\com\sr71\radar"
$tests="$Project\app\src\test\java\com\sr71\radar"
$utf8=[Text.UTF8Encoding]::new($false)
function Read-Source([string]$file){[IO.File]::ReadAllText($file).Replace([string][char]13,'')}
function Edit-Source([string]$body,[string]$before,[string]$after){
    if([regex]::Matches($body,[regex]::Escape($before)).Count -ne 1){throw "Unexpected 1.5.6 source near $before"}
    $body.Replace($before,$after.Replace([string][char]13,''))
}
function Remove-Block([string]$text,[string]$from,[string]$until){
    $i=$text.IndexOf($from)
    $j=$text.IndexOf($until,$i)
    if($i -lt 0 -or $j -le $i){throw 'Unexpected region source'}
    $text.Remove($i,$j-$i)
}
$g=Edit-Source (Read-Source "$Project\app\build.gradle") 'versionCode 16' 'versionCode 17'
$g=Edit-Source $g 'versionName "1.5.6"' 'versionName "1.5.7"'
$m=Read-Source "$src\MainActivity.kt"
$m=Remove-Block $m '    /** 各通道上线约 2s 后自动激活默认硬件区域' '    private fun cancelRegion()'
$m=Remove-Block $m '        // 各通道上线后自动激活默认硬件区域' '        // 显示通道无数据时'
$m=Edit-Source $m '        var regionAppliedSeq = -1          // 默认区域是否已下发' @'
        // Hide the former demo rectangle on echo. Never erase a stored zone on the device.
        var manualRegionZero = false
        fun visibleRegion() = regionState?.takeUnless {
            !manualRegionZero && it.regionId == 0 && it.maxOutput == 5 &&
                kotlin.math.abs(it.p1Long - 1.0) < 0.01 && kotlin.math.abs(it.p1Lat - 2.0) < 0.01 &&
                kotlin.math.abs(it.p2Long - 6.0) < 0.01 && kotlin.math.abs(it.p2Lat + 2.0) < 0.01
        }
'@
$m=Edit-Source $m '                      Sr71Protocol.buildRegionCfg(rid, p1l, p1t, p2l, p2t, maxn))' @'
                      Sr71Protocol.buildRegionCfg(rid, p1l, p1t, p2l, p2t, maxn))
            if (rid == 0) ch.manualRegionZero = true
'@
$m=Edit-Source $m '        ch.regionState = null' @'
        if (rid == 0) ch.manualRegionZero = false
        ch.regionState = null
'@
$m=Edit-Source $m 'radar.regionState = ch.regionState' 'radar.regionState = ch.visibleRegion()'
$m=Edit-Source $m '        radar.distanceLevels=ch.hit.levels' @'
        radar.motionIds = if (radar.heldIds.isEmpty()) emptySet() else observations.motionIds(ch.sensorId, currentFrame)
        radar.returnedIds = if (radar.heldIds.isEmpty()) emptySet() else observations.returnedIds(ch.sensorId, currentFrame)
        radar.continuous = observations.hold == com.sr71.observer.TRACK_CONTINUOUS
        radar.distanceLevels=ch.hit.levels
'@
$m=Edit-Source $m '        val shown = observations.labels(ch.sensorId, frame)' @'
        val shown = observations.labels(ch.sensorId, frame)
        val moving = observations.motionIds(ch.sensorId, frame)
        val returned = observations.returnedIds(ch.sensorId, frame)
'@
$m=Edit-Source $m 'if (label != frame.labels[t.objId]?.first) "$label·暂留" else label' @'
when {
                    label == frame.labels[t.objId]?.first || t.objId in moving -> label
                    t.objId in returned -> "$label·重现"
                    observations.hold == com.sr71.observer.TRACK_CONTINUOUS -> "$label·停留"
                    else -> "$label·暂留"
                }
'@
if($m.Contains('applyDefaultRegion') -or $m.Contains('regionAppliedSeq')){throw 'Default region remains'}
$h=Read-Source "$src\RadarHudView.kt"
$h=Edit-Source $h '    var heldIds: Set<Int> = emptySet()' @'
    var heldIds: Set<Int> = emptySet()
    var motionIds: Set<Int> = emptySet()
    var returnedIds: Set<Int> = emptySet()
    var continuous = false
'@
$h=Edit-Source $h '            if (t.objId in heldIds) tag += "·暂留"' @'
            if (t.objId in heldIds && t.objId !in motionIds) tag += when {
                t.objId in returnedIds -> "·重现"
                continuous -> "·停留"
                else -> "·暂留"
            }
'@
$l=Read-Source "$src\RadarDebugLink.kt"
$l=Edit-Source $l '                            var extended = false' @'
                            var extended = false
                            var trackingClient = false
'@
$l=Edit-Source $l '                                if (extended && view != null) view.write(output,clock())' @'
                                if (extended && !trackingClient && requests.available() > 0) {
                                    if (requests.read() != 0x77) return@peerScope
                                    trackingClient = true
                                }
                                if (extended && view != null) view.write(output,clock(),trackingClient)
'@
foreach($file in 'RadarDebugMenu.kt','RadarDebugPanel.kt'){
    $body=Edit-Source (Read-Source "$src\$file") '围栏雷达 1.2.1' '围栏雷达 1.2.2'
    [IO.File]::WriteAllText("$src\$file",$body,$utf8)
}
foreach($file in 'Engine.kt','Monitor.kt','StopHistory.kt'){
    Copy-Item -LiteralPath "$PSScriptRoot\$file" -Destination "$src\observer\$file" -Force
}
Copy-Item -LiteralPath "$PSScriptRoot\BoardObservation.kt" -Destination $src -Force
Copy-Item -LiteralPath "$PSScriptRoot\TrackTest.kt" -Destination $tests
[IO.File]::WriteAllText("$src\MainActivity.kt",$m,$utf8)
[IO.File]::WriteAllText("$src\RadarHudView.kt",$h,$utf8)
[IO.File]::WriteAllText("$src\RadarDebugLink.kt",$l,$utf8)
[IO.File]::WriteAllText("$Project\app\build.gradle",$g,$utf8)
