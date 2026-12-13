package com.myopenvpn.app;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import org.amnezia.awg.backend.GoBackend;
import org.amnezia.awg.backend.StatusCallback;
import org.amnezia.awg.backend.Tunnel;
import org.amnezia.awg.config.Config;

import java.io.BufferedReader;
import java.io.StringReader;
import java.util.Set;

/**
 * 1.3: второй движок — AmneziaWG 3.1.
 *
 * <p>Используется официальная библиотека amnezia-vpn/awg-android (tunnel module,
 * Apache-2.0) и amneziawg-go v3.1. Она понимает параметры AmneziaWG 3.1:
 * HeaderProtectionKey, ContentPaddingAddition, диапазоны таймеров, I1–I5 и т. д.
 * Активным может быть только один туннель: OpenVPN или AmneziaWG.</p>
 */
public final class AwgEngine {
    private static final String TAG = "MyOpenVPN/AWG";
    private static final String TUNNEL_NAME = "myopenvpn";

    private static GoBackend backend;
    private static Tunnel tunnel;
    private static Context appContext;
    private static int session;
    private static volatile boolean handshake;

    private AwgEngine() {
    }

    public static String validate(String config) {
        if (config == null || config.trim().length() < 10) {
            return "Конфиг слишком короткий.";
        }
        String lower = config.toLowerCase(java.util.Locale.ROOT);
        if (!lower.contains("[interface]") || !lower.contains("[peer]")) {
            return "Это не похоже на AmneziaWG-конфиг: нужны секции [Interface] и [Peer].";
        }
        try {
            Config.parse(new BufferedReader(new StringReader(config)));
            return null;
        } catch (Throwable t) {
            return "AmneziaWG: " + (t.getMessage() == null ? t.toString() : t.getMessage());
        }
    }

    /**
     * Переносит глобальные правила раздельного туннелирования в конфиг AWG:
     * библиотека сама вызывает addAllowedApplication/addDisallowedApplication.
     */
    private static String applyAppRules(Context c, String config) {
        Set<String> selected = AppRules.selected(c);
        if (selected.isEmpty()) {
            return config;
        }
        String key = AppRules.MODE_DENY.equals(AppRules.mode(c))
                ? "ExcludedApplications" : "IncludedApplications";
        StringBuilder sb = new StringBuilder();
        boolean injected = false;
        String[] lines = config.split("\\r?\\n", -1);
        for (String line : lines) {
            sb.append(line).append('\n');
            if (!injected && line.trim().equalsIgnoreCase("[Interface]")) {
                sb.append(key).append(" = ");
                boolean first = true;
                for (String pkg : selected) {
                    if (!first) {
                        sb.append(", ");
                    }
                    sb.append(pkg);
                    first = false;
                }
                sb.append('\n');
                injected = true;
            }
        }
        return sb.toString();
    }

    private static boolean supportedAbi() {
        for (String abi : Build.SUPPORTED_ABIS) {
            if ("arm64-v8a".equals(abi) || "armeabi-v7a".equals(abi)
                    || "x86_64".equals(abi)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Поднимает туннель. Вызывать только из фонового потока: метод блокируется
     * на время создания TUN и запуска Go-бэкенда.
     */
    public static synchronized void connect(Context ctx, ProfileStore.Profile p,
                                            final Runnable onState) throws Exception {
        if (!supportedAbi()) {
            throw new IllegalStateException(
                    "AmneziaWG в этой сборке поддерживает arm64-v8a, armeabi-v7a и x86_64.");
        }
        disconnect();
        final Context app = ctx.getApplicationContext();
        appContext = app;
        final String name = p.name == null ? "AmneziaWG" : p.name;
        Config cfg = Config.parse(new BufferedReader(new StringReader(
                applyAppRules(app, p.config))));

        final int mySession = ++session;
        GoBackend b;
        try {
            b = new GoBackend(app);
        } catch (LinkageError | RuntimeException e) {
            throw new IllegalStateException(
                    "Не удалось загрузить нативный модуль AmneziaWG для этой архитектуры.", e);
        }
        backend = b;
        b.setStatusCallback(new StatusCallback() {
            @Override
            public void onStatusChanged(boolean connected) {
                if (mySession != session || !connected) {
                    return;
                }
                handshake = true;
                VpnState.set(app, VpnState.ON, "AmneziaWG подключён", name);
                if (onState != null) {
                    try {
                        onState.run();
                    } catch (Throwable ignored) {
                    }
                }
            }
        });
        tunnel = new Tunnel() {
            @Override
            public String getName() {
                return TUNNEL_NAME;
            }

            @Override
            public void onStateChange(Tunnel.State state) {
                if (mySession != session) {
                    return;
                }
                if (state == Tunnel.State.UP) {
                    handshake = false;
                    VpnState.set(app, VpnState.CONNECTING,
                            "AmneziaWG: ожидание handshake…", name);
                    AwgKeepAliveService.start(app);
                } else {
                    handshake = false;
                    VpnState.set(app, VpnState.OFF, "Отключено", name);
                    AwgKeepAliveService.stop(app);
                }
                if (onState != null) {
                    try {
                        onState.run();
                    } catch (Throwable ignored) {
                    }
                }
            }
        };
        Tunnel.State result = b.setState(tunnel, Tunnel.State.UP, cfg);
        if (result != Tunnel.State.UP) {
            throw new IllegalStateException("AmneziaWG не перешёл в состояние UP: " + result);
        }
        Thread watchdog = new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    Thread.sleep(25000);
                } catch (InterruptedException ignored) {
                    return;
                }
                if (mySession == session && !handshake) {
                    VpnState.set(app, VpnState.CONNECTING,
                            "AmneziaWG: handshake не получен за 25 с — проверьте endpoint и параметры.",
                            name);
                }
            }
        }, "awg-handshake-watch");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    public static synchronized void disconnect() {
        disconnect(true);
    }

    public static synchronized void disconnect(boolean stopKeepAlive) {
        session++;
        handshake = false;
        GoBackend b = backend;
        Tunnel t = tunnel;
        backend = null;
        tunnel = null;
        if (b != null) {
            try {
                b.setStatusCallback(null);
            } catch (Throwable ignored) {
            }
            if (t != null) {
                try {
                    b.setState(t, Tunnel.State.DOWN, null);
                } catch (Throwable e) {
                    Log.w(TAG, "down: " + e);
                }
            }
        }
        if (appContext != null) {
            VpnState.set(appContext, VpnState.OFF, "Отключено", VpnState.profile(appContext));
            if (stopKeepAlive) {
                AwgKeepAliveService.stop(appContext);
            }
        }
    }

    public static synchronized boolean isActive() {
        return backend != null;
    }

    public static boolean handshakeDone() {
        return handshake;
    }
}
