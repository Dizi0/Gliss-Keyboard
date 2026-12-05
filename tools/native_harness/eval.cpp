// Accuracy benchmark: synthesizes human-like swipes (off-center key hits, corner cutting, jitter)
// for every word of a list and reports top-1 / top-3 accuracy plus the failures.
// usage: eval <lexicon files comma-separated> <azerty|qwerty> <langs comma-separated> [trials] < words
#include "dtw_decoder.h"
#include "harness_common.h"
#include <algorithm>
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <fstream>
#include <iostream>
#include <map>
#include <random>
#include <sstream>
#include <string>
#include <vector>
using namespace gliss_native;

struct P { float x, y; };
static std::map<char, P> keys;
static float KW = 108, KH = 160;

static void addRow(const char* s, float sx, float ex, float cy) {
    int n = (int)strlen(s);
    float w = (ex - sx) / n;
    for (int i = 0; i < n; i++) keys[s[i]] = {sx + (i + 0.5f) * w, cy};
}
static std::string lower(std::string s) {
    for (auto& c : s) if (c >= 'A' && c <= 'Z') c = c - 'A' + 'a';
    return s;
}

// Rounds each interior corner with a quadratic curve that starts/ends `radius` px before/after
// the key (capped at 40% of the segment): fingers cut corners a little, they don't skip keys.
static std::vector<P> roundCorners(const std::vector<P>& in, float radius) {
    if (in.size() < 3) return in;
    std::vector<P> out{in.front()};
    for (size_t i = 1; i + 1 < in.size(); i++) {
        P a = in[i - 1], c = in[i], b = in[i + 1];
        float la = std::hypot(c.x - a.x, c.y - a.y), lb = std::hypot(b.x - c.x, b.y - c.y);
        float ra = std::min(radius, 0.4f * la), rb = std::min(radius, 0.4f * lb);
        P p0{c.x + (a.x - c.x) * (la > 0 ? ra / la : 0), c.y + (a.y - c.y) * (la > 0 ? ra / la : 0)};
        P p2{c.x + (b.x - c.x) * (lb > 0 ? rb / lb : 0), c.y + (b.y - c.y) * (lb > 0 ? rb / lb : 0)};
        for (int k = 0; k <= 6; k++) {
            float t = k / 6.0f, u = 1 - t;
            out.push_back({u * u * p0.x + 2 * u * t * c.x + t * t * p2.x, u * u * p0.y + 2 * u * t * c.y + t * t * p2.y});
        }
    }
    out.push_back(in.back());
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
    int trials = argc > 4 ? atoi(argv[4]) : 3;
    DtwDecoder dec;
    harness::applyTuningEnv(dec);
    harness::loadDictionaries(dec, argv[1], argc > 3 ? argv[3] : "fr");
    bool sentences = argc > 5 && std::string(argv[5]) == "sent";
    bool bias = getenv("E_BIAS") != nullptr;
    float shrink = getenv("E_SHRINK") ? (float)atof(getenv("E_SHRINK")) : 0.f;
    float over = getenv("E_OVER") ? (float)atof(getenv("E_OVER")) : 0.f;
    dec.updateLayout(kx, ky, hk, KW - 16, DtwDecoder::kKeys);

    std::mt19937 rng(1234);
    std::uniform_real_distribution<float> ux(-0.33f, 0.33f), uy(-0.28f, 0.28f);
    std::normal_distribution<float> jit(0, 4.0f);
    int total = 0, top1 = 0, top3 = 0, top1h = 0; long long us_total = 0;
    // Same word up to the hamza seat on alif (أن / ان): both spellings are in use.
    auto hamzaless = [](std::string w) {
        for (size_t i = 0; i + 1 < w.size(); i++)
            if ((unsigned char)w[i] == 0xD8 && ((unsigned char)w[i + 1] == 0xA2 || (unsigned char)w[i + 1] == 0xA3 ||
                                                (unsigned char)w[i + 1] == 0xA5)) w[i + 1] = (char)0xA7;
        return w;
    };
    std::uniform_real_distribution<float> bx(-0.25f, 0.25f), by(-0.05f, 0.3f);
    std::vector<std::pair<std::string, std::string>> items;  // (context, word)
    std::string input;
    while (std::getline(std::cin, input)) {
        if (!input.empty() && input.back() == '\r') input.pop_back();
        if (input.empty()) continue;
        if (!sentences) { items.push_back({"", input}); continue; }
        std::stringstream ws(input); std::string w, prev;
        while (ws >> w) { items.push_back({lower(prev), w}); prev = w; }
    }
    for (auto& item : items) {
        const std::string& line = item.second;
        std::string tk = DtwDecoder::foldToAsciiTraceKey(line);
        std::string seq;
        for (char c : tk) if (seq.empty() || seq.back() != c) seq.push_back(c);
        if (seq.size() < 2) continue;
        bool ok = true;
        for (char c : seq) ok = ok && keys.count(c);
        if (!ok) continue;
        for (int t = 0; t < trials; t++) {
            std::vector<P> ctrl;
            float ox = bias ? bx(rng) * KW : 0.f, oy = bias ? by(rng) * KH : 0.f;
            for (char c : seq) {
                P k = keys[c];
                ctrl.push_back({k.x + ux(rng) * KW + ox, k.y + uy(rng) * KH + oy});
            }
            if (shrink > 0.f) {
                // Undershoot: quick gestures stop short of the first/last keys (the whole shape
                // shrinks toward its centre by up to `shrink`).
                // Pivot: the start (finger lifts early), the end (lands late) or the centre.
                P c{0, 0};
                int mode = getenv("E_PIVOT_START") ? 0 : std::uniform_int_distribution<int>(0, 3)(rng);
                if (mode <= 1) c = ctrl.front();
                else if (mode == 2) c = ctrl.back();
                else {
                    for (auto& p : ctrl) { c.x += p.x; c.y += p.y; }
                    c.x /= ctrl.size(); c.y /= ctrl.size();
                }
                float s = 1.f - std::uniform_real_distribution<float>(0.f, shrink)(rng);
                for (auto& p : ctrl) { p.x = c.x + (p.x - c.x) * s; p.y = c.y + (p.y - c.y) * s; }
            }
            if (over > 0.f) {
                // Overshoot: the finger lifts while still moving and ends past the last key along
                // its way (up to `over` key widths); half the time it also lands before the first.
                auto extend = [&](P& end, const P& from) {
                    float dx = end.x - from.x, dy = end.y - from.y, n = std::sqrt(dx * dx + dy * dy);
                    if (n < 1.f) return;
                    float e = std::uniform_real_distribution<float>(0.f, over)(rng) * KW;
                    end.x += dx / n * e; end.y += dy / n * e;
                };
                extend(ctrl.back(), ctrl[ctrl.size() - 2]);
                if (std::uniform_int_distribution<int>(0, 1)(rng)) extend(ctrl.front(), ctrl[1]);
            }
            std::vector<P> smooth = roundCorners(ctrl, 0.35f * KW);
            std::vector<float> xs, ys;
            for (size_t i = 0; i + 1 < smooth.size(); i++) {
                P a = smooth[i], b = smooth[i + 1];
                float dx = b.x - a.x, dy = b.y - a.y;
                int m = std::max(1, (int)(std::sqrt(dx * dx + dy * dy) / 10));
                for (int s = 0; s < m; s++) {
                    float f = (float)s / m;
                    xs.push_back(a.x + f * dx + jit(rng)); ys.push_back(a.y + f * dy + jit(rng));
                }
            }
            xs.push_back(smooth.back().x); ys.push_back(smooth.back().y);
            auto t1 = std::chrono::steady_clock::now();
            auto r = dec.decode(xs.data(), ys.data(), (int)xs.size(), 6, sentences ? item.first : std::string());
            us_total += std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::steady_clock::now() - t1).count();
            total++;
            std::string want = lower(line);
            bool hit1 = !r.empty() && lower(r[0].word) == want;
            bool hit3 = false;
            for (size_t i = 0; i < r.size() && i < 3; i++) hit3 = hit3 || lower(r[i].word) == want;
            top1 += hit1; top3 += hit3;
            top1h += !r.empty() && hamzaless(lower(r[0].word)) == hamzaless(want);
            if (!hit1) {
                printf("MISS %-12s %-14s ->", item.first.c_str(), line.c_str());
                for (size_t i = 0; i < r.size() && i < 4; i++) printf(" %s", r[i].word.c_str());
                printf("\n");
            }
        }
    }
    printf("RESULT freq=%.2f end=%.2f len=%.3f temp=%.3f n=%d eli=%.2f ", dec.tuning.freq, dec.tuning.endpoint,
           dec.tuning.length, dec.tuning.temporal, dec.tuning.samples, dec.tuning.elision);
    printf("RESULT entries=%zu swipes=%d top1=%.1f%% top3=%.1f%% top1_hamza=%.1f%% avg=%lldus\n", dec.lexiconSize(), total,
           100.0 * top1 / std::max(1, total), 100.0 * top3 / std::max(1, total), 100.0 * top1h / std::max(1, total), us_total / std::max(1, total));
}
