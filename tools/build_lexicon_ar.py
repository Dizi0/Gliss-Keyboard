#!/usr/bin/env python3
"""
Builds the Arabic dictionary and its regional word lists in app/src/main/assets/:
  * lexicon_ar.tsv  word<TAB>weight[<TAB>joins], sorted by weight desc: the same for every region;
  * words_ar_{gulf,eg,lev,mgh}.tsv  everyday words of one region, loaded before the dictionary so
    that their higher weight counts (Gulf, Egypt, Levant, Maghreb).

Source: wordfreq "large" Arabic list (pip install wordfreq), which mixes Modern Standard Arabic
with a lot of informal writing (social media), so most dialect words are already there.

Rules
  * Only words made of Arabic letters (no digits, Latin, tatweel). wordfreq has no harakat; the
    keyboard lets the user add them, and the decoder ignores them when matching.
  * Both hamza spellings are kept (أبي / ابي): casual writing often drops the hamza, and the two
    share the same gesture, so frequency decides which one comes first.
  * weight = clamp((zipf - 1) / 6.6, 0, 1), like French and English.
  * Regional words get REGION_BONUS, and at least REGION_MIN_WEIGHT, so everyday dialect wins over rare MSA forms.
  * joins: what may be written stuck in front of the word, as letters read by the native decoder
    (kAnd, kArticle... in dtw_decoder.cpp). The frequent joined forms are words of the list like any
    other; the decoder makes the rest (وسيارتي، وبالكتاب، سيكتبون). A word takes
      a  the article (ال وال بال لل...)  if wordfreq knows ال + word nearly as well as the word
      b  ب ل without the article         if it takes the article, or ب / ل + word is well known
      f  س (future)                      if it looks like a present-tense verb whose future exists
      w  و ف ("and")                     unless it already starts with one of these joins

Usage:  python tools/build_lexicon_ar.py   (from the repository root)
"""
import re
from pathlib import Path

import wordfreq

ROOT = Path(__file__).resolve().parent.parent
ASSETS = ROOT / "app" / "src" / "main" / "assets"

MAX_WORDS = 150000
MIN_ZIPF = 2.0
REGION_MIN_WEIGHT = 0.42
REGION_BONUS = 0.08       # about 3 times more frequent there than in Arabic as a whole
REGION_MAX_WEIGHT = 0.75  # nothing to add to the most common words
JOIN_MIN_ZIPF = 2.8     # rarer words: their joined forms would be noise
FUTURE_MIN_ZIPF = 2.4
ARABIC_WORD = re.compile("^[ء-غف-ي]+$")

