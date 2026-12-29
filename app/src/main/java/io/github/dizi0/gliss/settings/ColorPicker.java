package io.github.dizi0.gliss.settings;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.InsetDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.prefs.KeyboardTheme;

/** Colour picker shown over the page, above the test keyboard so the change is visible live. */
final class ColorPicker extends SettingsUi {

    private static final int[] PICKER_PRESETS = {
        Color.parseColor("#000000"), Color.parseColor("#121418"), Color.parseColor("#2B2F38"),
        Color.parseColor("#5B6170"), Color.parseColor("#C6CFDC"), Color.parseColor("#FFFFFF"),
        Color.parseColor("#FF5722"), Color.parseColor("#FF4081"), Color.parseColor("#BB86FC"),
        Color.parseColor("#5CA8FF"), Color.parseColor("#00E5FF"), Color.parseColor("#2ECC71"),
        Color.parseColor("#FFD54F"), Color.parseColor("#8D6E63"), Color.parseColor("#1A237E"),
        Color.parseColor("#004D40"), Color.parseColor("#4A148C"), Color.parseColor("#3E2723"),
    };

    private final FrameLayout host;
    private final Runnable onClosed;
    /** Closes the open panel as "Annuler"; null when none is open. */
    private Runnable cancelAction;

    ColorPicker(Context ctx, Palette colors, FrameLayout host, Runnable onClosed) {
        super(ctx, colors);
        this.host = host;
        this.onClosed = onClosed;
    }

    boolean isOpen() {
        return cancelAction != null;
    }

    /** Back button: closes the panel, false when none is open. */
    boolean cancel() {
        if (cancelAction == null) return false;
        cancelAction.run();
        return true;
    }

    /** The page behind it is gone, and the panel with it. */
    void forget() {
        cancelAction = null;
    }

