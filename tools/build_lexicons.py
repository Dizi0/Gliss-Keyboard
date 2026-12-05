#!/usr/bin/env python3
"""
Rebuilds app/src/main/assets/lexicon_{fr,en}.tsv (word<TAB>weight, sorted by weight desc).

Sources
  * the current asset files (word lists only; their old weights are ignored except as a fallback)
  * wordfreq "large" lists (pip install wordfreq) for frequencies and extra vocabulary

Rules
  * weight = clamp((zipf - 1) / 6.6, 0, 1); words wordfreq doesn't know get FLOOR_WEIGHT.
  * French elisions of the form  l'/d'/j'/n'/s'/m'/t'/qu' + word  are NOT stored: the native
    decoder generates them at runtime for every word starting with a vowel or an h, so the
    dictionary no longer needs 30k mechanically generated (and often absurd) entries.
    Lexicalised forms are kept (c'est, aujourd'hui, jusqu'à, quelqu'un, n'y, l'a, ...).
  * Accent-less / apostrophe-less misspellings (deja, ca, etre, dont->don't...) are dropped when
    the correct form is >= 10x more frequent.
  * New words from wordfreq must be frequent enough and not belong to the other language.

  * French entries get a 3rd column listing the clitics the decoder may glue in front of them
    (letters of "ldjnsmtq"), from Lexique 3.83's part-of-speech data (lexique.org, CC BY-SA 4.0):
    j'/m'/t'/s'/n' only before verbs (j'aime, s'est), d' before nouns/adjectives/infinitives,
    qu' before pronouns/prepositions/verbs. Without Lexique383.tsv only l'/d' are emitted.
  * Subject inversions must agree with the verb (es-tu yes, est-tu no).

Usage:  python tools/build_lexicons.py [--lexique path/to/Lexique383.tsv]   (from the repository root)
Re-running it on its own output is idempotent.
"""
import os
import re
import sys
import unicodedata
from pathlib import Path

import wordfreq

LEXIQUE_PATH = None
for i, a in enumerate(sys.argv):
    if a == "--lexique" and i + 1 < len(sys.argv):
        LEXIQUE_PATH = Path(sys.argv[i + 1])

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app" / "src" / "main" / "assets"

FLOOR_WEIGHT = 0.08
MIN_ZIPF_NEW = {"fr": 2.3, "en": 2.3}
MISSPELLING_GAP = 0.9  # zipf (~ x8 frequency)
FR_UNKNOWN_PENALTY = float(os.environ.get("FR_UNKNOWN_PENALTY", "0.6"))  # zipf, words absent from Lexique
WRONG_ACCENT_GAP = 1.6  # déja / trés / étre: dropped when the right form is ~40x more frequent...
WRONG_ACCENT_MAX_ZIPF = 4.2  # ...and the variant itself is rare (keeps dû, sûr, là...)
# Typos found in the base dictionary by the wrong-accent rule (manually reviewed: the other hits,
# dé, maïs, mémé, vôtre, téléphoné, cuisiné..., are real words and stay).
KNOWN_TYPOS = {
    "lâ", "lé", "cà", "oû", "ià", "wô", "pû", "étre", "méme", "ètait", "trés", "três", "aprés", "aprês",
    "déja", "celà", "içi", "premiére", "derniére", "mére", "mêre", "pére", "pêre", "frére", "frêre",
    "probléme", "problême", "étes", "êtiez", "espére", "espêre", "appellé", "desolé", "inquiéte",
}
VOWELS = set("aeiouyàâäéèêëîïôöùûüÿœæ")

LETTERS = {
    "fr": "a-zàâäéèêëîïôöùûüÿçœæ",
    "en": "a-zéèêëïöüç",
}

# Elisions generated at runtime by the native decoder (see dtw_decoder.cpp kElisions).
RUNTIME_CLITICS = ("l", "d", "j", "n", "s", "m", "t", "qu")

# Lexicalised short elisions whose base is a 1-letter word (cannot be generated: bases need 2+ letters).
# English words French people write as such (chat, social media): kept in French although
# wordfreq counts them more in English. Not "game" (gamme), "live" (livre), "bad", "boy", "call",
# "deal": their gesture is too close to a French word. They get the Lexique-unknown penalty.
FR_ANGLICISMS = set("""
wow hey okay yes yeah nope oops sorry please thanks omg wtf yo hello hi fun team love best look challenge story stories news weekend like likes crush chill replay streaming stream gamer gaming podcast feat hype fake check bro happy friends girl girls posts followers fitness burger spam
""".split())

