[CmdletBinding()]
param([Parameter(Mandatory=$true)][string]$Project)
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath $Project).Path
$src="$root\app\src\main\java\com\sr71\radar"
$utf8=[Text.UTF8Encoding]::new($false)
function Read-Source([string]$file) {
    [IO.File]::ReadAllText($file).Replace([string][char]13,'')
}
function Replace-Entry([string]$body,[string]$before,[string]$after) {
    $after=$after.Replace([string][char]13,'')
    if([regex]::Matches($body,[regex]::Escape($before)).Count -ne 1){throw "Expected 1.5.5 input near $before"}
    $body.Replace($before,$after)
}
foreach($file in 'RadarDebugMenu.kt','RadarDebugPanel.kt'){
    if((Read-Source "$src\$file") -cne (Read-Source "$PSScriptRoot\..\RadarDebug155\$file")){throw "Unexpected $file"}
}
$m=Read-Source "$src\MainActivity.kt"
$p=Read-Source "$src\RadarDebugPanel.kt"
$l=Read-Source "$src\RadarDebugLink.kt"
$h=Read-Source "$src\RadarHudView.kt"
$g=Read-Source "$root\app\build.gradle"
$g=Replace-Entry $g 'versionCode 15' @'
versionCode 16
'@
$g=Replace-Entry $g 'versionName "1.5.5"' @'
versionName "1.5.6"
'@
$m=Replace-Entry $m '    private lateinit var debugPanel: RadarDebugPanel' @'
    private lateinit var debugPanel: RadarDebugPanel
    private val observations = BoardObservation()
    private lateinit var review: com.sr71.observer.ReviewPane

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 7141 && ::review.isInitialized) review.result(resultCode, data)
    }
'@
$m=Replace-Entry $m '        if (::debugPanel.isInitialized) debugPanel.stopSharing()' @'
        if (::review.isInitialized) review.stop()
        if (::debugPanel.isInitialized) debugPanel.stopSharing()
'@
$m=Replace-Entry $m '            debugPanel.visibility == View.VISIBLE -> debugPanel.back()' @'
            ::review.isInitialized && review.visibility == View.VISIBLE -> review.back()
            debugPanel.visibility == View.VISIBLE -> debugPanel.back()
'@
$m=Replace-Entry $m '        distanceFlash=DistanceFlash(this)' @'
        review = com.sr71.observer.ReviewPane(this, observations, {
            updateRangeInfo()
            if (curPanel == "target" && table != null) updateTable(activeChan.frame)
        }) {
            (if (banner.visibility == View.VISIBLE) banner.text else "") to alarmLevel
        }
        rootFrame.addView(review, FrameLayout.LayoutParams(-1,-1))
        debugPanel.observations = observations
        debugPanel.onObserve = { review.open(activeChan.sensorId) }
        distanceFlash=DistanceFlash(this)
'@
$m=Replace-Entry $m '        debugPanel.reset(ch.sensorId)' @'
        debugPanel.reset(ch.sensorId)
        observations.reset(ch.sensorId)
'@
$m=Replace-Entry $m '        if (ch.enabled) debugPanel.offer(sid,type,data)' @'
        if (ch.enabled) {
            debugPanel.offer(sid,type,data)
            if (type == "OBJ_STATUS" || type == "OBJ_GENERAL")
                observations.accept(sid, type, data, ch.cycles.sample)
        }
'@
$m=Replace-Entry $m '        radar.targets=currentFrame.targets' @'
        radar.targets=currentFrame.targets
        radar.labels = observations.labels(ch.sensorId, currentFrame)
        radar.heldIds = if (radar.labels === currentFrame.labels) emptySet() else
            radar.labels.keys.filterTo(mutableSetOf()) { radar.labels[it]?.first != currentFrame.labels[it]?.first }
'@
$m=Replace-Entry $m '            radar.labels = currentFrame.labels' @'
            // Display labels are refreshed each tick, independently of alarm decisions.
