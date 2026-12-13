package com.myopenvpn.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * Keeps the process (and therefore the AmneziaWG VpnService from the library)
 * in the foreground while an AWG tunnel is up, and provides the usual
 * "Отключить" notification action.
 */
public final class AwgKeepAliveService extends Service {
    public static final String ACTION_START = "com.myopenvpn.app.action.AWG_START";
    public static final String ACTION_STOP = "com.myopenvpn.app.action.AWG_STOP";

    private static final String CHANNEL_ID = "vpn_status";
    private static final int NOTIFICATION_ID = 42;

    public static void start(Context c) {
        if (c == null) {
            return;
        }
        try {
            Intent i = new Intent(c, AwgKeepAliveService.class).setAction(ACTION_START);
            if (Build.VERSION.SDK_INT >= 26) {
                c.startForegroundService(i);
            } else {
                c.startService(i);
            }
        } catch (Throwable ignored) {
            // If the OS refuses a background start, the tunnel itself still runs.
        }
    }

    public static void stop(Context c) {
        if (c == null) {
            return;
        }
        try {
            c.startService(new Intent(c, AwgKeepAliveService.class).setAction(ACTION_STOP));
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        createChannel();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? ACTION_START : intent.getAction();
        if (ACTION_STOP.equals(action)) {
            AwgEngine.disconnect(false);
            VpnState.set(this, VpnState.OFF, "Отключено", VpnState.profile(this));
            try {
                stopForeground(STOP_FOREGROUND_REMOVE);
            } catch (Throwable ignored) {
            }
            stopSelf();
            return START_NOT_STICKY;
        }
        try {
            Notification n = buildNotification();
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTIFICATION_ID, n);
            }
        } catch (Throwable t) {
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT < 26) {
            return;
        }
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (nm == null) {
            return;
        }
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, "Статус VPN", NotificationManager.IMPORTANCE_LOW);
        ch.setDescription("Подключение и состояние VPN-туннеля");
        ch.setShowBadge(false);
        nm.createNotificationChannel(ch);
    }

    private Notification buildNotification() {
        Intent open = new Intent(this, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent content = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stop = new Intent(this, AwgKeepAliveService.class).setAction(ACTION_STOP);
        PendingIntent stopPi = PendingIntent.getService(this, 3, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        ProfileStore.Profile active = ProfileStore.active(this);
        String profile = active == null ? "" : active.name;
        Notification.Builder b = new Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("My OpenVPN — AmneziaWG")
                .setContentText(profile.isEmpty() ? "Туннель активен" : "Туннель активен · " + profile)
                .setStyle(new Notification.BigTextStyle().bigText(
                        (profile.isEmpty() ? "" : "Профиль: " + profile + "\n") + "Движок: AmneziaWG"))
                .setContentIntent(content)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setCategory(Notification.CATEGORY_SERVICE);
        b.addAction(new Notification.Action.Builder(
                android.R.drawable.ic_menu_close_clear_cancel, "Отключить", stopPi).build());
        return b.build();
    }
}
