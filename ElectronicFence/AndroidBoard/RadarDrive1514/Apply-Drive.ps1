#requires -Version 7.0
[CmdletBinding()]
param([Parameter(Mandatory)][string]$Project)
$ErrorActionPreference='Stop'
$src="$Project/app/src/main/java/com/sr71/radar"
$tests="$Project/app/src/test/java/com/sr71/radar"
$gradle="$Project/app/build.gradle"
function Replace-RoadBlock([string]$File,[string]$Before,[string]$After) {
    $text=[IO.File]::ReadAllText($File).Replace([string][char]13,'')
    $old=$Before.Replace([string][char]13,'')
    if([regex]::Matches($text,[regex]::Escape($old)).Count -ne 1){throw "Unexpected original in $File $Before"}
    [IO.File]::WriteAllText($File,$text.Replace($old,$After.Replace([string][char]13,'')),[Text.UTF8Encoding]::new($false))
}
Replace-RoadBlock $gradle 'versionCode 23' 'versionCode 24'
Replace-RoadBlock $gradle 'versionName "1.5.13"' 'versionName "1.5.14"'
Copy-Item -LiteralPath "$PSScriptRoot/RoadEvidence.kt" -Destination "$src/observer"
Copy-Item -LiteralPath "$PSScriptRoot/RoadEvidenceTest.kt" -Destination $tests
$board="$src/BoardObservation.kt"
Replace-RoadBlock $board '    private class Published(val source: DistanceCycles.Sample, val sample: Sample)' @'
    private val road=com.sr71.observer.RoadEvidence()
    @Volatile var selection=TargetSelection()
    private inner class Published(val source: DistanceCycles.Sample, val original: Sample, val adjusted: Sample) {
        fun forMode(mode:TargetSelection) = if(mode.people && !mode.objects) adjusted else original
        val sample get()=forMode(selection)
    }
'@
Replace-RoadBlock $board '    private class Lane {' '    private inner class Lane(val sid:Int) {'
Replace-RoadBlock $board 'latest = Published(source, result)' 'latest = Published(source, result, road.process(sid,result))'
Replace-RoadBlock $board 'private val lanes = Array(5) { Lane() }' 'private val lanes = Array(5) { Lane(it) }'
Replace-RoadBlock $board '    fun reset(sid: Int) = lanes[sid].reset()' '    @Synchronized fun reset(sid: Int) { lanes[sid].reset(); road.reset(sid) }'
Replace-RoadBlock $board '    fun accept(sid: Int,' '    @Synchronized fun accept(sid: Int,'
Replace-RoadBlock $board 'fun labels(sid: Int, frame: RadarFrame):' '@JvmOverloads fun labels(sid: Int, frame: RadarFrame, mode: TargetSelection = selection):'
Replace-RoadBlock $board '        if (data.sample.hits.none' @'
        val chosen=data.forMode(mode)
        if (chosen.hits.none
'@
Replace-RoadBlock $board '        return data.sample.hits.associate' '        return chosen.hits.associate'
Replace-RoadBlock $board '        val current = linkedMapOf<Int,Sample>()' @'
        val mode=selection
        val current = linkedMapOf<Int,Sample>()
'@
Replace-RoadBlock $board 'val sample = lanes[sid].latest?.sample ?: continue' 'val sample = lanes[sid].latest?.forMode(mode) ?: continue'
$main="$src/MainActivity.kt"
Replace-RoadBlock $main '@Volatile private var alarmSelection = TargetSelection()' 'private val alarmSelection get() = observations.selection'
Replace-RoadBlock $main '            alarmSelection = it' '            observations.selection = it'
Replace-RoadBlock $main '                        ch.personWindow.observe(sample,observations.labels(sid,sample.frame),limits,alarmSelection)' @'
                        val mode=alarmSelection
                        ch.personWindow.observe(sample,observations.labels(sid,sample.frame,mode),limits,mode)
'@
Replace-RoadBlock $main 'if (observations.hold > 0) "静车优化 · " else "原判 · "' 'if (observations.hold == 0) "原判 · " else if(alarmSelection.people && !alarmSelection.objects) "行车优化 · " else "静车优化 · "'
