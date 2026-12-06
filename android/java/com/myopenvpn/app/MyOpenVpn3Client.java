package com.myopenvpn.app;

import android.content.pm.PackageManager;
import android.net.IpPrefix;
import android.net.ProxyInfo;
import android.net.VpnService;
import android.os.Build;
import android.os.ParcelFileDescriptor;

import net.openvpn.ovpn3.ClientAPI_Config;
import net.openvpn.ovpn3.ClientAPI_EvalConfig;
import net.openvpn.ovpn3.ClientAPI_Event;
import net.openvpn.ovpn3.ClientAPI_ExternalPKICertRequest;
import net.openvpn.ovpn3.ClientAPI_ExternalPKISignRequest;
import net.openvpn.ovpn3.ClientAPI_LogInfo;
import net.openvpn.ovpn3.ClientAPI_OpenVPNClient;
import net.openvpn.ovpn3.ClientAPI_OpenVPNClientHelper;
import net.openvpn.ovpn3.ClientAPI_ProvideCreds;
import net.openvpn.ovpn3.ClientAPI_Status;
import net.openvpn.ovpn3.ClientAPI_StringVec;
import net.openvpn.ovpn3.ClientAPI_TransportStats;
import net.openvpn.ovpn3.DnsAddress;
import net.openvpn.ovpn3.DnsDomain;
import net.openvpn.ovpn3.DnsOptions;
import net.openvpn.ovpn3.DnsServer;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/**
 * OpenVPN 3 client bound to Android VpnService.
 *
 * The native core performs the real TLS handshake, authentication, encryption
 * and packet transport. This class only supplies the Android TUN descriptor,
 * routes/DNS, socket protection and the global per-app rules.
 */
public final class MyOpenVpn3Client extends ClientAPI_OpenVPNClient {
    static {
        System.loadLibrary("ovpn3");
    }

    private static final class Route {
        final String address;
        final int prefix;
        final boolean ipv6;

        Route(String address, int prefix, boolean ipv6) {
            this.address = address;
            this.prefix = prefix;
            this.ipv6 = ipv6;
        }
    }

    private final MyVpnService service;
    private final String profileName;
    private final String configText;
    private final VpnCredentials credentials;

    private ClientAPI_Config config;
    private String prepareError;
    private String builderError;

    private String localIp;
    private int localPrefix;
    private String localIp6;
    private int localPrefix6;
    private int mtu = 1500;
    private String remoteAddress = "";
    private String proxyHost = "";
    private int proxyPort;
    private final List<Route> routes = new ArrayList<>();
    private final List<Route> excludedRoutes = new ArrayList<>();
    private final List<String> dnsServers = new ArrayList<>();
    private final List<String> searchDomains = new ArrayList<>();

    public MyOpenVpn3Client(MyVpnService service, String profileName, String configText,
                           VpnCredentials credentials) {
        this.service = service;
        this.profileName = profileName;
        this.configText = configText;
        this.credentials = credentials;
    }

    public String getPrepareError() {
        return prepareError;
    }

