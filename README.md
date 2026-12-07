# My OpenVPN

Android 13+ клиент с **настоящим движком OpenVPN 3** (нативная библиотека
`libovpn3.so`), профилями `.ovpn`, глобальными правилами раздельного
туннелирования и необязательным heartbeat для роутера.

- Пакет: `com.myopenvpn.app`
- Версия: `1.2` (versionCode 3), `minSdk 33`, `targetSdk 34`
- Репозиторий: https://github.com/I-Lednev/my-openvpn
- Релиз: https://github.com/I-Lednev/my-openvpn/releases/tag/v1.2
- APK: в релизе `My-OpenVPN-1.2.apk` (подписан)

> v1.0 была честным каркасом без туннеля. В v1.1 движок настоящий: TLS,
> сертификаты, шифрование и транспорт выполняет OpenVPN 3. Проверка на
> Android-эмуляторе с реальным сервером описана ниже.
> В v1.2 добавлены автопереподключение раз в час и тёмный интерфейс в цветах CleanLink.

## Что работает

1. **Реальный туннель OpenVPN 3**
   - нативная библиотека OpenVPN 3 Core Library, собранная NDK 30 для
     `arm64-v8a`, `armeabi-v7a` и `x86_64` (x86_64 — для эмулятора);
   - TLS-рукопожатие, проверка сертификата сервера (`remote-cert-tls server`),
     `tls-crypt`, `data-ciphers`, сжатие `asym`;
   - Android `VpnService` получает TUN через `tun_builder_establish()`;
   - маршруты, DNS и MTU берутся из ответа сервера (`PUSH_REPLY`);
   - трафик реально идёт через туннель (проверено `ping` через VPN).
2. **Профили `.ovpn`**
   - импорт файлом или вставкой текста;
   - поддержка inline-блоков `<ca>`, `<cert>`, `<key>`, `<tls-auth>`,
     `<tls-crypt>`;
   - активный профиль, переименование, удаление, просмотр текста;
   - логин/пароль `auth-user-pass` и пароль зашифрованного ключа запрашиваются
     в диалоге и **не сохраняются на диск**.
3. **Глобальные правила приложений**
   - список установленных приложений с иконками и поиском;
   - чекбоксы, «Выбрать»/«Снять» для видимого списка, полный сброс;
   - режимы allowlist и denylist;
   - правила передаются в `VpnService.Builder` при каждом подключении;
   - хранятся отдельно от профилей и не сбрасываются импортом, переименованием
     или удалением профиля.
4. **Управление**
   - foreground-сервис с постоянным уведомлением и кнопкой «Отключить»;
   - статус `CONNECTED` выставляется только по событию движка;
   - байты/пакеты, TUN-адрес, время работы;
   - журнал движка в приложении;
   - корректное отключение и сброс счётчиков.
5. **Heartbeat для роутера**
   - UDP или HTTP POST, JSON, настраиваемые адрес/порт/путь/интервал;
   - состояние VPN, профиль, сервер, режим и выбранные приложения, IP телефона;
   - `tunnel_implemented: true`, `engine: openvpn3`;
   - пример приёмника: `tools/heartbeat_receiver.py`.
6. **Автопереподключение раз в час**
   - настройка вкл/выкл (по умолчанию включена);
   - после подключения таймер 60 минут; перезапуск того же профиля с теми же
     данными без остановки foreground-службы;
   - ручное отключение отменяет таймер.
7. **Интерфейс в стиле CleanLink**
   - тёмная палитра, карточки, синие кнопки, светлые иконки;
   - единый вид профилей, раздельного туннелирования и heartbeat.

## Проверка (v1.1)

Сборка и статические проверки:

- `.\build.ps1` → exit 0; APK собран и подписан (APK Signature Scheme v3).
- `.\tools\verify.ps1` → `ALL CHECKS PASSED`:
  - `aapt2`: `com.myopenvpn.app`, `sdkVersion:'33'`, `targetSdkVersion:'34'`;
  - `lib/arm64-v8a/libovpn3.so` в APK, ELF AArch64;
  - 18/18 desktop-тестов парсера `.ovpn`;
  - проверка, что `ProfileStore` и `AppRules` не ссылаются друг на друга.

Реальный профиль, предоставленный пользователем (не входит в репозиторий,
APK или этот README), проверен на Android 13 x86_64 эмуляторе с релизным APK:

- нативный движок загрузился: `OpenVPN core 3.12_git:master ... android x86_64`;
- `eval_config`: `autologin=true`, `externalPki=false`, ключ без пароля;
- TLS 1.3, `TLS_AES_256_GCM_SHA384`, сертификат сервера RSA-2048 принят;
- получен `PUSH_REPLY` с `redirect-gateway def1`, DNS, `ifconfig` и MTU;
- создан `tun0`, маршрут `0.0.0.0/0` через VPN;
- `ping 1.1.1.1` из оболочки: 2/2 пакета, 0% потерь (трафик шёл через VPN);
- режим allowlist с `com.android.shell`: в `dumpsys connectivity`
  `UIDs: [2000-2000]`, `ping` работает; другие UID в VPN не входят;
- режим denylist без выбранных приложений: `UIDs` охватывают все приложения;
- после «Отключить»: `state=off`, `bytes=0`, VPN-сеть исчезла.

