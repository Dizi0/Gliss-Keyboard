package io.github.dizi0.gliss.settings;

import android.graphics.Color;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.KeyboardTheme;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Theme, trail, background image and keyboard size. */
final class AppearancePage extends SettingsPage {

    private static final int[] TRAIL_SWATCHES = {
        Color.parseColor("#5CA8FF"), Color.parseColor("#FF5722"), Color.parseColor("#00E5FF"),
        Color.parseColor("#2ECC71"), Color.parseColor("#BB86FC"), Color.parseColor("#FFD54F"),
        Color.parseColor("#FFFFFF"),
    };

    AppearancePage(SettingsActivity activity) {
        super(activity);
    }

    @Override
    void build(LinearLayout content) {
        content.addView(intro(getString(R.string.look_intro)));
        // The custom tile shows the user's colours even while another theme is in use.
        int[] custom = prefs.getCustomColors();
        KeyboardTheme.CUSTOM.setCustomColors(custom[0], custom[1], custom[2], custom[3]);

        LinearLayout themes = card();
        GridLayout grid = new GridLayout(activity);
        grid.setColumnCount(3);
        for (KeyboardTheme t : KeyboardTheme.values()) {
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED),
                    GridLayout.spec(GridLayout.UNDEFINED, 1f));
            lp.width = 0;
            lp.setMargins(dp(3), dp(3), dp(3), dp(3));
            grid.addView(themeTile(t), lp);
        }
        themes.addView(grid);

        // "Personnalisé": four colours to choose, shown while that theme is selected.
        LinearLayout mine = new LinearLayout(activity);
        mine.setOrientation(LinearLayout.VERTICAL);
        mine.setPadding(0, dp(10), 0, 0);
        mine.addView(divider());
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
        Runnable mineRefresh = () -> mine.setVisibility(
                prefs.getTheme() == KeyboardTheme.CUSTOM ? View.VISIBLE : View.GONE);
        selectionRefreshers.add(mineRefresh);
        mineRefresh.run();
        themes.addView(mine);
        addSection(content, getString(R.string.look_theme), themes);

        LinearLayout trail = card();
        trail.addView(label(getString(R.string.look_colour)));
        LinearLayout colorRow = new LinearLayout(activity);
        colorRow.setGravity(Gravity.CENTER_VERTICAL);
        for (int col : TRAIL_SWATCHES) {
            View swatch = new View(activity);
            Runnable refresh = () -> swatch.setBackground(swatchDrawable(col, prefs.getEffectiveTrailColor() == col));
            selectionRefreshers.add(refresh);
            refresh.run();
            swatch.setOnClickListener(v -> {
                prefs.setTrailColorOverride(col);
                refreshLivePreviewAppearance();
            });
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(34), dp(34));
            slp.rightMargin = dp(8);
            colorRow.addView(swatch, slp);
        }
        // Any other colour: the picker.
        TextView more = text("+", 18, TEXT, true);
        more.setGravity(Gravity.CENTER);
        Runnable moreRefresh = () -> {
            int cur = prefs.getEffectiveTrailColor();
            boolean other = true;
            for (int c : TRAIL_SWATCHES) if (c == cur) other = false;
            more.setBackground(other ? swatchDrawable(cur, true) : rounded(SURFACE_2, STROKE, dp(17)));
            more.setTextColor(other ? (KeyboardTheme.isLightColor(cur) ? Color.BLACK : Color.WHITE) : TEXT);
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
        col.addView(text(title, 15, TEXT, false));
        col.addView(text(subtitle, 12.5f, TEXT_2, false));
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        View swatch = new View(activity);
        Runnable refresh = () -> swatch.setBackground(rounded(current.get(), STROKE, dp(10)));
        selectionRefreshers.add(refresh);
        refresh.run();
        row.addView(swatch, new LinearLayout.LayoutParams(dp(48), dp(34)));
        row.setOnClickListener(v -> activity.colorPicker().open(title, current.get(), onPick));
        return row;
    }

    private View buildBackgroundCard() {
        LinearLayout card = card();
        card.addView(caption(getString(R.string.look_image_intro)));
        LinearLayout buttons = new LinearLayout(activity);
        buttons.setPadding(0, dp(8), 0, dp(4));
        TextView choose = pill(getString(R.string.look_choose_image), ACCENT, ON_ACCENT);
        choose.setOnClickListener(v -> activity.files().pickBackground());
        buttons.addView(choose);
        TextView remove = pill(getString(R.string.remove), SURFACE_2, TEXT);
        remove.setOnClickListener(v -> {
            prefs.setBackgroundImageSeq(0);
            new File(activity.getFilesDir(), KeyboardPreferences.BACKGROUND_FILE).delete();
            refreshLivePreviewAppearance();
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rlp.leftMargin = dp(10);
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
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setPadding(dp(6), dp(6), dp(6), dp(6));

        // Mini keyboard: board background, three rows of keys, a trail stroke.
        FrameLayout mini = new FrameLayout(activity);
        LinearLayout rows = new LinearLayout(activity);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(dp(5), dp(6), dp(5), dp(6));
        List<View> keyViews = new ArrayList<>();
        List<Boolean> fnFlags = new ArrayList<>();
        for (int r = 0; r < 3; r++) {
            LinearLayout keys = new LinearLayout(activity);
            int n = r == 2 ? 3 : 5;
            for (int k = 0; k < n; k++) {
                View key = new View(activity);
                keyViews.add(key);
                fnFlags.add(r == 2 && k != 1);
                LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(0, dp(10), r == 2 && k == 1 ? 3f : 1f);
                klp.setMargins(dp(1), dp(1), dp(1), dp(1));
                keys.addView(key, klp);
            }
            rows.addView(keys, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        mini.addView(rows);
        View trail = new View(activity);
        trail.setRotation(-14f);
        mini.addView(trail, new FrameLayout.LayoutParams(dp(44), dp(3), Gravity.CENTER));
        tile.addView(mini, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView name = text(t.label(activity), 11.5f, TEXT_2, false);
        name.setGravity(Gravity.CENTER);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setPadding(0, dp(6), 0, 0);
        tile.addView(name, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        Runnable refresh = () -> {
            boolean sel = prefs.getTheme() == t;  // also refreshes the custom theme's colours
            mini.setBackground(rounded(t.boardBgColor, t.boardBgColor, dp(10)));
            for (int i = 0; i < keyViews.size(); i++) {
                int c = fnFlags.get(i) ? t.fnKeyBgColor : t.keyBgColor;
                keyViews.get(i).setBackground(rounded(c, c, dp(3)));
            }
            trail.setBackground(rounded(t.defaultTrailColor, t.defaultTrailColor, dp(2)));
            tile.setBackground(rounded(sel ? SURFACE_2 : SURFACE, sel ? ACCENT : SURFACE, dp(12)));
            name.setTextColor(sel ? TEXT : TEXT_2);
        };
        selectionRefreshers.add(refresh);
        refresh.run();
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