# Chat words (laughs, abbreviations): wordfreq, built mostly from subtitles and the web,
# under-counts them, and Lexique doesn't list them. No Lexique penalty, plus CHAT_BONUS zipf, so
# "haha" beats "gaga" on a slightly sloppy gesture.
CHAT_WORDS = {
    "fr": set("haha hahaha ahah hihi hehe mdr ptdr lol wesh jsp tkt oups mouais nan".split()),
    "en": set("haha hahaha hehe lol lmao".split()),
}
CHAT_BONUS = 0.6
# Near-unused words that win over a common one on sloppy gestures ("vab" for "bah").
DROPPED = {"fr": {"vab"}, "en": set()}

FR_FORCED = {  # word -> estimated zipf (wordfreq splits elisions, so it can't tell)
    "c'est": 6.6, "c'était": 5.7, "c'étaient": 4.6, "c'en": 4.0, "c'est-à-dire": 4.9,
    "n'a": 5.8, "l'a": 5.6, "m'a": 5.3, "t'a": 5.0, "qu'a": 4.5, "qu'à": 5.0,
    "n'y": 5.4, "j'y": 4.7, "s'y": 4.5, "l'y": 3.6, "m'y": 3.6, "t'y": 3.6, "d'y": 4.0,
    "aujourd'hui": 5.6, "quelqu'un": 5.4, "quelqu'une": 3.5, "presqu'île": 3.3,
    "jusqu'à": 5.5, "jusqu'au": 4.9, "jusqu'aux": 4.2, "jusqu'ici": 4.3, "jusqu'en": 4.3,
    "jusqu'où": 3.8, "jusqu'alors": 3.8,
    "lorsqu'il": 4.5, "lorsqu'elle": 4.0, "lorsqu'on": 4.0, "lorsqu'ils": 3.9, "lorsqu'elles": 3.3,
    "lorsqu'un": 3.6, "lorsqu'une": 3.4,
    "puisqu'il": 4.2, "puisqu'elle": 3.7, "puisqu'on": 3.7, "puisqu'ils": 3.6, "puisqu'elles": 3.1,
    "quoiqu'il": 3.6, "quoiqu'elle": 3.0, "quoiqu'on": 3.0,
    "prud'homme": 3.3, "prud'hommes": 3.5, "chef-d'œuvre": 4.0, "chefs-d'œuvre": 3.5,
}

# Clitic fragments that only exist because some tokenizer split an elision.
FR_FRAGMENTS = {"qu", "jusqu", "lorsqu", "puisqu", "quoiqu", "quelqu", "presqu", "aujourd", "prud"}
SUBJECT_PRONOUNS = {"il", "elle", "on", "ils", "elles", "je", "tu", "nous", "vous", "ce",
                    "t-il", "t-elle", "t-on", "t-ils", "t-elles"}

FR_VOWELLESS_KEEP = {  # abbreviations without vowels that people do swipe
    "svp", "stp", "mdr", "ptdr", "rdv", "bcp", "sms", "dvd", "gps", "pdf", "tgv", "sncf", "psg",
    "tv", "pc", "km", "kg", "wc", "cv", "http", "https",
}
FR_BLOCKLIST = {"y-a-t-il", "y-a-il", "a-tu", "va-tu"}

# Function words: exact clitic sets (same spirit as the old runtime table in dtw_decoder.cpp).
FR_BASE_CLITICS = {
    "il": "qs", "ils": "qs", "elle": "qd", "elles": "qd", "on": "ql", "un": "ldq", "une": "ldq",
    "est": "nslmq", "avoir": "ldnmt", "es": "tnlm", "ai": "jnltm", "as": "tnlm", "ont": "lmtnq", "au": "q", "aux": "q",
    "ou": "", "où": "d", "et": "", "ici": "dq", "eux": "qd", "en": "ldjnsmtq",
    "avait": "lnmtq", "avais": "jlnmt", "était": "nsmtlq", "étais": "jnmt", "avec": "qd",
    "à": "", "y": "", "alors": "q", "ainsi": "q", "après": "dq", "entre": "dq", "autre": "ld",
    "autres": "d", "abord": "d", "ailleurs": "d", "accord": "ld", "habitude": "ld", "aujourd'hui": "dq",
}
PRONOUN_PERSON = {"je": "1s", "tu": "2s", "il": "3s", "elle": "3s", "on": "3s", "nous": "1p",
                  "vous": "2p", "ils": "3p", "elles": "3p"}

