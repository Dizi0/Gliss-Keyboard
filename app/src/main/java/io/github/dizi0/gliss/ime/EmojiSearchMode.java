package io.github.dizi0.gliss.ime;

import java.util.ArrayList;
import java.util.List;

/** Emoji search: while it is on, the keys type a query in the bar instead of text in the field. */
final class EmojiSearchMode {

    private static final String[] POPULAR_EMOJIS = {
            "😂", "❤️", "😍", "🤣", "😊", "🙏", "😭", "😘", "👍", "🔥",
            "🎉", "😅", "🥺", "✨", "💀", "😁", "👏", "😎", "🤔", "🙄",
            "🥰", "🥳", "🤩", "😤", "😴", "🫶", "💯", "👀", "🙌", "😉",
            "😢", "😡", "🤗", "🤭", "🤫", "🫡", "🤝", "👌", "🤞", "🫶"
    };

    private final GlissKeyboardView keyboard;
    private final CandidatesBarView bar;
    private final StringBuilder query = new StringBuilder();
    private boolean active;

    EmojiSearchMode(GlissKeyboardView keyboard, CandidatesBarView bar) {
        this.keyboard = keyboard;
        this.bar = bar;
    }

    boolean isActive() {
        return active;
    }

    void start() {
        active = true;
        query.setLength(0);
        refresh();
    }

    void stop() {
        if (!active) return;
        active = false;
        query.setLength(0);
        if (bar != null) {
            bar.hideEmojiSearch();
            bar.setLivePreviewText(null);
            bar.setCandidateItems(null);
        }
    }

    /** Off without touching the suggestions (the caller resets them itself). */
    void reset() {
        active = false;
        query.setLength(0);
        if (bar != null) {
            bar.hideEmojiSearch();
        }
    }

    /** A swiped word replaces the query. */
    void setQuery(String word) {
        query.setLength(0);
        query.append(word);
        refresh();
    }

    /** True when the key was for the search; false when it ended it and must act as usual. */
    boolean onKey(int keyCode) {
        switch (keyCode) {
            case QwertyLayoutModel.KEYCODE_BACKSPACE -> {
                if (query.length() > 0) {
                    query.setLength(query.length() - 1);
                    refresh();
                } else {
                    stop();
                }
                return true;
            }
            case QwertyLayoutModel.KEYCODE_ENTER, QwertyLayoutModel.KEYCODE_SPACE -> {
                stop();
                return true;
            }
            default -> {
                if (keyCode > 0 && Character.isLetterOrDigit((char) keyCode)) {
                    query.append((char) keyCode);
                    refresh();
                    return true;
                }
                stop();
                return false;
            }
        }
    }

    private void refresh() {
        if (bar == null) return;
        String q = query.toString();
        List<String> hits = q.isEmpty() ? defaultList() : EmojiSearch.search(q, 40);
        bar.showEmojiSearch(q, hits, this::stop);
    }

    /** Recently used emoji, then popular ones. */
    private List<String> defaultList() {
        List<String> out = new ArrayList<>(40);
        java.util.LinkedHashSet<String> seen = new java.util.LinkedHashSet<>();
        android.content.Context ctx = keyboard.getContext();
        if (ctx != null) {
            String recents = ctx.getSharedPreferences("gliss_emoji", android.content.Context.MODE_PRIVATE)
                    .getString("recents", "");
            if (!recents.isEmpty()) {
                for (String e : recents.split(" ")) {
                    if (!e.isEmpty() && seen.add(e)) {
                        out.add(e);
                        if (out.size() >= 40) return out;
                    }
                }
            }
        }
        for (String e : POPULAR_EMOJIS) {
            if (seen.add(e)) {
                out.add(e);
                if (out.size() >= 40) break;
            }
        }
        return out;
    }
}
