#requires -Version 7.0
[CmdletBinding()]
param(
 [Parameter(Mandatory)][string]$Project,
 [Parameter(Mandatory)][string]$Mobile,
 [Parameter(Mandatory)][string]$AndroidJars,
 [Parameter(Mandatory)][string]$Work
)
$ErrorActionPreference='Stop'
if(Test-Path $Work){throw "Use a new disposable test directory"}
$harness=$ExecutionContext.SessionState.Path.GetUnresolvedProviderPathFromPSPath($Work)
$bmJ=(Resolve-Path "$Project/app/build/tmp/kotlin-classes/debug").Path
$mmJ=(Resolve-Path "$Mobile/app/build/tmp/kotlin-classes/debug").Path
$android=(Resolve-Path $AndroidJars).Path.Replace('\','/')
$std=(Get-ChildItem "$env:GRADLE_HOME/lib" -Filter 'kotlin-stdlib-*.jar' |Where-Object Name -match '^kotlin-stdlib-[0-9]').FullName
$jdk="$env:JAVA_HOME/bin"
$tools="$env:ANDROID_HOME/platforms/android-34/android.jar"
$wire="app/src/main/java/com/sr71/diagnostics/SourceWire.kt"
if((Get-FileHash "$Project/$wire").Hash -ne (Get-FileHash "$Mobile/$wire").Hash){throw 'Wire sources differ'}
New-Item -ItemType Directory -Path "$harness/app/src/test/java","$harness/app/src/main","$harness/loop" |Out-Null
Copy-Item "$Mobile/settings.gradle","$Mobile/build.gradle","$Mobile/gradle.properties" -Destination $harness
Copy-Item "$PSScriptRoot/PreviewPipelineTest.java" "$harness/app/src/test/java"
Set-Content "$harness/app/src/main/AndroidManifest.xml" '<manifest/>' -Encoding utf8NoBOM
& "$jdk/jar.exe" cf "$harness/app/board.jar" -C $bmJ com
if($LASTEXITCODE){throw 'Cannot package board classes'}
& "$jdk/jar.exe" cf "$harness/app/phone.jar" -C $mmJ com/sr71/mobile
if($LASTEXITCODE){throw 'Cannot package phone classes'}
$s=[IO.File]::ReadAllText("$Mobile/app/build.gradle").Replace('com.sr71.mobile','com.sr71.offline')
$s+=@"

android.testOptions.unitTests.includeAndroidResources = true
dependencies {
 testImplementation 'com.google.guava:guava:33.0.0-android'
 testImplementation 'org.robolectric:robolectric:4.12.2'
 testImplementation files('board.jar','phone.jar')
}
tasks.withType(Test).configureEach {
 systemProperty 'robolectric.dependency.dir', '$android'
 systemProperty 'robolectric.offline','true'
 maxHeapSize='1600m'
}
"@
[IO.File]::WriteAllText("$harness/app/build.gradle",$s)
& "$Mobile/gradlew.bat" -p $harness --offline --console=plain :app:testDebugUnitTest
if($LASTEXITCODE){throw 'Offline Bitmap preview failed'}
$cp="$bmJ;$mmJ;$std;$tools"
& "$jdk/javac.exe" -encoding UTF-8 -d "$harness/loop" -cp $cp "$PSScriptRoot/PhoneLoopback.java"
if($LASTEXITCODE){throw 'Cannot build loopback'}
foreach($order in "$bmJ;$mmJ","$mmJ;$bmJ"){
    & "$jdk/java.exe" "-Djava.awt.headless=true" -cp "$harness/loop;$order;$std;$tools" PhoneLoopback
    if($LASTEXITCODE){throw 'Connection test failed'}
}
