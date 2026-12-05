// Replays a gesture journal exported from the app (Réglages > Journal des gestes > Exporter)
// through the current decoder: accuracy on the user's real gestures, and the misses.
//
// usage: replay <dicts> <langs> < gliss_gestes.tsv
//   dicts as in eval: lexicon_fr.tsv:bigrams_fr.tsv[,lexicon_en.tsv:bigrams_en.tsv]
//   tuning overrides as in eval (T_SHMIN=0.6 T_EKEYS=6 ./replay ...)
//   R_ALL=1 also prints the hits; R_SRC=ime or R_SRC=preview keeps one source (keyboard / test area).
//   R_DX=0.3 R_DY=0.2 shifts every gesture back by that many key widths; R_ADAPT=0.15 learns the shift
//   gesture after gesture instead (learning rate), as the keyboard would.
//
//   R_MEM=1 replays the memory of corrected traces in time order (learnTrace after each gesture)
//   and counts the gestures it fixes / breaks against the same decoder without memory.
//
// Only gestures whose intent is known count: "kept" (the word stayed), "picked" (the user chose
// another suggestion) and "retry" (erased right away, then written otherwise). The user's learned
// habits are not replayed: this measures the dictionary + context + geometry alone.
#include "dtw_decoder.h"
#include "harness_common.h"
#include <cmath>
#include <cstdio>
#include <iostream>
#include <map>
#include <string>
#include <vector>
using namespace gliss_native;

static std::vector<float> numbers(const std::string& s, std::vector<bool>* present = nullptr) {
    std::vector<float> out;
    for (const auto& f : harness::split(s, ',')) {
        if (present) present->push_back(!f.empty());
        out.push_back(f.empty() ? NAN : static_cast<float>(atof(f.c_str())));
    }
    return out;
}

