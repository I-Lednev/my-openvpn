import com.myopenvpn.app.SyncClient;

public class SyncUrlTest {
    public static void main(String[] args) {
        check(SyncClient.normalizeServer("https://chat.l-chat.ru/vpn-sync")
                .equals("https://chat.l-chat.ru/vpn-sync"));
        check(SyncClient.normalizeServer("  https://chat.l-chat.ru/vpn-sync/  ")
                .equals("https://chat.l-chat.ru/vpn-sync"));
        check(SyncClient.normalizeServer("https://example.com/vpn-sync")
                .equals("https://example.com/vpn-sync"));
        try {
            SyncClient.normalizeServer("http://chat.l-chat.ru/vpn-sync");
            throw new AssertionError("http:// must be rejected");
        } catch (IllegalArgumentException expected) {
            // expected
        }
        try {
            SyncClient.normalizeServer("chat.l-chat.ru/vpn-sync");
            throw new AssertionError("missing scheme must be rejected");
        } catch (IllegalArgumentException expected) {
            // expected
        }
        System.out.println("Sync URL: OK");
    }

    private static void check(boolean value) {
        if (!value) {
            throw new AssertionError("check failed");
        }
    }
}