# Everyday words, written the way people type them.
REGIONS = {
    # Saudi (Najdi, Hijazi) and wider Gulf
    "gulf": """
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
""",
    "eg": """
ايه إيه ليه فين منين امتى إمتى ازاي إزاي ازيك إزيك ازيكم عامل عاملة عاملين ايوه أيوه ايوة لأ مش مفيش مافيش معلش
عايز عايزة عايزين عاوز عاوزة عاوزين دلوقتي دلوقت لسه بكره بكرة امبارح إمبارح النهارده النهاردة الصبح بالليل
ده دي دول كده كدا كمان برضه برضو بقى بقا بس عشان علشان اللي حاجة حاجه حاجات اوي أوي قوي خالص شوية شويه
بتاع بتاعة بتاعت بتاعي بتاعك بتوع معايا معاك معاكي معاه معاها معانا عندي عندك
انت إنت انتي إنتي انتو احنا إحنا هو هي هما انا أنا مين حد
هروح هنروح هتروح هيروح هعمل هنعمل هتعمل هيعمل هكلمك هبقى هيبقى هجيب هشوف هنشوف هاجي هيجي
بحبك بحب بحبها بتحب بيحب بعمل بتعمل بيعمل بقول بتقول بيقول بشوف بتشوف بروح بتروح بيروح عارف عارفة مش عارفين فاكر فاهم
قولي قوللي قولت قلتلك كلمني شفت شوفت شوف بص بصي يلا يالا تعالى خلي خليك سيبك سيب
حلو حلوة جميل جامد تمام ماشي طب طيب خلاص يعني أصل اصلا أصلا والله ياريت يا ريت حبيبي حبيبتي يابني يا عم ياعم باشا
النبي ربنا يخليك يخليكي تسلم الف مبروك متشكر شكرا عربية العربية شغل الشغل فلوس الفلوس موبايل الموبايل اوضة شقة
زي زيك زيه زيها كويس كويسة وحش وحشة وحشتني وحشني زعلان زعلانة فرحان تعبان جعان
""",
    "lev": """
شو ليش وين وينك وينكن كيف كيفك كيفكم كيفكن مين ايمتى إيمت امتى قديش قديه لشو هيك هاد هاي هاض هدول هداك هديك
هلق هلأ هلا لسا لسه بكرا بكرة مبارح امبارح اليوم الصبح الليلة بعدين كمان برضو برضه منيح منيحة مناح كتير كتيير شوي شوية
بدي بدك بدو بدها بدنا بدكم بدكن بدهم بدهن ما بدي مش مو ماشي ولا اشي إشي شي شغلة شغلات اللي يلي
عم عمال عنجد عنجدك جد يعني اصلا أصلا طيب طب خلص خلاص تمام اوكي اي إي ايوا ايوه لأ لا هيني هيو هيها ليك ليكي
انا أنا انت إنت انتي إنتي انتو إنتو نحنا احنا إحنا هو هي هني هنن هم معي معك معو معها معنا معكم عندي عندك عنا عندو عندها
بحبك بحب بتحب بيحب بعرف بتعرف بيعرف ما بعرف بحكي بتحكي بيحكي احكي حكي حكيت بروح بتروح منروح نروح رايح رايحة جاي جاية اجيت
شفت شفتك شوف بشوف بتشوف عملت بعمل بتعمل اعمل قلتلك قلت بقول بتقول بيقول قول فيك فيكي فيني فينا بقدر بتقدر
خليك خلينا خلي يلا تعال تعي حط جيب ناطر ناطرة مستني قاعد قاعدة
حلو حلوة حبيبي حبيبتي حياتي يسلمو يسلموا تسلم تسلمي يعطيك العافية الله يعافيك ان شاء الله انشالله سلامتك عفوا تكرم ولو
زعلان زعلانة تعبان تعبانة جوعان مبسوط مبسوطة مشتاق اشتقتلك اشتقت زلمة شب صبية ولاد مصاري سيارة تلفون شغل
""",
    "mgh": """
شنو اشنو أشنو شكون فين وين منين كيفاش كيف علاش وعلاش لاش وقتاش فوقاش امتى شحال بشحال قداش واش اش آش وشنو شنوة شنية علاه كيما
دابا دروك ضرك ذرك توا تو غدا غدوة غدوا البارح ليوم اليوم الصباح العشية بكري مبعد من بعد ديما عمري باقي مازال مزال
بزاف برشا شوية شويا بالزاف كامل كاملين خلاص صافي باهي مزيان مزيانة مليح مليحة زوين زوينة ملاح واعر واعرة هايل
انا أنا نتا نتي انتا انتي نتوما انتوما حنا احنا هو هي هوما راني راك راكي راه راها رانا راكم راهم
ديال ديالي ديالك ديالو ديالها ديالنا ديالكم ديالهم متاع متاعي متاعك متاعو تاع تاعي تاعك تاعو نتاع هاد هادا هادي هاذا هاذي هادو هاك هاذاك داك ديك
غادي غادية غادين نمشي تمشي يمشي مشيت مشا ماشي راح رايح جاي جاية جيت نجي تجي يجي
بغيت بغيتي بغا نبغي تبغي يبغي حاب حابة نحب تحب يحب نحبك كنبغيك توحشتك توحشت عجبني عجبتني
عندي عندك عندو عندها عندنا معايا معاك معاه كاين كاينة ماكاينش مكاينش كان كنت
ندير تدير يدير دير درت دار نقول تقول يقول قلت قلتلك قالي قالك قوليا نهضر تهضر نهدر هضرة نعرف تعرف يعرف عرفت ماعرفتش معرفتش منعرفش مانعرفش
نشوف تشوف يشوف شفت شفتك شوف نخدم خدمة الخدمة خدام خدامة نقدر تقدر يقدر نعاود عاود خليني خلي عطيني جيب
لاباس لباس بخير حمدولله الحمدلله الحمد لله بارك الله فيك يعطيك الصحة صحة صحيت صحا سلام سلاملكم مرحبا بسلامة بالسلامة تهلا تهلاو انشاء إنشاء ان شاء الله نشالله
خويا خوي ختي صاحبي صاحبتي حبيبي حبيبتي لالة سيدي يما ماما بابا الدراري دراري وليدات ولاد بنتي وليدي عيلة العايلة
الدار دار الطوموبيل طوموبيل كروسة لوطو تيليفون تلفون فلوس الفلوس دراهم حانوت الحانوت قهوة اتاي أتاي كسكسو خبز الما ماكلة
واخا وخا ايه اه إيه لا لالا والو حتى حاجة حاجات شي شيحاجة يالاه يلاه يالله هيا زعما ياك بصح والله
""",
}


