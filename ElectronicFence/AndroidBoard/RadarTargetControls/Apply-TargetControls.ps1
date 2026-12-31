[CmdletBinding()]
param([Parameter(Mandatory=$true)][string]$Project)
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath $Project).Path
$src=Join-Path $root 'app\src\main\java\com\sr71\radar'
$tests=Join-Path $root 'app\src\test\java\com\sr71\radar'
$main="$src\MainActivity.kt"
$analysis="$src\Sr71Analysis.kt"
$build="$root\app\build.gradle"
$utf8=[Text.UTF8Encoding]::new($false)
function Read-TargetSource([string]$file) {
    [IO.File]::ReadAllText($file).Replace([string][char]13,'')
}
function Replace-TargetText([string]$body,[string]$before,[string]$after,[int]$count=1) {
    $before=$before.Replace([string][char]13,'')
    if([regex]::Matches($body,[regex]::Escape($before)).Count -ne $count) {
        throw "Unexpected source near $before"
    }
    $body.Replace($before,$after.Replace([string][char]13,''))
}
$text=Read-TargetSource $main
if(!$text.Contains('ExitControls.addTo(functionRow)') -or (Test-Path "$src\TargetSelection.kt")){
    throw 'Run once on a fresh RadarExit151 project.'
}
$text=Replace-TargetText $text '        @Volatile var snapTargets: List<Sr71Protocol.RadarTarget> = emptyList()' @'
        @Volatile var frame = RadarFrame.EMPTY
        val snapTargets get() = frame.targets
'@
$text=Replace-TargetText $text '        @Volatile var labels: Map<Int, Pair<String, Double>> = emptyMap()' ''
$text=Replace-TargetText $text '    private var lastMeasShown = -1' @'
    private var lastMeasShown = -1
    private var lastFrameShown: RadarFrame? = null
    private var alarmSelection = TargetSelection()
'@
$text=Replace-TargetText $text 'LinearLayout.LayoutParams(452, 254)' 'RadarTargetPanel.videoSize()' 3
$text=Replace-TargetText $text '        rightCol.addView(videoRear, RadarTargetPanel.videoSize())' @'
        rightCol.addView(videoRear, RadarTargetPanel.videoSize())
        val targetPanel = RadarTargetPanel(this) {
            alarmSelection = it
            lastFrameShown = null // refresh alarm highlighting even between CAN cycles
        }
        rightCol.addView(targetPanel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, RadarTargetPanel.HEIGHT))
'@
$text=Replace-TargetText $text '            ch.snapTargets = emptyList()' '            ch.frame = RadarFrame.EMPTY'
$text=Replace-TargetText $text '        updateTable(activeChan.snapTargets)' '        updateTable(activeChan.frame)'
$before=@'
                    ch.snapTargets = snapshot
                    val now2 = System.currentTimeMillis()
                    // 目标跟踪/聚类是分配大户，限 10Hz 减轻 GC（点显示仍 53Hz）
                    if (now2 - ch.lastProcessTs >= 100) {
                        ch.lastProcessTs = now2
                        ch.labels = ch.tracker.update(snapshot)
                        ch.clusters = Sr71Analysis.clusterTargets(snapshot)
                    }
'@
$text=Replace-TargetText $text $before @'
                    val now2 = System.currentTimeMillis()
                    // Keep the original 10 Hz history and clustering cadence. Never borrow
                    // another cycle's label for a new target or a reused target ID.
                    val labels = if (now2 - ch.lastProcessTs >= 100) {
                        ch.lastProcessTs = now2
                        val current = ch.tracker.update(snapshot)
                        ch.clusters = Sr71Analysis.clusterTargets(snapshot)
                        current
                    } else ch.tracker.classifyCurrent(snapshot)
                    ch.frame = RadarFrame(snapshot, labels)
'@
$before=@'
    private fun checkIntrusion(ch: RadarChannel) {
        val targets = ch.snapTargets
        val rs = ch.regionState
        val receiving = ch.enabled && ch.alive(System.currentTimeMillis())
'@
$text=Replace-TargetText $text $before @'
    private fun checkIntrusion(ch: RadarChannel, frame: RadarFrame, now: Long) {
        val rs = ch.regionState
        val receiving = ch.enabled && ch.alive(now)
        val targets = alarmSelection.candidates(frame, receiving)
'@
$text=Replace-TargetText $text '        channels.forEach { checkIntrusion(it) }' ''
$text=Replace-TargetText $text '        radar.targets = if (ch.enabled && ch.alive(now)) ch.snapTargets else emptyList()' @'
        val currentFrame = ch.frame
        // Evaluate all channels before painting alarm markers. Selection never removes dots.
        for (sensor in channels) {
            checkIntrusion(sensor, if (sensor === ch) currentFrame else sensor.frame, now)
        }
        radar.targets = if (ch.enabled && ch.alive(now)) currentFrame.targets else emptyList()
'@
$text=Replace-TargetText $text '        if (ch.measCount != lastMeasShown && ch.alive(now)) {' @'
        if ((ch.measCount != lastMeasShown || currentFrame !== lastFrameShown) && ch.alive(now)) {
            lastFrameShown = currentFrame
'@
$text=Replace-TargetText $text '            val targets = ch.snapTargets' '            val targets = currentFrame.targets'
$text=Replace-TargetText $text '            radar.labels = ch.labels' '            radar.labels = currentFrame.labels'
$text=Replace-TargetText $text '                updateTable(targets)' '                updateTable(currentFrame)'
$text=Replace-TargetText $text '    private fun updateTable(targets: List<Sr71Protocol.RadarTarget>) {' @'
    private fun updateTable(frame: RadarFrame) {
        val targets = frame.targets
'@
$text=Replace-TargetText $text '            val (label, spd) = ch.labels[t.objId]' '            val (label, spd) = frame.labels[t.objId]'
$tracking=Replace-TargetText (Read-TargetSource $analysis) '        private fun speed(t: Sr71Protocol.RadarTarget): Double =' @'
        // Evaluate the original classifier on intervening cycles without appending history.
        fun classifyCurrent(targets: List<Sr71Protocol.RadarTarget>): Map<Int, Pair<String, Double>> =
            targets.associate { it.objId to (classify(it.objId, it) to speed(it)) }

        private fun speed(t: Sr71Protocol.RadarTarget): Double =
'@
$gradle=Replace-TargetText (Read-TargetSource $build) 'versionCode 11' 'versionCode 12'
$gradle=Replace-TargetText $gradle 'versionName "1.5.1"' 'versionName "1.5.2"'
foreach($file in 'TargetSelection.kt','RadarTargetPanel.kt') {
    Copy-Item -LiteralPath "$PSScriptRoot\$file" -Destination $src
}
Copy-Item -LiteralPath "$PSScriptRoot\TargetSelectionTest.kt" -Destination $tests
[IO.File]::WriteAllText($analysis,$tracking,$utf8)
[IO.File]::WriteAllText($main,$text,$utf8)
[IO.File]::WriteAllText($build,$gradle,$utf8)
