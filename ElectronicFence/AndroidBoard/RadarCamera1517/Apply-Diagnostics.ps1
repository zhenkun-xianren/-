#requires -Version 7.0
param([Parameter(Mandatory)][string]$Project)
$ErrorActionPreference='Stop'
$src="$Project/app/src/main/java/com/sr71/radar"
function Set-Block([string]$old,[string]$new) {
    if(!$script:body.Contains($old) -or $script:body.IndexOf($old,[StringComparison]::Ordinal) -ne $script:body.LastIndexOf($old,[StringComparison]::Ordinal)){throw "Missing unique 1.5.16 anchor: $old"}
    $script:body=$script:body.Replace($old,$new.Replace([string][char]13,''))
}
function Read-Part([string]$path){[IO.File]::ReadAllText($path).Replace([string][char]13,'')}
$files=@{}
$body=Read-Part "$Project/app/build.gradle"
Set-Block 'versionCode 26' 'versionCode 27'
Set-Block 'versionName "1.5.16"' 'versionName "1.5.17"'
$files["$Project/app/build.gradle"]=$body
$body=Read-Part "$src/VideoPane.kt"
Set-Block 'internal class Grab(val bitmap: Bitmap, val capture: CameraPersonWarning.Capture?)' 'internal class Grab(val bitmap: Bitmap, val capture: CameraPersonWarning.Capture?, val stamp: Long?, val at: Long)'
Set-Block 'Grab(it, personWarning.capture(now,stamp,playing))' 'Grab(it, personWarning.capture(now,stamp,playing), if(playing) stamp else null, now)'
$files["$src/VideoPane.kt"]=$body
$body=Read-Part "$src/PersonWarningWindow.kt"
Set-Block '    fun clear() { lastPersonAt = null }' @'
    fun clear() { lastPersonAt = null }

    // The caller already holds the channel lock. Never advance or clear the timer here.
    fun activeForDisplay(now:Long):Boolean = lastPersonAt?.let { now-it in 0L until HOLD_MS } == true
'@
$files["$src/PersonWarningWindow.kt"]=$body
$body=Read-Part "$src/MainActivity.kt"
Set-Block '                    pane.personWarning.detected(grab.capture,dets)' @'
                    pane.personWarning.detected(grab.capture,dets)
                    debugPanel.feed?.offer(if(pane===videoFront) 0 else 1,grab.stamp,grab.at,bmp,dets)
'@
Set-Block '        val aiOR = rearObjects > 0' @'
        val aiOR = rearObjects > 0
        debugPanel.feed?.let { pipe ->
            var personMask=0
            if(alarmSelection.people) for(sensor in channels) {
                if (sensor.enabled && synchronized(sensor.cycles) { sensor.personWindow.activeForDisplay(cameraNow) })
                    personMask = personMask or (1 shl (sensor.sensorId-1))
            }
            pipe.status(cameraNow,alarmSelection.people,
                (if(videoFront.aiEnabled)1 else 0) or (if(videoRear.aiEnabled)2 else 0),personMask,
                (if(aiPF)1 else 0) or (if(aiPR)2 else 0))
        }
'@
$files["$src/MainActivity.kt"]=$body
$body=Read-Part "$src/RadarDebugPanel.kt"
Set-Block '    private val keep=action("收起面板","debug-fold",true)' @'
    private val keep=action("收起面板","debug-fold",true)
    val feed get()=link?.feed
    private val allowPictures=CheckBox(c).apply {
        text="允许手机查看前后画面 · 仅本次调试"
        tag="debug-pictures"; isSaveEnabled=false
        setTextColor(Color.rgb(185,230,244))
        setTextSize(TypedValue.COMPLEX_UNIT_PX,16f)
        setOnCheckedChangeListener { _, enabled -> feed?.allow(enabled) }
    }
'@
Set-Block '        body.addView(version,lp(-1,27))' @'
        body.addView(version,lp(-1,27))
        body.addView(allowPictures,lp(-1,38))
'@
Set-Block 'label("围栏雷达 1.2.2"' 'label("围栏雷达 1.2.3"'
Set-Block '四路雷达数据共享中' '雷达与人员来源共享中'
Set-Block '手机打开「雷达实测」查看目标。收起面板继续共享，结束调试后连接码失效。' '手机打开「摄像头调试」查看来源。勾选后可看画面。收起仍共享，结束调试后关闭。'
Set-Block '        val previous=link' @'
        allowPictures.isChecked=false
        val previous=link
'@
$files["$src/RadarDebugPanel.kt"]=$body
$body=Read-Part "$src/RadarDebugLink.kt"
Set-Block '    val frames = DebugFrames()' @'
    val frames = DebugFrames()
    val feed = CameraFeed()
'@
Set-Block 'package com.sr71.radar' @'
package com.sr71.radar

import com.sr71.diagnostics.SourceWire
'@
Set-Block '                            var trackingClient = false' @'
                            var trackingClient = false
                            var diagnostics: SourceWire? = null
'@
Set-Block '                                if (extended && view != null) view.write(output,clock(),trackingClient)' @'
                                if (trackingClient && view != null) {
                                    if (requests.available()>0) {
                                        when (requests.read()) {
                                            SourceWire.STATUS -> {
                                                if (diagnostics!=null) return@peerScope
                                                diagnostics=SourceWire(pin,nonce)
                                                feed.session(true)
                                            }
                                            SourceWire.PREVIEW -> if(diagnostics!=null) feed.preview(true)
                                            SourceWire.PAUSE -> feed.preview(false)
                                            else -> return@peerScope
                                        }
                                    }
                                    diagnostics?.write(output,feed.snapshot(clock()))
                                }
                                if (extended && view != null) view.write(output,clock(),trackingClient)
'@
Set-Block '                    } finally { client = null }' '                    } finally { feed.session(false); client = null }'
Set-Block '        runCatching { server?.close() }' @'
        feed.allow(false)
        feed.session(false)
        runCatching { server?.close() }
'@
$files["$src/RadarDebugLink.kt"]=$body
foreach($path in $files.Keys){[IO.File]::WriteAllText($path,$files[$path],[Text.UTF8Encoding]::new($false))}
Copy-Item "$PSScriptRoot/CameraFeed.kt" -Destination $src
[IO.Directory]::CreateDirectory("$src/../diagnostics")|Out-Null
Copy-Item "$PSScriptRoot/SourceWire.kt" -Destination "$src/../diagnostics"
Copy-Item "$PSScriptRoot/CameraFeedTest.kt" -Destination "$Project/app/src/test/java/com/sr71/radar"
