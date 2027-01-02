#requires -Version 7.0
[CmdletBinding()]
param([Parameter(Mandatory)][string]$Project)
$ErrorActionPreference='Stop'
$folder="$Project/app/src/main/java/com/sr71/radar"
$encoding=[Text.UTF8Encoding]::new($false)
function Read-Source([string]$path) { [IO.File]::ReadAllText($path).Replace([string][char]13,'') }
function Edit-Once([string]$old,[string]$new) {
    if(!$script:body.Contains($old) -or $script:body.IndexOf($old,[StringComparison]::Ordinal) -ne $script:body.LastIndexOf($old,[StringComparison]::Ordinal)){
        throw "Expected a unique 1.5.15 source block: $old"
    }
    $script:body=$script:body.Replace($old,$new.Replace([string][char]13,''))
}
function Edit-Block([string]$from,[string]$until,[string]$new) {
    $a=$script:body.IndexOf($from,[StringComparison]::Ordinal)
    if($a -lt 0){throw "Missing $from"}
    $b=$script:body.IndexOf($until,$a,[StringComparison]::Ordinal)
    if($b -le $a){throw "Missing $until"}
    Edit-Once $script:body.Substring($a,$b-$a) ($new + [char]10 + [char]10)
}
$body=Read-Source "$Project/app/build.gradle"
Edit-Once 'versionCode 25' 'versionCode 26'
Edit-Once 'versionName "1.5.15"' 'versionName "1.5.16"'
$gradle=$body
$body=Read-Source "$folder/VideoPane.kt"
Edit-Once '    @Volatile var aiEnabled = false' @'
    internal val personWarning = CameraPersonWarning()
    internal class Grab(val bitmap: Bitmap, val capture: CameraPersonWarning.Capture?)
    @Volatile var aiEnabled = false