EN_CAPITALISE = re.compile(r"^i('(m|ll|ve|d))?$")


def zipf(word, lang):
    return wordfreq.zipf_frequency(word, lang, wordlist="large")


def estimate_zipf(word, lang):
    """Frequency estimate; wordfreq's phrase estimates are far too generous for compounds."""
    if lang == "fr" and word in FR_FORCED:
        return FR_FORCED[word]
    lw = word.lower()
    if ("-" in lw) or (lang == "fr" and "'" in lw):
        parts = [p for p in re.split(r"['\-]", lw) if p]
        if not parts:
            return 0.0
        z = min(zipf(p, lang) for p in parts) - 1.3
        tail = lw.split("-", 1)[1] if "-" in lw else ""
        if lang == "fr" and tail in SUBJECT_PRONOUNS:
            z -= 0.5  # inversions: est-il, a-t-on, dit-elle...
        return max(0.0, z)
    return zipf(lw, lang)


def load_lexique():
    """ortho -> (set of categories, set of 'mode:tense:person' tokens) from Lexique 3.83."""
    info = {}
    if not LEXIQUE_PATH or not LEXIQUE_PATH.exists():
        return info
    with LEXIQUE_PATH.open(encoding="utf-8") as f:
        header = f.readline().rstrip("\n").split("\t")
        i_ortho, i_cg, i_inf = header.index("ortho"), header.index("cgram"), header.index("infover")
        for line in f:
            cols = line.rstrip("\n").split("\t")
            if len(cols) <= i_inf:
                continue
            cats, forms = info.setdefault(cols[i_ortho], (set(), set()))
            if cols[i_cg]:
                cats.add(cols[i_cg])
            forms.update(t for t in cols[i_inf].split(";") if t)
    return info


def fr_clitics(word, z, lex):
    """Clitics the decoder may put in front of `word` (letters of 'ldjnsmtq')."""
    f = fold(word)
    if "'" in word or len(f) < 2 or f[0] not in "aeiouh":
        return ""
    if word in FR_BASE_CLITICS:
        return FR_BASE_CLITICS[word]
    info = lex.get(word)
    if info is None:
        # Unknown to Lexique (names, brands, loanwords): only articles, and only if common enough.
        return "ld" if z >= 3.0 and "-" not in word else ""
    cats, forms = info
    verb = bool(cats & {"VER", "AUX"})
    finite = any(t.split(":")[0] in ("ind", "sub", "cnd", "imp") for t in forms)
    nonfinite = "inf" in forms
    nominal = bool(cats & {"NOM", "ADJ", "ADJ:num", "ADJ:ind", "PRO:ind", "ADV", "PRE"})
    # A pronoun is never elided before a bare past participle: "n'investi", "j'aimé" are wrong.
    conjugated = finite or nonfinite or any(t.startswith("par:pre") for t in forms)
    out = ""
    if nominal or (verb and conjugated):
        out += "l"
    if nominal or (verb and nonfinite):
        out += "d"
    if verb and conjugated:
        if any(t.endswith(":1s") for t in forms):
            out += "j"
        out += "nsmt"
    if verb and finite or cats & {"PRO:per", "PRO:ind", "PRE", "ADV", "ART:ind", "CON"}:
        out += "q"
    return out


def inversion_ok(word, lex):
    """est-tu / a-tu are wrong (es-tu, as-tu): the verb must agree with the inverted pronoun."""
    parts = word.split("-")
    if len(parts) != 2 or parts[1] not in PRONOUN_PERSON or parts[0] not in lex:
        return True
    cats, forms = lex[parts[0]]
    if not cats & {"VER", "AUX"}:
        return True
    person = PRONOUN_PERSON[parts[1]]
    return any(t.endswith(":" + person) for t in forms)


def weight_from_zipf(z):
    if z <= 0:
        return FLOOR_WEIGHT
    return max(FLOOR_WEIGHT, min(1.0, (z - 1.0) / 6.6))


def fold(word):
    nfd = unicodedata.normalize("NFD", word.lower().replace("œ", "oe").replace("æ", "ae"))
    return "".join(c for c in nfd if "a" <= c <= "z")


def has_marks(word):
    return fold(word) != re.sub(r"[^a-z]", "", word.lower())


