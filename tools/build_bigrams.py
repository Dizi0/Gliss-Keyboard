#!/usr/bin/env python3
"""
Builds app/src/main/assets/bigrams_{lang}.tsv ("prev<TAB>word<TAB>weight") from a plain-text
corpus, one sentence/line per line. The decoder uses it as context: after "je", "pense" beats
"pensez"; at the start of a sentence ("<s>"), "bonjour" beats "bonjours"...

Corpus used: OpenSubtitles 2018 monolingual (opus.nlpl.eu, conversational, close to what people
type). The first lines of fr.txt.gz / en.txt.gz are enough:
    curl -s https://object.pouta.csc.fi/OPUS-OpenSubtitles/v2018/mono/fr.txt.gz | gunzip | head -n 14000000 > subs_fr.txt

weight = clamp((log10(P) + 8) / 6.6, 0, 1.25), P = c(prev, word) / (c(prev) + DAMPING):
the same scale as the dictionary weights (zipf of the conditional probability).
The last HOLDOUT lines are not counted; they are written to tools/native_harness/sentences_<lang>.txt
for the accuracy benchmark.

Usage:  python tools/build_bigrams.py fr subs_fr.txt
"""
import math
import re
import sys
from pathlib import Path

import numpy as np

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app" / "src" / "main" / "assets"
HARNESS = ROOT / "tools" / "native_harness"

MIN_COUNT = 3
MAX_PAIRS = 400_000
DAMPING = 50.0
HOLDOUT = 200_000
CHUNK = 500_000

LETTERS = "a-zàâäéèêëîïôöùûüÿçœæñ"
TOKEN = re.compile(rf"[{LETTERS}]+(?:['\-][{LETTERS}]+)*|[.!?…]")
ELISION = re.compile(r"^(qu|[ldjnsmtc])'(.+)$")
# Typed, never swiped (one letter): not in the dictionary, but a strong context for the next word
# ("il a mangé", "à manger", "I think"). Kept as previous words only.
PREV_ONLY = {"fr": {"a", "à", "y"}, "en": {"i", "a"}}


def main(lang, corpus):
    lex_words = {}
    for line in (ASSETS / f"lexicon_{lang}.tsv").read_text(encoding="utf-8").splitlines():
        w = line.split("\t", 1)[0]
        lex_words.setdefault(w.lower(), w)

    prev_only = {w for w in PREV_ONLY.get(lang, ()) if w not in lex_words}
    vocab = {"<s>": 0}
    display = ["<s>"]

    def word_id(tok):
        i = vocab.get(tok)
        if i is not None:
            return i
        ok = tok in lex_words or tok in PREV_ONLY.get(lang, ())
        if not ok and lang == "fr":
            m = ELISION.match(tok)
            ok = bool(m) and m.group(2) in lex_words
        if not ok:
            vocab[tok] = -1
            return -1
        vocab[tok] = len(display)
        display.append(lex_words.get(tok, tok))
        return vocab[tok]

    lines = Path(corpus).read_text(encoding="utf-8", errors="ignore").replace("’", "'").splitlines()
    train, held = lines[:-HOLDOUT], lines[-HOLDOUT:]
    del lines

    codes_parts, counts_parts = [], []
    prev_totals = {}
    big = np.int64(1 << 24)
    for start in range(0, len(train), CHUNK):
        pairs = []
        for line in train[start:start + CHUNK]:
            prev = 0
            for tok in TOKEN.findall(line.lower()):
                if tok in ".!?…":
                    prev = 0
                    continue
                cur = word_id(tok)
                if prev >= 0:
                    prev_totals[prev] = prev_totals.get(prev, 0) + 1
                    if cur >= 0 and display[cur] not in prev_only:
                        pairs.append(prev * (1 << 24) + cur)
                prev = cur
        arr = np.array(pairs, dtype=np.int64)
        u, c = np.unique(arr, return_counts=True)
        codes_parts.append(u)
        counts_parts.append(c)
        print(f"{lang}: {start + CHUNK} lines, vocab {len(display)}", flush=True)

    codes = np.concatenate(codes_parts)
    counts = np.concatenate(counts_parts)
    order = np.argsort(codes, kind="stable")
    codes, counts = codes[order], counts[order]
    uniq, idx = np.unique(codes, return_index=True)
    sums = np.add.reduceat(counts, idx)
    keep = sums >= MIN_COUNT
    uniq, sums = uniq[keep], sums[keep]
    if len(uniq) > MAX_PAIRS:
        top = np.argsort(-sums, kind="stable")[:MAX_PAIRS]
        uniq, sums = uniq[top], sums[top]

    rows = []
    for code, cnt in zip(uniq.tolist(), sums.tolist()):
        p, w = divmod(code, 1 << 24)
        prob = cnt / (prev_totals.get(p, 0) + DAMPING)
        weight = max(0.0, min(1.25, (math.log10(prob) + 8.0) / 6.6))
        rows.append((display[p], display[w], weight))
    rows.sort(key=lambda r: (r[0], -r[2]))
    out = ASSETS / f"bigrams_{lang}.tsv"
    with out.open("w", encoding="utf-8", newline="\n") as f:
        for p, w, wt in rows:
            f.write(f"{p}\t{w}\t{wt:.3f}\n")

    # Held-out sentences for the benchmark: only lines whose words are all known.
    sentences = []
    for line in held:
        toks = [t for t in TOKEN.findall(line.lower()) if t not in ".!?…"]
        if 3 <= len(toks) <= 12 and all(word_id(t) >= 0 and t not in prev_only for t in toks):
            sentences.append(" ".join(display[vocab[t]] for t in toks))
        if len(sentences) >= 1500:
            break
    (HARNESS / f"sentences_{lang}.txt").write_text("\n".join(sentences) + "\n", encoding="utf-8")
    print(f"{lang}: {len(rows)} pairs -> {out.name}, {len(sentences)} held-out sentences")


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2])
