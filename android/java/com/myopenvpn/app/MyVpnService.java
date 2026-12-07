package com.myopenvpn.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ServiceInfo;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

/**
 * Foreground VpnService backed by the real OpenVPN 3 engine.
 * "Connected" is set only from the engine's CONNECTED event after the TLS
 * handshake and TUN establishment; there is no synthetic connected state.
 */
public class MyVpnService extends VpnService {
    public static final String ACTION_CONNECT = "com.myopenvpn.app.action.CONNECT";
    public static final String ACTION_DISCONNECT = "com.myopenvpn.app.action.DISCONNECT";

    public static final String EXTRA_USERNAME = "com.myopenvpn.app.extra.USERNAME";
    public static final String EXTRA_PASSWORD = "com.myopenvpn.app.extra.PASSWORD";
    public static final String EXTRA_KEY_PASSWORD = "com.myopenvpn.app.extra.KEY_PASSWORD";

    private static final String CHANNEL_ID = "vpn_status";
    private static final int NOTIFICATION_ID = 41;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private volatile MyOpenVpn3Client client;
    private volatile boolean stopping;
    private volatile boolean sessionActive;
    private volatile long sessionSeq;
    private Thread engineThread;
    private Thread trafficThread;
    private String currentProfile = "";
    private volatile boolean pendingReconnect;
    private ProfileStore.Profile savedProfile;
    private VpnCredentials savedCredentials;
    private final Runnable reconnectTask = new Runnable() {
        @Override
        public void run() {
            autoReconnect();
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_DISCONNECT.equals(action)) {
            stopTunnel("Отключено пользователем", true);
            return START_NOT_STICKY;
        }
        startTunnel(intent);
        return START_NOT_STICKY;
    }

    public VpnService.Builder newTunBuilder() {
        return new Builder();
    }

    public boolean isStopping() {
        return stopping;
    }

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "Состояние VPN", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("Постоянное уведомление о состоянии VPN-туннеля");
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private void startTunnel(Intent intent) {
        if (pendingReconnect) {
            EngineLog.append("Connect ignored: auto-reconnect pending");
            return;
        }
        if (sessionActive) {
            EngineLog.append("Connect ignored: session already active");
            return;
        }
        sessionActive = true;
        stopping = false;
        final long seq = ++sessionSeq;

        try {
            startForegroundCompat(buildNotification("Подготовка…", "Запуск OpenVPN 3", true));
        } catch (Throwable t) {
            sessionActive = false;
            VpnState.set(this, VpnState.ERROR,
                    "Не удалось запустить foreground-сервис: " + t.getClass().getSimpleName(), "");
            stopSelf();
            return;
        }

        ProfileStore.Profile profile = ProfileStore.active(this);
        if (profile == null) {
            engineFailure("Нет активного профиля. Импортируйте .ovpn и выберите профиль.");
            return;
        }
        currentProfile = profile.name;

        if (AppRules.MODE_ALLOW.equals(AppRules.mode(this)) && AppRules.selected(this).isEmpty()) {
            engineFailure("Режим «только выбранные», но ни одно приложение не отмечено. "
                    + "Подключение отменено, чтобы не направить весь трафик в VPN.");
            return;
        }

        VpnCredentials credentials = readCredentials(intent);
        savedProfile = profile;
        savedCredentials = credentials;
        VpnState.set(this, VpnState.CONNECTING, "Инициализация OpenVPN 3…", profile.name);
        EngineLog.append("=== Connect: " + profile.name + " ===");
        startEngine(seq, profile, credentials);
    }

