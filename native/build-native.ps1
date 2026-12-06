# Builds libovpn3.so from the pinned ics-openvpn/OpenVPN 3 sources and copies
# it plus the SWIG Java bindings into the Android project.
#
#   .\native\build-native.ps1 -Abi arm64-v8a
#
# Requirements: git, Android NDK 30, CMake 3.31.6, SWIG 4.x, JDK.

param(
    [ValidateSet('arm64-v8a', 'armeabi-v7a', 'x86_64')]
    [string]$Abi = 'arm64-v8a',
    [string]$Sdk = '',
    [string]$Swig = '',
    [string]$Commit = '406ca60e28a6a927064539c32f97a0b6839f8d3f'
)

$ErrorActionPreference = 'Stop'
$proj = Split-Path $PSScriptRoot -Parent

if (-not $Sdk) {
    if ($env:ANDROID_SDK_ROOT) { $Sdk = $env:ANDROID_SDK_ROOT }
    elseif ($env:ANDROID_HOME) { $Sdk = $env:ANDROID_HOME }
    else { $Sdk = Join-Path $env:USERPROFILE 'android-tools\sdk' }
}
$cmakeDir = Join-Path $Sdk 'cmake\3.31.6\bin'
$cmake = Join-Path $cmakeDir 'cmake.exe'
$ndk = Join-Path $Sdk 'ndk\30.0.16248370'
$toolchain = Join-Path $ndk 'build\cmake\android.toolchain.cmake'
if (-not (Test-Path $cmake)) { throw "CMake not found: $cmake" }
if (-not (Test-Path $toolchain)) { throw "NDK toolchain not found: $toolchain" }

$git = (Get-Command git.exe -ErrorAction SilentlyContinue).Source
if (-not $git) { $git = Join-Path $env:USERPROFILE 'android-tools\git\cmd\git.exe' }
if (-not (Test-Path $git)) { throw 'git.exe not found' }

if (-not $Swig) {
    $cmd = Get-Command swig.exe -ErrorAction SilentlyContinue
    if ($cmd) {
        $Swig = $cmd.Source
    } else {
        $candidates = Get-ChildItem (Join-Path $env:LOCALAPPDATA 'Microsoft\WinGet\Packages') `
            -Recurse -Filter swig.exe -ErrorAction SilentlyContinue
        if ($candidates.Count -gt 0) { $Swig = $candidates[0].FullName }
    }
}
if (-not $Swig -or -not (Test-Path $Swig)) { throw 'SWIG 4.x not found; pass -Swig <swig.exe>' }
$swigDir = Split-Path $Swig -Parent
$env:PATH = $swigDir + ';' + $cmakeDir + ';' + (Split-Path $git -Parent) + ';' + $env:PATH

$root = Join-Path $env:LOCALAPPDATA 'myopenvpn-native'
$src = Join-Path $root "ics-openvpn-$($Commit.Substring(0, 12))"
$build = Join-Path $root "build-$Abi"
New-Item -ItemType Directory -Force $root | Out-Null

if (-not (Test-Path (Join-Path $src '.git'))) {
    Write-Host "Cloning ics-openvpn $Commit"
    & $git init $src | Out-Null
    & $git -C $src remote add origin 'https://github.com/schwabe/ics-openvpn.git'
    & $git -C $src fetch --depth 1 origin $Commit
    & $git -C $src checkout FETCH_HEAD
}
Write-Host 'Initializing required submodules'
& $git -C $src submodule update --init --depth 1 `
    main/src/main/cpp/openvpn3 `
    main/src/main/cpp/openssl `
    main/src/main/cpp/asio `
    main/src/main/cpp/fmt `
    main/src/main/cpp/lz4 `
    main/src/main/cpp/openvpn
if ($LASTEXITCODE -ne 0) { throw 'submodule update failed' }

$cpp = Join-Path $src 'main\src\main\cpp'
$outDir = Join-Path $build "out\$Abi"
if (Test-Path $build) { Remove-Item $build -Recurse -Force }
New-Item -ItemType Directory -Force $build | Out-Null

Write-Host "Configuring $Abi"
& $cmake -S $cpp -B $build -G Ninja `
    "-DCMAKE_TOOLCHAIN_FILE=$toolchain" `
    "-DANDROID_ABI=$Abi" `
    '-DANDROID_PLATFORM=android-33' `
    '-DANDROID_STL=c++_static' `
    '-DCMAKE_BUILD_TYPE=Release' `
    "-DCMAKE_LIBRARY_OUTPUT_DIRECTORY=$outDir" `
    "-DSWIG_EXECUTABLE=$Swig"
if ($LASTEXITCODE -ne 0) { throw 'CMake configure failed' }

Write-Host 'Building ovpn3'
& $cmake --build $build --target ovpn3 -j 4
if ($LASTEXITCODE -ne 0) { throw 'native build failed' }

$so = Join-Path $outDir 'libovpn3.so'
if (-not (Test-Path $so)) { throw "missing $so" }
$strip = Join-Path $ndk 'toolchains\llvm\prebuilt\windows-x86_64\bin\llvm-strip.exe'
if (Test-Path $strip) { & $strip --strip-unneeded $so }

$jniDir = Join-Path $proj "android\jniLibs\$Abi"
New-Item -ItemType Directory -Force $jniDir | Out-Null
Copy-Item $so (Join-Path $jniDir 'libovpn3.so') -Force
Write-Host "Copied libovpn3.so to $jniDir"

# Refresh generated SWIG Java (identical for all ABIs).
$javaSrc = Join-Path $build 'ovpn3'
$javaDst = Join-Path $proj 'android\java\net\openvpn\ovpn3'
if (Test-Path $javaSrc) {
    New-Item -ItemType Directory -Force $javaDst | Out-Null
    Copy-Item (Join-Path $javaSrc '*.java') $javaDst -Force
    # SWIG 4.5 does not emit System.loadLibrary; patch the generated JNI class.
    $jniJava = Join-Path $javaDst 'ovpncliJNI.java'
    if (Test-Path $jniJava) {
        $text = [IO.File]::ReadAllText($jniJava)
        $text = [regex]::Replace($text,
            'static \{\s*swig_module_init\(\);',
            "static {`r`n    System.loadLibrary(`"ovpn3`");`r`n    swig_module_init();")
        [IO.File]::WriteAllText($jniJava, $text, (New-Object Text.UTF8Encoding($false)))
    }
    Write-Host "Refreshed SWIG Java in $javaDst"
}
