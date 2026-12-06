package com.myopenvpn.app;

/** Credentials for one connection attempt. Never persisted to disk. */
public final class VpnCredentials {
    public final String username;
    public final String password;
    public final String keyPassword;

    public VpnCredentials(String username, String password, String keyPassword) {
        this.username = username;
        this.password = password;
        this.keyPassword = keyPassword;
    }

    public boolean hasUserPass() {
        return username != null && !username.isEmpty();
    }

    public boolean hasKeyPassword() {
        return keyPassword != null && !keyPassword.isEmpty();
    }
}
