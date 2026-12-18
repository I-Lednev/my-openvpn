# My OpenVPN

Android 13+ клиент с двумя настоящими движками:

- **OpenVPN 3** — нативная библиотека `libovpn3.so`, профили `.ovpn`;
- **AmneziaWG 3.1** — `libwg-go.so` и официальная библиотека
  `amnezia-vpn/awg-android`, профили `.conf`.

В каждый момент работает **только один** профиль. При переключении текущий
туннель останавливается. В списке профилей у каждого явно подписан движок:
«Движок: OpenVPN» или «Движок: AmneziaWG».

- Пакет: `com.myopenvpn.app`
- Версия: `1.5` (versionCode 6), `minSdk 33`, `targetSdk 34`
- Репозиторий: https://github.com/I-Lednev/my-openvpn
- Лицензия: GPL-3.0-only (`LICENSE`)

> v1.0 — честный каркас без туннеля. v1.1 — настоящий OpenVPN 3. v1.2 —
> автопереподключение и тёмная тема. v1.3 — второй движок AmneziaWG 3.1,
> импорт `.conf`, подписи движка в списке профилей. v1.5 — необязательная
> синхронизация конфигов через свой сервер; без входа приложение работает
> локально, как раньше.

**PC-версия (Windows 10/11 x64):** исходники в `pc/`, релизный архив
`MyOpenVPN-PC-1.0.zip` — в разделе Releases (тег `pc-v1.0`). Приложение
поддерживает OpenVPN 2.7 и AmneziaWG 3.1, per-app туннель и ту же
синхронизацию. Для VPN нужны права администратора; синхронизация работает
без них. Подробности — `pc/README.md`.

## Что работает

1. **OpenVPN 3**
   - OpenVPN 3 Core Library, NDK 30, ABI `arm64-v8a`, `armeabi-v7a`,
     `x86_64` (x86_64 — для эмулятора);
   - TLS, проверка сертификата сервера, `tls-crypt`, `data-ciphers`;
   - TUN через `VpnService.Builder`, маршруты/DNS/MTU из `PUSH_REPLY`;
   - трафик реально идёт через туннель.
2. **AmneziaWG 3.1**
   - официальная библиотека `amnezia-vpn/awg-android` (Apache-2.0) и
     `amneziawg-go/v3` (MIT), версия `3.1.20260814`;
   - понимает параметры AmneziaWG 3.1: `HeaderProtectionKey`,
     `ContentPaddingAddition`, диапазоны `RekeyAfterTime`, `RejectAfterTime`,
     `KeepaliveTimeout`, `MaxHandshakeAttempts`, `RandomTrailers`,
     `DisableCookies`, `I1–I5` и ranged `PersistentKeepalive`;
   - импорт `.conf` файлом или вставкой текста;
   - ABI: `arm64-v8a`, `armeabi-v7a` и `x86_64` (последний — для эмулятора).
3. **Профили**
   - `.ovpn` (OpenVPN) и `.conf` (AmneziaWG) в одном списке;
   - импорт файлом или вставкой текста;
   - активный профиль, переименование, удаление, просмотр текста;
   - тип движка определяется по содержимому и хранится вместе с профилем;
   - логин/пароль OpenVPN и пароль ключа запрашиваются в диалоге и
     **не сохраняются на диск**.
4. **Глобальные правила приложений**
   - allowlist/denylist, поиск, «Выбрать»/«Снять»;
   - правила применяются и к OpenVPN, и к AmneziaWG;
   - для AWG правила передаются в `VpnService.Builder` через
     `IncludedApplications`/`ExcludedApplications`;
   - хранятся отдельно от профилей.
5. **Управление**
   - foreground-уведомление с кнопкой «Отключить»;
   - статус «Подключено» для AWG выставляется только после успешного
     handshake; до этого показывается «Ожидание handshake»;
   - у OpenVPN статус выставляется по событию `CONNECTED`;
   - журнал OpenVPN, байты/пакеты и TUN-адрес для OpenVPN;
   - корректное отключение и сброс счётчиков.
6. **Heartbeat для роутера**
   - UDP или HTTP POST, JSON;
   - состояние VPN, профиль, сервер, режим и выбранные приложения, IP телефона;
   - `engine: openvpn3` или `engine: amneziawg`;
   - пример приёмника: `tools/heartbeat_receiver.py`.
7. **Автопереподключение OpenVPN раз в час**
   - настройка вкл/выкл;
   - после подключения таймер 60 минут; ручное отключение отменяет таймер;
   - для AmneziaWG автопереподключение не используется: движок сам
     переустанавливает handshake.
