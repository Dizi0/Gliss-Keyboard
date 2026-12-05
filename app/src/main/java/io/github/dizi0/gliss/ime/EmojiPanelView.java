package io.github.dizi0.gliss.ime;

import io.github.dizi0.gliss.R;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.dizi0.gliss.prefs.KeyboardTheme;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Emoji panel shown in place of the keys: category tabs (recents first), a scrolling grid and a
 * bottom row (ABC / space / backspace). Categories come from assets/emoji.txt
 * (tools/build_emoji.py); emoji the device font cannot draw are hidden.
 */
public final class EmojiPanelView extends LinearLayout {

    public interface Listener {
        void onEmoji(String emoji);
        void onEmojiBackspace();
        void onEmojiSpace();
        void onEmojiClose();
        default void onEmojiSearchRequested() {}
    }

    private static final String PREFS = "gliss_emoji";
    private static final String KEY_RECENTS = "recents";
    private static final int MAX_RECENTS = 32;
    private static final String RECENTS_ICON = "🕘";

    private static final class Category {
        final String icon;
        final String label;
        final List<String> emoji;

        Category(String icon, String label, List<String> emoji) {
            this.icon = icon;
            this.label = label;
            this.emoji = emoji;
        }
    }

    private static List<Category> cachedCategories;

    private final SharedPreferences store;
    private final List<Category> categories = new ArrayList<>();
    private final List<String> recents = new ArrayList<>();
    private final LinearLayout tabs;
    private final GridView grid;
    private final EmojiAdapter adapter = new EmojiAdapter();
    private final TextView categoryLabel;
    private final TextView abcButton;
    private final TextView searchButton;
    private final TextView spaceButton;
    private final TextView backspaceButton;

    private Listener listener;
    private KeyboardTheme theme = KeyboardTheme.OBSIDIAN_BLUE;
    private int accent = KeyboardTheme.OBSIDIAN_BLUE.defaultTrailColor;
    private int selected = 0;

    private final Runnable backspaceRepeat = new Runnable() {
        @Override
        public void run() {
            if (listener != null) listener.onEmojiBackspace();
            postDelayed(this, 70L);
        }
    };

    public EmojiPanelView(Context context) {
        super(context);
        setOrientation(VERTICAL);
        store = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        loadRecents();
        categories.add(new Category(RECENTS_ICON, getContext().getString(R.string.emoji_recent), recents));
        categories.addAll(loadCategories(context));

        tabs = new LinearLayout(context);
        tabs.setOrientation(HORIZONTAL);
        addView(tabs, new LayoutParams(LayoutParams.MATCH_PARENT, dp(40)));
        for (int i = 0; i < categories.size(); i++) {
            final int idx = i;
            TextView tab = new TextView(context);
            tab.setText(categories.get(i).icon);
            tab.setContentDescription(categoryName(categories.get(i).label));
            tab.setGravity(Gravity.CENTER);
            tab.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            tab.setOnClickListener(v -> selectCategory(idx));
            tabs.addView(tab, new LayoutParams(0, LayoutParams.MATCH_PARENT, 1f));
        }

        FrameLayout gridFrame = new FrameLayout(context);
        grid = new GridView(context);
        grid.setColumnWidth(dp(46));
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setVerticalScrollBarEnabled(false);
        grid.setSelector(new GradientDrawable());
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((parent, view, position, id) -> {
            String e = adapter.getItem(position);
            if (listener != null) listener.onEmoji(e);
            addRecent(e);
        });
        gridFrame.addView(grid, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        categoryLabel = new TextView(context);
        categoryLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        categoryLabel.setGravity(Gravity.CENTER);
        categoryLabel.setVisibility(GONE);
        gridFrame.addView(categoryLabel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        addView(gridFrame, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout bottom = new LinearLayout(context);
        bottom.setOrientation(HORIZONTAL);
        bottom.setPadding(dp(3), dp(3), dp(3), dp(4));
        abcButton = bottomKey(context, "ABC", 15);
        abcButton.setOnClickListener(v -> {
            if (listener != null) listener.onEmojiClose();
        });
        searchButton = bottomKey(context, "🔍", 16);
        searchButton.setOnClickListener(v -> {
            if (listener != null) listener.onEmojiSearchRequested();
        });
        spaceButton = bottomKey(context, "", 14);
        spaceButton.setOnClickListener(v -> {
            if (listener != null) listener.onEmojiSpace();
        });
        backspaceButton = bottomKey(context, "⌫", 20);
        backspaceButton.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN -> {
                    v.setPressed(true);
                    if (listener != null) listener.onEmojiBackspace();
                    postDelayed(backspaceRepeat, 380L);
                }
                case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.setPressed(false);
                    removeCallbacks(backspaceRepeat);
                }
                default -> {
                }
            }
            return true;
        });
        bottom.addView(abcButton, weighted(1.3f));
        bottom.addView(searchButton, weighted(1.0f));
        bottom.addView(spaceButton, weighted(4.1f));
        bottom.addView(backspaceButton, weighted(1.4f));
        addView(bottom, new LayoutParams(LayoutParams.MATCH_PARENT, dp(50)));

        applyTheme(theme, accent);
        selectCategory(recents.isEmpty() ? 1 : 0);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    /** Called when the panel is opened: recents may have changed elsewhere (other keyboard view). */
    public void onShown() {
        loadRecents();
        if (selected == 0) {
            selectCategory(0);
        }
    }

