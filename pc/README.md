# My OpenVPN PC

Windows 10/11 x64 client with two engines, per-app split tunneling and optional
config sync. Built with .NET 8 WinForms.

## Run

1. Extract the release archive (`MyOpenVPN-PC-1.0.zip`) into one folder.
2. `MyOpenVPN.exe` — local mode and sync work without administrator rights.
3. For VPN (OpenVPN / AmneziaWG) and per-app hooking, right-click
   `MyOpenVPN.exe` → **Run as administrator**. Windows requires elevation to
   create the TUN adapter and inject the socket hook.
4. Import `.ovpn` / AmneziaWG `.conf` via **Импорт .ovpn / .conf**.
5. Select a profile, tick the apps that should use the VPN (defaults:
   `OpenCode.exe`, `opencode-cli.exe`), and press **Подключить**.
   Non-selected apps go direct. **Отключить** stops the tunnel; everything is
   direct.

## Engines

- OpenVPN 2.7.10 (`runtime/openvpn/openvpn.exe`, Wintun 0.14.1), launched with
  `--route-nopull` so normal apps stay direct.
- AmneziaWG 3.1 (`runtime/awg/amneziawg.exe`), installed as a tunnel service;
  the TUN interface metric is raised so normal apps stay direct.
- Per-app: `hook64.dll` (MinHook, Winsock hooks) sets `IP_UNICAST_IF` to the
  VPN interface for selected processes. It reads the interface index from
  `C:\ProgramData\MyOpenVPN\iface.txt`.

## Sync

Optional screen **Синхронизация** talks to `https://chat.l-chat.ru/vpn-sync`
(same API as the Android app). Login is only required there; local VPN works
without it. Configs are encrypted at rest on the server. The release archive
does not contain any credentials or private configs.

## Build

Requires .NET 8 SDK on Windows.

```powershell
cd pc\MyOpenVpnPc
dotnet publish -c Release -r win-x64 --self-contained true `
  -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -o publish
# copy runtime\ and hook64.dll next to publish\MyOpenVPN.exe
```

`hook64.dll` is built from `pc/hook/hook.c` with MinHook and MinGW-w64:

```powershell
gcc -shared -O2 -o hook64.dll pc\hook\hook.c minhook\src\hook.c ^
  minhook\src\trampoline.c minhook\src\buffer.c minhook\src\hde\hde64.c ^
  -Iminhook\include -Iminhook\src -lws2_32 -static-libgcc
```

## Limitations

- VPN needs administrator rights; sync and profile management do not.
- Per-app mode only (selected apps via VPN, others direct). No full-tunnel
  mode yet.
- Apps started before connecting are hooked for new sockets; restart an app
  if it keeps an old long-lived connection.
- No E2E encryption of synced configs; the server sees plaintext when issuing.
