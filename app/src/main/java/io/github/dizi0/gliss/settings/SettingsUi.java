package io.github.dizi0.gliss.settings;

import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

/** Colours and small building blocks shared by the settings screens. */
abstract class SettingsUi {

    static final int BG = Color.parseColor("#0E1117");
    static final int SURFACE = Color.parseColor("#161B22");
    static final int SURFACE_2 = Color.parseColor("#1F2630");
    static final int STROKE = Color.parseColor("#262D38");
    static final int TEXT = Color.parseColor("#E9EDF3");
    static final int TEXT_2 = Color.parseColor("#93A0B2");
    static final int ACCENT = Color.parseColor("#5CA8FF");
    static final int ON_ACCENT = Color.parseColor("#0B1018");
    static final int SUCCESS = Color.parseColor("#3DD68C");
    static final int WARN = Color.parseColor("#FFB020");

    final Context ctx;

    SettingsUi(Context ctx) {
        this.ctx = ctx;
    }

    String getString(int id) {
        return ctx.getString(id);
    }

    String getString(int id, Object... args) {
        return ctx.getString(id, args);
    }

    Resources getResources() {
        return ctx.getResources();
    }

    interface IntConsumer {
        void accept(int value);
    }

    interface BoolConsumer {
        void accept(boolean value);
    }

    void addSection(LinearLayout parent, String title, View card) {
        TextView header = text(title.toUpperCase(), 12, ACCENT, true);
        header.setLetterSpacing(0.08f);
        header.setPadding(dp(6), dp(14), 0, dp(8));
        parent.addView(header);
        parent.addView(card, cardParams());
    }

    LinearLayout card() {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(SURFACE, STROKE, dp(16)));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        return card;
    }

    LinearLayout.LayoutParams cardParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        return lp;
    }

    void addSwitchRow(LinearLayout parent, String title, String subtitle, boolean initial, BoolConsumer onChange) {
        LinearLayout row = new LinearLayout(ctx);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        LinearLayout col = new LinearLayout(ctx);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(title, 15, TEXT, false));
        if (subtitle != null) {
            col.addView(text(subtitle, 12.5f, TEXT_2, false));
        }
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = new Switch(ctx);
        sw.setChecked(initial);
        sw.setOnCheckedChangeListener((btn, checked) -> onChange.accept(checked));
        row.setOnClickListener(v -> sw.toggle());
        row.addView(sw);
        parent.addView(row);
    }

    void addSlider(LinearLayout parent, String title, String unit, int min, int max, int initial, IntConsumer onChange) {
        LinearLayout header = new LinearLayout(ctx);
        header.setPadding(0, dp(12), 0, dp(2));
        header.addView(text(title, 15, TEXT, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView value = text(initial + unit, 13.5f, ACCENT, true);
        header.addView(value);
        parent.addView(header);

        SeekBar sb = new SeekBar(ctx);
        sb.setMax(max - min);
        sb.setProgress(Math.max(0, Math.min(max - min, initial - min)));
        sb.setProgressTintList(ColorStateList.valueOf(ACCENT));
        sb.setThumbTintList(ColorStateList.valueOf(ACCENT));
        sb.setPadding(dp(4), dp(8), dp(4), dp(8));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                int v = min + progress;
                value.setText(v + unit);
                if (fromUser) {
                    onChange.accept(v);
                }
            }

            @Override
            public void onStartTrackingTouch(SeekBar seekBar) {}

            @Override
            public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        parent.addView(sb);
    }

    TextView label(String s) {
        TextView tv = text(s, 13, TEXT_2, false);
        tv.setPadding(0, dp(6), 0, dp(8));
        return tv;
    }

    View divider() {
        View d = new View(ctx);
        d.setBackgroundColor(STROKE);
        d.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, dp(1) / 2)));
        return d;
    }

    View spacer(int heightDp) {
        View v = new View(ctx);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(heightDp)));
        return v;
    }

    TextView text(String s, float sizeSp, int color, boolean bold) {
        TextView tv = new TextView(ctx);
        tv.setText(s);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        tv.setTypeface(Typeface.create(bold ? "sans-serif-medium" : "sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        tv.setLineSpacing(0f, 1.1f);
        return tv;
    }

    TextView pill(String s, int bg, int fg) {
        TextView tv = text(s, 14, fg, true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(14), dp(8), dp(14), dp(8));
        tv.setBackground(rounded(bg, bg, dp(18)));
        return tv;
    }

    static GradientDrawable rounded(int fill, int stroke, int radiusPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radiusPx);
        gd.setStroke(2, stroke);
        return gd;
    }

    TextView intro(String s) {
        TextView tv = text(s, 13.5f, TEXT_2, false);
        tv.setPadding(dp(4), dp(4), dp(4), dp(6));
        return tv;
    }

    TextView caption(String s) {
        TextView tv = text(s, 13, TEXT_2, false);
        tv.setPadding(0, dp(4), 0, dp(4));
        return tv;
    }

    GradientDrawable swatchDrawable(int col, boolean selected) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(col);
        gd.setStroke(selected ? dp(3) : dp(1), selected ? TEXT : STROKE);
        return gd;
    }

    int dp(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }
}