IP-адрес сервера, содержимое конфигурации и сертификаты в отчёт/README не
включены. Подробные выдержки — в `docs/VERIFICATION.md`. Проверка на реальном
ARM-телефоне не выполнялась: доступного
устройства не было. ARM-библиотеки собраны тем же исходником и упакованы в APK.

## Установка

1. Скачайте `My-OpenVPN-1.1.apk` из релиза.
2. Разрешите установку из неизвестного источника.
3. При первом подключении подтвердите запрос Android на VPN.
4. Разрешите уведомления (Android 13+).

```powershell
adb install -r My-OpenVPN-1.1.apk
```

Ключ подписи хранится вне репозитория:

```text
%LOCALAPPDATA%\myopenvpn-keys\myopenvpn-release.keystore
alias: myopenvpn
storepass/keypass: myopenvpn
```

Сохраните ключ: без него нельзя обновить установленную версию.

## Использование

- «Импорт .ovpn» или «Вставить текст». QR-сканер не встроен: отсканируйте QR
  сторонним приложением и вставьте текст.
- Нажмите на профиль, чтобы сделать его активным.
- «Подключить» → при необходимости введите логин/пароль и/или пароль ключа.
- «Раздельное туннелирование» — общие правила для всех профилей.
  В режиме «только выбранные» нужно отметить хотя бы одно приложение, иначе
  подключение отменяется.
- «Журнал движка» показывает этапы TLS/подключения. Он хранится только в
  памяти процесса.

## Ограничения

- Поддерживаются **inline-сертификаты**. Профили со ссылками на внешние файлы
  (`ca file.crt`, `auth-user-pass file`) отклоняются с понятной ошибкой.
- Нет QR-сканера, импорта из буфера по URL, менеджера ключей Android Keystore.
- Нет always-on VPN, kill switch, IPv6-маршрутизации сверх того, что присылает
  сервер, split-DNS и тонкой настройки переподключения.
- Некоторые опции `.ovpn` OpenVPN 3 игнорирует (`persist-key`, `persist-tun`,
  `data-ciphers` в старом формате). Это видно в журнале как «Unsupported option
  (ignored)» и не мешает стандартным конфигам.
- В режиме allowlist само приложение My OpenVPN не входит в VPN, если его не
  отметить; это влияет только на heartbeat, не на туннель.
- Приложение не предназначено для Google Play: `QUERY_ALL_PACKAGES` и
  `specialUse` foreground service требуют отдельного обоснования.
- Нет аналитики, трекеров и облачных сервисов.

## Сборка

Требуются локальные инструменты:

- SDK: `C:\Users\i.lednev\android-tools\sdk` (build-tools 34, platform 34);
- JDK: `C:\Users\i.lednev\android-tools\jdk`;
- для пересборки native: NDK 30.0.16248370, CMake 3.31.6, SWIG 4.x.

```powershell
cd "C:\Users\i.lednev\Documents\Проект по умолчанию\my-open-vpn"
powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1
.\tools\verify.ps1
```

Готовый APK: `my-open-vpn.apk`. Для тестового debuggable APK:

```powershell
.\build.ps1 -Debuggable
```

Linux-вариант для CI: `./build-linux.sh` или `./build-linux.sh --debug`
(нужны `ANDROID_SDK_ROOT`, build-tools 34, platform 34, JDK 17).

Native-библиотеки уже лежат в `android/jniLibs/`. Пересборка из закреплённых
исходников:

```powershell
.\native\build-native.ps1 -Abi arm64-v8a
.\native\build-native.ps1 -Abi armeabi-v7a
.\native\build-native.ps1 -Abi x86_64
```

Подробности и версии исходников — `native/README.md`.

## Структура

```text
my-open-vpn/
  android/
    AndroidManifest.xml
    java/com/myopenvpn/app/
      MainActivity.java        профили, импорт, подключение, журнал
      SplitTunnelActivity.java глобальные правила приложений
      HeartbeatActivity.java   настройки heartbeat
      MyVpnService.java        foreground VpnService
      MyOpenVpn3Client.java    OpenVPN 3 JNI + TUN/маршруты/per-app
      ProfileStore.java        профили (отдельное хранилище)
      AppRules.java            глобальные правила (отдельное хранилище)
      OvpnConfig.java          разбор .ovpn
      Heartbeat.java           UDP/HTTP JSON
      EngineLog.java           журнал движка
      VpnState.java            состояние UI/сервиса
      Ui.java                  программный UI без AndroidX
    java/net/openvpn/ovpn3/    SWIG-биндинги OpenVPN 3
    jniLibs/                   libovpn3.so (arm64-v8a, armeabi-v7a, x86_64)
    res/
  native/                      сборка native и версии исходников
  tools/heartbeat_receiver.py  пример LAN-приёмника
  tools/OvpnParserTest.java
  tools/verify.ps1
  build.ps1 / build-linux.sh
  publish.ps1
```

## Лицензия и компоненты

Код приложения распространяется по GPL-2.0 (`LICENSE`). Native-движок включает
OpenVPN 3 Core Library (MPL-2.0 OR AGPL-3.0), OpenSSL, lzo, lz4, fmt, asio и
SWIG-биндинги; точные версии и attribution — в `NOTICE` и `native/README.md`.
Исходники приложения публикуются в репозитории, исходники native-зависимостей
доступны по закреплённым upstream-коммитам и собираются скриптом.
