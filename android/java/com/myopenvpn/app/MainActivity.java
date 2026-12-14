package com.myopenvpn.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.NotificationManager;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.net.VpnService;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int REQ_FILE = 1001;
    private static final int REQ_VPN = 1002;
    private static final int REQ_NOTIFICATIONS = 1003;
    private static final int MAX_CONFIG_BYTES = 2 * 1024 * 1024;

    private TextView statusTitle;
    private TextView statusDetail;
    private TextView profilesHint;
    private TextView splitSummary;
    private TextView heartbeatSummary;
    private TextView reconnectSummary;
    private TextView syncSummary;
    private Button connectButton;
    private LinearLayout profilesBox;
    private LinearLayout splitCard;
    private LinearLayout heartbeatCard;

    private final Handler ticker = new Handler(Looper.getMainLooper());
    private boolean resumed;
    private String cachedProfileKey = "";
    private String cachedServerSummary = "";
    private String pendingUser = "";
    private String pendingPass = "";
    private String pendingKeyPass = "";
    private ProfileStore.Profile pendingConnect;
    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            refreshStatus();
            refreshSettingsSummaries();
            if (resumed) {
                ticker.postDelayed(this, 1000);
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        buildUi();
        requestNotificationPermissionIfNeeded();
        handleTestIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleTestIntent(intent);
    }

    /**
     * Debug-build-only import hook used by the CI emulator test. It is ignored
     * in the release APK because FLAG_DEBUGGABLE is not set.
     */
    private void handleTestIntent(Intent intent) {
        if (intent == null) {
            return;
        }
        if ((getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0) {
            return;
        }
        String b64 = intent.getStringExtra("com.myopenvpn.app.TEST_OVPN_B64");
        if (b64 == null || b64.trim().isEmpty()) {
            return;
        }
        try {
            byte[] raw = Base64.decode(b64, Base64.NO_WRAP);
            String text = new String(raw, "UTF-8");
            String name = intent.getStringExtra("com.myopenvpn.app.TEST_NAME");
            String error = OvpnConfig.validate(text);
            if (error != null) {
                EngineLog.append("TEST import rejected: " + error);
                return;
            }
            ProfileStore.Profile added = ProfileStore.add(this,
                    name == null || name.trim().isEmpty() ? "CI test" : name.trim(), text);
            ProfileStore.setActive(this, added.id);
            String allowPkg = intent.getStringExtra("com.myopenvpn.app.TEST_ALLOW_PACKAGE");
            if (allowPkg != null && !allowPkg.trim().isEmpty()) {
                AppRules.setMode(this, AppRules.MODE_ALLOW);
                AppRules.clear(this);
                AppRules.setSelected(this, allowPkg.trim(), true);
            } else if (intent.getBooleanExtra("com.myopenvpn.app.TEST_SPLIT_DENY", false)) {
                AppRules.setMode(this, AppRules.MODE_DENY);
                AppRules.clear(this);
            }
            EngineLog.append("TEST profile imported: " + added.name);
            refreshAll();
            if (intent.getBooleanExtra("com.myopenvpn.app.TEST_CONNECT", false)) {
                new Handler(Looper.getMainLooper()).postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        prepareAndConnect(added);
                    }
                }, 1000);
            }
        } catch (Throwable t) {
            EngineLog.append("TEST import failed: " + t.getClass().getSimpleName());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        refreshAll();
        ticker.removeCallbacks(tick);
        ticker.postDelayed(tick, 1000);
    }

    @Override
    protected void onPause() {
        resumed = false;
        ticker.removeCallbacks(tick);
        super.onPause();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        root.setPadding(Ui.dp(this, 20), Ui.dp(this, 16), Ui.dp(this, 20), Ui.dp(this, 36));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);

        LinearLayout header = Ui.row(this);
        TextView title = Ui.title(this, "My OpenVPN");
        header.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView badge = Ui.text(this, "OpenVPN 3 + AWG", 11, Ui.PRIMARY);
        badge.setTypeface(Typeface.DEFAULT_BOLD);
        badge.setGravity(Gravity.CENTER);
        badge.setPadding(Ui.dp(this, 9), Ui.dp(this, 4), Ui.dp(this, 9), Ui.dp(this, 4));
        badge.setBackground(Ui.rounded(Ui.BLUE_BG, 20, this));
        header.addView(badge);
        root.addView(header);

        TextView subtitle = Ui.text(this,
                "OpenVPN и AmneziaWG · один активный конфиг · Android 13+", 13, Ui.MUTED);
        root.addView(subtitle);
        Ui.margins(subtitle, 0, Ui.dp(this, 3), 0, 0);

        LinearLayout warning = Ui.column(this);
        warning.setBackground(Ui.rounded(Ui.BLUE_BG, 14, this));
        warning.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        TextView warningTitle = Ui.text(this, "Два движка: OpenVPN 3 и AmneziaWG", 14, Ui.PRIMARY);
        warningTitle.setTypeface(Typeface.DEFAULT_BOLD);
        warning.addView(warningTitle);
        TextView warningText = Ui.text(this,
                "OpenVPN 3: TLS, сертификаты и шифрование выполняет нативный движок. "
                        + "AmneziaWG: обфусцированный WireGuard. В каждый момент активен только "
                        + "один профиль — при переключении текущий туннель останавливается. "
                        + "Раздельное туннелирование передаётся в VpnService.Builder.",
                13, Ui.PRIMARY_DARK);
        warningText.setLineSpacing(0, 1.08f);
        warning.addView(warningText);
        root.addView(warning);
        Ui.margins(warning, 0, Ui.dp(this, 16), 0, 0);

        LinearLayout status = Ui.card(this);
        statusTitle = Ui.text(this, "Отключено", 18, Ui.TEXT);
        statusTitle.setTypeface(Typeface.DEFAULT_BOLD);
        status.addView(statusTitle);
        statusDetail = Ui.text(this, "", 13, Ui.MUTED);
        statusDetail.setLineSpacing(0, 1.08f);
        status.addView(statusDetail);
        Ui.margins(statusDetail, 0, Ui.dp(this, 4), 0, 0);

        connectButton = Ui.primary(this, "Подключить");
        status.addView(connectButton, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margins(connectButton, 0, Ui.dp(this, 14), 0, 0);
        connectButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                onConnectClicked();
            }
        });
        root.addView(status);
        Ui.margins(status, 0, Ui.dp(this, 14), 0, 0);

        LinearLayout importRow = Ui.row(this);
        Button fileButton = Ui.secondary(this, "Импорт конфига");
        Button pasteButton = Ui.secondary(this, "Вставить текст");
        LinearLayout.LayoutParams left = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        left.rightMargin = Ui.dp(this, 6);
        importRow.addView(fileButton, left);
        LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        right.leftMargin = Ui.dp(this, 6);
        importRow.addView(pasteButton, right);
        root.addView(importRow);
        Ui.margins(importRow, 0, Ui.dp(this, 12), 0, 0);
        fileButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pickConfigFile();
            }
        });
        pasteButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showPasteDialog();
            }
        });

        TextView qrNote = Ui.text(this,
                "QR не встроен: отсканируйте QR любым приложением и вставьте текст сюда.", 11, Ui.MUTED);
        root.addView(qrNote);
        Ui.margins(qrNote, Ui.dp(this, 4), Ui.dp(this, 6), 0, 0);

        LinearLayout profilesHeader = Ui.row(this);
        TextView profilesTitle = Ui.section(this, "Профили");
        profilesHeader.addView(profilesTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        profilesHint = Ui.text(this, "", 12, Ui.MUTED);
        profilesHeader.addView(profilesHint);
        root.addView(profilesHeader);
        Ui.margins(profilesHeader, 0, Ui.dp(this, 26), 0, 0);

        TextView profilesTip = Ui.text(this,
                "Нажмите на профиль, чтобы сделать его активным. Правила приложений общие для всех профилей.",
                12, Ui.MUTED);
        root.addView(profilesTip);
        Ui.margins(profilesTip, 0, Ui.dp(this, 2), 0, 0);

        profilesBox = Ui.column(this);
        root.addView(profilesBox);
        Ui.margins(profilesBox, 0, Ui.dp(this, 4), 0, 0);

        TextView settingsTitle = Ui.section(this, "Настройки");
        root.addView(settingsTitle);
        Ui.margins(settingsTitle, 0, Ui.dp(this, 28), 0, 0);

        splitCard = settingsCard("Раздельное туннелирование", "");
        root.addView(splitCard);
        Ui.margins(splitCard, 0, Ui.dp(this, 10), 0, 0);
        splitCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SplitTunnelActivity.class));
            }
        });

        heartbeatCard = settingsCard("Heartbeat для роутера", "");
        root.addView(heartbeatCard);
        Ui.margins(heartbeatCard, 0, Ui.dp(this, 10), 0, 0);
        heartbeatCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, HeartbeatActivity.class));
            }
        });

        LinearLayout reconnectCard = settingsCard("Автопереподключение", "");
        root.addView(reconnectCard);
        Ui.margins(reconnectCard, 0, Ui.dp(this, 10), 0, 0);
        reconnectCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                boolean on = !ReconnectConfig.enabled(MainActivity.this);
                ReconnectConfig.setEnabled(MainActivity.this, on);
                android.widget.Toast.makeText(MainActivity.this,
                        on ? "Автопереподключение включено: раз в час"
                                : "Автопереподключение выключено",
                        android.widget.Toast.LENGTH_SHORT).show();
                refreshSettingsSummaries();
            }
        });

        LinearLayout syncCard = settingsCard("Синхронизация", "");
        root.addView(syncCard);
        Ui.margins(syncCard, 0, Ui.dp(this, 10), 0, 0);
        syncCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SyncActivity.class));
            }
        });

        LinearLayout logCard = settingsCard("Журнал движка", "OpenVPN 3: этапы подключения и ошибки");
        root.addView(logCard);
        Ui.margins(logCard, 0, Ui.dp(this, 10), 0, 0);
        logCard.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                showEngineLog();
            }
        });

        TextView footer = Ui.text(this,
                "Версия " + versionName() + " · minSdk 33 · без аналитики и трекеров\n"
                        + "Исходники и ограничения: README.md", 11, Ui.MUTED);
        footer.setGravity(Gravity.CENTER);
        root.addView(footer);
        Ui.margins(footer, 0, Ui.dp(this, 30), 0, 0);
    }

    /** Returns the inner LinearLayout with title and summary; caller adds margins. */
    private LinearLayout settingsCard(String title, String summary) {
        LinearLayout card = Ui.card(this);
        LinearLayout row = Ui.row(this);
        LinearLayout texts = Ui.column(this);
        TextView titleView = Ui.text(this, title, 16, Ui.TEXT);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        texts.addView(titleView);
        TextView summaryView = Ui.text(this, summary, 13, Ui.MUTED);
        texts.addView(summaryView);
        Ui.margins(summaryView, 0, Ui.dp(this, 2), 0, 0);
        row.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView arrow = Ui.text(this, "›", 26, Ui.MUTED);
        arrow.setGravity(Gravity.CENTER);
        row.addView(arrow);
        card.addView(row);
        if ("Раздельное туннелирование".equals(title)) {
            splitSummary = summaryView;
        } else if ("Heartbeat для роутера".equals(title)) {
            heartbeatSummary = summaryView;
        } else if ("Автопереподключение".equals(title)) {
            reconnectSummary = summaryView;
        } else if ("Синхронизация".equals(title)) {
            syncSummary = summaryView;
        }
        return card;
    }

    private void refreshAll() {
        refreshStatus();
        refreshProfiles();
        refreshSettingsSummaries();
    }

    private void refreshStatus() {
        String state = VpnState.state(this);
        String message = VpnState.message(this);
        String profile = VpnState.profile(this);
        ProfileStore.Profile active = ProfileStore.active(this);

        if (VpnState.ON.equals(state)) {
            statusTitle.setText("Подключено");
            statusTitle.setTextColor(Ui.GREEN);
            StringBuilder detail = new StringBuilder();
            detail.append("Профиль: ").append(profile.isEmpty() ? "-" : profile);
            if (active != null) {
                detail.append(active.isAwg() ? " (AmneziaWG)" : " (OpenVPN)");
            }
            long since = VpnState.since(this);
            if (since > 0) {
                long sec = Math.max(0, (System.currentTimeMillis() - since) / 1000);
                detail.append(" · ").append(String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60));
            }
            String tun = VpnState.tunAddress(this);
            if (!tun.isEmpty()) {
                detail.append("\nTUN: ").append(tun);
            }
            detail.append("\n↓ ").append(formatBytes(VpnState.bytesIn(this)))
                    .append(" · ↑ ").append(formatBytes(VpnState.bytesOut(this)))
                    .append(" · пакетов ").append(VpnState.packets(this));
            statusDetail.setText(detail.toString());
        } else if (VpnState.CONNECTING.equals(state)) {
            boolean reconnect = VpnState.since(this) > 0;
            statusTitle.setText(reconnect ? "Переподключение…" : "Подключение…");
            statusTitle.setTextColor(Ui.ORANGE);
            statusDetail.setText((profile.isEmpty() ? "" : "Профиль: " + profile + "\n")
                    + message);
        } else if (VpnState.ERROR.equals(state)) {
            statusTitle.setText("Ошибка VPN");
            statusTitle.setTextColor(Ui.RED);
            statusDetail.setText(message);
        } else {
            statusTitle.setText("Отключено");
            statusTitle.setTextColor(Ui.TEXT);
            if (active != null) {
                statusDetail.setText("Активный профиль: " + active.name
                        + "\n" + serverSummaryCached(active)
                        + (message.isEmpty() ? "" : "\n" + message));
            } else {
                statusDetail.setText("Импортируйте .ovpn или AmneziaWG .conf, выберите профиль "
                        + "и нажмите «Подключить»."
                        + (message.isEmpty() ? "" : "\n" + message));
            }
        }

        boolean on = VpnState.active(this);
        connectButton.setText(on ? "Отключить" : "Подключить");
        connectButton.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                on ? Ui.RED : Ui.PRIMARY));
    }

    private String serverSummaryCached(ProfileStore.Profile p) {
        String key = p.id + ":" + p.config.length();
        if (!key.equals(cachedProfileKey)) {
            cachedProfileKey = key;
            cachedServerSummary = p.isAwg() ? awgSummary(p.config) : p.parsed().serverSummary();
        }
        return cachedServerSummary;
    }

    private String formatBytes(long bytes) {
        if (bytes < 1024) {
            return bytes + " Б";
        }
        double kb = bytes / 1024.0;
        if (kb < 1024) {
            return String.format(Locale.US, "%.1f КБ", kb);
        }
        double mb = kb / 1024.0;
        if (mb < 1024) {
            return String.format(Locale.US, "%.1f МБ", mb);
        }
        return String.format(Locale.US, "%.2f ГБ", mb / 1024.0);
    }

    private void refreshSettingsSummaries() {
        if (splitSummary != null) {
            splitSummary.setText(AppRules.summary(this));
        }
        if (heartbeatSummary != null) {
            heartbeatSummary.setText(HeartbeatConfig.load(this).summary());
        }
        if (reconnectSummary != null) {
            reconnectSummary.setText(ReconnectConfig.summary(this));
        }
        if (syncSummary != null) {
            if (SyncStore.loggedIn(this)) {
                String user = SyncStore.username(this);
                syncSummary.setText(user.isEmpty() ? "Вход выполнен" : user + " · вход выполнен");
            } else {
                syncSummary.setText("Не настроена");
            }
        }
    }

    private void refreshProfiles() {
        if (profilesBox == null) {
            return;
        }
        profilesBox.removeAllViews();
        List<ProfileStore.Profile> list = ProfileStore.list(this);
        if (profilesHint != null) {
            profilesHint.setText(list.isEmpty() ? "" : String.valueOf(list.size()));
        }
        if (list.isEmpty()) {
            TextView empty = Ui.text(this,
                    "Профилей пока нет. Импортируйте .ovpn (OpenVPN) или .conf (AmneziaWG) "
                            + "из файла либо вставьте текст конфига.", 13, Ui.MUTED);
            empty.setLineSpacing(0, 1.08f);
            profilesBox.addView(empty);
            Ui.margins(empty, 0, Ui.dp(this, 8), 0, 0);
            return;
        }
        String activeId = ProfileStore.activeId(this);
        for (final ProfileStore.Profile p : list) {
            boolean isActive = p.id.equals(activeId);
            LinearLayout card = Ui.card(this);
            card.setBackground(Ui.outline(Ui.CARD, 16,
                    isActive ? Ui.PRIMARY : Ui.LINE, this));
            card.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 8));

            LinearLayout top = Ui.row(this);
            TextView name = Ui.text(this, p.name, 16, Ui.TEXT);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            top.addView(name, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView badge = Ui.text(this, isActive ? "● Активен" : "○ выбрать", 12,
                    isActive ? Ui.GREEN : Ui.MUTED);
            top.addView(badge);
            card.addView(top);

            TextView kind = Ui.text(this,
                    p.isAwg() ? "Движок: AmneziaWG" : "Движок: OpenVPN", 11,
                    p.isAwg() ? Ui.PRIMARY : Ui.PRIMARY_DARK);
            kind.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(kind);
            Ui.margins(kind, 0, Ui.dp(this, 2), 0, 0);

            String summary;
            String inline = "";
            if (p.isAwg()) {
                summary = awgSummary(p.config);
            } else {
                OvpnConfig parsed = p.parsed();
                summary = parsed.serverSummary();
                inline = parsed.inlineSummary();
            }
            TextView server = Ui.text(this, summary, 13, Ui.MUTED);
            card.addView(server);
            Ui.margins(server, 0, Ui.dp(this, 2), 0, 0);
            if (!inline.isEmpty()) {
                TextView inlineView = Ui.text(this, "В конфиге: " + inline, 11, Ui.MUTED);
                card.addView(inlineView);
            }

            LinearLayout actions = Ui.row(this);
            TextView rename = Ui.action(this, "Переименовать");
            TextView text = Ui.action(this, "Текст");
            TextView delete = Ui.action(this, "Удалить");
            delete.setTextColor(Ui.RED);
            actions.addView(rename);
            actions.addView(text);
            actions.addView(delete);
            card.addView(actions);
            Ui.margins(actions, 0, Ui.dp(this, 4), 0, 0);

            card.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    selectProfile(p);
                }
            });
            rename.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showRenameDialog(p);
                }
            });
            text.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    showConfigDialog(p);
                }
            });
            delete.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    confirmDelete(p);
                }
            });

            profilesBox.addView(card);
            Ui.margins(card, 0, Ui.dp(this, 10), 0, 0);
        }
    }

    private String awgSummary(String cfg) {
        if (cfg != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(?m)^\\s*Endpoint\\s*=\\s*(\\S+)").matcher(cfg);
            if (m.find()) {
                return "AmneziaWG · " + m.group(1);
            }
        }
        return "AmneziaWG";
    }

    private void selectProfile(ProfileStore.Profile p) {
        boolean wasActive = p.id.equals(ProfileStore.activeId(this));
        boolean vpnOn = VpnState.active(this);
        ProfileStore.setActive(this, p.id);
        if (vpnOn && !wasActive) {
            stopVpnService();
            Toast.makeText(this, "Профиль переключён. VPN нужно подключить заново.",
                    Toast.LENGTH_LONG).show();
        }
        refreshAll();
    }

    private void onConnectClicked() {
        if (VpnState.active(this)) {
            stopVpnService();
            return;
        }
        ProfileStore.Profile p = ProfileStore.active(this);
        if (p == null) {
            showAlert("Нет активного профиля",
                    "Сначала импортируйте .ovpn или AmneziaWG-конфиг (файл или текст) и выберите профиль в списке.");
            return;
        }
        if (p.isAwg()) {
            pendingUser = "";
            pendingPass = "";
            pendingKeyPass = "";
            prepareAndConnect(p);
            return;
        }
        OvpnConfig cfg = p.parsed();
        if (cfg.needsUserPass() || cfg.needsKeyPassword()) {
            showCredentialsDialog(p, cfg);
            return;
        }
        pendingUser = "";
        pendingPass = "";
        pendingKeyPass = "";
        prepareAndConnect(p);
    }

    private void prepareAndConnect(ProfileStore.Profile p) {
        if (AppRules.MODE_ALLOW.equals(AppRules.mode(this)) && AppRules.selected(this).isEmpty()) {
            showAlert("Не выбрано ни одного приложения",
                    "Сейчас режим «Только выбранные приложения». Отметьте хотя бы одно приложение "
                            + "в разделе «Раздельное туннелирование» — иначе подключение отменяется, "
                            + "чтобы случайно не направить весь трафик в VPN.");
            return;
        }
        pendingConnect = p;
        Intent prep = VpnService.prepare(this);
        if (prep != null) {
            try {
                startActivityForResult(prep, REQ_VPN);
            } catch (Throwable t) {
                showAlert("Нет VPN-разрешения", "Система не открыла запрос разрешения VPN: " + t);
                clearPendingCredentials();
            }
        } else {
            startSelected(p);
        }
    }

    private void startSelected(ProfileStore.Profile p) {
        if (p != null && p.isAwg()) {
            startAwg(p);
        } else {
            startVpnService();
        }
    }

    private void startAwg(final ProfileStore.Profile p) {
        VpnState.set(this, VpnState.CONNECTING, "Запуск AmneziaWG…", p.name);
        refreshStatus();
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    AwgEngine.connect(MainActivity.this, p, new Runnable() {
                        @Override
                        public void run() {
                            runOnUiThread(new Runnable() {
                                @Override
                                public void run() {
                                    refreshStatus();
                                    refreshProfiles();
                                }
                            });
                        }
                    });
                } catch (final Throwable t) {
                    AwgEngine.disconnect();
                    final String msg = t.getMessage() == null ? String.valueOf(t) : t.getMessage();
                    VpnState.set(MainActivity.this, VpnState.ERROR,
                            "AmneziaWG: " + msg, p.name);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            refreshStatus();
                            showAlert("AmneziaWG не запустился", msg);
                        }
                    });
                }
            }
        }, "awg-connect").start();
    }

    private void showCredentialsDialog(final ProfileStore.Profile profile, OvpnConfig cfg) {
        final boolean needUser = cfg.needsUserPass();
        final boolean needKey = cfg.needsKeyPassword();

        LinearLayout box = Ui.column(this);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);
        TextView note = Ui.text(this,
                "Логин, пароль и пароль ключа используются только для этого подключения "
                        + "и не сохраняются на диск.", 12, Ui.MUTED);
        note.setLineSpacing(0, 1.06f);
        box.addView(note);

        final EditText userInput;
        final EditText passInput;
        final EditText keyInput;
        if (needUser) {
            TextView l1 = Ui.text(this, "Логин", 12, Ui.MUTED);
            box.addView(l1);
            Ui.margins(l1, 0, Ui.dp(this, 12), 0, 0);
            userInput = new EditText(this);
            userInput.setSingleLine(true);
            userInput.setInputType(InputType.TYPE_CLASS_TEXT);
            box.addView(userInput);

            TextView l2 = Ui.text(this, "Пароль", 12, Ui.MUTED);
            box.addView(l2);
            Ui.margins(l2, 0, Ui.dp(this, 8), 0, 0);
            passInput = new EditText(this);
            passInput.setSingleLine(true);
            passInput.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            box.addView(passInput);
        } else {
            userInput = null;
            passInput = null;
        }

        if (needKey) {
            TextView l3 = Ui.text(this, "Пароль приватного ключа", 12, Ui.MUTED);
            box.addView(l3);
            Ui.margins(l3, 0, Ui.dp(this, 12), 0, 0);
            keyInput = new EditText(this);
            keyInput.setSingleLine(true);
            keyInput.setInputType(InputType.TYPE_CLASS_TEXT
                    | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            box.addView(keyInput);
        } else {
            keyInput = null;
        }

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Данные для «" + profile.name + "»")
                .setView(box)
                .setNegativeButton("Отмена", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                        clearPendingCredentials();
                    }
                })
                .setPositiveButton("Подключить", null)
                .create();

        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override
            public void onShow(android.content.DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        if (needUser) {
                            String user = userInput.getText().toString().trim();
                            if (user.isEmpty()) {
                                userInput.setError("Введите логин");
                                return;
                            }
                            pendingUser = user;
                            pendingPass = passInput.getText().toString();
                        } else {
                            pendingUser = "";
                            pendingPass = "";
                        }
                        if (needKey) {
                            String key = keyInput.getText().toString();
                            if (key.isEmpty()) {
                                keyInput.setError("Введите пароль ключа");
                                return;
                            }
                            pendingKeyPass = key;
                        } else {
                            pendingKeyPass = "";
                        }
                        dialog.dismiss();
                        prepareAndConnect(profile);
                    }
                });
            }
        });
        dialog.show();
    }

    private void clearPendingCredentials() {
        pendingUser = "";
        pendingPass = "";
        pendingKeyPass = "";
    }

    private void startVpnService() {
        try {
            Intent i = new Intent(this, MyVpnService.class);
            i.setAction(MyVpnService.ACTION_CONNECT);
            if (!pendingUser.isEmpty()) {
                i.putExtra(MyVpnService.EXTRA_USERNAME, pendingUser);
                i.putExtra(MyVpnService.EXTRA_PASSWORD, pendingPass);
            }
            if (!pendingKeyPass.isEmpty()) {
                i.putExtra(MyVpnService.EXTRA_KEY_PASSWORD, pendingKeyPass);
            }
            VpnState.set(this, VpnState.CONNECTING, "Запуск OpenVPN 3…",
                    VpnState.profile(this));
            startForegroundService(i);
            clearPendingCredentials();
            refreshStatus();
        } catch (Throwable t) {
            showAlert("Не удалось запустить VPN", String.valueOf(t));
        }
    }

    private void stopVpnService() {
        try {
            AwgEngine.disconnect();
            AwgKeepAliveService.stop(this);
        } catch (Throwable ignored) {
        }
        try {
            Intent i = new Intent(this, MyVpnService.class);
            i.setAction(MyVpnService.ACTION_DISCONNECT);
            startService(i);
        } catch (Throwable t) {
            Toast.makeText(this, "Ошибка остановки: " + t, Toast.LENGTH_LONG).show();
        }
        refreshStatus();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_VPN) {
            if (resultCode == RESULT_OK) {
                ProfileStore.Profile p = pendingConnect != null
                        ? pendingConnect : ProfileStore.active(this);
                pendingConnect = null;
                startSelected(p);
            } else {
                pendingConnect = null;
                clearPendingCredentials();
                Toast.makeText(this, "Разрешение VPN не выдано", Toast.LENGTH_LONG).show();
            }
            return;
        }
        if (requestCode == REQ_FILE && resultCode == RESULT_OK && data != null && data.getData() != null) {
            final Uri uri = data.getData();
            final String displayName = queryDisplayName(uri);
            new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        final String text = readText(uri);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (isFinishing() || isDestroyed()) {
                                    return;
                                }
                                importConfig(displayName, text);
                            }
                        });
                    } catch (final Throwable t) {
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (isFinishing() || isDestroyed()) {
                                    return;
                                }
                                showAlert("Не удалось прочитать файл", String.valueOf(t.getMessage()));
                            }
                        });
                    }
                }
            }, "ovpn-read").start();
        }
    }

    private void pickConfigFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        try {
            startActivityForResult(Intent.createChooser(i, "Выберите .ovpn или AmneziaWG .conf"), REQ_FILE);
        } catch (Throwable t) {
            showAlert("Нет файлового менеджера", "Не удалось открыть выбор файла: " + t);
        }
    }

    private String queryDisplayName(Uri uri) {
        String name = null;
        Cursor cur = null;
        try {
            cur = getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cur != null && cur.moveToFirst()) {
                name = cur.getString(0);
            }
        } catch (Throwable ignored) {
        } finally {
            if (cur != null) {
                cur.close();
            }
        }
        if (name == null || name.trim().isEmpty()) {
            String s = uri.getLastPathSegment();
            name = s == null ? "Конфиг" : s;
        }
        return name;
    }

    private String readText(Uri uri) throws Exception {
        InputStream in = getContentResolver().openInputStream(uri);
        if (in == null) {
            throw new Exception("поток файла пуст");
        }
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0) {
                total += n;
                if (total > MAX_CONFIG_BYTES) {
                    throw new Exception("файл больше 2 МБ — это не похоже на конфиг VPN");
                }
                out.write(buf, 0, n);
            }
            byte[] bytes = out.toByteArray();
            int offset = 0;
            if (bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF
                    && (bytes[1] & 0xFF) == 0xBB && (bytes[2] & 0xFF) == 0xBF) {
                offset = 3;
            }
            return new String(bytes, offset, bytes.length - offset, "UTF-8");
        } finally {
            try {
                in.close();
            } catch (Throwable ignored) {
            }
        }
    }

    private void importConfig(String fileName, String text) {
        String type = ProfileStore.detectType(text);
        String error = "awg".equals(type) ? AwgEngine.validate(text) : OvpnConfig.validate(text);
        if (error != null) {
            showAlert("Импорт не выполнен", error);
            return;
        }
        String base = OvpnConfig.suggestName(fileName);
        ProfileStore.Profile added = ProfileStore.add(this, base, text);
        Toast.makeText(this, (added.isAwg() ? "AmneziaWG" : "OpenVPN") + " «" + added.name + "» добавлен",
                Toast.LENGTH_LONG).show();
        refreshAll();
    }

    private void showPasteDialog() {
        LinearLayout box = Ui.column(this);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);

        TextView nameLabel = Ui.text(this, "Название (необязательно)", 12, Ui.MUTED);
        box.addView(nameLabel);
        final EditText nameInput = new EditText(this);
        nameInput.setSingleLine(true);
        nameInput.setHint(ProfileStore.nextDefaultName(this));
        nameInput.setInputType(InputType.TYPE_CLASS_TEXT);
        box.addView(nameInput, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView configLabel = Ui.text(this, "Текст конфига (.ovpn или AmneziaWG .conf)", 12, Ui.MUTED);
        box.addView(configLabel);
        Ui.margins(configLabel, 0, Ui.dp(this, 10), 0, 0);
        final EditText configInput = new EditText(this);
        configInput.setGravity(Gravity.TOP | Gravity.START);
        configInput.setMinLines(8);
        configInput.setMaxLines(14);
        configInput.setTypeface(Typeface.MONOSPACE);
        configInput.setTextSize(12);
        configInput.setHint("OpenVPN:\nclient\ndev tun\nremote vpn.example.com 1194\n\n"
                + "AmneziaWG:\n[Interface]\nPrivateKey = ...\n[Peer]\nEndpoint = host:port");
        configInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        box.addView(configInput, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Вставить конфиг")
                .setView(box)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Импортировать", null)
                .create();
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override
            public void onShow(android.content.DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String text = configInput.getText().toString();
                        String error = "awg".equals(ProfileStore.detectType(text))
                                ? AwgEngine.validate(text) : OvpnConfig.validate(text);
                        if (error != null) {
                            configInput.setError(error);
                            return;
                        }
                        String name = nameInput.getText().toString().trim();
                        if (name.isEmpty()) {
                            name = ProfileStore.nextDefaultName(MainActivity.this);
                        }
                        ProfileStore.Profile added = ProfileStore.add(MainActivity.this, name, text);
                        Toast.makeText(MainActivity.this,
                                "Профиль «" + added.name + "» добавлен", Toast.LENGTH_LONG).show();
                        dialog.dismiss();
                        refreshAll();
                    }
                });
            }
        });
        dialog.show();
    }

    private void showRenameDialog(final ProfileStore.Profile p) {
        final EditText input = new EditText(this);
        input.setSingleLine(true);
        input.setText(p.name);
        input.setSelection(p.name.length());
        LinearLayout box = Ui.column(this);
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 8), Ui.dp(this, 20), 0);
        box.addView(input);
        final AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("Переименовать профиль")
                .setView(box)
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Сохранить", null)
                .create();
        dialog.setOnShowListener(new android.content.DialogInterface.OnShowListener() {
            @Override
            public void onShow(android.content.DialogInterface d) {
                dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        String name = input.getText().toString().trim();
                        if (name.isEmpty()) {
                            input.setError("Введите название");
                            return;
                        }
                        ProfileStore.rename(MainActivity.this, p.id, name);
                        dialog.dismiss();
                        refreshAll();
                    }
                });
            }
        });
        dialog.show();
    }

    private void confirmDelete(final ProfileStore.Profile p) {
        new AlertDialog.Builder(this)
                .setTitle("Удалить профиль?")
                .setMessage("«" + p.name + "» будет удалён. Глобальные правила раздельного "
                        + "туннелирования и настройки heartbeat останутся без изменений.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Удалить", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                        boolean wasActive = p.id.equals(ProfileStore.activeId(MainActivity.this));
                        if (wasActive && VpnState.active(MainActivity.this)) {
                            stopVpnService();
                        }
                        ProfileStore.delete(MainActivity.this, p.id);
                        Toast.makeText(MainActivity.this, "Профиль удалён", Toast.LENGTH_SHORT).show();
                        refreshAll();
                    }
                })
                .show();
    }

    private void showConfigDialog(ProfileStore.Profile p) {
        TextView view = new TextView(this);
        view.setText(p.config);
        view.setTextSize(11);
        view.setTypeface(Typeface.MONOSPACE);
        view.setTextIsSelectable(true);
        view.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(view);
        new AlertDialog.Builder(this)
                .setTitle(p.name)
                .setView(scroll)
                .setPositiveButton("Закрыть", null)
                .show();
    }

    private void requestNotificationPermissionIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                        REQ_NOTIFICATIONS);
            }
        }
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (Throwable t) {
            return "1.0";
        }
    }

    private void showEngineLog() {
        TextView view = new TextView(this);
        view.setText(EngineLog.dump());
        view.setTextSize(10);
        view.setTypeface(Typeface.MONOSPACE);
        view.setTextIsSelectable(true);
        view.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(view);
        new AlertDialog.Builder(this)
                .setTitle("Журнал OpenVPN 3")
                .setView(scroll)
                .setNeutralButton("Очистить", new android.content.DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(android.content.DialogInterface d, int which) {
                        EngineLog.clear();
                        Toast.makeText(MainActivity.this, "Журнал очищен", Toast.LENGTH_SHORT).show();
                    }
                })
                .setPositiveButton("Закрыть", null)
                .show();
    }

    private void showAlert(String title, String message) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("Понятно", null)
                .show();
    }
}
