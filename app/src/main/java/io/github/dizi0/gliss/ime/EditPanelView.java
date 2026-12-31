package io.github.dizi0.gliss.ime;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.KeyboardTheme;
import java.util.ArrayList;
import java.util.List;

/**
 * Editing & cursor navigation panel (Swype+E): D-pad arrows, Home/End, Selection toggle,
 * Select All, Copy, Cut, Paste, Undo, Backspace, and ABC to return to the keyboard.
 */
public final class EditPanelView extends LinearLayout {

    public interface Listener {
        void onEditKey(int keyCode, boolean selectHeld);
        void onEditAction(CandidatesBarView.ShortcutAction action);
        void onEditBackspace();
        void onEditClose();
    }

    private final List<TextView> normalKeys = new ArrayList<>();
    private final List<TextView> fnKeys = new ArrayList<>();
    private final TextView selectToggleBtn;
    private final TextView closeBtn;

    private Listener listener;
    private boolean selectHeld = false;
    private float keyRadiusPx;
    private KeyboardTheme theme = KeyboardTheme.BLACK;
    private int accent = KeyboardTheme.BLACK.defaultTrailColor;

    public EditPanelView(Context context) {
        super(context);
        setOrientation(VERTICAL);
        int p = dp(6);
        setPadding(p, p, p, p);

        // Row 0: Select All | ▲ | Copy | Cut
        LinearLayout r0 = row();
        r0.addView(actionBtn(context.getString(R.string.chip_select_all), CandidatesBarView.ShortcutAction.SELECT_ALL, true), lp(1f));
        r0.addView(dpadBtn("▲", KeyEvent.KEYCODE_DPAD_UP), lp(1.2f));
        r0.addView(actionBtn(context.getString(R.string.chip_copy), CandidatesBarView.ShortcutAction.COPY, true), lp(1f));
        r0.addView(actionBtn(context.getString(R.string.chip_cut), CandidatesBarView.ShortcutAction.CUT, true), lp(1f));
        addView(r0, rowLp());

        // Row 1: ◀ | Select toggle | ▶ | Paste
        LinearLayout r1 = row();
        r1.addView(dpadBtn("◀", KeyEvent.KEYCODE_DPAD_LEFT), lp(1f));
        selectToggleBtn = keyBtn(context.getString(R.string.edit_select), true);
        selectToggleBtn.setOnClickListener(v -> {
            selectHeld = !selectHeld;
            applyTheme(theme, accent);
        });
        r1.addView(selectToggleBtn, lp(1.2f));
        r1.addView(dpadBtn("▶", KeyEvent.KEYCODE_DPAD_RIGHT), lp(1f));
        r1.addView(actionBtn(context.getString(R.string.chip_paste), CandidatesBarView.ShortcutAction.PASTE, true), lp(1f));
        addView(r1, rowLp());

        // Row 2: ⇤ Home | ▼ | ⇥ End | ⌫ Backspace
        LinearLayout r2 = row();
        r2.addView(dpadBtn("⇤", KeyEvent.KEYCODE_MOVE_HOME), lp(1f));
        r2.addView(dpadBtn("▼", KeyEvent.KEYCODE_DPAD_DOWN), lp(1.2f));
        r2.addView(dpadBtn("⇥", KeyEvent.KEYCODE_MOVE_END), lp(1f));
        TextView bksp = keyBtn("⌫", true);
        bksp.setOnClickListener(v -> {
            if (listener != null) listener.onEditBackspace();
        });
        r2.addView(bksp, lp(1f));
        addView(r2, rowLp());

        // Row 3: ABC | 📋 Clipboard | ↶ Undo
        LinearLayout r3 = row();
        closeBtn = keyBtn("ABC", true);
        closeBtn.setOnClickListener(v -> {
            if (listener != null) listener.onEditClose();
        });
        r3.addView(closeBtn, lp(1.2f));
        r3.addView(actionBtn(context.getString(R.string.chip_clipboard), CandidatesBarView.ShortcutAction.CLIPBOARD, true), lp(1.2f));
        r3.addView(actionBtn(context.getString(R.string.chip_undo), CandidatesBarView.ShortcutAction.UNDO, true), lp(1.6f));
        addView(r3, rowLp());

        applyTheme(theme, accent);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void onShown() {
        selectHeld = false;
        applyTheme(theme, accent);
    }

    public void applyTheme(KeyboardTheme t, int accentColor) {
        this.theme = t;
        this.accent = accentColor;
        this.keyRadiusPx = new KeyboardPreferences(getContext()).getKeyShape().radiusDp
                * getResources().getDisplayMetrics().density;
        setBackgroundColor(t.boardBgColor);
        for (TextView tv : normalKeys) {
            styleKey(tv, t.keyBgColor, t.keyTextColor, 0);
        }
        for (TextView tv : fnKeys) {
            if (tv == selectToggleBtn && selectHeld) {
                styleKey(tv, accentColor, KeyboardTheme.onColor(accentColor), 0);
            } else if (tv == closeBtn) {
                styleKey(tv, t.enterColor(accentColor), KeyboardTheme.onColor(t.enterColor(accentColor)), 0);
            } else {
                styleKey(tv, t.fnKeyBgColor, t.keyTextColor, 0);
            }
        }
    }

    private void styleKey(TextView tv, int bg, int fg, int stroke) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bg);
        gd.setCornerRadius(keyRadiusPx);
        if (stroke != 0) gd.setStroke(dp(1), stroke);
        tv.setBackground(gd);
        tv.setTextColor(fg);
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(getContext());
        l.setOrientation(HORIZONTAL);
        return l;
    }

    private LayoutParams rowLp() {
        return new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f);
    }

    private LayoutParams lp(float w) {
        LayoutParams p = new LayoutParams(0, LayoutParams.MATCH_PARENT, w);
        int m = dp(3);
        p.setMargins(m, m, m, m);
        return p;
    }

    private TextView keyBtn(String label, boolean isFn) {
        TextView tv = new TextView(getContext());
        tv.setText(label);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        if (isFn) fnKeys.add(tv);
        else normalKeys.add(tv);
        return tv;
    }

    private TextView dpadBtn(String label, int keyCode) {
        TextView tv = keyBtn(label, false);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        tv.setOnClickListener(v -> {
            if (listener != null) listener.onEditKey(keyCode, selectHeld);
        });
        return tv;
    }

    private TextView actionBtn(String label, CandidatesBarView.ShortcutAction action, boolean isFn) {
        TextView tv = keyBtn(label, isFn);
        tv.setOnClickListener(v -> {
            if (listener != null) listener.onEditAction(action);
        });
        return tv;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
