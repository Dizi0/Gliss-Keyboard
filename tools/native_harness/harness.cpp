// Host/emulator harness: synthesizes swipes over the real layout geometry and runs DtwDecoder.
// usage: harness <lexicon files comma-separated> <azerty|qwerty> <langs comma-separated> < words
#include "dtw_decoder.h"
#include <chrono>
#include <cmath>
#include <cstdio>
#include <cstring>
#include <fstream>
#include <iostream>
#include <map>
#include <random>
#include <sstream>
#include <string>
#include <vector>
using namespace gliss_native;

struct K { float x, y; };
static std::map<char, K> keys;
static void addRow(const char* s, float sx, float ex, float cy) {
    int n = (int)strlen(s);
    float w = (ex - sx) / n;
    for (int i = 0; i < n; i++) keys[s[i]] = {sx + (i + 0.5f) * w, cy};
}
static std::vector<std::string> split(const std::string& s) {
    std::vector<std::string> out; std::stringstream ss(s); std::string t;
    while (std::getline(ss, t, ',')) out.push_back(t);
    return out;
}

int main(int argc, char** argv) {
    const float W = 1080, C10 = W / 10;
    bool qwerty = argc > 2 && std::string(argv[2]) == "qwerty";
    if (!qwerty) {
        addRow("azertyuiop", 0, W, 80); addRow("qsdfghjklm", 0, W, 240);
        addRow("wxcvbn'", C10 * 1.48f, W - C10 * 1.48f, 400);
    } else {
        addRow("qwertyuiop", 0, W, 80); addRow("asdfghjkl", W * 0.05f, W * 0.95f, 240);
        addRow("zxcvbnm", C10 * 1.48f, W - C10 * 1.48f, 400);
    }
    float kx[26] = {}, ky[26] = {}; bool hk[26] = {};
    for (auto& p : keys) if (p.first >= 'a' && p.first <= 'z') {
        int i = p.first - 'a'; kx[i] = p.second.x; ky[i] = p.second.y; hk[i] = true;
    }
    auto files = split(argv[1]);
    auto langs = split(argc > 3 ? argv[3] : "fr");
    std::string data;
    for (size_t i = 0; i < files.size(); i++) {
        std::ifstream f(files[i], std::ios::binary); std::stringstream ss; ss << f.rdbuf();
        data += "#lang\t" + (i < langs.size() ? langs[i] : std::string("fr")) + "\n" + ss.str() + "\n";
    }
    DtwDecoder dec;
    auto t0 = std::chrono::steady_clock::now();
    dec.loadTsvUtf8(data.data(), data.size(), {});
    dec.updateLayout(kx, ky, hk, W / 10 - 16);
    printf("entries %zu, load %lld ms\n", dec.lexiconSize(),
           (long long)std::chrono::duration_cast<std::chrono::milliseconds>(std::chrono::steady_clock::now() - t0).count());

    std::mt19937 rng(7); std::normal_distribution<float> nd(0, 12);
    std::string line; long long total_us = 0; int n = 0;
    while (std::getline(std::cin, line)) {
        if (!line.empty() && line.back() == '\r') line.pop_back();
        if (line.empty()) continue;
        std::vector<float> xs, ys;
        for (size_t i = 0; i + 1 < line.size(); i++) {
            K a = keys[line[i]], b = keys[line[i + 1]];
            float dx = b.x - a.x, dy = b.y - a.y;
            int m = std::max(2, (int)(std::sqrt(dx * dx + dy * dy) / 12));
            for (int s = 0; s < m; s++) { float t = (float)s / m; xs.push_back(a.x + t * dx + nd(rng)); ys.push_back(a.y + t * dy + nd(rng)); }
        }
        K e = keys[line.back()]; xs.push_back(e.x); ys.push_back(e.y);
        auto t1 = std::chrono::steady_clock::now();
        auto r = dec.decode(xs.data(), ys.data(), (int)xs.size(), 6);
        long long us = std::chrono::duration_cast<std::chrono::microseconds>(std::chrono::steady_clock::now() - t1).count();
        total_us += us; n++;
        printf("%-14s %6lldus:", line.c_str(), us);
        for (auto& c : r) printf(" %s(%.3f)", c.word.c_str(), c.score);
        printf("\n");
    }
    if (n) printf("avg %lld us\n", total_us / n);
}
