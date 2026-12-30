# 下载 nodejs-mobile 预编译 libnode.so 和头文件（M8.0.2）。
# 用法：powershell -ExecutionPolicy Bypass -File scripts\fetch-nodejs-mobile.ps1
# 可选参数：-Version 18.20.4  -SdkRoot D:\Android\sdk  -Abis arm64-v8a,x86_64
param(
    [string]$Version = "18.20.4",
    [string]$SdkRoot = $(if ($env:ANDROID_HOME) { $env:ANDROID_HOME } else { "D:\Android\sdk" }),
    [string[]]$Abis = @("arm64-v8a", "x86_64")
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.Encoding]::UTF8
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12

$projectRoot = Split-Path -Parent $PSScriptRoot
$zipUrl = "https://github.com/nodejs-mobile/nodejs-mobile/releases/download/v$Version/nodejs-mobile-v$Version-android.zip"
$zipPath = Join-Path $env:TEMP "nodejs-mobile-v$Version-android.zip"
$headersDir = Join-Path (Split-Path -Parent $SdkRoot) "nodejs-mobile-headers"

Write-Host "nodejs-mobile v$Version"
Write-Host "  SDK:    $SdkRoot"
Write-Host "  头文件: $headersDir"
Write-Host "  项目:   $projectRoot"

if (-not (Test-Path $zipPath)) {
    Write-Host "下载 $zipUrl"
    & curl.exe -L -o $zipPath $zipUrl --retry 3 --retry-delay 3 -sS --max-time 900
    if ($LASTEXITCODE -ne 0) { throw "下载失败（exit $LASTEXITCODE）" }
}
$hash = (Get-FileHash $zipPath -Algorithm SHA256).Hash
Write-Host "ZIP SHA256: $hash"

Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [IO.Compression.ZipFile]::OpenRead($zipPath)
try {
    foreach ($abi in $Abis) {
        $entry = $zip.GetEntry("bin/$abi/libnode.so")
        if (-not $entry) { throw "ZIP 中没有 bin/$abi/libnode.so" }
        $dst = Join-Path $projectRoot "app\src\main\jniLibs\$abi"
        New-Item -ItemType Directory -Force -Path $dst | Out-Null
        $out = Join-Path $dst "libnode.so"
        [IO.Compression.ZipFileExtensions]::ExtractToFile($entry, $out, $true)
        $soHash = (Get-FileHash $out -Algorithm SHA256).Hash
        Write-Host ("  {0}/libnode.so  {1:N1} MB  SHA256={2}" -f $abi, ($entry.Length / 1MB), $soHash.Substring(0, 16))
    }
    $count = 0
    foreach ($e in $zip.Entries) {
        if ($e.FullName -match '^include/node/.+\.h$' -and $e.Length -gt 0) {
            $rel = $e.FullName.Substring("include/".Length) -replace '/', '\'
            $dst = Join-Path $headersDir $rel
            New-Item -ItemType Directory -Force -Path (Split-Path $dst) | Out-Null
            [IO.Compression.ZipFileExtensions]::ExtractToFile($e, $dst, $true)
            $count++
        }
    }
    Write-Host "  头文件 $count 个 -> $headersDir\node"
} finally {
    $zip.Dispose()
}

Write-Host "完成。若 ANDROID_HOME 不在 $SdkRoot，构建时设 MUSE_NODE_HEADERS=$headersDir\node"
