package com.myopenvpn.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small programmatic-UI helpers. No AndroidX, no external libraries. */
public final class Ui {
    public static final int BG = Color.rgb(0x0B, 0x0F, 0x14);
    public static final int CARD = Color.rgb(0x14, 0x1C, 0x26);
    public static final int TEXT = Color.rgb(0xE7, 0xED, 0xF4);
    public static final int MUTED = Color.rgb(0x8B, 0x98, 0xA8);
    public static final int PRIMARY = Color.rgb(0x4C, 0x9A, 0xFF);
    public static final int PRIMARY_DARK = Color.rgb(0x2F, 0x7C, 0xF6);
    public static final int GREEN = Color.rgb(0x3D, 0xDC, 0x84);
    public static final int RED = Color.rgb(0xFF, 0x5C, 0x5C);
    public static final int ORANGE = Color.rgb(0xF5, 0xA6, 0x23);
    public static final int ORANGE_BG = Color.rgb(0x2A, 0x1F, 0x0F);
    public static final int BLUE_BG = Color.rgb(0x12, 0x20, 0x2F);
    public static final int LINE = Color.rgb(0x1E, 0x28, 0x36);

    private Ui() {
    }

    public static int dp(Context c, float v) {
        return Math.round(c.getResources().getDisplayMetrics().density * v);
    }

    public static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static TextView text(Context c, String value, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(value);
        t.setTextSize(sp);
        t.setTextColor(color);
        return t;
    }

    public static TextView title(Context c, String value) {
        TextView t = text(c, value, 28, TEXT);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }

    public static TextView section(Context c, String value) {
        TextView t = text(c, value, 19, TEXT);
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }

    public static GradientDrawable rounded(int fill, float radiusDp, Context c) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    public static GradientDrawable outline(int fill, float radiusDp, int stroke, Context c) {
        GradientDrawable d = rounded(fill, radiusDp, c);
        d.setStroke(dp(c, 1), stroke);
        return d;
    }

    public static LinearLayout card(Context c) {
        LinearLayout l = column(c);
        l.setBackground(outline(CARD, 18, LINE, c));
        l.setPadding(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 16));
        return l;
    }

    public static Button primary(Context c, String label) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(Color.WHITE);
        GradientDrawable g = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{PRIMARY, PRIMARY_DARK});
        g.setCornerRadius(dp(c, 14));
        b.setBackground(g);
        b.setBackgroundTintList(null);
        b.setMinHeight(dp(c, 48));
        b.setPadding(dp(c, 18), dp(c, 8), dp(c, 18), dp(c, 8));
        return b;
    }

    public static Button secondary(Context c, String label) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTextColor(Color.rgb(0xBF, 0xE0, 0xFF));
        b.setBackground(outline(Color.rgb(0x10, 0x18, 0x21), 12,
                Color.rgb(0x2F, 0x51, 0x75), c));
        b.setBackgroundTintList(null);
        b.setMinHeight(dp(c, 44));
        b.setPadding(dp(c, 14), dp(c, 6), dp(c, 14), dp(c, 6));
        return b;
    }

    public static Button danger(Context c, String label) {
        Button b = secondary(c, label);
        b.setTextColor(RED);
        b.setBackground(outline(Color.rgb(0x2A, 0x14, 0x18), 12,
                Color.rgb(0x57, 0x26, 0x2B), c));
        b.setBackgroundTintList(null);
        return b;
    }

    public static TextView action(Context c, String label) {
        TextView t = text(c, label, 14, Color.rgb(0x8E, 0xC2, 0xFF));
        t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        t.setPadding(dp(c, 4), dp(c, 8), dp(c, 4), dp(c, 8));
        return t;
    }

    public static View spacer(Context c, int heightDp) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, heightDp)));
        return v;
    }

    public static void margins(View v, int left, int top, int right, int bottom) {
        ViewGroup.LayoutParams lp = v.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            ((ViewGroup.MarginLayoutParams) lp).setMargins(left, top, right, bottom);
            v.setLayoutParams(lp);
        }
    }

    public static LinearLayout.LayoutParams lp(int width, int height) {
        return new LinearLayout.LayoutParams(width, height);
    }

    public static LinearLayout.LayoutParams lpWeight(float weight) {
        return new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
    }
}
