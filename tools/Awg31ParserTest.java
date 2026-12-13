import org.amnezia.awg.config.Config;

import java.io.BufferedReader;
import java.io.StringReader;

/**
 * Desktop check for the AmneziaWG 3.1 config layer. Does not touch Android or
 * the native library; verifies that 3.1 parameters survive parsing and appear
 * in the userspace UAPI string.
 */
public class Awg31ParserTest {
    private static final String CONF =
            "[Interface]\n"
            + "PrivateKey = AQIDBAUGBwgJCgsMDQ4PEBESExQVFhcYGRobHB0eHyA=\n"
            + "Address = 10.10.3.7/32\n"
            + "IncludedApplications = com.example.app\n"
            + "DNS = 8.8.8.8, 1.0.0.1\n"
            + "MTU = 1280\n"
            + "Jc = 8\n"
            + "Jmin = 13\n"
            + "Jmax = 92\n"
            + "S1 = 95\n"
            + "S2 = 89\n"
            + "S3 = 37\n"
            + "S4 = 12\n"
            + "H1 = 1-10\n"
            + "H2 = 11-20\n"
            + "H3 = 21-30\n"
            + "H4 = 31-40\n"
            + "I1 = <b 0xdeadbeef>\n"
            + "HeaderProtectionKey = BwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwcHBwc=\n"
            + "ContentPaddingAddition = 10-100\n"
            + "RekeyAfterTime = 100-120\n"
            + "RekeyTimeout = 3-7\n"
            + "RejectAfterTime = 150-180\n"
            + "KeepaliveTimeout = 5-15\n"
            + "MaxHandshakeAttempts = 15-20\n"
            + "RandomTrailers = off\n"
            + "DisableCookies = on\n"
            + "\n"
            + "[Peer]\n"
            + "PublicKey = ISIjJCUmJygpKissLS4vMDEyMzQ1Njc4OTo7PD0+P0A=\n"
            + "AllowedIPs = 0.0.0.0/0, ::/0\n"
            + "Endpoint = example.com:51820\n"
            + "PersistentKeepalive = 25-35\n";

    public static void main(String[] args) throws Exception {
        Config c = Config.parse(new BufferedReader(new StringReader(CONF)));
        check(c.getPeers().size() == 1, "peer count");
        check(c.getInterface().getHeaderProtectionKey().isPresent(), "header protection key");
        check(c.getInterface().getIncludedApplications().contains("com.example.app"),
                "included applications (split tunneling)");
        String uapi = c.toAwgUserspaceString();
        check(uapi.contains("header_protection_key="), "uapi header_protection_key");
        check(uapi.contains("content_padding_addition=10-100"), "uapi content padding");
        check(uapi.contains("persistent_keepalive_interval=25-35"), "uapi keepalive range");
        check(uapi.contains("jc=8"), "uapi jc");
        check(uapi.contains("i1=<b 0xdeadbeef>"), "uapi i1");
        check(uapi.contains("rekey_after_time=100-120"), "uapi rekey range");
        System.out.println("AWG 3.1 parser: OK");
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new IllegalStateException("AWG parser check failed: " + what);
        }
    }
}