def read_words(path):
    words = []
    if not path.exists():
        return words
    for line in path.read_text(encoding="utf-8").splitlines():
        if not line or line.startswith("#"):
            continue
        w = line.split("\t", 1)[0].strip()
        if w:
            words.append(w)
    return words


# Real words made of one word repeated, kept even though the word itself is very common.
REDUPLICATED_WORDS = {"so-so", "go-go", "win-win", "bye-bye", "yo-yo", "cha-cha", "cha-cha-cha", "train-train"}


def is_reduplicated_noise(word):
    """'the-the', 'are-are', 'je-je', 'oh-oh-oh-oh': subtitle and tokenizer junk.

    A very common word repeated is noise (genuine ones are listed in REDUPLICATED_WORDS), and so is
    anything repeated four times or more."""
    w = word.lower()
    parts = w.split("-")
    if len(parts) < 2 or len(set(parts)) != 1 or w in REDUPLICATED_WORDS:
        return False
    return len(parts) >= 4 or max(zipf(parts[0], "en"), zipf(parts[0], "fr")) >= 6.0


def is_stutter(word):
    """'j-je', 'm-moi', 'c-c'est', 'y-y-you', 'w-w-what': subtitle transcriptions of stammering."""
    parts = word.lower().split("-")
    last = parts[-1]
    return len(parts) >= 2 and all(0 < len(p) <= 3 and p != last and last.startswith(p) for p in parts[:-1])


def is_runtime_elision(word):
    m = re.match(r"^(qu|[ldjnsmt])'(.+)$", word)
    return bool(m) and len(fold(m.group(2))) >= 2


