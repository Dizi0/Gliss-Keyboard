package io.github.dizi0.gliss.ime;

import io.github.dizi0.gliss.R;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.dizi0.gliss.engine.SwipeEngine;
import io.github.dizi0.gliss.prefs.KeyboardTheme;
import java.util.List;

/**
 * Bar above the keys:
 * - voice typing button (right; emoji: 123 key held); settings: long press on the Gliss key; copy / paste:
 *   Gliss key drawn to C / V... (the old quick-edit toggle is hidden)
 * - centered live word preview while swiping (or a short status message, e.g. new language)
 * - suggestions after a swipe / while tap-typing, the first one highlighted
 * - or the quick edit shortcuts (select all, copy, cut, paste, undo)
 */
public final class CandidatesBarView extends LinearLayout {

    public enum ShortcutAction {
        SELECT_ALL,
        COPY,
        CUT,
        PASTE,
        UNDO,
        EDIT,
        CLIPBOARD
    }

    public interface OnCandidateSelectedListener {
        void onCandidateSelected(int index, String word);
    }

    public interface OnShortcutActionListener {
        void onShortcutAction(ShortcutAction action);
    }

    private static final int MAX_VISIBLE = 3;  // as on Swype: three words, easy to hit

    private final TextView settingsButton;
    private final FrameLayout centerSlot;
    private final TextView livePreviewLabel;
    private final HorizontalScrollView scrollView;
    private final LinearLayout container;
    private final TextView shortcutsToggleBtn;
    private final TextView emojiBtn;
    private final MicIcon micBtn;
    private Runnable onMicClick;
    private boolean micActive;
    private Runnable onEmojiClick;
    private final Runnable hideFlash = () -> setLivePreviewText(null);

    private OnCandidateSelectedListener listener;
    private OnShortcutActionListener shortcutListener;
    private Runnable onSettingsClick;

    private int barBgColor = KeyboardTheme.OBSIDIAN_BLUE.barBgColor;
    private int primaryColor = KeyboardTheme.OBSIDIAN_BLUE.defaultTrailColor;
    private int pillBgColor = KeyboardTheme.OBSIDIAN_BLUE.fnKeyBgColor;
    private int textColor = KeyboardTheme.OBSIDIAN_BLUE.keyTextColor;
    private int hintColor = KeyboardTheme.OBSIDIAN_BLUE.hintTextColor;
    private boolean showingShortcuts = false;

    public CandidatesBarView(Context context) {
        super(context);
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setBackgroundColor(barBgColor);

        settingsButton = iconButton(context, "⚙", 18);
        settingsButton.setContentDescription(getContext().getString(R.string.bar_settings));
        settingsButton.setOnClickListener(v -> {
            if (onSettingsClick != null) {
                onSettingsClick.run();
            }
        });
        addView(settingsButton, new LayoutParams(dp(44), LayoutParams.MATCH_PARENT));
        // Settings open with a long press on the Gliss key, as on the original Swype: the bar keeps
        // its room for suggestions. The button only shows if a host still asks for it.
        settingsButton.setVisibility(GONE);

        centerSlot = new FrameLayout(context);
        addView(centerSlot, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));