'@
$m=Replace-Entry $m '        for (t in targets.sortedBy { it.range }) {' @'
        val shown = observations.labels(ch.sensorId, frame)
        for (t in targets.sortedBy { it.range }) {
'@
$m=Replace-Entry $m 'val (label, spd) = frame.labels[t.objId]' @'
val (label, spd) = shown[t.objId]
'@
$m=Replace-Entry $m '"%.2f".format(spd), wTxt, label)' @'
"%.2f".format(spd), wTxt, if (label != frame.labels[t.objId]?.first) "$label·暂留" else label)
'@
$m=Replace-Entry $m 'tvRangeInfo.text = "${activeChan.name} ▪ 视野' @'
tvRangeInfo.text = (if (observations.hold > 0) "静车优化 · 报警制动按原判 ▪ " else "原判 ▪ ") +
                           "${activeChan.name} ▪ 视野
'@
$h=Replace-Entry $h '    var labels: Map<Int, Pair<String, Double>> = emptyMap()' @'
    var heldIds: Set<Int> = emptySet()
    var labels: Map<Int, Pair<String, Double>> = emptyMap()
'@
$h=Replace-Entry $h '            var tag = "${t.objId}·$label"' @'
            var tag = "${t.objId}·$label"
            if (t.objId in heldIds) tag += "·暂留"
'@
$p=Replace-Entry $p '    private val menu=RadarDebugMenu(c,::openMobile,{ DownloadSettings.open(c) },::fold)' @'
    var observations: BoardObservation? = null
    var onObserve: () -> Unit = {}
    private val menu=RadarDebugMenu(c,::openMobile,{ DownloadSettings.open(c) },::fold).apply {
        onObserve = { fold(); this@RadarDebugPanel.onObserve() }
    }
'@
$p=Replace-Entry $p '        link=service' @'
        service.observations = observations
        link=service
'@
$p=Replace-Entry $p '围栏雷达 1.2.0' @'
围栏雷达 1.2.1
'@
$l=Replace-Entry $l '    val frames = DebugFrames()' @'
    @Volatile var observations: BoardObservation? = null
    val frames = DebugFrames()
'@
$l=Replace-Entry $l '                            output.writeByte(0x71)' @'
                            output.writeByte(0x71)
                            output.flush()
                            val requests = peer.getInputStream()
                            var extended = false
                            if (observations != null) {
                                peer.soTimeout = 150
                                try {
                                    if (requests.read() != 0x76) return@peerScope
                                    extended = true
                                } catch (_: java.net.SocketTimeoutException) {
                                    // A 1.2.0 phone waits for the legacy stream without sending an option.
                                } finally { peer.soTimeout = 2500 }
                            }
'@
$l=Replace-Entry $l '                                frames.write(output,clock())' @'
                                if (!extended && requests.available() > 0) {
                                    if (requests.read() != 0x76) return@peerScope
                                    extended = true
                                }
                                val view = observations
                                if (extended && view != null) view.write(output,clock())
                                else frames.write(output,clock())
'@
foreach($file in 'BoardObservation.kt','RadarDebugMenu.kt'){
    Copy-Item -LiteralPath "$PSScriptRoot\$file" -Destination $src -Force
}
foreach($dir in 'observer','ui'){
    Copy-Item -LiteralPath "$PSScriptRoot\$dir" -Destination "$src\$dir" -Recurse
}
Copy-Item -Path "$PSScriptRoot\tests\*.kt" -Destination "$root\app\src\test\java\com\sr71\radar"
[IO.File]::WriteAllText("$src\MainActivity.kt",$m,$utf8)
[IO.File]::WriteAllText("$src\RadarDebugPanel.kt",$p,$utf8)
[IO.File]::WriteAllText("$src\RadarDebugLink.kt",$l,$utf8)
[IO.File]::WriteAllText("$src\RadarHudView.kt",$h,$utf8)
[IO.File]::WriteAllText("$root\app\build.gradle",$g,$utf8)
