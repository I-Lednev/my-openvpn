package com.myopenvpn.app;

import android.content.Context;
import android.content.SharedPreferences;

/** Настройка автопереподключения: раз в час, чтобы туннель не зависал. */
public final class ReconnectConfig {
    private static final String PREFS = "reconnect_config";
    private static final String KEY_ENABLED = "enabled";
    public static final long INTERVAL_MS = 60L * 60L * 1000L;

    private ReconnectConfig() {
    }

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static boolean enabled(Context c) {
        return p(c).getBoolean(KEY_ENABLED, true);
    }

    public static void setEnabled(Context c, boolean v) {
        p(c).edit().putBoolean(KEY_ENABLED, v).apply();
    }

    public static String summary(Context c) {
        return enabled(c) ? "Раз в час · включено" : "Выключено";
    }
}