    /** Запуск движка для профиля; используется и при автопереподключении. */
    private void startEngine(final long seq, final ProfileStore.Profile profile,
                             final VpnCredentials credentials) {
        final String config = profile.config;
        final String profileName = profile.name;
        engineThread = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    MyOpenVpn3Client c = new MyOpenVpn3Client(
                            MyVpnService.this, profileName, config, credentials);
                    client = c;
                    try {
                        if (!c.prepare()) {
                            if (!stopping) {
                                engineFailure(c.getPrepareError());
                            }
                            return;
                        }
                        if (stopping) {
                            return;
                        }
                        c.runSession();
                    } finally {
                        if (client == c) {
                            client = null;
                        }
                    }
                } catch (Throwable t) {
                    if (!stopping) {
                        engineFailure("OpenVPN 3 engine load/start: " + t.getClass().getSimpleName()
                                + (t.getMessage() == null ? "" : ": " + t.getMessage()));
                    }
                }
            }
        }, "openvpn3-engine");
        engineThread.start();
    }

    /** Перезапуск того же профиля с теми же данными без остановки службы. */
    private void restartTunnel() {
        if (stopping) {
            return;
        }
        ProfileStore.Profile profile = savedProfile;
        VpnCredentials credentials = savedCredentials;
        if (profile == null) {
            engineFailure("Нет профиля для переподключения");
            return;
        }
        sessionActive = true;
        stopping = false;
        final long seq = ++sessionSeq;
        VpnState.set(this, VpnState.CONNECTING, "Переподключение…", currentProfile);
        updateNotification("Переподключение…", currentProfile + " · автопереподключение");
        EngineLog.append("=== Auto-reconnect: " + profile.name + " ===");
        startEngine(seq, profile, credentials);
    }

    /** Таймер раз в час: мягко перезапускаем туннель. */
    private void autoReconnect() {
        if (stopping || !sessionActive) {
            return;
        }
        if (!ReconnectConfig.enabled(this)) {
            return;
        }
        if (!VpnState.ON.equals(VpnState.state(this))) {
            return;
        }
        EngineLog.append("Auto-reconnect: 60 минут истекли");
        VpnState.set(this, VpnState.CONNECTING, "Переподключение…", currentProfile);
        updateNotification("Переподключение…", currentProfile);
        pendingReconnect = true;
        MyOpenVpn3Client c = client;
        if (c == null) {
            pendingReconnect = false;
            restartTunnel();
            return;
        }
        try {
            c.stop();
        } catch (Throwable ignored) {
        }
        // если движок не пришлёт finished — не запускаем второй движок,
        // иначе старый колбэк может остановить новый туннель
        mainHandler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (pendingReconnect && !stopping) {
                    pendingReconnect = false;
                    engineFailure("Автопереподключение: движок не завершился");
                }
            }
        }, 15000);
    }

    private void scheduleAutoReconnect() {
        mainHandler.removeCallbacks(reconnectTask);
        if (ReconnectConfig.enabled(this)) {
            mainHandler.postDelayed(reconnectTask, ReconnectConfig.INTERVAL_MS);
            EngineLog.append("Auto-reconnect: следующий через 60 минут");
        } else {
            EngineLog.append("Auto-reconnect: выключено");
        }
    }

    private VpnCredentials readCredentials(Intent intent) {
        if (intent == null) {
            return null;
        }
        String user = intent.getStringExtra(EXTRA_USERNAME);
        String pass = intent.getStringExtra(EXTRA_PASSWORD);
        String key = intent.getStringExtra(EXTRA_KEY_PASSWORD);
        if ((user == null || user.isEmpty()) && (key == null || key.isEmpty())) {
            return null;
        }
        return new VpnCredentials(user, pass, key);
    }

    /* ---------- callbacks from the engine thread / main thread ---------- */

    public void engineConnected(String info) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (stopping) {
                    return;
                }
                VpnState.set(MyVpnService.this, VpnState.ON, "TLS-туннель установлен", currentProfile);
                EngineLog.append("STATE: CONNECTED");
                updateNotification("Подключено", currentProfile + " · трафик шифруется");
                startTrafficPolling();
                scheduleAutoReconnect();
            }
        });
    }

    public void engineStage(String name, String info) {
        final String stage = name == null ? "" : name;
        final String detail = info == null ? "" : info;
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (stopping) {
                    return;
                }
                String current = VpnState.state(MyVpnService.this);
                if (VpnState.ON.equals(current)) {
                    if ("RECONNECTING".equals(stage) || "CONNECTION_TIMEOUT".equals(stage)) {
                        VpnState.set(MyVpnService.this, VpnState.CONNECTING,
                                "Переподключение: " + stage, currentProfile);
                        updateNotification("Переподключение…", currentProfile);
                    }
                    return;
                }
                String human = stageText(stage);
                String message = human + (detail.isEmpty() ? "" : " · " + detail);
                VpnState.set(MyVpnService.this, VpnState.CONNECTING, message, currentProfile);
                updateNotification("Подключение…", human);
            }
        });
    }

    public void engineHint(String line) {
        final String text = line == null ? "" : line.trim();
        if (text.isEmpty()) {
            return;
        }
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (stopping || VpnState.ON.equals(VpnState.state(MyVpnService.this))) {
                    return;
                }
                VpnState.set(MyVpnService.this, VpnState.CONNECTING,
                        text.length() > 220 ? text.substring(0, 220) + "…" : text, currentProfile);
            }
        });
    }

    public void engineTunEstablished(final String address) {
        VpnState.setTunAddress(this, address);
        EngineLog.append("TUN address: " + address);
    }

    public void engineTraffic(final long bytesIn, final long bytesOut, final long packets) {
        VpnState.setTraffic(this, bytesIn, bytesOut, packets);
    }

    public void engineFailure(final String message) {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (stopping) {
                    return;
                }
                stopping = true;
                sessionActive = false;
                EngineLog.append("FAILURE: " + message);
                VpnState.set(MyVpnService.this, VpnState.ERROR, message, currentProfile);
                MyOpenVpn3Client c = client;
                if (c != null) {
                    try {
                        c.stop();
                    } catch (Throwable ignored) {
                    }
                }
                try {
                    stopForeground(STOP_FOREGROUND_REMOVE);
                } catch (Throwable ignored) {
                }
                NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
                if (nm != null) {
                    nm.notify(NOTIFICATION_ID, buildNotification("Ошибка VPN", message, false));
                }
                stopSelf();
            }
        });
    }

    public void engineFinished() {
        mainHandler.post(new Runnable() {
            @Override
            public void run() {
                if (pendingReconnect) {
                    pendingReconnect = false;
                    sessionActive = false;
                    EngineLog.append("Auto-reconnect: engine stopped, restarting");
                    mainHandler.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            restartTunnel();
                        }
                    }, 1000);
                    return;
                }
                if (stopping) {
                    return;
                }
                stopping = true;
                sessionActive = false;
                VpnState.set(MyVpnService.this, VpnState.OFF,
                        "Соединение завершено движком", currentProfile);
                EngineLog.append("STATE: session finished");
                try {
                    stopForeground(STOP_FOREGROUND_REMOVE);
                } catch (Throwable ignored) {
                }
                stopSelf();
            }
        });
    }

    private void startTrafficPolling() {
        if (trafficThread != null && trafficThread.isAlive()) {
            return;
        }
        final long seq = sessionSeq;
        trafficThread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (!stopping && seq == sessionSeq) {
                    MyOpenVpn3Client c = client;
                    if (c == null) {
                        break;
                    }
                    c.pollTraffic();
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
            }
        }, "openvpn3-traffic");
        trafficThread.start();
    }

    private String stageText(String name) {
        switch (name) {
            case "RESOLVE":
                return "DNS-резолвинг сервера";
            case "TCP_CONNECT":
                return "TCP-соединение";
            case "UDP_CONNECT":
                return "UDP-соединение";
            case "TLS_CONNECT":
                return "TLS-рукопожатие";
            case "AUTH":
                return "Аутентификация";
            case "GET_CONFIG":
            case "PUSH_REQUEST":
                return "Получение конфигурации сервера";
            case "RECONNECTING":
                return "Переподключение";
            case "CONNECTION_TIMEOUT":
                return "Таймаут соединения";
            case "DISCONNECTED":
                return "Соединение закрыто";
            default:
                return name;
        }
    }

    /* ---------- stop / lifecycle ---------- */

    private void stopTunnel(String message, boolean finalHeartbeat) {
        mainHandler.removeCallbacks(reconnectTask);
        pendingReconnect = false;
        stopping = true;
        sessionActive = false;
        MyOpenVpn3Client c = client;
        if (c != null) {
            try {
                c.stop();
            } catch (Throwable ignored) {
            }
        }
        VpnState.set(this, VpnState.OFF, message, currentProfile);
        EngineLog.append("Stop: " + message);
        if (finalHeartbeat && HeartbeatConfig.load(this).enabled) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        saveHeartbeatResult("OK (final): " + Heartbeat.send(MyVpnService.this));
                    } catch (Throwable t) {
                        saveHeartbeatResult("Ошибка (final): " + t.getClass().getSimpleName());
                    }
                }
            }, "vpn-heartbeat-final").start();
        }
        try {
            stopForeground(STOP_FOREGROUND_REMOVE);
        } catch (Throwable ignored) {
        }
        stopSelf();
    }

    private void saveHeartbeatResult(String text) {
        SharedPreferences p = getSharedPreferences("heartbeat_config", MODE_PRIVATE);
        p.edit().putString("last_result", text)
                .putLong("last_time", System.currentTimeMillis()).apply();
    }

    @Override
    public void onRevoke() {
        stopTunnel("VPN отключён системой или другим VPN-приложением", true);
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        mainHandler.removeCallbacks(reconnectTask);
        pendingReconnect = false;
        stopping = true;
        sessionActive = false;
        MyOpenVpn3Client c = client;
        if (c != null) {
            try {
                c.stop();
            } catch (Throwable ignored) {
            }
        }
        if (trafficThread != null) {
            trafficThread.interrupt();
            trafficThread = null;
        }
        if (engineThread != null) {
            engineThread.interrupt();
            engineThread = null;
        }
        String state = VpnState.state(this);
        if (VpnState.ON.equals(state) || VpnState.CONNECTING.equals(state)) {
            VpnState.set(this, VpnState.OFF, "VPN-сервис остановлен", currentProfile);
        }
        super.onDestroy();
    }

    /* ---------- notification ---------- */

    private void updateNotification(String title, String text) {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTIFICATION_ID, buildNotification(title, text, true));
        }
    }

    private Notification buildNotification(String title, String text, boolean ongoing) {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stop = new Intent(this, MyVpnService.class).setAction(ACTION_DISCONNECT);
        PendingIntent stopPi = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("My OpenVPN · " + title)
                .setContentText(text)
                .setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(content)
                .setOngoing(ongoing)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE);
        if (ongoing) {
            b.addAction(new Notification.Action.Builder(
                    android.R.drawable.ic_menu_close_clear_cancel, "Отключить", stopPi).build());
        }
        return b.build();
    }

    private void startForegroundCompat(Notification n) {
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else {
            startForeground(NOTIFICATION_ID, n);
        }
    }
}
