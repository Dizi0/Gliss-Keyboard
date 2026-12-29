package io.github.dizi0.gliss.settings;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

/** Colours and small building blocks shared by the settings screens. */
abstract class SettingsUi {


    final Context ctx;
    final Palette colors;

    SettingsUi(Context ctx, Palette colors) {
        this.ctx = ctx;
        this.colors = colors;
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
        addTitle(parent, title);
        parent.addView(card, cardParams());
    }

    void addTitle(LinearLayout parent, String title) {
        TextView header = text(title, 14, colors.accent, true);
        header.setPaddingRelative(dp(6), dp(18), 0, dp(8));
        parent.addView(header);
    }

    LinearLayout card() {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(colors.surface, colors.surface, dp(20)));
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
        col.setPaddingRelative(0, 0, dp(12), 0);
        col.addView(text(title, 15, colors.text, false));
        if (subtitle != null) {
            col.addView(text(subtitle, 12.5f, colors.text2, false));
        }
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Switch sw = newSwitch(initial);
        sw.setOnCheckedChangeListener((btn, checked) -> onChange.accept(checked));
        row.setOnClickListener(v -> sw.toggle());
        rowTouch(row);
        row.addView(sw);
        parent.addView(row);
    }

    void addSlider(LinearLayout parent, String title, String unit, int min, int max, int initial, IntConsumer onChange) {
        LinearLayout header = new LinearLayout(ctx);
        header.setPadding(0, dp(12), 0, dp(2));
        header.addView(text(title, 15, colors.text, false),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView value = text(initial + unit, 13.5f, colors.accent, true);
        header.addView(value);
        parent.addView(header);

        SeekBar sb = new SeekBar(ctx);
        sb.setMax(max - min);
        sb.setProgress(Math.max(0, Math.min(max - min, initial - min)));
        sb.setProgressTintList(ColorStateList.valueOf(colors.accent));
        sb.setThumbTintList(ColorStateList.valueOf(colors.accent));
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
        TextView tv = text(s, 13, colors.text2, false);
        tv.setPadding(0, dp(6), 0, dp(8));
        return tv;
    }

    View divider() {
        View d = new View(ctx);
        d.setBackgroundColor(colors.stroke);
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
        tv.setBackground(touchable(rounded(bg, bg, dp(20)), dp(20)));
        shrinkOnPress(tv);
        return tv;
    }

    // ---- Icons -------------------------------------------------------------------------------

    /** A line icon of res/drawable, in the given colour. */
    ImageView icon(int res, int color, int sizeDp) {
        ImageView v = new ImageView(ctx);
        v.setImageDrawable(iconDrawable(res, color, sizeDp));
        v.setScaleType(ImageView.ScaleType.CENTER);
        return v;
    }

    private Drawable iconDrawable(int res, int color, int sizeDp) {
        Drawable d = ctx.getDrawable(res).mutate();
        d.setTint(color);
        return new SizedDrawable(d, dp(sizeDp));
    }

    /** The icon on a soft disc of the accent colour. */
    ImageView badgeIcon(int res, int sizeDp) {
        ImageView v = icon(res, colors.accent, Math.round(sizeDp * 0.55f));
        v.setBackground(rounded(colors.accentSoft, colors.accentSoft, dp(Math.round(sizeDp * 0.32f))));
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return v;
    }

    /** An icon to tap, with room for the finger. */
    ImageView iconButton(int res, int color, String description, View.OnClickListener action) {
        ImageView v = icon(res, color, 20);
        v.setContentDescription(description);
        v.setBackground(touchable(null, dp(20)));
        v.setOnClickListener(action);
        return v;
    }

    /** Puts an icon before the text of a button. */
    void leadingIcon(TextView tv, int res, int color) {
        tv.setCompoundDrawablesRelativeWithIntrinsicBounds(iconDrawable(res, color, 18), null, null, null);
        tv.setCompoundDrawablePadding(dp(8));
    }

    // ---- Touch -------------------------------------------------------------------------------

    /** `shape` with a ripple under the finger (null: the ripple alone). */
    Drawable touchable(Drawable shape, int radiusPx) {
        int wave = (colors.text & 0xFFFFFF) | 0x24000000;
        return new RippleDrawable(ColorStateList.valueOf(wave), shape, rounded(Color.WHITE, Color.WHITE, radiusPx));
    }

    /** A whole row of a card answers the finger. */
    void rowTouch(View row) {
        row.setBackground(touchable(null, dp(12)));
    }

    /** Gives a little under the finger. Instant when the phone's animations are off. */
    static void shrinkOnPress(View v) {
        StateListAnimator a = new StateListAnimator();
        a.addState(new int[] {android.R.attr.state_pressed}, scale(v, 0.96f, 90));
        a.addState(new int[0], scale(v, 1f, 160));
        v.setStateListAnimator(a);
    }

    private static AnimatorSet scale(View v, float to, long ms) {
        AnimatorSet set = new AnimatorSet();
        set.playTogether(ObjectAnimator.ofFloat(v, View.SCALE_X, to), ObjectAnimator.ofFloat(v, View.SCALE_Y, to));
        set.setDuration(ms);
        return set;
    }

    /** False when the phone asks for no animations (accessibility, battery saver). */
    static boolean animationsOn(Context ctx) {
        return Settings.Global.getFloat(ctx.getContentResolver(), Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f;
    }

    Switch newSwitch(boolean checked) {
        Switch sw = new Switch(ctx);
        sw.setThumbDrawable(checkedStates(switchThumb(colors.onAccent), switchThumb(colors.text2)));
        sw.setTrackDrawable(checkedStates(switchTrack(colors.accent), switchTrack(colors.surface2)));
        sw.setSwitchMinWidth(dp(52));
        sw.setBackground(null);
        sw.setChecked(checked);
        return sw;
    }

    private static StateListDrawable checkedStates(Drawable on, Drawable off) {
        StateListDrawable s = new StateListDrawable();
        s.setEnterFadeDuration(140);
        s.setExitFadeDuration(140);
        s.addState(new int[] {android.R.attr.state_checked}, on);
        s.addState(new int[0], off);
        return s;
    }

    private Drawable switchThumb(int color) {
        GradientDrawable d = rounded(color, color, dp(9));
        d.setSize(dp(18), dp(18));
        // Not an InsetDrawable: Switch takes its margins back.
        LayerDrawable thumb = new LayerDrawable(new Drawable[] {d});
        thumb.setLayerInset(0, dp(4), dp(4), dp(4), dp(4));
        return thumb;
    }

    private Drawable switchTrack(int color) {
        GradientDrawable d = rounded(color, color, dp(13));
        d.setSize(dp(52), dp(26));
        return d;
    }

    /** A choice among a few, side by side. */
    TextView choiceChip(String s, float sizeSp) {
        TextView chip = text(s, sizeSp, colors.text, true);
        chip.setGravity(Gravity.CENTER);
        shrinkOnPress(chip);
        return chip;
    }

    void paintChoice(TextView chip, boolean on) {
        int fill = on ? colors.accent : colors.surface2;
        chip.setTextColor(on ? colors.onAccent : colors.text);
        chip.setBackground(touchable(rounded(fill, fill, dp(12)), dp(12)));
        chip.setSelected(on);
    }

    static GradientDrawable rounded(int fill, int stroke, int radiusPx) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fill);
        gd.setCornerRadius(radiusPx);
        gd.setStroke(2, stroke);
        return gd;
    }

    TextView intro(String s) {
        TextView tv = text(s, 13.5f, colors.text2, false);
        tv.setPadding(dp(4), dp(4), dp(4), dp(6));
        return tv;
    }

    TextView caption(String s) {
        TextView tv = text(s, 13, colors.text2, false);
        tv.setPadding(0, dp(4), 0, dp(4));
        return tv;
    }

    GradientDrawable swatchDrawable(int col, boolean selected) {
        GradientDrawable gd = new GradientDrawable();
        gd.setShape(GradientDrawable.OVAL);
        gd.setColor(col);
        gd.setStroke(selected ? dp(3) : dp(1), selected ? colors.text : colors.stroke);
        return gd;
    }

    int dp(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    /** A vector drawable at another size than its own. */
    private static final class SizedDrawable extends InsetDrawable {
        private final int size;

        SizedDrawable(Drawable d, int size) {
            super(d, 0);
            this.size = size;
        }

        @Override
        public int getIntrinsicWidth() {
            return size;
        }

        @Override
        public int getIntrinsicHeight() {
            return size;
        }
    }
}
