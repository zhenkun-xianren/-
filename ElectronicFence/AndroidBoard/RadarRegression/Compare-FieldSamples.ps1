#requires -Version 7.0
# Field labels and frozen model predictions have different evidentiary weight.
function Compare-FieldSamples {
    param([string]$Role,[object[]]$Expected,[object[]]$Actual,[object[]]$Labels=@())
    $targetCount=0
    $before=0
    $after=0
    $present=0
    $bad=0
    $review=0
    $diff=[Collections.Generic.List[object]]::new()
    $known=@{}
    foreach($item in $Labels){
        $idx="$($item.采样后毫秒)/$($item.目标编号)"
        if($item.现场标注 -cne '物体' -or $item.雷达编号 -ne '4' -or $known.ContainsKey($idx)){throw 'Invalid or duplicate field label'}
        $known[$idx]=$item
    }
    $keyed=@{}
    foreach($item in $Actual){
        $idx="$($item.ms)/$($item.cycle)/$($item.id)"
        if($keyed.ContainsKey($idx)){throw "Duplicate candidate record $idx"}
        $keyed[$idx]=$item
        if($item.display -like '疑似人*'){$after++}
    }
    $times=@{}
    foreach($row in $Expected){
        $idx="$($row.ms)/$($row.cycle)/$($row.id)"
        $labelKey="$($row.ms)/$($row.id)"
        $isLabel=$known.ContainsKey($labelKey)
        if($isLabel){
            $tag=$known[$labelKey]
            if([double]$tag.横向米 -ne [double]$row.x -or [double]$tag.纵向米 -ne [double]$row.y -or $row.display -cne '固定物'){
                throw "Ground truth and baseline do not align at $idx"
            }
            $known.Remove($labelKey)
        }
        if($row.display -like '疑似人*'){$before++}
        if($row.id -ne '-1'){$targetCount++}
        $times["$($row.ms)/$($row.cycle)"]=$true
        $next=$keyed[$idx]
        $keyed.Remove($idx)
        $why=''
        $state='FAIL'
        if($null -eq $next){$why='缺少目标或完整周期'}
        else {
            if($isLabel){$present++}
            foreach($column in 'x','y','vx','vy','dyn','rcs','original'){
                if($row.$column -cne $next.$column){ $why="原始量或联动原判改变 [$column]";break }
            }
            if(!$why){
                if($isLabel -and $next.display -cne '固定物'){$why='现场确认的物体未保留为固定物'}
                elseif($Role -like 'quiet-*' -and $next.display -like '疑似人*'){$why='无人对照出现疑似人'}
                elseif($row.display -cne $next.display){
                    $state='REVIEW'
                    $why='非人工标注的显示变化，须复核'
                }
            }
        }
        if($why){
            if($state -eq 'FAIL'){$bad++}else{$review++}
            $diff.Add([pscustomobject]@{状态=$state;毫秒=$row.ms;测量序号=$row.cycle;目标=$row.id;基准=$row.display;本次=$(if($next){$next.display}else{'缺失'});原因=$why})
        }
    }
    if($known.Count -ne 0){throw 'Unmatched field labels'}
    foreach($next in $keyed.Values){
        $bad++
        $diff.Add([pscustomobject]@{状态='FAIL';毫秒=$next.ms;测量序号=$next.cycle;目标=$next.id;基准='不存在';本次=$next.display;原因='接收范围变化或新增目标，需专项核查'})
    }
    $status=if($bad){'FAIL'}elseif($review){'REVIEW'}else{'PASS'}
    [pscustomobject]@{status=$status;targets=$targetCount;cycles=$times.Count;oldPeople=$before;people=$after;labelled=$Labels.Count;present=$present;failures=$bad;review=$review;diff=$diff}
}
