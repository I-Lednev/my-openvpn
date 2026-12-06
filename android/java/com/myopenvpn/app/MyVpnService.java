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
import android.os.ParcelFileDescriptor;

import java.io.FileInputStream;
import java.util.Set;

/**
 * VpnService scaffold.
 *
 * HONEST SCOPE: this service creates a real Android TUN interface and applies
 * real per-app allow/disallow rules, but it does NOT contain an OpenVPN
 * implementation. No packet is encrypted, decrypted or forwarded. To avoid
 * breaking the phone's internet access, only the 10.8.0.0/24 route is added;
 * no default route is captured. See README.
 */
public class MyVpnService extends VpnService {
    public static final String ACTION_CONNECT = "com.myopenvpn.app.action.CONNECT";
    public static final String ACTION_DISCONNECT = "com.myopenvpn.app.action.DISCONNECT";

    private static final String CHANNEL_ID = "vpn_status";
    private static final int NOTIFICATION_ID = 41;

    private volatile ParcelFileDescriptor tun;
    private volatile boolean running;
    private Thread pumpThread;
    private Thread heartbeatThread;
    private long packetCount;
    private String currentProfile = "";

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_DISCONNECT.equals(action)) {
            stopVpn("Отключено пользователем", true);
            return START_NOT_STICKY;
        }
        startVpn();
        return START_NOT_STICKY;
    }

    private void createChannel() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "Состояние VPN", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("Постоянное уведомление о состоянии VPN-интерфейса");
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private void startVpn() {
        if (running) {
            return;
        }
        // Must be foreground immediately: the activity uses startForegroundService().
        try {
            startForegroundCompat(buildNotification(
                    "My OpenVPN", "Подготовка VPN-интерфейса…", true));
        } catch (Throwable t) {
            VpnState.set(this, VpnState.ERROR,
                    "Не удалось запустить foreground-сервис: " + t.getClass().getSimpleName(), "");
            stopSelf();
            return;
        }

        ProfileStore.Profile profile = ProfileStore.active(this);
        if (profile == null) {
            fail("Нет активного профиля. Импортируйте .ovpn и выберите его.", "");
            return;
        }
        currentProfile = profile.name;

        String mode = AppRules.mode(this);
        Set<String> selected = AppRules.selected(this);
        if (AppRules.MODE_ALLOW.equals(mode) && selected.isEmpty()) {
            fail("Режим «только выбранные», но ни одно приложение не отмечено. "
                    + "Подключение отменено, чтобы не направить весь трафик в VPN.", profile.name);
            return;
        }

        VpnState.set(this, VpnState.CONNECTING, "Создание VPN-интерфейса…", profile.name);
        startForegroundCompat(buildNotification(
                "Подключение…",
                profile.name + " · " + profile.parsed().serverSummary(),
                true));

        int applied = 0;
        int skipped = 0;
        try {
            Builder b = new Builder();
            b.setSession("My OpenVPN");
            b.setMtu(1500);
            b.addAddress("10.8.0.2", 32);
            // Deliberately no default route: there is no tunnel implementation.
            // Capturing all traffic would break internet access while connected.
            b.addRoute("10.8.0.0", 24);
            b.setBlocking(true);

            if (AppRules.MODE_ALLOW.equals(mode)) {
                for (String pkg : selected) {
                    try {
                        b.addAllowedApplication(pkg);
                        applied++;
                    } catch (Exception e) {
                        skipped++;
                    }
                }
                if (applied == 0) {
                    fail("Ни одно из выбранных приложений не установлено. "
                            + "Проверьте список в разделе «Раздельное туннелирование».", profile.name);
                    return;
                }
            } else {
                for (String pkg : selected) {
                    try {
                        b.addDisallowedApplication(pkg);
                        applied++;
                    } catch (Exception e) {
                        skipped++;
                    }
                }
            }

            ParcelFileDescriptor fd = b.establish();
            if (fd == null) {
                fail("Система не выдала VPN-интерфейс (establish() вернул null).", profile.name);
                return;
            }
            tun = fd;
            running = true;
            packetCount = 0;
            VpnState.setPackets(this, 0);

            String split = AppRules.MODE_ALLOW.equals(mode)
                    ? "только " + applied + " выбранных"
                    : "все, кроме " + applied + " выбранных";
            if (skipped > 0) {
                split += ", пропущено " + skipped;
            }
            VpnState.set(this, VpnState.ON,
                    "Интерфейс создан. Правила: " + split
                            + ". Шифрованного туннеля нет (каркас).",
                    profile.name);
            startForegroundCompat(buildNotification(
                    "VPN-интерфейс активен",
                    profile.name + " · " + split + " · туннель не реализован",
                    true));

            startPump(fd);
            startHeartbeat();
        } catch (SecurityException se) {
            fail("Нет разрешения Android на VPN. Подключитесь заново и подтвердите запрос.", profile.name);
        } catch (Throwable t) {
            fail("Не удалось создать VPN-интерфейс: " + t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : " — " + t.getMessage()), profile.name);
        }
    }

    private void startPump(final ParcelFileDescriptor fd) {
        pumpThread = new Thread(new Runnable() {
            @Override
            public void run() {
                byte[] buf = new byte[32767];
                try {
                    FileInputStream in = new FileInputStream(fd.getFileDescriptor());
                    while (running) {
                        int n = in.read(buf);
                        if (n < 0) {
                            break;
                        }
                        packetCount++;
                        if ((packetCount & 0x3F) == 0) {
                            VpnState.setPackets(MyVpnService.this, packetCount);
                        }
                    }
                } catch (Throwable ignored) {
                    // Closing the descriptor from stopVpn() is the normal exit path.
                }
            }
        }, "vpn-pump");
        pumpThread.start();
    }

    private void startHeartbeat() {
        final HeartbeatConfig cfg = HeartbeatConfig.load(this);
        if (!cfg.enabled) {
            return;
        }
        heartbeatThread = new Thread(new Runnable() {
            @Override
            public void run() {
                while (running) {
                    try {
                        String result = Heartbeat.send(MyVpnService.this);
                        saveHeartbeatResult("OK: " + result);
                    } catch (Throwable t) {
                        saveHeartbeatResult("Ошибка: " + t.getClass().getSimpleName()
                                + (t.getMessage() == null ? "" : " — " + t.getMessage()));
                    }
                    if (!running) {
                        break;
                    }
                    try {
                        Thread.sleep(Math.max(5, cfg.intervalSec) * 1000L);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
            }
        }, "vpn-heartbeat");
        heartbeatThread.start();
    }

    private void saveHeartbeatResult(String text) {
        SharedPreferences p = getSharedPreferences("heartbeat_config", MODE_PRIVATE);
        p.edit()
                .putString("last_result", text)
                .putLong("last_time", System.currentTimeMillis())
                .apply();
    }

    private void stopVpn(String message, boolean sendFinalHeartbeat) {
        boolean wasRunning = running;
        running = false;
        ParcelFileDescriptor fd = tun;
        tun = null;
        if (fd != null) {
            try {
                fd.close();
            } catch (Throwable ignored) {
            }
        }
        if (pumpThread != null) {
            pumpThread.interrupt();
            pumpThread = null;
        }
        if (heartbeatThread != null) {
            heartbeatThread.interrupt();
            heartbeatThread = null;
        }

        String profile = currentProfile;
        if (profile == null || profile.isEmpty()) {
            profile = VpnState.profile(this);
        }
        if (wasRunning || VpnState.active(this)) {
            VpnState.set(this, VpnState.OFF, message, profile);
        }

        // Best-effort final state report after the state has become "off".
        if (sendFinalHeartbeat && HeartbeatConfig.load(this).enabled) {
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

    private void fail(String message, String profile) {
        running = false;
        ParcelFileDescriptor fd = tun;
        tun = null;
        if (fd != null) {
            try {
                fd.close();
            } catch (Throwable ignored) {
            }
        }
        VpnState.set(this, VpnState.ERROR, message, profile);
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
                .setContentTitle(title)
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

    @Override
    public void onRevoke() {
        stopVpn("VPN отключён системой или другим VPN-приложением", true);
        super.onRevoke();
    }

    @Override
    public void onDestroy() {
        running = false;
        ParcelFileDescriptor fd = tun;
        tun = null;
        if (fd != null) {
            try {
                fd.close();
            } catch (Throwable ignored) {
            }
        }
        if (pumpThread != null) {
            pumpThread.interrupt();
            pumpThread = null;
        }
        if (heartbeatThread != null) {
            heartbeatThread.interrupt();
            heartbeatThread = null;
        }
        String state = VpnState.state(this);
        if (VpnState.ON.equals(state) || VpnState.CONNECTING.equals(state)) {
            VpnState.set(this, VpnState.OFF, "VPN-сервис остановлен системой", VpnState.profile(this));
        }
        super.onDestroy();
    }
}
