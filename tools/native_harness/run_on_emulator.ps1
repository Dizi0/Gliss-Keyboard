# Builds the C++ decoder + harness for x86_64 Android, pushes it with the dictionaries to a running
# emulator (or arm64 device with -Abi arm64) and decodes synthetic swipes of words_fr.txt.
#   .\tools\native_harness\run_on_emulator.ps1                 # FR, AZERTY
#   .\tools\native_harness\run_on_emulator.ps1 -Lang en -Layout qwerty -Words words_en.txt
param(
    [string]$Lang = "fr",
    [string]$Layout = "azerty",
    [string]$Words = "words_fr.txt",
    [ValidateSet("x86_64", "arm64")] [string]$Abi = "x86_64"
)
$ErrorActionPreference = "Stop"
$sdk = "$env:LOCALAPPDATA\Android\Sdk"
$ndk = Get-ChildItem "$sdk\ndk" | Sort-Object Name | Select-Object -Last 1
$clang = "$($ndk.FullName)\toolchains\llvm\prebuilt\windows-x86_64\bin\clang++.exe"
$adb = "$sdk\platform-tools\adb.exe"
$here = $PSScriptRoot
$root = Resolve-Path "$here\..\.."
$cpp = "$root\app\src\main\cpp"
$target = if ($Abi -eq "arm64") { "aarch64-linux-android30" } else { "x86_64-linux-android30" }
$out = "$env:TEMP\gliss_harness_$Abi"

& $clang --target=$target -O3 -std=c++17 -static-libstdc++ -I"$cpp" "$here\harness.cpp" "$cpp\dtw_decoder.cpp" -o $out
if ($LASTEXITCODE -ne 0) { throw "build failed" }

& $adb push $out /data/local/tmp/gliss_harness | Out-Null
& $adb push "$root\app\src\main\assets\lexicon_fr.tsv" "$root\app\src\main\assets\lexicon_en.tsv" /data/local/tmp/ | Out-Null
& $adb shell chmod 755 /data/local/tmp/gliss_harness

$files = ($Lang.Split(",") | ForEach-Object { "/data/local/tmp/lexicon_$_.tsv" }) -join ","
Get-Content "$here\$Words" | & $adb shell "/data/local/tmp/gliss_harness $files $Layout $Lang"