8. **Синхронизация конфигов (необязательно)**
   - раздел «Синхронизация» на телефоне: логин `Ivan`, пароль, загрузка
     локального профиля на сервер, список серверных конфигов, скачивание и
     удаление;
   - сервер: `https://chat.l-chat.ru/vpn-sync` (собственный VPS, отдельный
     сервис за nginx);
   - конфиги на сервере зашифрованы AES-256-GCM, пароль хранится только как
     scrypt-хэш, доступ по Bearer-токену на 30 дней, HTTPS обязателен;
   - **без логина всё работает локально**: профили, VPN, split tunneling;
     логин нужен только на экране синхронизации;
   - синхронизация ручная, без авто-мержа.

## Проверка

Статические проверки:

- `.\build.ps1` → exit 0, APK подписан (APK Signature Scheme v3);
- `.\tools\verify.ps1` → `ALL CHECKS PASSED` (OpenVPN-парсер, APK, JNI,
  AWG-парсер, sync URL, наличие SyncActivity в APK);
- сервер синхронизации: `pytest` → 15 passed; живой HTTPS-тест
  login/upload/list/download/delete, 401/429, сохранность после рестарта;
  JVM-тест `SyncClient` против живого сервера, включая перепривязку
  удалённого `remoteId`;
- конфиг AmneziaWG 3.1, предоставленный пользователем (не входит в репозиторий),
  разобран официальной библиотекой 3.1.20260814:
  - `Address = 10.10.3.7/32`, 1 peer;
  - сохранены `Jc`, `S1–S4`, `H1–H4`, `I1`, `HeaderProtectionKey`,
    `ContentPaddingAddition`, диапазоны таймеров и `PersistentKeepalive`;
  - сгенерирован UAPI-конфиг с `header_protection_key=...`,
    `content_padding_addition=10-100` и `persistent_keepalive_interval=25-35`.

Реальный OpenVPN-профиль проверен на Android 13 x86_64 эмуляторе: TLS 1.3,
`PUSH_REPLY`, `tun0`, `ping 1.1.1.1` через VPN, per-app правила. Подробности —
`docs/VERIFICATION.md`.

> Проверка AmneziaWG на реальном ARM-телефоне с сервером пользователя ещё не
> выполнялась: в момент сборки не было подключённого устройства. Нативный
> `libwg-go.so` взят из официального релиза AmneziaWG 3.1.20260814, Java-код —
> из того же тега; конфиг UK4 проходит парсер и генерирует корректный UAPI.

## Установка

1. Скачайте `My-OpenVPN-1.5.apk` из релиза.
2. Разрешите установку из неизвестного источника.
3. При первом подключении подтвердите запрос Android на VPN.
4. Разрешите уведомления (Android 13+).

```powershell
adb install -r My-OpenVPN-1.5.apk
```

Ключ подписи хранится вне репозитория:

```text
%LOCALAPPDATA%\myopenvpn-keys\myopenvpn-release.keystore
alias: myopenvpn
storepass/keypass: myopenvpn
```

Сохраните ключ: без него нельзя обновить установленную версию.

## Использование

- «Импорт конфига» — выберите `.ovpn` или AmneziaWG `.conf`.
- «Вставить текст» — вставьте текст `.ovpn` или `.conf`.
- Нажмите на профиль, чтобы сделать его активным. Под именем профиля
  подписано: «Движок: OpenVPN» или «Движок: AmneziaWG».
- «Подключить». Для OpenVPN при необходимости введите логин/пароль и/или
  пароль ключа. Для AWG дополнительные данные не нужны.
- «Раздельное туннелирование» — общие правила для обоих движков.
  В режиме «только выбранные» нужно отметить хотя бы одно приложение, иначе
  подключение отменяется.
- «Синхронизация» — необязательный раздел. Войдите как `Ivan`, загрузите
  профиль кнопкой «На сервер», на другом устройстве откройте тот же раздел и
  нажмите «Скачать». Без входа локальные профили и VPN работают как обычно.
- «Журнал движка» показывает этапы OpenVPN. AWG пишет диагностику в logcat
  с тегом `AmneziaWG/...`.

## Ограничения

- AWG поддерживает `arm64-v8a`, `armeabi-v7a` и `x86_64`; 32-битный `x86`
  не поддерживается.
- Нет always-on VPN и kill switch.
- Для AWG не отображаются байты/пакеты и TUN-адрес: официальная библиотека
  не отдаёт их в том же виде, что OpenVPN.
