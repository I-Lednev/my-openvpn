package com.myopenvpn.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Global split-tunneling rules. Deliberately stored separately from profiles:
 * importing, renaming or deleting a profile cannot reset them.
 */
public final class AppRules {
    public static final String MODE_ALLOW = "allow"; // only selected apps use VPN
    public static final String MODE_DENY = "deny";   // all except selected apps

    private static final String PREFS = "split_rules_global";
    private static final String KEY_MODE = "mode";
    private static final String KEY_SELECTED = "selected_packages";
    private static final Object LOCK = new Object();

    private AppRules() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String mode(Context c) {
        String m = prefs(c).getString(KEY_MODE, MODE_ALLOW);
        return MODE_DENY.equals(m) ? MODE_DENY : MODE_ALLOW;
    }

    public static void setMode(Context c, String mode) {
        prefs(c).edit().putString(KEY_MODE, MODE_DENY.equals(mode) ? MODE_DENY : MODE_ALLOW).apply();
    }

    public static Set<String> selected(Context c) {
        Set<String> out = new LinkedHashSet<>();
        synchronized (LOCK) {
            String raw = prefs(c).getString(KEY_SELECTED, "");
            if (raw == null || raw.isEmpty()) {
                return out;
            }
            try {
                JSONArray arr = new JSONArray(raw);
                for (int i = 0; i < arr.length(); i++) {
                    String pkg = arr.optString(i, "");
                    if (!pkg.isEmpty()) {
                        out.add(pkg);
                    }
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    public static boolean isSelected(Context c, String pkg) {
        return selected(c).contains(pkg);
    }

    public static void setSelected(Context c, String pkg, boolean on) {
        synchronized (LOCK) {
            Set<String> set = selected(c);
            if (on) {
                set.add(pkg);
            } else {
                set.remove(pkg);
            }
            save(c, set);
        }
    }

    public static void addAll(Context c, Collection<String> packages) {
        synchronized (LOCK) {
            Set<String> set = selected(c);
            set.addAll(packages);
            save(c, set);
        }
    }

    public static void removeAll(Context c, Collection<String> packages) {
        synchronized (LOCK) {
            Set<String> set = selected(c);
            set.removeAll(packages);
            save(c, set);
        }
    }

    public static void clear(Context c) {
        synchronized (LOCK) {
            save(c, new LinkedHashSet<String>());
        }
    }

    private static void save(Context c, Set<String> set) {
        JSONArray arr = new JSONArray();
        for (String s : set) {
            arr.put(s);
        }
        prefs(c).edit().putString(KEY_SELECTED, arr.toString()).apply();
    }

    public static String summary(Context c) {
        int n = selected(c).size();
        String word = pluralApps(n);
        if (MODE_DENY.equals(mode(c))) {
            return "Все приложения, кроме выбранных · " + n + " " + word;
        }
        return "Только выбранные приложения · " + n + " " + word;
    }

    public static String pluralApps(int n) {
        int mod100 = n % 100;
        int mod10 = n % 10;
        if (mod100 >= 11 && mod100 <= 14) {
            return "приложений";
        }
        if (mod10 == 1) {
            return "приложение";
        }
        if (mod10 >= 2 && mod10 <= 4) {
            return "приложения";
        }
        return "приложений";
    }
}
