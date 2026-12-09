package io.github.dizi0.gliss.ime;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Offline FR + EN emoji search and contextual suggestion index.
 */
public final class EmojiSearch {

    private static final Map<String, String[]> INDEX = new LinkedHashMap<>();

    static {
        // Emotions & reactions
        put("amour love coeur heart", "❤️", "😍", "🥰", "💕");
        put("bisou kiss", "😘", "💋");
        put("rire lol mdr ptdr laugh funny", "😂", "🤣", "😆");
        put("sourire smile happy heureux content", "😊", "😄", "🙂");
        put("clin wink", "😉");
        put("triste sad pleurer cry", "😢", "😭", "😔");
        put("colere angry enerve rage", "😡", "🤬", "😤");
        put("peur scared shock choc waouh wow oho whoa omg", "😲", "😳", "😱", "🤯");
        put("regarde look yeux eyes voir", "👀", "👁️");
        put("chut silence secret shh", "🤫");
        put("ouf phew soulage relieved", "😮‍💨", "😅");
        put("aie ouch ouille hurt", "😣", "🤕");
        put("miam yum yummy delicieux", "😋", "🤤");
        put("beurk yuck degueu gross", "🤢", "🤮");
        put("salut coucou hey hello hi bonjour", "👋", "😊");
        put("pardon desole sorry oops", "🙏", "😔");
        put("allez courage go", "💪", "🔥");
        put("chance luck trefle", "🍀", "🤞");
        put("attends wait stop pause", "✋", "⏳");
        put("penser think reflechir", "🤔", "💭");
        put("cool bg lunettes sunglasses", "😎", "🤙");
        put("malade sick fievre", "🤒", "🤢", "🤧");
        put("fatigue dormir sleep dodo tired", "😴", "🥱", "💤");
        put("fete party birthday anniversaire", "🎉", "🥳", "🎂", "🎈");
        put("cadeau gift", "🎁");
        put("feu fire chaud hot lit", "🔥", "💥");
        put("bravo clap applaudir", "👏", "🙌");
        put("merci thanks prier pray", "🙏");
        put("ok top pouce like good bien super", "👍", "👌", "✅");
        put("non no nul dislike", "👎", "❌");
        put("force muscle", "💪");
        put("cerveau brain idee idea", "🧠", "💡");
        put("etoile star", "⭐", "🌟", "✨");
        put("coeurbrise heartbreak", "💔");
        put("cent 100", "💯");
        put("crotte poop merde", "💩");
        put("fantome ghost", "👻");
        put("crane skull mort dead", "💀", "☠️");
        put("robot ia ai", "🤖");

        // Food & drink
        put("cafe coffee", "☕");
        put("the tea", "🍵");
        put("biere beer", "🍺", "🍻");
        put("vin wine", "🍷", "🥂");
        put("pizza", "🍕");
        put("burger", "🍔");
        put("frites fries", "🍟");
        put("tacos", "🌮");
        put("sushi", "🍣");
        put("gateau cake", "🍰", "🎂");
        put("chocolat chocolate", "🍫");
        put("croissant", "🥐");
        put("pain bread", "🥖", "🍞");
        put("fromage cheese", "🧀");
        put("pomme apple", "🍎", "🍏");
        put("banane banana", "🍌");
        put("fraise strawberry", "🍓");
        put("glace icecream", "🍦");

        // Nature & weather
        put("soleil sun soleil ete summer", "☀️", "🌞");
        put("lune moon nuit night", "🌙", "🌚");
        put("pluie rain", "🌧️", "☔");
        put("neige snow froid cold", "❄️", "☃️");
        put("orage storm eclair lightning", "⚡", "⛈️");
        put("arcenciel rainbow", "🌈");
        put("fleur flower rose", "🌹", "🌸", "💐");
        put("arbre tree foret", "🌲", "🌳");
        put("chat cat", "🐱", "🐈");
        put("chien dog", "🐶", "🐕");
        put("lion", "🦁");
        put("ours bear", "🐻");
        put("singe monkey", "🐵", "🙈");
        put("papillon butterfly", "🦋");
        put("abeille bee", "🐝");

        // Travel, objects, work
        put("avion plane vol flight", "✈️");
        put("voiture car auto", "🚗");
        put("train tgv", "🚆");
        put("velo bike", "🚲");
        put("fusee rocket space", "🚀");
        put("maison home house", "🏠", "🏡");
        put("telephone phone appel call", "📱", "📞");
        put("ordi pc computer laptop", "💻", "⌨️");
        put("musique music chanson song", "🎵", "🎶", "🎧");
        put("photo camera", "📷", "📸");
        put("film cinema movie", "🎬", "🍿");
        put("jeu game gaming", "🎮");
        put("foot football soccer", "⚽");
        put("basket basketball", "🏀");
        put("argent money euro dollar cash", "💰", "💶", "💵");
        put("temps heure clock time", "⏰", "⏳");
        put("cle key", "🔑");
        put("cadenas lock securite", "🔒");
        put("livre book", "📚", "📖");
        put("mail email lettre", "📧", "✉️");
        put("poubelle trash", "🗑️");
        put("france fr", "🇫🇷");
        put("usa us", "🇺🇸");
        put("uk", "🇬🇧");
        put("espagne spain", "🇪🇸");
        put("allemagne germany", "🇩🇪");
        put("italie italy", "🇮🇹");
        put("maroc morocco", "🇲🇦");
        put("algerie algeria", "🇩🇿");
        put("tunisie tunisia", "🇹🇳");
        put("arabie saudi", "🇸🇦");
    }

    private static void put(String keywords, String... emojis) {
        for (String kw : keywords.split(" ")) {
            INDEX.put(kw, emojis);
        }
    }

    private EmojiSearch() {
    }

    /** Exact-word emoji suggestions shown in the candidate bar (empty if none). */
    public static List<String> suggestForWord(String word, int max) {
        List<String> out = new ArrayList<>();
        if (word == null || word.length() < 2 || max <= 0) return out;
        String key = fold(word);
        String[] hits = INDEX.get(key);
        if (hits == null) return out;
        for (int i = 0; i < hits.length && out.size() < max; i++) {
            out.add(hits[i]);
        }
        return out;
    }

    /** Prefix & substring search across FR/EN keywords for the emoji search mode. */
    public static List<String> search(String query, int max) {
        Set<String> out = new LinkedHashSet<>();
        if (query == null || query.trim().isEmpty() || max <= 0) return new ArrayList<>(out);
        String q = fold(query.trim());
        if (q.isEmpty()) return new ArrayList<>(out);
        for (Map.Entry<String, String[]> e : INDEX.entrySet()) {
            if (e.getKey().startsWith(q)) {
                for (String em : e.getValue()) {
                    out.add(em);
                    if (out.size() >= max) return new ArrayList<>(out);
                }
            }
        }
        for (Map.Entry<String, String[]> e : INDEX.entrySet()) {
            if (e.getKey().contains(q) && !e.getKey().startsWith(q)) {
                for (String em : e.getValue()) {
                    out.add(em);
                    if (out.size() >= max) return new ArrayList<>(out);
                }
            }
        }
        return new ArrayList<>(out);
    }

    private static String fold(String s) {
        String n = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        StringBuilder sb = new StringBuilder(n.length());
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (Character.getType(c) != Character.NON_SPACING_MARK && Character.isLetterOrDigit(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}
