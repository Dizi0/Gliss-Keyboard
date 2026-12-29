# Builds memory_test.cpp and dictionary_test.cpp for Android and runs them on an emulator (or an arm64 device with -Abi arm64).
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
$device = if ($Serial) { @("-s", $Serial) } else { @() }

$failed = 0
foreach ($test in "memory_test", "dictionary_test") {
    $out = "$env:TEMP\gliss_${test}_$Abi"
    $remote = "/data/local/tmp/gliss_$test"
    & $clang "--target=$target" -O2 -std=c++17 -static-libstdc++ "-I$cpp" "$PSScriptRoot\$test.cpp" "$cpp\dtw_decoder.cpp" "$cpp\dictionary_cache.cpp" -o $out
    if ($LASTEXITCODE -ne 0) { throw "build failed" }
    & $adb @device push $out $remote | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "push failed" }
    & $adb @device shell "chmod 755 $remote && cd /data/local/tmp && $remote"
    if ($LASTEXITCODE -ne 0) { $failed = 1 }
}
exit $failed
