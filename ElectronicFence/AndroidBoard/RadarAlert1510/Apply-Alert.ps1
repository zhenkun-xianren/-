#requires -Version 7.0
[CmdletBinding()]
param([Parameter(Mandatory)][string]$Project)
$ErrorActionPreference='Stop'
$app=Join-Path $Project 'app'
$src=Join-Path $app 'src/main/java/com/sr71/radar'
$tests=Join-Path $app 'src/test/java/com/sr71/radar'
$utf=[Text.UTF8Encoding]::new($false)
function Replace-AlarmBlock([string]$Path,[string]$Old,[string]$New){
    $source=[IO.File]::ReadAllText($Path).Replace([string][char]13,'')
    $old=$Old.Replace([string][char]13,'')
    $new=$New.Replace([string][char]13,'')
    if([regex]::Matches($source,[regex]::Escape($old)).Count -ne 1){throw "Expected one matching 1.5.9 block in $Path ($old)"}
    [IO.File]::WriteAllText($Path,$source.Replace($old,$new),$utf)
}
Replace-AlarmBlock "$app/build.gradle" 'versionCode 19' 'versionCode 20'
Replace-AlarmBlock "$app/build.gradle" 'versionName "1.5.9"' 'versionName "1.5.10"'

# Change the policy at the per-target boundary. Only the highest actual request sets the channel level.
$policy="$src/DistancePolicy.kt"
$old=@'
    fun evaluate(frame: RadarFrame, selection: TargetSelection, active: Boolean): DistanceHit {
        if (!active) return DistanceHit.NONE
        var nearest = Double.MAX_VALUE
        val ids = linkedMapOf<Int, Int>()
        for (t in selection.candidates(frame, true)) {
            val metres = hypot(t.distLong, t.distLat)
            val severity = level(metres)
            if (severity == 0) continue
            ids[t.objId] = severity
            nearest = minOf(nearest, metres)
        }
        return if (ids.isEmpty()) DistanceHit.NONE else DistanceHit(level(nearest), nearest, ids)
    }
'@
$new=@'
    fun evaluate(frame: RadarFrame, selection: TargetSelection, active: Boolean,
                 shown: Map<Int,Pair<String,Double>> = frame.labels): DistanceHit {
        if (!active || (!selection.people && !selection.objects)) return DistanceHit.NONE
        // With people enabled the live HUD owns the person/other distinction.
        // Object-only mode intentionally keeps its original candidate list.
        val input = if (selection.people && shown !== frame.labels) RadarFrame(frame.targets,shown) else frame
        var highest = 0
        var nearest = Double.MAX_VALUE
        val ids = linkedMapOf<Int,Int>()
        for (t in selection.candidates(input,true)) {
            val metres = hypot(t.distLong,t.distLat)
            val zone = level(metres)
            if (zone == 0) continue
            val person = selection.people && input.labels.getValue(t.objId).first == Sr71Analysis.LABEL_PERSON
            val request = if (person) WARNING else zone
            ids[t.objId] = request
            if (request > highest) nearest = metres
            else if (request == highest) nearest = minOf(nearest,metres)
            highest = maxOf(highest,request)
        }
        return if (highest == 0) DistanceHit.NONE else DistanceHit(highest,nearest,ids)
    }
'@
Replace-AlarmBlock $policy $old $new
Replace-AlarmBlock "$tests/DistanceTest.kt" 'assertEquals(3,limits.evaluate(data,TargetSelection(true,false),true).level)' 'assertEquals(DistanceLimits.WARNING,limits.evaluate(data,TargetSelection(true,false),true).level)'
Copy-Item -LiteralPath "$PSScriptRoot/PersonWarningTest.kt" -Destination $tests
Copy-Item -LiteralPath "$PSScriptRoot/PersonWarningWindow.kt" -Destination $src

$activity="$src/MainActivity.kt"
Replace-AlarmBlock $activity '        var hit = DistanceHit.NONE' @'
        val personWindow = PersonWarningWindow()
        var shownLabels: Map<Int,Pair<String,Double>> = emptyMap()
        var hit = DistanceHit.NONE
'@
Replace-AlarmBlock $activity '    private var alarmSelection = TargetSelection()' '    @Volatile private var alarmSelection = TargetSelection()'
Replace-AlarmBlock $activity '    private lateinit var limits: DistanceLimits' '    @Volatile private lateinit var limits: DistanceLimits'
Replace-AlarmBlock $activity '            alarmSelection = it' @'
            alarmSelection = it
            if (!it.people) channels.forEach { lane -> synchronized(lane.cycles) { lane.personWindow.clear() } }
'@
Replace-AlarmBlock $activity '        ch.enabled = !ch.enabled' @'
        ch.enabled = !ch.enabled
        synchronized(ch.cycles) { ch.personWindow.clear() }
'@
Replace-AlarmBlock $activity '                    limits=saved' @'
                    val rangeChanged = limits.warning != saved.warning
                    limits=saved
                    if (rangeChanged) channels.forEach { lane -> synchronized(lane.cycles) { lane.personWindow.clear() } }
'@
# Publish the matching live classification and cycle together; never sample in the gap between the two.
$old=@'
                if (ch.enabled) ch.cycles.start(header,android.os.SystemClock.elapsedRealtime())
            }
            "OBJ_GENERAL" -> if(ch.enabled) ch.cycles.add(
                Sr71Protocol.parseObjGeneral(data),android.os.SystemClock.elapsedRealtime())
