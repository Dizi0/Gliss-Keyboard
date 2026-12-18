package io.github.dizi0.gliss.ime;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.dizi0.gliss.prefs.KeyboardTheme;
import java.util.ArrayList;
import java.util.List;

/**
 * Gamepad / controller panel: cross D-pad (Up/Down/Left/Right) on the left,
 * A / B action buttons on the right, and ABC to return to the keyboard.
 */
public final class GamepadPanelView extends LinearLayout {

    public interface Listener {
        void onGamepadKeyEvent(int keyCode, int action);
        void onGamepadClose();
    }

    private final List<TextView> padButtons = new ArrayList<>();
    private final TextView btnA;
    private final TextView btnB;
    private final TextView closeBtn;

    private Listener listener;
    private KeyboardTheme theme = KeyboardTheme.OBSIDIAN_BLUE;
    private int accent = KeyboardTheme.OBSIDIAN_BLUE.defaultTrailColor;

    public GamepadPanelView(Context context) {
        super(context);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        int p = dp(10);
        setPadding(p, p, p, p);

        // Left: 3x3 cross D-pad
        LinearLayout dpadCol = new LinearLayout(context);
        dpadCol.setOrientation(VERTICAL);
        dpadCol.setGravity(Gravity.CENTER);

        LinearLayout topRow = row();
        topRow.addView(spacer(), cellLp());
        topRow.addView(padBtn("▲", KeyEvent.KEYCODE_DPAD_UP), cellLp());
        topRow.addView(spacer(), cellLp());
        dpadCol.addView(topRow, rowLp());

        LinearLayout midRow = row();
        midRow.addView(padBtn("◀", KeyEvent.KEYCODE_DPAD_LEFT), cellLp());
        midRow.addView(spacer(), cellLp());
        midRow.addView(padBtn("▶", KeyEvent.KEYCODE_DPAD_RIGHT), cellLp());
        dpadCol.addView(midRow, rowLp());

        LinearLayout botRow = row();
        botRow.addView(spacer(), cellLp());
        botRow.addView(padBtn("▼", KeyEvent.KEYCODE_DPAD_DOWN), cellLp());
        botRow.addView(spacer(), cellLp());
        dpadCol.addView(botRow, rowLp());

        addView(dpadCol, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1.35f));

        // Center: ABC return button
        LinearLayout centerCol = new LinearLayout(context);
        centerCol.setOrientation(VERTICAL);
        centerCol.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        closeBtn = makeBtn("ABC", 14f);
        closeBtn.setOnClickListener(v -> {
            if (listener != null) listener.onGamepadClose();
        });
        LayoutParams closeLp = new LayoutParams(dp(64), dp(42));
        closeLp.bottomMargin = dp(4);
        centerCol.addView(closeBtn, closeLp);
        addView(centerCol, new LayoutParams(0, LayoutParams.MATCH_PARENT, 0.65f));

        // Right: B & A controller buttons (diagonal stagger like a classic gamepad)
        LinearLayout abCol = new LinearLayout(context);
        abCol.setOrientation(HORIZONTAL);
        abCol.setGravity(Gravity.CENTER);

        LinearLayout bWrap = new LinearLayout(context);
        bWrap.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        bWrap.setPadding(0, dp(28), dp(6), 0);
        btnB = actionPadBtn("B", KeyEvent.KEYCODE_BUTTON_B);
        bWrap.addView(btnB, new LayoutParams(dp(66), dp(66)));

        LinearLayout aWrap = new LinearLayout(context);
        aWrap.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        aWrap.setPadding(dp(6), 0, 0, dp(28));
        btnA = actionPadBtn("A", KeyEvent.KEYCODE_BUTTON_A);
        aWrap.addView(btnA, new LayoutParams(dp(66), dp(66)));

        abCol.addView(bWrap, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        abCol.addView(aWrap, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        addView(abCol, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1.25f));

        applyTheme(theme, accent);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void applyTheme(KeyboardTheme theme, int accentColor) {
        this.theme = theme;
        this.accent = accentColor;
        setBackgroundColor(theme.boardBgColor);

        for (TextView tv : padButtons) {
            styleRounded(tv, theme.keyBgColor, theme.keyTextColor, dp(12), false);
        }
        styleRounded(closeBtn, theme.fnKeyBgColor, theme.keyTextColor, dp(12), false);
        styleRounded(btnA, accentColor, Color.parseColor("#0D1117"), dp(33), true);
        styleRounded(btnB, theme.fnKeyBgColor, accentColor, dp(33), true);
    }

    private void styleRounded(TextView tv, int bg, int fg, int radiusPx, boolean boldBorder) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bg);
        gd.setCornerRadius(radiusPx);
        gd.setStroke(dp(boldBorder ? 2 : 1), boldBorder ? accent : Color.argb(50, 255, 255, 255));
        tv.setBackground(gd);
        tv.setTextColor(fg);
    }

    private TextView padBtn(String label, int keyCode) {
        TextView tv = makeBtn(label, 19f);
        padButtons.add(tv);
        attachHoldKey(tv, keyCode);
        return tv;
    }

    private TextView actionPadBtn(String label, int keyCode) {
        TextView tv = makeBtn(label, 20f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        attachHoldKey(tv, keyCode);
        return tv;
    }

    private void attachHoldKey(TextView tv, int keyCode) {
        tv.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    v.setPressed(true);
                    v.animate().scaleX(0.92f).scaleY(0.92f).setDuration(60L).start();
                    if (listener != null) listener.onGamepadKeyEvent(keyCode, KeyEvent.ACTION_DOWN);
                    return true;
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.setPressed(false);
                    v.animate().scaleX(1f).scaleY(1f).setDuration(80L).start();
                    if (listener != null) listener.onGamepadKeyEvent(keyCode, KeyEvent.ACTION_UP);
                    return true;
                }
            }
            return false;
        });
    }

    private TextView makeBtn(String label, float sp) {
        TextView tv = new TextView(getContext());
        tv.setText(label);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return tv;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(getContext());
        r.setOrientation(HORIZONTAL);
        return r;
    }

    private View spacer() {
        return new View(getContext());
    }

    private LayoutParams rowLp() {
        return new LayoutParams(LayoutParams.WRAP_CONTENT, 0, 1f);
    }

    private LayoutParams cellLp() {
        LayoutParams lp = new LayoutParams(dp(48), LayoutParams.MATCH_PARENT);
        int m = dp(2);
        lp.setMargins(m, m, m, m);
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
