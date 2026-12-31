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
import android.view.ViewGroup;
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
        default void onHandModeSelected(QwertyLayoutModel.HandMode mode) {}
        default void onGamepadRequested() {}
    }

    private QwertyLayoutModel.HandMode currentHandMode = QwertyLayoutModel.HandMode.NORMAL;
    private boolean incognitoMode = false;
    private static final OvershootInterpolator FLASH_IN_INTERP = new OvershootInterpolator(1.6f);
    private static final AccelerateInterpolator FLASH_OUT_INTERP = new AccelerateInterpolator();

    public void setCurrentHandMode(QwertyLayoutModel.HandMode mode) {
        this.currentHandMode = mode != null ? mode : QwertyLayoutModel.HandMode.NORMAL;
    }

    public void setIncognitoMode(boolean incognito) {
        if (this.incognitoMode != incognito) {
            this.incognitoMode = incognito;
            if (container.getChildCount() == 0 && !showingShortcuts) {
                showIdleToolbar();
            }
        }
    }

    public void dismissPopups() {
        dismissHandModePopup();
    }

    @Override
    protected void onDetachedFromWindow() {
        dismissHandModePopup();
        removeCallbacks(hideFlash);
        super.onDetachedFromWindow();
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
    /** Logins drawn by Android ({@link InlineAutofill}): over the suggestions while there are some. */
    private final HorizontalScrollView autofillScroll;
    private final LinearLayout autofillRow;
    private final FrameLayout autofillPinned;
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

    private int barBgColor = KeyboardTheme.BLACK.barBgColor;
    private int primaryColor = KeyboardTheme.BLACK.defaultTrailColor;
    private int pillBgColor = KeyboardTheme.BLACK.fnKeyBgColor;
    private int textColor = KeyboardTheme.BLACK.keyTextColor;
    private int hintColor = KeyboardTheme.BLACK.hintTextColor;
    /** On the bar itself; textColor and pillHintColor are for its pills, which look like keys. */
    private int barTextColor = KeyboardTheme.BLACK.boardTextColor;
    private int pillHintColor = KeyboardTheme.BLACK.hintTextColor;
    /** The accent where it is written with, not filled with: some, like yellow, cannot be read. */
    private int accentOnBar = primaryColor;
    private int accentOnPill = primaryColor;
    private boolean showingShortcuts = false;
    private List<SwipeEngine.CandidateItem> shownItems;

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

        autofillScroll = new HorizontalScrollView(context);
        autofillScroll.setHorizontalScrollBarEnabled(false);
        autofillScroll.setVisibility(GONE);
        autofillRow = new LinearLayout(context);
        autofillRow.setGravity(Gravity.CENTER_VERTICAL);
        autofillRow.setPadding(dp(4), 0, dp(4), 0);
        autofillScroll.addView(autofillRow, new HorizontalScrollView.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        autofillScroll.getViewTreeObserver().addOnScrollChangedListener(this::clipAutofill);
        autofillScroll.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> clipAutofill());
        centerSlot.addView(autofillScroll, new FrameLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        autofillPinned = new FrameLayout(context);
        mainRow.addView(autofillPinned, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));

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
        micBtn.setColor(active ? accentOnBar : hintColor);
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
        this.hintColor = theme.boardHintColor;
        this.pillHintColor = theme.hintTextColor;
        this.barTextColor = theme.boardTextColor;
        this.accentOnBar = KeyboardTheme.readable(accentColor, barBgColor, barTextColor);
        this.accentOnPill = KeyboardTheme.readable(accentColor, pillBgColor, textColor);
        setBackgroundColor(barBgColor);
        settingsButton.setTextColor(hintColor);
        emojiBtn.setTextColor(hintColor);
        micBtn.setColor(micActive ? accentOnBar : hintColor);
        shortcutsToggleBtn.setTextColor(showingShortcuts ? accentOnBar : hintColor);
        emojiSearchCloseBtn.setTextColor(hintColor);
        ((SearchGlyph) emojiSearchMagIcon).setColor(pillHintColor);
        emojiSearchQueryLabel.setTextColor(textColor);
        emojiSearchQueryLabel.setHintTextColor(pillHintColor);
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
        gd.setStroke(dp(1), accentOnPill);
        livePreviewLabel.setBackground(gd);
        livePreviewLabel.setTextColor(accentOnPill);
    }

    private void resetPillAndScrollAnim() {
        livePreviewLabel.animate().cancel();
        livePreviewLabel.setScaleX(1f);
        livePreviewLabel.setScaleY(1f);
        livePreviewLabel.setAlpha(1f);
        scrollView.animate().cancel();
        scrollView.setAlpha(1f);
    }

    /** The chips of the password manager, and its own button at the end of the bar (or null). */
    void setAutofill(List<View> chips, View pinned) {
        autofillRow.removeAllViews();
        for (View chip : chips) {
            LayoutParams lp = new LayoutParams(drawnWidth(chip), dp(InlineAutofill.CHIP_HEIGHT_DP));
            lp.leftMargin = dp(3);
            lp.rightMargin = dp(3);
            autofillRow.addView(chip, lp);
        }
        autofillPinned.removeAllViews();
        if (pinned != null) {
            autofillPinned.addView(pinned, new FrameLayout.LayoutParams(
                    drawnWidth(pinned), dp(InlineAutofill.CHIP_HEIGHT_DP), Gravity.CENTER));
        }
        autofillScroll.scrollTo(0, 0);
        syncAutofill();
    }

    /** The width Android drew the chip at, which it left in its layout: its own "wrap" would fill the bar. */
    private static int drawnWidth(View chip) {
        ViewGroup.LayoutParams lp = chip.getLayoutParams();
        return lp != null ? lp.width : LayoutParams.WRAP_CONTENT;
    }

    /**
     * Android takes back the logins that no longer match what is typed: as long as there is one it
     * is worth more than word suggestions. Only a gesture's preview and the quick edits go first.
     */
    private void syncAutofill() {
        boolean preview = livePreviewLabel.getVisibility() == VISIBLE;
        boolean show = autofillRow.getChildCount() > 0 && !preview && !showingShortcuts;
        autofillScroll.setVisibility(show ? VISIBLE : GONE);
        scrollView.setVisibility(show || preview ? INVISIBLE : VISIBLE);
    }

    /** The chips are surfaces above the window: nothing but their own bounds stops them at the edges. */
    private void clipAutofill() {
        int left = autofillScroll.getScrollX();
        int right = left + autofillScroll.getWidth();
        for (int i = 0; i < autofillRow.getChildCount(); i++) {
            View chip = autofillRow.getChildAt(i);
            int from = Math.max(0, left - chip.getLeft());
            int to = Math.max(from, Math.min(chip.getWidth(), right - chip.getLeft()));
            chip.setClipBounds(new android.graphics.Rect(from, 0, to, chip.getHeight()));
        }
    }

    /** Centered real-time word preview (or shortcut preview) while the finger is swiping. */
    public void setLivePreviewText(String text) {
        previewText(text);
        syncAutofill();
    }

    private void previewText(String text) {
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
        shownItems = null;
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
                .setInterpolator(FLASH_IN_INTERP)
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
                .setInterpolator(FLASH_OUT_INTERP)
                .withEndAction(() -> {
                    livePreviewLabel.setScaleX(1f);
                    livePreviewLabel.setScaleY(1f);
                    livePreviewLabel.setAlpha(1f);
                    livePreviewLabel.setVisibility(View.GONE);
                    scrollView.setVisibility(View.VISIBLE);
                    if (container.getChildCount() == 0 && !showingShortcuts) {
                        showIdleToolbar();
                    }
                    syncAutofill();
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
            syncAutofill();
        } else {
            showShortcutsBar();
        }
    }

    public void showShortcutsBar() {
        removeCallbacks(hideFlash);
        resetPillAndScrollAnim();
        showingShortcuts = true;
        shownItems = null;
        livePreviewLabel.setVisibility(View.GONE);
        scrollView.setVisibility(View.VISIBLE);
        shortcutsToggleBtn.setTextColor(accentOnBar);
        container.removeAllViews();

        addShortcutChip(getContext().getString(R.string.chip_clipboard), ShortcutAction.CLIPBOARD);
        addShortcutChip(getContext().getString(R.string.chip_edit), ShortcutAction.EDIT);
        addShortcutChip(getContext().getString(R.string.chip_select_all), ShortcutAction.SELECT_ALL);
        addShortcutChip(getContext().getString(R.string.chip_copy), ShortcutAction.COPY);
        addShortcutChip(getContext().getString(R.string.chip_cut), ShortcutAction.CUT);
        addShortcutChip(getContext().getString(R.string.chip_paste), ShortcutAction.PASTE);
        addShortcutChip(getContext().getString(R.string.chip_undo), ShortcutAction.UNDO);
        scrollView.scrollTo(0, 0);
        syncAutofill();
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

    /** The suggestions on show, or null (toolbar, message). */
    List<SwipeEngine.CandidateItem> shownItems() {
        return shownItems;
    }

    public void setCandidateItems(List<SwipeEngine.CandidateItem> list) {
        showItems(list, MAX_VISIBLE);
    }

    /** Things to do with the selection: all of them, side by side, to scroll through. */
    void setActionItems(List<SwipeEngine.CandidateItem> list) {
        showItems(list, list.size());
    }

    private void showItems(List<SwipeEngine.CandidateItem> list, int max) {
        removeCallbacks(hideFlash);
        resetPillAndScrollAnim();
        showingShortcuts = false;
        shownItems = null;
        shortcutsToggleBtn.setTextColor(hintColor);
        livePreviewLabel.setVisibility(View.GONE);
        syncAutofill();
        container.removeAllViews();
        if (list == null || list.isEmpty()) {
            showIdleToolbar();
            return;
        }
        shownItems = list;
        int count = Math.min(list.size(), max);
        // Arabic suggestions are read from the right.
        boolean rtl = ArabicTashkeel.isArabic(list.get(0).word);
        container.setLayoutDirection(rtl ? LAYOUT_DIRECTION_RTL : LAYOUT_DIRECTION_LTR);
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
        if (rtl) {
            scrollView.post(() -> scrollView.scrollTo(container.getWidth(), 0));
        } else {
            scrollView.scrollTo(0, 0);
        }
    }

    /** Shows clean monochrome module pictograms (Settings, Clipboard, Emoji, Cursor Edit) when idle. */
    private void showIdleToolbar() {
        container.setLayoutDirection(LAYOUT_DIRECTION_LTR);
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
        HandModeGlyph handBtn = new HandModeGlyph(getContext());
        handBtn.setContentDescription(getContext().getString(R.string.bar_hand_mode));
        attachHandModeTouch(handBtn);
        container.addView(handBtn, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
        if (incognitoMode) {
            TextView badge = new TextView(getContext());
            badge.setText("🕵");
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            badge.setGravity(Gravity.CENTER);
            badge.setPadding(dp(4), 0, dp(4), 0);
            badge.setContentDescription(getContext().getString(R.string.bar_incognito));
            container.addView(badge, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT));
        }
    }

    private android.widget.PopupWindow handModePopupWindow;
    private HandModePopupView handModePopupView;
    private int handModePopupLeft;
    private int handModePopupWidth;
    private int handModeSelectedIdx = -1;

    private void attachHandModeTouch(View anchor) {
        final boolean[] longPressed = {false};
        final Runnable showPopup = () -> {
            longPressed[0] = true;
            if (anchor.getParent() != null) {
                anchor.getParent().requestDisallowInterceptTouchEvent(true);
            }
            anchor.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            showHandModePopup(anchor);
        };
        anchor.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case android.view.MotionEvent.ACTION_DOWN -> {
                    longPressed[0] = false;
                    handModeSelectedIdx = -1;
                    if (v.getParent() != null) {
                        v.getParent().requestDisallowInterceptTouchEvent(true);
                    }
                    v.postDelayed(showPopup, 250L);
                    return true;
                }
                case android.view.MotionEvent.ACTION_MOVE -> {
                    if (longPressed[0] && handModePopupWindow != null && handModePopupWindow.isShowing()) {
                        int[] loc = new int[2];
                        v.getLocationInWindow(loc);
                        float winX = loc[0] + event.getX();
                        float rel = winX - handModePopupLeft;
                        int idx = Math.max(0, Math.min(5, (int) (rel / (handModePopupWidth / 6f))));
                        if (idx != handModeSelectedIdx) {
                            handModeSelectedIdx = idx;
                            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
                            if (handModePopupView != null) handModePopupView.invalidate();
                        }
                    }
                    return true;
                }
                case android.view.MotionEvent.ACTION_UP -> {
                    v.removeCallbacks(showPopup);
                    if (longPressed[0]) {
                        int chosen = handModeSelectedIdx;
                        dismissHandModePopup();
                        if (shortcutListener != null) {
                            switch (chosen) {
                                case 0 -> shortcutListener.onHandModeSelected(QwertyLayoutModel.HandMode.NORMAL);
                                case 1 -> shortcutListener.onHandModeSelected(QwertyLayoutModel.HandMode.SPLIT);
                                case 2 -> shortcutListener.onHandModeSelected(QwertyLayoutModel.HandMode.ONE_HAND_LEFT);
                                case 3 -> shortcutListener.onHandModeSelected(QwertyLayoutModel.HandMode.ONE_HAND_RIGHT);
                                case 4 -> shortcutListener.onHandModeSelected(QwertyLayoutModel.HandMode.FLOATING);
                                case 5 -> shortcutListener.onGamepadRequested();
                            }
                        }
                    } else {
                        if (shortcutListener != null) shortcutListener.onShortcutAction(ShortcutAction.HAND_MODE);
                    }
                    return true;
                }
                case android.view.MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(showPopup);
                    dismissHandModePopup();
                    return true;
                }
            }
            return false;
        });
    }

    private void showHandModePopup(View anchor) {
        if (getWindowToken() == null) return;
        float d = getResources().getDisplayMetrics().density;
        handModePopupWidth = Math.round(296f * d);
        int heightPx = Math.round(48f * d);
        if (handModePopupWindow == null) {
            handModePopupView = new HandModePopupView(getContext());
            handModePopupWindow = new android.widget.PopupWindow(handModePopupView, handModePopupWidth, heightPx, false);
            handModePopupWindow.setClippingEnabled(false);
            handModePopupWindow.setTouchable(false);
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.LOLLIPOP) {
                handModePopupWindow.setElevation(14f * d);
            }
        } else {
            handModePopupWindow.setWidth(handModePopupWidth);
            handModePopupWindow.setHeight(heightPx);
        }
        int[] loc = new int[2];
        anchor.getLocationInWindow(loc);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        handModePopupLeft = Math.max(Math.round(6f * d),
                Math.min(screenW - handModePopupWidth - Math.round(6f * d),
                        loc[0] + anchor.getWidth() / 2 - handModePopupWidth / 2));
        int screenY = loc[1] + anchor.getHeight() + Math.round(4f * d);
        handModePopupView.invalidate();
        if (handModePopupWindow.isShowing()) {
            handModePopupWindow.update(handModePopupLeft, screenY, handModePopupWidth, heightPx);
        } else {
            handModePopupWindow.showAtLocation(this, Gravity.NO_GRAVITY, handModePopupLeft, screenY);
        }
    }

    private void dismissHandModePopup() {
        handModeSelectedIdx = -1;
        if (handModePopupWindow != null && handModePopupWindow.isShowing()) {
            try {
                handModePopupWindow.dismiss();
            } catch (Throwable ignored) {
            }
        }
    }

    /** Hover menu for keyboard layout modes: Normal, Split, One-hand Left, One-hand Right, Gamepad. */
    private final class HandModePopupView extends View {
        private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint cardPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint selPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();

        HandModePopupView(Context context) {
            super(context);
            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
            fillPaint.setStyle(Paint.Style.FILL);
        }

        @Override
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            bgPaint.setColor(pillBgColor);
            cardPaint.setColor(Color.argb(90, 255, 255, 255));
            selPaint.setColor(primaryColor);

            float rad = 12f * d;
            r.set(1f, 1f, getWidth() - 1f, getHeight() - 1f);
            c.drawRoundRect(r, rad, rad, bgPaint);
            strokePaint.setColor(accentOnPill);
            strokePaint.setAlpha(140);
            strokePaint.setStrokeWidth(1.2f * d);
            c.drawRoundRect(r, rad, rad, strokePaint);
            strokePaint.setAlpha(255);

            int activeIdx = switch (currentHandMode) {
                case NORMAL -> 0;
                case SPLIT -> 1;
                case ONE_HAND_LEFT -> 2;
                case ONE_HAND_RIGHT -> 3;
                case FLOATING -> 4;
            };

            float pad = 4f * d;
            float gap = 3f * d;
            float cellW = (getWidth() - pad * 2f - gap * 5f) / 6f;
            float cellH = getHeight() - pad * 2f;

            for (int i = 0; i < 6; i++) {
                float l = pad + i * (cellW + gap);
                boolean sel = i == handModeSelectedIdx;
                r.set(l, pad, l + cellW, pad + cellH);
                c.drawRoundRect(r, 9f * d, 9f * d, sel ? selPaint : cardPaint);

                int fg = sel ? KeyboardTheme.onColor(primaryColor) : (i == activeIdx ? accentOnPill : textColor);
                float cx = l + cellW * 0.5f;
                float cy = pad + cellH * 0.5f;
                strokePaint.setColor(fg);
                strokePaint.setStrokeWidth(1.6f * d);
                fillPaint.setColor(fg);

                switch (i) {
                    case 0 -> { // Normal full keyboard
                        r.set(cx - 9f * d, cy - 5.5f * d, cx + 9f * d, cy + 5.5f * d);
                        c.drawRoundRect(r, 1.8f * d, 1.8f * d, strokePaint);
                    }
                    case 1 -> { // Split keyboard
                        r.set(cx - 9.5f * d, cy - 5.5f * d, cx - 2f * d, cy + 5.5f * d);
                        c.drawRoundRect(r, 1.5f * d, 1.5f * d, strokePaint);
                        r.set(cx + 2f * d, cy - 5.5f * d, cx + 9.5f * d, cy + 5.5f * d);
                        c.drawRoundRect(r, 1.5f * d, 1.5f * d, strokePaint);
                    }
                    case 2 -> { // One-hand left
                        r.set(cx - 9f * d, cy - 5.5f * d, cx + 9f * d, cy + 5.5f * d);
                        strokePaint.setAlpha(95);
                        c.drawRoundRect(r, 1.8f * d, 1.8f * d, strokePaint);
                        strokePaint.setAlpha(255);
                        r.set(cx - 9f * d, cy - 5.5f * d, cx + 2f * d, cy + 5.5f * d);
                        c.drawRoundRect(r, 1.8f * d, 1.8f * d, strokePaint);
                    }
                    case 3 -> { // One-hand right
                        r.set(cx - 9f * d, cy - 5.5f * d, cx + 9f * d, cy + 5.5f * d);
                        strokePaint.setAlpha(95);
                        c.drawRoundRect(r, 1.8f * d, 1.8f * d, strokePaint);
                        strokePaint.setAlpha(255);
                        r.set(cx - 2f * d, cy - 5.5f * d, cx + 9f * d, cy + 5.5f * d);
                        c.drawRoundRect(r, 1.8f * d, 1.8f * d, strokePaint);
                    }
                    case 4 -> { // Floating keyboard
                        r.set(cx - 9f * d, cy - 5.5f * d, cx + 9f * d, cy + 5.5f * d);
                        strokePaint.setAlpha(85);
                        c.drawRoundRect(r, 1.8f * d, 1.8f * d, strokePaint);
                        strokePaint.setAlpha(255);
                        r.set(cx - 5.5f * d, cy - 3.5f * d, cx + 5.5f * d, cy + 3.5f * d);
                        c.drawRoundRect(r, 1.6f * d, 1.6f * d, strokePaint);
                    }
                    case 5 -> { // Gamepad (D-pad cross + A/B dots)
                        c.drawLine(cx - 7.5f * d, cy, cx - 2.5f * d, cy, strokePaint);
                        c.drawLine(cx - 5f * d, cy - 2.5f * d, cx - 5f * d, cy + 2.5f * d, strokePaint);
                        c.drawCircle(cx + 3.5f * d, cy + 1.8f * d, 1.5f * d, fillPaint);
                        c.drawCircle(cx + 6.8f * d, cy - 1.5f * d, 1.5f * d, fillPaint);
                    }
                }
                if (i == activeIdx && !sel) {
                    fillPaint.setColor(accentOnPill);
                    c.drawCircle(cx, pad + cellH - 4.5f * d, 2f * d, fillPaint);
                }
            }
        }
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
        tv.setTextColor(index == 0 ? barTextColor : KeyboardTheme.blend(barTextColor, barBgColor, 0.28f));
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