        livePreviewLabel = new TextView(context);
        livePreviewLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        livePreviewLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        livePreviewLabel.setGravity(Gravity.CENTER);
        livePreviewLabel.setSingleLine(true);
        livePreviewLabel.setEllipsize(TextUtils.TruncateAt.END);
        livePreviewLabel.setPadding(dp(18), dp(4), dp(18), dp(4));
        livePreviewLabel.setVisibility(View.GONE);
        centerSlot.addView(livePreviewLabel, new FrameLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        scrollView = new HorizontalScrollView(context);
        scrollView.setHorizontalScrollBarEnabled(false);
        scrollView.setFillViewport(true);
        container = new LinearLayout(context);
        container.setOrientation(HORIZONTAL);
        container.setGravity(Gravity.CENTER_VERTICAL);
        scrollView.addView(container, new HorizontalScrollView.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        centerSlot.addView(scrollView, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        emojiBtn = iconButton(context, "☺︎", 20);  // text-style smiley, tinted like the other icons
        emojiBtn.setContentDescription(getContext().getString(R.string.bar_emoji));
        emojiBtn.setOnClickListener(v -> {
            if (onEmojiClick != null) {
                onEmojiClick.run();
            }
        });
        addView(emojiBtn, new LayoutParams(dp(40), LayoutParams.MATCH_PARENT));
        // Emoji: from the 123 key held (with ABC, 123 and symbols), the button only takes room here.
        emojiBtn.setVisibility(GONE);

        shortcutsToggleBtn = iconButton(context, "✂", 16);
        shortcutsToggleBtn.setContentDescription(getContext().getString(R.string.bar_quick_edit));
        shortcutsToggleBtn.setOnClickListener(v -> toggleShortcutsBar());
        addView(shortcutsToggleBtn, new LayoutParams(dp(40), LayoutParams.MATCH_PARENT));
        shortcutsToggleBtn.setVisibility(GONE);

        micBtn = new MicIcon(context);
        micBtn.setContentDescription(getContext().getString(R.string.bar_voice));
        micBtn.setColor(hintColor);
        micBtn.setOnClickListener(v -> {
            if (onMicClick != null) {
                onMicClick.run();
            }
        });
        addView(micBtn, new LayoutParams(dp(42), LayoutParams.MATCH_PARENT));
    }

    /** Microphone outline, drawn so it takes the theme colour like the other icons. */
    private static final class MicIcon extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        MicIcon(Context context) {
            super(context);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            setClickable(true);
        }

        void setColor(int color) {
            paint.setColor(color);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            paint.setStrokeWidth(1.8f * d);
            float w = 3.6f * d;   // capsule half width
            float top = cy - 8.5f * d;
            float bot = cy + 2.5f * d;
            r.set(cx - w, top, cx + w, bot);
            c.drawRoundRect(r, w, w, paint);
            float a = 6.3f * d;   // cradle
            r.set(cx - a, cy - 4.5f * d, cx + a, cy + 6.3f * d);
            c.drawArc(r, 0f, 180f, false, paint);
            c.drawLine(cx, cy + 6.3f * d, cx, cy + 9.5f * d, paint);
            c.drawLine(cx - 3.5f * d, cy + 9.5f * d, cx + 3.5f * d, cy + 9.5f * d, paint);
        }
    }

    private TextView iconButton(Context context, String glyph, int sizeSp) {
        TextView tv = new TextView(context);
        tv.setText(glyph);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        tv.setTextColor(hintColor);
        tv.setGravity(Gravity.CENTER);
        return tv;
    }

    public void setOnCandidateSelectedListener(OnCandidateSelectedListener listener) {
        this.listener = listener;
    }

    public void setOnShortcutActionListener(OnShortcutActionListener shortcutListener) {
        this.shortcutListener = shortcutListener;
    }

    public void setOnEmojiClickListener(Runnable onEmojiClick) {
        this.onEmojiClick = onEmojiClick;
    }

    /** Microphone in the accent colour while dictation listens. */
    public void setMicActive(boolean active) {
        micActive = active;
        micBtn.setColor(active ? primaryColor : hintColor);
    }

    /** Microphone button: voice typing. */
    public void setOnMicClickListener(Runnable onMicClick) {
        this.onMicClick = onMicClick;
    }

    public void setOnSettingsClickListener(Runnable onSettingsClick) {
        this.onSettingsClick = onSettingsClick;
    }

    public void applyTheme(KeyboardTheme theme, int accentColor) {
        this.barBgColor = theme.barBgColor;
        this.primaryColor = accentColor;
        this.pillBgColor = theme.fnKeyBgColor;
        this.textColor = theme.keyTextColor;
        this.hintColor = theme.hintTextColor;
        setBackgroundColor(barBgColor);
        settingsButton.setTextColor(hintColor);
        emojiBtn.setTextColor(hintColor);
        micBtn.setColor(micActive ? primaryColor : hintColor);
        shortcutsToggleBtn.setTextColor(showingShortcuts ? primaryColor : hintColor);
        stylePreviewPill();
    }

    private void stylePreviewPill() {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(pillBgColor);
        gd.setCornerRadius(dp(16));
        gd.setStroke(dp(1), primaryColor);
        livePreviewLabel.setBackground(gd);
        livePreviewLabel.setTextColor(primaryColor);
    }

    /** Centered real-time word preview (or shortcut preview) while the finger is swiping. */
    public void setLivePreviewText(String text) {
        removeCallbacks(hideFlash);
        if (text == null || text.isEmpty()) {
            livePreviewLabel.setVisibility(View.GONE);
            scrollView.setVisibility(View.VISIBLE);
            return;
        }
        showingShortcuts = false;
        shortcutsToggleBtn.setTextColor(hintColor);
        stylePreviewPill();
        livePreviewLabel.setText(text);
        scrollView.setVisibility(View.INVISIBLE);
        livePreviewLabel.setVisibility(View.VISIBLE);
    }

    /** Shows a short status message in the center pill (e.g. the new writing language). */
    public void flashMessage(String text) {
        container.removeAllViews();
        setLivePreviewText(text);
        postDelayed(hideFlash, 1100L);
    }

    public void toggleShortcutsBar() {
        if (showingShortcuts) {
            showingShortcuts = false;
            shortcutsToggleBtn.setTextColor(hintColor);
            container.removeAllViews();
        } else {
            showShortcutsBar();
        }
    }

    public void showShortcutsBar() {
        removeCallbacks(hideFlash);
        showingShortcuts = true;
        livePreviewLabel.setVisibility(View.GONE);
        scrollView.setVisibility(View.VISIBLE);
        shortcutsToggleBtn.setTextColor(primaryColor);
        container.removeAllViews();

        addShortcutChip(getContext().getString(R.string.chip_clipboard), ShortcutAction.CLIPBOARD);
        addShortcutChip(getContext().getString(R.string.chip_edit), ShortcutAction.EDIT);
        addShortcutChip(getContext().getString(R.string.chip_select_all), ShortcutAction.SELECT_ALL);
        addShortcutChip(getContext().getString(R.string.chip_copy), ShortcutAction.COPY);
        addShortcutChip(getContext().getString(R.string.chip_cut), ShortcutAction.CUT);
        addShortcutChip(getContext().getString(R.string.chip_paste), ShortcutAction.PASTE);
        addShortcutChip(getContext().getString(R.string.chip_undo), ShortcutAction.UNDO);
        scrollView.scrollTo(0, 0);
    }

    private void addShortcutChip(String label, ShortcutAction action) {
        TextView tv = new TextView(getContext());
        tv.setText(label);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setPadding(dp(12), dp(6), dp(12), dp(6));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(pillBgColor);
        bg.setCornerRadius(dp(14));
        tv.setBackground(bg);

        LayoutParams lp = new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(4);
        lp.rightMargin = dp(4);
        tv.setOnClickListener(v -> {
            if (shortcutListener != null) {
                shortcutListener.onShortcutAction(action);
            }
        });
        container.addView(tv, lp);
    }

    public void setCandidateItems(List<SwipeEngine.CandidateItem> list) {
        removeCallbacks(hideFlash);
        showingShortcuts = false;
        shortcutsToggleBtn.setTextColor(hintColor);
        livePreviewLabel.setVisibility(View.GONE);
        scrollView.setVisibility(View.VISIBLE);
        container.removeAllViews();
        if (list == null || list.isEmpty()) {
            return;
        }
        int count = Math.min(list.size(), MAX_VISIBLE);
        // Center-first layout (like Gboard/Swype): put the #1 best candidate in the middle slot
        // [ #2 | #1 | #3 ] when 3 candidates are shown, keeping true rank indices for callbacks.
        int[] order = count == 3 ? new int[] {1, 0, 2} : null;
        for (int i = 0; i < count; i++) {
            if (i > 0) {
                addDivider();
            }
            int idx = order != null ? order[i] : i;
            addCandidateChip(idx, list.get(idx).word, count);
        }
        scrollView.scrollTo(0, 0);
    }

    private void addDivider() {
        View d = new View(getContext());
        d.setBackgroundColor(Color.argb(60, Color.red(hintColor), Color.green(hintColor), Color.blue(hintColor)));
        LayoutParams lp = new LayoutParams(dp(1), dp(18));
        container.addView(d, lp);
    }

    private void addCandidateChip(int index, String word, int count) {
        TextView tv = new TextView(getContext());
        tv.setText(word);
        tv.setSingleLine(true);
        tv.setGravity(Gravity.CENTER);
        tv.setTextColor(index == 0 ? primaryColor : textColor);
        tv.setTypeface(Typeface.create("sans-serif-medium", index == 0 ? Typeface.BOLD : Typeface.NORMAL));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        tv.setPadding(dp(14), dp(8), dp(14), dp(8));
        tv.setOnClickListener(v -> {
            if (listener != null) {
                listener.onCandidateSelected(index, word);
            }
        });
        // Up to 3 suggestions share the bar evenly (Swype style); more become scrollable.
        LayoutParams lp = count <= 3
                ? new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                : new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT);
        container.addView(tv, lp);
    }

    private int dp(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }
}
