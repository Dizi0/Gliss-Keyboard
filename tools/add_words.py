#!/usr/bin/env python3
"""
Adds the words of tools/extra_words/<lang>.txt to app/src/main/assets/lexicon_<lang>.tsv.

The dictionaries come from older counts: they miss recent words (ChatGPT, TikTok), everyday
English words written in French messages, and Arabic written in Latin letters. The existing lines
are kept as they are, only a weight that is too low is raised. Can be run again safely.

Usage: python tools/add_words.py [fr en]
"""
import os
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
ASSETS = os.path.join(HERE, "..", "app", "src", "main", "assets")

# Lowest weight given (weight = (zipf - 1) / 6.6 in the dictionary: .42 is about zipf 3.8).
FLOOR = {"+": 0.42, "": 0.32, "-": 0.22}


def read_extra(lang):
    words = {}
    with open(os.path.join(HERE, "extra_words", lang + ".txt"), encoding="utf-8") as f:
        for line in f:
            line = line.strip()
            if not line or line.startswith("#"):
                continue
            mark = ""
            if line[-2:] in (" +", " -"):
                mark, line = line[-1], line[:-2].strip()
            # One swipe, one word: letters, hyphens and apostrophes only.
            if len(line) < 2 or not all(c.isalpha() or c in "-'" for c in line):
                continue
            words[line] = max(words.get(line, 0), FLOOR[mark])
    return words


def main():
    for lang in sys.argv[1:] or ["fr", "en"]:
        path = os.path.join(ASSETS, "lexicon_%s.tsv" % lang)
        with open(path, encoding="utf-8", newline="") as f:
            rows = [l.split("\t") for l in f.read().replace("\r\n", "\n").split("\n") if l]
        index = {r[0]: r for r in rows}
        by_lower = {}
        for r in rows:
            by_lower.setdefault(r[0].lower(), r)
        added, raised = [], []
        for word, floor in read_extra(lang).items():
            # A word the dictionary already has, possibly with other capitals ("Iphone"), is not doubled.
            row = index.get(word) or by_lower.get(word.lower())
            if row is None:
                row = [word, "%.4f" % floor]
                # "l'appart", "d'Insta": the third column lists the elisions a word takes.
                if lang == "fr" and word[0].lower() in "aeiouéèêàâîôû":
                    row.append("ld")
                rows.append(row)
                index[word] = row
                by_lower[word.lower()] = row
                added.append(word)
                continue
            if row[0] != word and word != word.lower():
                row[0] = word  # the right capitals
            if float(row[1]) < floor:
                raised.append("%s %s" % (word, row[1]))
                row[1] = "%.4f" % floor
        rows.sort(key=lambda r: -float(r[1]))
        with open(path, "w", encoding="utf-8", newline="") as f:
            f.write("".join("\t".join(r) + "\n" for r in rows))
        print("%s: %d added, %d raised, %d words" % (lang, len(added), len(raised), len(rows)))
        if os.environ.get("VERBOSE"):
            print(" added:", ", ".join(added))
            print(" raised:", ", ".join(raised))


if __name__ == "__main__":
    main()
