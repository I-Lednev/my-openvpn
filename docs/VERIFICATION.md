# Verification evidence — My OpenVPN 1.1

Дата проверки: 2026-12-06. Использован **подписанный release APK**
`my-open-vpn.apk` (SHA-256
`A1B29F62C3D7BFDAA1F9420C83A6DE4D543055C350F0162DF84F80199A5BF527`),
Android 13 (API 33), x86_64 эмулятор с программной эмуляцией CPU.

Тестовый `.ovpn` предоставлен пользователем. Его сервер, сертификаты,
учётные данные и имя хоста **не публикуются**. В выдержках ниже внешние
адреса и CN заменены на `<redacted>`.

## Сборка и упаковка

```
== 5/7 package ==
   native: lib/arm64-v8a/libovpn3.so (8651 KB)
   native: lib/armeabi-v7a/libovpn3.so (5822 KB)
   native: lib/x86_64/libovpn3.so (9512 KB)
== 7/7 verify ==
Verifies
Verified using v3 scheme (APK Signature Scheme v3): true
```

`tools/verify.ps1`:

```
package/minSdk/targetSdk/label/native-code: OK
lib/arm64-v8a/libovpn3.so: 8.4 MB
ELF: AArch64 OK
ALL PARSER TESTS PASSED
ProfileStore and AppRules use separate storage and do not reference each other: OK
ALL CHECKS PASSED
```

## Native engine and TLS

```
Engine: OpenVPN core 3.12_git:master(29f3857) android x86_64 64-bit
EvalConfig: remote <redacted>:1194 udp, autologin=true, externalPki=false,
            keyPasswordRequired=false
OVPN: TLS Handshake: peer certificate: <redacted>, 2048 bit RSA,
      cipher: TLS_AES_256_GCM_SHA384 TLSv1.3, key-agreement: X25519MLKEM768
OVPN: Session is ACTIVE
OVPN: OPTIONS: 0 [redirect-gateway] [def1]
      1 [dhcp-option] [DNS] [1.1.1.1]
      3 [route-gateway] [<vpn-gateway>]
      7 [ifconfig] [<vpn-client-ip>] [255.255.255.0]
OVPN: control channel: tls-crypt enabled
OVPN: data channel: cipher AES-256-GCM
```

## TUN и реальный трафик

```
Split tunneling: mode=deny applied=0 missing=0
TUN: local=<vpn-client-ip>/24 ipv6=- mtu=1500 routes=1 excluded=0 dns=1 split=deny
TUN established, fd=86
EVENT CONNECTED: <redacted>:1194 via /UDPv4 on tun/<vpn-client-ip>/
STATE: CONNECTED
```

`ip route` внутри Android:

```
10.240.139.0/24 dev tun0 proto kernel scope link src <vpn-client-ip>
```

`dumpsys connectivity`:

```
InterfaceName: tun0
LinkAddresses: [ <vpn-client-ip>/24 ]
DnsAddresses: [ /1.1.1.1 ]
Routes: [ 0.0.0.0/0 -> 0.0.0.0 tun0, 10.240.139.0/24 -> 0.0.0.0 tun0 ]
VpnTransportInfo{... sessionId=My OpenVPN — ...}
```

`ping` из Android shell (трафик идёт через VPN):

```
PING 1.1.1.1
2 packets transmitted, 2 received, 0% packet loss
rtt min/avg/max/mdev = 205.858/219.250/232.642/13.392 ms
```

## Раздельное туннелирование

Режим «только выбранные», выбран `com.android.shell`:

```
Split tunneling: mode=allow applied=1 missing=0
TUN established
STATE: CONNECTED
```

`dumpsys connectivity`:

```
Uid: 2000
UIDs: [2000-2000]
```

То есть в VPN попал только shell UID 2000; остальные приложения — нет.
`ping 1.1.1.1` из shell при этом проходит (2/2, 0% потерь).

В режиме denylist без выбранных приложений VPN-сеть охватывает все UID
(`UIDs: {0-99999}`), что также подтверждено `dumpsys connectivity`.

## Отключение

После нажатия «Отключить»:

```
Stop: Отключено пользователем
EVENT DISCONNECTED
OpenVPN 3 connect() returned:
```

`shared_prefs/vpn_state.xml`:

```xml
<string name="state">off</string>
<string name="message">Отключено пользователем</string>
<long name="bytes_in" value="0" />
<long name="bytes_out" value="0" />
<long name="packets" value="0" />
```

VPN-сеть `VpnTransportInfo` исчезла из `dumpsys connectivity`.

## Что не проверено

- Реальный ARM-телефон: не было подключённого устройства. ARM64/ARMv7
  библиотеки собраны и упакованы, ELF AArch64 проверен, но не запускались на
  физическом ARM-устройстве.
- Другие серверы/протоколы (TCP, логин-пароль, зашифрованный ключ, IPv6).
- Реальный роутер для heartbeat; проверен только пример приёмника.
