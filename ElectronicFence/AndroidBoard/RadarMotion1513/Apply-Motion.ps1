#requires -Version 7.0
[CmdletBinding()]
param([Parameter(Mandatory)][string]$Project)
$ErrorActionPreference='Stop'
$app=Join-Path $Project 'app'
$src=Join-Path $app 'src/main/java/com/sr71/radar/observer'
$tests=Join-Path $app 'src/test/java/com/sr71/radar'
$gradle=Join-Path $app 'build.gradle'
$engine=Join-Path $src 'Engine.kt'
$pane=Join-Path $src 'ReviewPane.kt'
$monitor=Join-Path $src 'Monitor.kt'
$utf=[Text.UTF8Encoding]::new($false)
function Replace-MotionBlock([string]$Path,[string]$Old,[string]$New) {
    $body=[IO.File]::ReadAllText($Path).Replace([string][char]13,'')
    $old=$Old.Replace([string][char]13,'')
    if([regex]::Matches($body,[regex]::Escape($old)).Count -ne 1){throw "Unexpected base block in $Path"}
    [IO.File]::WriteAllText($Path,$body.Replace($old,$New.Replace([string][char]13,'')),$utf)
}

Replace-MotionBlock $gradle 'versionCode 22' 'versionCode 23'
Replace-MotionBlock $gradle 'versionName "1.5.12"' 'versionName "1.5.13"'
foreach($f in 'MotionEstimator.kt','DriveExample.kt'){
    Copy-Item -LiteralPath "$PSScriptRoot/$f" -Destination $src
}
Copy-Item -LiteralPath "$PSScriptRoot/MotionTest.kt" -Destination $tests
Replace-MotionBlock $engine 'val samples:Map<Int,Sample>) {' 'val samples:Map<Int,Sample>,val motion:MotionView?=null) {'
Replace-MotionBlock $engine '                val t=p?.target' @'
                val t=p?.target
                val m=f.motion
                val offset=m?.offsets?.get(s)
                val estimate=p?.let { m?.result(s,it.id) }
'@
Replace-MotionBlock $engine '                    "停车模式",null,null,null,null,null,null,p?.stopped,null)' @'
                    m?.status?:"停车模式",offset?.let{num(it.f,3)},offset?.let{num(it.r,3)},
                    m?.offsets?.size,m?.support,estimate?.let{num(it.residual,3)},
                    estimate?.label,p?.stopped,m?.yaw?.let{num(it,4)})
'@
Replace-MotionBlock $pane '    private var scenario: Engine? = null' @'
    private var scenario: Engine? = null
    private var drive:DriveExample?=null
    private var motion=MotionEstimator()
'@
Replace-MotionBlock $pane '                demo.demo(step++, now)' @'
                val example=drive
                if(example==null) demo.demo(step++,now) else example.render(demo,step++,now)
