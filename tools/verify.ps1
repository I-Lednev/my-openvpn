# Reproducible checks that do not need a phone:
#   - APK exists, is signed, has minSdk 33 / targetSdk 34 and the right package;
#   - .ovpn parser passes desktop JVM tests;
#   - global split rules are structurally isolated from profile storage.
#
#   .\tools\verify.ps1

param(
    [string]$Sdk = '',
    [string]$Jdk = ''
)

$ErrorActionPreference = 'Stop'
$proj = Split-Path $PSScriptRoot -Parent

if (-not $Sdk) {
    if ($env:ANDROID_SDK_ROOT) { $Sdk = $env:ANDROID_SDK_ROOT }
    elseif ($env:ANDROID_HOME) { $Sdk = $env:ANDROID_HOME }
    else { $Sdk = Join-Path $env:USERPROFILE 'android-tools\sdk' }
}
if (-not $Jdk) {
    if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\javac.exe'))) { $Jdk = $env:JAVA_HOME }
    else { $Jdk = Join-Path $env:USERPROFILE 'android-tools\jdk' }
}

function Fail($msg) {
    Write-Host "FAIL: $msg" -ForegroundColor Red
    exit 1
}

$bt = Join-Path $Sdk 'build-tools\34.0.0'
$apk = Join-Path $proj 'my-open-vpn.apk'
if (-not (Test-Path $apk)) { Fail "APK not found: $apk (run build.ps1 first)" }
if (-not (Test-Path (Join-Path $Jdk 'bin\javac.exe'))) { Fail "JDK not found: $Jdk" }
$env:JAVA_HOME = $Jdk

Write-Host "== 1/5 APK signature ==" -ForegroundColor Cyan
$prev = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
$verify = & (Join-Path $bt 'apksigner.bat') verify --verbose $apk 2>&1
$code = $LASTEXITCODE
$ErrorActionPreference = $prev
$verify | ForEach-Object { Write-Host $_ }
if ($code -ne 0) { Fail "apksigner verify failed" }

Write-Host "== 2/5 manifest ==" -ForegroundColor Cyan
$badging = (& (Join-Path $bt 'aapt2.exe') dump badging $apk 2>&1) -join "`n"
if ($badging -notmatch "package: name='com\.myopenvpn\.app'") { Fail "wrong package" }
if ($badging -notmatch "sdkVersion:'33'") { Fail "minSdk is not 33" }
if ($badging -notmatch "targetSdkVersion:'34'") { Fail "targetSdk is not 34" }
if ($badging -notmatch "application-label:'My OpenVPN'") { Fail "wrong app label" }
if ($badging -notmatch "native-code:.*'arm64-v8a'") { Fail "arm64-v8a native library is not packaged" }
Write-Host "package/minSdk/targetSdk/label/native-code: OK"

Write-Host "== 3/5 native engine in APK ==" -ForegroundColor Cyan
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::OpenRead($apk)
try {
    $lib = $zip.Entries | Where-Object { $_.FullName -eq 'lib/arm64-v8a/libovpn3.so' }
    if (-not $lib) { Fail "lib/arm64-v8a/libovpn3.so missing from APK" }
    if ($lib.Length -lt 1000000) { Fail "libovpn3.so looks too small ($($lib.Length) bytes)" }
    Write-Host "lib/arm64-v8a/libovpn3.so: $([math]::Round($lib.Length / 1MB, 1)) MB"
} finally {
    $zip.Dispose()
}

$ndkReadelf = Join-Path $Sdk 'ndk\30.0.16248370\toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-readelf.exe'
if (Test-Path $ndkReadelf) {
    $tmp = Join-Path $env:TEMP 'myopenvpn-lib-check.so'
    Add-Type -AssemblyName System.IO.Compression.FileSystem
    $z = [System.IO.Compression.ZipFile]::OpenRead($apk)
    try {
        $e = $z.Entries | Where-Object { $_.FullName -eq 'lib/arm64-v8a/libovpn3.so' }
        [System.IO.Compression.ZipFileExtensions]::ExtractToFile($e, $tmp, $true)
    } finally { $z.Dispose() }
    $elf = (& $ndkReadelf -h $tmp 2>&1) -join "`n"
    if (Test-Path -LiteralPath $tmp) { [IO.File]::Delete($tmp) }
    if ($elf -notmatch 'Machine:\s+AArch64') { Fail "libovpn3.so is not AArch64" }
    Write-Host "ELF: AArch64 OK"
}

Write-Host "== 4/5 parser tests ==" -ForegroundColor Cyan
$testOut = Join-Path $env:LOCALAPPDATA 'myopenvpn-parser-test'
if (Test-Path $testOut) { Remove-Item $testOut -Recurse -Force }
New-Item -ItemType Directory -Force $testOut | Out-Null
& (Join-Path $Jdk 'bin\javac.exe') -encoding UTF-8 -d $testOut `
    (Join-Path $proj 'android\java\com\myopenvpn\app\OvpnConfig.java') `
    (Join-Path $proj 'tools\OvpnParserTest.java')
if ($LASTEXITCODE -ne 0) { Fail "parser test compilation failed" }
& (Join-Path $Jdk 'bin\java.exe') -cp $testOut OvpnParserTest
if ($LASTEXITCODE -ne 0) { Fail "parser tests failed" }

Write-Host "== 5/5 global rules isolation ==" -ForegroundColor Cyan
$javaDir = Join-Path $proj 'android\java\com\myopenvpn\app'
$profileSrc = Get-Content (Join-Path $javaDir 'ProfileStore.java') -Raw
$rulesSrc = Get-Content (Join-Path $javaDir 'AppRules.java') -Raw
if ($profileSrc -match 'AppRules|split_rules_global') {
    Fail "ProfileStore references global app rules"
}
if ($rulesSrc -match 'ProfileStore|ovpn_profiles') {
    Fail "AppRules references profile storage"
}
Write-Host "ProfileStore and AppRules use separate storage and do not reference each other: OK"

Write-Host ""
Write-Host "ALL CHECKS PASSED" -ForegroundColor Green

