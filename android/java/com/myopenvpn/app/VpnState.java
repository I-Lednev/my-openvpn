package com.myopenvpn.app;

import android.content.Context;
import android.content.SharedPreferences;

/** Shared VPN state between the service and the UI. */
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
    private static final String KEY_PACKETS = "packets";

    private VpnState() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static void set(Context c, String state, String message, String profile) {
        SharedPreferences.Editor e = prefs(c).edit();
        e.putString(KEY_STATE, state);
        e.putString(KEY_MESSAGE, message == null ? "" : message);
        e.putString(KEY_PROFILE, profile == null ? "" : profile);
        if (ON.equals(state)) {
            long old = prefs(c).getLong(KEY_SINCE, 0L);
            if (old == 0L) {
                e.putLong(KEY_SINCE, System.currentTimeMillis());
            }
        } else {
            e.putLong(KEY_SINCE, 0L);
        }
        e.apply();
    }

    public static void setPackets(Context c, long packets) {
        prefs(c).edit().putLong(KEY_PACKETS, packets).apply();
    }

    public static String state(Context c) {
        String s = prefs(c).getString(KEY_STATE, OFF);
        if (s == null) {
            return OFF;
        }
        return s;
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

    public static long packets(Context c) {
        return prefs(c).getLong(KEY_PACKETS, 0L);
    }

    public static boolean active(Context c) {
        String s = state(c);
        return ON.equals(s) || CONNECTING.equals(s);
    }
}
