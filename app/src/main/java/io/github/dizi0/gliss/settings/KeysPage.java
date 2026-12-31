package io.github.dizi0.gliss.settings;

import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import java.util.ArrayList;
import java.util.List;

/** Typing and keys. */
final class KeysPage extends SettingsPage {

    KeysPage(SettingsActivity activity) {
        super(activity);
    }

    @Override
    void build(LinearLayout content) {
        LinearLayout keys = card();
        addSwitchRow(keys, getString(R.string.keys_number_row), getString(R.string.keys_number_row_sub),
                prefs.isShowNumberRow(), checked -> {
                    prefs.setShowNumberRow(checked);
                    refreshLivePreviewAppearance();
                });
        keys.addView(divider());
        addSwitchRow(keys, getString(R.string.keys_hints), getString(R.string.keys_hints_sub),
                prefs.isShowKeyHints(), checked -> {
                    prefs.setShowKeyHints(checked);
                    refreshLivePreviewAppearance();
                });
        addSection(content, getString(R.string.keys_keyboard), keys);

        LinearLayout side = card();
        side.addView(caption(getString(R.string.keys_side_intro)));
        side.addView(label(getString(R.string.keys_left_space)));
        side.addView(sideKeyChooser(true));
        side.addView(label(getString(R.string.keys_right_space)));
        side.addView(sideKeyChooser(false));
        addSection(content, getString(R.string.keys_side_title), side);

        LinearLayout writing = card();
        addSwitchRow(writing, getString(R.string.keys_auto_space), getString(R.string.keys_auto_space_sub),
                prefs.isAutoSpace(), prefs::setAutoSpace);
        writing.addView(divider());
        addSwitchRow(writing, getString(R.string.keys_auto_cap), getString(R.string.keys_auto_cap_sub),
                prefs.isAutoCap(), prefs::setAutoCap);
        writing.addView(divider());
        addSwitchRow(writing, getString(R.string.keys_autocorrect),
                getString(R.string.keys_autocorrect_sub),
                prefs.isAutoCorrect(), prefs::setAutoCorrect);
        writing.addView(divider());
        addSwitchRow(writing, getString(R.string.keys_double_space), getString(R.string.keys_double_space_sub),
                prefs.isDoubleSpacePeriod(), prefs::setDoubleSpacePeriod);
        writing.addView(divider());
        addSwitchRow(writing, getString(R.string.keys_swipe_undo), getString(R.string.keys_swipe_undo_sub),
                prefs.isSwipeUndoBackspace(), prefs::setSwipeUndoBackspace);
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            writing.addView(divider());
            addSwitchRow(writing, getString(R.string.keys_autofill), getString(R.string.keys_autofill_sub),
                    prefs.isAutofillInBar(), prefs::setAutofillInBar);
        }
        addSection(content, getString(R.string.keys_writing), writing);

        LinearLayout haptic = card();
        addSwitchRow(haptic, getString(R.string.keys_vibration), getString(R.string.keys_vibration_sub),
                prefs.isHapticEnabled(), checked -> {
                    prefs.setHapticEnabled(checked);
                    refreshLivePreviewAppearance();
                });
        addSlider(haptic, getString(R.string.keys_strength), " ms", 4, 50, prefs.getHapticDurationMs(), val -> {
            prefs.setHapticDurationMs(val);
            refreshLivePreviewAppearance();
        });
        addSection(content, getString(R.string.keys_vibration), haptic);

        LinearLayout sound = card();
        LinearLayout volume = new LinearLayout(activity);
        volume.setOrientation(LinearLayout.VERTICAL);
        addSwitchRow(sound, getString(R.string.keys_sound), getString(R.string.keys_sound_sub), prefs.isKeySound(), checked -> {
            prefs.setKeySound(checked);
            volume.setVisibility(checked ? View.VISIBLE : View.GONE);
            refreshLivePreviewAppearance();
        });
        addSlider(volume, getString(R.string.keys_volume), " %", 5, 100, prefs.getKeySoundVolume(), val -> {
            prefs.setKeySoundVolume(val);
            refreshLivePreviewAppearance();
        });
        volume.setVisibility(prefs.isKeySound() ? View.VISIBLE : View.GONE);
        sound.addView(volume);
        addSection(content, getString(R.string.keys_sound_title), sound);
    }

    /** A row of the characters a key beside the space bar can type; the current one highlighted. */
    private View sideKeyChooser(boolean left) {
        LinearLayout row = new LinearLayout(activity);
        List<TextView> chips = new ArrayList<>();
        Runnable refresh = () -> {
            char cur = left ? prefs.getLeftOfSpace() : prefs.getRightOfSpace();
            for (int i = 0; i < chips.size(); i++) {
                boolean on = KeyboardPreferences.SIDE_KEY_CHOICES[i] == cur;
                paintChoice(chips.get(i), on);
            }
        };
        for (char ch : KeyboardPreferences.SIDE_KEY_CHOICES) {
            TextView chip = choiceChip(String.valueOf(ch), 18);
            chip.setOnClickListener(v -> {
                if (left) prefs.setSideKeys(ch, prefs.getRightOfSpace());
                else prefs.setSideKeys(prefs.getLeftOfSpace(), ch);
                refreshLivePreviewAppearance();
            });
            chips.add(chip);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(42), 1f);
            if (row.getChildCount() > 0) lp.setMarginStart(dp(5));
            row.addView(chip, lp);
        }
        selectionRefreshers.add(refresh);
        refresh.run();
        return row;
    }
}
