#requires -Version 7.0
[CmdletBinding()]
param([Parameter(Mandatory)][string]$Project,
      [Parameter(Mandatory)][ValidateSet('conflict','residual')][string]$Mode)
$ErrorActionPreference='Stop'
$gradle="$Project/app/build.gradle"
$dir="$Project/app/src/main/java/com/sr71/radar/observer"
$road=Join-Path $dir 'RoadEvidence.kt'
$expected="$PSScriptRoot/../RadarDrive1515/RoadEvidence.kt"
$text=[IO.File]::ReadAllText($gradle)
if(!$text.Contains('versionName "1.5.15"') -or (Get-FileHash $road).Hash -ne (Get-FileHash $expected).Hash -or
    (Test-Path "$Project/app/build")){throw 'Only use a clean temporary 1.5.15 source tree'}
$code=[IO.File]::ReadAllText($road)
$flag=($Mode -eq 'residual').ToString().ToLowerInvariant()
$patches=@(
    @('private val pulse=TravelPulse()', "private val pulse=TravelPulse()~    private val study=RoadStudy($flag)"),
    @('pulse.reset(sid)', "pulse.reset(sid)~        study.reset(sid)"),
    @('            return s', '            return study.process(sid,s,false)'),
    @('return s.copy(hits=hits)', 'return study.process(sid,s.copy(hits=hits),driving)')
)
foreach($pair in $patches) {
    $pattern='(?m)'+[regex]::Escape($pair[0])+'(?=\r?$)'
    $hits=[regex]::Matches($code,$pattern).Count
    if($hits -ne $(if($pair[0] -eq '            return s'){2}else{1})){throw "Source drift $($pair[0])"}
    $code=[regex]::Replace($code,$pattern,$pair[1].Replace('~',[Environment]::NewLine))
}
$text=$text.Replace('versionName "1.5.15"',('versionName "1.5.16-study-'+$Mode+'"'))
$text+=@'

gradle.taskGraph.whenReady { graph ->
    graph.allTasks.findAll { it.project == project }.each { item ->
        if (item.name ==~ /(?i)(package(?!.*Resources).*|install.*|bundle.*Aar|bundle.*Release|assemble(Debug|Release))/) {
            throw new GradleException("Offline study only. Application packaging is disabled.")
        }
    }
}
'@
[IO.File]::WriteAllText($gradle,$text,[Text.UTF8Encoding]::new($false))
[IO.File]::WriteAllText($road,$code,[Text.UTF8Encoding]::new($false))
Copy-Item -LiteralPath "$PSScriptRoot/RoadStudy.kt" -Destination $dir
Copy-Item -LiteralPath "$PSScriptRoot/RoadStudyTest.kt" -Destination "$Project/app/src/test/java/com/sr71/radar"
