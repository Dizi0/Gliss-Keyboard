package io.github.dizi0.gliss.settings;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.prefs.GestureLog;
import io.github.dizi0.gliss.prefs.UserHistory;

/** What the keyboard learned, profile backup, gesture log. */
final class AdvancedPage extends SettingsPage {

    private TextView gestureLogStatus;

    AdvancedPage(SettingsActivity activity) {
        super(activity);
    }

    @Override
    void build(LinearLayout content) {
        LinearLayout learn = card();
        learn.addView(buildLearningRow());
        addSection(content, getString(R.string.adv_learned), learn);
        addSection(content, getString(R.string.adv_backup), buildProfileBackupCard());
        addSection(content, getString(R.string.adv_log), buildGestureLogCard());
    }

    @Override
    void refresh() {
        refreshGestureLogStatus();
    }

    /** What the keyboard learned from the user's corrections (local only), with a reset. */
    private View buildLearningRow() {
        UserHistory history = UserHistory.get(activity);
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(12));
        LinearLayout texts = new LinearLayout(activity);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.addView(text(getString(R.string.adv_habits), 15, colors.text, true));
        TextView sub = text(learningSummary(history.size()), 12.5f, colors.text2, false);
        texts.addView(sub);
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView reset = pill(getString(R.string.adv_forget), colors.surface2, colors.text);
        reset.setOnClickListener(v -> {
            history.clear();
            sub.setText(learningSummary(0));
            Toast.makeText(activity, getString(R.string.adv_forgotten), Toast.LENGTH_SHORT).show();
        });
        row.addView(reset);
        return row;
    }

    private String learningSummary(int words) {
        String base = getString(R.string.adv_learn_summary);
        return words == 0 ? base : base + " " + getResources().getQuantityString(R.plurals.words_learned, words, words);
    }

    private View buildProfileBackupCard() {
        LinearLayout card = card();
        TextView sub = text(getString(R.string.adv_backup_sub), 12.5f, colors.text2, false);
        sub.setPadding(0, 0, 0, dp(10));
        card.addView(sub);

        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);

        TextView imp = pill(getString(R.string.action_import), colors.surface2, colors.text);
        imp.setOnClickListener(v -> activity.files().importProfile());
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ilp.setMarginEnd(dp(8));
        row.addView(imp, ilp);

        TextView exp = pill(getString(R.string.action_export), colors.accent, colors.onAccent);
        exp.setOnClickListener(v -> activity.files().exportProfile());
        row.addView(exp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(row);
        return card;
    }

    /**
     * Opt-in journal of real swipes and what happened to them (kept, corrected, erased), exported
     * as a file to tune the engine on the user's own gestures (tools/native_harness/replay.cpp).
     */
    private View buildGestureLogCard() {
        LinearLayout card = card();
        TextView sub = text(getString(R.string.adv_log_sub), 12.5f, colors.text2, false);
        sub.setPadding(0, 0, 0, dp(4));
        card.addView(sub);
        addSwitchRow(card, getString(R.string.adv_log_record), null, prefs.isGestureLog(), checked -> {
            prefs.setGestureLog(checked);
            refreshGestureLogStatus();
        });
        card.addView(divider());

        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(12), 0, dp(4));
        gestureLogStatus = text("", 13.5f, colors.text2, false);
        row.addView(gestureLogStatus, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView clear = pill(getString(R.string.clear), colors.surface2, colors.text);
        clear.setOnClickListener(v -> {
            GestureLog.get(activity).clear();
            gestureLogStatus.postDelayed(this::refreshGestureLogStatus, 300);
            Toast.makeText(activity, getString(R.string.adv_log_cleared), Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMarginEnd(dp(8));
        row.addView(clear, clp);
        TextView export = pill(getString(R.string.action_export), colors.accent, colors.onAccent);
        export.setOnClickListener(v -> activity.files().exportGestureLog());
        row.addView(export);
        card.addView(row);
        refreshGestureLogStatus();
        return card;
    }

    private void refreshGestureLogStatus() {
        if (gestureLogStatus == null) return;
        int n = GestureLog.get(activity).count();
        String state = prefs.isGestureLog() ? getString(R.string.action_on) : getString(R.string.action_off);
        gestureLogStatus.setText(n < 0 ? state : state + " · " + getResources().getQuantityString(R.plurals.gestures, n, n));
    }
}
