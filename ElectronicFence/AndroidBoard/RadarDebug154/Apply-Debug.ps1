[CmdletBinding()]
param([Parameter(Mandatory=$true)][string]$Project)
$ErrorActionPreference='Stop'
$root=(Resolve-Path -LiteralPath $Project).Path
$src="$root\app\src\main\java\com\sr71\radar"
$tests="$root\app\src\test\java\com\sr71\radar"
$utf8=[Text.UTF8Encoding]::new($false)
function Update-RadarBlock([string]$body,[string]$match,[string]$replacement){
    $match=$match.Replace([string][char]13,'')
    if([regex]::Matches($body,[regex]::Escape($match)).Count -ne 1){throw "Unexpected source near $match"}
    $body.Replace($match,$replacement.Replace([string][char]13,''))
}
if(Test-Path "$src\RadarDebugLink.kt"){throw 'Use a new 1.5.3 build.'}
$m=[IO.File]::ReadAllText("$src\MainActivity.kt").Replace([string][char]13,'')
$m=Update-RadarBlock $m '    private lateinit var distanceEditor: DistanceEditor' @'
    private lateinit var distanceEditor: DistanceEditor
    private lateinit var debugPanel: RadarDebugPanel
'@
$m=Update-RadarBlock $m '    private fun openDistanceEditor() {' @'
    private fun openDistanceEditor() {
        debugPanel.fold()
'@
$m=Update-RadarBlock $m '    override fun onDestroy() {' @'
    override fun onDestroy() {
        if (::debugPanel.isInitialized) debugPanel.stopSharing()
'@
$m=Update-RadarBlock $m '            distanceEditor.visibility == View.VISIBLE -> distanceEditor.cancel()' @'
            debugPanel.visibility == View.VISIBLE -> debugPanel.fold()
            distanceEditor.visibility == View.VISIBLE -> distanceEditor.cancel()
'@
$m=Update-RadarBlock $m '                exitRequested = true' @'
                exitRequested = true
                debugPanel.stopSharing()
'@
$m=Update-RadarBlock $m '        mainRow.addView(videoStack, LinearLayout.LayoutParams(' @'
        debugPanel = RadarDebugPanel(this)
        videoStack.addView(debugPanel,FrameLayout.LayoutParams(-1,-1).apply {
            setMargins(8,8,8,8+RadarTargetPanel.HEIGHT)
        })
        mainRow.addView(videoStack, LinearLayout.LayoutParams(
'@
$m=Update-RadarBlock $m '        val functionRow = LinearLayout(this)' @'
        val functionRow = object:LinearLayout(this) {
            override fun onMeasure(widthMeasureSpec:Int,heightMeasureSpec:Int) {
                // Preserve all existing buttons on 800 px displays.
                val available=View.MeasureSpec.getSize(widthMeasureSpec)
                debugPanel.button.layoutParams.width=(available-676).coerceIn(88,140)
                super.onMeasure(widthMeasureSpec,heightMeasureSpec)
            }
        }
'@
$m=Update-RadarBlock $m '        distanceButton = Button(this).apply {' @'
        functionRow.addView(debugPanel.button,LinearLayout.LayoutParams(140,46).apply { leftMargin=6 })
        distanceButton = Button(this).apply {
'@
$m=Update-RadarBlock $m '        ch.enabled = !ch.enabled' @'
        ch.enabled = !ch.enabled
        debugPanel.reset(ch.sensorId)
'@
$anchor=@'
    }

    // ================= 配置下发 =================
'@
$m=Update-RadarBlock $m $anchor @'
        if (ch.enabled) debugPanel.offer(sid,type,data)
    }

    // ================= 配置下发 =================
'@
$gradle=[IO.File]::ReadAllText("$root\app\build.gradle")
$gradle=Update-RadarBlock $gradle 'versionCode 13' 'versionCode 14'
$gradle=Update-RadarBlock $gradle 'versionName "1.5.3"' 'versionName "1.5.4"'
foreach($name in 'RadarDebugLink.kt','RadarDebugPanel.kt'){
    Copy-Item -LiteralPath "$PSScriptRoot\$name" -Destination $src
}
Copy-Item -LiteralPath "$PSScriptRoot\DebugFramesTest.kt" -Destination $tests
[IO.File]::WriteAllText("$src\MainActivity.kt",$m,$utf8)
[IO.File]::WriteAllText("$root\app\build.gradle",$gradle,$utf8)
