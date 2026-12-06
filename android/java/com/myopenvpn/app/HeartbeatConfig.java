package com.myopenvpn.app;

import android.content.Context;
import android.content.SharedPreferences;

/** Router heartbeat configuration. Generic, because the router model is unknown. */
public final class HeartbeatConfig {
    public static final String PROTO_UDP = "udp";
    public static final String PROTO_HTTP = "http";

    public boolean enabled;
    public String protocol = PROTO_UDP;
    public String host = "192.168.1.1";
    public int port = 9999;
    public String path = "/vpn-status";
    public int intervalSec = 30;

    private static final String PREFS = "heartbeat_config";

    private HeartbeatConfig() {
    }

    public static HeartbeatConfig load(Context c) {
        HeartbeatConfig cfg = new HeartbeatConfig();
        SharedPreferences p = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        cfg.enabled = p.getBoolean("enabled", false);
        String proto = p.getString("protocol", PROTO_UDP);
        cfg.protocol = PROTO_HTTP.equals(proto) ? PROTO_HTTP : PROTO_UDP;
        cfg.host = p.getString("host", cfg.host);
        cfg.port = p.getInt("port", cfg.port);
        cfg.path = p.getString("path", cfg.path);
        cfg.intervalSec = p.getInt("interval", cfg.intervalSec);
        if (cfg.intervalSec < 5) {
            cfg.intervalSec = 5;
        }
        return cfg;
    }

    public void save(Context c) {
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean("enabled", enabled)
                .putString("protocol", protocol)
                .putString("host", host)
                .putInt("port", port)
                .putString("path", path)
                .putInt("interval", intervalSec)
                .apply();
    }

    public String endpoint() {
        if (PROTO_HTTP.equals(protocol)) {
            String p = path == null || path.trim().isEmpty() ? "/vpn-status" : path.trim();
            if (!p.startsWith("/")) {
                p = "/" + p;
            }
            return "http://" + host + ":" + port + p;
        }
        return "udp://" + host + ":" + port;
    }

    public String summary() {
        if (!enabled) {
            return "Выключен";
        }
        return endpoint() + " · каждые " + intervalSec + " с";
    }
}
