#requires -Version 7.0
[CmdletBinding()]
param(
 [Parameter(Mandatory)][string]$Project,
 [Parameter(Mandatory)][string]$Library,
 [Parameter(Mandatory)][string]$PreviousProject,
    [Parameter(Mandatory)][ValidateSet('conflict','residual')][string]$Mode,
 [string]$Python='python'
)
$ErrorActionPreference='Stop'
$checks="$PSScriptRoot/../RadarRegression"
function Get-ReplayBuild([string]$Source,[string]$Version) {
    $classes="$Source/app/build/tmp/kotlin-classes/debug"
    $apk="$Source/app/build/outputs/apk/debug/app-debug.apk"
    $hash=(Get-FileHash -LiteralPath $apk).Hash
    $stamp=& "$checks/Get-ClassHash.ps1" $classes
    $manifest=(Get-FileHash -LiteralPath "$Library/manifest.json").Hash
    foreach($d in (Get-ChildItem "$Library/验收记录" -Directory -Filter "*-v$Version-*"|Sort-Object Name -Descending)){
        if(!(Test-Path "$d/apk.sha256") -or [IO.File]::ReadAllText("$d/apk.sha256").Trim() -ne $hash){continue}
        $report=Get-Content "$d/result.json" -Encoding utf8 -Raw|ConvertFrom-Json
        if($report.compiled -eq $stamp -and $report.status -ceq 'PASS' -and $report.version -eq $Version -and $report.manifest -eq $manifest) {
            return [pscustomobject]@{dir=$d.FullName;sha=$hash;compiled=$stamp;classes=$classes}
        }
    }
    throw "No matching verified $Version build"
}
$base=Get-ReplayBuild $PreviousProject '1.5.15'
$field=& "$checks/Test-FieldReplay.ps1" -Project $Project -Library $Library
if($field.Status -cne 'PASS' -or $field.Version -cne "1.5.16-study-$Mode"){throw 'Study/field manifest mismatch'}
$candidate=[pscustomobject]@{dir=([IO.Path]::GetDirectoryName($field.Report));compiled=$field.Compiled;classes="$Project/app/build/tmp/kotlin-classes/debug"}
$run=Join-Path $candidate.dir ('四路全量回放-'+[guid]::NewGuid().ToString('N').Substring(0,8))
New-Item -ItemType Directory -Path "$run/bin","$run/old","$run/new" |Out-Null
Write-Host "Full replay $run"
$files=@(Get-ChildItem -LiteralPath "$Library/07_规范化记录" -Recurse -File -Filter '01_采集单.json')
$records=foreach($f in $files) {
    & node "$checks/Capture/record.mjs" verify "$($f.Directory.FullName)"|Out-Null
    if($LASTEXITCODE){throw "Invalid archive $f"}
    $card=Get-Content -LiteralPath $f.FullName -Encoding utf8 -Raw|ConvertFrom-Json
    $log=Join-Path $f.Directory.FullName '02_原始.log'
    [pscustomobject]@{hash=(Get-FileHash -LiteralPath $log).Hash;name=$f.Directory.Name;moving=$card.叉车状态;path=$log}
}
if(!$records){throw 'No local field recordings'}
foreach($file in (Get-ChildItem "$Library/08_现场采集中" -File -Filter '*.log' -Recurse)){
    if((Get-FileHash -LiteralPath $file.FullName).Hash -notin $records.hash){throw "Unindexed recording $file"}
}
foreach($case in (Get-Content "$Library/manifest.json" -Raw -Encoding utf8|ConvertFrom-Json).cases){
    if($case.raw.sha256 -notin $records.hash){throw "Missing reference $($case.key)"}
}
$records|Export-Csv "$run/archive.csv" -Encoding utf8NoBOM
$index=@($records|Group-Object hash|ForEach-Object {$_.Group[0].path})
$index|Set-Content "$run/logs.txt" -Encoding utf8NoBOM
$std=@(Get-ChildItem "$env:GRADLE_HOME/lib" -File |Where-Object Name -match '^kotlin-stdlib-[0-9].*\.jar$')
if($std.Count -ne 1){throw 'Expected one Kotlin stdlib'}
& "$env:JAVA_HOME/bin/javac.exe" -encoding UTF-8 -cp "$($candidate.classes);$($std[0].FullName)" -d "$run/bin" "$PSScriptRoot/../RadarDrive1514/ReplayDrive.java"
if($LASTEXITCODE){throw 'Cannot build synchronized replay'}
foreach($side in 'old','new'){
    $build=if($side -eq 'new'){$candidate}else{$base}
    & "$env:JAVA_HOME/bin/java.exe" '-Dstudy.trace=true' -cp "$run/bin;$($build.classes);$($std[0].FullName)" ReplayDrive "$run/logs.txt" "$run/$side" new > "$run/$side.log"
    if($LASTEXITCODE){throw "Cannot replay $side"}
    if((& "$checks/Get-ClassHash.ps1" $build.classes) -ne $build.compiled){throw 'Build changed while replaying'}
}
& $Python -X utf8 "$PSScriptRoot/../RadarDrive1514/Compare-Drive.py" $run
if($LASTEXITCODE){throw 'Check field differences before release'}
& $Python -X utf8 "$PSScriptRoot/Audit-Study.py" $run $Mode
if($LASTEXITCODE){throw 'Unexplained decision or warning timing'}
@{previous=$base;candidate=$candidate;documents=$records.Count;logs=$index.Count;mode=$Mode;status='REVIEW';scope='offline only, unlabelled motion, no release'} |
    ConvertTo-Json -Depth 4|Set-Content "$run/checks.json" -Encoding utf8NoBOM
Write-Host "Offline checks completed. Unlabelled movement. No application built."
Write-Host $run
