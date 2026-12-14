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
Add-Type -AssemblyName System.IO.Compression.FileSystem

Write-Host "== 1/6 APK signature ==" -ForegroundColor Cyan
$prev = $ErrorActionPreference
$ErrorActionPreference = 'Continue'
$verify = & (Join-Path $bt 'apksigner.bat') verify --verbose $apk 2>&1
$code = $LASTEXITCODE
$ErrorActionPreference = $prev
$verify | ForEach-Object { Write-Host $_ }
if ($code -ne 0) { Fail "apksigner verify failed" }

Write-Host "== 2/6 manifest ==" -ForegroundColor Cyan
$badging = (& (Join-Path $bt 'aapt2.exe') dump badging $apk 2>&1) -join "`n"
if ($badging -notmatch "package: name='com\.myopenvpn\.app'") { Fail "wrong package" }
if ($badging -notmatch "sdkVersion:'33'") { Fail "minSdk is not 33" }
if ($badging -notmatch "targetSdkVersion:'34'") { Fail "targetSdk is not 34" }
if ($badging -notmatch "application-label:'My OpenVPN'") { Fail "wrong app label" }
if ($badging -notmatch "native-code:.*'arm64-v8a'") { Fail "arm64-v8a native library is not packaged" }
Write-Host "package/minSdk/targetSdk/label/native-code: OK"

Write-Host "== 3/6 native engines in APK ==" -ForegroundColor Cyan
$nativeLibs = @(
    @{ Path = 'lib/arm64-v8a/libovpn3.so'; Min = 1000000; Name = 'OpenVPN 3' },
    @{ Path = 'lib/arm64-v8a/libwg-go.so'; Min = 1000000; Name = 'AmneziaWG 3.1' }
)
$ndkBin = Join-Path $Sdk 'ndk\30.0.16248370\toolchains\llvm\prebuilt\windows-x86_64\bin'
$ndkReadelf = Join-Path $ndkBin 'llvm-readelf.exe'
$ndkNm = Join-Path $ndkBin 'llvm-nm.exe'
foreach ($spec in $nativeLibs) {
    $zip = [System.IO.Compression.ZipFile]::OpenRead($apk)
    try {
        $lib = $zip.Entries | Where-Object { $_.FullName -eq $spec.Path }
        if (-not $lib) { Fail "$($spec.Path) missing from APK" }
        if ($lib.Length -lt $spec.Min) { Fail "$($spec.Path) looks too small ($($lib.Length) bytes)" }
        Write-Host "$($spec.Path): $([math]::Round($lib.Length / 1MB, 1)) MB ($($spec.Name))"
        if (Test-Path $ndkReadelf) {
            $tmp = Join-Path $env:TEMP ('myopenvpn-' + [IO.Path]::GetFileName($spec.Path))
            [System.IO.Compression.ZipFileExtensions]::ExtractToFile($lib, $tmp, $true)
            try {
                $elf = (& $ndkReadelf -h $tmp 2>&1) -join "`n"
                if ($elf -notmatch 'Machine:\s+AArch64') { Fail "$($spec.Path) is not AArch64" }
                if ($spec.Path -like '*libwg-go.so' -and (Test-Path $ndkNm)) {
                    $sym = (& $ndkNm -D --defined-only $tmp 2>&1) -join "`n"
                    if ($sym -notmatch 'Java_org_amnezia_awg_GoBackend_awgTurnOn') {
                        Fail "libwg-go.so has no awgTurnOn JNI symbol"
                    }
                }
            } finally {
                [IO.File]::Delete($tmp)
            }
        }
    } finally {
        $zip.Dispose()
    }
}
$zip = [System.IO.Compression.ZipFile]::OpenRead($apk)
try {
    $x64 = $zip.Entries | Where-Object { $_.FullName -eq 'lib/x86_64/libwg-go.so' }
    if (-not $x64) { Fail "lib/x86_64/libwg-go.so missing from APK" }
    if ($x64.Length -lt 3000000) { Fail "x86_64 libwg-go.so looks too small" }
    Write-Host "lib/x86_64/libwg-go.so: $([math]::Round($x64.Length / 1MB, 1)) MB (emulator)"
} finally { $zip.Dispose() }
Write-Host "ELF/JNI: OK"

Write-Host "== 4/6 parser tests ==" -ForegroundColor Cyan
$platform = Join-Path $Sdk 'platforms\android-34\android.jar'
$testOut = Join-Path $env:LOCALAPPDATA 'myopenvpn-parser-test'
if (Test-Path $testOut) { Remove-Item $testOut -Recurse -Force }
New-Item -ItemType Directory -Force $testOut | Out-Null
& (Join-Path $Jdk 'bin\javac.exe') -encoding UTF-8 -d $testOut `
    (Join-Path $proj 'android\java\com\myopenvpn\app\OvpnConfig.java') `
    (Join-Path $proj 'tools\OvpnParserTest.java')
