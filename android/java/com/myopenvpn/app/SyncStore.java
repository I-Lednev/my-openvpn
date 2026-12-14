package com.myopenvpn.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/** Token and server settings for optional config sync. */
public final class SyncStore {
    private static final String PREFS = "sync_prefs";
    private static final String KEY_SERVER = "server_url";
    private static final String KEY_USER = "username";
    private static final String KEY_TOKEN = "token";
    private static final String KEY_EXPIRES = "token_expires";

    private SyncStore() {
    }

    private static SharedPreferences p(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String server(Context c) {
        String value = p(c).getString(KEY_SERVER, SyncClient.DEFAULT_SERVER);
        return value == null || value.isEmpty() ? SyncClient.DEFAULT_SERVER : value;
    }

    public static void setServer(Context c, String server) {
        p(c).edit().putString(KEY_SERVER, server == null ? "" : server.trim()).apply();
    }

    public static String username(Context c) {
        return p(c).getString(KEY_USER, "");
    }

    public static String token(Context c) {
        return p(c).getString(KEY_TOKEN, "");
    }

    public static long expiresAt(Context c) {
        return p(c).getLong(KEY_EXPIRES, 0L);
    }

    public static void setSession(Context c, String server, String username,
                                  String token, String expiresAtIso) {
        p(c).edit()
                .putString(KEY_SERVER, server == null ? "" : server.trim())
                .putString(KEY_USER, username == null ? "" : username)
                .putString(KEY_TOKEN, token == null ? "" : token)
                .putLong(KEY_EXPIRES, parseIso(expiresAtIso))
                .apply();
    }

    public static boolean loggedIn(Context c) {
        String token = token(c);
        if (token.isEmpty()) {
            return false;
        }
        long expires = expiresAt(c);
        if (expires > 0 && expires <= System.currentTimeMillis()) {
            clear(c);
            return false;
        }
        return true;
    }

    public static void clear(Context c) {
        p(c).edit()
                .remove(KEY_USER)
                .remove(KEY_TOKEN)
                .remove(KEY_EXPIRES)
                .apply();
    }

    private static long parseIso(String iso) {
        if (iso == null || iso.isEmpty()) {
            return 0L;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        try {
            Date date = fmt.parse(iso);
            return date == null ? 0L : date.getTime();
        } catch (ParseException e) {
            return 0L;
        }
    }
}
