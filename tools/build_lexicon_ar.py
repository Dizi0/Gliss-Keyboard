#!/usr/bin/env python3
"""
Builds app/src/main/assets/lexicon_ar.tsv (word<TAB>weight, sorted by weight desc) for Arabic,
Saudi / Gulf usage first.

Source: wordfreq "large" Arabic list (pip install wordfreq), which mixes Modern Standard Arabic
with a lot of informal Gulf writing (social media), so dialect words are already there
(وش، ابغى، الحين، عشان، مدري...).

Rules
  * Only words made of Arabic letters (no digits, Latin, tatweel). wordfreq has no harakat; the
    keyboard lets the user add them, and the decoder ignores them when matching.
  * Attached clitics (و، ف، ب، ل، ال...) are part of the written word in Arabic and stay as
    wordfreq counts them: والله، بالبيت، وش.
  * Both hamza spellings are kept (أبي / ابي): casual Saudi writing often drops the hamza, and
    the two share the same gesture, so frequency decides which one comes first.
  * weight = clamp((zipf - 1) / 6.6, 0, 1), like French and English.
  * SAUDI words below get at least SAUDI_MIN_WEIGHT, so everyday dialect wins over rare MSA forms.

Usage:  python tools/build_lexicon_ar.py   (from the repository root)
"""
import re
from pathlib import Path

import wordfreq

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "app" / "src" / "main" / "assets" / "lexicon_ar.tsv"

MAX_WORDS = 150000
MIN_ZIPF = 2.0
SAUDI_MIN_WEIGHT = 0.42
ARABIC_WORD = re.compile("^[ء-غف-ي]+$")

# Everyday Saudi (Najdi, Hijazi) and wider Gulf words, written the way people type them.
SAUDI = """
وش ايش ليش وشو وشلون شلون شلونك وشلونك كيفك كيف حالك هلا ياهلا هلاوالله مرحبا اهلين
ابغى ابغي أبغى ابغاك تبغى تبغين يبغى نبغى ابي أبي تبي تبين يبي نبي تبون يبون ودي ودك
الحين الحينه دحين ذحين توه توني توك بعدين امس بكره بكرة اليوم الصبح العصر المغرب الليله
عشان علشان لان مدري ادري تدري يدري ماادري زين مره مرة حيل واجد كثير شوي شوية شويه كذا كذي
ماني مانيب مافي مب ماهو ماهي ترى تراك تراني عاد بس خلاص طيب اوكي ايوه إيوه ايه اي لا
تكفى تكفون أبشر ابشر ابشري يعطيك العافيه العافية الله يعافيك مشكور مشكوره تسلم تسلمين
يسلمو حياك حياكم الله يحييك ياخي يااخي يارجال يابنت والله والله العظيم ورب ان شاء انشاءالله
اخوي اختي يبه يمه يبا يما ابوي امي عيالي عيال بزر بزران حريم رجال ربعي ربع خويي خوي
سالفه سالفة سوالف طفش طفشان طفشت زهق زهقت مصخره ضحك فله وناسه وناسة كشته كشتة استراحه
استراحة دوام الدوام مشوار سواق جوال الجوال سياره السياره قهوه قهوة شاهي تمر هيل عزيمه
وين وينك وينه منو مين متى ليه حق حقي حقك حقه حقها حقنا حقهم اللي الي هذا هذي هذولا ذا ذي
يالله يلا يله ياليت ليت يمكن اكيد أكيد ابد أبد ابدا أبدا صدق صج صح غلط عادي حلو حلوه
كويس زينه شين خايس فاضي مشغول تعبان جوعان نعسان مستعجل اشوف تشوف يشوف شفت شفتك سويت
تسوي يسوي سوا قلت تقول يقول قال قالت جيت جا جات يجي تجي نجي رحت راح تروح يروح نروح
""".split()


def zipf(w):
    return wordfreq.zipf_frequency(w, "ar", wordlist="large")


def weight(z):
    return max(0.0, min(1.0, (z - 1.0) / 6.6))


def main():
    words = {}
    for w in wordfreq.top_n_list("ar", MAX_WORDS * 3, wordlist="large"):
        if not ARABIC_WORD.match(w):
            continue
        z = zipf(w)
        if z < MIN_ZIPF:
            break
        words[w] = weight(z)
        if len(words) >= MAX_WORDS:
            break
    boosted = 0
    for w in SAUDI:
        if not ARABIC_WORD.match(w):
            continue
        if words.get(w, 0.0) < SAUDI_MIN_WEIGHT:
            words[w] = max(words.get(w, 0.0), SAUDI_MIN_WEIGHT)
            boosted += 1
    rows = sorted(words.items(), key=lambda kv: (-kv[1], kv[0]))
    with open(OUT, "w", encoding="utf-8", newline="\n") as f:
        for w, wt in rows:
            f.write(f"{w}\t{wt:.4f}\n")
    print(f"{OUT.name}: {len(rows)} words ({boosted} Saudi words raised)")


if __name__ == "__main__":
    main()