    /** Parses/validates the profile with the real engine and prepares credentials. */
    public boolean prepare() {
        try {
            OvpnConfig profile = OvpnConfig.parse(configText);
            if (profile.externalFiles) {
                prepareError = "Профиль ссылается на внешние файлы (ca/cert/key/tls-auth или "
                        + "auth-user-pass <файл>). Android-версия принимает только inline-блоки "
                        + "<ca>, <cert>, <key>, <tls-crypt> и логин/пароль в диалоге.";
                return false;
            }
            if (profile.keyEncrypted
                    && (credentials == null || !credentials.hasKeyPassword())) {
                prepareError = "Приватный ключ зашифрован: нужен пароль ключа.";
                return false;
            }
            if (profile.needsUserPass()
                    && (credentials == null || !credentials.hasUserPass())) {
                prepareError = "Профиль использует auth-user-pass: нужны логин и пароль.";
                return false;
            }

            config = new ClientAPI_Config();
            config.setContent(configText);
            config.setTunPersist(false);
            config.setCompressionMode("asym");
            config.setInfo(true);
            config.setGuiVersion("MyOpenVPN/1.1 Android");
            config.setPlatformVersion("Android " + Build.VERSION.RELEASE
                    + " (API " + Build.VERSION.SDK_INT + ")");
            config.setAllowLocalLanAccess(false);
            config.setEnableRouteEmulation(false);
            config.setRetryOnAuthFailed(false);
            config.setAutologinSessions(false);
            config.setDco(false);
            config.setGoogleDnsFallback(false);
            if (credentials != null && credentials.hasKeyPassword()) {
                config.setPrivateKeyPassword(credentials.keyPassword);
            }

            ClientAPI_EvalConfig ec = eval_config(config);
            if (ec.getError()) {
                prepareError = "Движок OpenVPN 3 отклонил конфиг: " + ec.getMessage();
                return false;
            }
            if (ec.getExternalPki()) {
                prepareError = "Конфиг требует внешний PKI (сертификат из хранилища), "
                        + "эта сборка поддерживает только inline-сертификаты.";
                return false;
            }
            if (ec.getPrivateKeyPasswordRequired()
                    && (credentials == null || !credentials.hasKeyPassword())) {
                prepareError = "Движок требует пароль приватного ключа.";
                return false;
            }

            try {
                EngineLog.append("Engine: " + ClientAPI_OpenVPNClientHelper.platform());
            } catch (Throwable ignored) {
            }
            try {
                EngineLog.append("Engine: " + ClientAPI_OpenVPNClientHelper.copyright());
            } catch (Throwable ignored) {
            }
            EngineLog.append("Profile: " + profileName);
            EngineLog.append("EvalConfig: remote " + safe(ec.getRemoteHost()) + ":"
                    + safe(ec.getRemotePort()) + " " + safe(ec.getRemoteProto())
                    + ", autologin=" + ec.getAutologin()
                    + ", externalPki=" + ec.getExternalPki()
                    + ", keyPasswordRequired=" + ec.getPrivateKeyPasswordRequired());

            if (credentials != null && credentials.hasUserPass()) {
                ClientAPI_ProvideCreds pc = new ClientAPI_ProvideCreds();
                pc.setUsername(credentials.username);
                pc.setPassword(credentials.password == null ? "" : credentials.password);
                ClientAPI_Status st = provide_creds(pc);
                if (st.getError()) {
                    prepareError = "Движок отказался принять логин/пароль: "
                            + safe(st.getStatus()) + " " + safe(st.getMessage());
                    return false;
                }
            }
            return true;
        } catch (Throwable t) {
            prepareError = "Не удалось инициализировать OpenVPN 3: "
                    + t.getClass().getSimpleName() + ": " + safe(t.getMessage());
            return false;
        }
    }

    /** Blocking call; runs the real OpenVPN 3 session until stop/failure. */
    public void runSession() {
        ClientAPI_Status status;
        try {
            EngineLog.append("OpenVPN 3 connect() started");
            status = connect();
            EngineLog.append("OpenVPN 3 connect() returned: " + safe(status.getStatus())
                    + " " + safe(status.getMessage()));
        } catch (Throwable t) {
            if (!service.isStopping()) {
                service.engineFailure("Исключение движка OpenVPN 3: "
                        + t.getClass().getSimpleName() + ": " + safe(t.getMessage()));
            }
            return;
        }
        if (service.isStopping()) {
            return;
        }
        if (status.getError()) {
            StringBuilder msg = new StringBuilder("OpenVPN 3: ")
                    .append(safe(status.getStatus()));
            if (status.getMessage() != null && !status.getMessage().isEmpty()) {
                msg.append(" — ").append(status.getMessage());
            }
            if (builderError != null) {
                msg.append(" / ").append(builderError);
            }
            service.engineFailure(msg.toString());
        } else {
            service.engineFinished();
        }
    }

    public void pollTraffic() {
        try {
            ClientAPI_TransportStats stats = transport_stats();
            if (stats != null) {
                service.engineTraffic(stats.getBytesIn(), stats.getBytesOut(),
                        stats.getPacketsIn() + stats.getPacketsOut());
            }
        } catch (Throwable ignored) {
        }
    }

    @Override
    public void log(ClientAPI_LogInfo info) {
        if (info == null || info.getText() == null) {
            return;
        }
        String text = info.getText();
        if (text.length() > 4000) {
            text = text.substring(0, 4000) + "…";
        }
        EngineLog.append("OVPN: " + text);
        // Surface the real stage in the UI without inventing a "connected" state.
        for (String line : text.split("\\r?\\n")) {
            if (line.contains("TLS Error") || line.contains("AUTH_FAILED")
                    || line.contains("Cannot open") || line.contains("Options error")) {
                service.engineHint(line);
                break;
            }
        }
    }

    @Override
    public void event(ClientAPI_Event event) {
        if (event == null) {
            return;
        }
        String name = event.getName() == null ? "" : event.getName();
        String info = event.getInfo() == null ? "" : event.getInfo();
        EngineLog.append("EVENT " + name + (info.isEmpty() ? "" : ": " + info));
        if (event.getFatal()) {
            service.engineFailure("OpenVPN 3: " + name + (info.isEmpty() ? "" : " — " + info));
            return;
        }
        if ("CONNECTED".equals(name)) {
            service.engineConnected(info);
        } else if ("AUTH_FAILED".equals(name)) {
            service.engineFailure("Ошибка авторизации OpenVPN 3"
                    + (info.isEmpty() ? "" : ": " + info));
        } else if ("DISCONNECTED".equals(name)) {
            service.engineStage(name, info);
        } else {
            service.engineStage(name, info);
        }
    }

