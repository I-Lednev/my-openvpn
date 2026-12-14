package com.myopenvpn.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.StandardCharsets;

import javax.net.ssl.HttpsURLConnection;

/** Minimal HTTPS client for the optional config sync API. */
public final class SyncClient {
    public static final String DEFAULT_SERVER = "https://chat.l-chat.ru/vpn-sync";
    private static final int TIMEOUT_MS = 15000;

    private SyncClient() {
    }

    public static final class SyncException extends Exception {
        public final int code;

        SyncException(int code, String message) {
            super(message);
            this.code = code;
        }
    }

    public static final class Session {
        public final String token;
        public final String expiresAt;

        Session(String token, String expiresAt) {
            this.token = token;
            this.expiresAt = expiresAt;
        }
    }

    public static final class RemoteConfig {
        public String id;
        public String name;
        public String type;
        public String content;
        public String updatedAt;
        public long size;
    }

    /** Validates and normalizes a server URL; HTTPS only. */
    public static String normalizeServer(String server) {
        String raw = server == null ? "" : server.trim();
        if (raw.isEmpty()) {
            throw new IllegalArgumentException("Укажите адрес сервера");
        }
        if (!raw.regionMatches(true, 0, "https://", 0, 8)) {
            throw new IllegalArgumentException("Адрес должен начинаться с https://");
        }
        URI uri;
        try {
            uri = new URI(raw);
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("Некорректный адрес сервера");
        }
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null
                || uri.getHost().isEmpty()) {
            throw new IllegalArgumentException("Некорректный адрес сервера");
        }
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null
                || uri.getRawFragment() != null) {
            throw new IllegalArgumentException("Адрес не должен содержать логин, query или fragment");
        }
        String path = uri.getRawPath() == null ? "" : uri.getRawPath();
        while (path.endsWith("/")) {
            path = path.substring(0, path.length() - 1);
        }
        String port = uri.getPort() == -1 ? "" : ":" + uri.getPort();
        return "https://" + uri.getHost() + port + path;
    }

    public static Session login(String server, String username, String password)
            throws IOException, SyncException {
        JSONObject body;
        try {
            body = new JSONObject().put("username", username).put("password", password);
        } catch (JSONException e) {
            throw new SyncException(0, "Не удалось сформировать запрос");
        }
        String text = request("POST", base(server) + "/api/login", null, body);
        JSONObject o = jsonObject(text);
        try {
            return new Session(o.getString("token"), o.optString("expires_at", ""));
        } catch (JSONException e) {
            throw new SyncException(0, "Некорректный ответ сервера");
        }
    }

    public static java.util.List<RemoteConfig> list(String server, String token)
            throws IOException, SyncException {
        String text = request("GET", base(server) + "/api/configs", token, null);
        java.util.List<RemoteConfig> out = new java.util.ArrayList<>();
        try {
            JSONArray arr = new JSONArray(text);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                RemoteConfig c = new RemoteConfig();
                c.id = o.optString("id", "");
                c.name = o.optString("name", "");
                c.type = o.optString("type", "");
                c.updatedAt = o.optString("updated_at", "");
                c.size = o.optLong("size", 0L);
                out.add(c);
            }
        } catch (JSONException e) {
            throw new SyncException(0, "Некорректный ответ сервера");
        }
        return out;
    }

    public static RemoteConfig download(String server, String token, String id)
            throws IOException, SyncException {
        String text = request("GET", base(server) + "/api/configs/" + id, token, null);
        JSONObject o = jsonObject(text);
        RemoteConfig c = new RemoteConfig();
        c.id = o.optString("id", "");
        c.name = o.optString("name", "");
        c.type = o.optString("type", "");
        c.content = o.optString("content", "");
        c.updatedAt = o.optString("updated_at", "");
        c.size = o.optLong("size", 0L);
        return c;
    }

    /**
     * Creates or updates a remote config. A PUT against a deleted id falls
     * back to POST and returns the new id, so a stale remoteId is re-linked.
     */
    public static String upload(String server, String token, String name, String type,
                                String content, String remoteId)
            throws IOException, SyncException {
        JSONObject body;
        try {
            body = new JSONObject().put("name", name).put("type", type).put("content", content);
        } catch (JSONException e) {
            throw new SyncException(0, "Не удалось сформировать запрос");
        }
        if (remoteId != null && !remoteId.isEmpty()) {
            try {
                request("PUT", base(server) + "/api/configs/" + remoteId, token, body);
                return remoteId;
            } catch (SyncException e) {
                if (e.code != 404) {
                    throw e;
                }
            }
        }
        String text = request("POST", base(server) + "/api/configs", token, body);
        try {
            return jsonObject(text).getString("id");
        } catch (JSONException e) {
            throw new SyncException(0, "Некорректный ответ сервера");
        }
    }

    public static void delete(String server, String token, String id)
            throws IOException, SyncException {
        request("DELETE", base(server) + "/api/configs/" + id, token, null);
    }

    public static void logout(String server, String token)
            throws IOException, SyncException {
        request("POST", base(server) + "/api/logout", token, new JSONObject());
    }

    private static String base(String server) {
        return normalizeServer(server);
    }

    private static JSONObject jsonObject(String text) throws SyncException {
        try {
            return new JSONObject(text);
        } catch (JSONException e) {
            throw new SyncException(0, "Некорректный ответ сервера");
        }
    }

    private static String request(String method, String url, String token, JSONObject body)
            throws IOException, SyncException {
        HttpsURLConnection conn = (HttpsURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(TIMEOUT_MS);
        conn.setReadTimeout(TIMEOUT_MS);
        conn.setRequestProperty("Accept", "application/json");
        if (token != null && !token.isEmpty()) {
            conn.setRequestProperty("Authorization", "Bearer " + token);
        }
        try {
            if (body != null) {
                byte[] bytes = body.toString().getBytes(StandardCharsets.UTF_8);
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                conn.setFixedLengthStreamingMode(bytes.length);
                OutputStream out = conn.getOutputStream();
                try {
                    out.write(bytes);
                } finally {
                    out.close();
                }
            }
            int status = conn.getResponseCode();
            InputStream in = status >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String text = readAll(in);
            if (status >= 400) {
                String message = text;
                try {
                    message = new JSONObject(text).optString("error", text);
                } catch (Throwable ignored) {
                }
                throw new SyncException(status, message);
            }
            return text;
        } finally {
            conn.disconnect();
        }
    }

    private static String readAll(InputStream in) throws IOException {
        if (in == null) {
            return "";
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            try {
                in.close();
            } catch (IOException ignored) {
            }
        }
    }
}
