#requires -Version 7.0
param([Parameter(Mandatory)][string]$Project)
$ErrorActionPreference='Stop'
$src="$Project/app/src/main/java/com/sr71/radar"
$files=@{}
function Edit-Source([string]$old,[string]$new) {
    $old=$old.Replace([string][char]13,'')
    if(!$script:body.Contains($old) -or $script:body.IndexOf($old,[StringComparison]::Ordinal) -ne $script:body.LastIndexOf($old,[StringComparison]::Ordinal)){throw "Missing unique 1.5.17 anchor: $old"}
    $script:body=$script:body.Replace($old,$new.Replace([string][char]13,''))
}
function Read-Part([string]$path){[IO.File]::ReadAllText($path).Replace([string][char]13,'')}
$body=Read-Part "$Project/app/build.gradle"
Edit-Source 'versionCode 27' 'versionCode 28'
Edit-Source 'versionName "1.5.17"' 'versionName "1.5.18"'
$files["$Project/app/build.gradle"]=$body
$body=Read-Part "$src/VideoPane.kt"
Edit-Source '    @Volatile var aiEnabled = false' @'
    // Decoder progress can still be available when a vendor SurfaceTexture timestamp is constant.
    // Never use the fallback for the safety-related person timer.
    @Volatile private var debugFrameAt = -1L
    @Volatile var aiEnabled = false
'@
Edit-Source '            it.setVideoTextureView(textureView)' @'
            it.setVideoTextureView(textureView)
            it.setVideoFrameMetadataListener { _,_,_,_ ->
                debugFrameAt=android.os.SystemClock.elapsedRealtime()
            }
'@
Edit-Source '        personWarning.clear()' @'
        debugFrameAt=-1L
        personWarning.clear()
'@
Edit-Source '        return bitmap?.let { Grab(it, personWarning.capture(now,stamp,playing), if(playing) stamp else null, now) }' @'
        val decoded=debugFrameAt
        val debugStamp=when {
            decoded>=0 && now-decoded in 0L..1250L -> decoded
            playing && decoded<0 -> stamp
            else -> null
        }
        return bitmap?.let { Grab(it, personWarning.capture(now,stamp,playing), debugStamp, now) }
'@
$files["$src/VideoPane.kt"]=$body
$body=Read-Part "$src/MainActivity.kt"
Edit-Source '            if (eng == null) {' '            if (eng == null && debugPanel.feed?.running!=true) {'
Edit-Source '                if (!pane.aiEnabled) continue' @'
                val debug = debugPanel.feed?.takeIf { it.running }
                if ((!pane.aiEnabled || eng==null) && debug==null) continue
'@
Edit-Source @'
                try {
                    val dets = eng.detect(bmp, pane.aiConf)
                    pane.personWarning.detected(grab.capture,dets)
                    debugPanel.feed?.offer(if(pane===videoFront) 0 else 1,grab.stamp,grab.at,bmp,dets)
'@ @'
                val cameraIndex=if(pane===videoFront) 0 else 1
                if (eng==null || !pane.aiEnabled) {
                    try { debug?.offer(cameraIndex,grab.stamp,grab.at,bmp,null) }
                    finally { bmp.recycle() }
                    worked=true
                    Thread.sleep(60)
                    continue
                }
                try {
                    val dets = try { eng.detect(bmp, pane.aiConf) }
                    catch(t:Throwable) {
                        debug?.offer(cameraIndex,grab.stamp,grab.at,bmp,null)
                        throw t
                    }
                    pane.personWarning.detected(grab.capture,dets)
                    debug?.offer(cameraIndex,grab.stamp,grab.at,bmp,dets)
'@
$files["$src/MainActivity.kt"]=$body
$body=Read-Part "$src/RadarDebugLink.kt"
Edit-Source '                            var diagnostics: SourceWire? = null' @'
                            var diagnostics: SourceWire? = null
                            var withDrive=false
'@
Edit-Source '                                                feed.session(true)' '                                                feed.session(true,withDrive)'
Edit-Source '                                            SourceWire.PAUSE -> feed.preview(false)' @'
                                            // PAUSE before STATUS negotiates drive metadata. A 1.5.17
                                            // server safely treats that preamble as a no-op.
                                            SourceWire.PAUSE -> {
                                                if(diagnostics==null)withDrive=true
                                                feed.preview(false)
                                            }
'@
Edit-Source '                                    diagnostics?.write(output,feed.snapshot(clock()))' @'
                                    diagnostics?.let { wire ->
                                        if(withDrive)feed.radar(view.snapshot(clock()))
                                        wire.write(output,feed.snapshot(clock()))
                                    }
'@
$files["$src/RadarDebugLink.kt"]=$body
$body=Read-Part "$src/RadarDebugPanel.kt"
Edit-Source '            if(shown!=current.phase) render()' @'
            if(shown!=current.phase) render()
            if(shown==DebugPhase.CONNECTED)note.text="行驶方向 · "+Travel.name(current.feed.direction)+"  /  只读"
'@
Edit-Source 'label("围栏雷达 1.2.3"' 'label("围栏雷达 1.2.4"'
Edit-Source '允许手机查看前后画面 · 仅本次调试' '允许手机查看前后画面 · 本次有效，关 AI 也可预览'
$files["$src/RadarDebugPanel.kt"]=$body
foreach($path in $files.Keys){[IO.File]::WriteAllText($path,$files[$path],[Text.UTF8Encoding]::new($false))}
Copy-Item "$PSScriptRoot/DriveVision.kt","$PSScriptRoot/CameraFeed.kt" -Destination $src
Copy-Item "$PSScriptRoot/SourceWire.kt" -Destination "$src/../diagnostics"
Copy-Item "$PSScriptRoot/DriveVisionTest.kt" -Destination "$Project/app/src/test/java/com/sr71/radar"
