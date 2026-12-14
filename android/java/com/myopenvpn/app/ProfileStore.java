package com.myopenvpn.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Profile storage in SharedPreferences. The raw .ovpn text is stored as-is,
 * so importing or deleting a profile never touches the global app rules.
 */
public final class ProfileStore {
    private static final String PREFS = "ovpn_profiles";
    private static final String KEY_LIST = "profiles";
    private static final String KEY_ACTIVE = "active_id";
    private static final Object LOCK = new Object();

    public static final class Profile {
        public final String id;
        public String name;
        public String config;
        public long added;
        public String type;
        public String remoteId;

        Profile(String id, String name, String config, long added, String type,
                String remoteId) {
            this.id = id;
            this.name = name;
            this.config = config;
            this.added = added;
            this.type = type == null || type.isEmpty() ? detectType(config) : type;
            this.remoteId = remoteId == null ? "" : remoteId;
        }

        public boolean isAwg() {
            return "awg".equals(type);
        }

        public OvpnConfig parsed() {
            return OvpnConfig.parse(config);
        }
    }

    public static String detectType(String config) {
        String s = config == null ? "" : config.toLowerCase(Locale.ROOT);
        if (s.contains("[interface]") && s.contains("[peer]")) {
            return "awg";
        }
        return "ovpn";
    }

    private ProfileStore() {
    }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static List<Profile> list(Context c) {
        synchronized (LOCK) {
            return readList(prefs(c));
        }
    }

    private static List<Profile> readList(SharedPreferences p) {
        List<Profile> out = new ArrayList<>();
        String raw = p.getString(KEY_LIST, "");
        if (raw == null || raw.isEmpty()) {
            return out;
        }
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                String id = o.optString("id", "");
                String name = o.optString("name", "");
                String config = o.optString("config", "");
                if (id.isEmpty() || config.isEmpty()) {
                    continue;
                }
                out.add(new Profile(id, name, config, o.optLong("added", 0L),
                        o.optString("type", ""), o.optString("remote_id", "")));
            }
        } catch (Exception ignored) {
        }
        return out;
    }

    private static void writeList(SharedPreferences p, List<Profile> list) {
        JSONArray arr = new JSONArray();
        for (Profile pr : list) {
            JSONObject o = new JSONObject();
            try {
                o.put("id", pr.id);
                o.put("name", pr.name);
                o.put("config", pr.config);
                o.put("type", pr.type);
                o.put("remote_id", pr.remoteId);
                o.put("added", pr.added);
                arr.put(o);
            } catch (Exception ignored) {
            }
        }
        p.edit().putString(KEY_LIST, arr.toString()).apply();
    }

    public static Profile get(Context c, String id) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        for (Profile p : list(c)) {
            if (id.equals(p.id)) {
                return p;
            }
        }
        return null;
    }

    public static Profile active(Context c) {
        return get(c, activeId(c));
    }

    public static String activeId(Context c) {
        return prefs(c).getString(KEY_ACTIVE, "");
    }

    public static void setActive(Context c, String id) {
        prefs(c).edit().putString(KEY_ACTIVE, id == null ? "" : id).apply();
    }

    public static Profile add(Context c, String name, String config) {
        synchronized (LOCK) {
            SharedPreferences p = prefs(c);
            List<Profile> list = readList(p);
            String id = UUID.randomUUID().toString();
            String unique = uniqueName(list, name);
            Profile pr = new Profile(id, unique, config, System.currentTimeMillis(), "", "");
            list.add(pr);
            writeList(p, list);
            if (activeId(c).isEmpty()) {
                setActive(c, id);
            }
            return pr;
        }
    }

    public static Profile findByRemoteId(Context c, String remoteId) {
        if (remoteId == null || remoteId.isEmpty()) {
            return null;
        }
        for (Profile p : list(c)) {
            if (remoteId.equals(p.remoteId)) {
                return p;
            }
        }
        return null;
    }

    public static void setRemoteId(Context c, String id, String remoteId) {
        synchronized (LOCK) {
            SharedPreferences p = prefs(c);
            List<Profile> list = readList(p);
            for (Profile pr : list) {
                if (pr.id.equals(id)) {
                    pr.remoteId = remoteId == null ? "" : remoteId;
                }
            }
            writeList(p, list);
        }
    }

    public static void clearRemoteId(Context c, String remoteId) {
        if (remoteId == null || remoteId.isEmpty()) {
            return;
        }
        synchronized (LOCK) {
            SharedPreferences p = prefs(c);
            List<Profile> list = readList(p);
            for (Profile pr : list) {
                if (remoteId.equals(pr.remoteId)) {
                    pr.remoteId = "";
                }
            }
            writeList(p, list);
        }
    }

    public static Profile upsertFromRemote(Context c, String remoteId, String name,
                                           String type, String config) {
        synchronized (LOCK) {
            SharedPreferences p = prefs(c);
            List<Profile> list = readList(p);
            for (Profile pr : list) {
                if (remoteId != null && remoteId.equals(pr.remoteId)) {
                    boolean nameTaken = false;
                    for (Profile other : list) {
                        if (!other.id.equals(pr.id)
                                && other.name.equalsIgnoreCase(name)) {
                            nameTaken = true;
                            break;
                        }
                    }
                    if (!nameTaken) {
                        pr.name = name;
                    }
                    pr.type = type == null || type.isEmpty() ? detectType(config) : type;
                    pr.config = config;
                    writeList(p, list);
                    return pr;
                }
            }
            String id = UUID.randomUUID().toString();
            String unique = uniqueName(list, name);
            Profile pr = new Profile(id, unique, config, System.currentTimeMillis(),
                    type, remoteId);
            list.add(pr);
            writeList(p, list);
            if (activeId(c).isEmpty()) {
                setActive(c, id);
            }
            return pr;
        }
    }

    public static void rename(Context c, String id, String name) {
        synchronized (LOCK) {
            SharedPreferences p = prefs(c);
            List<Profile> list = readList(p);
            for (Profile pr : list) {
                if (pr.id.equals(id)) {
                    pr.name = name;
                }
            }
            writeList(p, list);
        }
    }

    public static void delete(Context c, String id) {
        synchronized (LOCK) {
            SharedPreferences p = prefs(c);
            List<Profile> list = readList(p);
            List<Profile> kept = new ArrayList<>();
            for (Profile pr : list) {
                if (!pr.id.equals(id)) {
                    kept.add(pr);
                }
            }
            writeList(p, kept);
            if (id.equals(activeId(c))) {
                setActive(c, kept.isEmpty() ? "" : kept.get(0).id);
            }
        }
    }

    public static String uniqueName(List<Profile> list, String wanted) {
        String base = wanted == null ? "" : wanted.trim();
        if (base.isEmpty()) {
            base = "Конфиг";
        }
        boolean used = true;
        String candidate = base;
        int n = 2;
        while (used) {
            used = false;
            for (Profile pr : list) {
                if (pr.name.equalsIgnoreCase(candidate)) {
                    used = true;
                    break;
                }
            }
            if (used) {
                candidate = base + " (" + n + ")";
                n++;
            }
        }
        return candidate;
    }

    public static String nextDefaultName(Context c) {
        return uniqueName(list(c), "Конфиг " + (list(c).size() + 1));
    }
}
