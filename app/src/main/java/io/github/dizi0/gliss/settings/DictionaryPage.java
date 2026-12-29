package io.github.dizi0.gliss.settings;

import android.animation.LayoutTransition;
import android.content.Context;
import android.text.TextUtils;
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
    private FlowLayout wordChips;
    private View noWords;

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
        TextView sub = text(getString(R.string.shortcuts_sub), 12.5f, colors.text2, false);
        sub.setPadding(0, 0, 0, dp(10));
        card.addView(sub);

        TextShortcutsStore store = TextShortcutsStore.get(activity);
        EditText trigInput = field(getString(R.string.shortcuts_trigger_hint));

        EditText expInput = field(getString(R.string.shortcuts_expansion_hint));

        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ilp.bottomMargin = dp(8);
        card.addView(trigInput, ilp);

        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        elp.setMarginEnd(dp(8));
        row.addView(expInput, elp);

        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(8), 0, 0);

        Runnable[] refresh = new Runnable[1];
        refresh[0] = () -> {
            list.removeAllViews();
            List<TextShortcutsStore.Shortcut> all = store.getAll();
            if (all.isEmpty()) {
                list.addView(text(getString(R.string.shortcuts_empty), 12.5f, colors.text2, false));
                return;
            }
            for (TextShortcutsStore.Shortcut s : all) {
                LinearLayout item = new LinearLayout(activity);
                item.setGravity(Gravity.CENTER_VERTICAL);
                TextView tv = text(s.trigger + "  →  " + s.expansion, 13.5f, colors.text, false);
                item.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                item.addView(iconButton(R.drawable.ic_close, colors.text2, getString(R.string.remove), v -> {
                    store.remove(s.trigger);
                    refresh[0].run();
                }), new LinearLayout.LayoutParams(dp(44), dp(44)));
                list.addView(item);
            }
        };

        TextView addBtn = pill(getString(R.string.add), colors.accent, colors.onAccent);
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
        LinearLayout addRow = new LinearLayout(activity);
        addRow.setGravity(Gravity.CENTER_VERTICAL);
        EditText wordInput = field(getString(R.string.words_new));
        wordInput.setImeOptions(EditorInfo.IME_ACTION_DONE);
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
        wlp.setMarginEnd(dp(8));
        addRow.addView(wordInput, wlp);

        TextView addBtn = pill(getString(R.string.add), colors.accent, colors.onAccent);
        Runnable add = () -> {
            String w = wordInput.getText().toString().trim();
            if (userDict.addWord(w)) {
                wordInput.setText("");
                prefs.setAutoSpace(prefs.isAutoSpace());  // bumps the change counter for the IME
                wordChips.addView(wordChip(w));
                showEmptyWords();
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

        wordChips = new FlowLayout(activity, dp(8));
        wordChips.setPadding(0, dp(14), 0, 0);
        LayoutTransition moves = new LayoutTransition();
        moves.setDuration(180);
        wordChips.setLayoutTransition(moves);  // the others close the gap
        for (String w : userDict.getWords()) wordChips.addView(wordChip(w));
        card.addView(wordChips);
        noWords = emptyWords();
        card.addView(noWords);
        showEmptyWords();
        return card;
    }

    /** A word and its cross. */
    private View wordChip(String word) {
        LinearLayout chip = new LinearLayout(activity);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setBackground(rounded(colors.surface2, colors.surface2, dp(20)));
        TextView name = text(word, 14.5f, colors.text, false);
        name.setPaddingRelative(dp(14), 0, 0, 0);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.END);
        name.setMaxWidth(dp(220));
        chip.addView(name);
        chip.addView(iconButton(R.drawable.ic_close, colors.text2, getString(R.string.delete_word_prompt, word), v -> {
            v.setOnClickListener(null);
            userDict.removeWord(word);
            prefs.setAutoSpace(prefs.isAutoSpace());  // bumps the change counter for the IME
            wordChips.removeView(chip);
            showEmptyWords();
            activity.dock().reloadDictionary();
        }), new LinearLayout.LayoutParams(dp(40), dp(40)));
        return chip;
    }

    private View emptyWords() {
        LinearLayout empty = new LinearLayout(activity);
        empty.setOrientation(LinearLayout.VERTICAL);
        empty.setGravity(Gravity.CENTER_HORIZONTAL);
        empty.setPadding(dp(16), dp(22), dp(16), dp(14));
        empty.addView(badgeIcon(R.drawable.ic_words, 56));
        TextView title = text(getString(R.string.words_none), 15, colors.text, true);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, dp(12), 0, dp(2));
        empty.addView(title);
        TextView sub = text(getString(R.string.words_none_sub), 13, colors.text2, false);
        sub.setGravity(Gravity.CENTER);
        empty.addView(sub);
        return empty;
    }

    private void showEmptyWords() {
        boolean none = userDict.getWords().isEmpty();
        noWords.setVisibility(none ? View.VISIBLE : View.GONE);
        wordChips.setVisibility(none ? View.GONE : View.VISIBLE);
    }

    private EditText field(String hint) {
        EditText f = new EditText(activity);
        f.setHint(hint);
        f.setHintTextColor(colors.text2);
        f.setTextColor(colors.text);
        f.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        f.setSingleLine(true);
        f.setBackground(rounded(colors.bg, colors.stroke, dp(14)));
        f.setPadding(dp(14), dp(10), dp(14), dp(10));
        return f;
    }
}
