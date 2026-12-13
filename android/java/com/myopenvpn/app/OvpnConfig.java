package com.myopenvpn.app;

import java.util.Locale;

/**
 * Minimal parser for OpenVPN client configuration files.
 * It does not implement the OpenVPN protocol; it only extracts the fields
 * that are useful for the profile list, notifications and heartbeat.
 */
public final class OvpnConfig {
    public String remoteHost = "";
    public String remotePort = "";
    public String proto = "";
    public String dev = "";
    public String cipher = "";
    public boolean authUserPass = false;
    public boolean hasCa = false;
    public boolean hasCert = false;
    public boolean hasKey = false;
    public boolean hasTlsAuth = false;
    public boolean hasTlsCrypt = false;
    public boolean hasConnectionBlock = false;
    public boolean keyEncrypted = false;
    public boolean externalFiles = false;
    public int remoteCount = 0;

    private OvpnConfig() {
    }

    public static OvpnConfig parse(String text) {
        OvpnConfig cfg = new OvpnConfig();
        if (text == null) {
            return cfg;
        }
        String block = "";
        String[] lines = text.split("\\r?\\n");
        for (String raw : lines) {
            String line = raw.trim();
            if (line.isEmpty()) {
                continue;
            }
            if (line.startsWith("<") && line.endsWith(">") && line.length() > 2) {
                String tag = line.substring(1, line.length() - 1).trim().toLowerCase(Locale.ROOT);
                if (tag.startsWith("/")) {
                    block = "";
                } else if ("connection".equals(tag)) {
                    // <connection> is a structural block; remote lines inside it
                    // must still be parsed, unlike inline certificates.
                    cfg.hasConnectionBlock = true;
                    block = "";
                } else {
                    block = tag;
                    if (tag.startsWith("ca")) {
                        cfg.hasCa = true;
                    } else if (tag.startsWith("cert")) {
                        cfg.hasCert = true;
                    } else if (tag.startsWith("key")) {
                        cfg.hasKey = true;
                    } else if (tag.startsWith("tls-auth")) {
                        cfg.hasTlsAuth = true;
                    } else if (tag.startsWith("tls-crypt")) {
                        cfg.hasTlsCrypt = true;
                    }
                }
                continue;
            }
            if (!block.isEmpty()) {
                if (block.startsWith("key") && line.contains("ENCRYPTED")) {
                    cfg.keyEncrypted = true;
                }
                continue;
            }
            if (line.startsWith("#") || line.startsWith(";")) {
                continue;
            }
            String[] parts = line.split("\\s+");
            if (parts.length == 0) {
                continue;
            }
            String key = parts[0].toLowerCase(Locale.ROOT);
            if ("remote".equals(key) && parts.length >= 2) {
                cfg.remoteHost = parts[1];
                cfg.remotePort = "1194";
                if (parts.length >= 3 && parts[2].matches("\\d+")) {
                    cfg.remotePort = parts[2];
                    if (parts.length >= 4) {
                        cfg.proto = normalizeProto(parts[3]);
                    }
                } else if (parts.length >= 3) {
                    cfg.proto = normalizeProto(parts[2]);
                }
                cfg.remoteCount++;
            } else if ("proto".equals(key) && parts.length >= 2) {
                String value = normalizeProto(parts[1]);
                // remote <host> <port> <proto> is more specific than global proto,
                // but a tcp/udp mismatch usually means split configs; keep last explicit.
                if (!value.isEmpty()) {
                    cfg.proto = value;
                }
            } else if ("dev".equals(key) && parts.length >= 2) {
                cfg.dev = parts[1];
            } else if ("cipher".equals(key) && parts.length >= 2) {
                cfg.cipher = parts[1];
            } else if ("auth-user-pass".equals(key)) {
                cfg.authUserPass = true;
                if (parts.length >= 2) {
                    cfg.externalFiles = true;
                }
            } else if (("ca".equals(key) || "cert".equals(key) || "key".equals(key)
                    || "tls-auth".equals(key) || "tls-crypt".equals(key) || "tls-crypt-v2".equals(key))
                    && parts.length >= 2) {
                cfg.externalFiles = true;
            } else if ("connection".equals(key)) {
                cfg.hasConnectionBlock = true;
            }
            if (key.startsWith("<connection") || line.toLowerCase(Locale.ROOT).startsWith("<connection")) {
                cfg.hasConnectionBlock = true;
            }
        }
        if (cfg.remotePort.isEmpty()) {
            cfg.remotePort = "1194";
        }
        return cfg;
    }

    private static String normalizeProto(String value) {
        if (value == null) {
            return "";
        }
        String v = value.toLowerCase(Locale.ROOT);
        if (v.startsWith("udp")) {
            return "UDP";
        }
        if (v.startsWith("tcp")) {
            return "TCP";
        }
        return "";
    }

    /** Returns an error message for obviously invalid input, or null when it looks like an .ovpn file. */
    public static String validate(String text) {
        if (text == null || text.trim().length() < 10) {
            return "Конфиг пустой или слишком короткий.";
        }
        OvpnConfig cfg = parse(text);
        if (cfg.remoteHost.isEmpty()) {
            return "Не найдена строка remote <сервер> <порт>. Это не похоже на клиентский .ovpn.";
        }
        return null;
    }

    public String serverSummary() {
        if (remoteHost.isEmpty()) {
            return "Сервер не определён";
        }
        StringBuilder sb = new StringBuilder();
        sb.append(remoteHost);
        if (!remotePort.isEmpty()) {
            sb.append(':').append(remotePort);
        }
        if (!proto.isEmpty()) {
            sb.append(" · ").append(proto);
        }
        if (!dev.isEmpty()) {
            sb.append(" · ").append(dev);
        }
        if (remoteCount > 1) {
            sb.append(" · +").append(remoteCount - 1).append(" remote");
        }
        return sb.toString();
    }

    public boolean needsUserPass() {
        return authUserPass;
    }

    public boolean needsKeyPassword() {
        return keyEncrypted;
    }

    public String inlineSummary() {
        StringBuilder sb = new StringBuilder();
        if (hasCa) {
            sb.append("CA ");
        }
        if (hasCert) {
            sb.append("cert ");
        }
        if (hasKey) {
            sb.append("key ");
        }
        if (hasTlsAuth || hasTlsCrypt) {
            sb.append("tls ");
        }
        if (authUserPass) {
            sb.append("логин/пароль ");
        }
        return sb.toString().trim();
    }

    public static String suggestName(String fileName) {
        if (fileName == null) {
            return "Конфиг";
        }
        String name = fileName.trim();
        int slash = Math.max(name.lastIndexOf('/'), name.lastIndexOf('\\'));
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".ovpn")) {
            name = name.substring(0, name.length() - 5);
        } else if (lower.endsWith(".conf")) {
            name = name.substring(0, name.length() - 5);
        }
        if (name.trim().isEmpty()) {
            return "Конфиг";
        }
        return name.trim();
    }
}
