// The dictionary kept as a file, the personal words and the swap must answer exactly as a fresh
// parse does. Run by run_memory_test.ps1; with a real dictionary in the same text format:
//   ./dictionary_test big.tsv
#include "dtw_decoder.h"

#include <chrono>
#include <cstdio>
#include <fstream>
#include <iterator>

using namespace gliss_native;

static int failures = 0;
static void check(bool ok, const char* what) {
    printf("%s  %s\n", ok ? "OK  " : "FAIL", what);
    if (!ok) ++failures;
}

static void layout(DtwDecoder& d) {
    float x[26] = {}, y[26] = {};
    bool has[26] = {};
    const char* rows[] = {"azertyuiop", "qsdfghjklm", "wxcvbn"};
    const float left[] = {54, 54, 216};
    for (int r = 0; r < 3; ++r) {
        for (int i = 0; rows[r][i]; ++i) {
            const int k = rows[r][i] - 'a';
            x[k] = left[r] + 108 * i;
            y[k] = 80 + 158 * r;
            has[k] = true;
        }
    }
    d.updateLayout(x, y, has, 100);
}

/** Everything the decoder says about a few words, as text. */
static std::string answers(DtwDecoder& d) {
    std::string out;
    auto add = [&out](const std::vector<CandidateResult>& r) {
        for (const auto& c : r) out += c.word + "=" + std::to_string(c.score) + " ";
        out += "\n";
    };
    layout(d);
    const float x[] = {810, 850, 918, 700, 378, 200, 54}, y[] = {238, 240, 80, 80, 80, 80, 80};
    for (const char* ctx : {"", "je", "le", "la\tbelle"}) {
        add(d.decode(x, y, 7, 6, ctx));
        add(d.predictNext(ctx, 6));
        for (const char* w : {"ma", "deja", "lami", "zorg", "jai", "Gliss", "maisom"}) {
            add(d.predictPrefix(w, 6, ctx));
            add(d.spelledAs(w, ctx));
            out += d.autoCorrect(w, ctx) + (d.hasWord(w) ? " known " : " ? ") + std::to_string(d.nextValidCharsMask(w)) + "\n";
        }
    }
    for (const char* w : {"déjà", "l'ami", "j'ai", "zorglub", "l'orque", "maison"}) out += d.hasWord(w) ? "1" : "0";
    return out;
}

int main(int argc, char** argv) {
    std::string tsv =
        "#lang\tfr\nmaison\t0.7\nma\t0.8\nmai\t0.5\ndéjà\t0.7\nami\t0.6\tldj\nai\t0.8\tj\norque\t0.3\nle\t0.95\nla\t0.95\n"
        "je\t0.95\nbelle\t0.6\npetite\t0.6\nmaisons\t0.5\npore\t0.2\npour\t0.9\n"
        "#bigrams\nje\tj'ai\t0.8\nje\tzorglub\t0.4\nla\tmaison\t0.9\nle\tdéjà\t0.3\n<s>\tle\t0.8\nbelle\tmaison\t0.7\n"
        "#classes\nw\tmaison\t1:0.9,2:0.1\nw\tbelle\t3:1\np\tla\t1,5,0,0,0,0,0,0,0,0,0,0,0,0,-3\nc\t3\t0,4,0,0,0,0,0,0,0,0,0,0,0,0,-2\n";
    if (argc > 1) {
        std::ifstream f(argv[1], std::ios::binary);
        tsv.assign(std::istreambuf_iterator<char>(f), {});
    }
    const std::vector<std::string> words = {"Zorglub", "Gliss", "orquette"};
    const std::string path = "gliss_dictionary_test.bin";
    using Clock = std::chrono::steady_clock;
    auto ms = [](Clock::time_point t) { return std::chrono::duration<double, std::milli>(Clock::now() - t).count(); };

    DtwDecoder plain, with_words;
    auto t = Clock::now();
    plain.loadTsvUtf8(tsv.data(), tsv.size(), {});
    printf("parse %.1f ms\n", ms(t));
    with_words.loadTsvUtf8(tsv.data(), tsv.size(), words);
    const std::string a_plain = answers(plain), a_words = answers(with_words);
    check(a_plain != a_words, "the personal words change the answers");

    t = Clock::now();
    check(with_words.saveDictionary(path, 42), "saved");
    printf("save %.1f ms\n", ms(t));

    DtwDecoder cached;
    check(!cached.loadDictionary(path, 43), "another stamp is refused");
    check(!cached.loadDictionary(path + ".none", 42), "a missing file is refused");
    t = Clock::now();
    check(cached.loadDictionary(path, 42), "read back");
    printf("read %.1f ms\n", ms(t));
    check(answers(cached) == a_plain, "same answers as the parse (personal words are not in the file)");
    t = Clock::now();
    cached.setCustomWords(words);
    printf("personal words %.2f ms\n", ms(t));
    check(answers(cached) == a_words, "personal words added");
    cached.setCustomWords({"Zorglub"});
    cached.setCustomWords(words);
    check(answers(cached) == a_words, "personal words replaced");
    cached.setCustomWords({});
    check(answers(cached) == a_plain, "personal words removed");

    DtwDecoder live;
    live.setUserBonus("", "maison", 0.2f);
    plain.setUserBonus("", "maison", 0.2f);
    live.swapDictionary(with_words);
    live.setCustomWords({});
    check(answers(live) == answers(plain), "swapped in; what was learned stays");
    check(!with_words.hasWord("maison"), "the other one got the old (empty) dictionary");

    std::string bytes;
    {
        std::ifstream f(path, std::ios::binary);
        bytes.assign(std::istreambuf_iterator<char>(f), {});
    }
    printf("file %.1f MB\n", static_cast<double>(bytes.size()) / 1e6);
    auto refused = [&](const std::string& content) {
        std::ofstream(path, std::ios::binary | std::ios::trunc) << content;
        DtwDecoder d;
        return !d.loadDictionary(path, 42);
    };
    std::string damaged = bytes;
    damaged[bytes.size() / 2] = static_cast<char>(damaged[bytes.size() / 2] ^ 1);
    check(refused(damaged), "a damaged file is refused");
    check(refused(bytes.substr(0, bytes.size() / 2)), "a truncated file is refused");
    check(refused(""), "an empty file is refused");
    remove(path.c_str());
    // Arabic: "and", "the", "with the", "will" are written joined to the word; the third column says which.
    const std::string arabic =
        "#lang\tar\nسيارة\t0.6\taw\nكتاب\t0.6\tabw\nيكتب\t0.6\tfw\nفي\t0.9\n";
    DtwDecoder ar, ar_cached;
    ar.loadTsvUtf8(arabic.data(), arabic.size(), {});
    check(ar.saveDictionary(path, 7) && ar_cached.loadDictionary(path, 7), "Arabic saved and read back");
    for (DtwDecoder* d : {&ar, &ar_cached}) {
        for (const char* w : {"كتاب", "وسيارة", "السيارة", "والسيارة", "بالكتاب", "وبالكتاب", "سيكتب", "وسيكتب"}) {
            check(d->hasWord(w), w);
        }
        check(!d->hasWord("سكتاب"), "no future on a noun");
        check(!d->hasWord("وفي"), "only the joins the dictionary allows");
    }
    remove(path.c_str());
    printf(failures ? "%d FAILED\n" : "ALL OK\n", failures);
    return failures ? 1 : 0;
}