int main(int argc, char** argv) {
    if (argc < 3) {
        fprintf(stderr, "usage: replay <dicts> <langs> < journal.tsv\n");
        return 2;
    }
    DtwDecoder dec;
    harness::applyTuningEnv(dec);
    harness::loadDictionaries(dec, argv[1], argv[2]);
    harness::printTuning(dec);
    const bool all = getenv("R_ALL") != nullptr;
    const std::string only_src = getenv("R_SRC") ? getenv("R_SRC") : "";
    const float fixed_dx = getenv("R_DX") ? static_cast<float>(atof(getenv("R_DX"))) : 0.f;
    const float fixed_dy = getenv("R_DY") ? static_cast<float>(atof(getenv("R_DY"))) : 0.f;
    const bool adapt = getenv("R_ADAPT") != nullptr;
    const float adapt_rate = adapt ? static_cast<float>(atof(getenv("R_ADAPT"))) : 0.f;
    float bias_x = 0.f, bias_y = 0.f;
    const bool mem = getenv("R_MEM") != nullptr;
    const float mem_scale = dec.tuning.memory;
    int mem_fixed = 0, mem_broken = 0;

    struct Stat { int n = 0, top1 = 0, top3 = 0, app1 = 0; };
    std::map<std::string, Stat> by_outcome, by_source;
    Stat total;
    int skipped = 0;
    std::string line;
    while (std::getline(std::cin, line)) {
        if (!line.empty() && line.back() == '\r') line.pop_back();
        if (line.empty() || line[0] == '#') continue;
        auto f = harness::split(line, '\t');
        if (f.size() < 13 || f[0] != "v1") { skipped++; continue; }
        const std::string& outcome = f[3];
        const std::string src = f.size() > 13 && !f[13].empty() ? f[13] : "ime";
        if (!only_src.empty() && src != only_src) { skipped++; continue; }
        const std::string want = harness::lower(f[4]);
        if (want.empty() || (outcome != "kept" && outcome != "picked" && outcome != "retry")) { skipped++; continue; }

        std::vector<bool> has_x, has_y;
        auto kx = numbers(f[9], &has_x), ky = numbers(f[10], &has_y);
        if (kx.size() != 26 || ky.size() != 26) { skipped++; continue; }
        float fx[26], fy[26];
        bool hk[26];
        for (int i = 0; i < 26; i++) {
            hk[i] = has_x[i] && has_y[i];
            fx[i] = hk[i] ? kx[i] : 0.f;
            fy[i] = hk[i] ? ky[i] : 0.f;
        }
        dec.updateLayout(fx, fy, hk, static_cast<float>(atof(f[8].c_str())));
        auto xs = numbers(f[11]), ys = numbers(f[12]);
        if (xs.size() < 2 || xs.size() != ys.size()) { skipped++; continue; }

        // Finger offset correction: fixed (R_DX/R_DY, in key widths) or learned gesture after gesture
        // (R_ADAPT=1), from where the gestures of the previous known words started and ended.
        const float kw = static_cast<float>(atof(f[8].c_str()));
        const float sx = (fixed_dx + bias_x) * kw, sy = (fixed_dy + bias_y) * kw;
        for (size_t i = 0; i < xs.size(); i++) { xs[i] -= sx; ys[i] -= sy; }

        if (!mem) dec.tuning.memory = 0.f;
        auto r = dec.decode(xs.data(), ys.data(), static_cast<int>(xs.size()), 6, f[6]);
        if (mem) {
            dec.tuning.memory = 0.f;
            auto base = dec.decode(xs.data(), ys.data(), static_cast<int>(xs.size()), 6, f[6]);
            dec.tuning.memory = mem_scale;
            const bool b1 = !base.empty() && harness::lower(base[0].word) == want;
            const bool m1 = !r.empty() && harness::lower(r[0].word) == want;
            if (b1 != m1) {
                (m1 ? mem_fixed : mem_broken)++;
                printf("%s ctx=%-12s want=%-14s without=%-14s with=%s\n", m1 ? "MEMFIX  " : "MEMBREAK",
                       f[6].c_str(), f[4].c_str(), base.empty() ? "" : base[0].word.c_str(),
                       r.empty() ? "" : r[0].word.c_str());
            }
            dec.learnTrace(xs.data(), ys.data(), static_cast<int>(xs.size()), f[4], !m1);
        }

        if (adapt) {
            std::string key = DtwDecoder::foldToAsciiTraceKey(f[4]);
            int a = key.empty() ? -1 : key.front() - 'a', b = key.empty() ? -1 : key.back() - 'a';
            if (a >= 0 && a < 26 && b >= 0 && b < 26 && hk[a] && hk[b] && key.size() >= 2) {
                // offsets of the raw gesture ends (shift added back) from the word's first/last keys
                float ox = ((xs.front() + sx - fx[a]) + (xs.back() + sx - fx[b])) / (2 * kw) - fixed_dx;
                float oy = ((ys.front() + sy - fy[a]) + (ys.back() + sy - fy[b])) / (2 * kw) - fixed_dy;
                bias_x = std::max(-0.5f, std::min(0.5f, bias_x + adapt_rate * (ox - bias_x)));
                bias_y = std::max(-0.5f, std::min(0.5f, bias_y + adapt_rate * (oy - bias_y)));
            }
        }
        bool hit1 = !r.empty() && harness::lower(r[0].word) == want;
        bool hit3 = false;
        for (size_t i = 0; i < r.size() && i < 3; i++) hit3 = hit3 || harness::lower(r[i].word) == want;
        bool app1 = harness::lower(f[5]) == want;  // what the app put first at the time
        for (Stat* s : {&total, &by_outcome[outcome], &by_source[src]}) {
            s->n++; s->top1 += hit1; s->top3 += hit3; s->app1 += app1;
        }
        if (!hit1 || all) {
            printf("%s %-7s %-7s ctx=%-12s want=%-14s app=%-14s now:", hit1 ? "HIT " : "MISS", src.c_str(), outcome.c_str(),
                   f[6].c_str(), f[4].c_str(), f[5].c_str());
            for (size_t i = 0; i < r.size() && i < 4; i++) {
                if (getenv("R_COST")) printf(" %s(%.2f)", r[i].word.c_str(), 1.0f / r[i].score - 1.0f);
                else printf(" %s", r[i].word.c_str());
            }
            printf("\n");
        }
    }
    for (auto& kv : by_outcome) {
        const Stat& s = kv.second;
        printf("OUTCOME %-7s n=%d top1=%.1f%% top3=%.1f%% (app at the time: %.1f%%)\n", kv.first.c_str(), s.n,
               100.0 * s.top1 / std::max(1, s.n), 100.0 * s.top3 / std::max(1, s.n), 100.0 * s.app1 / std::max(1, s.n));
    }
    for (auto& kv : by_source) {
        const Stat& s = kv.second;
        printf("SOURCE  %-7s n=%d top1=%.1f%% top3=%.1f%% (app at the time: %.1f%%)\n", kv.first.c_str(), s.n,
               100.0 * s.top1 / std::max(1, s.n), 100.0 * s.top3 / std::max(1, s.n), 100.0 * s.app1 / std::max(1, s.n));
    }
    if (mem) printf("MEMORY fixed=%d broken=%d examples=%zu\n", mem_fixed, mem_broken, dec.traceMemorySize());
    printf("RESULT gestures=%d skipped=%d top1=%.1f%% top3=%.1f%% (app at the time: %.1f%%)\n", total.n, skipped,
           100.0 * total.top1 / std::max(1, total.n), 100.0 * total.top3 / std::max(1, total.n),
           100.0 * total.app1 / std::max(1, total.n));
}
