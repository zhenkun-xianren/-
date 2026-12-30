[CmdletBinding()]
param([Parameter(Mandatory)][string]$Archive)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.IO.Compression.FileSystem
$assets = @{
    'assets/yolov8n_416_rk3568_fp16.rknn' = 'E9E3EF6F9570CC87847BDFE5192A7C5479CACA7E61F1CB929723037A98ACF416'
    'assets/yolov8n_416.onnx' = 'B14A370640205852AED8E7D0762B4A7983497CB1316248B3B87102F41AB6A9BB'
    'assets/yolov8n_pose_416_rk3568_fp16.rknn' = '31206E296B929B9263292113FB32DDFC55C13D81F4E8F197D4FCD7A5B19E1340'
    'assets/yolov8n_pose_416.onnx' = '4D92F537B550A85C8C51DDB4AFC6860D81729D84556FC57482D3C2E468445FB3'
    'jniLibs/arm64-v8a/librknnrt.so' = '7EC1F56DD3F19981283A225A348ECE974664E3678C50D47B254B012E56BD5E21'
}
$root = 'SR71Radar/app/src/main'
$zip = [IO.Compression.ZipFile]::OpenRead((Resolve-Path -LiteralPath $Archive).Path)
try {
    foreach ($path in $assets.Keys) {
        $entry = $zip.GetEntry("$root/$path")
        if (!$entry) { throw "Missing archive entry: $path" }
        $stream = $entry.Open()
        try { $hash = (Get-FileHash -InputStream $stream -Algorithm SHA256).Hash }
        finally { $stream.Dispose() }
        if ($hash -ne $assets[$path]) { throw "Unexpected file content: $path" }
        $out = Join-Path $PSScriptRoot "$root/$path"
        if (Test-Path -LiteralPath $out) {
            if ((Get-FileHash -LiteralPath $out).Hash -ne $hash) {
                throw "Refusing to overwrite different local file: $out"
            }
        } else {
            [IO.Directory]::CreateDirectory([IO.Path]::GetDirectoryName($out)) | Out-Null
            [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $out, $false)
        }
        Write-Output "Verified $path"
    }
} finally {
    $zip.Dispose()
}
