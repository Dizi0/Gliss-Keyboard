#!/usr/bin/env python3
"""
Builds app/src/main/assets/tashkeel_ar.tsv for the Arabic (Tashkeel) keyboard:
  - Standalone vocalized forms for the top 45,000 words in lexicon_ar.tsv
  - Contextual overrides (#ctx\nprev<TAB>word<TAB>vocalized) from top bigrams_ar.tsv
"""
import re
from pathlib import Path
import mishkal.tashkeel

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app" / "src" / "main" / "assets"
HARAKAT_RE = re.compile(r"[\u064B-\u065F\u0670]")

MAX_WORDS = 45_000
MAX_BIGRAMS = 12_000


def strip_harakat(s: str) -> str:
    return HARAKAT_RE.sub("", s)


def main():
    vocalizer = mishkal.tashkeel.TashkeelClass()
    words = []
    with (ASSETS / "lexicon_ar.tsv").open(encoding="utf-8") as f:
        for line in f:
            w = line.split("\t", 1)[0].strip()
            if w:
                words.append(w)
            if len(words) >= MAX_WORDS:
                break

    word_map = {}
    # Batch vocalize in chunks for speed (joining with " ، " keeps words isolated)
    BATCH = 40
    for i in range(0, len(words), BATCH):
        chunk = words[i : i + BATCH]
        res = vocalizer.tashkeel(" ، ".join(chunk))
        parts = [p.strip() for p in res.split("،")]
        if len(parts) == len(chunk):
            for bare, voc in zip(chunk, parts):
                if voc and strip_harakat(voc) == bare and voc != bare:
                    word_map[bare] = voc
        else:
            for bare in chunk:
                voc = vocalizer.tashkeel(bare).strip()
                if voc and strip_harakat(voc) == bare and voc != bare:
                    word_map[bare] = voc

    # Contextual bigrams: where prev + word changes the vocalization of word
    ctx_map = {}
    bigrams = []
    with (ASSETS / "bigrams_ar.tsv").open(encoding="utf-8") as f:
        for line in f:
            cols = line.rstrip("\n").split("\t")
            if len(cols) >= 3 and cols[0] != "<s>":
                bigrams.append((float(cols[2]), cols[0], cols[1]))
    bigrams.sort(reverse=True)
    for _, prev_w, cur_w in bigrams[:MAX_BIGRAMS]:
        res = vocalizer.tashkeel(prev_w + " " + cur_w).strip().split()
        if len(res) == 2:
            voc = res[1]
            if strip_harakat(voc) == cur_w and voc != word_map.get(cur_w, cur_w):
                ctx_map[(prev_w, cur_w)] = voc

    out_path = ASSETS / "tashkeel_ar.tsv"
    with out_path.open("w", encoding="utf-8", newline="\n") as f:
        for bare, voc in word_map.items():
            f.write(f"{bare}\t{voc}\n")
        f.write("#ctx\n")
        for (p, w), voc in ctx_map.items():
            f.write(f"{p}\t{w}\t{voc}\n")

    print(f"Wrote {out_path.name}: {len(word_map)} words, {len(ctx_map)} context overrides")


if __name__ == "__main__":
    main()