    @Override
    public boolean socket_protect(int socket, String remote, boolean ipv6) {
        boolean ok;
        try {
            ok = service.protect(socket);
        } catch (Throwable t) {
            ok = false;
        }
        EngineLog.append("socket_protect " + safe(remote) + " -> " + ok);
        return ok;
    }

    @Override
    public boolean tun_builder_new() {
        localIp = null;
        localIp6 = null;
        localPrefix = 0;
        localPrefix6 = 0;
        routes.clear();
        excludedRoutes.clear();
        dnsServers.clear();
        searchDomains.clear();
        mtu = 1500;
        return true;
    }

    @Override
    public boolean tun_builder_set_layer(int layer) {
        return layer == 3;
    }

    @Override
    public boolean tun_builder_set_remote_address(String address, boolean ipv6) {
        remoteAddress = address;
        return true;
    }

    @Override
    public boolean tun_builder_add_address(String address, int prefixLength, String gateway,
                                           boolean ipv6, boolean net30) {
        if (ipv6) {
            localIp6 = address;
            localPrefix6 = prefixLength;
        } else {
            localIp = address;
            localPrefix = prefixLength;
        }
        return true;
    }

    @Override
    public boolean tun_builder_set_route_metric_default(int metric) {
        return true;
    }

    @Override
    public boolean tun_builder_reroute_gw(boolean ipv4, boolean ipv6, long flags) {
        // The core asks for the default route (redirect-gateway). Honor it exactly;
        // excluded routes are passed to Builder.excludeRoute() on Android 13+.
        if (ipv4) {
            routes.add(new Route("0.0.0.0", 0, false));
        }
        if (ipv6) {
            routes.add(new Route("::", 0, true));
        }
        return true;
    }

    @Override
    public boolean tun_builder_add_route(String address, int prefixLength, int metric,
                                        boolean ipv6) {
        if ("remote_host".equals(address)) {
            return false;
        }
        routes.add(new Route(address, prefixLength, ipv6));
        return true;
    }

    @Override
    public boolean tun_builder_exclude_route(String address, int prefixLength, int metric,
                                            boolean ipv6) {
        excludedRoutes.add(new Route(address, prefixLength, ipv6));
        return true;
    }

    @Override
    public boolean tun_builder_set_dns_options(DnsOptions dns) {
        if (dns == null) {
            return true;
        }
        try {
            for (DnsDomain domain : dns.getSearch_domains()) {
                if (domain != null && domain.getDomain() != null && !domain.getDomain().isEmpty()) {
                    searchDomains.add(domain.getDomain());
                }
            }
            TreeMap<Integer, DnsServer> sorted = new TreeMap<>(dns.getServers());
            for (Map.Entry<Integer, DnsServer> entry : sorted.entrySet()) {
                DnsServer server = entry.getValue();
                if (server == null) {
                    continue;
                }
                if (DnsServer.Security.Yes.equals(server.getDnssec())) {
                    EngineLog.append("DNS priority " + entry.getKey() + ": DNSSEC-only server skipped");
                    continue;
                }
                if (!DnsServer.Transport.Unset.equals(server.getTransport())
                        && !DnsServer.Transport.Plain.equals(server.getTransport())) {
                    EngineLog.append("DNS priority " + entry.getKey() + ": DoT/DoH server skipped");
                    continue;
                }
                for (DnsAddress address : server.getAddresses()) {
                    if (address == null) {
                        continue;
                    }
                    if (address.getPort() == 0 || address.getPort() == 53) {
                        if (!dnsServers.contains(address.getAddress())) {
                            dnsServers.add(address.getAddress());
                        }
                    }
                }
            }
            return true;
        } catch (Throwable t) {
            EngineLog.append("DNS callback error: " + t.getClass().getSimpleName());
            return true;
        }
    }

    @Override
    public boolean tun_builder_set_mtu(int mtu) {
        if (mtu > 0) {
            this.mtu = mtu;
        }
        return true;
    }

    @Override
    public boolean tun_builder_set_session_name(String name) {
        return true;
    }

    @Override
    public boolean tun_builder_set_proxy_http(String host, int port) {
        proxyHost = host;
        proxyPort = port;
        return true;
    }

    @Override
    public boolean tun_builder_set_proxy_https(String host, int port) {
        return false;
    }

    @Override
    public boolean tun_builder_add_wins_server(String address) {
        return false;
    }

    @Override
    public boolean tun_builder_set_allow_family(int af, boolean allow) {
        return true;
    }

    @Override
    public boolean tun_builder_set_allow_local_dns(boolean allow) {
        return true;
    }

    @Override
    public ClientAPI_StringVec tun_builder_get_local_networks(boolean ipv6) {
        return new ClientAPI_StringVec();
    }

