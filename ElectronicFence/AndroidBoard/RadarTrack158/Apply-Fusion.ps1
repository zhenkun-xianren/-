[CmdletBinding()]
param([Parameter(Mandatory=$true)][string]$Project)
$ErrorActionPreference='Stop'
$src="$Project\app\src\main\java\com\sr71\radar"
$tests="$Project\app\src\test\java\com\sr71\radar"
$utf8=[Text.UTF8Encoding]::new($false)
function Update-Line([string]$File,[string]$From,[string]$To) {
    $body=[IO.File]::ReadAllText($File).Replace([string][char]13,'')
    if([regex]::Matches($body,[regex]::Escape($From)).Count -ne 1){throw "Expected 1.5.7 source near $From"}
    [IO.File]::WriteAllText($File,$body.Replace($From,$To.Replace([string][char]13,'')),$utf8)
}
Update-Line "$Project\app\build.gradle" 'versionCode 17' 'versionCode 18'
Update-Line "$Project\app\build.gradle" 'versionName "1.5.7"' 'versionName "1.5.8"'
$engine="$src\observer\Engine.kt"
Update-Line $engine 'val returned:Boolean=false) {' 'val returned:Boolean=false,val displayOverride:String?=null) {'
Update-Line $engine '        if (returned && seconds != TRACK_CONTINUOUS)' @'
        if (seconds>0 && displayOverride!=null) return displayOverride
        if (returned && seconds != TRACK_CONTINUOUS)
'@
# Wire tags 3, 4 and 5 all represent people. Only send these for a person.
Update-Line "$src\BoardObservation.kt" '                    label != p.base && trackingClient && p.returned -> 5' @'
                    label == Sr71Analysis.LABEL_CAR -> 2
                    label == Sr71Analysis.LABEL_STATIC -> 0
                    label != p.base && trackingClient && p.returned -> 5
'@
Update-Line "$src\BoardObservation.kt" '                    label == Sr71Analysis.LABEL_PERSON -> 1
                    label == Sr71Analysis.LABEL_CAR -> 2' '                    label == Sr71Analysis.LABEL_PERSON -> 1'
Update-Line "$src\MainActivity.kt" 'radar.labels.keys.filterTo(mutableSetOf()) { radar.labels[it]?.first != currentFrame.labels[it]?.first }' @'
radar.labels.keys.filterTo(mutableSetOf()) {
                radar.labels[it]?.first == Sr71Analysis.LABEL_PERSON &&
                    currentFrame.labels[it]?.first != Sr71Analysis.LABEL_PERSON
            }
'@
Update-Line "$src\MainActivity.kt" 'label == frame.labels[t.objId]?.first || t.objId in moving -> label' 'label != Sr71Analysis.LABEL_PERSON || label == frame.labels[t.objId]?.first || t.objId in moving -> label'
Update-Line "$src\MainActivity.kt" '疑似车 — 快速移动目标' '疑似车 — 高速或多点同步移动'
Update-Line "$src\observer\Monitor.kt" '            alt!=original && hit.returned ->' @'
            alt!=original && alt=="疑似车" -> "多点同向移动，间距和反射稳定，疑似车辆"
            alt!=original && alt=="固定物" -> "回波或轨迹不支持判人，保留物体显示"
            alt!=original && hit.returned ->
'@
foreach($name in 'StopHistory.kt','EchoHistory.kt'){
    Copy-Item -LiteralPath "$PSScriptRoot\$name" -Destination "$src\observer\$name" -Force
}
Copy-Item -LiteralPath "$PSScriptRoot\FusionTest.kt" -Destination $tests
