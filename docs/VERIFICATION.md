# Verification evidence — My OpenVPN 1.1 / 1.3

Дата проверки OpenVPN: 2026-12-06. Дата проверки AWG-парсера: 2026-12-13.
Использован **подписанный release APK**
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

## AmneziaWG 3.1 (v1.3)

Проверка конфигурационного слоя официальной библиотеки
`amnezia-vpn/awg-android` `v3.1.20260814` на JVM (без Android и без
нативного туннеля), конфиг с параметрами 3.1:

```
AWG 3.1 parser: OK
parsed peers=1 addr=[10.10.3.7/32]
jc=8
s1=95
h1=616659705-1672211410
i1=<r 2><b 0x818000010001000000000563646e6a730a636c6f7564666c61726503636f6d0000010001c00c00010001000000bb00046811190e>
header_protection_key=...
content_padding_addition=10-100
rekey_after_time=100-120
rekey_timeout=3-7
keepalive_timeout=5-15
random_trailers=0
disable_cookies=1
persistent_keepalive_interval=25-35
```

`tools/verify.ps1` дополнительно проверяет:

```
lib/arm64-v8a/libwg-go.so: 3.4 MB (AmneziaWG 3.1)
ELF/JNI: OK
AWG 3.1 parser: OK
AWG service/classes: OK
```

`libwg-go.so` взят без изменений из официального релиза
`amnezia-vpn/awg-android` `v3.1.20260814`; JNI-символ
`Java_org_amnezia_awg_GoBackend_awgTurnOn` присутствует, ELF AArch64.

## Синхронизация конфигов (v1.4 → v1.5)

Сервер: `https://chat.l-chat.ru/vpn-sync` на `132.243.21.229`, отдельный
systemd-сервис `myvpn-sync` (Flask + gunicorn, SQLite), nginx location с
rate-limit. Данные: `sync.db` и `master.key` — 0600.

Автотесты сервера:

```
pytest tests -q
19 passed
```

Проверено дополнительно после ревью:

- пароль ротирован; старый пароль → 401, новый → 200;
- смена пароля удаляет все выданные токены (тест `test_set_password_revokes_tokens`);
- имена уникальны с учётом Unicode (`Дом`/`дом` → 409);
- лимит 100 конфигов (`test_config_limit`);
- `create_app` падает, если `master.key` отсутствует, вместо создания
  нового ключа;
- бэкап-архив содержит `data/sync.db` и `data/master.key`, восстановление
  кладёт их на место;
- в репозитории нет реального пароля.

Живой HTTPS-тест с ПК:

```
login ok, expires=2027-01-13T05:20:06Z
upload id=..., size=67
list count=1, has id=True
download match=True
delete ok=True
after-delete: 404
```

Дополнительно:

- 20 параллельных неверных логинов → `6 × 401` и `14 × 429`;
  после паузы корректный вход снова работает;
- `systemctl restart myvpn-sync` — конфиг, загруженный до рестарта,
  по-прежнему в списке и скачивается;
- маркер `PRIVATE-MARKER-...` не найден в файлах `data/`
  (`grep` по `sync.db`, `-wal`, `-shm`), то есть в БД лежит шифротекст;
- `http://` на `/vpn-sync/api/health` → `301` на HTTPS;
- `SyncClient` (тот же Java-код, что в APK) на JVM против живого сервера:
  login/list/upload/download/delete OK; удалённый `remoteId` при повторной
  загрузке перепривязывается через POST, а не падает с 404.

Android 1.4: `build.ps1` → exit 0; `verify.ps1` → `ALL CHECKS PASSED`,
в APK есть `SyncActivity`, `SyncClient`, `SyncStore`; `SyncUrlTest` → OK.
UI-проверка на устройстве не выполнялась: устройства не было.

## Что не проверено

- Реальный ARM-телефон: не было подключённого устройства. ARM64/ARMv7
  библиотеки собраны и упакованы, ELF AArch64 проверен, но не запускались на
  физическом ARM-устройстве.
- AmneziaWG 3.1 на реальном сервере пользователя: проверен парсер и
  генерация UAPI, но не сам handshake/трафик. Конфиг UK4 содержит
  `HeaderProtectionKey`; библиотека 3.1.20260814 его поддерживает и передаёт
  в UAPI как `header_protection_key`.
- Другие серверы/протоколы (TCP, логин-пароль, зашифрованный ключ, IPv6).
- Реальный роутер для heartbeat; проверен только пример приёмника.
