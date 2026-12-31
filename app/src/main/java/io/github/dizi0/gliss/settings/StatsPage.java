package io.github.dizi0.gliss.settings;

import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.prefs.TypingStats;
import java.text.NumberFormat;

/** How far the finger went, for fun. */
final class StatsPage extends SettingsPage {

    /** Things everyone can picture, in metres. */
    private static final double[] LANDMARKS = {2.74, 105, 330, 4806, 42195};
    private static final int[] LANDMARK_NAMES = {R.string.stats_table, R.string.stats_pitch, R.string.stats_eiffel,
            R.string.stats_montblanc, R.string.stats_marathon};

    StatsPage(SettingsActivity activity) {
        super(activity);
    }

    @Override
    void build(LinearLayout content) {
        TypingStats s = TypingStats.read(prefs);
        content.addView(intro(getString(R.string.stats_intro)));
        if (s.words == 0) {
            LinearLayout empty = card();
            empty.addView(text(getString(R.string.stats_none), 15, colors.text2, false));
            content.addView(empty, cardParams());
            return;
        }

        LinearLayout month = card();
        figure(month, distance(s.monthMetres), getString(R.string.stats_distance), 34);
        month.addView(divider());
        figure(month, number(s.monthWords, 0), getString(R.string.stats_words), 24);
        addSection(content, getString(R.string.stats_month), month);

        LinearLayout ever = card();
        figure(ever, distance(s.metres), comparison(s.metres), 24);
        ever.addView(divider());
        figure(ever, number(s.words, 0), getString(R.string.stats_words), 24);
        if (!s.longest.isEmpty()) {
            ever.addView(divider());
            figure(ever, s.longest, getString(R.string.stats_longest), 24);
        }
        addSection(content, getString(R.string.stats_ever), ever);

        LinearLayout foot = new LinearLayout(activity);
        TextView reset = pill(getString(R.string.stats_reset), colors.surface2, colors.text);
        reset.setOnClickListener(v -> {
            TypingStats.clear(prefs);
            activity.reopenPage(SettingsActivity.Page.STATS);
        });
        foot.addView(reset);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        content.addView(foot, lp);
    }

    private void figure(LinearLayout card, String value, String what, int size) {
        TextView v = text(value, size, colors.accent, true);
        v.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);  // a French word on an Arabic page
        v.setPadding(0, dp(8), 0, 0);
        card.addView(v);
        TextView w = text(what, 13.5f, colors.text2, false);
        w.setPadding(0, 0, 0, dp(8));
        card.addView(w);
    }

    /** "3.6 times the height of the Eiffel Tower": the tallest landmark already passed. */
    private String comparison(double metres) {
        for (int i = LANDMARKS.length - 1; i >= 0; i--) {
            if (metres >= LANDMARKS[i]) {
                double times = metres / LANDMARKS[i];
                return getString(R.string.stats_times, number(times, times < 10 ? 1 : 0), getString(LANDMARK_NAMES[i]));
            }
        }
        return getString(R.string.stats_distance);
    }

    private String distance(double metres) {
        return distance(this, metres);
    }

    static String distance(SettingsPage page, double metres) {
        return metres < 1000 ? page.getString(R.string.stats_m, number(page, metres, metres < 10 ? 1 : 0))
                : page.getString(R.string.stats_km, number(page, metres / 1000, metres < 100000 ? 1 : 0));
    }

    private String number(double v, int decimals) {
        return number(this, v, decimals);
    }

    static String number(SettingsPage page, double v, int decimals) {
        NumberFormat f = NumberFormat.getInstance(page.getResources().getConfiguration().locale);
        f.setMaximumFractionDigits(decimals);
        return f.format(v);
    }
}
