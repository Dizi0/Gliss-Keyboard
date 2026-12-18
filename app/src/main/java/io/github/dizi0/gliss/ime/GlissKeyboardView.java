package io.github.dizi0.gliss.ime;

import io.github.dizi0.gliss.R;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.widget.PopupWindow;
import io.github.dizi0.gliss.input.FastTouchDispatcher;
import io.github.dizi0.gliss.input.SwipeTrailRenderer;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.KeyboardTheme;
import java.util.List;

/**
 * High-fluidity customizable keyboard surface:
 * - Sculpted keycaps with subtle 3D shadow, rim highlight, and custom vector icons (Shift, Backspace, Enter, Gliss).
 * - Elevated non-clipped PopupWindow for long-press accents (1 full key-height above the key, clear of the finger).
 * - Classic Gliss shortcuts (drag from Gliss key to A/C/X/V/Z) + live mid-swipe word preview callbacks.
 */
public final class GlissKeyboardView extends View {

    public interface KeyActionListener {
        void onKeyTap(int keyCode);
        void onCommitText(CharSequence text);
        void onCursorMove(int delta);
        void onShortcutGesture(CandidatesBarView.ShortcutAction action);
        void onShortcutPreview(String previewLabel);
        void onGesturePreviewTick();
        void onGestureFinished(boolean isTrace);
        void onKeyboardLayoutChanged(QwertyLayoutModel layoutModel);

        /** Long-press on the spacebar: switch writing language (FR / EN / FR+EN). */
        /** A language picked in the held-space menu ({@link KeyboardPreferences.LanguageMode} name). */
        default void onLanguageChosen(String modeName) {}

        default void onLanguageSwitchRequested() {
        }

        /** Long-press on Enter: open the emoji panel. */
        default void onEmojiRequested() {
        }

        /** Long-press on Enter -> ➤: force send / action. */
        default void onSendRequested() {
        }

        /** 123 / ABC held, then a choice: 0 letters, 1 digits (123), 2 more symbols (page 2). */
        default void onModeRequested(int choice) {
        }

        /** Long-press on the Gliss key: open the settings app. */
        default void onSettingsRequested() {
        }

        /** Long-press on 123 -> Clipboard icon: open the clipboard panel. */
        default void onClipboardRequested() {
        }
    }

    /** Largest distance from the touch-down point during this touch (a tired tap slides a little). */
    private float maxMoveFromDown;

    /**
     * A "trace" that started and ended on the same letter key without going far is a tap that
     * slid (one letter makes no word: it used to type nothing).
     */
    private boolean slidTap(float x, float y) {
        if (downKey == null || downKey.code < 'a' || downKey.code > 'z') return false;
        QwertyLayoutModel.KeySpec upKey = layoutModel.findKeyAt(x, y);
        float keyW = downKey.right - downKey.left;
        return upKey == downKey && maxMoveFromDown < keyW * 0.9f;
    }

    /**
     * A straight slide from a key down onto the space bar types the key's secondary character
     * (the small one in its corner: x -> "!", top row -> digits), the original Swype gesture.
     * Null when the touch was something else (a word ending near the space bar wanders more).
     */
    private String secondaryToSpace(float x, float y) {
        if (downKey == null || downKey.code <= 0 || downKey.code == QwertyLayoutModel.KEYCODE_SPACE
                || downKey.hint == null) {
            return null;
        }
        QwertyLayoutModel.KeySpec upKey = layoutModel.findKeyAt(x, y);
        if (upKey == null || upKey.code != QwertyLayoutModel.KEYCODE_SPACE) return null;
        float dx = x - downX, dy = y - downY;
        float straight = (float) Math.sqrt(dx * dx + dy * dy);
        if (straight < maxMoveFromDown * 0.85f) return null;  // went further than where it ended
        return isUppercaseActive() ? downKey.hint.toUpperCase() : downKey.hint;
    }

    /** A haraka alone has nothing to sit on: drawn on a dotted circle (as on Gboard), typed alone. */
    private static String shown(String v) {
        return v.length() == 1 && Character.getType(v.charAt(0)) == Character.NON_SPACING_MARK
                ? "\u25CC" + v : v;
    }

    private static final String EMOJI_CHOICE = "😊";
    private static final String SEND_CHOICE = "➤";
    private static final String CLIPBOARD_CHOICE = "__CLIP__";
    /** Choices of the held 123 / ABC key; see {@link KeyActionListener#onModeRequested(int)}. */
    private static final String[] MODE_CHOICES = {"ABC", "123", "=\\*", EMOJI_CHOICE, CLIPBOARD_CHOICE};
    private static final String[] DOMAINS = {".com", ".fr", ".net", ".org", ".be", ".ch", ".eu"};

    private final QwertyLayoutModel layoutModel = new QwertyLayoutModel();
    private final SwipeTrailRenderer trailRenderer;
    private final Paint keyShadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint keyBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fnKeyBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint keyRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pressedKeyPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint keyTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint languageTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fnTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint iconFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint popupBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint popupBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint popupSelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shortcutLinePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shortcutDotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path iconPath = new Path();
    private final RectF keyRect = new RectF();
    private final RectF shadowRect = new RectF();
    private final Rect dirtyRect = new Rect();
    private final int[] windowLoc = new int[2];
    private final Vibrator vibrator;

    private KeyboardTheme theme = KeyboardTheme.OBSIDIAN_BLUE;
    private int accentColor = KeyboardTheme.OBSIDIAN_BLUE.defaultTrailColor;
    private boolean showTrail = true;
    private boolean showHints = true;
    private boolean passwordMode = false;
    private int nextValidCharMask;
    private int activePointerId = MotionEvent.INVALID_POINTER_ID;
    private android.animation.ValueAnimator splitAnimator;
    private float splitAnimProgress = 1f;
    private boolean splitAnimOpening;

