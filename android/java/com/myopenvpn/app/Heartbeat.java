package com.myopenvpn.app;

import android.content.Context;
import android.content.pm.PackageManager;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.URL;
import java.nio.charset.Charset;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Enumeration;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Optional LAN heartbeat for a router. Payload is plain JSON and deliberately
 * generic, because the router model is not known.
 */
public final class Heartbeat {
    private static final Charset UTF8 = Charset.forName("UTF-8");

    private Heartbeat() {
    }

    public static JSONObject buildPayload(Context c) throws Exception {
        JSONObject o = new JSONObject();
        o.put("app", "My OpenVPN");
        o.put("schema", 1);
        // Honesty flags: consumers must not treat this as a working tunnel.
        o.put("tunnel_implemented", true);

        o.put("state", VpnState.state(c));
        o.put("state_message", VpnState.message(c));
        o.put("vpn_active", VpnState.active(c));

        ProfileStore.Profile profile = ProfileStore.active(c);
        if (profile == null) {
            o.put("profile", JSONObject.NULL);
            o.put("server", JSONObject.NULL);
        } else {
            o.put("profile", profile.name);
            if (profile.isAwg()) {
                o.put("server", JSONObject.NULL);
            } else {
                OvpnConfig cfg = profile.parsed();
                JSONObject server = new JSONObject();
                server.put("host", cfg.remoteHost);
                server.put("port", cfg.remotePort);
                server.put("proto", cfg.proto);
                server.put("dev", cfg.dev);
                o.put("server", server);
            }
        }
        boolean awg = profile != null && profile.isAwg();
        o.put("engine", awg ? "amneziawg" : "openvpn3");
        o.put("engine_human", awg ? "AmneziaWG" : "OpenVPN 3");

        String mode = AppRules.mode(c);
        o.put("split_mode", mode);
        o.put("split_mode_human", AppRules.MODE_DENY.equals(mode)
                ? "all_except_selected" : "only_selected");

        PackageManager pm = c.getPackageManager();
        JSONArray apps = new JSONArray();
        for (String pkg : AppRules.selected(c)) {
            JSONObject a = new JSONObject();
            a.put("package", pkg);
            String label = pkg;
            try {
                CharSequence cs = pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0));
                if (cs != null && cs.length() > 0) {
                    label = cs.toString();
                }
            } catch (Throwable ignored) {
            }
            a.put("label", label);
            apps.put(a);
        }
        o.put("selected_apps", apps);
        o.put("selected_count", apps.length());

        o.put("phone_ip", phoneIp());
        o.put("vpn_address", VpnState.tunAddress(c));
        o.put("transport", awg
                ? "AmneziaWG (WireGuard, obfuscated)"
                : "OpenVPN 3 (TLS, encrypted)");

        long now = System.currentTimeMillis();
        o.put("timestamp_ms", now);
        SimpleDateFormat fmt = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US);
        fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        o.put("timestamp", fmt.format(new Date(now)));
        return o;
    }

    /** Sends one heartbeat synchronously. Must be called off the UI thread. */
    public static String send(Context c) throws Exception {
        HeartbeatConfig cfg = HeartbeatConfig.load(c);
        if (cfg.host == null || cfg.host.trim().isEmpty()) {
            throw new Exception("не задан адрес роутера");
        }
        if (cfg.port < 1 || cfg.port > 65535) {
            throw new Exception("неверный порт " + cfg.port);
        }
        String json = buildPayload(c).toString();
        byte[] bytes = json.getBytes(UTF8);
        if (HeartbeatConfig.PROTO_HTTP.equals(cfg.protocol)) {
            return sendHttp(cfg, bytes);
        }
        return sendUdp(cfg, bytes);
    }

    private static String sendUdp(HeartbeatConfig cfg, byte[] bytes) throws Exception {
        DatagramSocket socket = new DatagramSocket();
        try {
            socket.setSoTimeout(3000);
            InetAddress address = InetAddress.getByName(cfg.host.trim());
            DatagramPacket packet = new DatagramPacket(bytes, bytes.length, address, cfg.port);
            socket.send(packet);
            return "UDP-пакет отправлен на " + cfg.host + ":" + cfg.port
                    + " (" + bytes.length + " байт; подтверждения у UDP нет)";
        } finally {
            socket.close();
        }
    }

    private static String sendHttp(HeartbeatConfig cfg, byte[] bytes) throws Exception {
        String path = cfg.path == null ? "" : cfg.path.trim();
        if (path.isEmpty()) {
            path = "/vpn-status";
        }
        if (!path.startsWith("/")) {
            path = "/" + path;
        }
        URL url = new URL("http://" + cfg.host.trim() + ":" + cfg.port + path);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        try {
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(4000);
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            conn.setRequestProperty("User-Agent", "MyOpenVPN-heartbeat/1.0");
            OutputStream out = conn.getOutputStream();
            try {
                out.write(bytes);
                out.flush();
            } finally {
                out.close();
            }
            int code = conn.getResponseCode();
            String body = readSmall(code >= 400 ? conn.getErrorStream() : conn.getInputStream(), 300);
            String suffix = body.isEmpty() ? "" : (" · " + body);
            if (code >= 200 && code < 300) {
                return "HTTP " + code + " OK" + suffix;
            }
            return "HTTP " + code + suffix;
        } finally {
            conn.disconnect();
        }
    }

    private static String readSmall(InputStream in, int max) {
        if (in == null) {
            return "";
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[256];
            int n;
            while ((n = in.read(buf)) > 0 && out.size() < max) {
                out.write(buf, 0, Math.min(n, max - out.size()));
            }
            return new String(out.toByteArray(), UTF8).trim();
        } catch (Exception e) {
            return "";
        } finally {
            try {
                in.close();
            } catch (Exception ignored) {
            }
        }
    }

    /** Best-effort LAN IPv4 of the phone (wlan0 is preferred). */
    public static String phoneIp() {
        String fallback = "";
        try {
            Enumeration<NetworkInterface> ifaces = NetworkInterface.getNetworkInterfaces();
            while (ifaces != null && ifaces.hasMoreElements()) {
                NetworkInterface ni = ifaces.nextElement();
                if (!ni.isUp() || ni.isLoopback()) {
                    continue;
                }
                for (InterfaceAddress ia : ni.getInterfaceAddresses()) {
                    InetAddress addr = ia.getAddress();
                    if (!(addr instanceof Inet4Address) || addr.isLoopbackAddress()) {
                        continue;
                    }
                    if (!addr.isSiteLocalAddress()) {
                        continue;
                    }
                    String ip = addr.getHostAddress();
                    if (ni.getName() != null && ni.getName().startsWith("wlan")) {
                        return ip;
                    }
                    if (fallback.isEmpty()) {
                        fallback = ip;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }
}
