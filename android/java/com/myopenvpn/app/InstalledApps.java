package com.myopenvpn.app;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.graphics.drawable.Drawable;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/** Loads installed applications (label, package, icon) off the UI thread. */
public final class InstalledApps {
    public static final class App {
        public final String packageName;
        public final String label;
        public final Drawable icon;

        App(String packageName, String label, Drawable icon) {
            this.packageName = packageName;
            this.label = label;
            this.icon = icon;
        }
    }

    private InstalledApps() {
    }

    public static List<App> load(Context c) {
        List<App> out = new ArrayList<>();
        android.content.pm.PackageManager pm = c.getPackageManager();
        List<ApplicationInfo> infos;
        try {
            infos = pm.getInstalledApplications(0);
        } catch (Throwable t) {
            return out;
        }
        for (ApplicationInfo info : infos) {
            if (info == null || !info.enabled) {
                continue;
            }
            String label;
            try {
                CharSequence cs = info.loadLabel(pm);
                label = cs == null ? "" : cs.toString().trim();
            } catch (Throwable t) {
                label = "";
            }
            if (label.isEmpty()) {
                label = info.packageName;
            }
            Drawable icon = null;
            try {
                icon = info.loadIcon(pm);
            } catch (Throwable ignored) {
            }
            out.add(new App(info.packageName, label, icon));
        }
        final Collator collator = Collator.getInstance(new Locale("ru", "RU"));
        Collections.sort(out, new Comparator<App>() {
            @Override
            public int compare(App a, App b) {
                int r = collator.compare(a.label, b.label);
                return r != 0 ? r : a.packageName.compareToIgnoreCase(b.packageName);
            }
        });
        return out;
    }
}
