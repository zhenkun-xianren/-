#requires -Version 7.0
[CmdletBinding()]
param([Parameter(Mandatory)][string]$Project,[Parameter(Mandatory)][string]$Library)
$ErrorActionPreference='Stop'
$classes="$Project/app/build/tmp/kotlin-classes/debug"
$sha=(Get-FileHash "$Project/app/build/outputs/apk/debug/app-debug.apk").Hash
$compiled=& "$PSScriptRoot/../RadarRegression/Get-ClassHash.ps1" $classes
$manifest=(Get-FileHash "$Library/manifest.json").Hash
$known=Get-ChildItem "$Library/验收记录" -Directory -Filter '*-v1.5.13-*' |Sort-Object Name -Descending
$folder=$null
foreach($f in $known) {
    if(!(Test-Path "$f/apk.sha256") -or [IO.File]::ReadAllText("$f/apk.sha256").Trim() -ne $sha){continue}
    $summary=Get-Content "$f/result.json" -Encoding utf8 -Raw|ConvertFrom-Json
    if($summary.compiled -eq $compiled -and $summary.manifest -eq $manifest -and
        $summary.status -ceq 'PASS' -and $summary.version -eq '1.5.13'){
        $folder=$f.FullName
        break
    }
}
if(!$folder){throw 'No matching verified build'}
$bin="$folder/bin"
$std=@(Get-ChildItem "$env:GRADLE_HOME/lib" -File |Where-Object Name -match '^kotlin-stdlib-[0-9].*\.jar$')
if($std.Count -ne 1){throw 'Expected one Kotlin stdlib'}
$cp="$bin;$classes;$($std[0].FullName)"
# Keep the old independent 5 s test intact and compile a private 3 s variant.
$source=[IO.File]::ReadAllText("$PSScriptRoot/../RadarAlert1510/ReplayWarnings.java")
if([regex]::Matches($source,'time-last<5000').Count -ne 1){throw 'Unexpected warning test'}
[IO.File]::WriteAllText("$bin/ReplayWarnings.java",$source.Replace('time-last<5000','time-last<3000'),[Text.UTF8Encoding]::new($false))
& "$env:JAVA_HOME/bin/javac.exe" -encoding UTF-8 -cp $cp -d $bin "$bin/ReplayWarnings.java" "$PSScriptRoot/ReplayMotion.java"
if($LASTEXITCODE){throw 'Replay harness failed to build'}
$index=Get-Content "$Library/manifest.json" -Raw -Encoding utf8|ConvertFrom-Json
$lines=foreach($case in $index.cases) {
    $key=$case.key
    if($key -notmatch '^[a-z][a-z0-9-]*$'){throw 'Invalid key'}
    $log=Join-Path $Library $case.raw.file
    $entry=@($summary.cases|Where-Object case -eq $key)
    if($entry.Count -ne 1 -or (Get-FileHash -LiteralPath $log).Hash -ne $entry[0].input){throw 'Changed input'}
    $check=& "$env:JAVA_HOME/bin/java.exe" -cp $cp ReplayWarnings $log $case.sensor "$folder/$key-alarms.csv"
    if($LASTEXITCODE -or $check -notmatch '^\d+(,\d+){5}$'){throw "Warning test failed $key"}
    $a=$check.Split(',')
    if([int]$a[0] -ne $entry[0].metrics.cycles -or [int]$a[1] -ne $entry[0].metrics.targets){throw 'Incomplete cycles'}
    $state=& "$env:JAVA_HOME/bin/java.exe" -cp $cp ReplayMotion $log "$folder/$key-motion.csv"
    if($LASTEXITCODE -or $state -notmatch '^\d+(,\d+){3}$'){throw "Motion replay failed $key"}
    $b=$state.Split(',')
    if([int]$b[3] -ne 0){throw "Review required for movement estimate in parked reference $key"}
    "| $($case.title) | $($a[0]) | $($a[1]) | $($a[4]) | $($b[0]) | $($b[1]) | $($b[2]) | $($b[3]) |"
}
if($lines.Count -ne $summary.cases.Count -or $lines.Count -lt 4){throw 'Missing samples'}
$note=@('# 1.5.13 人警和运动补偿复核 PASS','',
    '按每路最后一次范围内人警命中计 3000 毫秒。逐周期对照警告距离 5 米、制动距离 3 米时的人警、混合等级、物体筛选与请求位。运动补偿按全部可用方向的时间顺序回放，比较页按 100 毫秒采样，以三个不同起点检查重复显示和错帧。统计有重叠。','',
    '| 场景 | 指定通道周期 | 目标 | 延时警告周期 | 各路完整周期 | 对比页快照 | 至少三路在线快照 | 补偿启用 |',
    '|---|---:|---:|---:|---:|---:|---:|---:|')+$lines+@('',
    '正式库用于检查已有分类、人警计时和补偿误启动。缺少足够背景点时无法估计自车运动。未验证实车行驶、硬件执行或人员识别准确率。','',
    "编译类 SHA-256 $compiled","APK SHA-256 $sha")
$note|Set-Content "$folder/人警和运动补偿.md" -Encoding utf8NoBOM
$lines
Write-Host "Motion and alarm replay PASS $folder"
