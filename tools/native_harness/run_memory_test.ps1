# Builds memory_test.cpp for Android and runs it on an emulator (or an arm64 device with -Abi arm64).
#   .\tools\native_harness\run_memory_test.ps1 -Serial emulator-5554
param(
    [string]$Serial = "",
    [ValidateSet("x86_64", "arm64")] [string]$Abi = "x86_64"
)
$ErrorActionPreference = "Stop"
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
$ndk = Get-ChildItem "$sdk\ndk" | Sort-Object Name | Select-Object -Last 1
$clang = "$($ndk.FullName)\toolchains\llvm\prebuilt\windows-x86_64\bin\clang++.exe"
$adb = "$sdk\platform-tools\adb.exe"
$cpp = Resolve-Path "$PSScriptRoot\..\..\app\src\main\cpp"
$target = if ($Abi -eq "arm64") { "aarch64-linux-android30" } else { "x86_64-linux-android30" }
$out = "$env:TEMP\gliss_memory_test_$Abi"
$device = if ($Serial) { @("-s", $Serial) } else { @() }

& $clang "--target=$target" -O2 -std=c++17 -static-libstdc++ "-I$cpp" "$PSScriptRoot\memory_test.cpp" "$cpp\dtw_decoder.cpp" -o $out
if ($LASTEXITCODE -ne 0) { throw "build failed" }
& $adb @device push $out /data/local/tmp/gliss_memory_test | Out-Null
if ($LASTEXITCODE -ne 0) { throw "push failed" }
& $adb @device shell "chmod 755 /data/local/tmp/gliss_memory_test && /data/local/tmp/gliss_memory_test"
exit $LASTEXITCODE