    public void setHandMode(QwertyLayoutModel.HandMode handMode) {
        QwertyLayoutModel.HandMode prev = layoutModel.getHandMode();
        layoutModel.setHandMode(handMode);
        keyCacheDirty = true;
        if (keyActionListener != null) {
            keyActionListener.onKeyboardLayoutChanged(layoutModel);
        }
        if (prev != handMode && (prev == QwertyLayoutModel.HandMode.SPLIT
                || handMode == QwertyLayoutModel.HandMode.SPLIT) && getWidth() > 0) {
            if (splitAnimator != null) splitAnimator.cancel();
            splitAnimOpening = handMode == QwertyLayoutModel.HandMode.SPLIT;
            splitAnimProgress = 0f;
            splitAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f);
            splitAnimator.setDuration(230L);
            splitAnimator.setInterpolator(new android.view.animation.DecelerateInterpolator(1.6f));
            splitAnimator.addUpdateListener(anim -> {
                splitAnimProgress = (float) anim.getAnimatedValue();
                invalidate();
            });
            splitAnimator.start();
        }
        invalidate();
    }

    public void setNextValidCharMask(int mask) {
        this.nextValidCharMask = mask;
    }
    private boolean prefShowNumberRow = false;
    private boolean hapticEnabled = true;
    private int hapticDurationMs = 14;

    private FastTouchDispatcher touchDispatcher;
    private KeyActionListener keyActionListener;
    private Bitmap keyCacheBitmap;
    private Canvas keyCacheCanvas;
    private boolean keyCacheDirty = true;
    /** Optional picture behind the keys (Appearance > background image), veiled by the board colour. */
    private Bitmap backgroundImage;
    private int backgroundSeq;
    private int backgroundDim = 40;
    private final Paint backgroundPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

    private boolean shifted;
    private boolean capsLock;
    private long lastShiftTapMs;

    private float downX;
    private float downY;
    private boolean movedAsTrace;
    private boolean shiftSwipeGesture;
    private boolean glissShortcutGesture;
    private CandidatesBarView.ShortcutAction pendingShortcutAction;
    // Gliss-key shortcut: a straight line from the Gliss key to the finger (not a free trail).
    private float shortcutStartX;
    private float shortcutStartY;
    private float shortcutEndX;
    private float shortcutEndY;
    private QwertyLayoutModel.KeySpec shortcutTargetKey;
    private boolean repeatingBackspace;
    private int backspaceRepeats;
    private boolean spaceScrubbing;
    private float lastScrubX;
    private long lastPreviewTickMs;
    private QwertyLayoutModel.KeySpec downKey;
    private QwertyLayoutModel.KeySpec pressedKey;

    // Elevated long-press accent popup
    private PopupWindow accentPopupWindow;
    private AccentPopupContentView accentPopupView;
    private String[] activeVariants;  // long-press choices: accents, or domains on the .com key
    private int activeVariantIndex = -1;
    private float popupLeftInView;
    private float popupCellW;
    private float popupCellH;
    /**
     * Columns of the long-press bubble: one row normally, a grid for a key's own popup (the
     * Arabic harakat, 3 x 3). Its first items fill the bottom row, nearest the finger.
     */
    private int popupCols = 1;
    private int popupRows = 1;

    private final float traceThresholdPx;
    private final float spaceScrubStepPx;
    private String spaceLabel = "";
    private boolean spaceLongPressFired;   // space held: the cursor follows the finger
    private boolean spaceCursorMoved;      // ...and it did move (else: language switch)
    private boolean spaceTapOnly;          // space slid too early: it stays a plain space
    /** Held at least this long, a sideways slide on space moves the cursor without waiting for the menu. */
    private static final long SPACE_CURSOR_MIN_HOLD_MS = 150L;
    private boolean hoverPopupFired;  // Enter / 123 held: a bubble whose choices are picked by sliding onto them
    private boolean modePopup;        // ...the 123 one: ABC, 123, symbols, emoji
    private boolean glissLongPressFired;
    private int enterAction;               // EditorInfo.IME_ACTION_* of the field, 0 = new line

    private final Runnable glissLongPressRunnable = new Runnable() {
        @Override
        public void run() {
            if (glissShortcutGesture || downKey == null || downKey.code != QwertyLayoutModel.KEYCODE_GLISS) {
                return;
            }
            glissLongPressFired = true;
            pressedKey = null;
            triggerHaptic(true);
            invalidate();
            if (keyActionListener != null) {
                keyActionListener.onSettingsRequested();
            }
        }
    };

    /**
     * What Enter does in this field: an EditorInfo.IME_ACTION_* (send, go, search, next, done)
     * shown as its icon, or 0 for a new line.
     */
    /** E-mail / web address fields get "@" or "/" and a ".com" key in the bottom row. */
    public void setPasswordMode(boolean password) {
        if (this.passwordMode == password) {
            return;
        }
        this.passwordMode = password;
        boolean hadNumRow = layoutModel.isShowNumberRow();
        boolean wantNumRow = password || prefShowNumberRow;
        layoutModel.setShowNumberRow(wantNumRow);
        keyCacheDirty = true;
        invalidate();
        if (hadNumRow != wantNumRow && keyActionListener != null) {
            keyActionListener.onKeyboardLayoutChanged(layoutModel);
        }
    }

    public void setFieldKind(QwertyLayoutModel.FieldKind kind) {
        if (kind != layoutModel.getFieldKind()) {
            layoutModel.setFieldKind(kind);
            keyCacheDirty = true;
            if (keyActionListener != null) {
                keyActionListener.onKeyboardLayoutChanged(layoutModel);
            }
            invalidate();
        }
    }

    public void setEnterAction(int action) {
        if (action != enterAction) {
            enterAction = action;
            keyCacheDirty = true;
            invalidate();
        }
    }

    private String[] languageModes = new String[0];   // held-space menu: language ids...
    private String[] languageLabels = new String[0];  // ...and their names ("Français (France)")
    private float popupTopInView;                     // language menu: top edge, rows of popupCellH
    private int currentLanguage;
    private boolean languagePopup;                    // the language menu is up

    private final Runnable spaceLongPressRunnable = new Runnable() {
        @Override
        public void run() {
            if (spaceScrubbing || downKey == null || downKey.code != QwertyLayoutModel.KEYCODE_SPACE) {
                return;
            }
            // Held still: the language menu comes up, the next language chosen in advance (release
            // to take it, or slide up onto another). Sliding sideways instead moves the cursor.
            spaceLongPressFired = true;
            spaceCursorMoved = false;
            lastScrubX = downX;
            pressedKey = null;
            if (languageLabels.length > 1) {
                showLanguagePopup();
            }
            triggerHaptic(true);
            invalidate();
        }
    };

    /** Held space: the enabled languages listed one above the other, small, full names. */
    private void showLanguagePopup() {
        languagePopup = true;
        activeVariants = languageLabels;
        activeVariantIndex = (currentLanguage + 1) % languageLabels.length;
        float density = getResources().getDisplayMetrics().density;
        float widest = 0f;
        for (String v : languageLabels) widest = Math.max(widest, languageTextPaint.measureText(v));
        popupCellW = Math.max(168f * density, widest + 56f * density);  // room for the check mark
        popupCellH = 38f * density;
        float totalH = popupCellH * languageLabels.length + 8f * density;
        popupLeftInView = Math.max(6f * density,
                Math.min(getWidth() - popupCellW - 6f * density, downX - popupCellW * 0.5f));
        float gap = 10f * density;
        popupTopInView = downKey.top - gap - totalH;
        showElevatedAccentPopup(Math.round(popupCellW), Math.round(totalH), -gap);
    }

    /** Row of the language menu under the finger (the preselected one while still on space). */
    private int languageRowAt(float y) {
        if (y >= downKey.top) return activeVariantIndex;
        float density = getResources().getDisplayMetrics().density;
        int row = (int) ((y - popupTopInView - 4f * density) / popupCellH);
        return Math.max(0, Math.min(languageLabels.length - 1, row));
    }

    /** Current writing language shown on the spacebar ("Français", "English", "FR · EN"). */
    public void setSpaceLabel(String label) {
        String next = label != null ? label : "";
        if (!next.equals(spaceLabel)) {
            spaceLabel = next;
            keyCacheDirty = true;
            invalidate();
        }
    }

    private final Runnable backspaceRepeatRunnable = new Runnable() {
        @Override
        public void run() {
            if (!repeatingBackspace || keyActionListener == null) {
                return;
            }
            // Held: letter by letter, then (after about a second) word by word.
            backspaceRepeats++;
            boolean words = backspaceRepeats > 12;
            triggerHaptic(words);
            keyActionListener.onKeyTap(words ? QwertyLayoutModel.KEYCODE_DELETE_WORD : QwertyLayoutModel.KEYCODE_BACKSPACE);
            postDelayed(this, words ? 220L : 60L);
        }
    };

    private final Runnable longPressAccentRunnable = new Runnable() {
        @Override
        public void run() {
            if (movedAsTrace || glissShortcutGesture || downKey == null) {
                return;
            }
            String[] variants;
            boolean enter = downKey.code == QwertyLayoutModel.KEYCODE_ENTER;
            boolean modes = downKey.code == QwertyLayoutModel.KEYCODE_SYMBOLS;
            modePopup = modes;
            if (modes) {
                // Held 123 / ABC: every mode in one bubble (letters, digits, symbols, emoji).
                hoverPopupFired = true;
                pressedKey = null;
                variants = MODE_CHOICES;
            } else if (enter) {
                // Held Enter: Emoji (☺) + Force Send (➤) bubble above it.
                hoverPopupFired = true;
                pressedKey = null;
                variants = new String[] {EMOJI_CHOICE, SEND_CHOICE};
            } else if (downKey.code == QwertyLayoutModel.KEYCODE_DOMAIN) {
                variants = DOMAINS;
            } else if (downKey.code < 0) {
                return;
            } else {
                variants = null;
            }
            if (variants == null && downKey.popup != null) {
                variants = new String[downKey.popup.length()];
                for (int i = 0; i < variants.length; i++) {
                    variants[i] = String.valueOf(downKey.popup.charAt(i));
                }
            }
            if (variants == null) {
                String accents = AccentMap.variantsFor((char) downKey.code, isUppercaseActive());
                // The key's secondary character (drawn in its corner) is always among the choices.
                if (downKey.hint != null && (accents == null || !accents.contains(downKey.hint))) {
                    accents = (accents == null ? "" : accents) + downKey.hint;
                }
                if (accents == null || accents.isEmpty()) {
                    return;
                }
                variants = new String[accents.length()];
                for (int i = 0; i < variants.length; i++) {
                    variants[i] = String.valueOf(accents.charAt(i));
                }
            }
            activeVariants = variants;
            activeVariantIndex = enter || modes ? -1 : 0;
            float density = getResources().getDisplayMetrics().density;
            float keyH = downKey.bottom - downKey.top;
            float widest = 0f;
            for (String v : variants) {
                String measured = CLIPBOARD_CHOICE.equals(v) ? "ABC" : shown(v);
                widest = Math.max(widest, keyTextPaint.measureText(measured));
            }
            if (modes || enter) {
                popupCellW = Math.max(Math.max(downKey.right - downKey.left, 46f * density), widest + 16f * density);
                popupCellH = Math.max(keyH, 48f * density);
            } else {
                popupCellW = Math.max(Math.max((downKey.right - downKey.left) * 1.08f, 42f * density), widest + 14f * density);
                popupCellH = Math.max(keyH * 1.0f, 45.6f * density);
            }
            popupCols = !modes && !enter && variants.length > 4 ? 3 : variants.length;
            popupRows = (variants.length + popupCols - 1) / popupCols;
            float totalW = popupCellW * popupCols;
            float totalH = popupCellH * popupRows;
            popupLeftInView = Math.max(6f * density,
                    Math.min(getWidth() - totalW - 6f * density, downKey.centerX() - totalW * 0.5f));
            popupTopInView = downKey.top - totalH - keyH * 0.25f;

            showElevatedAccentPopup(Math.round(totalW), Math.round(totalH), keyH);
            triggerHaptic(true);
            invalidate();
        }
    };

    public GlissKeyboardView(Context context) {
        super(context);
        float density = context.getResources().getDisplayMetrics().density;
        this.traceThresholdPx = 18f * density;
        this.spaceScrubStepPx = 20f * density;  // one character per 20 dp, once space is held
        this.vibrator = (Vibrator) context.getSystemService(Context.VIBRATOR_SERVICE);
        this.trailRenderer = new SwipeTrailRenderer(accentColor, 6f * density);

        Typeface mediumTf = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        Typeface regularTf = Typeface.create("sans-serif", Typeface.NORMAL);

        keyTextPaint.setTypeface(regularTf);
        languageTextPaint.setTypeface(mediumTf);
        languageTextPaint.setTextSize(13.5f * density);
        keyTextPaint.setTextAlign(Paint.Align.CENTER);
        keyTextPaint.setTextSize(21f * density);

        fnTextPaint.setTypeface(mediumTf);
        fnTextPaint.setTextAlign(Paint.Align.CENTER);
        fnTextPaint.setTextSize(14.5f * density);

        hintTextPaint.setTypeface(mediumTf);
        hintTextPaint.setTextAlign(Paint.Align.RIGHT);
        hintTextPaint.setTextSize(10f * density);

        keyRimPaint.setStyle(Paint.Style.STROKE);
        keyRimPaint.setStrokeWidth(1f * density);

        iconStrokePaint.setStyle(Paint.Style.STROKE);
        iconStrokePaint.setStrokeWidth(1.8f * density);
        iconStrokePaint.setStrokeCap(Paint.Cap.ROUND);
        iconStrokePaint.setStrokeJoin(Paint.Join.ROUND);

        iconFillPaint.setStyle(Paint.Style.FILL);

        popupBorderPaint.setStyle(Paint.Style.STROKE);
        popupBorderPaint.setStrokeWidth(1.5f * density);

        shortcutLinePaint.setStyle(Paint.Style.STROKE);
        shortcutLinePaint.setStrokeCap(Paint.Cap.ROUND);
        shortcutLinePaint.setStrokeWidth(5f * density);
        shortcutDotPaint.setStyle(Paint.Style.FILL);

        applyThemeColors(theme, accentColor);
    }

    public void applyPreferences(KeyboardPreferences prefs) {
        float density = getResources().getDisplayMetrics().density;
        KeyboardTheme nextTheme = prefs.getTheme();
        int nextAccent = prefs.getEffectiveTrailColor();
        this.showTrail = prefs.isShowTrail();
        this.showHints = prefs.isShowKeyHints();
        this.hapticEnabled = prefs.isHapticEnabled();
        this.hapticDurationMs = prefs.getHapticDurationMs();
        layoutModel.setHandMode(prefs.getHandMode());
        setSpaceLabel(prefs.getSpaceLabel());
        java.util.List<KeyboardPreferences.LanguageChoice> langs = prefs.languageMenu();
        String active = prefs.getActiveId();
        languageModes = new String[langs.size()];
        languageLabels = new String[langs.size()];
        currentLanguage = 0;
        for (int i = 0; i < langs.size(); i++) {
            languageModes[i] = langs.get(i).id;
            languageLabels[i] = langs.get(i).label;
            if (langs.get(i).id.equals(active)) currentLanguage = i;
        }

        loadBackgroundImage(prefs);
        applyThemeColors(nextTheme, nextAccent);
        trailRenderer.setStyle(nextAccent, prefs.getTrailWidthDp() * density);
        shortcutLinePaint.setStrokeWidth(Math.max(3f, prefs.getTrailWidthDp()) * density);

        boolean hadNumRow = layoutModel.isShowNumberRow();
        prefShowNumberRow = prefs.isShowNumberRow();
        boolean wantNumRow = passwordMode || prefShowNumberRow;
        layoutModel.setSideKeys(prefs.getLeftOfSpace(), prefs.getRightOfSpace());
        layoutModel.setShowNumberRow(wantNumRow);
        keyCacheDirty = true;
        invalidate();
        if (hadNumRow != wantNumRow && keyActionListener != null) {
            keyActionListener.onKeyboardLayoutChanged(layoutModel);
        }
    }

    private void loadBackgroundImage(KeyboardPreferences prefs) {
        int seq = prefs.getBackgroundImageSeq();
        backgroundDim = prefs.getBackgroundDim();
        if (seq == backgroundSeq) return;
        backgroundSeq = seq;
        backgroundImage = null;
        if (seq == 0) return;
        java.io.File f = new java.io.File(getContext().getFilesDir(), KeyboardPreferences.BACKGROUND_FILE);
        try {
            backgroundImage = android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath());
        } catch (OutOfMemoryError ignored) {
            backgroundImage = null;
        }
    }

    /** The background picture, scaled to cover the board (centre crop), then the colour veil. */
    private void drawBackgroundImage(Canvas c) {
        Bitmap b = backgroundImage;
        int w = c.getWidth();
        int h = c.getHeight();
        if (b == null || w == 0 || h == 0) return;
        float scale = Math.max(w / (float) b.getWidth(), h / (float) b.getHeight());
        float sw = w / scale;
        float sh = h / scale;
        int left = Math.round((b.getWidth() - sw) / 2f);
        int top = Math.round((b.getHeight() - sh) / 2f);
        Rect src = new Rect(left, top, left + Math.round(sw), top + Math.round(sh));
        c.drawBitmap(b, src, new Rect(0, 0, w, h), backgroundPaint);
        c.drawColor(Color.argb(Math.round(backgroundDim * 2.55f),
                Color.red(theme.boardBgColor), Color.green(theme.boardBgColor), Color.blue(theme.boardBgColor)));
    }

    private void applyThemeColors(KeyboardTheme t, int accent) {
        this.theme = t;
        this.accentColor = accent;
        boolean isLight = t.isLight();
        keyShadowPaint.setColor(isLight ? Color.argb(45, 0, 0, 0) : Color.argb(110, 0, 0, 0));
        keyBgPaint.setColor(t.keyBgColor);
        fnKeyBgPaint.setColor(t.fnKeyBgColor);
        if (backgroundImage != null) {
            // Slightly see-through keys so the picture shows behind them too.
            keyBgPaint.setAlpha(200);
            fnKeyBgPaint.setAlpha(215);
        }
        keyRimPaint.setColor(isLight ? Color.argb(90, 255, 255, 255) : Color.argb(26, 255, 255, 255));
        pressedKeyPaint.setColor(accent);
        pressedKeyPaint.setAlpha(90);
        keyTextPaint.setColor(t.keyTextColor);
        languageTextPaint.setColor(t.keyTextColor);
        fnTextPaint.setColor(t.keyTextColor);
        hintTextPaint.setColor(t.hintTextColor);
        iconStrokePaint.setColor(t.keyTextColor);
        iconFillPaint.setColor(t.keyTextColor);
        popupBgPaint.setColor(t.fnKeyBgColor);
        popupBorderPaint.setColor(accent);
        popupSelPaint.setColor(accent);
        shortcutLinePaint.setColor(accent);
        shortcutDotPaint.setColor(accent);
    }

    public void setTouchDispatcher(FastTouchDispatcher dispatcher) {
        this.touchDispatcher = dispatcher;
    }

    public void setKeyActionListener(KeyActionListener listener) {
        this.keyActionListener = listener;
    }

    public void toggleShiftOrCapsLock() {
        long now = SystemClock.uptimeMillis();
        if (capsLock) {
            capsLock = false;
            shifted = false;
        } else if (shifted && (now - lastShiftTapMs) < 420L) {
            capsLock = true;
            shifted = true;
        } else {
            shifted = !shifted;
        }
        lastShiftTapMs = now;
        keyCacheDirty = true;
        invalidate();
    }

    public void setShifted(boolean shifted) {
        if (capsLock && !shifted) {
            return;
        }
        if (this.shifted != shifted) {
            this.shifted = shifted;
            this.keyCacheDirty = true;
            invalidate();
        }
    }

    public boolean isShifted() {
        return shifted;
    }

    public boolean isCapsLock() {
        return capsLock;
    }

    public boolean isUppercaseActive() {
        return shifted || capsLock;
    }

    public void setLayoutMode(QwertyLayoutModel.Mode mode) {
        if (layoutModel.getMode() != mode) {
            layoutModel.setMode(mode);
            keyCacheDirty = true;
            invalidate();
            if (keyActionListener != null) {
                keyActionListener.onKeyboardLayoutChanged(layoutModel);
            }
        }
    }

    public QwertyLayoutModel.Mode getLayoutMode() {
        return layoutModel.getMode();
    }

    public QwertyLayoutModel getLayoutModel() {
        return layoutModel;
    }

    public void dismissPopups() {
        dismissAccentPopup();
    }

    @Override
    protected void onDetachedFromWindow() {
        dismissAccentPopup();
        stopPendingTimers();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) {
            layoutModel.layout(w, h);
            if (keyCacheBitmap == null || keyCacheBitmap.getWidth() != w || keyCacheBitmap.getHeight() != h) {
                if (keyCacheBitmap != null) {
                    keyCacheBitmap.recycle();
                }
                keyCacheBitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                keyCacheCanvas = new Canvas(keyCacheBitmap);
            }
            keyCacheDirty = true;
            if (keyActionListener != null) {
                keyActionListener.onKeyboardLayoutChanged(layoutModel);
            }
            excludeEdgesFromBackGesture(w, h);
        }
    }

    /**
     * With gesture navigation, a touch starting at the screen edge can be taken by the system's
     * "back" swipe instead of the key there (a, q, p, m), all the more on a narrow folded screen.
     * Keep the edges of the letter rows for the keyboard (the system allows 200 dp per edge).
     */
    private void excludeEdgesFromBackGesture(int w, int h) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return;
        float density = getResources().getDisplayMetrics().density;
        int edge = Math.round(24f * density);
        int height = Math.min(h, Math.round(200f * density));
        java.util.List<Rect> rects = new java.util.ArrayList<>(2);
        rects.add(new Rect(0, 0, edge, height));
        rects.add(new Rect(w - edge, 0, w, height));
        setSystemGestureExclusionRects(rects);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        canvas.drawColor(theme.boardBgColor);
        if (keyCacheBitmap != null) {
            if (keyCacheDirty) {
                redrawKeyCache();
                keyCacheDirty = false;
            }
            if (splitAnimProgress < 1f) {
                float w = keyCacheBitmap.getWidth();
                float h = keyCacheBitmap.getHeight();
                float mid = w * 0.5f;
                float offset = (1f - splitAnimProgress) * (w * 0.08f) * (splitAnimOpening ? 1f : -1f);

                canvas.save();
                canvas.clipRect(0f, 0f, mid, h);
                canvas.drawBitmap(keyCacheBitmap, offset, 0f, null);
                canvas.restore();

                canvas.save();
                canvas.clipRect(mid, 0f, w, h);
                canvas.drawBitmap(keyCacheBitmap, -offset, 0f, null);
                canvas.restore();
            } else {
                canvas.drawBitmap(keyCacheBitmap, 0f, 0f, null);
            }
        }
        if (pressedKey != null && !movedAsTrace) {
            float r = 7.5f * getResources().getDisplayMetrics().density;
            keyRect.set(pressedKey.left, pressedKey.top, pressedKey.right, pressedKey.bottom);
            canvas.drawRoundRect(keyRect, r, r, pressedKeyPaint);
        }
        if (glissShortcutGesture) {
            drawShortcutLine(canvas);
        } else if (showTrail) {
            trailRenderer.draw(canvas, 1f, 0f, 0f);
        }
    }

    private void drawShortcutLine(Canvas canvas) {
        float density = getResources().getDisplayMetrics().density;
        if (shortcutTargetKey != null) {
            float r = 7.5f * density;
            keyRect.set(shortcutTargetKey.left, shortcutTargetKey.top, shortcutTargetKey.right, shortcutTargetKey.bottom);
            canvas.drawRoundRect(keyRect, r, r, pressedKeyPaint);
        }
        float endX = shortcutTargetKey != null ? shortcutTargetKey.centerX() : shortcutEndX;
        float endY = shortcutTargetKey != null ? shortcutTargetKey.centerY() : shortcutEndY;
        shortcutLinePaint.setAlpha(shortcutTargetKey != null ? 255 : 170);
        canvas.drawLine(shortcutStartX, shortcutStartY, endX, endY, shortcutLinePaint);
        float dot = shortcutLinePaint.getStrokeWidth() * 1.1f;
        canvas.drawCircle(shortcutStartX, shortcutStartY, dot, shortcutDotPaint);
        canvas.drawCircle(endX, endY, dot * (shortcutTargetKey != null ? 1.6f : 1f), shortcutDotPaint);
    }

    private void redrawKeyCache() {
        keyCacheCanvas.drawColor(theme.boardBgColor);
        drawBackgroundImage(keyCacheCanvas);
        float density = getResources().getDisplayMetrics().density;
        float radius = 7.5f * density;
        float shadowOffset = 1.8f * density;
        Paint.FontMetrics keyFm = keyTextPaint.getFontMetrics();
        float keyTextOffset = (keyFm.descent + keyFm.ascent) * 0.5f;
        Paint.FontMetrics fnFm = fnTextPaint.getFontMetrics();
        float fnTextOffset = (fnFm.descent + fnFm.ascent) * 0.5f;

        boolean upper = isUppercaseActive();
        List<QwertyLayoutModel.KeySpec> keys = layoutModel.getKeys();

        for (int i = 0; i < keys.size(); i++) {
            QwertyLayoutModel.KeySpec k = keys.get(i);
            boolean isFn = k.code < 0 || k.code == QwertyLayoutModel.KEYCODE_ENTER
                    || k.code == ',' || k.code == '.';
            boolean isShiftCaps = (k.code == QwertyLayoutModel.KEYCODE_SHIFT && capsLock);
            boolean isEnter = (k.code == QwertyLayoutModel.KEYCODE_ENTER);

            // 1. Subtle 3D bottom shadow
            float keyRadius = isEnter ? Math.min(k.right - k.left, k.bottom - k.top) * 0.5f : radius;
            shadowRect.set(k.left, k.top + shadowOffset, k.right, k.bottom + shadowOffset);
            keyCacheCanvas.drawRoundRect(shadowRect, keyRadius, keyRadius, keyShadowPaint);

            // 2. Keycap body
            keyRect.set(k.left, k.top, k.right, k.bottom);
            if (isShiftCaps || isEnter) {
                popupSelPaint.setAlpha(isEnter ? 225 : 255);
                keyCacheCanvas.drawRoundRect(keyRect, keyRadius, keyRadius, popupSelPaint);
                popupSelPaint.setAlpha(255);
            } else {
                keyCacheCanvas.drawRoundRect(keyRect, keyRadius, keyRadius, isFn ? fnKeyBgPaint : keyBgPaint);
                keyCacheCanvas.drawRoundRect(keyRect, keyRadius, keyRadius, keyRimPaint);
            }

            // 3. Vector icons for function keys vs crisp text labels
            float cx = k.centerX();
            float cy = k.centerY();
            float iconSize = Math.min(11f * density, (k.bottom - k.top) * 0.21f);

            switch (k.code) {
                case QwertyLayoutModel.KEYCODE_SHIFT -> drawShiftIcon(keyCacheCanvas, cx, cy, iconSize, upper, capsLock);
                case QwertyLayoutModel.KEYCODE_BACKSPACE -> drawBackspaceIcon(keyCacheCanvas, cx, cy, iconSize);
                case QwertyLayoutModel.KEYCODE_ENTER -> drawEnterIcon(keyCacheCanvas, cx, cy, iconSize);
                case QwertyLayoutModel.KEYCODE_GLISS -> drawGlissIcon(keyCacheCanvas, cx, cy, iconSize);
                case QwertyLayoutModel.KEYCODE_SPACE -> drawSpaceGrip(keyCacheCanvas, cx, cy, (k.right - k.left) * 0.28f, density);
                default -> {
                    String label = k.label;
                    if (isFn || label.length() > 1) {
                        keyCacheCanvas.drawText(label, cx, cy - fnTextOffset, fnTextPaint);
                    } else if (!label.isEmpty()) {
                        if (upper && Character.isLetter(label.charAt(0))) {
                            label = label.toUpperCase();
                        }
                        keyCacheCanvas.drawText(label, cx, cy - keyTextOffset, keyTextPaint);
                    }
                    if (showHints && k.hint != null) {
                        keyCacheCanvas.drawText(k.hint, k.right - 5.5f * density, k.top + 12f * density, hintTextPaint);
                    }
                }
            }
        }
    }

    /**
     * Crisp custom vector Shift arrow (replaces ugly system Unicode arrow).
     */
    private void drawShiftIcon(Canvas c, float cx, float cy, float r, boolean active, boolean caps) {
        float topY = cy - r * 0.95f;
        float wingY = cy + r * 0.05f;
        float stemBottomY = caps ? (cy + r * 0.52f) : (cy + r * 0.82f);
        float wingX = r * 0.92f;
        float stemX = r * 0.38f;

        iconPath.rewind();
        iconPath.moveTo(cx, topY);
        iconPath.lineTo(cx + wingX, wingY);
        iconPath.lineTo(cx + stemX, wingY);
        iconPath.lineTo(cx + stemX, stemBottomY);
        iconPath.lineTo(cx - stemX, stemBottomY);
        iconPath.lineTo(cx - stemX, wingY);
        iconPath.lineTo(cx - wingX, wingY);
        iconPath.close();

        if (caps) {
            int onAccent = Color.parseColor("#0D1117");
            iconFillPaint.setColor(onAccent);
            c.drawPath(iconPath, iconFillPaint);
            float barY = cy + r * 0.88f;
            iconStrokePaint.setColor(onAccent);
            c.drawLine(cx - stemX, barY, cx + stemX, barY, iconStrokePaint);
            iconFillPaint.setColor(theme.keyTextColor);
            iconStrokePaint.setColor(theme.keyTextColor);
        } else if (active) {
            iconFillPaint.setColor(theme.keyTextColor);
            c.drawPath(iconPath, iconFillPaint);
        } else {
            iconStrokePaint.setColor(theme.keyTextColor);
            c.drawPath(iconPath, iconStrokePaint);
        }
    }

    private void drawBackspaceIcon(Canvas c, float cx, float cy, float r) {
        float leftTip = cx - r * 1.10f;
        float shoulderX = cx - r * 0.42f;
        float rightX = cx + r * 0.98f;
        float halfH = r * 0.66f;

        iconPath.rewind();
        iconPath.moveTo(leftTip, cy);
        iconPath.lineTo(shoulderX, cy - halfH);
        iconPath.lineTo(rightX, cy - halfH);
        iconPath.lineTo(rightX, cy + halfH);
        iconPath.lineTo(shoulderX, cy + halfH);
        iconPath.close();
        float prevW = iconStrokePaint.getStrokeWidth();
        iconStrokePaint.setStrokeWidth(prevW * 0.85f);
        iconStrokePaint.setColor(theme.keyTextColor);
        c.drawPath(iconPath, iconStrokePaint);

        float crossCx = cx + r * 0.28f;
        float cr = r * 0.26f;
        c.drawLine(crossCx - cr, cy - cr, crossCx + cr, cy + cr, iconStrokePaint);
        c.drawLine(crossCx + cr, cy - cr, crossCx - cr, cy + cr, iconStrokePaint);
        iconStrokePaint.setStrokeWidth(prevW);
    }

    private void drawEnterIcon(Canvas c, float cx, float cy, float r) {
        int onAccent = Color.parseColor("#0D1117");
        iconStrokePaint.setColor(onAccent);
        switch (enterAction) {
            case android.view.inputmethod.EditorInfo.IME_ACTION_SEND -> {
                // Paper plane: an arrowhead pointing right, with its fold.
                iconPath.rewind();
                iconPath.moveTo(cx - r * 0.85f, cy - r * 0.8f);
                iconPath.lineTo(cx + r * 0.95f, cy);
                iconPath.lineTo(cx - r * 0.85f, cy + r * 0.8f);
                iconPath.lineTo(cx - r * 0.45f, cy);
                iconPath.close();
                iconPath.moveTo(cx - r * 0.45f, cy);
                iconPath.lineTo(cx + r * 0.95f, cy);
                c.drawPath(iconPath, iconStrokePaint);
                iconStrokePaint.setColor(theme.keyTextColor);
                return;
            }
            case android.view.inputmethod.EditorInfo.IME_ACTION_GO,
                 android.view.inputmethod.EditorInfo.IME_ACTION_NEXT -> {
                float ah = r * 0.55f;
                c.drawLine(cx - r * 0.85f, cy, cx + r * 0.85f, cy, iconStrokePaint);
                c.drawLine(cx + r * 0.85f, cy, cx + r * 0.85f - ah, cy - ah, iconStrokePaint);
                c.drawLine(cx + r * 0.85f, cy, cx + r * 0.85f - ah, cy + ah, iconStrokePaint);
                iconStrokePaint.setColor(theme.keyTextColor);
                return;
            }
            case android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH -> {
                c.drawCircle(cx - r * 0.18f, cy - r * 0.18f, r * 0.55f, iconStrokePaint);
                c.drawLine(cx + r * 0.22f, cy + r * 0.22f, cx + r * 0.85f, cy + r * 0.85f, iconStrokePaint);
                iconStrokePaint.setColor(theme.keyTextColor);
                return;
            }
            case android.view.inputmethod.EditorInfo.IME_ACTION_DONE -> {
                iconPath.rewind();
                iconPath.moveTo(cx - r * 0.8f, cy);
                iconPath.lineTo(cx - r * 0.2f, cy + r * 0.6f);
                iconPath.lineTo(cx + r * 0.85f, cy - r * 0.6f);
                c.drawPath(iconPath, iconStrokePaint);
                iconStrokePaint.setColor(theme.keyTextColor);
                return;
            }
            default -> { }
        }

        float startX = cx + r * 0.75f;
        float startY = cy - r * 0.65f;
        float midY = cy + r * 0.22f;
        float endX = cx - r * 0.75f;

        iconPath.rewind();
        iconPath.moveTo(startX, startY);
        iconPath.lineTo(startX, midY);
        iconPath.lineTo(endX, midY);
        c.drawPath(iconPath, iconStrokePaint);

        float ah = r * 0.42f;
        c.drawLine(endX, midY, endX + ah, midY - ah, iconStrokePaint);
        c.drawLine(endX, midY, endX + ah, midY + ah, iconStrokePaint);
        iconStrokePaint.setColor(theme.keyTextColor);
    }

    private void drawGlissIcon(Canvas c, float cx, float cy, float r) {
        iconStrokePaint.setColor(accentColor);
        iconPath.rewind();
        iconPath.moveTo(cx - r * 0.85f, cy + r * 0.55f);
        iconPath.cubicTo(cx - r * 0.95f, cy - r * 0.85f, cx + r * 0.95f, cy + r * 0.85f, cx + r * 0.85f, cy - r * 0.55f);
        c.drawPath(iconPath, iconStrokePaint);
        iconFillPaint.setColor(accentColor);
        c.drawCircle(cx + r * 0.85f, cy - r * 0.55f, r * 0.22f, iconFillPaint);
        iconStrokePaint.setColor(theme.keyTextColor);
        iconFillPaint.setColor(theme.keyTextColor);
    }

    private void drawSpaceGrip(Canvas c, float cx, float cy, float halfW, float density) {
        int prevColor = iconStrokePaint.getColor();
        float prevW = iconStrokePaint.getStrokeWidth();
        if (spaceLabel != null && !spaceLabel.isEmpty()) {
            int prevHint = hintTextPaint.getColor();
            Paint.Align prevAlign = hintTextPaint.getTextAlign();
            float prevSize = hintTextPaint.getTextSize();
            hintTextPaint.setTextAlign(Paint.Align.CENTER);
            hintTextPaint.setTextSize(12.5f * density);
            Paint.FontMetrics fm = hintTextPaint.getFontMetrics();
            c.drawText(spaceLabel, cx, cy - (fm.ascent + fm.descent) * 0.5f - 2f * density, hintTextPaint);
            hintTextPaint.setTextAlign(prevAlign);
            hintTextPaint.setTextSize(prevSize);
            hintTextPaint.setColor(prevHint);
            iconStrokePaint.setColor(theme.hintTextColor);
            iconStrokePaint.setAlpha(80);
            iconStrokePaint.setStrokeWidth(2f * density);
            float gy = cy + 10f * density;
            c.drawLine(cx - halfW * 0.5f, gy, cx + halfW * 0.5f, gy, iconStrokePaint);
        } else {
            iconStrokePaint.setColor(theme.hintTextColor);
            iconStrokePaint.setAlpha(120);
            iconStrokePaint.setStrokeWidth(2.5f * density);
            c.drawLine(cx - halfW, cy, cx + halfW, cy, iconStrokePaint);
        }
        iconStrokePaint.setAlpha(255);
        iconStrokePaint.setColor(prevColor);
        iconStrokePaint.setStrokeWidth(prevW);
    }

    /** The bubble item under the finger: column from x; in a grid, row from y (below it: bottom row). */
    private int variantAt(float x, float y) {
        int n = activeVariants.length;
        int cols = Math.max(1, Math.min(popupCols, n));
        int col = Math.max(0, Math.min(cols - 1, (int) ((x - popupLeftInView) / popupCellW)));
        if (cols >= n) return Math.min(n - 1, col);
        int rows = (n + cols - 1) / cols;
        int visual = Math.max(0, Math.min(rows - 1, (int) Math.floor((y - popupTopInView) / popupCellH)));
        return Math.min(n - 1, (rows - 1 - visual) * cols + col);
    }

    private void showElevatedAccentPopup(int widthPx, int heightPx, float keyHeightPx) {
        if (getWindowToken() == null || downKey == null) {
            return;
        }
        if (accentPopupView == null) {
            accentPopupView = new AccentPopupContentView(getContext());
            accentPopupWindow = new PopupWindow(accentPopupView, widthPx, heightPx, false);
            accentPopupWindow.setClippingEnabled(false);
            accentPopupWindow.setTouchable(false);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                accentPopupWindow.setElevation(16f * getResources().getDisplayMetrics().density);
            }
        } else {
            accentPopupWindow.setWidth(widthPx);
            accentPopupWindow.setHeight(heightPx);
        }
        accentPopupView.invalidate();
        getLocationInWindow(windowLoc);
        int screenX = windowLoc[0] + Math.round(popupLeftInView);
        // Position a full key-height above the pressed key so the thumb never covers the accents!
        // keyHeightPx < 0: a plain gap instead (the language menu sits right above the space bar).
        int screenY = windowLoc[1] + Math.round(keyHeightPx < 0
                ? downKey.top - heightPx + keyHeightPx
                : downKey.top - heightPx - keyHeightPx * 0.25f);

        if (accentPopupWindow.isShowing()) {
            accentPopupWindow.update(screenX, screenY, widthPx, heightPx);
        } else {
            accentPopupWindow.showAtLocation(this, Gravity.NO_GRAVITY, screenX, screenY);
        }
    }

    private void dismissAccentPopup() {
        activeVariants = null;
        activeVariantIndex = -1;
        if (accentPopupWindow != null && accentPopupWindow.isShowing()) {
            try {
                accentPopupWindow.dismiss();
            } catch (Throwable ignored) {
            }
        }
    }

    private final class AccentPopupContentView extends View {
        private final RectF r = new RectF();

        private void drawLanguageRows(Canvas canvas, float density) {
            Paint.FontMetrics fm = languageTextPaint.getFontMetrics();
            float textOffset = (fm.descent + fm.ascent) * 0.5f;
            float pad = 4f * density;
            int prev = languageTextPaint.getColor();
            for (int i = 0; i < activeVariants.length; i++) {
                float top = pad + i * popupCellH;
                boolean sel = i == activeVariantIndex;
                if (sel) {
                    r.set(pad, top, getWidth() - pad, top + popupCellH);
                    canvas.drawRoundRect(r, 9f * density, 9f * density, popupSelPaint);
                }
                languageTextPaint.setColor(sel ? Color.parseColor("#0D1117") : prev);
                float cy = top + popupCellH * 0.5f - textOffset;
                canvas.drawText(activeVariants[i], 16f * density, cy, languageTextPaint);
                if (i == currentLanguage) {
                    canvas.drawText("✓", getWidth() - 26f * density, cy, languageTextPaint);
                }
            }
            languageTextPaint.setColor(prev);
        }

        AccentPopupContentView(Context context) {
            super(context);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (activeVariants == null || activeVariants.length == 0) {
                return;
            }
            float density = getResources().getDisplayMetrics().density;
            float rad = 12f * density;
            r.set(1f, 1f, getWidth() - 1f, getHeight() - 1f);
            canvas.drawRoundRect(r, rad, rad, popupBgPaint);
            canvas.drawRoundRect(r, rad, rad, popupBorderPaint);

            if (languagePopup) {
                drawLanguageRows(canvas, density);
                return;
            }
            if (modePopup) {
                drawModeStrip(canvas, density);
                return;
            }
            Paint.FontMetrics fm = keyTextPaint.getFontMetrics();
            float textOffset = (fm.descent + fm.ascent) * 0.5f;
            int n = activeVariants.length;
            int cols = Math.max(1, Math.min(popupCols, n));
            int rows = (n + cols - 1) / cols;
            float cellH = getHeight() / (float) rows;
            final float baseSize = keyTextPaint.getTextSize();
            final float popupTextSize = 19.5f * density;
            float pad = 3f * density;
            float gap = 2.5f * density;
            float cellW = (getWidth() - pad * 2f - gap * (cols - 1)) / (float) cols;
            float rowH = (getHeight() - pad * 2f - gap * (rows - 1)) / (float) rows;
            for (int i = 0; i < n; i++) {
                float l = pad + (i % cols) * (cellW + gap);
                float top = pad + (rows - 1 - i / cols) * (rowH + gap);  // first items on the bottom row
                r.set(l, top, l + cellW, top + rowH);
                // Harakat are small marks: drawn half as big again to be told apart.
                boolean mark = !shown(activeVariants[i]).equals(activeVariants[i]);
                keyTextPaint.setTextSize(mark ? popupTextSize * 1.45f : popupTextSize);
                Paint.FontMetrics m = keyTextPaint.getFontMetrics();
                float cy = top + rowH * 0.5f - (m.descent + m.ascent) * 0.5f;
                if (i == activeVariantIndex) {
                    canvas.drawRoundRect(r, 9f * density, 9f * density, popupSelPaint);
                    int prev = keyTextPaint.getColor();
                    keyTextPaint.setColor(Color.parseColor("#0D1117"));
                    canvas.drawText(shown(activeVariants[i]), l + cellW * 0.5f, cy, keyTextPaint);
                    keyTextPaint.setColor(prev);
                } else {
                    keyBgPaint.setAlpha(110);
                    canvas.drawRoundRect(r, 9f * density, 9f * density, keyBgPaint);
                    keyBgPaint.setAlpha(255);
                    canvas.drawText(shown(activeVariants[i]), l + cellW * 0.5f, cy, keyTextPaint);
                }
            }
            keyTextPaint.setTextSize(baseSize);
        }

        private void drawModeStrip(Canvas canvas, float density) {
            int n = activeVariants.length;
            float pad = 4f * density;
            float gap = 3f * density;
            float cellH = getHeight() - pad * 2f;
            float cellW = (getWidth() - pad * 2f - gap * (n - 1)) / (float) n;
            QwertyLayoutModel.Mode curMode = layoutModel.getMode();
            int activeModeIdx = curMode == QwertyLayoutModel.Mode.SYMBOLS ? 1
                    : (curMode == QwertyLayoutModel.Mode.SYMBOLS_ALT ? 2 : 0);

            int prevTextColor = keyTextPaint.getColor();
            float prevTextSize = keyTextPaint.getTextSize();
            Typeface prevTf = keyTextPaint.getTypeface();
            int prevStrokeColor = iconStrokePaint.getColor();
            float prevStrokeW = iconStrokePaint.getStrokeWidth();

            for (int i = 0; i < n; i++) {
                float l = pad + i * (cellW + gap);
                float t = pad;
                float rEdge = l + cellW;
                float b = t + cellH;
                boolean sel = i == activeVariantIndex;
                r.set(l, t, rEdge, b);
                if (sel) {
                    canvas.drawRoundRect(r, 9f * density, 9f * density, popupSelPaint);
                } else {
                    keyBgPaint.setAlpha(110);
                    canvas.drawRoundRect(r, 9f * density, 9f * density, keyBgPaint);
                    keyBgPaint.setAlpha(255);
                }

                int fg = sel ? Color.parseColor("#0D1117")
                        : (i == activeModeIdx ? accentColor : prevTextColor);
                String item = activeVariants[i];
                float cx = l + cellW * 0.5f;
                float cyCenter = t + cellH * 0.5f;

                if (CLIPBOARD_CHOICE.equals(item)) {
                    drawClipboardPictogram(canvas, cx, cyCenter, density, fg);
                } else {
                    boolean isEmoji = EMOJI_CHOICE.equals(item);
                    keyTextPaint.setTypeface(isEmoji ? prevTf : languageTextPaint.getTypeface());
                    keyTextPaint.setTextSize(isEmoji ? 19f * density : 14f * density);
                    keyTextPaint.setColor(fg);
                    Paint.FontMetrics m = keyTextPaint.getFontMetrics();
                    float textY = cyCenter - (m.descent + m.ascent) * 0.5f;
                    canvas.drawText(item, cx, textY, keyTextPaint);
                    if (i == activeModeIdx && !sel) {
                        // Subtle dot under the currently active keyboard mode
                        iconFillPaint.setColor(accentColor);
                        canvas.drawCircle(cx, b - 5f * density, 2f * density, iconFillPaint);
                    }
                }
            }

            keyTextPaint.setTypeface(prevTf);
            keyTextPaint.setTextSize(prevTextSize);
            keyTextPaint.setColor(prevTextColor);
            iconStrokePaint.setColor(prevStrokeColor);
            iconStrokePaint.setStrokeWidth(prevStrokeW);
        }

        private void drawClipboardPictogram(Canvas canvas, float cx, float cy, float density, int color) {
            iconStrokePaint.setColor(color);
            iconStrokePaint.setStrokeWidth(1.8f * density);
            float w = 13f * density;
            float h = 16f * density;
            r.set(cx - w * 0.5f, cy - h * 0.5f + 1.5f * density, cx + w * 0.5f, cy + h * 0.5f + 1.5f * density);
            canvas.drawRoundRect(r, 2.5f * density, 2.5f * density, iconStrokePaint);
            // Top clip
            r.set(cx - 3.5f * density, cy - h * 0.5f - 0.5f * density, cx + 3.5f * density, cy - h * 0.5f + 3f * density);
            canvas.drawRoundRect(r, 1.5f * density, 1.5f * density, iconStrokePaint);
            // Two lines inside the notepad
            float lw = 3.5f * density;
            canvas.drawLine(cx - lw, cy - 0.5f * density, cx + lw, cy - 0.5f * density, iconStrokePaint);
            canvas.drawLine(cx - lw, cy + 3.5f * density, cx + lw * 0.65f, cy + 3.5f * density, iconStrokePaint);
        }
    }

    private void triggerHaptic(boolean strong) {
        if (!hapticEnabled) {
            return;
        }
        int dur = strong ? Math.min(60, hapticDurationMs * 2) : hapticDurationMs;
        if (vibrator != null && vibrator.hasVibrator()) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator.vibrate(VibrationEffect.createOneShot(dur, VibrationEffect.DEFAULT_AMPLITUDE));
                    return;
                } else {
                    vibrator.vibrate(dur);
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        performHapticFeedback(strong ? HapticFeedbackConstants.LONG_PRESS : HapticFeedbackConstants.KEYBOARD_TAP);
    }

    private static CandidatesBarView.ShortcutAction shortcutForChar(int code) {
        return switch (Character.toLowerCase(code)) {
            case 'a' -> CandidatesBarView.ShortcutAction.SELECT_ALL;
            case 'c' -> CandidatesBarView.ShortcutAction.COPY;
            case 'x' -> CandidatesBarView.ShortcutAction.CUT;
            case 'v' -> CandidatesBarView.ShortcutAction.PASTE;
            case 'z' -> CandidatesBarView.ShortcutAction.UNDO;
            case 'e' -> CandidatesBarView.ShortcutAction.EDIT;
            case 'b' -> CandidatesBarView.ShortcutAction.CLIPBOARD;
            default -> null;
        };
    }

    private String shortcutLabel(CandidatesBarView.ShortcutAction action) {
        if (action == null) return getContext().getString(R.string.sc_hint);
        return switch (action) {
            case SELECT_ALL -> getContext().getString(R.string.sc_select_all);
            case COPY -> getContext().getString(R.string.sc_copy);
            case CUT -> getContext().getString(R.string.sc_cut);
            case PASTE -> getContext().getString(R.string.sc_paste);
            case UNDO -> getContext().getString(R.string.sc_undo);
            case EDIT -> getContext().getString(R.string.sc_edit);
            case CLIPBOARD -> getContext().getString(R.string.sc_clipboard);
            case HAND_MODE -> getContext().getString(R.string.bar_hand_mode);
        };
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        QwertyLayoutModel.Mode currentMode = layoutModel.getMode();
        boolean swipeAllowed = !passwordMode && (currentMode != QwertyLayoutModel.Mode.SYMBOLS
                && currentMode != QwertyLayoutModel.Mode.SYMBOLS_ALT
                && currentMode != QwertyLayoutModel.Mode.NUMPAD);

        switch (action) {
            case MotionEvent.ACTION_DOWN -> {
                startPointerTouch(event, event.getActionIndex(), swipeAllowed);
                return true;
            }
            case MotionEvent.ACTION_POINTER_DOWN -> {
                // Two-thumb fast typing: commit the previous tap cleanly and switch to the new finger
                // so coordinates never jump across the keyboard and trigger an accidental swipe.
                if (activePointerId != MotionEvent.INVALID_POINTER_ID
                        && !movedAsTrace
                        && !glissShortcutGesture
                        && !spaceScrubbing
                        && !spaceLongPressFired
                        && !hoverPopupFired
                        && !glissLongPressFired) {
                    stopPendingTimers();
                    dismissAccentPopup();
                    languagePopup = false;
                    modePopup = false;
                    if (downKey != null) {
                        commitTapKey(downKey);
                    }
                    startPointerTouch(event, event.getActionIndex(), swipeAllowed);
                }
                return true;
            }
            case MotionEvent.ACTION_MOVE -> {
                int ptrIdx = activePointerId == MotionEvent.INVALID_POINTER_ID
                        ? 0 : event.findPointerIndex(activePointerId);
                if (ptrIdx < 0) return true;
                float x = event.getX(ptrIdx);
                float y = event.getY(ptrIdx);
                if (languagePopup && downKey != null) {
                    float dx = x - downX;
                    if (Math.abs(dx) > spaceScrubStepPx && Math.abs(dx) > Math.abs(y - downY)) {
                        // Sideways rather than up: cursor mode, no language change. The distance
                        // already covered counts, so the cursor follows at once.
                        languagePopup = false;
                        dismissAccentPopup();
                        lastScrubX = downX;
                        spaceCursorMoved = true;
                        // falls through to the space bar scrub below
                    } else {
                        int idx = y < downKey.top ? languageRowAt(y) : activeVariantIndex;
                        if (idx != activeVariantIndex) {
                            activeVariantIndex = idx;
                            triggerHaptic(false);
                            if (accentPopupView != null) accentPopupView.invalidate();
                        }
                        return true;
                    }
                }
                if (activeVariants != null && activeVariants.length > 0) {
                    int idx = hoverPopupFired
                            ? (downKey != null && y < downKey.top  // hovering the bubble
                                    ? Math.max(0, Math.min(activeVariants.length - 1,
                                            (int) ((x - popupLeftInView) / popupCellW)))
                                    : -1)
                            : variantAt(x, y);
                    if (idx != activeVariantIndex) {
                        activeVariantIndex = idx;
                        triggerHaptic(false);
                        if (accentPopupView != null) {
                            accentPopupView.invalidate();
                        }
                    }
                    return true;
                }
                // Classic Gliss Shortcut Gesture: drag from Gliss key -> A / C / X / V / Z
                if (downKey != null && downKey.code == QwertyLayoutModel.KEYCODE_GLISS) {
                    if (glissLongPressFired) {
                        return true;
                    }
                    if (!glissShortcutGesture && Math.hypot(x - downX, y - downY) > traceThresholdPx) {
                        removeCallbacks(glissLongPressRunnable);
                        glissShortcutGesture = true;
                        movedAsTrace = true;
                        pressedKey = null;
                        trailRenderer.reset();
                        shortcutStartX = downKey.centerX();
                        shortcutStartY = downKey.centerY();
                    }
                    if (glissShortcutGesture) {
                        shortcutEndX = x;
                        shortcutEndY = y;
                        QwertyLayoutModel.KeySpec hover = layoutModel.findKeyAt(x, y);
                        CandidatesBarView.ShortcutAction nextAct = hover != null ? shortcutForChar(hover.code) : null;
                        shortcutTargetKey = nextAct != null ? hover : null;
                        invalidate();
                        if (nextAct != pendingShortcutAction) {
                            pendingShortcutAction = nextAct;
                            if (nextAct != null) {
                                triggerHaptic(false);
                            }
                        }
                        if (keyActionListener != null) {
                            keyActionListener.onShortcutPreview(shortcutLabel(pendingShortcutAction));
                        }
                    }
                    return true;
                }
                // Spacebar: slide sideways to scrub the cursor; hold still 320ms to open language menu.
                if (downKey != null && downKey.code == QwertyLayoutModel.KEYCODE_SPACE) {
                    if (!spaceLongPressFired) {
                        float dx = x - downX;
                        float dy = y - downY;
                        if (Math.abs(dx) <= traceThresholdPx * 0.65f && Math.abs(dy) <= traceThresholdPx) {
                            return true;
                        }
                        if (Math.abs(dx) >= Math.abs(dy) * 0.75f) {
                            removeCallbacks(spaceLongPressRunnable);
                            spaceLongPressFired = true;
                            spaceCursorMoved = true;
                            lastScrubX = downX;
                            pressedKey = null;
                            triggerHaptic(true);
                        } else {
                            return true;
                        }
                    }
                    int steps = AccentMap.computeScrubSteps(x - lastScrubX, spaceScrubStepPx);
                    if (steps != 0 && keyActionListener != null) {
                        lastScrubX += steps * spaceScrubStepPx;
                        spaceCursorMoved = true;
                        triggerHaptic(false);
                        keyActionListener.onCursorMove(steps);
                    }
                    return true;
                }
                // Shift -> letter swipe: dragging from Shift onto letters capitalizes the swiped word.
                if (swipeAllowed && downKey != null && downKey.code == QwertyLayoutModel.KEYCODE_SHIFT
                        && !shiftSwipeGesture) {
                    if (Math.hypot(x - downX, y - downY) > traceThresholdPx) {
                        QwertyLayoutModel.KeySpec curKey = layoutModel.findKeyAt(x, y);
                        if (curKey == null || curKey.code != QwertyLayoutModel.KEYCODE_SHIFT) {
                            shiftSwipeGesture = true;
                            movedAsTrace = true;
                            pressedKey = null;
                            setShifted(true);
                            stopPendingTimers();
                            trailRenderer.reset();
                            trailRenderer.appendPoint(x, y);
                            if (touchDispatcher != null) {
                                touchDispatcher.onDown(event);
                            }
                            invalidate();
                        }
                    }
                    if (!shiftSwipeGesture) {
                        return true;
                    }
                }
                if (!swipeAllowed || (downKey != null && downKey.code < 0 && !shiftSwipeGesture)) {
                    pressedKey = layoutModel.findKeyAt(x, y);
                    invalidate();
                    return true;
                }
                maxMoveFromDown = Math.max(maxMoveFromDown, (float) Math.hypot(x - downX, y - downY));
                if (!movedAsTrace && Math.hypot(x - downX, y - downY) > traceThresholdPx) {
                    movedAsTrace = true;
                    pressedKey = null;
                    stopPendingTimers();
                    invalidate();
                }
                if (movedAsTrace) {
                    if (touchDispatcher != null) {
                        touchDispatcher.onMove(event);
                    }
                    appendMotionToTrail(event);
                    if (showTrail && trailRenderer.consumeDirtyRect(dirtyRect)) {
                        invalidate(dirtyRect);
                    }
                    long now = SystemClock.uptimeMillis();
                    if (keyActionListener != null && (now - lastPreviewTickMs) >= 48L) {
                        lastPreviewTickMs = now;
                        keyActionListener.onGesturePreviewTick();
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_POINTER_UP -> {
                int upIdx = event.getActionIndex();
                if (event.getPointerId(upIdx) != activePointerId) {
                    return true;
                }
                finishPointerTouch(event, upIdx, MotionEvent.ACTION_UP);
                return true;
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
                    stopPendingTimers();
                    pressedKey = null;
                    trailRenderer.reset();
                    invalidate();
                    return true;
                }
                int ptrIdx = event.findPointerIndex(activePointerId);
                if (ptrIdx < 0) ptrIdx = 0;
                finishPointerTouch(event, ptrIdx, action);
                return true;
            }
            default -> {
                return super.onTouchEvent(event);
            }
        }
    }

    private void startPointerTouch(MotionEvent event, int pointerIndex, boolean swipeAllowed) {
        activePointerId = event.getPointerId(pointerIndex);
        downX = event.getX(pointerIndex);
        downY = event.getY(pointerIndex);
        movedAsTrace = false;
        shiftSwipeGesture = false;
        maxMoveFromDown = 0f;
        glissShortcutGesture = false;
        pendingShortcutAction = null;
        shortcutTargetKey = null;
        spaceScrubbing = false;
        spaceLongPressFired = false;
        spaceCursorMoved = false;
        spaceTapOnly = false;
        hoverPopupFired = false;
        glissLongPressFired = false;
        lastScrubX = downX;
        lastPreviewTickMs = 0L;
        dismissAccentPopup();
        stopPendingTimers();

        downKey = layoutModel.findKeyAt(downX, downY);
        pressedKey = downKey;
        invalidate();

        if (downKey != null) {
            triggerHaptic(false);
            if (downKey.code == QwertyLayoutModel.KEYCODE_BACKSPACE) {
                repeatingBackspace = true;
                backspaceRepeats = 0;
                postDelayed(backspaceRepeatRunnable, 360L);
            } else if ((downKey.code > 0 && downKey.code != QwertyLayoutModel.KEYCODE_SPACE)
                    || downKey.code == QwertyLayoutModel.KEYCODE_DOMAIN
                    || downKey.code == QwertyLayoutModel.KEYCODE_SYMBOLS) {
                postDelayed(longPressAccentRunnable, 330L);
            } else if (downKey.code == QwertyLayoutModel.KEYCODE_SPACE) {
                postDelayed(spaceLongPressRunnable, 300L);
            } else if (downKey.code == QwertyLayoutModel.KEYCODE_GLISS) {
                postDelayed(glissLongPressRunnable, 450L);
            }
        }
        trailRenderer.reset();
        if (downKey != null && downKey.code == QwertyLayoutModel.KEYCODE_GLISS) {
            trailRenderer.appendPoint(downX, downY);
        } else if (swipeAllowed && (downKey == null || (downKey.code > 0
                && downKey.code != QwertyLayoutModel.KEYCODE_SPACE
                && downKey.code != QwertyLayoutModel.KEYCODE_ENTER))) {
            trailRenderer.appendPoint(downX, downY);
            if (touchDispatcher != null) {
                touchDispatcher.onDown(event);
            }
        }
    }

    private void finishPointerTouch(MotionEvent event, int ptrIdx, int action) {
        activePointerId = MotionEvent.INVALID_POINTER_ID;
        stopPendingTimers();
        pressedKey = null;
        float upX = event.getX(ptrIdx);
        float upY = event.getY(ptrIdx);
        String selectedVariant = null;
        int modeChoice = modePopup && action == MotionEvent.ACTION_UP ? activeVariantIndex : -1;
        int languageChoice = languagePopup && action == MotionEvent.ACTION_UP ? activeVariantIndex : -1;
        boolean wasLanguagePopup = languagePopup;
        languagePopup = false;
        modePopup = false;
        if (action == MotionEvent.ACTION_UP && activeVariants != null
                && activeVariantIndex >= 0 && activeVariantIndex < activeVariants.length) {
            selectedVariant = activeVariants[activeVariantIndex];
        }
        dismissAccentPopup();

        boolean languageSwitch = spaceLongPressFired && !spaceCursorMoved && !wasLanguagePopup;
        if (wasLanguagePopup) selectedVariant = null;
        // Gliss key slid onto the space bar: next language (the original Swype gesture).
        if (glissShortcutGesture && pendingShortcutAction == null && action == MotionEvent.ACTION_UP) {
            QwertyLayoutModel.KeySpec upKey = layoutModel.findKeyAt(upX, upY);
            languageSwitch = upKey != null && upKey.code == QwertyLayoutModel.KEYCODE_SPACE;
        }
        boolean spaceTap = downKey != null && downKey.code == QwertyLayoutModel.KEYCODE_SPACE && !spaceLongPressFired;
        boolean wasScrubbing = spaceScrubbing || spaceLongPressFired || hoverPopupFired || glissLongPressFired;
        spaceScrubbing = false;
        spaceLongPressFired = false;
        spaceCursorMoved = false;
        hoverPopupFired = false;
        glissLongPressFired = false;
        boolean wasGlissShortcut = glissShortcutGesture;
        CandidatesBarView.ShortcutAction finalShortcut = pendingShortcutAction;
        glissShortcutGesture = false;
        shiftSwipeGesture = false;
        pendingShortcutAction = null;
        shortcutTargetKey = null;

        if (movedAsTrace && !wasGlissShortcut && touchDispatcher != null) {
            touchDispatcher.onUp(event);
        }
        trailRenderer.reset();
        invalidate();

        if (action == MotionEvent.ACTION_UP && keyActionListener != null) {
            if (languageChoice >= 0 && languageChoice < languageModes.length) {
                if (languageChoice != currentLanguage) {
                    keyActionListener.onLanguageChosen(languageModes[languageChoice]);
                }
            } else if (languageSwitch) {
                if (wasGlissShortcut) keyActionListener.onShortcutPreview(null);
                keyActionListener.onLanguageSwitchRequested();
            } else if (spaceTap) {
                keyActionListener.onKeyTap(QwertyLayoutModel.KEYCODE_SPACE);
            } else if (modeChoice >= 0 && modeChoice < 3) {
                keyActionListener.onModeRequested(modeChoice);
            } else if (EMOJI_CHOICE.equals(selectedVariant)) {
                keyActionListener.onEmojiRequested();
            } else if (CLIPBOARD_CHOICE.equals(selectedVariant)) {
                keyActionListener.onClipboardRequested();
            } else if (SEND_CHOICE.equals(selectedVariant)) {
                keyActionListener.onSendRequested();
            } else if (selectedVariant != null) {
                keyActionListener.onCommitText(selectedVariant);
            } else if (wasGlissShortcut) {
                keyActionListener.onShortcutPreview(null);
                if (finalShortcut != null) {
                    keyActionListener.onShortcutGesture(finalShortcut);
                }
            } else if (!wasScrubbing && movedAsTrace && secondaryToSpace(upX, upY) != null) {
                keyActionListener.onCommitText(secondaryToSpace(upX, upY));
            } else if (!wasScrubbing && (!movedAsTrace || slidTap(upX, upY))) {
                QwertyLayoutModel.KeySpec key = movedAsTrace
                        ? downKey : layoutModel.findKeyAt(upX, upY, nextValidCharMask);
                if (key != null) {
                    commitTapKey(key);
                }
            } else if (!wasScrubbing && movedAsTrace) {
                keyActionListener.onGestureFinished(true);
            }
        } else if (wasGlissShortcut && keyActionListener != null) {
            keyActionListener.onShortcutPreview(null);
        }
    }

    private void commitTapKey(QwertyLayoutModel.KeySpec key) {
        if (keyActionListener == null || key == null) return;
        if (key.code == QwertyLayoutModel.KEYCODE_DOMAIN) {
            keyActionListener.onCommitText(key.label);
        } else {
            int code = key.code;
            if (isUppercaseActive() && code >= 'a' && code <= 'z') {
                code = Character.toUpperCase(code);
            }
            keyActionListener.onKeyTap(code);
        }
    }

    private void stopPendingTimers() {
        if (repeatingBackspace) {
            repeatingBackspace = false;
            removeCallbacks(backspaceRepeatRunnable);
        }
        removeCallbacks(longPressAccentRunnable);
        removeCallbacks(spaceLongPressRunnable);
        removeCallbacks(glissLongPressRunnable);
    }

    private void appendMotionToTrail(MotionEvent event) {
        int hist = event.getHistorySize();
        for (int h = 0; h < hist; h++) {
            trailRenderer.appendPoint(event.getHistoricalX(h), event.getHistoricalY(h));
        }
        trailRenderer.appendPoint(event.getX(), event.getY());
    }
}