def load_zipf():
    out = {}
    for w in wordfreq.top_n_list("ar", 10**7, wordlist="large"):
        if ARABIC_WORD.match(w):
            out[w] = wordfreq.zipf_frequency(w, "ar", wordlist="large")
    return out


def weight(z):
    return max(0.0, min(1.0, (z - 1.0) / 6.6))


def takes_article(w, z):
    return len(w) >= 3 and not w.startswith("ال") and z[w] >= JOIN_MIN_ZIPF and z.get("ال" + w, 0.0) >= z[w] - 1.5


def takes_future(w, z):
    return (len(w) >= 4 and w[0] in "يتنأ" and z[w] >= FUTURE_MIN_ZIPF
            and any(z.get(p + w[1:], 0.0) >= 1.5 for p in ("سي", "ست", "سن"))
            and z.get("ال" + w, 0.0) < z[w] - 1.5)


def joins(w, z):
    """Letters of "abfw", see the header."""
    if z[w] < FUTURE_MIN_ZIPF or len(w) < 3:
        return ""
    out = ""
    article = takes_article(w, z)
    if article:
        out += "a"
    # "بالكتاب", "لكتابي": ب / ل is already there.
    has_prep = w[0] in "بلوف" and z.get(w[1:], 0.0) >= z[w] - 0.5
    if len(w) >= 3 and z[w] >= JOIN_MIN_ZIPF and not has_prep and (
            article or max(z.get("ب" + w, 0.0), z.get("ل" + w, 0.0)) >= max(2.0, z[w] - 1.6)):
        out += "b"
    if takes_future(w, z):
        out += "f"
    # Already "and" / "the" / "with the" + a word: those joins are made from that word.
    joined = w[0] in "وف" and z.get(w[1:], 0.0) >= z[w]
    joined = joined or any(w.startswith(p) and w[len(p):] in z and takes_article(w[len(p):], z)
                           for p in ("ال", "بال", "لل", "كال"))
    if z[w] >= JOIN_MIN_ZIPF and not joined:
        out += "w"
    return out


def write(path, rows):
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        for w, wt, j in rows:
            f.write(f"{w}\t{wt:.4f}\t{j}\n" if j else f"{w}\t{wt:.4f}\n")


def main():
    z = load_zipf()
    region_words = {r: [w for w in dict.fromkeys(text.split()) if ARABIC_WORD.match(w)]
                    for r, text in REGIONS.items()}
    # Dialect words wordfreq does not know: rare everywhere, common in their region.
    for words in region_words.values():
        for w in words:
            z.setdefault(w, MIN_ZIPF)
    kept = sorted((w for w in z if z[w] >= MIN_ZIPF), key=lambda w: (-z[w], w))[:MAX_WORDS]
    rows = [(w, weight(z[w]), joins(w, z)) for w in kept]
    write(ASSETS / "lexicon_ar.tsv", rows)
    count = {c: sum(c in j for _, _, j in rows) for c in "abfw"}
    print(f"lexicon_ar.tsv: {len(rows)} words, joins {count}")
    for r, words in region_words.items():
        boosted = [(w, max(REGION_MIN_WEIGHT, min(REGION_MAX_WEIGHT, weight(z[w]) + REGION_BONUS)), joins(w, z))
                   for w in words if weight(z[w]) < REGION_MAX_WEIGHT]
        write(ASSETS / f"words_ar_{r}.tsv", boosted)
        print(f"words_ar_{r}.tsv: {len(boosted)} of {len(words)} words raised")


if __name__ == "__main__":
    main()
