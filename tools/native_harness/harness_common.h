// Shared by eval.cpp and replay.cpp: dictionary loading and tuning overrides.
#pragma once
#include "dtw_decoder.h"
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <sstream>
#include <string>
#include <vector>

namespace harness {

inline std::vector<std::string> split(const std::string& s, char sep) {
    std::vector<std::string> out;
    std::string cur;
    for (char c : s) {
        if (c == sep) { out.push_back(cur); cur.clear(); } else { cur.push_back(c); }
    }
    out.push_back(cur);
    return out;
}

inline std::string lower(std::string s) {
    for (auto& c : s) if (c >= 'A' && c <= 'Z') c = static_cast<char>(c - 'A' + 'a');
    return s;
}

// dicts: "lexicon.tsv[:bigrams.tsv[:classes.tsv]],..." with one language code per dictionary.
inline void loadDictionaries(gliss_native::DtwDecoder& dec, const std::string& dicts, const std::string& langs_csv) {
    auto files = split(dicts, ',');
    auto langs = split(langs_csv, ',');
    std::string data;
    for (size_t i = 0; i < files.size(); i++) {
        std::string lex = files[i], big, cls;
        size_t colon = lex.find(':');
        if (colon != std::string::npos) { big = lex.substr(colon + 1); lex = lex.substr(0, colon); }
        colon = big.find(':');
        if (colon != std::string::npos) { cls = big.substr(colon + 1); big = big.substr(0, colon); }
        std::ifstream f(lex, std::ios::binary); std::stringstream ss; ss << f.rdbuf();
        data += "#lang\t" + (i < langs.size() ? langs[i] : std::string("fr")) + "\n" + ss.str() + "\n";
        if (!big.empty()) {
            std::ifstream fb(big, std::ios::binary); std::stringstream sb; sb << fb.rdbuf();
            data += "#bigrams\n" + sb.str() + "\n";
        }
        if (!cls.empty()) {
            std::ifstream fc(cls, std::ios::binary); std::stringstream sc; sc << fc.rdbuf();
            data += sc.str() + "\n";  // starts with its own "#classes" directive
        }
    }
    dec.loadTsvUtf8(data.data(), data.size(), {});
}

// Tuning overrides from the environment (T_FREQ=0.6 ./eval ...).
inline void applyTuningEnv(gliss_native::DtwDecoder& dec) {
    auto& t = dec.tuning;
    if (const char* v = getenv("T_FREQ")) t.freq = t.freq_ar = (float)atof(v);
    if (const char* v = getenv("T_END")) t.endpoint = (float)atof(v);
    if (const char* v = getenv("T_LEN")) t.length = (float)atof(v);
    if (const char* v = getenv("T_TEMP")) t.temporal = (float)atof(v);
    if (const char* v = getenv("T_N")) t.samples = atoi(v);
    if (const char* v = getenv("T_ELI")) t.elision = (float)atof(v);
    if (const char* v = getenv("T_UNSEEN")) t.unseen = (float)atof(v);
    if (const char* v = getenv("T_CTX")) t.context = t.context_ar = (float)atof(v);
    if (const char* v = getenv("T_SHMIN")) t.shrink_min = (float)atof(v);
    if (const char* v = getenv("T_SHCOST")) t.shrink_cost = (float)atof(v);
    if (const char* v = getenv("T_PIVOT")) t.shrink_pivot = atoi(v) != 0;
    if (const char* v = getenv("T_OVMAX")) t.overshoot_max = (float)atof(v);
    if (const char* v = getenv("T_OVCOST")) t.overshoot_cost = (float)atof(v);
    if (const char* v = getenv("T_GRAM")) t.grammar = (float)atof(v);
    if (const char* v = getenv("T_GRAMHIT")) t.grammar_hit = (float)atof(v);
    if (const char* v = getenv("T_MEM")) t.memory = (float)atof(v);
    if (const char* v = getenv("T_MEMDIST")) t.memory_dist = (float)atof(v);
    if (const char* v = getenv("T_SKEYS")) t.start_keys = atoi(v);
    if (const char* v = getenv("T_EKEYS")) t.end_keys = atoi(v);
}

// Arabic keyboard (Mode.ARABIC in QwertyLayoutModel): 11 columns; row 3 has 10 letters then
// backspace. Keys are stored under their trace-key char (DtwDecoder::keyChar).
template <class Map, class Pt>
inline void addArabicLayout(Map& keys, float W) {
    const char* rows[] = {"ضصثقفغعهخحج", "شسيبلاتنمكط", "ذءؤرىةوزظد"};
    const float col = W / 11, ys[] = {80, 240, 400};
    for (int r = 0; r < 3; r++) {
        std::string s = rows[r];
        int i = 0;
        for (size_t p = 0; p < s.size(); p += 2, i++) {  // all these letters are 2 UTF-8 bytes
            std::string k = gliss_native::DtwDecoder::foldToAsciiTraceKey(s.substr(p, 2));
            if (k.size() == 1) keys[k[0]] = Pt{(i + 0.5f) * col, ys[r]};
        }
    }
}

// Key arrays for updateLayout, indexed like DtwDecoder::keyOf.
template <class Map>
inline void keyArrays(const Map& keys, float* kx, float* ky, bool* hk) {
    for (auto& p : keys) {
        int i = gliss_native::DtwDecoder::keyOf(p.first);
        if (i < 0) continue;
        kx[i] = p.second.x; ky[i] = p.second.y; hk[i] = true;
    }
}

inline void printTuning(const gliss_native::DtwDecoder& dec) {
    const auto& t = dec.tuning;
    printf("TUNING freq=%.2f end=%.2f len=%.3f n=%d eli=%.2f unseen=%.2f ctx=%.2f shmin=%.2f shcost=%.2f pivot=%d keys=%d/%d\n",
           t.freq, t.endpoint, t.length, t.samples, t.elision, t.unseen, t.context, t.shrink_min, t.shrink_cost,
           t.shrink_pivot ? 1 : 0, t.start_keys, t.end_keys);
}

}  // namespace harness
