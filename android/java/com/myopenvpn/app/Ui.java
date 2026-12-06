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
    public static final int BG = Color.rgb(0xF3, 0xF6, 0xFB);
    public static final int CARD = Color.WHITE;
    public static final int TEXT = Color.rgb(0x14, 0x21, 0x3D);
    public static final int MUTED = Color.rgb(0x5B, 0x6B, 0x85);
    public static final int PRIMARY = Color.rgb(0x1E, 0x5E, 0xFF);
    public static final int PRIMARY_DARK = Color.rgb(0x14, 0x45, 0xC2);
    public static final int GREEN = Color.rgb(0x0F, 0x7A, 0x55);
    public static final int RED = Color.rgb(0xB4, 0x23, 0x18);
    public static final int ORANGE = Color.rgb(0x9A, 0x4A, 0x05);
    public static final int ORANGE_BG = Color.rgb(0xFF, 0xF3, 0xDF);
    public static final int BLUE_BG = Color.rgb(0xE9, 0xF0, 0xFF);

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
        l.setBackground(rounded(CARD, 18, c));
        l.setPadding(dp(c, 16), dp(c, 16), dp(c, 16), dp(c, 16));
        l.setElevation(dp(c, 1.5f));
        return l;
    }

    public static Button primary(Context c, String label) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(15);
        b.setTextColor(Color.WHITE);
        b.setBackgroundTintList(ColorStateList.valueOf(PRIMARY));
        b.setMinHeight(dp(c, 48));
        b.setPadding(dp(c, 18), dp(c, 8), dp(c, 18), dp(c, 8));
        return b;
    }

    public static Button secondary(Context c, String label) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setTextColor(PRIMARY);
        b.setBackground(outline(Color.TRANSPARENT, 12, PRIMARY, c));
        b.setMinHeight(dp(c, 44));
        b.setPadding(dp(c, 14), dp(c, 6), dp(c, 14), dp(c, 6));
        return b;
    }

    public static Button danger(Context c, String label) {
        Button b = secondary(c, label);
        b.setTextColor(RED);
        b.setBackground(outline(Color.TRANSPARENT, 12, Color.rgb(0xE4, 0xB4, 0xB0), c));
        return b;
    }

    public static TextView action(Context c, String label) {
        TextView t = text(c, label, 14, PRIMARY);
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
