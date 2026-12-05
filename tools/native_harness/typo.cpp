// Typo benchmark for tapped words: for each word of the input text, makes realistic slips
// (neighbouring key, missed / extra / doubled letter, two letters swapped) and checks that
// predictPrefix() offers the intended word in the suggestion bar (top-1 / top-3), plus that a
// correctly typed word stays first. Also reports the time per call.
// usage: typo <lexicon files comma-separated> <azerty|qwerty> <langs> [variants per word] < text
//   T_TYPO=1000 ./typo ...   -> typo correction effectively off (baseline)
#include "dtw_decoder.h"
#include "harness_common.h"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <iostream>
#include <map>
#include <random>
#include <set>
#include <string>
#include <vector>
using namespace gliss_native;

struct P { float x, y; };
static std::map<char, P> keys;
// Trace-key char -> the letter typed by that key (identity for a-z; UTF-8 for Arabic).
static std::string spell(const std::string& tk) {
    static const char* ar[] = {"ا","ب","ت","ث","ج","ح","خ","د","ذ","ر","ز","س","ش","ص","ض","ط","ظ","ع","غ","ف",
                               "ق","ك","ل","م","ن","ه","و","ي","ة","ى","ء","ؤ"};
    std::string out;
    for (char c : tk) {
        int k = DtwDecoder::keyOf(c);
        if (k >= 26 && k < 58) out += ar[k - 26]; else out.push_back(c);
    }
    return out;
}
static const float KW = 108;

static void addRow(const char* s, float sx, float ex, float cy) {
    int n = (int)strlen(s);
    float w = (ex - sx) / n;
    for (int i = 0; i < n; i++) keys[s[i]] = {sx + (i + 0.5f) * w, cy};
}

static std::vector<char> neighbours(char c) {
    std::vector<char> out;
    auto it = keys.find(c);
    if (it == keys.end()) return out;
    for (auto& k : keys) {
        if (k.first == c) continue;
        float d = std::hypot(k.second.x - it->second.x, k.second.y - it->second.y) / KW;
        if (d < 1.6f) out.push_back(k.first);
    }
    return out;
}