'@
Edit-Once '    fun releasePlayer() {' @'
    fun releasePlayer() {
        personWarning.clear()
'@
Edit-Once '    fun grabFrame(): Bitmap? {' '    internal fun grabFrame(): Grab? {'
Edit-Block '    private fun doGrab(sw: Int, sh: Int)' '    /** AI 线程回写检测结果。 */' @'
    private fun doGrab(sw: Int, sh: Int): Grab? {
        // Never access the texture or query the player from the inference thread.
        val stamp = try { textureView.surfaceTexture?.timestamp } catch (_: Exception) { null }
        val playing = player?.isPlaying == true
        val now = android.os.SystemClock.elapsedRealtime()
        val bitmap = try { textureView.getBitmap(sw, sh) } catch (_: Throwable) { null }
        return bitmap?.let { Grab(it, personWarning.capture(now,stamp,playing)) }
    }
'@
Edit-Block '    /** (闯入人员数, 闯入异物/车辆数) */' '    fun startCorridorDraw()' @'
    internal fun objectIntrusions() = CameraPersonWarning.objectCount(corridor != null, aiDets)
'@
$video=$body
$body=Read-Source "$folder/RadarTargetPanel.kt"
Edit-Once 'text = "雷达报警与制动"' 'text = "检测与报警"'
Edit-Once '        summary.text = (if (current.people) "疑似人仅报警" else current.description) + " · 摄像头独立"' @'
        summary.text = if (current.people) "人 · 雷达与视频仅报警" else "人 · 雷达与视频已关"
'@
Edit-Once '"检测人，仅报警，"' '"检测人，雷达和摄像头仅报警，"'
$controls=$body
$body=Read-Source "$folder/MainActivity.kt"
Edit-Once '            observations.selection = it' @'
            observations.selection = it
            syncCameraSwitches()
'@
Edit-Once '    private fun loadAiCfg() {' @'
    private fun syncCameraSwitches() {
        videoFront.personWarning.switches(alarmSelection.people, videoFront.aiEnabled)
        videoRear.personWarning.switches(alarmSelection.people, videoRear.aiEnabled)
    }

    private fun loadAiCfg() {
'@
Edit-Once '        videoRear.aiEnabled = p.getBoolean("rear_en", true)' @'
        videoRear.aiEnabled = p.getBoolean("rear_en", true)
        syncCameraSwitches()
'@
Edit-Once '        pane.aiEnabled = !pane.aiEnabled' @'
        pane.aiEnabled = !pane.aiEnabled
        syncCameraSwitches()
'@
Edit-Block '        hintAi.text = ' '        hintAi.setTextColor' @'
        hintAi.text = "「检测人」和对应视频 AI 开启时，全画面见人即报警，不限雷达距离，不触发制动。" +
                      "车辆和异物只在轨道区提醒。画区域时点选至少 3 个角点，再点「完成」。"
'@
Edit-Once '"AI 入侵检测生效"' '"车辆和异物区域提醒生效"'
Edit-Once '                val bmp = pane.grabFrame()' @'
                val grab = pane.grabFrame()
                val bmp = grab?.bitmap
'@
Edit-Once '                    val dets = eng.detect(bmp, pane.aiConf)' @'
                    val dets = eng.detect(bmp, pane.aiConf)
                    pane.personWarning.detected(grab.capture,dets)
'@
Edit-Once '                                // 目标底部中点（脚/着地点）做入侵判断' @'
                                // 人员的报警与轨道区域无关，画框仍保留。
                                if (d.cat == 0) continue
'@
Edit-Once '        distanceFlash.level=highest' '        // The combined flash is updated once, after camera evaluation.'
Edit-Block '        var aiLevel = 0' '        // 雷达 + AI 合并驱动' @'
        val cameraNow = android.os.SystemClock.elapsedRealtime()
        fun videoAlert(pane: VideoPane, name: String): Pair<Int,Int> {
            if (!pane.aiEnabled) return 0 to 0
            val people = if (alarmSelection.people) pane.personWarning.activeCount(cameraNow) else 0
            val objects = pane.objectIntrusions()
            if (people > 0) aiParts.add("AI·$name(人员×$people)")
            if (objects > 0) aiParts.add("AI·$name(异物×$objects)")
            return people to objects
        }
        val (frontPeople,frontObjects) = videoAlert(videoFront,"前视频")
        val (rearPeople,rearObjects) = videoAlert(videoRear,"后视频")
        val aiLvF = CameraPersonWarning.level(frontPeople,frontObjects)
        val aiLvR = CameraPersonWarning.level(rearPeople,rearObjects)
        val aiPF = frontPeople > 0
        val aiPR = rearPeople > 0
        val aiOF = frontObjects > 0
        val aiOR = rearObjects > 0
        val flashLevel = CameraPersonWarning.flash(radarLevel,aiPF,aiPR)
        distanceFlash.level = flashLevel
'@
Edit-Once '                radarLevel == DistanceLimits.WARNING -> "雷达警告 · 语音报警"' @'
                radarLevel == DistanceLimits.WARNING -> "雷达警告 · 语音报警"
                aiPF || aiPR -> "视频人员 · 语音报警"
'@
Edit-Once '                txt += "，本级最近 %.1f 米".format(radarNearest)' '                txt += (if(aiPF || aiPR) "，雷达最近 %.1f 米" else "，本级最近 %.1f 米").format(radarNearest)'
Edit-Once '            banner.distanceLevel = radarLevel' '            banner.distanceLevel = flashLevel'
Edit-Once '            banner.flash = if(radarLevel>0)' '            banner.flash = if(flashLevel>0)'
[IO.File]::WriteAllText("$folder/MainActivity.kt",$body,$encoding)
[IO.File]::WriteAllText("$folder/VideoPane.kt",$video,$encoding)
[IO.File]::WriteAllText("$folder/RadarTargetPanel.kt",$controls,$encoding)
[IO.File]::WriteAllText("$Project/app/build.gradle",$gradle,$encoding)
Copy-Item "$PSScriptRoot/CameraPersonWarning.kt" -Destination $folder
Copy-Item "$PSScriptRoot/CameraPersonWarningTest.kt" -Destination "$Project/app/src/test/java/com/sr71/radar"