'@
$new=@'
                synchronized(ch.cycles) {
                    if (ch.enabled) {
                        ch.cycles.start(header,android.os.SystemClock.elapsedRealtime())
                        observations.accept(sid,type,data,ch.cycles.sample)
                    }
                }
            }
            "OBJ_GENERAL" -> synchronized(ch.cycles) {
                if (ch.enabled) {
                    val before = ch.cycles.sample
                    ch.cycles.add(Sr71Protocol.parseObjGeneral(data),android.os.SystemClock.elapsedRealtime())
                    val sample = ch.cycles.sample
                    observations.accept(sid,type,data,sample)
                    if (sample != null && sample !== before) {
                        ch.personWindow.observe(sample,observations.labels(sid,sample.frame),limits,alarmSelection)
                    }
                }
                Unit
            }
'@
Replace-AlarmBlock $activity $old $new
Replace-AlarmBlock $activity @'
            if (type == "OBJ_STATUS" || type == "OBJ_GENERAL")
                observations.accept(sid, type, data, ch.cycles.sample)
'@ ''
$old=@'
            val sample=sensor.cycles.sample
            sensor.displayed=sample?.takeIf { sensor.enabled && it.fresh(now) }
            val result=limits.evaluate(sensor.frame,alarmSelection,sensor.displayed!=null)
            sensor.hit=result
            radarLevels[sensor.sensorId]=result.level
            highest=maxOf(highest,result.level)
            nearest=minOf(nearest,result.nearest)
'@
$new=@'
            val result=synchronized(sensor.cycles) {
                val at=android.os.SystemClock.elapsedRealtime()
                val current=sensor.cycles.sample?.takeIf { sensor.enabled && it.fresh(at) }
                sensor.displayed=current
                sensor.shownLabels=observations.labels(sensor.sensorId,sensor.frame)
                val live=limits.evaluate(sensor.frame,alarmSelection,current!=null,sensor.shownLabels)
                // An operator may have changed settings since the last arrival. Never use UI time as a new hit.
                if (current!=null) sensor.personWindow.observe(current,sensor.shownLabels,limits,alarmSelection)
                sensor.personWindow.apply(at,sensor.enabled,alarmSelection,live)
            }
            sensor.hit=result
            radarLevels[sensor.sensorId]=result.level
            if (result.level>highest) nearest=result.nearest
            else if (result.level==highest) nearest=minOf(nearest,result.nearest)
            highest=maxOf(highest,result.level)
'@
Replace-AlarmBlock $activity $old $new
Replace-AlarmBlock $activity @'
    private fun evaluateDistances() {
        val now = android.os.SystemClock.elapsedRealtime()
'@ '    private fun evaluateDistances() {'
Replace-AlarmBlock $activity '.filter { it.hit.level==highest }.sortedBy { it.hit.nearest }.map { it.name }' @'
.filter { it.hit.level==highest }.sortedBy { it.hit.nearest }.map {
                if (it.hit === PersonWarningWindow.DELAYED) it.name + "（疑似人延时）" else it.name
            }
'@
Replace-AlarmBlock $activity 'radar.labels = observations.labels(ch.sensorId, currentFrame)' 'radar.labels = ch.shownLabels'
Replace-AlarmBlock $activity 'val shown = observations.labels(ch.sensorId, frame)' 'val shown = ch.shownLabels'
Replace-AlarmBlock $activity 'Display labels are refreshed each tick, independently of alarm decisions.' 'The HUD and the warning decision share the same live labels for this tick.'
Replace-AlarmBlock $activity '(if (observations.hold > 0) "静车优化 · 报警制动按原判 ▪ " else "原判 ▪ ")' @'
(if (observations.hold > 0) "静车优化 · " else "原判 · ") +
                           (if (alarmSelection.people) "疑似人仅报警 ▪ " else "人检关 ▪ ")
'@
Replace-AlarmBlock $activity 'radarLevel == DistanceLimits.WARNING -> "警告区 · 语音报警"' 'radarLevel == DistanceLimits.WARNING -> "雷达警告 · 语音报警"'
Replace-AlarmBlock $activity 'txt += "，最近 %.1f 米".format(radarNearest)' 'txt += "，本级最近 %.1f 米".format(radarNearest)'
Replace-AlarmBlock "$src/RadarTargetPanel.kt" 'summary.text = current.description + "  ·  摄像头独立"' 'summary.text = (if (current.people) "疑似人仅报警" else current.description) + " · 摄像头独立"'
Replace-AlarmBlock "$src/RadarTargetPanel.kt" 'contentDescription = "$title，雷达报警与制动，" + if (on) "开" else "关"' 'contentDescription = (if (person) "检测人，仅报警，" else "检测物，雷达报警与制动，") + if (on) "开" else "关"'
Replace-AlarmBlock "$src/DistanceEditor.kt" 'note.text="预览中，保存后生效。超过 "+yellow+" 米无雷达报警"' 'note.text="检测人开启时，0～"+yellow+" 米仅报警，消失后延时 5 秒"'
Replace-AlarmBlock "$src/DistanceEditor.kt" 'if(brake) "闪红 · 语音报警 · 制动"' 'if(brake) "物体闪红 · 报警 · 制动"'
Replace-AlarmBlock "$src/observer/Monitor.kt" '"原判 · 报警制动依据" else "优化 · 仅显示"' '"原始分类" else "优化分类"'
Replace-AlarmBlock "$src/observer/Monitor.kt" '"主屏和手机同步 · 联动按原判"' '"主屏和手机同步 · 检测人仅报警"'
Replace-AlarmBlock "$src/observer/Engine.kt" '只更改显示标签，保留控制用原判。' '返回当前分类。距离和开关由主界面独立判断。'
