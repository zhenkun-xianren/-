#requires -Version 7.0
$ErrorActionPreference='Stop'
. "$PSScriptRoot\Compare-FieldSamples.ps1"
function New-TestSample([int]$id,[string]$tag){
    [pscustomobject]@{ms='1000';cycle='8';id="$id";x='1.0';y='2.0';vx='0';vy='0';dyn='0';rcs='8';original='固定物';display=$tag}
}
function Assert-Verdict($result,$expected,$case){
    if($result.status -cne $expected){throw "Unexpected $case result $($result.status)"}
    Write-Host "OK $case"
}
$a=New-TestSample 23 '疑似人·停留'
$b=New-TestSample 24 '固定物'
$both=@($a,$b)
$truth=@([pscustomobject]@{采样后毫秒=1000;目标编号=24;雷达编号=4;横向米=1;纵向米=2;现场标注='物体'})
Assert-Verdict (Compare-FieldSamples object $both @($b,$a) $truth) PASS 'order independent'
$swap=@((New-TestSample 23 '固定物'),(New-TestSample 24 '疑似人·重现'))
Assert-Verdict (Compare-FieldSamples object $both $swap $truth) FAIL 'same count wrong ID'
Assert-Verdict (Compare-FieldSamples walk $both $swap) REVIEW 'unlabelled change'
Assert-Verdict (Compare-FieldSamples object $both @($a) $truth) FAIL 'missing labelled point'
Assert-Verdict (Compare-FieldSamples walk $both @($b)) FAIL 'missing walking point'
Assert-Verdict (Compare-FieldSamples quiet-a @($b) @($swap[1])) FAIL 'new quiet alarm'
Assert-Verdict (Compare-FieldSamples walk $both @($a,$b,(New-TestSample 25 '固定物'))) FAIL 'extra target'
$edited=New-TestSample 24 '固定物'
$edited.original='疑似人'
Assert-Verdict (Compare-FieldSamples walk @($b) @($edited)) FAIL 'control classifier'
$edited=New-TestSample 24 '固定物'
$edited.rcs='11'
Assert-Verdict (Compare-FieldSamples walk @($b) @($edited)) FAIL 'changed measurement'
$duplicate=$false
try{$null=Compare-FieldSamples walk $both @($a,$a,$b)}catch{$duplicate=$_.Exception.Message -like 'Duplicate*'}
if(!$duplicate){throw 'Duplicate record was accepted'}
Write-Host 'OK duplicate detection'