def build(lang, other, lex):
    path = ASSETS / f"lexicon_{lang}.tsv"
    letters = LETTERS[lang]
    word_re = re.compile(rf"^[{letters}]+(?:['’\-][{letters}]+)*$")

    candidates = {}
    for w in read_words(path):
        if lang == "fr" and (is_runtime_elision(w) or w in FR_FRAGMENTS):
            continue
        if is_reduplicated_noise(w) or is_stutter(w):
            continue
        if lang == "fr" and (w in FR_BLOCKLIST or not inversion_ok(w, lex)):
            continue
        candidates[w] = "seed"

    if lang == "fr":
        for w in FR_FORCED:
            candidates.setdefault(w, "forced")
    for w in CHAT_WORDS[lang]:
        candidates.setdefault(w, "chat")

    for w in wordfreq.top_n_list(lang, 10**7, wordlist="large"):
        if w in candidates:
            continue
        if not word_re.match(w) or len(w) < 2 or re.search(r"(.)\1\1", w):
            continue
        if lang == "fr" and ("'" in w or "’" in w or w in FR_FRAGMENTS):
            continue  # wordfreq splits FR elisions; the few lexicalised ones are in FR_FORCED
        if "-" in w:
            continue  # wordfreq's hyphenated tokens are mostly noise ("the-the"); seeds keep the real ones
        z = zipf(w, lang)
        if z < MIN_ZIPF_NEW[lang]:
            break  # list is sorted by frequency
        if zipf(w, other) > z + 0.3 and z < 4.5 and not (lang == "fr" and w in FR_ANGLICISMS):
            continue  # belongs to the other language (e.g. "the" in French)
        candidates[w] = "wordfreq"

    if lang == "en":
        fixed = {}
        for w, src in candidates.items():
            fixed[w[0].upper() + w[1:] if EN_CAPITALISE.match(w) else w] = src
        candidates = fixed

    # Frequencies (cached)
    zs = {w: estimate_zipf(w, lang) for w in candidates}

    # New web words that are just an elision typed without its apostrophe (jai, quil, lhomme,
    # cetait, aujourdhui...): the decoder already produces the right form from the same gesture.
    if lang == "fr":
        elidable = [b for b in candidates
                    if "'" not in b and fold(b)[:1] in tuple("aeiouh") and zs[b] >= 3.0]
        glued = {c + b for b in elidable for c in RUNTIME_CLITICS}
        apostrophe_folds = {fold(w) for w in candidates if "'" in w}
        for w in list(candidates):
            if candidates[w] == "wordfreq" and (w in glued or fold(w) in apostrophe_folds):
                del candidates[w]

    # Abbreviations without vowels (jr, jt, dr, st, ps...) sit right on the path of short words: a
    # quick "je" stops between R and T and became "jr". French keeps only the ones people type.
    for w in list(candidates):
        if set(w.lower()) & VOWELS or "-" in w or "'" in w:
            continue
        if lang == "fr" and w.lower() not in FR_VOWELLESS_KEEP:
            del candidates[w]
        elif candidates[w] == "wordfreq" and zs[w] < 3.3:
            del candidates[w]

    # Wrong-accent variants (déja, trés, étre, ést...).
    best_by_fold = {}
    for w in candidates:
        k = fold(w)
        if "-" not in w and zs[w] > best_by_fold.get(k, ("", 0.0))[1]:
            best_by_fold[k] = (w, zs[w])
    wrong_accents = []
    for w in list(candidates):
        if not has_marks(w) or zs[w] >= WRONG_ACCENT_MAX_ZIPF:
            continue
        if candidates[w] != "wordfreq" and w not in KNOWN_TYPOS:
            continue  # dictionary words (vôtre, téléphoné...) are trusted; only web additions are suspect
        best_w, best_z = best_by_fold.get(fold(w), (w, 0.0))
        m = re.match(r"^(.*)é(e?s?)$", w)
        stem = m.group(1) if m else ""
        if (m and w not in KNOWN_TYPOS and len(stem) >= 3
                and best_w in (stem + "e", stem + "es", stem + "e" + m.group(2), stem + "er")):
            continue  # past participle next to its noun/verb: centré/centre, importé/importe
        if best_w != w and best_z >= zs[w] + WRONG_ACCENT_GAP:
            wrong_accents.append(w)
            del candidates[w]

    # Drop accent-less / apostrophe-less misspellings when the correct form dominates.
    best_marked = {}
    for w in candidates:
        if (has_marks(w) or "'" in w) and "-" not in w and not is_runtime_elision(w):
            k = fold(w)
            if zs[w] > best_marked.get(k, 0):
                best_marked[k] = zs[w]
    dropped = []
    for w in list(candidates):
        if has_marks(w) or "'" in w or "-" in w or candidates[w] in ("forced", "seed-keep"):
            continue
        k = fold(w)
        if k in best_marked and best_marked[k] >= zs[w] + MISSPELLING_GAP:
            dropped.append(w)
            del candidates[w]

    # Words Lexique doesn't know are mostly first names, brands, acronyms and onomatopoeia that
    # subtitles over-count (Teddy, Jerry, JD, heuu): they keep their place, just a step lower, so
    # a sloppy "test" or "jeu" no longer turns into them.
    penalized = 0
    if lang == "fr" and lex:
        for w in candidates:
            if ("-" not in w and "'" not in w and w not in FR_FORCED and w not in CHAT_WORDS["fr"]
                    and w not in lex and w.lower() not in lex):
                zs[w] = max(0.0, zs[w] - FR_UNKNOWN_PENALTY)
                penalized += 1
        print(f"fr: {penalized} words unknown to Lexique lowered by {FR_UNKNOWN_PENALTY} zipf")

    for w in CHAT_WORDS[lang]:
        if w in zs:
            zs[w] += CHAT_BONUS
    for w in DROPPED[lang]:
        candidates.pop(w, None)

    rows = []
    for w in candidates:
        if len(fold(w)) < 2 and w not in FR_FORCED:
            continue
        rows.append((w, weight_from_zipf(zs[w])))
    rows.sort(key=lambda r: (-r[1], r[0]))

    with path.open("w", encoding="utf-8", newline="\n") as f:
        for w, wt in rows:
            cl = fr_clitics(w, zs[w], lex) if lang == "fr" else ""
            f.write(f"{w}\t{wt:.3f}\t{cl}\n" if cl else f"{w}\t{wt:.3f}\n")

    added = sum(1 for s in candidates.values() if s == "wordfreq")
    print(f"{lang}: {len(rows)} words ({added} from wordfreq, {len(dropped)} accent-less and "
          f"{len(wrong_accents)} wrong-accent misspellings dropped, e.g. {dropped[:8]} {wrong_accents[:8]})")


if __name__ == "__main__":
    langs = [a for a in sys.argv[1:] if a in ("fr", "en")] or ["fr", "en"]
    lexique = load_lexique()
    if "fr" in langs and not lexique:
        print("warning: no --lexique file, French elisions limited to l'/d'")
    for lg in langs:
        build(lg, "en" if lg == "fr" else "fr", lexique)
