#requires -Version 7.0
[CmdletBinding()]
param(
    [Parameter(Mandatory)][string]$Project,
    [string]$Library=$env:SR71_REPLAY_ROOT,
    [string]$Jdk=$env:JAVA_HOME,
    [string]$KotlinStdlib
)
$ErrorActionPreference='Stop'
. "$PSScriptRoot\Compare-FieldSamples.ps1"
if(!$Library){ $Library="$PSScriptRoot\..\..\..\数据\雷达识别回归库" }
if(!(Test-Path -LiteralPath "$Library\manifest.json" -PathType Leaf)){throw '缺少本地现场数据清单。请指定完整的私有回归库，不能跳过。'}
$Library=(Resolve-Path -LiteralPath $Library).Path
$Project=(Resolve-Path -LiteralPath $Project).Path
$classes="$Project\app\build\tmp\kotlin-classes\debug"
$reader="$PSScriptRoot\..\RadarTrack158\ReplayFusion.java"
$cfg=[IO.File]::ReadAllText("$Project\app\build.gradle")
if($cfg -notmatch 'versionName\s+"([a-zA-Z0-9._-]+)"'){throw 'Unknown candidate version'}
$version=$Matches[1]
$run=Join-Path $Library ("验收记录\"+(Get-Date -Format 'yyyyMMdd-HHmmss-fff')+"-v$version-"+[guid]::NewGuid().ToString('N').Substring(0,6))
$null=New-Item -ItemType Directory -Path $run
$bin=Join-Path $run 'bin'
$null=New-Item -ItemType Directory -Path $bin
$results=[Collections.Generic.List[object]]::new()
$report=Join-Path $run '验收报告.md'
$oldEncoding=[Console]::OutputEncoding
$encoding=[Text.UTF8Encoding]::new($false)
$stampFile="$PSScriptRoot\Get-ClassHash.ps1"
function Resolve-Evidence($entry) {
    $f=[IO.Path]::GetFullPath((Join-Path $Library $entry.file))
    if(!$f.StartsWith($Library+[IO.Path]::DirectorySeparatorChar,[StringComparison]::OrdinalIgnoreCase) -or
       !(Test-Path -LiteralPath $f -PathType Leaf) -or (Get-FileHash -LiteralPath $f).Hash -ne $entry.sha256){
        throw "归档文件缺失或校验失败 $($entry.file)"
    }
    $f
}
try{
    [Console]::OutputEncoding=$encoding
    $hash=(Get-FileHash -LiteralPath "$Library\manifest.json").Hash
    if($hash -ne [IO.File]::ReadAllText("$Library\manifest.sha256").Trim()){throw '清单校验失败'}
    $index=Get-Content -Raw -Encoding utf8 -LiteralPath "$Library\manifest.json"|ConvertFrom-Json
    $roles=@($index.cases.key)
    if($index.schema -ne 1 -or $roles.Count -ne @($roles|Sort-Object -Unique).Count -or
       @('walk','object','quiet-a','quiet-b'|Where-Object {$_ -notin $roles}).Count){throw '采集场景缺失或重复'}
    if(@($index.cases.raw.sha256 |Sort-Object -Unique).Count -ne $roles.Count){throw '重复输入文件'}
    foreach($ref in $index.references){$null=Resolve-Evidence $ref}
    if(!$Jdk){throw '请指定 JDK 17 目录'}
    if(!$KotlinStdlib){
        $jars=@(Get-ChildItem -LiteralPath "$env:GRADLE_HOME\lib" -File |Where-Object Name -match '^kotlin-stdlib-[0-9].*\.jar$')
        if($jars.Count -ne 1){throw 'Specify -KotlinStdlib'}
        $KotlinStdlib=$jars[0].FullName
    }
    $stamp=& $stampFile $classes
    $readerHash=(Get-FileHash -LiteralPath $reader).Hash
    $cp="$classes;$KotlinStdlib"
    & "$Jdk\bin\javac.exe" -encoding UTF-8 -cp $cp -d $bin $reader
    if($LASTEXITCODE){throw '回放程序编译失败'}
    foreach($case in $index.cases){
        $key=$case.key
        if($key -notmatch '^[a-z][a-z0-9-]*$' -or $case.sensor -ne 4){throw 'Unsupported case'}
        $log=Resolve-Evidence $case.raw
        $rows=@(Import-Csv -Encoding utf8 -LiteralPath (Resolve-Evidence $case.expected))
        if(!$rows.Count -or $rows.Count -ne $case.rows){throw "无效基准 $key"}
        $labels=@()
        if($case.labels){
            $labels=@(Import-Csv -Encoding utf8 -LiteralPath (Resolve-Evidence $case.labels))
            if(!$labels.Count -or $labels.Count -ne $case.labelCount){throw "标注不完整 $key"}
        }
        if($key -eq 'object' -and !$labels.Count){throw '固定物现场标注缺失'}
        if($key -eq 'walk' -and !($rows.display -like '疑似人*')){throw '单人对照缺少历史人员轨迹'}
        $output="$run\$key.csv"
        & "$Jdk\bin\java.exe" '-Dfile.encoding=UTF-8' -cp "$bin;$cp" ReplayFusion $log $case.sensor 2> "$run\$key.txt" | Set-Content -LiteralPath $output -Encoding utf8NoBOM
        if($LASTEXITCODE -or !(Test-Path -LiteralPath $output)){throw "回放失败 $key"}
        $actual=@(Import-Csv -Encoding utf8 -LiteralPath $output)
        if(!$actual.Count -or ($actual[0].PSObject.Properties.Name -join ',') -ne 'ms,cycle,id,x,y,vx,vy,dyn,original,display,rcs'){throw "回放输出无效 $key"}
        $r=Compare-FieldSamples -Role $key -Expected $rows -Actual $actual -Labels $labels
        if($r.diff.Count){$r.diff|Export-Csv -LiteralPath "$run\$key-差异.csv" -Encoding utf8BOM}
        $results.Add([pscustomobject]@{case=$key;name=$case.title;input=$case.raw.sha256;baseline=$case.expected.sha256;output=(Get-FileHash -LiteralPath $output).Hash;metrics=($r|Select-Object -ExcludeProperty diff)})
        Write-Host "$($case.title)  $($r.status)  目标 $($r.targets)  差异 $($r.diff.Count)"
    }
    if($stamp -ne (& $stampFile $classes)){throw '测试中候选程序发生变化'}
    $status=if($results.metrics.status -contains 'FAIL'){'FAIL'}elseif($results.metrics.status -contains 'REVIEW'){'REVIEW'}else{'PASS'}
    $summary=[pscustomobject]@{status=$status;version=$version;baseline=$index.baseline;manifest=$hash;compiled=$stamp;reader=$readerHash;time=(Get-Date -Format o);cases=$results}
    $lines=@(
        "# 安卓板 $version · 现场回放 $status"
        ''
        "基准 $($index.baseline)，测试时间 $($summary.time)。按右雷达完整周期逐点比较，另含空周期核对。"
        ''
        '| 场景 | 完整周期 | 目标样本 | 基准判人 | 本次判人 | 现场标注数 | 硬性差异 | 待复核 | 结果 |'
        '|---|---:|---:|---:|---:|---:|---:|---:|---|'
        foreach($result in $results){
            $r=$result.metrics
            "| $($result.name) | $($r.cycles) | $($r.targets) | $($r.oldPeople) | $($r.people) | $($r.labelled) | $($r.failures) | $($r.review) | $($r.status) |"
        }
        ''
        '硬性差异包括现场物体标注不符、无人对照判人、原判或接收数据变化。其余显示差异必须逐条复核。FAIL 和 REVIEW 均阻止验收。'
        '旧版输出不是现场真值。回放通过不代表识别准确率、实车制动验收或雷达断流问题已解决。'
        ''
        "清单 SHA-256 为 $hash"
        "候选类文件汇总 SHA-256 为 $stamp"
    )
    $lines |Set-Content -Encoding utf8 -LiteralPath $report
    $summary |ConvertTo-Json -Depth 8 | Set-Content -Encoding utf8 -LiteralPath "$run\result.json"
} catch {
    @("# 安卓板 $version · ERROR",'',"检查未完成，禁止作为通过记录。$($_.Exception.Message)") |Set-Content -LiteralPath $report -Encoding utf8
    throw
} finally {
    [Console]::OutputEncoding=$oldEncoding
    Write-Host "验收报告 $report"
}
if($status -ne 'PASS'){throw "现场回放未通过 $status"}
[pscustomobject]@{Status=$status;Report=$report;Compiled=$stamp;Version=$version}
