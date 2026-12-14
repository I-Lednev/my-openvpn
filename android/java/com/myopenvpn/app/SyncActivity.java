package com.myopenvpn.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.List;

/**
 * Optional config sync. The app and its local profiles work without ever
 * opening this screen; login is only needed to upload/download configs.
 */
public class SyncActivity extends Activity {
    private EditText serverInput;
    private EditText usernameInput;
    private EditText passwordInput;
    private Button loginButton;
    private LinearLayout loginCard;
    private LinearLayout accountCard;
    private TextView accountText;
    private LinearLayout remoteSection;
    private LinearLayout localBox;
    private LinearLayout remoteBox;
    private TextView statusText;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        buildUi();
        refreshLocal();
        if (SyncStore.loggedIn(this)) {
            showLoggedIn();
        } else {
            showLogin();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        refreshLocal();
        if (SyncStore.loggedIn(this) && accountCard != null
                && accountCard.getVisibility() == View.VISIBLE) {
            refreshRemote();
        }
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        root.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20), Ui.dp(this, 28));
        scroll.addView(root, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);

        TextView back = Ui.action(this, "‹ Назад");
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        root.addView(back);

        TextView title = Ui.text(this, "Синхронизация", 24, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView info = Ui.text(this,
                "Локальные профили и VPN работают без входа. Логин нужен только для "
                        + "загрузки и скачивания конфигов. Пароль не сохраняется; на сервере "
                        + "конфиги хранятся зашифрованными.",
                13, Ui.MUTED);
        info.setLineSpacing(0, 1.08f);
        root.addView(info);
        Ui.margins(info, 0, Ui.dp(this, 6), 0, 0);

        loginCard = Ui.card(this);
        root.addView(loginCard);
        Ui.margins(loginCard, 0, Ui.dp(this, 14), 0, 0);

        TextView serverLabel = Ui.text(this, "Адрес сервера", 12, Ui.MUTED);
        loginCard.addView(serverLabel);
        serverInput = new EditText(this);
        serverInput.setSingleLine(true);
        serverInput.setTextSize(13);
        serverInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_URI);
        serverInput.setText(SyncStore.server(this));
        loginCard.addView(serverInput);

        TextView userLabel = Ui.text(this, "Логин", 12, Ui.MUTED);
        loginCard.addView(userLabel);
        Ui.margins(userLabel, 0, Ui.dp(this, 10), 0, 0);
        usernameInput = new EditText(this);
        usernameInput.setSingleLine(true);
        usernameInput.setTextSize(14);
        usernameInput.setHint("Ivan");
        String savedUser = SyncStore.username(this);
        usernameInput.setText(savedUser.isEmpty() ? "Ivan" : savedUser);
        loginCard.addView(usernameInput);

        TextView passLabel = Ui.text(this, "Пароль", 12, Ui.MUTED);
        loginCard.addView(passLabel);
        Ui.margins(passLabel, 0, Ui.dp(this, 10), 0, 0);
        passwordInput = new EditText(this);
        passwordInput.setSingleLine(true);
        passwordInput.setTextSize(14);
        passwordInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        loginCard.addView(passwordInput);

        loginButton = Ui.primary(this, "Войти");
        loginCard.addView(loginButton);
        Ui.margins(loginButton, 0, Ui.dp(this, 12), 0, 0);
        loginButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doLogin();
            }
        });

        accountCard = Ui.card(this);
        root.addView(accountCard);
        Ui.margins(accountCard, 0, Ui.dp(this, 14), 0, 0);
        accountText = Ui.text(this, "", 14, Ui.TEXT);
        accountCard.addView(accountText);
        Button logout = Ui.secondary(this, "Выйти");
        accountCard.addView(logout);
        Ui.margins(logout, 0, Ui.dp(this, 10), 0, 0);
        logout.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                doLogout();
            }
        });

        statusText = Ui.text(this, "", 13, Ui.MUTED);
        statusText.setLineSpacing(0, 1.08f);
        root.addView(statusText);
        Ui.margins(statusText, 0, Ui.dp(this, 10), 0, 0);

        TextView localTitle = Ui.section(this, "Локальные профили");
        root.addView(localTitle);
        Ui.margins(localTitle, 0, Ui.dp(this, 20), 0, 0);
        localBox = Ui.column(this);
        root.addView(localBox);

        remoteSection = Ui.column(this);
        root.addView(remoteSection);
        LinearLayout remoteHeader = Ui.row(this);
        TextView remoteTitle = Ui.section(this, "На сервере");
        remoteHeader.addView(remoteTitle, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView refresh = Ui.action(this, "Обновить");
        refresh.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                refreshRemote();
            }
        });
        remoteHeader.addView(refresh);
        remoteSection.addView(remoteHeader);
        Ui.margins(remoteHeader, 0, Ui.dp(this, 20), 0, 0);
        remoteBox = Ui.column(this);
        remoteSection.addView(remoteBox);
    }

    private void doLogin() {
        final String server;
        try {
            server = SyncClient.normalizeServer(serverInput.getText().toString());
        } catch (IllegalArgumentException e) {
            setStatus(e.getMessage());
            return;
        }
        final String user = usernameInput.getText().toString().trim();
        final String pass = passwordInput.getText().toString();
        if (user.isEmpty() || pass.isEmpty()) {
            setStatus("Введите логин и пароль");
            return;
        }
        loginButton.setEnabled(false);
        setStatus("Вход…");
        background(new Runnable() {
            @Override
            public void run() {
                try {
                    final SyncClient.Session session = SyncClient.login(server, user, pass);
                    SyncStore.setSession(SyncActivity.this, server, user,
                            session.token, session.expiresAt);
                    ui(new Runnable() {
                        @Override
                        public void run() {
                            loginButton.setEnabled(true);
                            passwordInput.setText("");
                            setStatus("");
                            showLoggedIn();
                            loginButton.setEnabled(true);
                        }
                    });
                } catch (final Throwable t) {
                    ui(new Runnable() {
                        @Override
                        public void run() {
                            loginButton.setEnabled(true);
                            setStatus(errorText(t));
                        }
                    });
                }
            }
        });
    }

    private void doLogout() {
        final String server = SyncStore.server(this);
        final String token = SyncStore.token(this);
        SyncStore.clear(this);
        showLogin();
        setStatus("Вы вышли");
        background(new Runnable() {
            @Override
            public void run() {
                try {
                    if (!token.isEmpty()) {
                        SyncClient.logout(server, token);
                    }
                } catch (Throwable ignored) {
                }
            }
        });
    }

    private void showLogin() {
        loginCard.setVisibility(View.VISIBLE);
        accountCard.setVisibility(View.GONE);
        remoteSection.setVisibility(View.GONE);
        if (loginButton != null) {
            loginButton.setEnabled(true);
        }
        serverInput.setText(SyncStore.server(this));
        String user = SyncStore.username(this);
        if (!user.isEmpty()) {
            usernameInput.setText(user);
        }
        passwordInput.setText("");
        refreshLocal();
    }

    private void showLoggedIn() {
        loginCard.setVisibility(View.GONE);
        accountCard.setVisibility(View.VISIBLE);
        remoteSection.setVisibility(View.VISIBLE);
        String user = SyncStore.username(this);
        accountText.setText("Вы вошли как " + (user.isEmpty() ? "Ivan" : user));
        refreshLocal();
        refreshRemote();
    }

    private void refreshLocal() {
        if (localBox == null) {
            return;
        }
        localBox.removeAllViews();
        List<ProfileStore.Profile> list = ProfileStore.list(this);
        if (list.isEmpty()) {
            TextView empty = Ui.text(this, "Локальных профилей пока нет.", 13, Ui.MUTED);
            localBox.addView(empty);
            Ui.margins(empty, 0, Ui.dp(this, 8), 0, 0);
            return;
        }
        final boolean loggedIn = SyncStore.loggedIn(this);
        for (final ProfileStore.Profile p : list) {
            LinearLayout card = Ui.card(this);
            LinearLayout row = Ui.row(this);
            LinearLayout texts = Ui.column(this);
            TextView name = Ui.text(this, p.name, 15, Ui.TEXT);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            texts.addView(name);
            String type = p.isAwg() ? "AmneziaWG" : "OpenVPN";
            if (!p.remoteId.isEmpty()) {
                type += " · на сервере";
            }
            TextView meta = Ui.text(this, type, 12, Ui.MUTED);
            texts.addView(meta);
            row.addView(texts, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            Button upload = Ui.secondary(this, "На сервер");
            upload.setTextSize(12);
            upload.setEnabled(loggedIn);
            upload.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (!SyncStore.loggedIn(SyncActivity.this)) {
                        setStatus("Сначала войдите");
                        return;
                    }
                    uploadProfile(p);
                }
            });
            row.addView(upload);
            card.addView(row);
            localBox.addView(card);
            Ui.margins(card, 0, Ui.dp(this, 8), 0, 0);
        }
    }

    private void uploadProfile(final ProfileStore.Profile p) {
        final String server = SyncStore.server(this);
        final String token = SyncStore.token(this);
        if (token.isEmpty()) {
            showLogin();
            return;
        }
        setStatus("Загрузка «" + p.name + "»…");
        background(new Runnable() {
            @Override
            public void run() {
                try {
                    final String id = SyncClient.upload(server, token, p.name,
                            p.isAwg() ? "awg" : "ovpn", p.config, p.remoteId);
                    ProfileStore.setRemoteId(SyncActivity.this, p.id, id);
                    ui(new Runnable() {
                        @Override
                        public void run() {
                            setStatus("«" + p.name + "» загружен на сервер");
                            refreshLocal();
                            refreshRemote();
                        }
                    });
                } catch (final Throwable t) {
                    ui(new Runnable() {
                        @Override
                        public void run() {
                            if (maybeLoggedOut(t)) {
                                return;
                            }
                            setStatus(errorText(t));
                        }
                    });
                }
            }
        });
    }

    private void refreshRemote() {
        if (remoteBox == null || !SyncStore.loggedIn(this)) {
            return;
        }
        final String server = SyncStore.server(this);
        final String token = SyncStore.token(this);
        setStatus("Загрузка списка…");
        background(new Runnable() {
            @Override
            public void run() {
                try {
                    final List<SyncClient.RemoteConfig> list = SyncClient.list(server, token);
                    ui(new Runnable() {
                        @Override
                        public void run() {
                            setStatus("");
                            renderRemote(list);
                        }
                    });
                } catch (final Throwable t) {
                    ui(new Runnable() {
                        @Override
                        public void run() {
                            if (maybeLoggedOut(t)) {
                                return;
                            }
                            setStatus(errorText(t));
                        }
                    });
                }
            }
        });
    }

    private void renderRemote(List<SyncClient.RemoteConfig> list) {
        remoteBox.removeAllViews();
        if (list.isEmpty()) {
            TextView empty = Ui.text(this, "На сервере пока нет конфигов.", 13, Ui.MUTED);
            remoteBox.addView(empty);
            Ui.margins(empty, 0, Ui.dp(this, 8), 0, 0);
            return;
        }
        for (final SyncClient.RemoteConfig c : list) {
            LinearLayout card = Ui.card(this);
            TextView name = Ui.text(this, c.name, 15, Ui.TEXT);
            name.setTypeface(Typeface.DEFAULT_BOLD);
            card.addView(name);
            String type = "awg".equals(c.type) ? "AmneziaWG" : "OpenVPN";
            String date = c.updatedAt == null ? "" : c.updatedAt;
            if (date.length() >= 10) {
                date = date.substring(0, 10);
            }
            TextView meta = Ui.text(this, type + (date.isEmpty() ? "" : " · " + date),
                    12, Ui.MUTED);
            card.addView(meta);
            LinearLayout actions = Ui.row(this);
            TextView download = Ui.action(this, "Скачать");
            download.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    downloadRemote(c);
                }
            });
            TextView delete = Ui.action(this, "Удалить");
            delete.setTextColor(Ui.RED);
            delete.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    confirmDelete(c);
                }
            });
            actions.addView(download);
            Ui.margins(download, 0, 0, Ui.dp(this, 18), 0);
            actions.addView(delete);
            card.addView(actions);
            Ui.margins(actions, 0, Ui.dp(this, 6), 0, 0);
            remoteBox.addView(card);
            Ui.margins(card, 0, Ui.dp(this, 8), 0, 0);
        }
    }

    private void downloadRemote(final SyncClient.RemoteConfig c) {
        final String server = SyncStore.server(this);
        final String token = SyncStore.token(this);
        setStatus("Скачивание «" + c.name + "»…");
        background(new Runnable() {
            @Override
            public void run() {
                try {
                    final SyncClient.RemoteConfig full =
                            SyncClient.download(server, token, c.id);
                    ProfileStore.upsertFromRemote(SyncActivity.this, full.id,
                            full.name, full.type, full.content);
                    ui(new Runnable() {
                        @Override
                        public void run() {
                            setStatus("«" + full.name + "» добавлен в профили");
                            refreshLocal();
                        }
                    });
                } catch (final Throwable t) {
                    ui(new Runnable() {
                        @Override
                        public void run() {
                            if (maybeLoggedOut(t)) {
                                return;
                            }
                            setStatus(errorText(t));
                        }
                    });
                }
            }
        });
    }

    private void confirmDelete(final SyncClient.RemoteConfig c) {
        new AlertDialog.Builder(this)
                .setTitle("Удалить с сервера?")
                .setMessage("«" + c.name + "» будет удалён с сервера. Локальные профили останутся.")
                .setNegativeButton("Отмена", null)
                .setPositiveButton("Удалить", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        deleteRemote(c);
                    }
                })
                .show();
    }

    private void deleteRemote(final SyncClient.RemoteConfig c) {
        final String server = SyncStore.server(this);
        final String token = SyncStore.token(this);
        setStatus("Удаление…");
        background(new Runnable() {
            @Override
            public void run() {
                try {
                    SyncClient.delete(server, token, c.id);
                    ProfileStore.clearRemoteId(SyncActivity.this, c.id);
                    ui(new Runnable() {
                        @Override
                        public void run() {
                            setStatus("«" + c.name + "» удалён с сервера");
                            refreshLocal();
                            refreshRemote();
                        }
                    });
                } catch (final Throwable t) {
                    if (t instanceof SyncClient.SyncException
                            && ((SyncClient.SyncException) t).code == 404) {
                        ProfileStore.clearRemoteId(SyncActivity.this, c.id);
                        ui(new Runnable() {
                            @Override
                            public void run() {
                                setStatus("Конфиг уже удалён с сервера");
                                refreshLocal();
                                refreshRemote();
                            }
                        });
                        return;
                    }
                    ui(new Runnable() {
                        @Override
                        public void run() {
                            if (maybeLoggedOut(t)) {
                                return;
                            }
                            setStatus(errorText(t));
                        }
                    });
                }
            }
        });
    }

    private boolean maybeLoggedOut(Throwable t) {
        if (t instanceof SyncClient.SyncException
                && ((SyncClient.SyncException) t).code == 401) {
            SyncStore.clear(this);
            showLogin();
            setStatus("Сессия истекла. Войдите снова.");
            return true;
        }
        return false;
    }

    private String errorText(Throwable t) {
        if (t instanceof SyncClient.SyncException) {
            SyncClient.SyncException e = (SyncClient.SyncException) t;
            if (e.code == 409) {
                return "Имя уже занято на сервере. Переименуйте профиль.";
            }
            if (e.code == 413) {
                return "Конфиг слишком большой.";
            }
            if (e.code == 429) {
                return "Слишком много попыток. Подождите и повторите.";
            }
            if (e.code == 400) {
                return "Сервер отклонил данные. Проверьте конфиг.";
            }
            if (e.code >= 500) {
                return "Ошибка сервера. Повторите позже.";
            }
            if (e.getMessage() != null && !e.getMessage().isEmpty()) {
                return e.getMessage();
            }
            return "Ошибка сервера: " + e.code;
        }
        if (t instanceof IOException) {
            return "Нет связи с сервером. Проверьте интернет.";
        }
        if (t instanceof IllegalArgumentException) {
            return t.getMessage();
        }
        return String.valueOf(t.getMessage() == null ? t : t.getMessage());
    }

    private void setStatus(String text) {
        if (statusText != null) {
            statusText.setText(text == null ? "" : text);
        }
    }

    private void background(Runnable runnable) {
        new Thread(runnable, "sync").start();
    }

    private void ui(Runnable runnable) {
        runOnUiThread(runnable);
    }
}
