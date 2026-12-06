package com.myopenvpn.app;

import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Deque;
import java.util.Locale;

/** In-memory engine log for the UI and for diagnosing connection attempts. No secrets are added here by the app. */
public final class EngineLog {
    private static final int MAX_LINES = 400;
    private static final Deque<String> LINES = new ArrayDeque<>();
    private static final SimpleDateFormat TIME =
            new SimpleDateFormat("HH:mm:ss", Locale.getDefault());

    private EngineLog() {
    }

    public static void append(String line) {
        if (line == null) {
            return;
        }
        String[] parts = line.split("\\r?\\n");
        synchronized (LINES) {
            for (String part : parts) {
                String value = part.trim();
                if (value.isEmpty()) {
                    continue;
                }
                String entry = TIME.format(new Date()) + "  " + value;
                LINES.addLast(entry);
                while (LINES.size() > MAX_LINES) {
                    LINES.removeFirst();
                }
                Log.i("MyOpenVPN", entry);
            }
        }
    }

    public static String dump() {
        synchronized (LINES) {
            if (LINES.isEmpty()) {
                return "Журнал пока пуст.";
            }
            StringBuilder sb = new StringBuilder();
            for (String line : LINES) {
                sb.append(line).append('\n');
            }
            return sb.toString();
        }
    }

    public static void clear() {
        synchronized (LINES) {
            LINES.clear();
        }
    }
}
