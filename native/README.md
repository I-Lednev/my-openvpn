# Native OpenVPN 3 build

`MyOpenVPN` uses the OpenVPN 3 Core Library compiled for Android and exposed
through the SWIG Java API. The Android integration (VpnService, routes, DNS,
per-app rules) is in `android/java/com/myopenvpn/app/MyOpenVpn3Client.java`.

The native build is based on the ics-openvpn CMake setup (GPL-2.0 build
scripts). The library sources are OpenVPN 3 Core (MPL-2.0 OR AGPL-3.0),
OpenSSL, lzo, lz4, fmt and asio. See `NOTICE`.

## Pinned source

- ics-openvpn: `406ca60e28a6a927064539c32f97a0b6839f8d3f`
  (`https://github.com/schwabe/ics-openvpn`)
- OpenVPN 3 submodule: `29f38575603890ca908551d3240406d089b0f4d0`
- OpenSSL submodule: `b280e0c0c81ce6f8d5291c1f8efb6712c357c28a`
- asio: `8806a6803cde7054c3049d3666d3ec36786568c5`
- fmt: `1be298e1bd68957e4cd352e1f676f00e07dcfb57`
- lz4: `5ff839680134437dbf4678f3d0c7b371d84f4964`
- OpenVPN 2 submodule (only needed by the ics CMake project, not by `libovpn3.so`):
  `c29ee42e48df0de5993f7b256829196e67e76006`

## Toolchain used

- Android NDK `30.0.16248370`
- CMake `3.31.6` (SDK package)
- SWIG `4.5.1` (Windows build)
- `ANDROID_PLATFORM=android-33`, `ANDROID_STL=c++_static`, Release

## Build

```powershell
cd "C:\Users\i.lednev\Documents\Проект по умолчанию\my-open-vpn"
.\native\build-native.ps1 -Abi arm64-v8a
.\native\build-native.ps1 -Abi armeabi-v7a
.\native\build-native.ps1 -Abi x86_64   # only for emulator tests
```

The script clones the pinned source into `%LOCALAPPDATA%\myopenvpn-native`,
builds only the `ovpn3` target, copies the stripped `libovpn3.so` into
`android/jniLibs/<abi>/` and refreshes the SWIG Java classes in
`android/java/net/openvpn/ovpn3/`.

The application APK packages `libovpn3.so`; `System.loadLibrary("ovpn3")` is
performed by the generated SWIG JNI class. `libovpn3.so` statically includes
OpenSSL, lzo, lz4 and fmt; its only dynamic dependencies are `libc`, `libm` and
`libdl`.

## Why not the OpenVPN 2 executable?

The OpenVPN 2 path in ics-openvpn relies on executing a native binary and on the
management interface. The OpenVPN 3 client API gives the Android VpnService the
TUN fd directly (`tun_builder_establish`), which is a better fit for this app and
avoids executing binaries from the APK. The trade-off is that only the features
implemented by the OpenVPN 3 client API and the config evaluator are available.

## AmneziaWG native

The second engine uses `libwg-go.so` from the official
`amnezia-vpn/awg-android` `v3.1.20260814` release. It is built upstream from
`amneziawg-go/v3` and is copied unmodified into
`android/jniLibs/arm64-v8a/`, `android/jniLibs/armeabi-v7a/` and
`android/jniLibs/x86_64/`.
The Java tunnel layer is compiled from the same tag into
`android/java/org/amnezia/awg/` (Apache-2.0); local modifications are listed in
`NOTICE`. No separate rebuild script is needed: the official binary is used.
