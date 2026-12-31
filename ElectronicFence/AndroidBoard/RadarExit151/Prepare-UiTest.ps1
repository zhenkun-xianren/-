[CmdletBinding()]
param([Parameter(Mandatory=$true)][string]$Project,
      [Parameter(Mandatory=$true)][string]$Scratch)
$ErrorActionPreference='Stop'
if(Test-Path -LiteralPath $Scratch){throw 'Use a new isolated scratch path for the UI test.'}
$utf8=[Text.UTF8Encoding]::new($false)
New-Item -ItemType Directory -Path "$Scratch\app" |Out-Null
foreach($file in 'build.gradle','gradle.properties','settings.gradle'){
    Copy-Item -LiteralPath "$Project\$file" -Destination $Scratch
}
Copy-Item -LiteralPath "$Project\app\src" -Destination "$Scratch\app" -Recurse
Copy-Item -LiteralPath "$Project\app\build.gradle" -Destination "$Scratch\app"
$src="$Scratch\app\src\main\java\com\sr71\radar"
$text=[IO.File]::ReadAllText("$src\MainActivity.kt")
$begin=$text.IndexOf('        super.onCreate(savedInstanceState)')
$end=$text.IndexOf('    override fun onDestroy()')
if($begin -lt 0 -or $end -le $begin){throw 'Unexpected lifecycle'}
$mock=@'
        super.onCreate(savedInstanceState)
        buildUi()
        tvClock.text = "12:00:00"
    }

'@
[IO.File]::WriteAllText("$src\MainActivity.kt",$text.Substring(0,$begin)+$mock+[char]10+$text.Substring($end),$utf8)
$socket=[IO.File]::ReadAllText("$src\SocketCan.kt").Replace('System.loadLibrary("sr71_socketcan")','Unit')
[IO.File]::WriteAllText("$src\SocketCan.kt",$socket,$utf8)
$gradle=@'
android.testOptions.unitTests.includeAndroidResources = true
dependencies { testImplementation 'org.robolectric:robolectric:4.12.2' }
tasks.withType(Test).configureEach {
    if (project.hasProperty('androidRuntime')) {
        systemProperty 'robolectric.dependency.dir', project.property('androidRuntime')
    }
    systemProperty 'proofDir', rootProject.file('evidence').absolutePath
    maxHeapSize = '1800m'
}
'@
[IO.File]::AppendAllText("$Scratch\app\build.gradle",[char]10+$gradle+[char]10,$utf8)
Copy-Item -LiteralPath "$PSScriptRoot\ExitUiTest.kt" -Destination "$Scratch\app\src\test\java\com\sr71\radar"
