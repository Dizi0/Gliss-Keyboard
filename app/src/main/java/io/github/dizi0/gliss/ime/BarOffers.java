package io.github.dizi0.gliss.ime;

import android.app.AlertDialog;
import android.content.Context;
import android.view.inputmethod.InputConnection;
import io.github.dizi0.gliss.R;
import io.github.dizi0.gliss.engine.SwipeEngine;
import io.github.dizi0.gliss.prefs.ClipboardStore;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.TextShortcutsStore;
import io.github.dizi0.gliss.prefs.UserDictionaryStore;
import io.github.dizi0.gliss.prefs.UserHistory;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The bar's chips that do something other than write a suggestion: paste the clipboard, add or
 * delete a word, restore deleted text, expand a snippet typed as symbols ("@@"). A chip is
 * recognised by its label when the bar reports it picked.
 */
final class BarOffers {

    private final TypingController typing;
    private final TypingController.Host host;
    private final GlissKeyboardView keyboard;
    private final CandidatesBarView bar;
    private final UserHistory history;

    private String clipLabel;
    private String clipText;
    private String addWord;
    private String addLabel;
    private String deleteWord;
    private String deleteLabel;
    private String deletedText;
    private String restoreLabel;
    private String snippetTrigger;
    private String snippetExpansion;
    private String conversionLabel;
    private List<SwipeEngine.CandidateItem> emailItems = Collections.emptyList();
    private final Map<String, TextWrap> wraps = new LinkedHashMap<>();

    BarOffers(TypingController typing, TypingController.Host host, GlissKeyboardView keyboard,
              CandidatesBarView bar, UserHistory history) {
        this.typing = typing;
        this.host = host;
        this.keyboard = keyboard;
        this.bar = bar;
        this.history = history;
    }

    // Showing the chips

    /** "Paste …" for a text just copied, or null. */
    SwipeEngine.CandidateItem clipboard(boolean passwordMode) {
        Context ctx = keyboard.getContext();
        if (ctx == null || passwordMode) {
            clipLabel = null;
            clipText = null;
            return null;
        }
        String clip = ClipboardStore.get(ctx).getPendingClip();
        if (clip == null || clip.trim().isEmpty()) {
            clipLabel = null;
            clipText = null;
            return null;
        }
        String flat = clip.replace('\r', ' ').replace('\n', ' ').replace('\t', ' ').trim();
        if (flat.isEmpty()) {
            clipLabel = null;
            clipText = null;
            return null;
        }
        final int maxPreview = 16;
        String preview = flat.length() > maxPreview ? flat.substring(0, maxPreview) + "…" : flat;
        String label = ctx.getString(R.string.paste_clip_chip, preview);
        clipLabel = label;
        clipText = clip;
        return new SwipeEngine.CandidateItem(label, 0.5f);
    }

    /** "+ Ajouter « mot »". */
    void offerAdd(String word) {
        addWord = word;
        addLabel = keyboard.getContext().getString(R.string.add_word_chip, word);
        show(addLabel, 1f);
    }

    /** Text just erased: one tap puts it back. */
    void offerRestore(String deleted, boolean passwordMode) {
        if (passwordMode || deleted == null || deleted.trim().length() < 2
                || bar == null || keyboard.getContext() == null) {
            deletedText = null;
            restoreLabel = null;
            return;
        }
        deletedText = deleted;
        String flat = deleted.replace('\n', ' ').trim();
        String preview = flat.length() > 14 ? flat.substring(0, 14) + "…" : flat;
        restoreLabel = keyboard.getContext().getString(R.string.restore_deleted_chip, preview);
        show(restoreLabel, 1f);
    }

    /** Long press on a suggestion: offers to delete that word (not one of our own chips). */
    void offerDelete(String word) {
        if (isEmail(word) || wraps.containsKey(word) || word.equals(conversionLabel) || word.equals(addLabel) || word.equals(restoreLabel) || word.equals(clipLabel) || word.equals(deleteLabel)) {
            return;
        }
        Context ctx = keyboard.getContext();
        if (ctx == null) return;
        deleteWord = word;
        deleteLabel = ctx.getString(R.string.delete_word_prompt, word);
        show(deleteLabel, 1f);
    }

