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
function Replace-StillBlock([string]$Path,[string]$Old,[string]$New) {
    $body=[IO.File]::ReadAllText($Path).Replace([string][char]13,'')
    $old=$Old.Replace([string][char]13,'')
    if([regex]::Matches($body,[regex]::Escape($old)).Count -ne 1){throw "Unexpected base block in $Path"}
    [IO.File]::WriteAllText($Path,$body.Replace($old,$New.Replace([string][char]13,'')),$utf)
}

Replace-StillBlock $gradle 'versionCode 21' 'versionCode 22'
Replace-StillBlock $gradle 'versionName "1.5.11"' 'versionName "1.5.12"'
Copy-Item -LiteralPath "$PSScriptRoot/StillLimitTest.kt" -Destination $tests

Replace-StillBlock $file '        private var confirmed: Long? = null' @'
        private var confirmed: Long? = null
        // Count measured stillness, not time since confirmation or since the last UI tick.
        // A Track belongs to a single sensor and continuity chain. A new one starts on loss.
        private var stillOrigin: Position? = null
        private fun stoppedTooLong(p: P.RadarTarget, pos: Position): Boolean {
            if (confirmed == null || p.dynProp != 0 || hypot(p.vrelLat,p.vrelLong) >= A.SPEED_STATIC) {
                stillOrigin = null
                return false
            }
            val origin = stillOrigin
            // Use a fixed anchor, so many short steps do not look like a long stop.
            if (origin == null || hypot(pos.x-origin.x,pos.y-origin.y) > 0.16) {
                stillOrigin = pos
                return false
            }
            return pos.t - origin.t > 3000L
        }

        private fun clearPerson() {
            stillOrigin = null
            confirmed = null
            matchUntil = null
            remaining = 2
            proof = null
            returned = false
            byPosition = false
            motionTimes.clear()
            samples.clear()
        }
'@
Replace-StillBlock $file @'
                matchUntil=null
                remaining=2
                proof=null
                confirmed = null
                returned = false
                byPosition = false
                velocity.reset()
                motionTimes.clear()
                samples.clear()
'@ @'
                clearPerson()
                velocity.reset()
'@
Replace-StillBlock $file '            // A reappeared track can show a stop again after it resumes moving.' @'
            if (stoppedTooLong(p,pos)) {
                // Do not leave a return anchor for the next ID. Retain velocity background
                // evidence, so real new motion must qualify again under the existing rules.
                clearPerson()
                overrideLabel = A.LABEL_STATIC
                return null
            }
            // A reappeared track can show a stop again after it resumes moving.
'@
$monitor=Join-Path $src 'Monitor.kt'
Replace-StillBlock $monitor 'alt!=original && hold==TRACK_CONTINUOUS -> "疑似人·停留  "+num((hit.stopped?:0L)/1000.0)+" 秒  ·  轨迹连续时保持"' 'alt!=original && hold==TRACK_CONTINUOUS -> "疑似人·停留  ·  连续静止超过 3 秒转固定物"'
Replace-StillBlock $monitor '同轨迹持续判人，丢点后 8 秒内匹配附近唯一目标' '静止超 3 秒转固定物，超时前可匹配 8 秒内重现'
Replace-StillBlock $monitor '按目标速度与轨迹判断，行人停留延长 "+hold+" 秒' '暂留设置 "+hold+" 秒，连续静止超过 3 秒转固定物'
Replace-StillBlock $monitor 'TRACK_CONTINUOUS->"持续"' 'TRACK_CONTINUOUS->"跟踪"'

# The former tests asserted unlimited persistence. Keep the same tracks, and check
# both sides of the new boundary plus the absence of a stale return after expiry.
$track=Join-Path $tests 'TrackTest.kt'
Replace-StillBlock $track 'trackedStopDoesNotExpireAtTwoOrFiveSeconds' 'trackedStopExpiresOnlyAfterThreeSeconds'
Replace-StillBlock $track 'assertEquals("stopped sample $it",A.LABEL_PERSON,send(37))' 'assertEquals("stopped sample $it",if(it<=30) A.LABEL_PERSON else A.LABEL_STATIC,send(37))'
$bg=Join-Path $tests 'BackgroundTest.kt'
Replace-StillBlock $bg 'realWalkAtHighRefreshRetainsStopAndUniqueReturn' 'realWalkAtHighRefreshAllowsReturnBeforeTimeout'
Replace-StillBlock $bg 'repeat(250){assertEquals(A.LABEL_PERSON,step(40,point(12,2,46))[12])}' 'repeat(76){assertEquals(A.LABEL_PERSON,step(40,point(12,2,46))[12])}'
$occ=Join-Path $tests 'OcclusionTest.kt'
Replace-StillBlock $occ 'stillPersonInFrontOfWallKeepsTheLabel' 'stillPersonInFrontOfWallAlsoTimesOut'
Replace-StillBlock $occ 'stopOnAnUnmappedSpotIsNotLearnedAsBackground' 'stopOnAnUnmappedSpotCannotReturnAfterTimeout'
foreach($n in 300,400) {
    Replace-StillBlock $occ ("repeat($n) "+'{ assertEquals(A.LABEL_PERSON,step(point(44,y=51,rcs=6))[44]) }') ("repeat($n) "+'{ assertEquals(if(it<=75) A.LABEL_PERSON else A.LABEL_STATIC,step(point(44,y=51,rcs=6))[44]) }')
}
Replace-StillBlock $occ 'A.LABEL_PERSON,step(point(41,y=51,rcs=6),dt=5700)' 'A.LABEL_STATIC,step(point(41,y=51,rcs=6),dt=5700)'
Replace-StillBlock $occ 'A.LABEL_PERSON,step(point(19,y=51,rcs=6),dt=3000)' 'A.LABEL_STATIC,step(point(19,y=51,rcs=6),dt=3000)'
Replace-StillBlock $occ @'
            val shown=step(point(41,y=51),point(11))
            assertEquals(A.LABEL_PERSON,shown[41])
'@ @'
            val shown=step(point(41,y=51),point(11))
            assertEquals(if(it<=75) A.LABEL_PERSON else A.LABEL_STATIC,shown[41])
'@
