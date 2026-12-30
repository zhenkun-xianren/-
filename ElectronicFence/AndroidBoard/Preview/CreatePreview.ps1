#Requires -Version 7.0
# Create a standalone Android Studio project from the sanitized board sources.
param([Parameter(Mandatory)][string]$Destination)
$ErrorActionPreference = 'Stop'
if (Test-Path -LiteralPath $Destination) { throw 'Choose a new output directory.' }
$gitBoard = (Resolve-Path "$PSScriptRoot\..\SR71Radar").Path
$src = 'app\src\main\java\com\sr71\radar'
$k = "$gitBoard\$src"
$preview = (New-Item -ItemType Directory -Path $Destination).FullName
Copy-Item "$gitBoard\gradlew.bat","$gitBoard\gradlew","$gitBoard\gradle" -Destination $preview -Recurse
$main="$preview\app\src\main"
New-Item -ItemType Directory -Path $main -Force|Out-Null
Copy-Item "$gitBoard\build.gradle","$gitBoard\settings.gradle","$gitBoard\gradle.properties" -Destination $preview -Force
foreach($name in @('java','res','cpp')){
 $origin="$gitBoard\app\src\main\$name"
 if(!(Test-Path "$main\$name")){Copy-Item -LiteralPath $origin -Destination $main -Recurse}
}
Copy-Item "$PSScriptRoot\DistanceInputs.kt" -Destination "$preview\$src\ui\DistanceInputs.kt"
Copy-Item "$gitBoard\app\src\test\java\com\sr71\radar\control\RadarFixture.kt" -Destination "$preview\$src\control\RadarFixture.kt"
$uiMain="$preview\$src\MainActivity.kt"
$uiPanel="$preview\$src\ui\StopPreviewPanel.kt"
$source=[IO.File]::ReadAllText("$k\MainActivity.kt").Replace('private val simulationMode = false','private val simulationMode = true').Replace('private val socketCan = SocketCan()', 'private val socketCan by lazy { SocketCan() }')
$from=$source.IndexOf('    override fun onCreate(savedInstanceState: Bundle?) {')
if ($from -lt 0) { throw 'Board entry point missing' }
$to=$source.IndexOf('    override fun onDestroy()', $from)
if($to -le $from){throw "Could not isolate launch path"}
$launch=@'
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        check(!AppConfig.configured)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        check(simulationMode)
        buildUi()
        tvClock.text = clockFmt.format(Date())
        val inputs = com.sr71.radar.ui.DistanceInputs(this, distanceCycles) {
            renderDistance(simulation = true)
        }
        val row = tvRangeInfo.parent as LinearLayout
        railBtns.forEach { row.removeView(it) }
        row.addView(inputs)
        fun syncInputs() = inputs.sync(activeChan.sensorId, activeChan.name, stopPreview.selection)
        stopPreview.onSelectionChanged = { syncInputs() }
        // Only local channel flags are changed in this preview. Never call toggleRadar or sendFrame.
        switchButtons.forEach { (ch, button) ->
            button.setOnClickListener {
                ch.enabled = !ch.enabled
                refreshChanButtons()
            }
        }
        showButtons.forEach { (ch, button) ->
            button.setOnClickListener {
                activeChan = ch
                radar.dirDown = ch == rear
                updateRangeInfo()
                refreshChanButtons()
                syncInputs()
            }
        }
        refreshChanButtons()
        syncInputs()
    }

'@
$testSource=$source.Substring(0,$from)+$launch+$source.Substring($to)
if ($launch -match 'openCan\(|startRx\(|PpiMaster\(|ModbusSlave\(|BoardMaster\('){ throw 'Unexpected hardware initialization' }
[IO.File]::WriteAllText($uiMain,$testSource,[Text.UTF8Encoding]::new($false))
if($source.Substring($source.IndexOf('    private fun buildUi()')) -cne $testSource.Substring($testSource.IndexOf('    private fun buildUi()'))){throw 'UI mismatch'}
if((Get-FileHash "$k\ui\StopPreviewPanel.kt").Hash -ne (Get-FileHash $uiPanel).Hash){throw 'Widget changed'}
$gradle=[IO.File]::ReadAllText("$gitBoard\app\build.gradle").Replace('applicationId "com.sr71.radar"','applicationId "com.sr71.radar.uipreview"').Replace('versionCode 11','versionCode 15').Replace('versionName "1.5.1"','versionName "1.5.1-preview.5"').Replace('abiFilters "arm64-v8a", "armeabi-v7a"','abiFilters "x86", "arm64-v8a", "armeabi-v7a"')
if (!$gradle.Contains('applicationId "com.sr71.radar.uipreview"')) { throw 'Invalid preview package ID' }
[IO.File]::WriteAllText("$preview\app\build.gradle",$gradle,[Text.UTF8Encoding]::new($false))
@'
<manifest xmlns:android="http://schemas.android.com/apk/res/android" xmlns:tools="http://schemas.android.com/tools">
    <uses-permission tools:node="removeAll"/>
    <application android:allowBackup="false" android:label="SR71 两级雷达模拟" android:theme="@style/Theme.AppCompat.NoActionBar">
        <activity android:name="com.sr71.radar.MainActivity" android:exported="true" android:screenOrientation="landscape">
            <intent-filter>
                <action android:name="android.intent.action.MAIN"/>
                <category android:name="android.intent.category.LAUNCHER"/>
            </intent-filter>
        </activity>
    </application>
</manifest>
'@|Set-Content "$main\AndroidManifest.xml" -Encoding utf8NoBOM

$hud="$preview\$src\ui\RadarHudView.kt"
[IO.File]::WriteAllText($hud, [IO.File]::ReadAllText($hud).Replace('canvas.drawText(if (connected) "LIVE" else "OFFLINE"', 'canvas.drawText("DEMO"'))
Write-Output "Preview project created at $preview"
