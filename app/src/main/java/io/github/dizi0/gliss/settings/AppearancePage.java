package io.github.dizi0.gliss.settings;

import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.ime.QwertyLayoutModel;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.KeyboardTheme;
import java.io.File;

/** Theme, trail, background image and keyboard size. */
final class AppearancePage extends SettingsPage {

    private static final int[] TRAIL_SWATCHES = {
        Color.parseColor("#5CA8FF"), Color.parseColor("#FF5722"), Color.parseColor("#00E5FF"),
        Color.parseColor("#2ECC71"), Color.parseColor("#BB86FC"), Color.parseColor("#FFD54F"),
        Color.parseColor("#FFFFFF"),
    };

    private static final int TILE_DP = 208;

    private HorizontalScrollView carousel;

    AppearancePage(SettingsActivity activity) {
        super(activity);
    }

    @Override
    void build(LinearLayout content) {
        content.addView(intro(getString(R.string.look_intro)));
        // The custom tile shows the user's colours even while another theme is in use.
        int[] custom = prefs.getCustomColors();
        KeyboardTheme.CUSTOM.setCustomColors(custom[0], custom[1], custom[2], custom[3]);

        addTitle(content, getString(R.string.look_theme));
        content.addView(dayAndNight(), cardParams());
        content.addView(spacer(10));
        // Edge to edge: the themes slide in from the side of the screen.
        View themesRow = themeCarousel();
        content.setClipToPadding(false);
        themesRow.setPadding(content.getPaddingLeft(), 0, content.getPaddingRight(), 0);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = -content.getPaddingLeft();
        tlp.rightMargin = -content.getPaddingRight();
        content.addView(themesRow, tlp);

        LinearLayout themes = card();
        // "Personnalisé": four colours to choose, shown while that theme is selected.
        LinearLayout mine = new LinearLayout(activity);
        mine.setOrientation(LinearLayout.VERTICAL);
        String[] names = {getString(R.string.look_bg), getString(R.string.look_keys), getString(R.string.look_letters), getString(R.string.look_accent)};
        String[] subs = {getString(R.string.look_bg_sub), getString(R.string.look_keys_sub), getString(R.string.look_letters_sub),
                getString(R.string.look_accent_sub)};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            mine.addView(colorRow(names[i], subs[i], () -> prefs.getCustomColors()[idx], col -> {
                int[] c = prefs.getCustomColors();
                c[idx] = col;
                prefs.setCustomColors(c);
                refreshLivePreviewAppearance();
            }));
        }
        Runnable mineRefresh = () -> themes.setVisibility(
                prefs.getTheme() == KeyboardTheme.CUSTOM ? View.VISIBLE : View.GONE);
        selectionRefreshers.add(mineRefresh);
        mineRefresh.run();
        themes.addView(mine);
        LinearLayout.LayoutParams clp = cardParams();
        clp.topMargin = dp(10);
        content.addView(themes, clp);

        LinearLayout shapes = card();
        shapes.addView(keyShapeChooser());
        addSection(content, getString(R.string.look_key_shape), shapes);