'@
Replace-MotionBlock $pane '            monitor.update(shot)' '            monitor.update(motion.compare(shot))'
Replace-MotionBlock $pane '    private fun switch(demo: Boolean, direction: Int) {' @'
    private fun switch(demo: Boolean, direction: Int, example:DriveExample?=null) {
        drive=example
        monitor.example=example
        motion=MotionEstimator()
'@
Replace-MotionBlock $pane @'
            .setItems(arrayOf("实测 · 共用当前四路雷达", "模拟演示 · 不参与联动")) { _, i ->
                afterConfirm { switch(i == 1, 1) }
'@ @'
            .setItems((listOf("实测 · 共用当前四路雷达","模拟 · 行人走停") +
                DriveExample.values().map { "模拟 · "+it.caption+"补偿" }).toTypedArray()) { _, i ->
                afterConfirm { switch(i>0,1,DriveExample.values().getOrNull(i-2)) }
'@
Replace-MotionBlock $monitor '    private var playing=false' @'
    private var playing=false
    var example:DriveExample?=null
    private var showMotion=true
'@
Replace-MotionBlock $monitor '人员识别优化  ·  仅适用静止叉车' '人员识别优化  ·  运动补偿试验'
Replace-MotionBlock $monitor '        hud.labels=visible.associate{it.id to (it.trial(hold) to it.speed)}' @'
        val model=f.motion
        val use=showMotion && model?.offsets?.containsKey(sensor)==true
        fun prediction(p:Hit)=if(use) model?.result(sensor,p.id) else null
        fun shownLabel(p:Hit)=prediction(p)?.label ?: if(use) "待确认" else p.trial(hold)
        hud.labels=visible.associate { p ->
            p.id to (shownLabel(p) to (if(use) prediction(p)?.residual ?: 0.0 else p.speed))
        }
'@
Replace-MotionBlock $monitor 'val tracks=visible.filter{it.trial(hold)!="固定物"}' 'val tracks=visible.filter{shownLabel(it) !in listOf("固定物","随背景")}'
Replace-MotionBlock $monitor '        val scene="行人走停"' '        val scene=example?.caption?:"行人走停"'
Replace-MotionBlock $monitor '            else->f.source+"   ·   实测 · 仅适用静车"' '            else->f.source+"  ·  实测  ·  "+if(use)"补偿预览" else "静车分类"'
Replace-MotionBlock $monitor @'
        val legend=(listOf("疑似人")+visible.map{it.trial(hold)}).distinct().take(4)
        for((i,n) in legend.withIndex()){
            dot(40f+i*99,655f,5f,color(n));label(n,53f+i*99,655f,15f,sub)
        }

        label("停车模式   ·   仅限叉车静止时使用",619f,655f,16f,gold,true,true,312f)
'@ @'
        val state=when {
            model==null -> "等待数据"
            !model.active -> model.status+" · 沿用静车分类"
            sensor !in model.offsets -> "本路证据不足 · 沿用静车分类"
            else -> {
                val yaw=model.yaw?:0.0
                val value=if(yaw==0.0) num(model.offsets.getValue(sensor).norm,2)+" m/s"
                          else num(abs(Math.toDegrees(yaw)))+"°/s"
                model.status+"  "+value+"   ·   "+model.offsets.size+" 路 "+model.support+" 点"
            }
        }
        label(state,24f,655f,17f,if(use)cyan else gold,true,maxWidth=414f)
        label(if(use)"图中为补偿速度" else "图中为相对速度",449f,655f,14f,sub,maxWidth=112f)
        pill(572f,634f,104f,42f,"静车分类",!showMotion){showMotion=false}
        pill(684f,634f,106f,42f,"运动补偿",showMotion){showMotion=true}
'@
Replace-MotionBlock $monitor @'
        for(i in 0..1){
            val x=836f+218*i
            val n=if(i==0)original else alt
            val ink=if(hit==null)sub else color(n)
            val changed=i==1 && alt!=original
            box(x,203f,202f,75f,if(changed)warm else raised,if(changed)gold else stroke,8f)
            label(if(i==0)"原始分类" else "优化分类",x+14,222f,15f,sub)
            label(n,x+14,254f,23f,ink,true)
            if(changed)label("有差异",x+128,254f,14f,gold,true)
        }
'@ @'
        val result=hit?.let { f.motion?.result(sensor,it.id) }
        val trial=result?.label ?: if(hit!=null && f.motion?.active==true)"待确认" else "—"
        val headings=listOf("原始分类","静车优化","运动补偿")
        for((i,n) in listOf(original,alt,trial).withIndex()){
            val x=836f+143*i
            val ink=if(hit==null || n=="—")sub else color(n)
            val changed=if(i==2) result!=null && trial!=alt else i==1 && alt!=original
            box(x,203f,134f,75f,if(changed)warm else raised,if(changed)gold else stroke,8f)
            label(headings[i],x+12,222f,15f,if(i==2)cyan else sub)
            label(n,x+12,253f,21f,ink,true,maxWidth=111f)
        }
'@
Replace-MotionBlock $monitor '        label(hint,836f,299f,15f,if(alt!=original)gold else sub,maxWidth=419f)' @'
        val detail=if(result==null) hint else
            "补偿后 "+num(result.residual,2)+" m/s   ·   随背景也可能是静止的人"
        label(detail,836f,299f,15f,if(result!=null || alt!=original)gold else sub,maxWidth=419f)
'@
Replace-MotionBlock $monitor '判人错误   原版 "+stats.originalErrors+"  /  试验 ' '判人错误   原版 "+stats.originalErrors+"  /  静车 '
Replace-MotionBlock $monitor 'if(f.demo || inReview)"仅本页预览 · 实时联动仍运行" else "主屏和手机同步 · 检测人仅报警"' 'if(f.demo || inReview)"仅本页预览 · 实时联动仍运行" else "补偿仅供对比 · 不参与报警制动"'
$colors=Join-Path $src '../ui/HudStyle.kt'
Replace-MotionBlock $colors '    val LABEL_COLORS = mapOf(' @'
    val LABEL_COLORS = mapOf(
        "随背景" to Color.parseColor("#6CBBCD"),
        "人·停留" to Color.parseColor("#FF9800"),
        "待确认" to Color.parseColor("#FFD676"),
        "快速目标" to Color.parseColor("#D7A1FF"),
'@

# Only the release delay after a person hit changes. Object levels and PLC are untouched.
$radar=Join-Path $src '..'
Replace-MotionBlock "$radar/PersonWarningWindow.kt" 'const val HOLD_MS = 5000L' 'const val HOLD_MS = 3000L'
Replace-MotionBlock "$radar/DistanceEditor.kt" '米仅报警，消失后延时 5 秒' '米仅报警，消失后延时 3 秒'
$occlusion="$tests/OcclusionTest.kt"
Replace-MotionBlock $occlusion 'OneFiveSecondWindow' 'OneThreeSecondWindow'
Replace-MotionBlock $occlusion 'repeat(124)' 'repeat(74)'
Replace-MotionBlock $occlusion '5000L,now-end' '3000L,now-end'
$stop="$tests/StillLimitTest.kt"
Replace-MotionBlock $stop '3700L..8600L' '3700L..6600L'
Replace-MotionBlock $stop 'if(t<8600L)' 'if(t<6600L)'
$warn="$tests/PersonWarningTest.kt"
Replace-MotionBlock $warn 'reappearanceAtFourSecondsMovesDeadlineToNineSeconds' 'reappearanceAtTwoSecondsMovesDeadlineToFiveSeconds'
Replace-MotionBlock $warn 'timer.apply(3999,true,people' 'timer.apply(1999,true,people'
Replace-MotionBlock $warn @'
        observation(timer,4000)
        assertEquals(2,timer.apply(5000,true,people,DistanceHit.NONE).level)
        val held=timer.apply(8999,true,people,DistanceHit.NONE)
'@ @'
        observation(timer,2000)
        assertEquals(2,timer.apply(3000,true,people,DistanceHit.NONE).level)
        val held=timer.apply(4999,true,people,DistanceHit.NONE)
'@
Replace-MotionBlock $warn 'assertSame(DistanceHit.NONE,timer.apply(9000,' 'assertSame(DistanceHit.NONE,timer.apply(5000,'
Replace-MotionBlock $warn 'timer.apply(8999,true' 'timer.apply(6999,true'
Replace-MotionBlock $warn 'timer.apply(9000,true' 'timer.apply(7000,true'
Replace-MotionBlock $warn 'observation(timer,4000,5.001)' 'observation(timer,2000,5.001)'
Replace-MotionBlock $warn 'observation(timer,4100,type=' 'observation(timer,2100,type='
Replace-MotionBlock $warn 'timer.apply(4200,true' 'timer.apply(2200,true'
Replace-MotionBlock $warn 'timer.apply(5049,true' 'timer.apply(3049,true'
Replace-MotionBlock $warn 'timer.apply(5050,true' 'timer.apply(3050,true'
Replace-MotionBlock $warn 'levels(5000L)' 'levels(3000L)'
Replace-MotionBlock $warn 'four[1].apply(5200L' 'four[1].apply(3200L'
Replace-MotionBlock $warn 'four[2].apply(5200L' 'four[2].apply(3200L'
Replace-MotionBlock $warn 'levels(5201L)' 'levels(3201L)'
Replace-MotionBlock $warn 'levels(8000L)' 'levels(6000L)'
