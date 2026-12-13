# Build a signed APK without Gradle: aapt2 + javac + d8 + zipalign + apksigner.
#
#   .\build.ps1              - build
#   .\build.ps1 -Install     - build and install to a USB-connected phone
#
# Output: my-open-vpn.apk
# Signing key: %LOCALAPPDATA%\myopenvpn-keys\myopenvpn-release.keystore
# (generated on first build; storepass/keypass: myopenvpn)

param(
    [string]$Sdk = '',
    [string]$Jdk = '',
    [switch]$Install,
    [switch]$Debuggable
)

if (-not $Sdk) {
    if ($env:ANDROID_SDK_ROOT) { $Sdk = $env:ANDROID_SDK_ROOT }
    elseif ($env:ANDROID_HOME) { $Sdk = $env:ANDROID_HOME }
    else { $Sdk = Join-Path $env:USERPROFILE 'android-tools\sdk' }
}
if (-not $Jdk) {
    if ($env:JAVA_HOME -and (Test-Path (Join-Path $env:JAVA_HOME 'bin\javac.exe'))) { $Jdk = $env:JAVA_HOME }
    else { $Jdk = Join-Path $env:USERPROFILE 'android-tools\jdk' }
}

$ErrorActionPreference = 'Stop'
$proj = $PSScriptRoot
$android = Join-Path $proj 'android'
$work = Join-Path $env:LOCALAPPDATA 'myopenvpn-build'
$bt = Join-Path $Sdk 'build-tools\34.0.0'
$platform = Join-Path $Sdk 'platforms\android-34\android.jar'
$keys = Join-Path $env:LOCALAPPDATA 'myopenvpn-keys'
$ks = Join-Path $keys 'myopenvpn-release.keystore'

function Fail($msg) {
    Write-Host ""
    Write-Host "  ERROR: $msg" -ForegroundColor Red
    Write-Host ""
    exit 1
}

function Invoke-Tool([string]$exe, [string[]]$toolArgs, [string]$name) {
    $prev = $ErrorActionPreference
    $ErrorActionPreference = 'Continue'
    $output = & $exe @toolArgs 2>&1
    $code = $LASTEXITCODE
    $ErrorActionPreference = $prev
    if ($code -ne 0) {
        $output | ForEach-Object { Write-Host $_ }
        Fail "$name (exit code $code)"
    }
    return $output
}

if (-not (Test-Path (Join-Path $bt 'aapt2.exe'))) { Fail "Android build-tools 34 not found in $Sdk" }
if (-not (Test-Path $platform)) { Fail "platforms\android-34 not found in $Sdk" }
if (-not (Test-Path (Join-Path $Jdk 'bin\javac.exe'))) { Fail "JDK not found in $Jdk" }
$arm64Lib = Join-Path $android 'jniLibs\arm64-v8a\libovpn3.so'
if (-not (Test-Path $arm64Lib)) { Fail "OpenVPN 3 native library missing: $arm64Lib (run native\build-native.ps1)" }

$env:JAVA_HOME = $Jdk

$vCode = '1'
$vName = '1.0'
$verFile = Join-Path $proj 'version.txt'
if (Test-Path $verFile) {
    $vl = @(Get-Content $verFile | Where-Object { $_.Trim().Length -gt 0 } | ForEach-Object { $_.Trim() })
    if ($vl.Count -ge 1) { $vCode = $vl[0] }
    if ($vl.Count -ge 2) { $vName = $vl[1] }
}

Write-Host ""
Write-Host "== 1/7 prepare ($vName, code $vCode) ==" -ForegroundColor Cyan
if (Test-Path $work) { Remove-Item $work -Recurse -Force }
foreach ($d in 'res', 'gen', 'classes', 'dex') {
    New-Item -ItemType Directory -Force (Join-Path $work $d) | Out-Null
}
Copy-Item (Join-Path $android 'AndroidManifest.xml') $work
Copy-Item (Join-Path $android 'res\*') (Join-Path $work 'res') -Recurse -Force
Copy-Item (Join-Path $android 'java') (Join-Path $work 'java') -Recurse -Force