        LinearLayout trail = card();
        trail.addView(label(getString(R.string.look_colour)));
        LinearLayout colorRow = new LinearLayout(activity);
        colorRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int col : TRAIL_SWATCHES) {
            View swatch = new View(activity);
            Runnable refresh = () -> swatch.setBackground(swatchDrawable(col, prefs.getEffectiveTrailColor() == col));
            selectionRefreshers.add(refresh);
            refresh.run();
            shrinkOnPress(swatch);
            swatch.setOnClickListener(v -> {
                prefs.setTrailColorOverride(col);
                refreshLivePreviewAppearance();
            });
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(34), dp(34));
            slp.setMarginEnd(dp(8));
            colorRow.addView(swatch, slp);
        }
        // Any other colour: the picker.
        ImageView more = icon(R.drawable.ic_plus, colors.text, 18);
        more.setContentDescription(getString(R.string.look_other_colour));
        shrinkOnPress(more);
        Runnable moreRefresh = () -> {
            int cur = prefs.getEffectiveTrailColor();
            boolean other = true;
            for (int c : TRAIL_SWATCHES) if (c == cur) other = false;
            more.setBackground(other ? swatchDrawable(cur, true) : rounded(colors.surface2, colors.stroke, dp(17)));
            more.setImageTintList(ColorStateList.valueOf(
                    other ? (KeyboardTheme.isLightColor(cur) ? Color.BLACK : Color.WHITE) : colors.text));
        };
        selectionRefreshers.add(moreRefresh);
        moreRefresh.run();
        more.setOnClickListener(v -> activity.colorPicker().open(getString(R.string.look_trail_colour), prefs.getEffectiveTrailColor(), col -> {
            prefs.setTrailColorOverride(col);
            refreshLivePreviewAppearance();
        }));
        colorRow.addView(more, new LinearLayout.LayoutParams(dp(34), dp(34)));
        HorizontalScrollView colorScroll = new HorizontalScrollView(activity);
        colorScroll.setHorizontalScrollBarEnabled(false);
        colorScroll.addView(colorRow);
        trail.addView(colorScroll);
        addSlider(trail, getString(R.string.look_thickness), "", 2, 14, prefs.getTrailWidthDp(), val -> {
            prefs.setTrailWidthDp(val);
            refreshLivePreviewAppearance();
        });
        addSwitchRow(trail, getString(R.string.look_show_trail), getString(R.string.look_show_trail_sub),
                prefs.isShowTrail(), checked -> {
                    prefs.setShowTrail(checked);
                    refreshLivePreviewAppearance();
                });
        addSection(content, getString(R.string.look_trail), trail);

        addSection(content, getString(R.string.look_bg_image), buildBackgroundCard());

        LinearLayout size = card();
        addSlider(size, getString(R.string.look_height), "", 180, 320, prefs.getKeyboardHeightDp(), val -> {
            prefs.setKeyboardHeightDp(val);
            refreshLivePreviewAppearance();
        });
        addSection(content, getString(R.string.look_size), size);

        LinearLayout app = card();
        app.addView(caption(getString(R.string.look_app_sub)));
        app.addView(spacer(8));
        app.addView(appLookChooser());
        addSection(content, getString(R.string.look_app), app);
    }

    /** One theme all the time, or one for the day and one for the night: then which is being chosen. */
    private View dayAndNight() {
        LinearLayout card = card();
        addSwitchRow(card, getString(R.string.look_day_night), getString(R.string.look_day_night_sub),
                prefs.isAutoTheme(), checked -> {
                    prefs.showThemeOf(null);
                    prefs.setAutoTheme(checked);
                    refreshLivePreviewAppearance();
                    activity.reopenPage(SettingsActivity.Page.APPEARANCE);
                });
        if (!prefs.isAutoTheme()) return card;
        LinearLayout row = new LinearLayout(activity);
        row.setPadding(0, dp(4), 0, dp(6));
        for (boolean night : new boolean[] {false, true}) {
            TextView chip = choiceChip(getString(night ? R.string.look_night : R.string.look_day), 14);
            paintChoice(chip, night == prefs.isNight());
            chip.setOnClickListener(v -> {
                if (night == prefs.isNight()) return;
                prefs.showThemeOf(night);
                refreshLivePreviewAppearance();
                activity.reopenPage(SettingsActivity.Page.APPEARANCE);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
            if (night) lp.setMarginStart(dp(6));
            row.addView(chip, lp);
        }
        card.addView(row);
        return card;
    }

    /** Square, rounded or round keys, for every theme. */
    private View keyShapeChooser() {
        LinearLayout row = new LinearLayout(activity);
        int[] names = {R.string.look_shape_square, R.string.look_shape_rounded, R.string.look_shape_round};
        KeyboardPreferences.KeyShape[] shapes = KeyboardPreferences.KeyShape.values();
        for (int i = 0; i < shapes.length; i++) {
            KeyboardPreferences.KeyShape shape = shapes[i];
            TextView chip = choiceChip(getString(names[i]), 14);
            Runnable refresh = () -> paintChoice(chip, shape == prefs.getKeyShape());
            selectionRefreshers.add(refresh);
            refresh.run();
            chip.setOnClickListener(v -> {
                prefs.setKeyShape(shape);
                refreshLivePreviewAppearance();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
            if (i > 0) lp.setMarginStart(dp(6));
            row.addView(chip, lp);
        }
        return row;
    }

    /** Light or dark settings: the phone's choice, or the user's. */
    private View appLookChooser() {
        LinearLayout row = new LinearLayout(activity);
        int[] names = {R.string.app_lang_system, R.string.look_app_light, R.string.look_app_dark};
        KeyboardPreferences.AppLook[] looks = KeyboardPreferences.AppLook.values();
        for (int i = 0; i < looks.length; i++) {
            KeyboardPreferences.AppLook look = looks[i];
            TextView chip = choiceChip(getString(names[i]), 14);
            paintChoice(chip, look == prefs.getAppLook());
            chip.setOnClickListener(v -> {
                if (look == prefs.getAppLook()) return;
                prefs.setAppLook(look);
                activity.recreate();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
            if (i > 0) lp.setMarginStart(dp(6));
            row.addView(chip, lp);
        }
        return row;
    }

    @Override
    int sideScroll() {
        return carousel.getScrollX();
    }

    @Override
    void restoreSideScroll(int x) {
        carousel.scrollTo(x, 0);
    }

    /** Every theme as a small keyboard, to slide through; opens on the one in use. */
    private View themeCarousel() {
        carousel = new HorizontalScrollView(activity);
        carousel.setHorizontalScrollBarEnabled(false);
        carousel.setClipToPadding(false);
        LinearLayout row = new LinearLayout(activity);
        for (KeyboardTheme t : KeyboardTheme.values()) {
            t.resolveSystemColors(activity, prefs.isNight());
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(TILE_DP), ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(dp(10));
            row.addView(themeTile(t), lp);
        }
        carousel.addView(row);
        int inUse = prefs.getTheme().ordinal();
        carousel.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View v, int l, int t, int right, int b, int ol, int ot, int or, int ob) {
                v.removeOnLayoutChangeListener(this);
                View tile = row.getChildAt(inUse);
                carousel.scrollTo(row.getLeft() + tile.getLeft() - (right - l - tile.getWidth()) / 2, 0);
            }
        });
        return carousel;
    }

    private interface ColorSupplier {
        int get();
    }

    /** A labelled colour: tapping it opens the picker. */
    private View colorRow(String title, String subtitle, ColorSupplier current, IntConsumer onPick) {
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(10));
        LinearLayout col = new LinearLayout(activity);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(title, 15, colors.text, false));
        col.addView(text(subtitle, 12.5f, colors.text2, false));
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        View swatch = new View(activity);
        Runnable refresh = () -> swatch.setBackground(rounded(current.get(), colors.stroke, dp(10)));
        selectionRefreshers.add(refresh);
        refresh.run();
        row.addView(swatch, new LinearLayout.LayoutParams(dp(48), dp(34)));
        rowTouch(row);
        row.setPadding(0, dp(10), 0, dp(10));
        row.setOnClickListener(v -> activity.colorPicker().open(title, current.get(), onPick));
        return row;
    }

    private View buildBackgroundCard() {
        LinearLayout card = card();
        card.addView(caption(getString(R.string.look_image_intro)));
        LinearLayout buttons = new LinearLayout(activity);
        buttons.setPadding(0, dp(8), 0, dp(4));
        TextView choose = pill(getString(R.string.look_choose_image), colors.accent, colors.onAccent);
        choose.setOnClickListener(v -> activity.files().pickBackground());
        buttons.addView(choose);
        TextView remove = pill(getString(R.string.remove), colors.surface2, colors.text);
        remove.setOnClickListener(v -> {
            prefs.setBackgroundImageSeq(0);
            new File(activity.getFilesDir(), KeyboardPreferences.BACKGROUND_FILE).delete();
            refreshLivePreviewAppearance();
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.setMarginStart(dp(10));
        buttons.addView(remove, rlp);
        card.addView(buttons);

        LinearLayout dim = new LinearLayout(activity);
        dim.setOrientation(LinearLayout.VERTICAL);
        addSlider(dim, getString(R.string.look_shade), " %", 0, 90, prefs.getBackgroundDim(), val -> {
            prefs.setBackgroundDim(val);
            refreshLivePreviewAppearance();
        });
        card.addView(dim);
        Runnable refresh = () -> {
            boolean has = prefs.getBackgroundImageSeq() != 0;
            remove.setVisibility(has ? View.VISIBLE : View.GONE);
            dim.setVisibility(has ? View.VISIBLE : View.GONE);
        };
        selectionRefreshers.add(refresh);
        refresh.run();
        return card;
    }

    private View themeTile(KeyboardTheme t) {
        LinearLayout tile = new LinearLayout(activity);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setPadding(dp(8), dp(8), dp(8), dp(10));

        GestureDemoView mini = new GestureDemoView(activity, prefs.getDefaultLayout(), t, t.defaultTrailColor,
                prefs.getSpaceLabel(), swipeDemo(), true);
        mini.setClipToOutline(true);
        tile.addView(mini, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout foot = new LinearLayout(activity);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        foot.setPaddingRelative(dp(4), dp(8), dp(2), 0);
        TextView name = text(t.label(activity), 13.5f, colors.text, false);
        name.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        foot.addView(name, new LinearLayout.LayoutParams(0, dp(22), 1f));
        ImageView check = icon(R.drawable.ic_check, colors.onAccent, 14);
        check.setBackground(rounded(colors.accent, colors.accent, dp(11)));
        foot.addView(check, new LinearLayout.LayoutParams(dp(22), dp(22)));
        tile.addView(foot);

        Runnable refresh = () -> {
            boolean sel = prefs.getTheme() == t;  // also refreshes the custom theme's colours
            mini.setBackground(rounded(t.boardBgColor, t.boardBgColor, dp(12)));
            mini.setColors(t, sel ? prefs.getEffectiveTrailColor() : t.defaultTrailColor);
            GradientDrawable shape = rounded(colors.surface, colors.surface, dp(20));
            if (sel) shape.setStroke(dp(2), colors.accent);
            tile.setBackground(touchable(shape, dp(20)));
            tile.setSelected(sel);
            check.setVisibility(sel ? View.VISIBLE : View.INVISIBLE);
        };
        selectionRefreshers.add(refresh);
        refresh.run();
        shrinkOnPress(tile);
        tile.setOnClickListener(v -> {
            if (t == KeyboardTheme.CUSTOM) {
                prefs.setCustomColors(prefs.getCustomColors());
            } else {
                prefs.setTheme(t);
            }
            refreshLivePreviewAppearance();
        });
        return tile;
    }
}
