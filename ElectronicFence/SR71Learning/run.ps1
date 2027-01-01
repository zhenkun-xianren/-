#requires -Version 7.0
# Offline only. This entry point never trains on archive data or replaces an earlier run.
[CmdletBinding()]
param(
    [string]$Workspace = (Split-Path -Parent $PSScriptRoot),
    [string]$Python = (Join-Path ([Environment]::GetFolderPath('Desktop')) 'ElectronicFence\BuildEnv\Python\SR71Learning\Scripts\python.exe'),
    [string]$Review
)
$ErrorActionPreference = 'Stop'
$library = Join-Path $Workspace '数据\雷达识别回归库'
$capture = Join-Path $Workspace '01_安卓软件\构建工程\RadarRegression\Capture'
$verifier = Join-Path $capture 'record.mjs'
foreach($file in @($Python, $verifier, "$library\manifest.json")){
    if(!(Test-Path -LiteralPath $file -PathType Leaf)){throw "找不到 $file"}
}
$run = Join-Path $library ("10_后雷达学习\检查-" + (Get-Date -Format 'yyyyMMdd-HHmmss-fff'))
$null = New-Item -ItemType Directory -Path $run
function Invoke-OfflinePython {
    param([string[]]$Parameters, [string]$Log)
    & $Python -B -X utf8 @Parameters *> "$run\$Log"
    if($LASTEXITCODE) {
        Get-Content -LiteralPath "$run\$Log" -Tail 25
        throw "离线检查失败 $Log"
    }
}
Push-Location -LiteralPath $PSScriptRoot
try {
    & node --test "$capture\record.test.mjs" *> "$run\archive-test.log"
    if($LASTEXITCODE){throw 'SR71-1 归档工具自测失败'}
    Invoke-OfflinePython @('-m','unittest','-v','test_learning') 'unittest.log'
    Invoke-OfflinePython @('experiment.py','smoke',"$run\合成自检") 'interface.log'
    $params = @('prepare.py',$library,$verifier,"$run\数据检查")
    if($Review) {$params += @('--review',$Review)}
    Invoke-OfflinePython $params 'prepare.log'
    $s = Get-Content "$run\数据检查\index.json" -Raw -Encoding utf8 | ConvertFrom-Json
    $test = Get-Content "$run\合成自检\selftest.json" -Raw -Encoding utf8 | ConvertFrom-Json
    $u = Get-Content "$run\unittest.log" | Select-String '^Ran \d+ tests' | Select-Object -First 1
    $liveCount = ($s.labels.psobject.Properties | ForEach-Object { $_.Value } | Measure-Object -Sum).Sum
    $liveCount = [int]$liveCount
    $lines = @(
        '# 后雷达离线数据检查'
        ''
        "本次检查通过。现场训练状态为 **$($s.status)**。本流程不读取设备，不使用现场记录拟合模型。"
        ''
        '| 项目 | 数量 |'
        '|---|---:|'
        "| 已校验的 SR71-1 档案 | $($s.archives) |"
        "| 去重原始日志 | $($s.raw_files) |"
        "| 去重后雷达日志 | $($s.counts.rear_files) |"
        "| 后雷达列表头 | $($s.counts.rear_cycles) |"
        "| 后雷达完整空周期 | $($s.counts.rear_empty) |"
        "| 后雷达不完整或重复周期 | $($s.counts.rear_invalid) |"
        "| 后雷达目标报文 | $($s.counts.rear_points) |"
        "| 不重叠的 50 帧窗口 | $($s.counts.windows) |"
        "| 复核通过的训练和独立验证窗口合计 | $liveCount |"
        ''
        '每个窗口只包含一条连续轨迹。窗口数不代表人数或独立实验次数。完整空周期仅表示该次未上报目标。'
        ''
        "缺少的组别为 $(if($s.missing.Count){$s.missing -join '、'}else{'无'})。已审核但无法匹配窗口的记录数为 $($s.unmatched.Count)。"
        ''
        '## 已验证的范围'
        ''
        "归档工具和离线程序自测完成。$u"
        "用合成数值测试 LightGBM 和 TCN。TCN 共 $($test.parameters) 个参数，在内存中导出 ONNX。电脑端 ONNX Runtime $($test.ort_version) 与 PyTorch 最大绝对分差为 $($test.max_abs_error)。"
        '分差仅反映同一网络的运行结果是否一致。未评估人员识别率，未测试安卓板推理、通知或制动。没有保存训练权重。'
        ''
        '[采集清单](数据检查/档案清单.csv)　[轨迹复核](数据检查/后雷达轨迹复核.csv)　[窗口特征](数据检查/窗口特征.csv)　[人员未绑定回波](数据检查/人员未绑定回波.csv)'
    )
    $lines | Set-Content "$run\离线检查.md" -Encoding utf8NoBOM
    Write-Host "$run\离线检查.md"
    Get-Content "$run\prepare.log" -Tail 1
} finally {
    Pop-Location
}
