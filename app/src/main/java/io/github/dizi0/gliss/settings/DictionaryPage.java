package io.github.dizi0.gliss.settings;

import android.content.Context;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.prefs.TextShortcutsStore;
import io.github.dizi0.gliss.prefs.UserDictionaryStore;
import java.util.List;

/** Personal words and text snippets. */
final class DictionaryPage extends SettingsPage {

    private final UserDictionaryStore userDict = new UserDictionaryStore(ctx);
    private LinearLayout userWordsContainer;

    DictionaryPage(SettingsActivity activity) {
        super(activity);
    }

    @Override
    void build(LinearLayout content) {
        content.addView(intro(getString(R.string.words_intro)));
        content.addView(buildUserDictionaryCard(), cardParams());
        addSection(content, getString(R.string.shortcuts_title), buildTextShortcutsCard());
    }

    private View buildTextShortcutsCard() {
        LinearLayout card = card();
        TextView sub = text(getString(R.string.shortcuts_sub), 12.5f, TEXT_2, false);
        sub.setPadding(0, 0, 0, dp(10));
        card.addView(sub);

        TextShortcutsStore store = TextShortcutsStore.get(activity);
        EditText trigInput = new EditText(activity);
        trigInput.setHint(getString(R.string.shortcuts_trigger_hint));
        trigInput.setHintTextColor(TEXT_2);
        trigInput.setTextColor(TEXT);
        trigInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        trigInput.setSingleLine(true);
        trigInput.setBackground(rounded(BG, STROKE, dp(10)));
        trigInput.setPadding(dp(12), dp(8), dp(12), dp(8));

        EditText expInput = new EditText(activity);
        expInput.setHint(getString(R.string.shortcuts_expansion_hint));
        expInput.setHintTextColor(TEXT_2);
        expInput.setTextColor(TEXT);
        expInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        expInput.setSingleLine(true);
        expInput.setBackground(rounded(BG, STROKE, dp(10)));
        expInput.setPadding(dp(12), dp(8), dp(12), dp(8));

        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.bottomMargin = dp(8);
        card.addView(trigInput, ilp);

        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        elp.rightMargin = dp(8);
        row.addView(expInput, elp);

        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(8), 0, 0);

        Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            list.removeAllViews();
            List<TextShortcutsStore.Shortcut> all = store.getAll();
            if (all.isEmpty()) {
                list.addView(text(getString(R.string.shortcuts_empty), 12.5f, TEXT_2, false));
                return;
            }
            for (TextShortcutsStore.Shortcut s : all) {
                LinearLayout item = new LinearLayout(activity);
                item.setGravity(Gravity.CENTER_VERTICAL);
                item.setPadding(0, dp(4), 0, dp(4));
                TextView tv = text(s.trigger + "  →  " + s.expansion, 13.5f, TEXT, false);
                item.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                TextView del = text("✕", 14, TEXT_2, true);
                del.setPadding(dp(10), dp(4), dp(4), dp(4));
                del.setOnClickListener(v -> {
                    store.remove(s.trigger);
                    refresh[0].run();
                });
                item.addView(del);
                list.addView(item);
            }
        };

        TextView addBtn = pill(getString(R.string.add), ACCENT, ON_ACCENT);
        addBtn.setOnClickListener(v -> {
            String t = trigInput.getText().toString().trim();
            String e = expInput.getText().toString().trim();
            if (store.add(t, e)) {
                trigInput.setText("");
                expInput.setText("");
                refresh[0].run();
                Toast.makeText(activity, getString(R.string.shortcuts_added, t), Toast.LENGTH_SHORT).show();
            }
        });
        row.addView(addBtn);
        card.addView(row);
        card.addView(list);
        refresh[0].run();
        return card;
    }

    private View buildUserDictionaryCard() {
        LinearLayout card = card();
        TextView sub = text(getString(R.string.words_card),
                12.5f, TEXT_2, false);
        sub.setPadding(0, 0, 0, dp(10));
        card.addView(sub);

        LinearLayout addRow = new LinearLayout(activity);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText wordInput = new EditText(activity);
        wordInput.setHint(getString(R.string.words_new));
        wordInput.setHintTextColor(TEXT_2);
        wordInput.setTextColor(TEXT);
        wordInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        wordInput.setSingleLine(true);
        wordInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
        wordInput.setBackground(rounded(BG, STROKE, dp(10)));
        wordInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        // This field uses the system keyboard: hide the docked one meanwhile (never two keyboards).
        wordInput.setOnFocusChangeListener((v, hasFocus) -> {
            if (hasFocus) {
                activity.dock().hide();
                InputMethodManager imm = (InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE);
                if (imm != null) imm.showSoftInput(v, InputMethodManager.SHOW_IMPLICIT);
            } else {
                activity.dock().hideSystemKeyboard(v);
                activity.dock().showIfWanted();
            }
        });
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        wlp.rightMargin = dp(8);
        addRow.addView(wordInput, wlp);

        TextView addBtn = pill(getString(R.string.add), ACCENT, ON_ACCENT);
        Runnable add = () -> {
            String w = wordInput.getText().toString().trim();
            if (userDict.addWord(w)) {
                wordInput.setText("");
                prefs.setAutoSpace(prefs.isAutoSpace());  // bumps the change counter for the IME
                refreshUserWordsList();
                activity.dock().reloadDictionary();
                Toast.makeText(activity, getString(R.string.word_added, w), Toast.LENGTH_SHORT).show();
            } else if (w.length() < 2) {
                Toast.makeText(activity, getString(R.string.words_min), Toast.LENGTH_SHORT).show();
            }
        };
        addBtn.setOnClickListener(v -> add.run());
        wordInput.setOnEditorActionListener((v, actionId, event) -> {
            add.run();
            return true;
        });
        addRow.addView(addBtn);
        card.addView(addRow);

        userWordsContainer = new LinearLayout(activity);
        userWordsContainer.setOrientation(LinearLayout.VERTICAL);
        userWordsContainer.setPadding(0, dp(8), 0, 0);
        card.addView(userWordsContainer);
        refreshUserWordsList();
        return card;
    }

    private void refreshUserWordsList() {
        if (userWordsContainer == null) return;
        userWordsContainer.removeAllViews();
        List<String> words = userDict.getWords();
        if (words.isEmpty()) {
            TextView empty = text(getString(R.string.words_none), 13, TEXT_2, false);
            empty.setPadding(0, dp(6), 0, 0);
            userWordsContainer.addView(empty);
            return;
        }
        for (int i = 0; i < words.size(); i++) {
            String w = words.get(i);
            if (i > 0) userWordsContainer.addView(divider());
            LinearLayout row = new LinearLayout(activity);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, dp(8));
            row.addView(text(w, 15, TEXT, false),
                    new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView del = text(getString(R.string.remove), 13, WARN, true);
            del.setPadding(dp(10), dp(4), 0, dp(4));
            del.setOnClickListener(v -> {
                userDict.removeWord(w);
                prefs.setAutoSpace(prefs.isAutoSpace());
                refreshUserWordsList();
                activity.dock().reloadDictionary();
            });
            row.addView(del);
            userWordsContainer.addView(row);
        }
    }
}