    /** Shows what {@code token} expands to; false when it is not a snippet trigger. */
    boolean offerSnippet(String token) {
        if (keyboard.getContext() == null) return false;
        String exp = TextShortcutsStore.get(keyboard.getContext()).findExpansion(token);
        if (exp == null) return false;
        snippetTrigger = token;
        snippetExpansion = exp;
        if (bar != null) show(exp, 2f);
        return true;
    }

    /** Text is selected: what can be put around it. */
    void offerWraps(KeyboardPreferences.Dictionary language) {
        if (bar == null || keyboard.getContext() == null) return;
        if (!wraps.isEmpty()) return;  // the selection grows under the finger: already shown
        Context ctx = keyboard.getContext();
        List<SwipeEngine.CandidateItem> items = new ArrayList<>();
        for (TextWrap w : TextWrap.values()) {
            String word = switch (w) {
                case QUOTES, BRACKETS -> "…";
                case BOLD -> ctx.getString(R.string.wrap_bold);
                case ITALIC -> ctx.getString(R.string.wrap_italic);
                case STRIKE -> ctx.getString(R.string.wrap_strike);
            };
            String label = w.label(language, word);
            wraps.put(label, w);
            items.add(new SwipeEngine.CandidateItem(label, 1f));
        }
        bar.setActionItems(items);
    }

    /** Nothing selected any more; true if the chips were there. */
    boolean clearWraps() {
        boolean shown = !wraps.isEmpty();
        wraps.clear();
        return shown;
    }

    /** "5 miles" just written: its conversion among the suggestions. */
    List<SwipeEngine.CandidateItem> withConversion(List<SwipeEngine.CandidateItem> items, CharSequence text, boolean english) {
        conversionLabel = null;
        UnitConverter.Conversion c = UnitConverter.before(text, english);
        if (c == null) return items;
        conversionLabel = "→ " + c.result;
        List<SwipeEngine.CandidateItem> out = items != null ? new ArrayList<>(items) : new ArrayList<>();
        out.add(Math.min(1, out.size()), new SwipeEngine.CandidateItem(conversionLabel, 1f));
        return out;
    }

    /** "jean@g": the addresses it may be; {@code typed} is what follows the "@". */
    void offerEmail(String typed, KeyboardPreferences.Dictionary language) {
        List<SwipeEngine.CandidateItem> items = new ArrayList<>();
        for (String domain : EmailDomains.complete(typed, language)) {
            items.add(new SwipeEngine.CandidateItem("@" + domain, 1f));
        }
        emailItems = items;
        if (bar == null) return;
        if (items.isEmpty()) bar.setCandidateItems(null);
        else bar.setActionItems(items);
    }

    private boolean isEmail(String label) {
        for (SwipeEngine.CandidateItem it : emailItems) {
            if (it.word.equals(label)) return true;
        }
        return false;
    }

    private void show(String label, float score) {
        bar.setCandidateItems(Collections.singletonList(new SwipeEngine.CandidateItem(label, score)));
    }

    void clearSnippet() {
        snippetTrigger = null;
        snippetExpansion = null;
    }

    /** An ordinary suggestion was picked: the chips are gone (the clipboard one keeps its text). */
    void clear() {
        deletedText = null;
        restoreLabel = null;
        clearSnippet();
        addWord = null;
        addLabel = null;
        deleteWord = null;
        deleteLabel = null;
    }

    // Picking them

    /** Pastes the clipboard if {@code label} is its chip. */
    boolean pickClipboard(InputConnection ic, String label) {
        if (clipText == null || !label.equals(clipLabel)) return false;
        String text = clipText;
        Context ctx = keyboard.getContext();
        if (ctx != null) {
            ClipboardStore.get(ctx).consumePendingClip(text);
        }
        clipLabel = null;
        clipText = null;
        commit(ic, text);
        return true;
    }

