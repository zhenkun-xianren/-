[CmdletBinding()]
param([Parameter(Mandatory=$true)][string]$Project)
$ErrorActionPreference='Stop'
$root=(Resolve-Path $Project).Path
$src="$root\app\src\main\java\com\sr71\radar"
$tests="$root\app\src\test\java\com\sr71\radar"
$utf8=[Text.UTF8Encoding]::new($false)
function Read-BoardSource([string]$file){[IO.File]::ReadAllText($file).Replace([string][char]13,'')}
function Replace-BoardSource([string]$body,[string]$old,[string]$new,[int]$count=1){
 $old=$old.Replace([string][char]13,'')
 if([regex]::Matches($body,[regex]::Escape($old)).Count -ne $count){throw "Unexpected source near $old"}
 $body.Replace($old,$new.Replace([string][char]13,''))
}
function Set-BoardSection([string]$body,[string]$before,[string]$after,[string]$value){
 $a=$body.IndexOf($before,[StringComparison]::Ordinal)
 if($a -lt 0){throw "Missing start $before"}
 $b=$body.IndexOf($after,$a+$before.Length,[StringComparison]::Ordinal)
 if($b -lt 0){throw "Missing end $after"}
 $body.Substring(0,$a)+$value.Replace([string][char]13,'')+[char]10+$body.Substring($b)
}
if(Test-Path "$src\DistancePolicy.kt"){throw 'Use an unmodified build of 1.5.2'}
$m=Read-BoardSource "$src\MainActivity.kt"
$m=Replace-BoardSource $m '        var enabled = true                 // 输出开关' '        @Volatile var enabled = true       // 输出开关'
$m=Set-BoardSection $m '        @Volatile var lastProcessTs' '        val softRegions =' @'
        val cycles = DistanceCycles()
        var displayed: DistanceCycles.Sample? = null
        val frame get() = displayed?.frame ?: RadarFrame.EMPTY
        val snapTargets get() = frame.targets
        val clusters get() = displayed?.clusters.orEmpty()
        var hit = DistanceHit.NONE
'@
$m=Replace-BoardSource $m '        var hwIntruders: List<Sr71Protocol.RadarTarget> = emptyList()' ''
$m=Replace-BoardSource $m '    private var alarmSelection = TargetSelection()' @'
    private var alarmSelection = TargetSelection()
    private lateinit var limits: DistanceLimits
    private lateinit var distanceEditor: DistanceEditor
    private lateinit var distanceButton: Button
    private lateinit var distanceFlash: DistanceFlash
    private var viewBeforeEdit = 12.0

    private fun showBandSettings(value:DistanceLimits, editing:Boolean) {
        radar.bands = value
        radar.editingDistance = editing
        val requested = maxOf(viewBeforeEdit,value.minView)
        val views = listOf(8.0,12.0,20.0)
        radar.viewRange = requested
        prox.viewRange = requested
        rangeBtns.forEachIndexed { i,b -> setBtnActive(b,views[i] == requested) }
        setRailBtn(distanceButton,editing)
        updateRangeInfo()
    }

    private fun openDistanceEditor() {
        if(distanceEditor.visibility==View.VISIBLE)return
        viewBeforeEdit=radar.viewRange
        distanceEditor.open(limits)
    }
'@
$m=Replace-BoardSource $m '            videoFront.isFullscreen -> shrinkVideo(videoFront)' @'
            distanceEditor.visibility == View.VISIBLE -> distanceEditor.cancel()
            videoFront.isFullscreen -> shrinkVideo(videoFront)
'@
$m=Replace-BoardSource $m '        radar = RadarHudView(this)' @'
        limits = DistanceStore.read(this)
        radar = RadarHudView(this)
        radar.bands = limits