- Нет QR-сканера и импорта по URL.
- Некоторые опции `.ovpn` OpenVPN 3 игнорирует (`persist-key`, `persist-tun`,
  `data-ciphers` в старом формате) — это видно в журнале.
- В режиме allowlist само приложение My OpenVPN не входит в VPN, если его не
  отметить; это влияет только на heartbeat, не на туннель.
- Приложение не предназначено для Google Play: `QUERY_ALL_PACKAGES` и
  `specialUse` foreground service требуют отдельного обоснования.
- Нет аналитики, трекеров и облачных сервисов.

## Сборка

Требуются:

- SDK: `C:\Users\i.lednev\android-tools\sdk` (build-tools 34, platform 34);
- JDK 17+ (компиляция `-source 17 -target 17`, нужно для `record` в AWG-коде);
- для пересборки OpenVPN native: NDK 30.0.16248370, CMake 3.31.6, SWIG 4.x.

```powershell
cd "C:\Users\i.lednev\Documents\Проект по умолчанию\my-open-vpn"
powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1
.\tools\verify.ps1
```

Готовый APK: `my-open-vpn.apk`. Debuggable-вариант:

```powershell
.\build.ps1 -Debuggable
```

Linux-вариант для CI: `./build-linux.sh` или `./build-linux.sh --debug`.

Native-библиотеки уже лежат в `android/jniLibs/`:

- `libovpn3.so` — OpenVPN 3, собирается `native/build-native.ps1`;
- `libwg-go.so` — AmneziaWG 3.1, взят из официального релиза
  `amnezia-vpn/awg-android` `v3.1.20260814`.

Пересборка OpenVPN:

```powershell
.\native\build-native.ps1 -Abi arm64-v8a
.\native\build-native.ps1 -Abi armeabi-v7a
.\native\build-native.ps1 -Abi x86_64
```

Подробности — `native/README.md`.

## Структура

```text
my-open-vpn/
  android/
    AndroidManifest.xml
    java/com/myopenvpn/app/
      MainActivity.java        профили, импорт, подключение, журнал
      SplitTunnelActivity.java глобальные правила приложений
      HeartbeatActivity.java   настройки heartbeat
      MyVpnService.java        foreground VpnService для OpenVPN
      MyOpenVpn3Client.java    OpenVPN 3 JNI + TUN/маршруты/per-app
      AwgEngine.java           подключение/отключение AmneziaWG 3.1
      AwgKeepAliveService.java foreground-уведомление AWG
      SyncActivity.java        необязательный экран синхронизации
      SyncClient.java          HTTPS-клиент API синхронизации
      SyncStore.java           токен и адрес сервера
      ProfileStore.java        профили (отдельное хранилище)
      AppRules.java            глобальные правила (отдельное хранилище)
      OvpnConfig.java          разбор .ovpn
      Heartbeat.java           UDP/HTTP JSON
      EngineLog.java           журнал OpenVPN
      VpnState.java            состояние UI/сервиса
      Ui.java                  программный UI без AndroidX
    java/org/amnezia/awg/      официальная AWG-библиотека (Apache-2.0)
    java/net/openvpn/ovpn3/    SWIG-биндинги OpenVPN 3
    jniLibs/                   libovpn3.so, libwg-go.so
    res/
  native/                      сборка OpenVPN native и версии исходников
  server/sync/                 Flask-сервис синхронизации, nginx, systemd
  tools/heartbeat_receiver.py  пример LAN-приёмника
  tools/OvpnParserTest.java
  tools/Awg31ParserTest.java
  tools/SyncUrlTest.java
  tools/verify.ps1
  build.ps1 / build-linux.sh
  publish.ps1
```

## Лицензия и компоненты

Код приложения распространяется по **GPL-3.0-only** (`LICENSE`).

Компоненты:

- OpenVPN 3 Core Library — MPL-2.0 OR AGPL-3.0, OpenSSL — Apache-2.0,
  lzo — GPL-2.0, lz4 — BSD-2-Clause, fmt — MIT, asio — Boost 1.0;
- `amnezia-vpn/awg-android` (tunnel module) — Apache-2.0;
- `amneziawg-go/v3` — MIT (WireGuard LLC).

GPL-3.0 выбрана потому, что она совместима с Apache-2.0; GPL-2.0 с
Apache-2.0 не совместима. Полные тексты: `LICENSE` (GPL-3.0),
`LICENSE-APACHE-2.0`, `LICENSE-MIT`. Точные версии, ссылки и список локальных
правок — в `NOTICE`. Исходники приложения публикуются в репозитории;
исходники native-зависимостей доступны по закреплённым upstream-тегам.
