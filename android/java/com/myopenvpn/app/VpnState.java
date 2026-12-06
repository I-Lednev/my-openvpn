package com.myopenvpn.app;

import android.content.Context;
import android.content.SharedPreferences;

/** Shared VPN state between the engine service and the UI. */
public final class VpnState {
    public static final String OFF = "off";
    public static final String CONNECTING = "connecting";
    public static final String ON = "on";
    public static final String ERROR = "error";

    private static final String PREFS = "vpn_state";
    private static final String KEY_STATE = "state";
    private static final String KEY_MESSAGE = "message";
    private static final String KEY_PROFILE = "profile";
    private static final String KEY_SINCE = "since";
    private static final String KEY_BYTES_IN = "bytes_in";
    private static final String KEY_BYTES_OUT = "bytes_out";
    private static final String KEY_PACKETS = "packets";
    private static final String KEY_TUN = "tun_address";

    private VpnState() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static void set(Context c, String state, String message, String profile) {
        SharedPreferences p = prefs(c);
        String oldState = p.getString(KEY_STATE, OFF);
        long oldSince = p.getLong(KEY_SINCE, 0L);
        SharedPreferences.Editor e = p.edit();
        e.putString(KEY_STATE, state);
        e.putString(KEY_MESSAGE, message == null ? "" : message);
        e.putString(KEY_PROFILE, profile == null ? "" : profile);
        boolean keepSince = (ON.equals(state) || (CONNECTING.equals(state) && ON.equals(oldState)))
                && oldSince > 0;
        if (ON.equals(state) && oldSince == 0L) {
            e.putLong(KEY_SINCE, System.currentTimeMillis());
        } else if (!keepSince) {
            e.putLong(KEY_SINCE, 0L);
        }
        if (!ON.equals(state) && !CONNECTING.equals(state)) {
            e.putLong(KEY_BYTES_IN, 0L);
            e.putLong(KEY_BYTES_OUT, 0L);
            e.putLong(KEY_PACKETS, 0L);
            e.putString(KEY_TUN, "");
        }
        e.apply();
    }

    public static void setTraffic(Context c, long bytesIn, long bytesOut, long packets) {
        prefs(c).edit()
                .putLong(KEY_BYTES_IN, bytesIn)
                .putLong(KEY_BYTES_OUT, bytesOut)
                .putLong(KEY_PACKETS, packets)
                .apply();
    }

    public static void setTunAddress(Context c, String address) {
        prefs(c).edit().putString(KEY_TUN, address == null ? "" : address).apply();
    }

    public static String state(Context c) {
        String s = prefs(c).getString(KEY_STATE, OFF);
        return s == null ? OFF : s;
    }

    public static String message(Context c) {
        return prefs(c).getString(KEY_MESSAGE, "");
    }

    public static String profile(Context c) {
        return prefs(c).getString(KEY_PROFILE, "");
    }

    public static long since(Context c) {
        return prefs(c).getLong(KEY_SINCE, 0L);
    }

    public static long bytesIn(Context c) {
        return prefs(c).getLong(KEY_BYTES_IN, 0L);
    }

    public static long bytesOut(Context c) {
        return prefs(c).getLong(KEY_BYTES_OUT, 0L);
    }

    public static long packets(Context c) {
        return prefs(c).getLong(KEY_PACKETS, 0L);
    }

    public static String tunAddress(Context c) {
        return prefs(c).getString(KEY_TUN, "");
    }

    public static boolean active(Context c) {
        String s = state(c);
        return ON.equals(s) || CONNECTING.equals(s);
    }
}