if ($LASTEXITCODE -ne 0) { Fail "OpenVPN parser test compilation failed" }
& (Join-Path $Jdk 'bin\java.exe') -cp $testOut OvpnParserTest
if ($LASTEXITCODE -ne 0) { Fail "OpenVPN parser tests failed" }

$awgOut = Join-Path $env:LOCALAPPDATA 'myopenvpn-awg-parser-test'
if (Test-Path $awgOut) { Remove-Item $awgOut -Recurse -Force }
New-Item -ItemType Directory -Force $awgOut | Out-Null
$awgSrc = Join-Path $proj 'android\java'
$awgFiles = @()
$awgFiles += (Get-ChildItem (Join-Path $awgSrc 'org\amnezia\awg\config') -Recurse -Filter *.java | ForEach-Object { $_.FullName })
$awgFiles += (Get-ChildItem (Join-Path $awgSrc 'org\amnezia\awg\crypto') -Recurse -Filter *.java | ForEach-Object { $_.FullName })
$awgFiles += (Get-ChildItem (Join-Path $awgSrc 'androidx\annotation') -Recurse -Filter *.java | ForEach-Object { $_.FullName })
$awgFiles += (Join-Path $awgSrc 'org\amnezia\awg\util\NonNullForAll.java')
$awgFiles += (Join-Path $proj 'tools\Awg31ParserTest.java')
& (Join-Path $Jdk 'bin\javac.exe') -encoding UTF-8 -source 17 -target 17 -nowarn `
    -classpath $platform -d $awgOut $awgFiles
if ($LASTEXITCODE -ne 0) { Fail "AmneziaWG parser test compilation failed" }
& (Join-Path $Jdk 'bin\java.exe') -cp "$awgOut;$platform" Awg31ParserTest
if ($LASTEXITCODE -ne 0) { Fail "AmneziaWG parser tests failed" }

$syncOut = Join-Path $env:LOCALAPPDATA 'myopenvpn-sync-url-test'
if (Test-Path $syncOut) { Remove-Item $syncOut -Recurse -Force }
New-Item -ItemType Directory -Force $syncOut | Out-Null
& (Join-Path $Jdk 'bin\javac.exe') -encoding UTF-8 -source 17 -target 17 -nowarn `
    -classpath $platform -d $syncOut `
    (Join-Path $proj 'android\java\com\myopenvpn\app\SyncClient.java') `
    (Join-Path $proj 'tools\SyncUrlTest.java')
if ($LASTEXITCODE -ne 0) { Fail "sync URL test compilation failed" }
& (Join-Path $Jdk 'bin\java.exe') -cp "$syncOut;$platform" SyncUrlTest
if ($LASTEXITCODE -ne 0) { Fail "sync URL tests failed" }

Write-Host "== 5/6 AWG/sync integration in APK ==" -ForegroundColor Cyan
$tree = (& (Join-Path $bt 'aapt2.exe') dump xmltree --file AndroidManifest.xml $apk 2>&1) -join "`n"
if ($tree -notmatch 'org\.amnezia\.awg\.backend\.GoBackend\$VpnService') {
    Fail "AWG VpnService is not declared in the manifest"
}
if ($tree -notmatch 'AwgKeepAliveService') { Fail "AWG keep-alive service is not declared" }
if ($tree -notmatch 'SyncActivity') { Fail "SyncActivity is not declared in the manifest" }
$dexBytes = $null
$zip = [System.IO.Compression.ZipFile]::OpenRead($apk)
try {
    $dexEntry = $zip.Entries | Where-Object { $_.FullName -eq 'classes.dex' }
    $ms = New-Object IO.MemoryStream
    $dexEntry.Open().CopyTo($ms)
    $dexBytes = $ms.ToArray()
} finally { $zip.Dispose() }
$dexText = [Text.Encoding]::ASCII.GetString($dexBytes)
foreach ($needle in @('org/amnezia/awg/backend/GoBackend', 'com/myopenvpn/app/AwgEngine',
                      'com/myopenvpn/app/AwgKeepAliveService', 'com/myopenvpn/app/SyncActivity',
                      'com/myopenvpn/app/SyncClient', 'com/myopenvpn/app/SyncStore')) {
    if ($dexText -notmatch [regex]::Escape($needle)) { Fail "classes.dex lacks $needle" }
}
$dexBytes = $null
$dexText = $null
Write-Host "AWG/sync service/classes: OK"

Write-Host "== 6/6 global rules isolation ==" -ForegroundColor Cyan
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

