package io.github.dizi0.gliss.ime;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.prefs.ClipboardStore;
import io.github.dizi0.gliss.prefs.KeyboardTheme;
import java.util.List;

/**
 * Local clipboard history panel shown in place of the keys: tap to paste, pin/unpin snippets,
 * delete items, or clear unpinned history.
 */
public final class ClipboardPanelView extends LinearLayout {

    public interface Listener {
        void onClipboardInsert(String text);
        void onClipboardClose();
    }

    private final ClipboardStore store;
    private final LinearLayout header;
    private final TextView titleLabel;
    private final TextView clearBtn;
    private final TextView closeBtn;
    private final LinearLayout listContainer;
    private final ScrollView scroll;

    private Listener listener;
    private KeyboardTheme theme = KeyboardTheme.BLACK;
    private int accent = KeyboardTheme.BLACK.defaultTrailColor;

    public ClipboardPanelView(Context context) {
        super(context);
        setOrientation(VERTICAL);
        this.store = ClipboardStore.get(context);

        header = new LinearLayout(context);
        header.setOrientation(HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(8), dp(4), dp(8), dp(4));

        closeBtn = pillBtn(context.getString(R.string.clip_abc));
        closeBtn.setOnClickListener(v -> {
            if (listener != null) listener.onClipboardClose();
        });
        header.addView(closeBtn);

        titleLabel = new TextView(context);
        titleLabel.setText(R.string.clip_title);
        titleLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        titleLabel.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        titleLabel.setGravity(Gravity.CENTER);
        header.addView(titleLabel, new LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        clearBtn = pillBtn(context.getString(R.string.clip_clear));
        clearBtn.setOnClickListener(v -> {
            store.clearUnpinned();
            refresh();
        });
        header.addView(clearBtn);
        addView(header, new LayoutParams(LayoutParams.MATCH_PARENT, dp(42)));

        scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        listContainer = new LinearLayout(context);
        listContainer.setOrientation(VERTICAL);
        int p = dp(6);
        listContainer.setPadding(p, dp(4), p, dp(8));
        scroll.addView(listContainer, new ScrollView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        applyTheme(theme, accent);
    }

    public void setListener(Listener listener) {
        this.listener = listener;
    }

    public void onShown(boolean passwordMode) {
        store.captureFromSystem(getContext(), passwordMode);
        refresh();
    }

    public void applyTheme(KeyboardTheme t, int accentColor) {
        this.theme = t;
        this.accent = accentColor;
        setBackgroundColor(t.boardBgColor);
        header.setBackgroundColor(t.barBgColor);
        titleLabel.setTextColor(t.boardTextColor);
        stylePill(closeBtn, t.enterColor(accentColor), KeyboardTheme.onColor(t.enterColor(accentColor)));
        stylePill(clearBtn, t.fnKeyBgColor, t.keyTextColor);
        refresh();
    }

    private void refresh() {
        listContainer.removeAllViews();
        List<ClipboardStore.Entry> items = store.getEntries();
        if (items.isEmpty()) {
            TextView empty = new TextView(getContext());
            empty.setText(R.string.clip_empty);
            empty.setTextColor(theme.boardHintColor);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(16), dp(32), dp(16), dp(16));
            listContainer.addView(empty);
            return;
        }
        for (ClipboardStore.Entry e : items) {
            LinearLayout card = new LinearLayout(getContext());
            card.setOrientation(HORIZONTAL);
            card.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(theme.keyBgColor);
            bg.setCornerRadius(dp(8));
            if (e.pinned) bg.setStroke(dp(1), accent);
            card.setBackground(bg);
            card.setPadding(dp(10), dp(8), dp(6), dp(8));
            LayoutParams clp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
            clp.bottomMargin = dp(6);

            TextView tv = new TextView(getContext());
            tv.setText(e.text);
            tv.setTextColor(theme.keyTextColor);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            tv.setMaxLines(2);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            tv.setOnClickListener(v -> {
                if (listener != null) listener.onClipboardInsert(e.text);
            });
            card.addView(tv, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

            TextView pin = iconAction(e.pinned ? "📌" : "📍", e.pinned ? KeyboardTheme.readable(accent, theme.keyBgColor, theme.keyTextColor) : theme.hintTextColor);
            pin.setOnClickListener(v -> {
                store.togglePin(e.id);
                refresh();
            });
            card.addView(pin);

            TextView del = iconAction("✕", theme.hintTextColor);
            del.setOnClickListener(v -> {
                store.remove(e.id);
                refresh();
            });
            card.addView(del);

            listContainer.addView(card, clp);
        }
    }

    private TextView pillBtn(String label) {
        TextView tv = new TextView(getContext());
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setPadding(dp(12), dp(6), dp(12), dp(6));
        return tv;
    }

    private void stylePill(TextView tv, int bg, int fg) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bg);
        gd.setCornerRadius(dp(14));
        tv.setBackground(gd);
        tv.setTextColor(fg);
    }

    private TextView iconAction(String glyph, int color) {
        TextView tv = new TextView(getContext());
        tv.setText(glyph);
        tv.setTextColor(color);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(10), dp(4), dp(8), dp(4));
        return tv;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