    /**
     * Colour picker: ready-made colours plus hue / intensity / brightness sliders. The keyboard
     * follows each move; "Annuler" puts the previous colour back.
     */
    void open(String title, int initial, IntConsumer onPick) {
        float[] hsv = new float[3];
        Color.colorToHSV(initial, hsv);
        int[] chosen = {initial};

        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), dp(4));

        View preview = new View(ctx);
        TextView hex = text("", 13, colors.text2, false);
        hex.setGravity(Gravity.CENTER);
        box.addView(preview, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44)));
        box.addView(hex);

        SeekBar[] bars = new SeekBar[3];
        Runnable[] paintBars = new Runnable[1];
        Runnable show = () -> {
            preview.setBackground(rounded(chosen[0], colors.stroke, dp(12)));
            hex.setText(String.format("#%06X", chosen[0] & 0xFFFFFF));
            paintBars[0].run();
            onPick.accept(chosen[0]);
        };

        GridLayout grid = new GridLayout(ctx);
        grid.setColumnCount(6);
        grid.setPadding(0, dp(10), 0, dp(6));
        for (int c : PICKER_PRESETS) {
            View sw = new View(ctx);
            sw.setBackground(swatchDrawable(c, false));
            shrinkOnPress(sw);
            sw.setOnClickListener(v -> {
                Color.colorToHSV(c, hsv);
                chosen[0] = c;
                bars[0].setProgress(Math.round(hsv[0]));
                bars[1].setProgress(Math.round(hsv[1] * 100));
                bars[2].setProgress(Math.round(hsv[2] * 100));
                show.run();
            });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams();
            lp.width = dp(34);
            lp.height = dp(34);
            lp.setMargins(dp(4), dp(4), dp(4), dp(4));
            grid.addView(sw, lp);
        }
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        glp.gravity = Gravity.CENTER_HORIZONTAL;
        box.addView(grid, glp);

        String[] labels = {getString(R.string.look_hue), getString(R.string.look_saturation), getString(R.string.look_brightness)};
        int[] max = {359, 100, 100};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            box.addView(label(labels[i]));
            SeekBar bar = new SeekBar(ctx);
            bar.setMax(max[i]);
            bar.setProgressDrawable(new ColorDrawable(Color.TRANSPARENT));
            bar.setProgress(i == 0 ? Math.round(hsv[0]) : Math.round(hsv[i] * 100));
            bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override
                public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                    if (!fromUser) return;
                    hsv[idx] = idx == 0 ? p : p / 100f;
                    chosen[0] = Color.HSVToColor(hsv);
                    show.run();
                }

                @Override
                public void onStartTrackingTouch(SeekBar s) {
                }

                @Override
                public void onStopTrackingTouch(SeekBar s) {
                }
            });
            bars[i] = bar;
            box.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(36)));
        }
        // Each slider's track shows the colours it reaches from the current choice.
        paintBars[0] = () -> {
            int[] hues = new int[7];
            for (int k = 0; k < 7; k++) hues[k] = Color.HSVToColor(new float[] {k * 60f, 1f, 1f});
            bars[0].setBackground(track(hues));
            bars[1].setBackground(track(new int[] {
                Color.HSVToColor(new float[] {hsv[0], 0f, hsv[2]}),
                Color.HSVToColor(new float[] {hsv[0], 1f, hsv[2]})}));
            bars[2].setBackground(track(new int[] {
                Color.BLACK, Color.HSVToColor(new float[] {hsv[0], hsv[1], 1f})}));
        };
        preview.setBackground(rounded(initial, colors.stroke, dp(12)));
        hex.setText(String.format("#%06X", initial & 0xFFFFFF));
        paintBars[0].run();

        // Shown over the page, above the test keyboard, so the change is visible live.
        TextView heading = text(title, 18, colors.text, true);
        heading.setPadding(dp(20), dp(18), dp(20), dp(4));
        LinearLayout panel = new LinearLayout(ctx);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(rounded(colors.surface, colors.stroke, dp(20)));
        panel.setClickable(true);
        panel.addView(heading);
        ScrollView scroll = new ScrollView(ctx);
        scroll.addView(box);
        panel.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        LinearLayout actions = new LinearLayout(ctx);
        actions.setGravity(Gravity.END);
        actions.setPadding(dp(16), dp(8), dp(16), dp(16));
        TextView cancel = pill(getString(R.string.cancel), colors.surface2, colors.text);
        TextView ok = pill("OK", colors.accent, colors.onAccent);
        actions.addView(cancel);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        olp.setMarginStart(dp(10));
        actions.addView(ok, olp);
        panel.addView(actions);

        FrameLayout scrim = new FrameLayout(ctx);
        scrim.setBackgroundColor(Color.argb(150, 0, 0, 0));
        scrim.setPadding(dp(16), dp(16), dp(16), dp(16));
        scrim.addView(panel, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        Runnable close = () -> {
            host.removeView(scrim);
            cancelAction = null;
            onClosed.run();
        };
        Runnable putBack = () -> {
            onPick.accept(initial);
            close.run();
        };
        cancel.setOnClickListener(v -> putBack.run());
        scrim.setOnClickListener(v -> putBack.run());
        ok.setOnClickListener(v -> close.run());
        cancelAction = putBack;
        host.addView(scrim, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /**
     * A slim colour bar centred in the slider (36 dp tall), under its thumb. Painted into a small
     * bitmap rather than a gradient shader, which some GPUs (the emulator's) render badly.
     */
    private Drawable track(int[] colors) {
        int w = 96;
        int[] px = new int[w];
        for (int x = 0; x < w; x++) {
            float pos = x / (float) (w - 1) * (colors.length - 1);
            int i = Math.min(colors.length - 2, (int) pos);
            px[x] = KeyboardTheme.blend(colors[i], colors[i + 1], pos - i);
        }
        Bitmap bmp = Bitmap.createBitmap(px, w, 1, Bitmap.Config.ARGB_8888);
        BitmapDrawable bd = new BitmapDrawable(getResources(), bmp);
        bd.setFilterBitmap(true);
        return new InsetDrawable(bd, dp(16), dp(13), dp(16), dp(13));
    }
}
