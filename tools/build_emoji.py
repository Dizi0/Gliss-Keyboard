#!/usr/bin/env python3
"""
Builds app/src/main/assets/emoji.txt from Unicode's emoji-test.txt
(https://unicode.org/Public/emoji/15.1/emoji-test.txt).

Output: one line per category, "<tab icon>\t<label>\t<emoji> <emoji> ...", in Unicode order.
Only fully-qualified emoji, without skin-tone variants (the keyboard shows the default yellow ones).
Emoji the phone's font cannot draw are hidden at runtime (Paint.hasGlyph).

Usage:  python tools/build_emoji.py path/to/emoji-test.txt
"""
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "app" / "src" / "main" / "assets" / "emoji.txt"

GROUPS = [  # Unicode group -> (tab icon, French label)
    ("Smileys & Emotion", "😀", "Émotions"),
    ("People & Body", "👋", "Personnes"),
    ("Animals & Nature", "🐻", "Nature"),
    ("Food & Drink", "🍔", "Nourriture"),
    ("Travel & Places", "🚗", "Voyages"),
    ("Activities", "⚽", "Activités"),
    ("Objects", "💡", "Objets"),
    ("Symbols", "❤️", "Symboles"),
    ("Flags", "🏳️", "Drapeaux"),
]
SKIN_TONES = {chr(c) for c in range(0x1F3FB, 0x1F400)}


def main(src):
    by_group = {g: [] for g, _, _ in GROUPS}
    group = None
    for line in Path(src).read_text(encoding="utf-8").splitlines():
        if line.startswith("# group:"):
            group = line.split(":", 1)[1].strip()
            continue
        if not line or line.startswith("#") or group not in by_group:
            continue
        codes, rest = line.split(";", 1)
        if "fully-qualified" not in rest:
            continue
        emoji = "".join(chr(int(c, 16)) for c in codes.split())
        if SKIN_TONES & set(emoji):
            continue
        by_group[group].append(emoji)
    with OUT.open("w", encoding="utf-8", newline="\n") as f:
        for g, icon, label in GROUPS:
            f.write(f"{icon}\t{label}\t{' '.join(by_group[g])}\n")
    print({label: len(by_group[g]) for g, _, label in GROUPS})


if __name__ == "__main__":
    main(sys.argv[1])
