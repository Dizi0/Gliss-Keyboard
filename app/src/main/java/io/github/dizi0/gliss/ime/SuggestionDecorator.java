package io.github.dizi0.gliss.ime;

import io.github.dizi0.gliss.engine.SwipeEngine;
import io.github.dizi0.gliss.prefs.KeyboardPreferences;
import io.github.dizi0.gliss.prefs.TextShortcutsStore;
import java.util.ArrayList;
import java.util.List;

/** What the bar adds to the engine's suggestions: text snippets, emoji, Arabic harakat (Tashkeel). */
final class SuggestionDecorator {

    private final GlissKeyboardView keyboard;
    private final KeyboardPreferences prefs;

    SuggestionDecorator(GlissKeyboardView keyboard, KeyboardPreferences prefs) {
        this.keyboard = keyboard;
        this.prefs = prefs;
    }

    /** The snippet {@code triggerWord} expands to comes first, its emoji third at most. */
    List<SwipeEngine.CandidateItem> decorate(
            List<SwipeEngine.CandidateItem> items, String triggerWord, CharSequence beforeCtx) {
        List<SwipeEngine.CandidateItem> out = tashkeelItems(beforeCtx, items);
        if (out == null) out = new ArrayList<>();
        if (triggerWord != null && !triggerWord.isEmpty() && keyboard.getContext() != null) {
            String exp = TextShortcutsStore.get(keyboard.getContext()).findExpansion(triggerWord);
            if (exp != null) {
                out.add(0, new SwipeEngine.CandidateItem(exp, 2.0f));
            }
            List<String> emojis = EmojiSearch.suggestForWord(triggerWord, 1);
            for (String em : emojis) {
                int pos = Math.min(2, out.size());
                out.add(pos, new SwipeEngine.CandidateItem(em, 0.1f));
            }
        }
        return out;
    }

    List<SwipeEngine.CandidateItem> tashkeelItems(
            CharSequence before, List<SwipeEngine.CandidateItem> items) {
        if (!prefs.isArabicTashkeel() || items == null || items.isEmpty()) return items;
        android.content.Context ctx = keyboard.getContext();
        if (ctx == null) return items;
        ArabicTashkeel engine = ArabicTashkeel.get(ctx);
        String prev = SwipeCommitHelper.contextWord(before);
        List<SwipeEngine.CandidateItem> out = new ArrayList<>(items.size());
        for (SwipeEngine.CandidateItem it : items) {
            if (it == null || it.word == null || it.word.isEmpty() || WordText.isSingleEmojiCandidate(it.word)) {
                out.add(it);
            } else {
                out.add(new SwipeEngine.CandidateItem(engine.diacritize(prev, it.word), it.score));
            }
        }
        return out;
    }

    String tashkeelWord(CharSequence before, String word) {
        if (!prefs.isArabicTashkeel() || word == null || word.isEmpty()) return word;
        android.content.Context ctx = keyboard.getContext();
        if (ctx == null) return word;
        return ArabicTashkeel.get(ctx).diacritize(SwipeCommitHelper.contextWord(before), word);
    }
}
