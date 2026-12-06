package com.myopenvpn.app;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Configurable LAN heartbeat: generic UDP datagram or HTTP POST with JSON. */
public class HeartbeatActivity extends Activity {
    private CheckBox enabled;
    private RadioButton udpRadio;
    private RadioButton httpRadio;
    private EditText host;
    private EditText port;
    private EditText path;
    private EditText interval;
    private Button testButton;
    private TextView lastResult;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(Ui.BG);
        getWindow().setNavigationBarColor(Ui.BG);
        buildUi();
        loadValues();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Ui.BG);
        LinearLayout root = Ui.column(this);
        root.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20), Ui.dp(this, 28));
        scroll.addView(root, new ScrollView.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(scroll);

        TextView back = Ui.action(this, "‹ Назад");
        back.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
        root.addView(back);

        TextView title = Ui.text(this, "Heartbeat для роутера", 24, Ui.TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);

        TextView info = Ui.text(this,
                "Необязательный LAN-heartbeat: приложение периодически отправляет JSON "
                        + "с состоянием VPN, профилем, сервером, выбранными приложениями и IP телефона. "
                        + "Модель роутера неизвестна, поэтому адрес, порт и протокол настраиваются вручную. "
                        + "Трекеров и облачных сервисов нет — пакеты идут только на указанный вами адрес.",
                13, Ui.MUTED);
        info.setLineSpacing(0, 1.08f);
        root.addView(info);
        Ui.margins(info, 0, Ui.dp(this, 6), 0, 0);

        LinearLayout card = Ui.card(this);
        enabled = new CheckBox(this);
        enabled.setText("Отправлять heartbeat при VPN-подключении");
        enabled.setTextSize(14);
        card.addView(enabled);

        TextView protoLabel = Ui.text(this, "Протокол", 12, Ui.MUTED);
        card.addView(protoLabel);
        Ui.margins(protoLabel, 0, Ui.dp(this, 10), 0, 0);
        RadioGroup protoGroup = new RadioGroup(this);
        protoGroup.setOrientation(RadioGroup.HORIZONTAL);
        udpRadio = new RadioButton(this);
        udpRadio.setId(View.generateViewId());
        udpRadio.setText("UDP-пакет");
        udpRadio.setTextSize(14);
        httpRadio = new RadioButton(this);
        httpRadio.setId(View.generateViewId());
        httpRadio.setText("HTTP POST");
        httpRadio.setTextSize(14);
        protoGroup.addView(udpRadio);
        protoGroup.addView(httpRadio);
        card.addView(protoGroup);
        protoGroup.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup group, int checkedId) {
                updateProtocolHint();
            }
        });

        host = field(card, "Адрес роутера (IP или hostname)", InputType.TYPE_CLASS_TEXT);
        host.setHint("192.168.1.1");
        port = field(card, "Порт", InputType.TYPE_CLASS_NUMBER);
        port.setHint("9999");
        path = field(card, "HTTP-путь (только для HTTP POST)", InputType.TYPE_CLASS_TEXT);
        path.setHint("/vpn-status");
        interval = field(card, "Интервал, секунды (минимум 5)", InputType.TYPE_CLASS_NUMBER);
        interval.setHint("30");

        TextView honest = Ui.text(this,
                "Heartbeat сообщает реальное состояние движка OpenVPN 3. Пока туннель не "
                        + "поднят, state будет off или connecting, а не on.", 12, Ui.GREEN);
        honest.setLineSpacing(0, 1.06f);
        card.addView(honest);
        Ui.margins(honest, 0, Ui.dp(this, 12), 0, 0);

        Button save = Ui.primary(this, "Сохранить");
        card.addView(save, new LinearLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        Ui.margins(save, 0, Ui.dp(this, 14), 0, 0);
        save.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (saveFromForm()) {
                    Toast.makeText(HeartbeatActivity.this, "Настройки сохранены",
                            Toast.LENGTH_SHORT).show();
                }
            }
        });

        root.addView(card);
        Ui.margins(card, 0, Ui.dp(this, 14), 0, 0);

        LinearLayout testCard = Ui.card(this);
        testButton = Ui.secondary(this, "Отправить тест сейчас");
        testCard.addView(testButton);
        TextView testHint = Ui.text(this,
                "Тест использует значения из формы выше и работает даже при выключенном VPN.",
                11, Ui.MUTED);
        testCard.addView(testHint);
        Ui.margins(testHint, 0, Ui.dp(this, 6), 0, 0);
        lastResult = Ui.text(this, "", 11, Ui.MUTED);
        lastResult.setTypeface(Typeface.MONOSPACE);
        lastResult.setTextIsSelectable(true);
        testCard.addView(lastResult);
        Ui.margins(lastResult, 0, Ui.dp(this, 8), 0, 0);
        root.addView(testCard);
        Ui.margins(testCard, 0, Ui.dp(this, 12), 0, 0);
        testButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sendTest();
            }
        });

        TextView ip = Ui.text(this, "Текущий IP телефона в LAN: " + Heartbeat.phoneIp(), 12, Ui.MUTED);
        root.addView(ip);
        Ui.margins(ip, 0, Ui.dp(this, 14), 0, 0);

        TextView payloadTitle = Ui.text(this, "Пример JSON-пакета", 13, Ui.TEXT);
        payloadTitle.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(payloadTitle);
        Ui.margins(payloadTitle, 0, Ui.dp(this, 18), 0, 0);
        TextView sample = Ui.text(this,
                "{\n"
                        + "  \"app\": \"My OpenVPN\",\n"
                        + "  \"tunnel_implemented\": true,\n"
                        + "  \"engine\": \"openvpn3\",\n"
                        + "  \"state\": \"on\",\n"
                        + "  \"profile\": \"Дом\",\n"
                        + "  \"server\": {\"host\": \"vpn.example.com\", \"port\": \"1194\", \"proto\": \"UDP\"},\n"
                        + "  \"split_mode\": \"allow\",\n"
                        + "  \"selected_apps\": [{\"package\": \"com.example\", \"label\": \"Пример\"}],\n"
                        + "  \"selected_count\": 1,\n"
                        + "  \"phone_ip\": \"192.168.1.23\",\n"
                        + "  \"timestamp\": \"2026-01-01T12:00:00Z\"\n"
                        + "}",
                10, Ui.MUTED);
        sample.setTypeface(Typeface.MONOSPACE);
        sample.setTextIsSelectable(true);
        sample.setLineSpacing(0, 1.05f);
        root.addView(sample);
        Ui.margins(sample, 0, Ui.dp(this, 4), 0, 0);

        TextView note = Ui.text(this,
                "Для UDP роутер должен слушать выбранный порт и разбирать JSON из датаграммы. "
                        + "Для HTTP — принимать POST с Content-Type: application/json. "
                        + "Простой пример приёмника есть в README (Python).",
                11, Ui.MUTED);
        note.setLineSpacing(0, 1.06f);
        root.addView(note);
        Ui.margins(note, 0, Ui.dp(this, 8), 0, 0);
    }

    private EditText field(LinearLayout parent, String label, int inputType) {
        TextView labelView = Ui.text(this, label, 12, Ui.MUTED);
        parent.addView(labelView);
        Ui.margins(labelView, 0, Ui.dp(this, 10), 0, 0);
        EditText input = new EditText(this);
        input.setTextSize(14);
        input.setSingleLine(true);
        input.setInputType(inputType);
        parent.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return input;
    }

    private void updateProtocolHint() {
        boolean http = httpRadio.isChecked();
        path.setEnabled(http);
        path.setAlpha(http ? 1f : 0.45f);
    }

    private void loadValues() {
        HeartbeatConfig cfg = HeartbeatConfig.load(this);
        enabled.setChecked(cfg.enabled);
        if (HeartbeatConfig.PROTO_HTTP.equals(cfg.protocol)) {
            httpRadio.setChecked(true);
        } else {
            udpRadio.setChecked(true);
        }
        updateProtocolHint();
        host.setText(cfg.host);
        port.setText(String.valueOf(cfg.port));
        path.setText(cfg.path);
        interval.setText(String.valueOf(cfg.intervalSec));
        refreshLastResult();
    }

    private boolean saveFromForm() {
        String h = host.getText().toString().trim();
        if (h.isEmpty()) {
            host.setError("Введите IP или имя роутера");
            return false;
        }
        int p;
        int iv;
        try {
            p = Integer.parseInt(port.getText().toString().trim());
        } catch (Throwable t) {
            port.setError("Порт должен быть числом");
            return false;
        }
        if (p < 1 || p > 65535) {
            port.setError("Порт 1–65535");
            return false;
        }
        try {
            iv = Integer.parseInt(interval.getText().toString().trim());
        } catch (Throwable t) {
            interval.setError("Интервал должен быть числом");
            return false;
        }
        if (iv < 5 || iv > 3600) {
            interval.setError("Интервал 5–3600 секунд");
            return false;
        }
        HeartbeatConfig cfg = HeartbeatConfig.load(this);
        cfg.enabled = enabled.isChecked();
        cfg.protocol = httpRadio.isChecked() ? HeartbeatConfig.PROTO_HTTP : HeartbeatConfig.PROTO_UDP;
        cfg.host = h;
        cfg.port = p;
        cfg.path = path.getText().toString().trim();
        cfg.intervalSec = iv;
        cfg.save(this);
        return true;
    }

    private void sendTest() {
        if (!saveFromForm()) {
            return;
        }
        testButton.setEnabled(false);
        testButton.setText("Отправка…");
        final HeartbeatConfig cfg = HeartbeatConfig.load(this);
        new Thread(new Runnable() {
            @Override
            public void run() {
                String text;
                try {
                    text = "OK: " + Heartbeat.send(HeartbeatActivity.this);
                    SharedPreferences p = getSharedPreferences("heartbeat_config", MODE_PRIVATE);
                    p.edit().putString("last_result", text)
                            .putLong("last_time", System.currentTimeMillis()).apply();
                } catch (final Throwable t) {
                    text = "Ошибка: " + t.getClass().getSimpleName()
                            + (t.getMessage() == null ? "" : " — " + t.getMessage());
                }
                final String result = text;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isFinishing() || isDestroyed()) {
                            return;
                        }
                        testButton.setEnabled(true);
                        testButton.setText("Отправить тест сейчас");
                        boolean ok = result.startsWith("OK");
                        Toast.makeText(HeartbeatActivity.this, result,
                                ok ? Toast.LENGTH_LONG : Toast.LENGTH_LONG).show();
                        refreshLastResult();
                    }
                });
            }
        }, "heartbeat-test").start();
    }

    private void refreshLastResult() {
        SharedPreferences p = getSharedPreferences("heartbeat_config", MODE_PRIVATE);
        String result = p.getString("last_result", "");
        long time = p.getLong("last_time", 0L);
        if (result.isEmpty()) {
            lastResult.setText("Последняя отправка: ещё не было.");
            return;
        }
        String when = new SimpleDateFormat("dd.MM.yyyy HH:mm:ss", Locale.getDefault())
                .format(new Date(time));
        lastResult.setText("Последняя отправка (" + when + "):\n" + result);
        lastResult.setGravity(Gravity.START);
    }
}
