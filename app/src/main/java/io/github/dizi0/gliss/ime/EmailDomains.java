package io.github.dizi0.gliss.ime;

import io.github.dizi0.gliss.prefs.KeyboardPreferences.Dictionary;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** What comes after the "@" of an e-mail address: the common providers of the language being written. */
final class EmailDomains {

    private static final int MAX = 6;

    private EmailDomains() {
    }

    /**
     * What is already written after the "@" of the address before the cursor ("" right after it), or
     * null when the cursor does not follow an address ("@jean" alone is a mention).
     */
    static String typedDomain(CharSequence before) {
        if (before == null) return null;
        int i = before.length();
        while (i > 0 && isDomainChar(before.charAt(i - 1))) i--;
        if (i < 2 || before.charAt(i - 1) != '@' || !isNameChar(before.charAt(i - 2))) return null;
        return before.subSequence(i, before.length()).toString();
    }

    /** The domains {@code typed} may be the start of, most common first; empty once one is complete. */
    static List<String> complete(String typed, Dictionary language) {
        String start = typed.toLowerCase(Locale.ROOT);
        List<String> out = new ArrayList<>();
        for (String d : domains(language)) {
            if (d.equals(start)) return new ArrayList<>();
            if (d.startsWith(start) && out.size() < MAX) out.add(d);
        }
        return out;
    }

    private static String[] domains(Dictionary language) {
        return switch (language) {
            case FR -> new String[] {"gmail.com", "outlook.fr", "hotmail.fr", "orange.fr", "icloud.com", "yahoo.fr",
                    "free.fr", "laposte.net", "sfr.fr", "wanadoo.fr", "live.fr", "bbox.fr", "hotmail.com", "outlook.com",
                    "yahoo.com", "proton.me", "protonmail.com"};
            case DE -> new String[] {"gmail.com", "gmx.de", "web.de", "t-online.de", "outlook.de", "icloud.com",
                    "hotmail.de", "yahoo.de", "freenet.de", "gmx.net", "outlook.com", "hotmail.com", "proton.me"};
            case ES -> new String[] {"gmail.com", "hotmail.com", "outlook.com", "yahoo.es", "icloud.com", "hotmail.es",
                    "outlook.es", "yahoo.com", "telefonica.net", "proton.me"};
            case IT -> new String[] {"gmail.com", "libero.it", "hotmail.it", "outlook.it", "icloud.com", "yahoo.it",
                    "virgilio.it", "tiscali.it", "alice.it", "hotmail.com", "outlook.com", "proton.me"};
            case PT -> new String[] {"gmail.com", "hotmail.com", "outlook.com", "icloud.com", "sapo.pt", "outlook.pt",
                    "yahoo.com", "uol.com.br", "yahoo.com.br", "bol.com.br", "proton.me"};
            case NL -> new String[] {"gmail.com", "hotmail.com", "outlook.com", "icloud.com", "ziggo.nl", "kpnmail.nl",
                    "live.nl", "hotmail.nl", "home.nl", "planet.nl", "yahoo.com", "proton.me"};
            case EN, AR -> new String[] {"gmail.com", "outlook.com", "icloud.com", "yahoo.com", "hotmail.com", "live.com",
                    "aol.com", "msn.com", "me.com", "proton.me", "protonmail.com"};
        };
    }

    private static boolean isDomainChar(char c) {
        return (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '.' || c == '-';
    }

    private static boolean isNameChar(char c) {
        return Character.isLetterOrDigit(c) || c == '.' || c == '-' || c == '_' || c == '+';
    }
}