    /** Performs the chip {@code label} stands for; false when it is an ordinary suggestion. */
    boolean pick(InputConnection ic, String label) {
        TextWrap wrap = wraps.get(label);
        if (wrap != null) {
            typing.wrapSelection(ic, wrap);
            return true;
        }
        if (isEmail(label)) {
            emailItems = Collections.emptyList();
            typing.completeAddress(ic, label.substring(1));
            return true;
        }
        if (label.equals(conversionLabel)) {
            conversionLabel = null;
            typing.replaceQuantity(ic, label.substring(2));
            return true;
        }
        if (label.equals(addLabel)) {
            addToDictionary();
            return true;
        }
        if (deleteWord != null && label.equals(deleteLabel)) {
            String target = deleteWord;
            deleteWord = null;
            deleteLabel = null;
            showDeleteConfirmDialog(target);
            return true;
        }
        if (deletedText != null && label.equals(restoreLabel)) {
            String text = deletedText;
            deletedText = null;
            restoreLabel = null;
            commit(ic, text);
            return true;
        }
        if (snippetTrigger != null && label.equals(snippetExpansion)) {
            int triggerLength = snippetTrigger.length();
            clearSnippet();
            typing.beginEdit();
            try {
                ic.beginBatchEdit();
                ic.deleteSurroundingText(triggerLength, 0);
                ic.commitText(label + " ", 1);
            } finally {
                ic.endBatchEdit();
                typing.endEdit();
            }
            typing.reset();
            typing.markAutoSpace();
            typing.updateAutoShift();
            return true;
        }
        return false;
    }

    private void commit(InputConnection ic, String text) {
        typing.beginEdit();
        try {
            ic.commitText(text, 1);
        } finally {
            typing.endEdit();
        }
        typing.reset();
        typing.updateAutoShift();
    }

    private void showDeleteConfirmDialog(String target) {
        Context ctx = keyboard.getContext();
        if (ctx == null || bar == null) return;
        AlertDialog dlg = new AlertDialog.Builder(ctx)
                .setTitle(R.string.delete_word_confirm_title)
                .setMessage(ctx.getString(R.string.delete_word_confirm_msg, target))
                .setPositiveButton(R.string.delete_word_confirm_btn, (d, which) -> deleteWordFromDictionary(target))
                .setNegativeButton(android.R.string.cancel, (d, which) -> {
                    if (bar != null) bar.setCandidateItems(null);
                })
                .create();
        android.view.Window win = dlg.getWindow();
        if (win != null && bar.getWindowToken() != null) {
            android.view.WindowManager.LayoutParams lp = win.getAttributes();
            lp.token = bar.getWindowToken();
            lp.type = android.view.WindowManager.LayoutParams.TYPE_APPLICATION_ATTACHED_DIALOG;
            win.setAttributes(lp);
        }
        dlg.show();
    }

    private void deleteWordFromDictionary(String target) {
        Context ctx = keyboard.getContext();
        if (ctx == null) return;
        UserDictionaryStore store = new UserDictionaryStore(ctx);
        store.removeWord(target);
        store.blockWord(target);
        history.reject(target);
        SwipeEngine engine = host.engine();
        if (engine != null) {
            engine.blockWord(target);
        }
        if (bar != null) {
            bar.flashMessage(ctx.getString(R.string.dict_deleted, target));
        }
    }

    /** Into the personal dictionary, and the engine reloads it. */
    private void addToDictionary() {
        String w = addWord;
        addWord = null;
        addLabel = null;
        Context ctx = keyboard.getContext();
        boolean added = new UserDictionaryStore(ctx).addWord(w);
        SwipeEngine engine = host.engine();
        if (added && engine != null) {
            new Thread(() -> engine.reloadUserWords(ctx), "user-words").start();
        }
        if (bar != null) {
            bar.flashMessage(ctx.getString(added ? R.string.dict_added : R.string.dict_already, w));
        }
    }
}
