#requires -Version 7.0
[CmdletBinding()]
param([Parameter(Mandatory)][string]$Project,[Parameter(Mandatory)][string]$ReportDirectory,
      [Parameter(Mandatory)][string]$Library)
$ErrorActionPreference='Stop'
$summary=Get-Content -LiteralPath "$ReportDirectory\result.json" -Raw -Encoding utf8 | ConvertFrom-Json
$classes="$Project\app\build\tmp\kotlin-classes\debug"
$apk="$Project\app\build\outputs\apk\debug\app-debug.apk"
$stamp="$PSScriptRoot\..\RadarRegression\Get-ClassHash.ps1"
if($summary.status -cne 'PASS' -or $summary.version -ne '1.5.10' -or (& $stamp $classes) -ne $summary.compiled -or
   (Get-FileHash -LiteralPath "$Library\manifest.json").Hash -ne $summary.manifest -or
   (Get-FileHash -LiteralPath $apk).Hash -ne [IO.File]::ReadAllText("$ReportDirectory\apk.sha256").Trim()){
    throw 'Replay, class files, manifest, or APK do not match'
}
$index=Get-Content -Raw -Encoding utf8 -LiteralPath "$Library\manifest.json"|ConvertFrom-Json
$stdlib=@(Get-ChildItem "$env:GRADLE_HOME\lib" -File | Where-Object Name -match '^kotlin-stdlib-[0-9].*\.jar$')
if($stdlib.Count -ne 1){throw 'Kotlin classpath missing'}
$cp="$classes;$($stdlib[0].FullName)"
$bin="$ReportDirectory\bin"
& "$env:JAVA_HOME\bin\javac.exe" -encoding UTF-8 -cp $cp -d $bin "$PSScriptRoot\ReplayWarnings.java"
if($LASTEXITCODE){throw 'Alarm replay compilation failed'}
$counts=foreach($case in $index.cases){
    $key=$case.key
    if($key -notmatch '^[a-z][a-z0-9-]*$'){throw 'Unknown case'}
    $expected=@($summary.cases | Where-Object case -eq $key)
    $log=Join-Path $Library $case.raw.file
    if($expected.Count -ne 1 -or (Get-FileHash -LiteralPath $log).Hash -ne $expected[0].input){throw "Mismatched input $key"}
    $row=& "$env:JAVA_HOME\bin\java.exe" -cp "$bin;$cp" ReplayWarnings "$log" $case.sensor "$ReportDirectory\$key-alarms.csv"
    if($LASTEXITCODE -or $row -notmatch '^\d+(,\d+){5}$'){throw "Alarm replay failed $key"}
    $n=$row.Split(',')
    if([int]$n[0] -ne $expected[0].metrics.cycles -or [int]$n[1] -ne $expected[0].metrics.targets){throw "Incomplete $key"}
    "| $($case.title) | $($n -join ' | ') | PASS |"
}
if($counts.Count -lt 4 -or $counts.Count -ne $summary.cases.Count){throw 'Incomplete coverage'}
$lines=@('# 1.5.10 疑似人报警逐周期回放 PASS','',
    '使用 3 米制动距离和 5 米警告距离。逐目标检查距离、原有物体筛选、混合目标等级和仅检测人时的报警及运行允许请求。空周期不补画目标。5 秒按末次范围内命中的测量时间计算。','',
    '| 场景 | 完整周期 | 目标样本 | 范围内疑似人样本 | 其中制动距离内 | 仅人延时周期 | 报警期间另有物体制动的周期 | 结果 |',
    '|---|---:|---:|---:|---:|---:|---:|---|') + $counts + @('',
    '每行统计目标样本或周期，不代表独立人数或语音次数。每段从空状态开始。有重叠的历史片段仍分别测试。真实分类准确率、外置语音时长、PLC 端子和车辆响应未作验证。',
    "候选类 SHA-256 $($summary.compiled)","APK SHA-256 $((Get-FileHash -LiteralPath $apk).Hash)")
$lines|Set-Content -LiteralPath "$ReportDirectory\报警回放.md" -Encoding utf8
$counts