$maniPath = Join-Path $work 'AndroidManifest.xml'
$mani = [IO.File]::ReadAllText($maniPath)
$mani = [regex]::Replace($mani, 'android:versionCode="[^"]*"', 'android:versionCode="' + $vCode + '"')
$mani = [regex]::Replace($mani, 'android:versionName="[^"]*"', 'android:versionName="' + $vName + '"')
if ($Debuggable) {
    $mani = $mani -replace '<application', '<application android:debuggable="true"'
}
[IO.File]::WriteAllText($maniPath, $mani, (New-Object Text.UTF8Encoding($false)))

Write-Host "== 2/7 resources ==" -ForegroundColor Cyan
Invoke-Tool (Join-Path $bt 'aapt2.exe') @(
    'compile', '--dir', (Join-Path $work 'res'), '-o', (Join-Path $work 'res.zip')
) 'aapt2 compile' | Out-Null

Invoke-Tool (Join-Path $bt 'aapt2.exe') @(
    'link',
    '-I', $platform,
    '--manifest', $maniPath,
    '--java', (Join-Path $work 'gen'),
    '-o', (Join-Path $work 'base.apk'),
    '--min-sdk-version', '33',
    '--target-sdk-version', '34',
    '--version-code', $vCode,
    '--version-name', $vName,
    (Join-Path $work 'res.zip')
) 'aapt2 link' | Out-Null

Write-Host "== 3/7 java -> class ==" -ForegroundColor Cyan
$sources = @(Get-ChildItem (Join-Path $work 'gen'), (Join-Path $work 'java') -Recurse -Filter *.java | ForEach-Object { $_.FullName })
$libsDir = Join-Path $android 'libs'
$libJars = @()
if (Test-Path $libsDir) {
    $libJars = @(Get-ChildItem $libsDir -Filter '*.jar' -File | ForEach-Object { $_.FullName })
}
$cp = $platform
foreach ($j in $libJars) { $cp = $cp + ';' + $j }
$javacArgs = @('-encoding', 'UTF-8', '-source', '17', '-target', '17', '-classpath', $cp,
               '-nowarn', '-Xlint:-options', '-d', (Join-Path $work 'classes')) + $sources
Invoke-Tool (Join-Path $Jdk 'bin\javac.exe') $javacArgs 'javac' | Out-Null

Write-Host "== 4/7 dex ==" -ForegroundColor Cyan
Invoke-Tool (Join-Path $Jdk 'bin\jar.exe') @(
    'cf', (Join-Path $work 'classes.jar'), '-C', (Join-Path $work 'classes'), '.'
) 'jar' | Out-Null
$dexInputs = @('--lib', $platform, '--min-api', '33',
    '--output', (Join-Path $work 'dex'), (Join-Path $work 'classes.jar'))
$dexInputs += $libJars
Invoke-Tool (Join-Path $bt 'd8.bat') $dexInputs 'd8' | Out-Null

Write-Host "== 5/7 package ==" -ForegroundColor Cyan
Add-Type -AssemblyName System.IO.Compression.FileSystem
$zip = [System.IO.Compression.ZipFile]::Open((Join-Path $work 'base.apk'), 'Update')
$dexFiles = @(Get-ChildItem (Join-Path $work 'dex') -Filter 'classes*.dex' | Sort-Object Name)
foreach ($df in $dexFiles) {
    $entry = $zip.CreateEntry($df.Name, [System.IO.Compression.CompressionLevel]::Optimal)
    $stream = $entry.Open()
    $dex = [System.IO.File]::ReadAllBytes($df.FullName)
    $stream.Write($dex, 0, $dex.Length)
    $stream.Close()
    Write-Host "   dex: $($df.Name) ($([math]::Round($dex.Length / 1KB)) KB)"
}

