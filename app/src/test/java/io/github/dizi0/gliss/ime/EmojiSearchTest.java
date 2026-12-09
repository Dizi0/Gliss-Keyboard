package io.github.dizi0.gliss.ime;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;
import org.junit.Test;

public class EmojiSearchTest {

    @Test
    public void suggestsEmojisForFrenchAndEnglishWords() {
        List<String> feu = EmojiSearch.suggestForWord("feu", 2);
        assertFalse(feu.isEmpty());
        assertTrue(feu.contains("🔥"));

        List<String> love = EmojiSearch.suggestForWord("love", 2);
        assertFalse(love.isEmpty());
        assertTrue(love.contains("❤️"));

        assertTrue(EmojiSearch.suggestForWord("waouh", 2).contains("😲"));
        assertTrue(EmojiSearch.suggestForWord("regarde", 2).contains("👀"));

        assertTrue(EmojiSearch.suggestForWord("anticonstitutionnellement", 2).isEmpty());
    }

    @Test
    public void searchesByPrefixAndAccentInsensitive() {
        List<String> hits = EmojiSearch.search("anniv", 5);
        assertFalse(hits.isEmpty());
        assertTrue(hits.contains("🎉"));

        List<String> cafe = EmojiSearch.search("café", 5);
        assertTrue(cafe.contains("☕"));
    }
}
