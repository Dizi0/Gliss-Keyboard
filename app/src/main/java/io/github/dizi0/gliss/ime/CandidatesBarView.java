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
import android.view.animation.AccelerateInterpolator;
import android.view.animation.OvershootInterpolator;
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
        CLIPBOARD,
        HAND_MODE
    }

    public interface OnCandidateSelectedListener {
        void onCandidateSelected(int index, String word);
    }

    public interface OnCandidateLongPressListener {
        void onCandidateLongPressed(int index, String word);
    }

    public interface OnShortcutActionListener {
        void onShortcutAction(ShortcutAction action);
    }

    private static final int MAX_VISIBLE = 3;  // as on Swype: three words, easy to hit

    private final LinearLayout mainRow;
    private final LinearLayout emojiSearchPanel;
    private final HorizontalScrollView emojiSearchScroll;
    private final LinearLayout emojiSearchRow1;
    private final LinearLayout emojiSearchRow2;
    private final TextView emojiSearchQueryLabel;
    private final View emojiSearchMagIcon;
    private final TextView emojiSearchCloseBtn;
    private Runnable onEmojiSearchClose;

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
    private final Runnable hideFlash = this::dismissFlashAnimated;

    private OnCandidateSelectedListener listener;
    private OnCandidateLongPressListener longPressListener;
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
        setOrientation(VERTICAL);
        setBackgroundColor(barBgColor);

        emojiSearchPanel = new LinearLayout(context);
        emojiSearchPanel.setOrientation(VERTICAL);
        emojiSearchPanel.setVisibility(GONE);

        emojiSearchScroll = new HorizontalScrollView(context);
        emojiSearchScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout rowsWrap = new LinearLayout(context);
        rowsWrap.setOrientation(VERTICAL);
        rowsWrap.setPadding(dp(6), dp(4), dp(6), dp(2));
        emojiSearchRow1 = new LinearLayout(context);
        emojiSearchRow1.setOrientation(HORIZONTAL);
        emojiSearchRow2 = new LinearLayout(context);
        emojiSearchRow2.setOrientation(HORIZONTAL);
        rowsWrap.addView(emojiSearchRow1, new LayoutParams(LayoutParams.WRAP_CONTENT, dp(38)));
        rowsWrap.addView(emojiSearchRow2, new LayoutParams(LayoutParams.WRAP_CONTENT, dp(38)));
        emojiSearchScroll.addView(rowsWrap, new HorizontalScrollView.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
        emojiSearchPanel.addView(emojiSearchScroll, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        LinearLayout searchInputRow = new LinearLayout(context);
        searchInputRow.setOrientation(HORIZONTAL);
        searchInputRow.setGravity(Gravity.CENTER_VERTICAL);
        searchInputRow.setPadding(dp(6), dp(2), dp(8), dp(6));

        emojiSearchCloseBtn = iconButton(context, "←", 18);
        emojiSearchCloseBtn.setOnClickListener(v -> {
            if (onEmojiSearchClose != null) onEmojiSearchClose.run();
        });
        searchInputRow.addView(emojiSearchCloseBtn, new LayoutParams(dp(38), dp(34)));

        LinearLayout queryPill = new LinearLayout(context);
        queryPill.setOrientation(HORIZONTAL);
        queryPill.setGravity(Gravity.CENTER_VERTICAL);
        queryPill.setPadding(dp(10), dp(4), dp(12), dp(4));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(pillBgColor);
        pillBg.setCornerRadius(dp(16));
        queryPill.setBackground(pillBg);

        emojiSearchMagIcon = new SearchGlyph(context);
        queryPill.addView(emojiSearchMagIcon, new LayoutParams(dp(18), dp(18)));

        emojiSearchQueryLabel = new TextView(context);
        emojiSearchQueryLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        emojiSearchQueryLabel.setSingleLine(true);
        emojiSearchQueryLabel.setEllipsize(TextUtils.TruncateAt.END);
        emojiSearchQueryLabel.setPadding(dp(8), 0, 0, 0);
        queryPill.addView(emojiSearchQueryLabel, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));
        searchInputRow.addView(queryPill, new LayoutParams(0, dp(34), 1f));
        emojiSearchPanel.addView(searchInputRow, new LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        addView(emojiSearchPanel, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        mainRow = new LinearLayout(context);
        mainRow.setOrientation(HORIZONTAL);
        mainRow.setGravity(Gravity.CENTER_VERTICAL);
        addView(mainRow, new LayoutParams(LayoutParams.MATCH_PARENT, dp(42)));

        settingsButton = iconButton(context, "⚙", 18);
        settingsButton.setContentDescription(getContext().getString(R.string.bar_settings));
        settingsButton.setOnClickListener(v -> {
            if (onSettingsClick != null) {
                onSettingsClick.run();
            }
        });
        mainRow.addView(settingsButton, new LayoutParams(dp(44), LayoutParams.MATCH_PARENT));
        // Settings open with a long press on the Gliss key, as on the original Swype: the bar keeps
        // its room for suggestions. The button only shows if a host still asks for it.
        settingsButton.setVisibility(GONE);

        centerSlot = new FrameLayout(context);
        mainRow.addView(centerSlot, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));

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
        mainRow.addView(emojiBtn, new LayoutParams(dp(40), LayoutParams.MATCH_PARENT));
        // Emoji: from the 123 key held (with ABC, 123 and symbols), the button only takes room here.
        emojiBtn.setVisibility(GONE);

        shortcutsToggleBtn = iconButton(context, "✂", 16);
        shortcutsToggleBtn.setContentDescription(getContext().getString(R.string.bar_quick_edit));
        shortcutsToggleBtn.setOnClickListener(v -> toggleShortcutsBar());
        mainRow.addView(shortcutsToggleBtn, new LayoutParams(dp(40), LayoutParams.MATCH_PARENT));
        shortcutsToggleBtn.setVisibility(GONE);

        micBtn = new MicIcon(context);
        micBtn.setContentDescription(getContext().getString(R.string.bar_voice));
        micBtn.setColor(hintColor);
        micBtn.setOnClickListener(v -> {
            if (onMicClick != null) {
                onMicClick.run();
            }
        });
        mainRow.addView(micBtn, new LayoutParams(dp(42), LayoutParams.MATCH_PARENT));
    }

    /** Monochrome magnifying glass pictogram for the inline emoji search bar. */
    private static final class SearchGlyph extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        SearchGlyph(Context context) {
            super(context);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        void setColor(int color) {
            paint.setColor(color);
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            float cx = getWidth() * 0.44f;
            float cy = getHeight() * 0.44f;
            float r = 4.8f * d;
            paint.setStrokeWidth(1.6f * d);
            c.drawCircle(cx, cy, r, paint);
            float off = r * 0.72f;
            c.drawLine(cx + off, cy + off, cx + off + 3.6f * d, cy + off + 3.6f * d, paint);
        }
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

    public void setOnCandidateLongPressListener(OnCandidateLongPressListener longPressListener) {
        this.longPressListener = longPressListener;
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
        emojiSearchCloseBtn.setTextColor(hintColor);
        ((SearchGlyph) emojiSearchMagIcon).setColor(hintColor);
        emojiSearchQueryLabel.setTextColor(textColor);
        emojiSearchQueryLabel.setHintTextColor(hintColor);
        if (emojiSearchQueryLabel.getParent() instanceof View) {
            GradientDrawable pillBg = new GradientDrawable();
            pillBg.setColor(pillBgColor);
            pillBg.setCornerRadius(dp(16));
            ((View) emojiSearchQueryLabel.getParent()).setBackground(pillBg);
        }
        stylePreviewPill();
    }

    /** Shows the 2-row horizontally scrollable emoji search panel above the keyboard. */
    public void showEmojiSearch(String query, List<String> emojis, Runnable onClose) {
        this.onEmojiSearchClose = onClose;
        removeCallbacks(hideFlash);
        mainRow.setVisibility(GONE);
        emojiSearchPanel.setVisibility(VISIBLE);
        emojiSearchQueryLabel.setHint(getContext().getString(R.string.emoji_search_hint));
        emojiSearchQueryLabel.setText(query != null ? query : "");
        emojiSearchRow1.removeAllViews();
        emojiSearchRow2.removeAllViews();
        if (emojis != null) {
            for (int i = 0; i < emojis.size(); i++) {
                String e = emojis.get(i);
                TextView tv = new TextView(getContext());
                tv.setText(e);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 23);
                tv.setGravity(Gravity.CENTER);
                tv.setOnClickListener(v -> {
                    if (listener != null) listener.onCandidateSelected(0, e);
                });
                LayoutParams lp = new LayoutParams(dp(42), LayoutParams.MATCH_PARENT);
                if (i % 2 == 0) {
                    emojiSearchRow1.addView(tv, lp);
                } else {
                    emojiSearchRow2.addView(tv, lp);
                }
            }
        }
        emojiSearchScroll.scrollTo(0, 0);
    }

    public void hideEmojiSearch() {
        emojiSearchPanel.setVisibility(GONE);
        mainRow.setVisibility(VISIBLE);
    }

    private void stylePreviewPill() {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(pillBgColor);
        gd.setCornerRadius(dp(16));
        gd.setStroke(dp(1), primaryColor);
        livePreviewLabel.setBackground(gd);
        livePreviewLabel.setTextColor(primaryColor);
    }

    private void resetPillAndScrollAnim() {
        livePreviewLabel.animate().cancel();
        livePreviewLabel.setScaleX(1f);
        livePreviewLabel.setScaleY(1f);
        livePreviewLabel.setAlpha(1f);
        scrollView.animate().cancel();
        scrollView.setAlpha(1f);
    }

    /** Centered real-time word preview (or shortcut preview) while the finger is swiping. */
    public void setLivePreviewText(String text) {
        removeCallbacks(hideFlash);
        resetPillAndScrollAnim();
        if (text == null || text.isEmpty()) {
            livePreviewLabel.setVisibility(View.GONE);
            scrollView.setVisibility(View.VISIBLE);
            if (container.getChildCount() == 0 && !showingShortcuts) {
                showIdleToolbar();
            }
            return;
        }
        showingShortcuts = false;
        shortcutsToggleBtn.setTextColor(hintColor);
        stylePreviewPill();
        livePreviewLabel.setText(text);
        scrollView.setVisibility(View.INVISIBLE);
        livePreviewLabel.setVisibility(View.VISIBLE);
    }

    /** Shows a short animated status message in the center pill, then restores the idle toolbar. */
    public void flashMessage(String text) {
        container.removeAllViews();
        setLivePreviewText(text);
        livePreviewLabel.setScaleX(0.72f);
        livePreviewLabel.setScaleY(1.18f);
        livePreviewLabel.setAlpha(0f);
        livePreviewLabel.animate()
                .scaleX(1f)
                .scaleY(1f)
                .alpha(1f)
                .setDuration(200L)
                .setInterpolator(new OvershootInterpolator(1.6f))
                .start();
        postDelayed(hideFlash, 1100L);
    }

    private void dismissFlashAnimated() {
        if (livePreviewLabel.getVisibility() != View.VISIBLE) {
            setLivePreviewText(null);
            return;
        }
        livePreviewLabel.animate().cancel();
        livePreviewLabel.animate()
                .scaleX(0.78f)
                .scaleY(0.84f)
                .alpha(0f)
                .setDuration(160L)
                .setInterpolator(new AccelerateInterpolator())
                .withEndAction(() -> {
                    livePreviewLabel.setScaleX(1f);
                    livePreviewLabel.setScaleY(1f);
                    livePreviewLabel.setAlpha(1f);
                    livePreviewLabel.setVisibility(View.GONE);
                    scrollView.setVisibility(View.VISIBLE);
                    if (container.getChildCount() == 0 && !showingShortcuts) {
                        showIdleToolbar();
                    }
                    scrollView.setAlpha(0f);
                    scrollView.animate().alpha(1f).setDuration(120L).start();
                })
                .start();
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
        resetPillAndScrollAnim();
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
        resetPillAndScrollAnim();
        showingShortcuts = false;
        shortcutsToggleBtn.setTextColor(hintColor);
        livePreviewLabel.setVisibility(View.GONE);
        scrollView.setVisibility(View.VISIBLE);
        container.removeAllViews();
        if (list == null || list.isEmpty()) {
            showIdleToolbar();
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

    /** Shows clean monochrome module pictograms (Settings, Clipboard, Emoji, Cursor Edit) when idle. */
    private void showIdleToolbar() {
        addIdleToolView(new GearGlyph(getContext()), getContext().getString(R.string.bar_settings), () -> {
            if (onSettingsClick != null) onSettingsClick.run();
        });
        addIdleToolView(new ClipboardGlyph(getContext()), getContext().getString(R.string.chip_clipboard), () -> {
            if (shortcutListener != null) shortcutListener.onShortcutAction(ShortcutAction.CLIPBOARD);
        });
        addIdleToolView(new SmileyGlyph(getContext()), getContext().getString(R.string.bar_emoji), () -> {
            if (onEmojiClick != null) onEmojiClick.run();
        });
        addIdleToolView(new EditPadGlyph(getContext()), getContext().getString(R.string.chip_edit), () -> {
            if (shortcutListener != null) shortcutListener.onShortcutAction(ShortcutAction.EDIT);
        });
        addIdleToolView(new HandModeGlyph(getContext()), getContext().getString(R.string.bar_hand_mode), () -> {
            if (shortcutListener != null) shortcutListener.onShortcutAction(ShortcutAction.HAND_MODE);
        });
    }

    /** Monochrome split/one-hand layout pictogram for the idle toolbar. */
    private final class HandModeGlyph extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        HandModeGlyph(Context context) {
            super(context);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            paint.setColor(hintColor);
            paint.setStrokeWidth(1.5f * d);
            // Two separated half-keyboard panels showing the split-keyboard action
            float gap = 2.4f * d;
            float halfW = 7.2f * d;
            float halfH = 5.5f * d;
            r.set(cx - gap * 0.5f - halfW, cy - halfH, cx - gap * 0.5f, cy + halfH);
            c.drawRoundRect(r, 1.8f * d, 1.8f * d, paint);
            r.set(cx + gap * 0.5f, cy - halfH, cx + gap * 0.5f + halfW, cy + halfH);
            c.drawRoundRect(r, 1.8f * d, 1.8f * d, paint);
        }
    }

    private void addIdleToolView(View v, String desc, Runnable action) {
        v.setContentDescription(desc);
        v.setOnClickListener(view -> action.run());
        container.addView(v, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
    }

    /** Monochrome gear pictogram for Settings. */
    private final class GearGlyph extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        GearGlyph(Context context) {
            super(context);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            paint.setColor(hintColor);
            paint.setStrokeWidth(1.5f * d);
            c.drawCircle(cx, cy, 3.0f * d, paint);
            c.drawCircle(cx, cy, 6.2f * d, paint);
            for (int i = 0; i < 8; i++) {
                double a = i * Math.PI / 4.0;
                float cos = (float) Math.cos(a);
                float sin = (float) Math.sin(a);
                c.drawLine(cx + cos * 6.4f * d, cy + sin * 6.4f * d,
                        cx + cos * 8.4f * d, cy + sin * 8.4f * d, paint);
            }
        }
    }

    /** Monochrome smiley pictogram for Emoji panel. */
    private final class SmileyGlyph extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        SmileyGlyph(Context context) {
            super(context);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            paint.setColor(hintColor);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f * d);
            c.drawCircle(cx, cy, 7.6f * d, paint);
            r.set(cx - 4.0f * d, cy - 2.0f * d, cx + 4.0f * d, cy + 4.2f * d);
            c.drawArc(r, 15f, 150f, false, paint);
            paint.setStyle(Paint.Style.FILL);
            c.drawCircle(cx - 2.6f * d, cy - 2.2f * d, 1.1f * d, paint);
            c.drawCircle(cx + 2.6f * d, cy - 2.2f * d, 1.1f * d, paint);
        }
    }

    /** Monochrome cursor/text-edit pictogram (I-beam with left/right arrows) for Edit pad. */
    private final class EditPadGlyph extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

        EditPadGlyph(Context context) {
            super(context);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            paint.setColor(hintColor);
            paint.setStrokeWidth(1.6f * d);
            // Center I-beam
            c.drawLine(cx, cy - 7.0f * d, cx, cy + 7.0f * d, paint);
            c.drawLine(cx - 2.5f * d, cy - 7.0f * d, cx + 2.5f * d, cy - 7.0f * d, paint);
            c.drawLine(cx - 2.5f * d, cy + 7.0f * d, cx + 2.5f * d, cy + 7.0f * d, paint);
            // Left arrow <
            c.drawLine(cx - 5.0f * d, cy - 2.8f * d, cx - 8.2f * d, cy, paint);
            c.drawLine(cx - 8.2f * d, cy, cx - 5.0f * d, cy + 2.8f * d, paint);
            // Right arrow >
            c.drawLine(cx + 5.0f * d, cy - 2.8f * d, cx + 8.2f * d, cy, paint);
            c.drawLine(cx + 8.2f * d, cy, cx + 5.0f * d, cy + 2.8f * d, paint);
        }
    }

    /** Monochrome clipboard pictogram for the idle toolbar. */
    private final class ClipboardGlyph extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        ClipboardGlyph(Context context) {
            super(context);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            float cx = getWidth() * 0.5f;
            float cy = getHeight() * 0.5f;
            paint.setColor(hintColor);
            paint.setStrokeWidth(1.5f * d);
            r.set(cx - 5.5f * d, cy - 6.5f * d, cx + 5.5f * d, cy + 7.5f * d);
            c.drawRoundRect(r, 1.5f * d, 1.5f * d, paint);
            r.set(cx - 2.8f * d, cy - 8.2f * d, cx + 2.8f * d, cy - 5.2f * d);
            c.drawRoundRect(r, 1f * d, 1f * d, paint);
        }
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
        tv.setOnLongClickListener(v -> {
            if (longPressListener != null) {
                longPressListener.onCandidateLongPressed(index, word);
                return true;
            }
            return false;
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
