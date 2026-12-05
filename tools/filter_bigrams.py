"""Cleans assets/bigrams_{lang}.tsv after build_bigrams.py / build_lexicons.py.

- drops pairs whose words are no longer in the dictionary (the decoder could not use them),
  except one-letter previous words, which are typed ("a", "à", "y", "i");
- in French, with --lexique, drops pairs whose next word is unknown to Lexique 3.83: in subtitles
  these are mostly character names ("<s> teddy", "<s> frank", "<s> buffy") that the context then
  pushed in front of real words ("teddy" for a gesture of "test" at the start of a sentence).
  The names stay in the dictionary; only the context stops favouring them.

    python tools/filter_bigrams.py fr --lexique Lexique383.tsv
"""
import argparse
from pathlib import Path

ASSETS = Path(__file__).resolve().parent.parent / "app" / "src" / "main" / "assets"


def load_lexique(path):
    words = set()
    with open(path, encoding="utf-8") as f:
        header = f.readline().rstrip("\n").split("\t")
        i = header.index("ortho")
        for line in f:
            words.add(line.split("\t")[i].lower())
    return words


def known_to(lex):
    def known(word):
        w = word.lower()
        if "'" in w:  # l'ami, qu'avez-vous: the part after the elision
            w = w.split("'", 1)[1]
        return w in lex or ("-" in w and all(p in lex for p in w.split("-") if p))
    return known


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("lang", choices=["fr", "en"])
    ap.add_argument("--lexique", help="Lexique383.tsv (French only)")
    args = ap.parse_args()

    lexicon = {l.split("\t", 1)[0].lower()
               for l in (ASSETS / f"lexicon_{args.lang}.tsv").read_text(encoding="utf-8").splitlines() if l}
    in_dict = lambda w: w == "<s>" or w.lower() in lexicon or ("'" in w and w.split("'", 1)[1].lower() in lexicon)
    known = known_to(load_lexique(args.lexique)) if args.lexique and args.lang == "fr" else (lambda w: True)

    path = ASSETS / f"bigrams_{args.lang}.tsv"
    rows = [r for r in path.read_text(encoding="utf-8").splitlines() if r]
    kept, names = [], 0
    for r in rows:
        prev, word = r.split("\t")[:2]
        if not ((in_dict(prev) or len(prev) == 1) and in_dict(word)):
            continue
        if not known(word):
            names += 1
            continue
        kept.append(r)
    path.write_text("\n".join(kept) + "\n", encoding="utf-8", newline="\n")
    print(f"{args.lang}: {len(rows)} -> {len(kept)} pairs ({names} towards words unknown to Lexique)")


if __name__ == "__main__":
    main()