    public void applyTheme(KeyboardTheme t, int accentColor) {
        this.theme = t;
        this.accent = accentColor;
        setBackgroundColor(t.boardBgColor);
        tabs.setBackgroundColor(t.barBgColor);
        categoryLabel.setTextColor(t.hintTextColor);
        for (TextView b : new TextView[]{abcButton, searchButton, spaceButton, backspaceButton}) {
            b.setTextColor(t.keyTextColor);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(b == spaceButton ? t.keyBgColor : t.fnKeyBgColor);
            bg.setCornerRadius(dp(8));
            b.setBackground(bg);
        }
        refreshTabs();
    }

    private TextView bottomKey(Context context, String label, int sizeSp) {
        TextView tv = new TextView(context);
        tv.setText(label);
        tv.setGravity(Gravity.CENTER);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return tv;
    }

    private void selectCategory(int idx) {
        selected = Math.max(0, Math.min(categories.size() - 1, idx));
        Category c = categories.get(selected);
        adapter.setItems(c.emoji);
        grid.setSelection(0);
        spaceButton.setText(categoryName(c.label));
        boolean emptyRecents = selected == 0 && recents.isEmpty();
        categoryLabel.setText(getContext().getString(R.string.emoji_recent_empty));
        categoryLabel.setVisibility(emptyRecents ? VISIBLE : GONE);
        refreshTabs();
    }

    private void refreshTabs() {
        for (int i = 0; i < tabs.getChildCount(); i++) {
            View tab = tabs.getChildAt(i);
            if (i == selected) {
                GradientDrawable underline = new GradientDrawable();
                underline.setColor(android.graphics.Color.argb(60,
                        android.graphics.Color.red(accent), android.graphics.Color.green(accent),
                        android.graphics.Color.blue(accent)));
                underline.setCornerRadius(dp(10));
                tab.setBackground(underline);
                tab.setAlpha(1f);
            } else {
                tab.setBackground(null);
                tab.setAlpha(0.6f);
            }
        }
    }

    // ------------------------------------------------------------------------------------------
    // Data
    // ------------------------------------------------------------------------------------------

    private void loadRecents() {
        recents.clear();
        String raw = store.getString(KEY_RECENTS, "");
        if (!raw.isEmpty()) {
            for (String e : raw.split(" ")) {
                if (!e.isEmpty()) recents.add(e);
            }
        }
    }

    private void addRecent(String e) {
        recents.remove(e);
        recents.add(0, e);
        while (recents.size() > MAX_RECENTS) {
            recents.remove(recents.size() - 1);
        }
        store.edit().putString(KEY_RECENTS, String.join(" ", recents)).apply();
        if (selected == 0) {
            // Keep the grid stable while the user taps in "recents"; it refreshes next time.
            categoryLabel.setVisibility(GONE);
        }
    }

    /** emoji.txt names its categories in French: shown in the app language. */
    private String categoryName(String label) {
        int id = switch (label) {
            case "Émotions" -> R.string.emoji_cat_smileys;
            case "Personnes" -> R.string.emoji_cat_people;
            case "Nature" -> R.string.emoji_cat_nature;
            case "Nourriture" -> R.string.emoji_cat_food;
            case "Voyages" -> R.string.emoji_cat_travel;
            case "Activités" -> R.string.emoji_cat_activities;
            case "Objets" -> R.string.emoji_cat_objects;
            case "Symboles" -> R.string.emoji_cat_symbols;
            case "Drapeaux" -> R.string.emoji_cat_flags;
            default -> 0;
        };
        return id == 0 ? label : getContext().getString(id);
    }

    private static synchronized List<Category> loadCategories(Context context) {
        if (cachedCategories != null) {
            return cachedCategories;
        }
        List<Category> out = new ArrayList<>();
        Paint probe = new Paint();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                context.getAssets().open("emoji.txt"), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] parts = line.split("\t");
                if (parts.length < 3) continue;
                List<String> list = new ArrayList<>();
                for (String e : parts[2].split(" ")) {
                    if (e.isEmpty()) continue;
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !probe.hasGlyph(e)) continue;
                    list.add(e);
                }
                if (!list.isEmpty()) {
                    out.add(new Category(parts[0], parts[1], list));
                }
            }
        } catch (Exception ignored) {
            // Missing asset: the panel just shows recents.
        }
        cachedCategories = out;
        return out;
    }

    private final class EmojiAdapter extends BaseAdapter {
        private List<String> items = new ArrayList<>();

        void setItems(List<String> next) {
            items = new ArrayList<>(next);
            notifyDataSetChanged();
        }

        @Override
        public int getCount() {
            return items.size();
        }

        @Override
        public String getItem(int position) {
            return items.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            TextView tv = convertView instanceof TextView ? (TextView) convertView : null;
            if (tv == null) {
                tv = new TextView(getContext());
                tv.setGravity(Gravity.CENTER);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
                tv.setLayoutParams(new AbsListView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, dp(48)));
            }
            tv.setText(items.get(position));
            return tv;
        }
    }

    private LayoutParams weighted(float weight) {
        LayoutParams lp = new LayoutParams(0, LayoutParams.MATCH_PARENT, weight);
        lp.leftMargin = dp(3);
        lp.rightMargin = dp(3);
        return lp;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
