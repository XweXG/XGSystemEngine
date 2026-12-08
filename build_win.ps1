# XSE Windows 3.1.1 构建脚本（在 Windows 上执行）
# 依赖：CMake 3.20+、MinGW-w64（gcc 13+）或 MSVC、.NET SDK 8
# 用法：powershell -ExecutionPolicy Bypass -File build_win.ps1

$ErrorActionPreference = 'Stop'
$root = Split-Path -Parent $MyInvocation.MyCommand.Path
Set-Location $root

Write-Host '=== 1/3 构建 C++ 核心 (xse_core.dll) ==='
$gen = 'MinGW Makefiles'
if (-not (Get-Command gcc -ErrorAction SilentlyContinue) -and (Get-Command cl -ErrorAction SilentlyContinue)) {
    $gen = 'Visual Studio 17 2022'
}
cmake -S . -B build-win -G $gen -DCMAKE_BUILD_TYPE=Release
if ($LASTEXITCODE -ne 0) { throw 'cmake configure failed' }
cmake --build build-win --config Release -j 8
if ($LASTEXITCODE -ne 0) { throw 'cmake build failed' }

$dll = Get-ChildItem -Path build-win -Filter 'xse_core.dll' -Recurse | Select-Object -First 1
if (-not $dll) { throw 'xse_core.dll not found' }
Copy-Item $dll.FullName (Join-Path $root 'host\windows\XseShell\xse_core.dll') -Force
Write-Host ("    xse_core.dll = " + $dll.Length + " 字节")

Write-Host '=== 2/3 发布 .NET 8 版（Win10/11）==='
dotnet publish host\windows\XseShell -f net8.0-windows -c Release -o dist\win10-11-3.1.1
if ($LASTEXITCODE -ne 0) { throw 'dotnet publish net8 failed' }

Write-Host '=== 3/3 发布 .NET Framework 4.8 版（Win7/8）==='
dotnet publish host\windows\XseShell -f net48 -c Release -o dist\win7-8-3.1.1
if ($LASTEXITCODE -ne 0) { throw 'dotnet publish net48 failed' }

Write-Host '=== 校验和 ==='
$sums = @()
foreach ($d in @('dist\win10-11-3.1.1', 'dist\win7-8-3.1.1')) {
    Get-ChildItem -Path $d -Recurse -File |
        Where-Object { $_.Extension -in @('.exe', '.dll') } |
        ForEach-Object {
            $h = (Get-FileHash $_.FullName -Algorithm SHA256).Hash.ToLower()
            $sums += ($h + '  ' + $_.Name)
        }
}
$sums | Set-Content -Path 'dist\SHA256SUMS-Windows-3.1.1.txt' -Encoding ASCII
Write-Host '完成。产物在 dist\，校验和 dist\SHA256SUMS-Windows-3.1.1.txt'
