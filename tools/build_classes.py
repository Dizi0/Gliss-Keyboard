"""Builds app/src/main/assets/classes_fr.tsv: grammar for the context, beyond the word pairs.

Swiping "conjugue" and "conjugué" draws the same line; only the sentence tells them apart. The
word-pair table (bigrams_fr.tsv) knows "j'ai mangé" but not every pair ("les mots conjugués").
This file teaches the decoder which *kinds* of words follow a word:

  w<TAB>word<TAB>c:share,c:share...   grammatical classes of a dictionary word (shares sum to ~1)
  p<TAB>prev<TAB>v0,v1,...,v14        after `prev`: log10(P(class | prev) / P(class)) x10, per class
  c<TAB>k<TAB>v0,v1,...,v14           same, after any word of class k (for words without a p line)

Classes (Lexique 3.83 categories, with person and number, which agreement needs):
  0-5 finite verb 1s 2s 3s 1p 2p 3p, 6 infinitive, 7-8 past participle sing./plur.,
  9 present participle, 10-11 noun sing./plur., 12-13 adjective sing./plur., 14 other.

P(class | prev) comes from the pairs of bigrams_fr.tsv (their next words' classes); the decoder
adds tuning.grammar x log10(sum over the candidate's classes of share x 10^v) to its weight when
the exact pair is unknown.

    python tools/build_classes.py --lexique Lexique383.tsv
"""
import argparse
import math
from collections import defaultdict
from pathlib import Path

ASSETS = Path(__file__).resolve().parent.parent / "app" / "src" / "main" / "assets"
N = 15
PERSON = {"1s": 0, "2s": 1, "3s": 2, "1p": 3, "2p": 4, "3p": 5}
MIN_SHARE = 0.03
CLAMP = (-1.5, 1.0)


def classes_of_line(cgram, nombre, infover):
    """[(class, fraction)] for one Lexique line."""
    plural = nombre == "p"
    if cgram in ("VER", "AUX"):
        out = []
        tokens = [t for t in infover.split(";") if t]
        for t in tokens:
            parts = t.split(":")
            if parts[0] in ("ind", "sub", "cnd", "imp") and len(parts) == 3 and parts[2] in PERSON:
                out.append(PERSON[parts[2]])
            elif parts[0] == "inf":
                out.append(6)
            elif parts[0] == "par" and len(parts) > 1 and parts[1] == "pas":
                out.append(8 if plural else 7)
            elif parts[0] == "par":
                out.append(9)
        if not out:
            return [(14, 1.0)]
        return [(c, 1.0 / len(out)) for c in out]
    if cgram == "NOM":
        return [(11 if plural else 10, 1.0)]
    if cgram.startswith("ADJ"):
        return [(13 if plural else 12, 1.0)]
    return [(14, 1.0)]


def load_shares(lexique_path, words):
    acc = defaultdict(lambda: [0.0] * N)
    with open(lexique_path, encoding="utf-8") as f:
        h = f.readline().rstrip("\n").split("\t")
        io, ic, ig, inb = h.index("ortho"), h.index("cgram"), h.index("genre"), h.index("nombre")
        iff, ifl, iinf = h.index("freqfilms2"), h.index("freqlivres"), h.index("infover")
        for line in f:
            c = line.rstrip("\n").split("\t")
            w = c[io].lower()
            if w not in words:
                continue
            freq = max(float(c[iff] or 0), float(c[ifl] or 0)) + 0.01
            for k, frac in classes_of_line(c[ic], c[inb], c[iinf]):
                acc[w][k] += freq * frac
    shares = {}
    for w, v in acc.items():
        t = sum(v)
        s = [x / t for x in v]
        kept = {k: x for k, x in enumerate(s) if x >= MIN_SHARE}
        t2 = sum(kept.values())
        shares[w] = {k: x / t2 for k, x in kept.items()}
    return shares


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--lexique", required=True)
    args = ap.parse_args()

    lexicon = {}
    for l in (ASSETS / "lexicon_fr.tsv").read_text(encoding="utf-8").splitlines():
        if l and not l.startswith("#"):
            p = l.split("\t")
            lexicon[p[0].lower()] = float(p[1])
    shares = load_shares(args.lexique, set(lexicon))

    # P(next | prev) from the pair weights (inverse of build_bigrams: w = (log10 P + 8) / 6.6).
    nexts = defaultdict(list)
    for l in (ASSETS / "bigrams_fr.tsv").read_text(encoding="utf-8").splitlines():
        p = l.split("\t")
        if len(p) >= 3:
            nexts[p[0].lower()].append((p[1].lower(), 10 ** (6.6 * float(p[2]) - 8)))

    def p_word(w):  # unigram probability from the dictionary weight (zipf = 6.6 w + 1)
        return 10 ** (6.6 * lexicon.get(w, 0.0) + 1 - 9)

    dists = {}
    for prev, lst in nexts.items():
        d = [0.0] * N
        mass = 0.0
        known = 0
        for w, pr in lst:
            sh = shares.get(w)
            if not sh:
                continue
            known += 1
            mass += pr
            for k, x in sh.items():
                d[k] += pr * x
        if known >= 5 and mass > 0:
            dists[prev] = [x / mass for x in d]

    # Prior P(class): average of the per-word distributions, weighted by how often the word occurs
    # (same truncation as the per-word ones, so the ratios are not biased by it).
    prior = [0.0] * N
    tot = 0.0
    for prev, d in dists.items():
        pw = p_word(prev) if prev != "<s>" else 0.05
        tot += pw
        for k in range(N):
            prior[k] += pw * d[k]
    prior = [x / tot for x in prior]

    def ratios(d):
        out = []
        for k in range(N):
            if prior[k] <= 0:
                out.append(0)
                continue
            r = math.log10((d[k] + 1e-4) / (prior[k] + 1e-4))
            out.append(round(max(CLAMP[0], min(CLAMP[1], r)) * 10))
        return out

    # Back-off by the class of the previous word.
    by_class = [[0.0] * N for _ in range(N)]
    cw = [0.0] * N
    for prev, d in dists.items():
        sh = shares.get(prev)
        if not sh:
            continue
        pw = p_word(prev)
        for k, x in sh.items():
            cw[k] += pw * x
            for j in range(N):
                by_class[k][j] += pw * x * d[j]

    lines = ["#classes v1"]
    for w in sorted(shares):
        sh = shares[w]
        if len(sh) == 1 and 14 in sh:
            continue  # "other" only: the default
        lines.append("w\t%s\t%s" % (w, ",".join("%d:%.2f" % (k, x) for k, x in sorted(sh.items()))))
    for prev in sorted(dists):
        lines.append("p\t%s\t%s" % (prev, ",".join(str(v) for v in ratios(dists[prev]))))
    for k in range(N):
        if cw[k] > 0:
            lines.append("c\t%d\t%s" % (k, ",".join(str(v) for v in ratios([x / cw[k] for x in by_class[k]]))))
    (ASSETS / "classes_fr.tsv").write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")
    print(f"classes_fr.tsv: {sum(1 for l in lines if l.startswith('w'))} words, "
          f"{len(dists)} previous words, prior={[round(x, 3) for x in prior]}")
    for probe in ("je", "j'ai", "a", "les", "mots", "mot", "il", "nous", "<s>", "de", "pour"):
        if probe in dists:
            print(" ", probe, ratios(dists[probe]))


if __name__ == "__main__":
    main()