    @Override
    public int tun_builder_establish() {
        builderError = null;
        if (localIp == null && localIp6 == null) {
            builderError = "сервер не передал локальный IP для TUN";
            EngineLog.append("TUN establish: " + builderError);
            return -1;
        }
        try {
            VpnService.Builder builder = service.newTunBuilder();
            builder.setSession("My OpenVPN — " + profileName);
            if (mtu > 0) {
                builder.setMtu(mtu);
            }
            if (localIp != null) {
                builder.addAddress(localIp, localPrefix);
            }
            if (localIp6 != null) {
                builder.addAddress(localIp6, localPrefix6);
            }
            for (String dns : dnsServers) {
                try {
                    builder.addDnsServer(dns);
                } catch (Throwable t) {
                    EngineLog.append("DNS add failed " + dns + ": " + t.getClass().getSimpleName());
                }
            }
            for (String domain : searchDomains) {
                try {
                    builder.addSearchDomain(domain);
                } catch (Throwable ignored) {
                }
            }
            for (Route r : routes) {
                try {
                    builder.addRoute(r.address, r.prefix);
                } catch (Throwable t) {
                    EngineLog.append("Route add failed " + r.address + "/" + r.prefix
                            + ": " + t.getClass().getSimpleName());
                }
            }
            for (Route r : excludedRoutes) {
                try {
                    builder.excludeRoute(new IpPrefix(InetAddress.getByName(r.address), r.prefix));
                } catch (Throwable t) {
                    EngineLog.append("Exclude route failed " + r.address + "/" + r.prefix
                            + ": " + t.getClass().getSimpleName());
                }
            }
            applySplitTunneling(builder);
            if (proxyHost != null && !proxyHost.isEmpty()) {
                try {
                    builder.setHttpProxy(ProxyInfo.buildDirectProxy(proxyHost, proxyPort));
                } catch (Throwable ignored) {
                }
            }
            try {
                builder.setUnderlyingNetworks(null);
                builder.setMetered(false);
            } catch (Throwable ignored) {
            }

            EngineLog.append("TUN: local=" + (localIp == null ? "-" : localIp + "/" + localPrefix)
                    + " ipv6=" + (localIp6 == null ? "-" : localIp6 + "/" + localPrefix6)
                    + " mtu=" + mtu + " routes=" + routes.size()
                    + " excluded=" + excludedRoutes.size()
                    + " dns=" + dnsServers.size()
                    + " split=" + AppRules.mode(service));

            ParcelFileDescriptor pfd = builder.establish();
            if (pfd == null) {
                builderError = "VpnService.Builder.establish() вернул null";
                EngineLog.append("TUN establish: " + builderError);
                return -1;
            }
            int fd = pfd.detachFd();
            service.engineTunEstablished(localIp == null ? localIp6 + "/" + localPrefix6
                    : localIp + "/" + localPrefix);
            EngineLog.append("TUN established, fd=" + fd);
            return fd;
        } catch (Throwable t) {
            builderError = t.getClass().getSimpleName()
                    + (t.getMessage() == null ? "" : ": " + t.getMessage());
            EngineLog.append("TUN establish failed: " + builderError);
            return -1;
        }
    }

    private void applySplitTunneling(VpnService.Builder builder) {
        Set<String> selected = AppRules.selected(service);
        boolean allowMode = AppRules.MODE_ALLOW.equals(AppRules.mode(service));
        int applied = 0;
        int missing = 0;
        for (String pkg : selected) {
            try {
                if (allowMode) {
                    builder.addAllowedApplication(pkg);
                } else {
                    builder.addDisallowedApplication(pkg);
                }
                applied++;
            } catch (PackageManager.NameNotFoundException e) {
                missing++;
            } catch (Throwable t) {
                missing++;
            }
        }
        if (allowMode && applied == 0) {
            builderError = "режим «только выбранные», но ни одно приложение не добавлено";
            EngineLog.append("Split tunneling: " + builderError);
            throw new IllegalStateException(builderError);
        }
        EngineLog.append("Split tunneling: mode=" + (allowMode ? "allow" : "deny")
                + " applied=" + applied + " missing=" + missing);
    }

    @Override
    public void external_pki_cert_request(ClientAPI_ExternalPKICertRequest request) {
        if (request != null) {
            request.setError(true);
            request.setErrorText("External PKI is not supported by My OpenVPN");
        }
        EngineLog.append("External PKI certificate request rejected");
    }

    @Override
    public void external_pki_sign_request(ClientAPI_ExternalPKISignRequest request) {
        if (request != null) {
            request.setError(true);
            request.setErrorText("External PKI is not supported by My OpenVPN");
        }
        EngineLog.append("External PKI sign request rejected");
    }

    private static String safe(String value) {
        return value == null ? "" : value;
    }
}
