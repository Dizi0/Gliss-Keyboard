// Checks what the decoder learns from traces: the finger offset must survive export/import (a
// keyboard restart), scale with the keyboard and be forgotten with the rest. Exit code 1 on failure.
// Needs no dictionary: .\tools\native_harness\run_memory_test.ps1 (emulator or device).
#include "dtw_decoder.h"
#include <cstdio>
#include <cstring>
#include <string>
#include <vector>
using namespace gliss_native;

static int failures = 0;
static void check(bool ok, const char* what) {
    printf("%s %s\n", ok ? "ok  " : "FAIL", what);
    if (!ok) failures++;
}

// Rare words: with a high frequency every score saturates at 1 and the offset would not show.
static const char* kLexicon = "#lang\ten\nas\t0.01\nad\t0.01\nsad\t0.01\n";

struct Board {
    float x[26] = {}, y[26] = {}, w;
    bool has[26] = {};
    explicit Board(float width) : w(width) {
        const char* rows[] = {"qwertyuiop", "asdfghjkl", "zxcvbnm"};
        for (int r = 0; r < 3; r++) {
            for (int i = 0; rows[r][i]; i++) {
                const int k = rows[r][i] - 'a';
                x[k] = (i + 0.5f + 0.5f * r) * w;
                y[k] = (r + 0.5f) * 1.5f * w;
                has[k] = true;
            }
        }
    }
    void apply(DtwDecoder& d) const { d.updateLayout(x, y, has, w); }
    // Straight swipe a -> b, shifted by dx key widths.
    void swipe(char a, char b, float dx, std::vector<float>& xs, std::vector<float>& ys) const {
        xs.clear(); ys.clear();
        for (int i = 0; i <= 20; i++) {
            const float t = i / 20.0f;
            xs.push_back(x[a - 'a'] + t * (x[b - 'a'] - x[a - 'a']) + dx * w);
            ys.push_back(y[a - 'a'] + t * (y[b - 'a'] - y[a - 'a']));
        }
    }
};

static float score(DtwDecoder& d, const Board& b, float dx) {
    std::vector<float> xs, ys;
    b.swipe('a', 's', dx, xs, ys);
    for (auto& c : d.decode(xs.data(), ys.data(), static_cast<int>(xs.size()), 6)) {
        if (c.word == "as") return c.score;
    }
    return 0.0f;
}

static void init(DtwDecoder& d, const Board& b) {
    d.loadTsvUtf8(kLexicon, strlen(kLexicon), {});
    b.apply(d);
}

int main() {
    const Board small(100), big(200);
    const float shift = 0.3f;
    std::vector<float> xs, ys;

    DtwDecoder a;
    init(a, small);
    check(a.exportTraceMemory().empty(), "nothing learned: nothing exported");
    const float before = score(a, small, shift);
    small.swipe('a', 's', shift, xs, ys);
    for (int i = 0; i < 40; i++) a.learnTrace(xs.data(), ys.data(), static_cast<int>(xs.size()), "as", false);
    const float learned = score(a, small, shift);
    check(learned > before, "a constant finger offset is learned");

    const std::string saved = a.exportTraceMemory();
    DtwDecoder b;
    init(b, small);
    b.importTraceMemory(saved);
    check(b.exportTraceMemory() == saved, "export -> import -> export is stable");
    check(std::abs(score(b, small, shift) - learned) < 1e-3f, "the offset survives a restart");

    big.apply(b);
    check(std::abs(score(b, big, shift) - learned) < 1e-3f, "the offset scales with the keyboard");
    small.apply(b);

    b.importTraceMemory("");
    check(b.exportTraceMemory().empty() && std::abs(score(b, small, shift) - before) < 1e-3f, "forgetting clears the offset");

    b.importTraceMemory(saved);
    b.importTraceMemory("#bias\tnan,0,9;1,2");
    check(b.exportTraceMemory().empty(), "a damaged offset line is ignored");
    b.importTraceMemory("#bias\t9,-9,50;0,0,0;0,0,0;0,0,0;0,0,0;0,0,0\n");
    check(b.exportTraceMemory().find("0.2200,-0.2200,50") != std::string::npos, "out of range offsets are clamped");

    // A file saved before offsets were: examples only.
    std::string old = "as\t2\t";
    for (int i = 0; i < 48; i++) old += i ? ",0.500" : "0.500";
    b.importTraceMemory(old + "\n");
    check(b.traceMemorySize() == 1 && b.exportTraceMemory() == old + "\n", "files without an offset line still load");

    printf(failures ? "%d FAILED\n" : "ALL OK\n", failures);
    return failures ? 1 : 0;
}