$jniRoot = Join-Path $android 'jniLibs'
if (Test-Path $jniRoot) {
    Get-ChildItem $jniRoot -Recurse -Filter '*.so' | ForEach-Object {
        $rel = $_.FullName.Substring($jniRoot.Length).TrimStart('\', '/').Replace('\', '/')
        $entryName = 'lib/' + $rel
        $nativeEntry = $zip.CreateEntry($entryName, [System.IO.Compression.CompressionLevel]::Optimal)
        $nativeStream = $nativeEntry.Open()
        $nativeBytes = [System.IO.File]::ReadAllBytes($_.FullName)
        $nativeStream.Write($nativeBytes, 0, $nativeBytes.Length)
        $nativeStream.Close()
        $kb = [math]::Round($nativeBytes.Length / 1KB)
        Write-Host "   native: $entryName ($kb KB)"
    }
}
$zip.Dispose()

Invoke-Tool (Join-Path $bt 'zipalign.exe') @(
    '-f', '-p', '4', (Join-Path $work 'base.apk'), (Join-Path $work 'aligned.apk')
) 'zipalign' | Out-Null

Write-Host "== 6/7 sign ==" -ForegroundColor Cyan
if (-not (Test-Path $ks)) {
    New-Item -ItemType Directory -Force $keys | Out-Null
    Write-Host "   generating release keystore: $ks"
    Invoke-Tool (Join-Path $Jdk 'bin\keytool.exe') @(
        '-genkeypair', '-keystore', $ks, '-storepass', 'myopenvpn',
        '-alias', 'myopenvpn', '-keypass', 'myopenvpn',
        '-keyalg', 'RSA', '-keysize', '2048', '-validity', '10000',
        '-dname', 'CN=My OpenVPN,O=Personal,C=RU'
    ) 'keytool' | Out-Null
}
Invoke-Tool (Join-Path $bt 'apksigner.bat') @(
    'sign', '--ks', $ks, '--ks-key-alias', 'myopenvpn',
    '--ks-pass', 'pass:myopenvpn', '--key-pass', 'pass:myopenvpn',
    '--v1-signing-enabled', 'true', '--v2-signing-enabled', 'true', '--v3-signing-enabled', 'true',
    '--out', (Join-Path $work 'app.apk'), (Join-Path $work 'aligned.apk')
) 'apksigner sign' | Out-Null

Write-Host "== 7/7 verify ==" -ForegroundColor Cyan
Invoke-Tool (Join-Path $bt 'apksigner.bat') @('verify', '--verbose', (Join-Path $work 'app.apk')) 'apksigner verify' | ForEach-Object { Write-Host $_ }

$apkOut = Join-Path $proj ($(if ($Debuggable) { 'my-open-vpn-debug.apk' } else { 'my-open-vpn.apk' }))
Copy-Item (Join-Path $work 'app.apk') $apkOut -Force
$size = [math]::Round((Get-Item $apkOut).Length / 1KB)
Write-Host ""
Write-Host "  APK: $apkOut ($size KB)" -ForegroundColor Green
Write-Host ""

if ($Install) {
    $adb = Join-Path $Sdk 'platform-tools\adb.exe'
    $devices = Invoke-Tool $adb @('devices') 'adb devices'
    $devices | ForEach-Object { Write-Host $_ }
    $count = @($devices | Where-Object { $_ -match '\sdevice$' }).Count
    if ($count -eq 0) {
        Write-Host "  No phone detected. Enable USB debugging and reconnect." -ForegroundColor Yellow
        exit 1
    }
    Invoke-Tool $adb @('install', '-r', $apkOut) 'adb install' | ForEach-Object { Write-Host $_ }
    Write-Host "  Installed. Look for My OpenVPN on the phone." -ForegroundColor Green
}