'@
$m=Replace-BoardSource $m '        mainRow.addView(rightCol, LinearLayout.LayoutParams(' @'
        // The editor covers only the video windows. Keep both players and their callbacks alive.
        val videoStack = FrameLayout(this)
        videoStack.addView(rightCol,FrameLayout.LayoutParams(-1,-1))
        distanceEditor = DistanceEditor(this,
            preview = { showBandSettings(it,true) },
            finish = { saved ->
                if (saved != null) {
                    limits=saved
                    lastFrameShown=null
                    logRaw("四路检测距离已保存，制动 "+DistanceLimits.metres(saved.brake)+" m，警告 "+DistanceLimits.metres(saved.warning)+" m")
                }
                showBandSettings(limits,false)
            })
        videoStack.addView(distanceEditor,FrameLayout.LayoutParams(-1,-1).apply {
            setMargins(8,8,8,8+RadarTargetPanel.HEIGHT)
        })
        mainRow.addView(videoStack, LinearLayout.LayoutParams(
'@
$m=Replace-BoardSource $m '        val railList = mutableListOf<Button>()' @'
        distanceButton = Button(this).apply {
            text="检测距离"; textSize=15f; tag="distance-open"
            typeface=Typeface.DEFAULT_BOLD
            setPadding(0,0,0,0)
            setOnClickListener { openDistanceEditor() }
        }
        functionRow.addView(distanceButton,LinearLayout.LayoutParams(116,46).apply { leftMargin=6 })
        setRailBtn(distanceButton,false)
        val railList = mutableListOf<Button>()
'@
$m=Replace-BoardSource $m '        setContentView(rootFrame)' @'
        distanceFlash=DistanceFlash(this)
        rootFrame.addView(distanceFlash, FrameLayout.LayoutParams(-1,-1))
        setContentView(rootFrame)
        showBandSettings(limits,false)
'@
$m=Replace-BoardSource $m '            ch.frame = RadarFrame.EMPTY' '            ch.cycles.reset(); ch.displayed = null'
$m=Replace-BoardSource $m '            ch.hwIntruders = emptyList()' '            ch.hit = DistanceHit.NONE'
$m=Replace-BoardSource $m '        ch.enabled = !ch.enabled' @'
        if (!ch.enabled) ch.cycles.reset()
        ch.enabled = !ch.enabled
'@
$m=Set-BoardSection $m '            "OBJ_STATUS" -> {' '            "HEARTBEAT" -> {' @'
            "OBJ_STATUS" -> {
                val header=Sr71Protocol.parseObjStatus(data)
                ch.measCount = header.measCount
                if (ch.enabled) ch.cycles.start(header,android.os.SystemClock.elapsedRealtime())
            }
            "OBJ_GENERAL" -> if(ch.enabled) ch.cycles.add(
                Sr71Protocol.parseObjGeneral(data),android.os.SystemClock.elapsedRealtime())
'@
$m=Set-BoardSection $m '    private fun checkIntrusion(' '    // ================= 定时刷新' @'
    // Use one complete measurement per channel for both display and output decisions.
    private fun evaluateDistances() {
        val now = android.os.SystemClock.elapsedRealtime()
        var highest = 0
        var nearest = Double.MAX_VALUE
        for (sensor in channels) {
            val sample=sensor.cycles.sample
            sensor.displayed=sample?.takeIf { sensor.enabled && it.fresh(now) }
            val result=limits.evaluate(sensor.frame,alarmSelection,sensor.displayed!=null)
            sensor.hit=result
            radarLevels[sensor.sensorId]=result.level
            highest=maxOf(highest,result.level)
            nearest=minOf(nearest,result.nearest)
        }
        radarLevel=highest
        radarNearest=nearest
        radarParts=if(highest==0) emptyList() else channels
            .filter { it.hit.level==highest }.sortedBy { it.hit.nearest }.map { it.name }
        distanceFlash.level=highest
    }

'@
$m=Replace-BoardSource $m '        for ((ch, tv) in connViews) {' @'
        evaluateDistances()
        for ((ch, tv) in connViews) {
'@
$m=Replace-BoardSource $m '(if (!ch.enabled) "关" else if (a) "●" else "×")' '(if (!ch.enabled) "关" else if (ch.displayed != null) "●" else if (a) "!" else "×")'
$m=Replace-BoardSource $m '                a -> HudStyle.NEON' @'
                ch.displayed != null -> HudStyle.NEON
                a -> RadarBands.YELLOW
'@
$m=Set-BoardSection $m '        // Evaluate all channels before painting' '        radar.regionState = ch.regionState' @'
        radar.targets=currentFrame.targets
        radar.distanceLevels=ch.hit.levels
        radar.intruderIds=ch.hit.levels.keys
        radar.distanceLevel=ch.hit.level
'@
$m=Replace-BoardSource $m '            !ch.alive(now) -> "等待 ${ch.name} 数据…（检查接线/供电）"' '            ch.displayed == null -> "${ch.name}无有效目标数据，请检查接线和供电"'
$m=Replace-BoardSource $m '        if ((ch.measCount != lastMeasShown || currentFrame !== lastFrameShown) && ch.alive(now)) {' '        if (ch.measCount != lastMeasShown || currentFrame !== lastFrameShown) {'
$m=Set-BoardSection $m '            radar.intruderIds = (ch.hwIntruders +' '            flashN++' ''
$m=Replace-BoardSource $m '                nearest > 5.0 -> HudStyle.NEON' '                limits.level(nearest) == 0 -> HudStyle.NEON'
$m=Replace-BoardSource $m '                nearest > 2.5 -> HudStyle.AMBER' '                limits.level(nearest) == DistanceLimits.WARNING -> RadarBands.YELLOW'
$m=Replace-BoardSource $m '            radar.trails = ch.tracker.getTrails()' '            radar.trails = ch.displayed?.trails.orEmpty()'
$m=Replace-BoardSource $m '        if (!ch.enabled || !ch.alive(now)) {' '        if (ch.displayed == null) {'
$m=Set-BoardSection $m '        // ---- 四路雷达入侵与报警聚合' '        // ---- AI 视觉入侵' @'
        if (ch.displayed == null) {
            tvCanInfo.text=when {
                channels.none { it.enabled } -> "雷达全关"
                channels.none { it.displayed != null } -> "雷达无数据"
                !ch.enabled -> ch.name+"已关闭"
                else -> ch.name+"无数据"
            }
        }
'@
$m=Replace-BoardSource $m '            val verb = when (level) {' @'
            val verb = when {
                radarLevel == DistanceLimits.BRAKE -> "危险区 · 语音报警 + 制动请求"
                radarLevel == DistanceLimits.WARNING -> "警告区 · 语音报警"
'@
$m=Replace-BoardSource $m '                1 -> "◔ 提醒"' '                level == 1 -> "◔ 提醒"'
$m=Replace-BoardSource $m '                2 -> "⚠ 碰撞报警"' '                level == 2 -> "⚠ 碰撞报警"'
$m=Replace-BoardSource $m '            banner.level = level' @'
            banner.distanceLevel = radarLevel
            banner.level = level
'@
$m=Replace-BoardSource $m '            banner.flash = flash' '            banner.flash = if(radarLevel>0) android.os.SystemClock.uptimeMillis()%1650L in 413L..1237L else flash'


$m=Replace-BoardSource $m 'PLC 位映射：普通报警 M0.0/M0.1=1；制动 M0.0～M0.3=1；解除全部清零' 'PLC 位映射：M0.0 报警，M0.1 运行允许；正常 0/1，警告 1/1，制动 1/0'
$m=Replace-BoardSource $m 'M0.0 / M0.1 / M0.2 / M0.3' '报警 / 运行允许'
$m=Replace-BoardSource $m '(0 until 4).joinToString(" / ")' '(0 until 2).joinToString(" / ")'
$m=Replace-BoardSource $m '提醒不写；普通报警=0x03；制动=0x0F；解除=0x00。' '只写 M0.0 和 M0.1，保留其他 PLC 位。'
$m=Replace-BoardSource $m '软件报警区域（最多 3 个）' '参考区域（最多 3 个）'
$m=Replace-BoardSource $m '最多 3 个软件报警区域' '最多 3 个参考区域'
$m=Replace-BoardSource $m '动作循环切换：提醒（只记录）→ 报警（声光）→ 制动（最高级）。' '区域仅作位置参考，雷达报警和制动按检测距离判断。'
$m=Replace-BoardSource $m '入侵报警 — 进入检测区域，声光报警' '距离报警 — 黄色警告，红色请求制动'
$m=Replace-BoardSource $m '软件区域 ${regs.size} 已添加' '参考区域 ${regs.size} 已添加'
$m=Replace-BoardSource $m '默认动作：报警' '仅作参考'
$m=Set-BoardSection $m '            val act = styleBtn(Button(this))' '            val del = styleBtn(Button(this))' @'
            val act = TextView(this).apply {
                text="仅参考"; textSize=12f; setTextColor(HudStyle.TXT_DIM)
            }
            row.addView(act)
'@
$m=Replace-BoardSource $m 'label = "区域${i + 1}·${reg.action}"' 'label = "参考区域${i + 1}"'
$m=Replace-BoardSource $m 'hasIntruders = reg.intruders.isNotEmpty(),' 'hasIntruders = false,'

$hud=Read-BoardSource "$src\RadarHudView.kt"
$hud=Replace-BoardSource $hud '    var intruderIds: Set<Int> = emptySet()' @'
    var intruderIds: Set<Int> = emptySet()
    internal var bands = DistanceLimits()
    internal var editingDistance = false
    internal var distanceLevel = 0
    internal var distanceLevels: Map<Int,Int> = emptyMap()
'@
$hud=Replace-BoardSource $hud '        drawSoftRegions(canvas, s)' @'
        drawSoftRegions(canvas, s)
        RadarBands.draw(canvas,w,h,cx,cy,s,dirDown,viewRange,bands,editingDistance)
'@
$hud=Replace-BoardSource $hud 'stroke.color = HudStyle.withAlpha(HudStyle.DANGER, 140)' 'stroke.color = HudStyle.withAlpha(RadarBands.colour(distanceLevel), 140)'
$hud=Replace-BoardSource $hud '        val intr = intruderIds.isNotEmpty()' '        val intr = false // Hardware outline is a reference, not the distance output.'
$hud=Replace-BoardSource $hud '检测区域 ${rs.regionId}' '参考区域 ${rs.regionId}'
$hud=Replace-BoardSource $hud '            val col = if (isIntr) HudStyle.DANGER' '            val col = if (isIntr) RadarBands.colour(distanceLevels[t.objId] ?: distanceLevel)'
$hud=Replace-BoardSource $hud 'stroke.color = HudStyle.withAlpha(HudStyle.DANGER, 120)' 'stroke.color = HudStyle.withAlpha(col, 120)'
$banner=Read-BoardSource "$src\AlarmBannerView.kt"
$banner=Replace-BoardSource $banner '    var level = 2' @'
    internal var distanceLevel = 0
    var level = 2
'@
$banner=Replace-BoardSource $banner '        val (base, dark, txtc) = STYLES[level] ?: STYLES.getValue(2)' @'
        val (base, dark, txtc) = if(distanceLevel==DistanceLimits.WARNING)
            Triple(RadarBands.YELLOW,Color.rgb(235,176,32),Color.rgb(35,24,4))
        else STYLES[level] ?: STYLES.getValue(2)
        tp.textSize=25f
        if(distanceLevel>0) tp.textSize=minOf(25f,25f*(w-20f)/tp.measureText(text).coerceAtLeast(1f))
'@

$protocol=Read-BoardSource "$src\PpiProtocol.kt"
$protocol=Set-BoardSection $protocol '    /** 提醒不写 PLC' '    /** 生成 38' @'
    // M0.0 = alarm, M0.1 = run permission. Never include other addresses in a sync.
    fun maskForAlarm(level: Int): Int = when {
        level >= 3 -> 0x01
        level >= 2 -> 0x03
        else -> 0x02
    }

    // Withdraw the run request first on a brake transition, restore it last.
    fun writeOrder(mask: Int): IntArray =
        if (mask and 2 == 0) intArrayOf(1,0) else intArrayOf(0,1)

'@
$ppi=Read-BoardSource "$src\PpiMaster.kt"
$ppi=Replace-BoardSource $ppi 'M0.0～M0.3' 'M0.0、M0.1' 2
$ppi=Replace-BoardSource $ppi '提醒=0000；普通报警=0011；制动=1111；解除=0000。' 'M0.0 报警，M0.1 运行允许。'
$ppi=Replace-BoardSource $ppi 'M0.4～M0.7' 'M0.2～M0.7'
$ppi=Replace-BoardSource $ppi 'private var wantMask = 0' 'private var wantMask = PpiProtocol.maskForAlarm(0)'
$ppi=Replace-BoardSource $ppi 'if (!dirty && !periodic)' 'if (!dirty && !periodic && wantMask == confirmedMask)'
$ppi=Replace-BoardSource $ppi '                for (bit in 0 until 4) {' @'
                for (bit in PpiProtocol.writeOrder(target)) {
                    if (!running || target != wantMask) break
'@
$ppi=Replace-BoardSource $ppi '                val previous = confirmedMask' @'
                if (!running || target != wantMask) {
                    confirmedMask = -1
                    dirty = true
                    continue
                }
                val previous = confirmedMask
'@
$ppi=Replace-BoardSource $ppi '(0 until 4).joinToString' '(0 until 2).joinToString'
$pt=Read-BoardSource "$tests\PpiProtocolTest.kt"
$pt=Set-BoardSection $pt '        assertEquals(0x00, PpiProtocol.maskForAlarm(0))' '    @Test' @'
        assertEquals(2, PpiProtocol.maskForAlarm(0))
        assertEquals(2, PpiProtocol.maskForAlarm(1))
        assertEquals(3, PpiProtocol.maskForAlarm(2))
        assertEquals(1, PpiProtocol.maskForAlarm(3))
        assertArrayEquals(intArrayOf(1,0), PpiProtocol.writeOrder(1))
        for(mask in 2..3) assertArrayEquals(intArrayOf(0,1), PpiProtocol.writeOrder(mask))
    }

'@
$gradle=Replace-BoardSource (Read-BoardSource "$root\app\build.gradle") 'versionCode 12' 'versionCode 13'
$gradle=Replace-BoardSource $gradle 'versionName "1.5.2"' 'versionName "1.5.3"'
foreach($file in 'DistancePolicy.kt','DistanceEditor.kt','RadarBands.kt'){
 Copy-Item -LiteralPath "$PSScriptRoot\$file" -Destination $src -Force
}
Copy-Item -LiteralPath "$PSScriptRoot\DistanceTest.kt" -Destination $tests -Force
[IO.File]::WriteAllText("$src\MainActivity.kt",$m,$utf8)
[IO.File]::WriteAllText("$src\RadarHudView.kt",$hud,$utf8)
[IO.File]::WriteAllText("$src\AlarmBannerView.kt",$banner,$utf8)
[IO.File]::WriteAllText("$src\PpiProtocol.kt",$protocol,$utf8)
[IO.File]::WriteAllText("$src\PpiMaster.kt",$ppi,$utf8)
[IO.File]::WriteAllText("$tests\PpiProtocolTest.kt",$pt,$utf8)
[IO.File]::WriteAllText("$root\app\build.gradle",$gradle,$utf8)
