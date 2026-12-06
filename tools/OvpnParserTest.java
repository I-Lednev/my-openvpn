import com.myopenvpn.app.OvpnConfig;

/** Desktop JVM tests for the Android-free .ovpn parser. */
public class OvpnParserTest {
    static int failures = 0;

    static void check(String name, boolean ok, String detail) {
        if (!ok) {
            failures++;
            System.out.println("FAIL: " + name + " -> " + detail);
        } else {
            System.out.println("ok: " + name + " (" + detail + ")");
        }
    }

    public static void main(String[] args) {
        String standard = "client\ndev tun\nproto udp\nremote vpn.example.com 1194\n"
                + "cipher AES-256-GCM\nauth-user-pass\n<ca>\n-----BEGIN CERTIFICATE-----\n"
                + "remote evil.invalid 1\n-----END CERTIFICATE-----\n</ca>\n";
        OvpnConfig a = OvpnConfig.parse(standard);
        check("remote host", "vpn.example.com".equals(a.remoteHost), a.remoteHost);
        check("remote port", "1194".equals(a.remotePort), a.remotePort);
        check("proto", "UDP".equals(a.proto), a.proto);
        check("dev", "tun".equals(a.dev), a.dev);
        check("cipher", "AES-256-GCM".equals(a.cipher), a.cipher);
        check("auth-user-pass", a.authUserPass, String.valueOf(a.authUserPass));
        check("inline ca flag", a.hasCa, String.valueOf(a.hasCa));
        check("cert body ignored", "vpn.example.com".equals(a.remoteHost), a.remoteHost);
        check("summary", a.serverSummary().contains("vpn.example.com:1194"), a.serverSummary());
        check("validate ok", OvpnConfig.validate(standard) == null,
                String.valueOf(OvpnConfig.validate(standard)));

        OvpnConfig b = OvpnConfig.parse("client\nremote 10.0.0.5\nproto tcp-client\ndev tun\n");
        check("default port", "1194".equals(b.remotePort), b.remotePort);
        check("tcp proto", "TCP".equals(b.proto), b.proto);

        OvpnConfig c = OvpnConfig.parse(
                "client\n<connection>\nremote conn.example.org 443 tcp\n</connection>\n");
        check("connection block host", "conn.example.org".equals(c.remoteHost), c.remoteHost);
        check("connection block flag", c.hasConnectionBlock, String.valueOf(c.hasConnectionBlock));

        check("invalid rejected", OvpnConfig.validate("hello world, not a vpn") != null, "garbage");
        check("empty rejected", OvpnConfig.validate("") != null, "empty");
        check("suggest name", "my server".equals(OvpnConfig.suggestName("my server.ovpn")),
                OvpnConfig.suggestName("my server.ovpn"));
        check("remote-only accepted", OvpnConfig.validate("remote 1.2.3.4 1194\n") == null, "remote only");

        if (failures > 0) {
            System.out.println("PARSER FAILURES: " + failures);
            System.exit(1);
        }
        System.out.println("ALL PARSER TESTS PASSED");
    }
}