int main(int argc, char** argv) {
    const float W = 1080, C10 = W / 10;
    bool qwerty = argc > 2 && std::string(argv[2]) == "qwerty";
    if (!qwerty) {
        addRow("azertyuiop", 0, W, 80); addRow("qsdfghjklm", 0, W, 240);
        addRow("wxcvbn", C10 * 1.5f, C10 * 7.5f, 400);
    } else {
        addRow("qwertyuiop", 0, W, 80); addRow("asdfghjkl", W * 0.05f, W * 0.95f, 240);
        addRow("zxcvbnm", C10 * 1.5f, C10 * 8.5f, 400);
    }
    if (std::string(argv[2]) == "arabic") { keys.clear(); harness::addArabicLayout<decltype(keys), P>(keys, W); }
    float kx[DtwDecoder::kKeys] = {}, ky[DtwDecoder::kKeys] = {}; bool hk[DtwDecoder::kKeys] = {};
    harness::keyArrays(keys, kx, ky, hk);
    int variants = argc > 4 ? atoi(argv[4]) : 3;
    DtwDecoder dec;
    harness::applyTuningEnv(dec);
    if (const char* v = getenv("T_TYPO")) dec.tuning.typo = (float)atof(v);
    if (const char* v = getenv("T_TYPOK")) dec.tuning.typo_known = (float)atof(v);
    if (const char* v = getenv("T_AUTOM")) dec.tuning.auto_margin = (float)atof(v);
    harness::loadDictionaries(dec, argv[1], argc > 3 ? argv[3] : "fr");
    dec.updateLayout(kx, ky, hk, KW - 16, DtwDecoder::kKeys);

    // Words of the text, as the dictionary folds them (accents off), 4+ letters, known.
    std::vector<std::pair<std::string, std::string>> words;  // (display word, trace key)
    std::set<std::string> seen;
    std::string line;
    while (std::getline(std::cin, line)) {
        std::string cur;
        for (size_t i = 0; i <= line.size(); i++) {
            unsigned char c = i < line.size() ? (unsigned char)line[i] : ' ';
            if (c == ' ' || c == ',' || c == '.' || c == '?' || c == '!' || c == '\'' || c == '\r') {
                if (cur.size() >= 4 && dec.hasWord(cur) && seen.insert(harness::lower(cur)).second) {
                    std::string k = DtwDecoder::foldToAsciiTraceKey(harness::lower(cur));
                    if (k.size() >= 4) words.push_back({harness::lower(cur), k});
                }
                cur.clear();
            } else {
                cur += (char)c;
            }
        }
    }

    std::mt19937 rng(42);
    int n = 0, top1 = 0, top3 = 0, clean = 0, cleanTop1 = 0;
    double totalMs = 0, maxMs = 0;
    int calls = 0;
    const char* names[] = {"voisine", "oubliee", "en trop", "doublee", "inversees"};
    int byKind[5] = {}, byKindOk[5] = {};
    int autoOk = 0, autoWrong = 0, autoNone = 0;
    auto query = [&](const std::string& typed) {
        auto t0 = std::chrono::steady_clock::now();
        auto r = dec.predictPrefix(spell(typed), 3, "");
        double ms = std::chrono::duration<double, std::milli>(std::chrono::steady_clock::now() - t0).count();
        totalMs += ms; maxMs = std::max(maxMs, ms); calls++;
        return r;
    };
    auto rank = [](const std::vector<CandidateResult>& r, const std::string& w) {
        for (size_t i = 0; i < r.size(); i++) if (harness::lower(r[i].word) == w) return (int)i;
        return -1;
    };
    bool verbose = getenv("VERBOSE") != nullptr;
    for (auto& wk : words) {
        const std::string& word = wk.first;
        const std::string& key = wk.second;
        auto r = query(key);
        clean++;
        if (rank(r, word) == 0) cleanTop1++;
        else if (verbose) printf("CLEAN %s -> %s\n", word.c_str(), r.empty() ? "-" : r[0].word.c_str());
        for (int v = 0; v < variants; v++) {
            std::string t = key;
            int kind = (int)(rng() % 5);
            size_t pos = rng() % t.size();
            if (kind == 0) {
                auto nb = neighbours(t[pos]);
                if (nb.empty()) continue;
                t[pos] = nb[rng() % nb.size()];
            } else if (kind == 1) {
                t.erase(pos, 1);
            } else if (kind == 2) {
                auto nb = neighbours(t[pos]);
                if (nb.empty()) continue;
                t.insert(t.begin() + (long)pos, nb[rng() % nb.size()]);
            } else if (kind == 3) {
                t.insert(t.begin() + (long)pos, t[pos]);
            } else {
                if (pos + 1 >= t.size() || t[pos] == t[pos + 1]) continue;
                std::swap(t[pos], t[pos + 1]);
            }
            if (dec.hasWord(spell(t))) continue;  // the slip made another real word: not a typo case
            auto rr = query(t);
            int k = rank(rr, word);
            n++; byKind[kind]++;
            if (k == 0) top1++;
            if (k >= 0) { top3++; byKindOk[kind]++; }
            else if (verbose) printf("MISS %s (%s) -> %s | %s | %s\n", spell(t).c_str(), word.c_str(),
                rr.size() > 0 ? rr[0].word.c_str() : "-", rr.size() > 1 ? rr[1].word.c_str() : "-",
                rr.size() > 2 ? rr[2].word.c_str() : "-");
            std::string ac = dec.autoCorrect(spell(t), "");
            if (ac.empty()) autoNone++;
            else if (harness::lower(ac) == word) autoOk++;
            else { autoWrong++; if (getenv("VERBOSE_AUTO")) printf("AUTO %s (%s) -> %s\n", spell(t).c_str(), word.c_str(), ac.c_str()); }
        }
    }
    printf("fautes: %d  top1 %.1f%%  top3 %.1f%%\n", n, 100.0 * top1 / std::max(1, n), 100.0 * top3 / std::max(1, n));
    for (int k = 0; k < 5; k++)
        printf("  %-10s %4d  top3 %.1f%%\n", names[k], byKind[k], 100.0 * byKindOk[k] / std::max(1, byKind[k]));
    printf("correction auto: juste %.1f%%  fausse %.1f%%  rien %.1f%%\n", 100.0 * autoOk / std::max(1, n),
           100.0 * autoWrong / std::max(1, n), 100.0 * autoNone / std::max(1, n));
    // Unknown on purpose (slang, names): auto-correction should leave them alone.
    const char* keep[] = {"wesh", "kiffe", "jsp", "mdr", "ptdr", "tkt", "askip", "netflix", "insta", "wsh",
                          "frerot", "zinc", "bigard", "nolwenn", "kevin", "bruh", "chelou", "relou", "ouf", "zarbi"};
    int kept = 0, tested = 0;
    for (const char* w : keep) {
        if (dec.hasWord(w)) continue;
        tested++;
        std::string ac = dec.autoCorrect(w, "");
        if (ac.empty()) kept++;
        else printf("  inconnu %s -> %s\n", w, ac.c_str());
    }
    printf("mots inconnus laisses tels quels: %d/%d\n", kept, tested);
    printf("mots justes: %d  restent 1ers %.1f%%\n", clean, 100.0 * cleanTop1 / std::max(1, clean));
    printf("temps: moyen %.2f ms  max %.2f ms\n", totalMs / std::max(1, calls), maxMs);
    auto z = dec.predictPrefix("znsemble", 3, "");
    printf("znsemble ->");
    for (auto& c : z) printf(" %s(%.2f)", c.word.c_str(), c.score);
    printf("\n");
    return 0;
}
