#include "dtw_decoder.h"

#include <algorithm>
#include <cctype>
#include <cmath>
#include <cstdint>
#include <cstdlib>
#include <cstring>
#include <utility>

#ifdef GLISS_DEBUG
#include <cstdio>
// Test tools only: D_WORDS=test,teddy prints the cost breakdown of these words, unpruned.
static bool debugWord(const std::string& w) {
    const char* v = getenv("D_WORDS");
    if (!v) return false;
    const std::string list = "," + std::string(v) + ",";
    return list.find("," + w + ",") != std::string::npos;
}
#define GLISS_DBG(...) do { if (dbg) fprintf(stderr, __VA_ARGS__); } while (0)
#else
#define GLISS_DBG(...) do { } while (0)
#endif

#ifdef GLISS_COUNT
long g_resample = 0, g_dtw = 0;  // test tools: how much work a decode takes
#endif

namespace gliss_native {

namespace {
constexpr float kInf = 1e18f;

inline float distSq(float ax, float ay, float bx, float by) {
    const float dx = ax - bx;
    const float dy = ay - by;
    return dx * dx + dy * dy;
}

// ---------------------------------------------------------------------------------------------
// Clitics: small words written stuck to the next one, generated in front of the dictionary's words
// ---------------------------------------------------------------------------------------------
// What a dictionary word accepts in front of it. French: one bit per elision. Arabic: one bit per
// family (tools/build_lexicon_ar.py says which words take which).
enum : uint16_t {
    kL = 1 << 0, kD = 1 << 1, kJ = 1 << 2, kN = 1 << 3,
    kS = 1 << 4, kM = 1 << 5, kT = 1 << 6, kQu = 1 << 7,
    kAnd = 1 << 8,      // و ف ("and"): almost any word
    kArticle = 1 << 9,  // ال and what goes before it (وال بال لل...): nouns, adjectives
    kPrep = 1 << 10,    // ب ل ("with", "for") without the article: nouns, names
    kFuture = 1 << 11,  // س ("will"): present-tense verbs
};

struct Clitic {
    const char* display;  // committed text
    uint16_t bit;
    float weight_delta;   // applied to the base word's frequency weight
    bool arabic = false;
    std::string keys;     // letters swiped (no apostrophe): filled in by clitics()
};

/**
 * Arabic deltas: how much rarer the joined form usually is, in weight units (log10 / 6.6), measured
 * on the joined forms that wordfreq knows (tools/build_lexicon_ar.py --deltas).
 */
const std::vector<Clitic>& clitics() {
    static const std::vector<Clitic> list = [] {
        std::vector<Clitic> v = {
            {"l'", kL, -0.05f}, {"d'", kD, -0.05f}, {"j'", kJ, -0.06f}, {"n'", kN, -0.06f},
            {"s'", kS, -0.06f}, {"m'", kM, -0.06f}, {"t'", kT, -0.06f}, {"qu'", kQu, -0.06f},
            {"و", kAnd, -0.21f, true}, {"ف", kAnd, -0.42f, true},
            {"ال", kArticle, -0.10f, true}, {"وال", kArticle, -0.26f, true},
            {"بال", kArticle, -0.31f, true}, {"لل", kArticle, -0.28f, true},
            {"فال", kArticle, -0.50f, true}, {"كال", kArticle, -0.52f, true},
            {"وبال", kArticle, -0.54f, true}, {"ولل", kArticle, -0.54f, true},
            {"ب", kPrep, -0.25f, true}, {"ل", kPrep, -0.25f, true},
            {"وب", kPrep, -0.50f, true}, {"ول", kPrep, -0.50f, true},
            {"س", kFuture, -0.29f, true}, {"وس", kFuture, -0.42f, true}, {"فس", kFuture, -0.52f, true},
        };
        for (auto& c : v) c.keys = DtwDecoder::foldToAsciiTraceKey(c.display);
        return v;
    }();
    return list;
}

/** Frequency weight of clitic + word, from the word's own. */
float joinedWeight(const Clitic& c, float word_weight, float elision) {
    return c.arabic ? word_weight + c.weight_delta : word_weight * elision + c.weight_delta;
}

/** Hash of clitic + word, without building the string. */
uint64_t hashElided(int clitic, const std::string& word) {
    static const std::vector<uint64_t> seeds = [] {
        std::vector<uint64_t> s;
        for (const auto& c : clitics()) s.push_back(DtwDecoder::hashWord(c.display));
        return s;
    }();
    return DtwDecoder::hashWord(word, seeds[static_cast<size_t>(clitic)]);
}

/** First element of a vector sorted by `hash` with that hash, or null. */
template <class T>
const T* findHash(const std::vector<T>& v, uint64_t hash) {
    auto it = std::lower_bound(v.begin(), v.end(), hash, [](const T& e, uint64_t h) { return e.hash < h; });
    return it != v.end() && it->hash == hash ? &*it : nullptr;
}

/** Sorts by hash; of equal hashes, the last added stays. */
template <class T>
void sortByHash(std::vector<T>& v) {
    std::stable_sort(v.begin(), v.end(), [](const T& a, const T& b) { return a.hash < b.hash; });
    size_t out = 0;
    for (size_t i = 0; i < v.size(); ++i) {
        if (i + 1 < v.size() && v[i + 1].hash == v[i].hash) continue;
        v[out++] = v[i];
    }
    v.resize(out);
    v.shrink_to_fit();
}

// Words whose initial h is "aspiré" (le héros, la honte): never elided. Matched on folded prefix.
constexpr const char* kAspiratedH[] = {
    "hach", "haie", "haill", "hain", "hair", "hais", "hait", "hall", "halt", "hamac", "hameau",
    "hamburg", "hamster", "hanch", "handi", "hangar", "hant", "happ", "harcel", "hardi", "hareng",
    "haricot", "harnais", "harp", "hasard", "hate", "hatif", "hauss", "haut", "havre", "henni",
    "heriss", "hernie", "heron", "heros", "hetre", "heurt", "hibou", "hideu", "hierarch", "hippie",
    "hiss", "hoch", "hockey", "holland", "homard", "hongr", "hont", "hoquet", "horde", "hors",
    "hotdog", "hotte", "houblon", "houle", "housse", "hublot", "huee", "huer", "huit", "hurl", "hutte",
};
constexpr const char* kNeverElided[] = {"onze", "onzieme", "oui", "ouistiti", "ouate"};

void appendFoldedCodepoint(uint32_t cp, std::string& out) {
    if (cp >= 'a' && cp <= 'z') {
        out.push_back(static_cast<char>(cp));
        return;
    }
    if (cp >= 'A' && cp <= 'Z') {
        out.push_back(static_cast<char>(cp - 'A' + 'a'));
        return;
    }
    switch (cp) {
        case 0x00E0: case 0x00E1: case 0x00E2: case 0x00E3: case 0x00E4: case 0x00E5:
        case 0x00C0: case 0x00C1: case 0x00C2: case 0x00C3: case 0x00C4: case 0x00C5:
            out.push_back('a'); break;
        case 0x00E6: case 0x00C6:
            out.append("ae"); break;
        case 0x00E7: case 0x00C7:
            out.push_back('c'); break;
        case 0x00E8: case 0x00E9: case 0x00EA: case 0x00EB:
        case 0x00C8: case 0x00C9: case 0x00CA: case 0x00CB:
            out.push_back('e'); break;
        case 0x00EC: case 0x00ED: case 0x00EE: case 0x00EF:
        case 0x00CC: case 0x00CD: case 0x00CE: case 0x00CF:
            out.push_back('i'); break;
        case 0x00F1: case 0x00D1:
            out.push_back('n'); break;
        case 0x00F2: case 0x00F3: case 0x00F4: case 0x00F5: case 0x00F6:
        case 0x00D2: case 0x00D3: case 0x00D4: case 0x00D5: case 0x00D6:
            out.push_back('o'); break;
        case 0x0153: case 0x0152:
            out.append("oe"); break;
        case 0x00DF: case 0x1E9E:
            out.append("ss"); break;
        case 0x00F9: case 0x00FA: case 0x00FB: case 0x00FC:
        case 0x00D9: case 0x00DA: case 0x00DB: case 0x00DC:
            out.push_back('u'); break;
        case 0x00FD: case 0x00FF: case 0x00DD:
            out.push_back('y'); break;
        default: {
            // Arabic: one key per letter of the keyboard. Hamza seats on alif (أ إ آ ٱ) are the
            // alif key, like accents; ئ is typed from ى. Harakat, shadda, sukun and tatweel are
            // not part of the gesture (dropped, like apostrophes).
            int k = -1;
            switch (cp) {
                case 0x0627: case 0x0623: case 0x0625: case 0x0622: case 0x0671: k = 26; break;  // ا
                case 0x0628: case 0x067E: k = 27; break;  // ب (پ)
                case 0x062A: k = 28; break;  // ت
                case 0x062B: k = 29; break;  // ث
                case 0x062C: case 0x0686: k = 30; break;  // ج (چ)
                case 0x062D: k = 31; break;  // ح
                case 0x062E: k = 32; break;  // خ
                case 0x062F: k = 33; break;  // د
                case 0x0630: k = 34; break;  // ذ
                case 0x0631: k = 35; break;  // ر
                case 0x0632: k = 36; break;  // ز
                case 0x0633: k = 37; break;  // س
                case 0x0634: k = 38; break;  // ش
                case 0x0635: k = 39; break;  // ص
                case 0x0636: k = 40; break;  // ض
                case 0x0637: k = 41; break;  // ط
                case 0x0638: k = 42; break;  // ظ
                case 0x0639: k = 43; break;  // ع
                case 0x063A: k = 44; break;  // غ
                case 0x0641: case 0x06A4: case 0x06A8: k = 45; break;  // ف (ڤ ڨ)
                case 0x0642: k = 46; break;  // ق
                case 0x0643: case 0x06A9: case 0x06AF: k = 47; break;  // ك (ک گ)
                case 0x0644: k = 48; break;  // ل
                case 0x0645: k = 49; break;  // م
                case 0x0646: k = 50; break;  // ن
                case 0x0647: k = 51; break;  // ه
                case 0x0648: k = 52; break;  // و
                case 0x064A: case 0x06CC: k = 53; break;  // ي (ی)
                case 0x0629: k = 54; break;  // ة
                case 0x0649: case 0x0626: k = 55; break;  // ى, ئ
                case 0x0621: k = 56; break;  // ء
                case 0x0624: k = 57; break;  // ؤ
                default: break;  // apostrophes, hyphens, harakat and other symbols
            }
            if (k >= 0) out.push_back(DtwDecoder::keyChar(k));
            break;
        }
            break;  // apostrophes, hyphens and other symbols are not part of the gesture
    }
}

uint16_t parseClitics(const char* s, const char* e) {
    uint16_t mask = 0;
    for (; s < e; ++s) {
        switch (*s) {
            case 'l': mask |= kL; break;
            case 'd': mask |= kD; break;
            case 'j': mask |= kJ; break;
            case 'n': mask |= kN; break;
            case 's': mask |= kS; break;
            case 'm': mask |= kM; break;
            case 't': mask |= kT; break;
            case 'q': mask |= kQu; break;
            case 'w': mask |= kAnd; break;
            case 'a': mask |= kArticle; break;
            case 'b': mask |= kPrep; break;
            case 'f': mask |= kFuture; break;
            default: break;
        }
    }
    return mask;
}

bool startsWith(const std::string& s, const char* prefix) {
    const size_t n = std::strlen(prefix);
    return s.size() >= n && s.compare(0, n, prefix) == 0;
}
} // namespace

uint64_t DtwDecoder::hashWord(const std::string& w, uint64_t seed) {
    uint64_t h = seed;
    auto mix = [&h](uint8_t b) {
        h ^= b;
        h *= 1099511628211ULL;
    };
    const size_t n = w.size();
    for (size_t i = 0; i < n; ++i) {
        uint8_t b = static_cast<uint8_t>(w[i]);
        if (b >= 'A' && b <= 'Z') {
            mix(static_cast<uint8_t>(b + 32));
        } else if (b == 0xC3 && i + 1 < n) {
            uint8_t c = static_cast<uint8_t>(w[i + 1]);
            if (c >= 0x80 && c <= 0x9E && c != 0x97) c = static_cast<uint8_t>(c + 0x20);  // À..Þ -> à..þ
            mix(b);
            mix(c);
            ++i;
        } else if (b == 0xC5 && i + 1 < n && static_cast<uint8_t>(w[i + 1]) == 0x92) {  // Œ -> œ
            mix(0xC5);
            mix(0x93);
            ++i;
        } else if (b == 0xE2 && i + 2 < n && static_cast<uint8_t>(w[i + 1]) == 0x80 &&
                   static_cast<uint8_t>(w[i + 2]) == 0x99) {  // ’ -> '
            mix('\'');
            i += 2;
        } else {
            mix(b);
        }
    }
    return h;
}

std::string DtwDecoder::foldToAsciiTraceKey(const std::string& utf8_word) {
    std::string out;
    out.reserve(utf8_word.size());
    const size_t n = utf8_word.size();
    for (size_t i = 0; i < n;) {
        const uint8_t b = static_cast<uint8_t>(utf8_word[i]);
        uint32_t cp = 0;
        if (b < 0x80) {
            cp = b;
            i += 1;
        } else if ((b & 0xE0) == 0xC0 && i + 1 < n) {
            cp = ((b & 0x1F) << 6) | (static_cast<uint8_t>(utf8_word[i + 1]) & 0x3F);
            i += 2;
        } else if ((b & 0xF0) == 0xE0 && i + 2 < n) {
            cp = ((b & 0x0F) << 12) |
                 ((static_cast<uint8_t>(utf8_word[i + 1]) & 0x3F) << 6) |
                 (static_cast<uint8_t>(utf8_word[i + 2]) & 0x3F);
            i += 3;
        } else if ((b & 0xF8) == 0xF0 && i + 3 < n) {
            i += 4;  // 4-byte sequences (emoji...) are never letters
            continue;
        } else {
            i += 1;
            continue;
        }
        appendFoldedCodepoint(cp, out);
    }
    return out;
}

bool DtwDecoder::isElidableFrench(const std::string& word, const std::string& tk) {
    if (tk.size() < 2 || word.find('\'') != std::string::npos) {
        return false;
    }
    // "œ" starts with o, "â/é/î..." fold to vowels. 'y' words take "le" (yaourt, yoga...).
    const char c = tk[0];
    const bool vowel = c == 'a' || c == 'e' || c == 'i' || c == 'o' || c == 'u';
    if (!vowel && c != 'h') {
        return false;
    }
    if (c == 'h') {
        for (const char* p : kAspiratedH) {
            if (startsWith(tk, p)) return false;
        }
    }
    for (const char* p : kNeverElided) {
        if (tk == p) return false;
    }
    return true;
}

void DtwDecoder::loadTsvUtf8(const char* data, size_t len, const std::vector<std::string>& custom_words) {
    clearDictionary();
    lexicon_.reserve(450000);

    bool french = false;
    bool arabic = false;
    bool in_bigrams = false;
    bool in_classes = false;
    // Bigram targets are resolved to display strings at the end; keep them until then.
    std::vector<std::string> pending_targets;
    size_t pos = 0;
    while (pos < len) {
        size_t line_end = pos;
        size_t tab_pos = std::string::npos;
        while (line_end < len && data[line_end] != '\n') {
            if (data[line_end] == '\t' && tab_pos == std::string::npos) {
                tab_pos = line_end;
            }
            ++line_end;
        }
        size_t content_end = line_end;
        if (content_end > pos && data[content_end - 1] == '\r') {
            --content_end;
        }
        if (data[pos] == '#' && (pos + 1 >= content_end || data[pos + 1] != '\t')) {
            // Directives: "#lang\t<code>", "#bigrams"
            const std::string directive(data + pos, (tab_pos != std::string::npos && tab_pos < content_end
                                                         ? tab_pos : content_end) - pos);
            if (directive == "#lang" && tab_pos != std::string::npos && tab_pos < content_end) {
                const std::string code(data + tab_pos + 1, content_end - tab_pos - 1);
                french = code == "fr";
                arabic = code == "ar";
                any_french_ = any_french_ || french;
                in_bigrams = false;
                in_classes = false;
            } else if (directive == "#bigrams") {
                in_bigrams = true;
                in_classes = false;
            } else if (directive.compare(0, 8, "#classes") == 0) {
                in_classes = true;
                in_bigrams = false;
            }
        } else if (in_classes) {
            parseClassLine(data + pos, data + content_end);
        } else if (in_bigrams && tab_pos != std::string::npos && tab_pos > pos && tab_pos < content_end) {
            const char* second = data + tab_pos + 1;
            const char* tab2 = static_cast<const char*>(
                    std::memchr(second, '\t', static_cast<size_t>(data + content_end - second)));
            if (tab2 != nullptr) {
                const std::string prev(data + pos, tab_pos - pos);
                std::string word(second, static_cast<size_t>(tab2 - second));
                const float w = std::strtof(tab2 + 1, nullptr);
                bigrams_.push_back(Bigram{hashWord(prev), hashWord(word), w,
                                          -2 - static_cast<int32_t>(pending_targets.size())});
                pending_targets.push_back(std::move(word));
            }
        } else if (tab_pos != std::string::npos && tab_pos > pos && tab_pos < content_end) {
            std::string word(data + pos, tab_pos - pos);
            float weight = 0.2f;
            const char* w_start = data + tab_pos + 1;
            char* w_end = nullptr;
            const float parsed = std::strtof(w_start, &w_end);
            if (w_end != w_start) {
                weight = parsed;
            }
            uint16_t accepts = 0;
            const char* third = static_cast<const char*>(
                    std::memchr(w_start, '\t', static_cast<size_t>(data + content_end - w_start)));
            if ((french || arabic) && third != nullptr) {
                accepts = parseClitics(third + 1, data + content_end);
            }
            std::string tk = foldToAsciiTraceKey(word);
            if (tk.size() >= 2 && tk.size() <= kMaxKeyLen) {
                if (french && accepts && !isElidableFrench(word, tk)) accepts = 0;
                lexicon_.push_back(LexiconEntry{std::move(word), std::move(tk), weight, accepts});
            }
        }
        pos = line_end + 1;
    }

    lexicon_.shrink_to_fit();
    class_shares_.shrink_to_fit();
    sortByHash(word_cls_);
    sortByHash(prev_cls_);
    for (auto& e : lexicon_) {
        e.hash = hashWord(e.word);
        if (const WordClasses* c = findHash(word_cls_, e.hash)) {
            e.cls = c->offset;
            e.cls_n = static_cast<uint8_t>(c->count);
        }
    }
    by_hash_.resize(lexicon_.size());
    for (size_t i = 0; i < by_hash_.size(); ++i) by_hash_[i] = static_cast<int32_t>(i);
    std::sort(by_hash_.begin(), by_hash_.end(), [this](int32_t a, int32_t b) {
        const uint64_t ha = lexicon_[a].hash, hb = lexicon_[b].hash;
        return ha != hb ? ha < hb : a < b;
    });

    // Resolve bigram targets: lexicon entry when the word exists, else keep the string (j'ai...).
    base_count_ = lexicon_.size();
    for (auto& b : bigrams_) {
        const int entry = findHashed(b.word);
        if (entry >= 0) {
            b.entry = entry;
        } else {
            extra_words_.push_back(std::move(pending_targets[static_cast<size_t>(-2 - b.entry)]));
            b.entry = -2 - static_cast<int32_t>(extra_words_.size() - 1);
        }
    }
    finishBigrams();
    finishDictionary();
    setCustomWords(custom_words);
}

void DtwDecoder::clearDictionary() {
    ++lex_gen_;
    lexicon_.clear();
    base_count_ = 0;
    brief_.clear();
    by_hash_.clear();
    extra_hash_.clear();
    bigrams_.clear();
    extra_words_.clear();
    ctx_ = Range{};
    gram_ = GramCtx{};
    class_shares_.clear();
    word_cls_.clear();
    prev_cls_.clear();
    has_backoff_.fill(false);
    any_french_ = false;
    for (auto& b : buckets_) b.clear();
    for (auto& fc : first_char_index_) fc.clear();
    for (auto& el : elidable_by_last_) el.clear();
}

void DtwDecoder::finishDictionary() {
    base_count_ = lexicon_.size();
    brief_.reserve(base_count_ + 64);
    for (size_t i = 0; i < base_count_; ++i) indexEntry(static_cast<int>(i));
    for (const auto& b : bigrams_) {
        if (b.entry <= -2) extra_hash_.push_back(b.word);
    }
    std::sort(extra_hash_.begin(), extra_hash_.end());
    extra_hash_.erase(std::unique(extra_hash_.begin(), extra_hash_.end()), extra_hash_.end());
    extra_hash_.shrink_to_fit();
}

void DtwDecoder::setCustomWords(const std::vector<std::string>& words) {
    ++lex_gen_;
    // Their indices are the highest: at the end of every list they are in.
    const int first = static_cast<int>(base_count_);
    auto drop = [first](std::vector<int>& v) {
        while (!v.empty() && v.back() >= first) v.pop_back();
    };
    for (size_t i = base_count_; i < lexicon_.size(); ++i) {
        const int f = keyOf(lexicon_[i].trace_key.front());
        const int l = keyOf(lexicon_[i].trace_key.back());
        if (f < 0 || l < 0) continue;
        drop(buckets_[f * kKeys + l]);
        drop(first_char_index_[f]);
        drop(elidable_by_last_[l]);
    }
    lexicon_.resize(base_count_);
    brief_.resize(base_count_);
    for (const auto& cw : words) {
        std::string tk = foldToAsciiTraceKey(cw);
        if (tk.size() < 2 || tk.size() > kMaxKeyLen) continue;
        LexiconEntry e;
        e.word = cw;
        if (keyOf(tk.front()) >= 26) e.elidable = kAnd | kPrep;  // an Arabic name: وأحمد، لأحمد
        else if (any_french_ && isElidableFrench(cw, tk)) e.elidable = kL | kD;
        e.trace_key = std::move(tk);
        e.freq_weight = 1.15f;  // a strong prior
        e.hash = hashWord(cw);
        if (const WordClasses* c = findHash(word_cls_, e.hash)) {
            e.cls = c->offset;
            e.cls_n = static_cast<uint8_t>(c->count);
        }
        lexicon_.push_back(std::move(e));
        indexEntry(static_cast<int>(lexicon_.size() - 1));
    }
}

void DtwDecoder::swapDictionary(DtwDecoder& o) {
    std::swap(lexicon_, o.lexicon_);
    std::swap(base_count_, o.base_count_);
    std::swap(brief_, o.brief_);
    std::swap(by_hash_, o.by_hash_);
    std::swap(extra_hash_, o.extra_hash_);
    std::swap(any_french_, o.any_french_);
    std::swap(buckets_, o.buckets_);
    std::swap(first_char_index_, o.first_char_index_);
    std::swap(elidable_by_last_, o.elidable_by_last_);
    std::swap(bigrams_, o.bigrams_);
    std::swap(extra_words_, o.extra_words_);
    std::swap(class_shares_, o.class_shares_);
    std::swap(word_cls_, o.word_cls_);
    std::swap(prev_cls_, o.prev_cls_);
    std::swap(class_backoff_, o.class_backoff_);
    std::swap(has_backoff_, o.has_backoff_);
    ++lex_gen_;
    ++o.lex_gen_;
    ctx_ = o.ctx_ = Range{};
    gram_ = o.gram_ = GramCtx{};
}

void DtwDecoder::finishBigrams() {
    std::sort(bigrams_.begin(), bigrams_.end(), [](const Bigram& a, const Bigram& b) {
        return a.prev != b.prev ? a.prev < b.prev : a.word < b.word;
    });
    // Same pair from two dictionaries (FR + EN): keep the strongest.
    size_t out = 0;
    for (size_t i = 0; i < bigrams_.size(); ++i) {
        if (out > 0 && bigrams_[out - 1].prev == bigrams_[i].prev && bigrams_[out - 1].word == bigrams_[i].word) {
            if (bigrams_[i].weight > bigrams_[out - 1].weight) bigrams_[out - 1] = bigrams_[i];
            continue;
        }
        bigrams_[out++] = bigrams_[i];
    }
    bigrams_.resize(out);
    bigrams_.shrink_to_fit();
}

namespace {

void splitContext(const std::string& context, std::string& prev2, std::string& prev1) {
    const size_t tab = context.find('\t');
    if (tab == std::string::npos) {
        prev2.clear();
        prev1 = context;
    } else {
        prev2 = context.substr(0, tab);
        prev1 = context.substr(tab + 1);
    }
}

void updateNextList(std::unordered_map<uint64_t, std::vector<DtwDecoder::UserNextEntry>>& index,
                    uint64_t ctx_key, uint64_t w_hash, const std::string& word, float bonus) {
    auto it = index.find(ctx_key);
    if (bonus == 0.0f) {
        if (it == index.end()) return;
        auto& vec = it->second;
        for (size_t i = 0; i < vec.size(); ++i) {
            if (vec[i].word_hash == w_hash) {
                vec.erase(vec.begin() + static_cast<std::ptrdiff_t>(i));
                break;
            }
        }
        if (vec.empty()) index.erase(it);
        return;
    }
    auto& vec = index[ctx_key];
    for (auto& e : vec) {
        if (e.word_hash == w_hash) {
            e.word = word;
            e.bonus = bonus;
            return;
        }
    }
    vec.push_back(DtwDecoder::UserNextEntry{w_hash, word, bonus});
}

}  // namespace

void DtwDecoder::setUserBonus(const std::string& prev, const std::string& word, float bonus) {
    if (word.empty()) return;
    const uint64_t w = hashWord(word);
    if (prev.empty()) {
        if (bonus == 0.0f) user_word_.erase(w);
        else user_word_[w] = bonus;
        return;
    }
    std::string prev2, prev1;
    splitContext(prev, prev2, prev1);
    if (prev2.empty()) {
        const uint64_t p1 = hashWord(prev1);
        const uint64_t key = pairKey(p1, w);
        if (bonus == 0.0f) user_pair_.erase(key);
        else user_pair_[key] = bonus;
        updateNextList(user_next_by_prev_, p1, w, word, bonus);
    } else {
        const uint64_t p2 = hashWord(prev2);
        const uint64_t p1 = hashWord(prev1);
        const uint64_t tkey = trigramKey(p2, p1, w);
        if (bonus == 0.0f) user_trigram_.erase(tkey);
        else user_trigram_[tkey] = bonus;
        updateNextList(user_next_by_trigram_, pairKey(p2, p1), w, word, bonus);
    }
}

int DtwDecoder::zoneFor(float x, float y) const {
    float min_x = 1e9f, max_x = -1e9f, min_y = 1e9f, max_y = -1e9f;
    for (int k = 0; k < kKeys; ++k) {
        if (!has_key_[k]) continue;
        min_x = std::min(min_x, key_x_[k]);
        max_x = std::max(max_x, key_x_[k]);
        min_y = std::min(min_y, key_y_[k]);
        max_y = std::max(max_y, key_y_[k]);
    }
    if (max_x <= min_x || max_y <= min_y) return 0;
    const int col = std::max(0, std::min(2, static_cast<int>(3.0f * (x - min_x) / (max_x - min_x + 1.0f))));
    const int row = y < (min_y + max_y) * 0.5f ? 0 : 1;
    return row * 3 + col;
}

void DtwDecoder::updateZoneBias(float raw_x, float raw_y, int key_idx) {
    const float max_step = 0.35f;
    const float dx = std::max(-max_step, std::min(max_step, (key_x_[key_idx] - raw_x) / key_width_px_));
    const float dy = std::max(-max_step, std::min(max_step, (key_y_[key_idx] - raw_y) / key_width_px_));
    const int z = zoneFor(key_x_[key_idx], key_y_[key_idx]);
    const float alpha = 0.08f;
    bias_x_[z] = std::max(-kMaxBias, std::min(kMaxBias, bias_x_[z] * (1.0f - alpha) + dx * alpha));
    bias_y_[z] = std::max(-kMaxBias, std::min(kMaxBias, bias_y_[z] * (1.0f - alpha) + dy * alpha));
    if (bias_n_[z] < 1000) bias_n_[z]++;
}

void DtwDecoder::extractPivots() {
    pivot_count_ = 0;
    const int step = 3;
    if (n_ < step * 2 + 3 || key_width_px_ <= 1.0f) return;
    const float min_seg_sq = (0.35f * key_width_px_) * (0.35f * key_width_px_);
    int last_i = -step;
    for (int i = step; i + step < n_; ++i) {
        const float vx1 = trace_x_[i] - trace_x_[i - step];
        const float vy1 = trace_y_[i] - trace_y_[i - step];
        const float vx2 = trace_x_[i + step] - trace_x_[i];
        const float vy2 = trace_y_[i + step] - trace_y_[i];
        const float n1 = vx1 * vx1 + vy1 * vy1;
        const float n2 = vx2 * vx2 + vy2 * vy2;
        if (n1 < min_seg_sq || n2 < min_seg_sq) continue;
        const float cos_a = (vx1 * vx2 + vy1 * vy2) / std::sqrt(n1 * n2);
        if (cos_a < 0.65f && (i - last_i) >= step) {
            pivot_x_[pivot_count_] = trace_x_[i];
            pivot_y_[pivot_count_] = trace_y_[i];
            ++pivot_count_;
            last_i = i;
            if (pivot_count_ == kMaxPivots) break;
        }
    }
}

float DtwDecoder::pivotPenalty(int len, float norm_scale) const {
    if (pivot_count_ == 0 || len < 4) return 0.0f;
    float pen = 0.0f;
    int start_c = 1;
    const float thresh = 0.85f * norm_scale;
    const float thresh_sq = thresh * thresh;
    for (int p = 0; p < pivot_count_; ++p) {
        float best_d2 = 1e9f;
        int best_c = start_c;
        for (int c = start_c; c <= len - 2; ++c) {
            const float dx = pivot_x_[p] - raw_word_x_[c];
            const float dy = pivot_y_[p] - raw_word_y_[c];
            const float d2 = dx * dx + dy * dy;
            if (d2 < best_d2) {
                best_d2 = d2;
                best_c = c;
            }
        }
        if (best_d2 > thresh_sq) {
            const float excess = (std::sqrt(best_d2) - thresh) / norm_scale;
            pen += 0.18f * excess;
        } else {
            start_c = best_c;
        }
    }
    return pen;
}

bool DtwDecoder::isBlockedWord(uint64_t word_hash) const {
    auto it = user_word_.find(word_hash);
    return it != user_word_.end() && it->second <= -50.0f;
}

float DtwDecoder::userBonus(uint64_t word_hash, uint64_t ctx_hash, uint64_t ctx2_hash) const {
    if (user_word_.empty() && user_pair_.empty() && user_trigram_.empty()) return 0.0f;
    float b = 0.0f;
    auto it = user_word_.find(word_hash);
    if (it != user_word_.end()) b += it->second;
    if (ctx_hash != 0) {
        auto jt = user_pair_.find(pairKey(ctx_hash, word_hash));
        if (jt != user_pair_.end()) b += jt->second;
        if (ctx2_hash != 0) {
            auto kt = user_trigram_.find(trigramKey(ctx2_hash, ctx_hash, word_hash));
            if (kt != user_trigram_.end()) b += kt->second;
        }
    }
    return b * tuning.user;
}

DtwDecoder::Range DtwDecoder::contextRange(const std::string& context) const {
    Range r;
    if (bigrams_.empty()) return r;
    const uint64_t h = hashWord(context.empty() ? std::string("<s>") : context);
    auto lo = std::lower_bound(bigrams_.begin(), bigrams_.end(), h,
                               [](const Bigram& b, uint64_t v) { return b.prev < v; });
    auto hi = std::upper_bound(lo, bigrams_.end(), h,
                               [](uint64_t v, const Bigram& b) { return v < b.prev; });
    r.lo = static_cast<size_t>(lo - bigrams_.begin());
    r.hi = static_cast<size_t>(hi - bigrams_.begin());
    return r;
}

float DtwDecoder::languageWeight(const Range& ctx, uint64_t word_hash, float base, float grammar) const {
    if (ctx.empty()) return base + grammar * tuning.grammar;
    auto first = bigrams_.begin() + static_cast<std::ptrdiff_t>(ctx.lo);
    auto last = bigrams_.begin() + static_cast<std::ptrdiff_t>(ctx.hi);
    auto it = std::lower_bound(first, last, word_hash,
                               [](const Bigram& b, uint64_t v) { return b.word < v; });
    if (it != last && it->word == word_hash) {
        return std::max(base, it->weight * (arabic_layout_ ? tuning.context_ar : tuning.context)) + grammar * tuning.grammar_hit;
    }
    return base + tuning.unseen + grammar * tuning.grammar;
}

void DtwDecoder::parseClassLine(const char* p, const char* end) {
    // "w\tword\tk:share,..." | "p\tprev\tv0,...,v14" | "c\tk\tv0,...,v14"
    if (end - p < 4 || p[1] != '\t') return;
    const char kind = p[0];
    const char* name = p + 2;
    const char* tab = static_cast<const char*>(std::memchr(name, '\t', static_cast<size_t>(end - name)));
    if (tab == nullptr) return;
    const char* q = tab + 1;
    if (kind == 'w') {
        const uint64_t h = hashWord(std::string(name, static_cast<size_t>(tab - name)));
        const int32_t off = static_cast<int32_t>(class_shares_.size());
        uint8_t n = 0;
        while (q < end) {
            char* e = nullptr;
            const long k = std::strtol(q, &e, 10);
            if (e == q || e >= end || *e != ':') break;
            const float share = std::strtof(e + 1, &e);
            if (k >= 0 && k < kClasses) {
                class_shares_.push_back(ClassShare{static_cast<uint8_t>(k), share});
                ++n;
            }
            q = e;
            while (q < end && *q != ',') ++q;
            if (q < end) ++q;
        }
        if (n > 0) word_cls_.push_back(WordClasses{h, off, n});
        return;
    }
    std::array<int8_t, 16> v{};
    for (int i = 0; i < kClasses && q < end; ++i) {
        char* e = nullptr;
        v[i] = static_cast<int8_t>(std::strtol(q, &e, 10));
        q = e;
        if (q < end && *q == ',') ++q;
    }
    if (kind == 'p') {
        prev_cls_.push_back(PrevClasses{hashWord(std::string(name, static_cast<size_t>(tab - name))), v});
    } else if (kind == 'c') {
        const int k = std::atoi(name);
        if (k >= 0 && k < kClasses) {
            std::copy_n(v.begin(), kClasses, class_backoff_[k].begin());
            has_backoff_[k] = true;
        }
    }
}

DtwDecoder::GramCtx DtwDecoder::grammarContext(const std::string& context) const {
    GramCtx g;
    if (tuning.grammar == 0.0f && tuning.grammar_hit == 0.0f) return g;
    const uint64_t h = hashWord(context.empty() ? std::string("<s>") : context);
    if (const PrevClasses* p = findHash(prev_cls_, h)) {
        for (int k = 0; k < kClasses; ++k) g.ratio[k] = std::pow(10.0f, p->ratio[k] * 0.1f);
        g.on = true;
        return g;
    }
    // Unknown pair source: back off on the classes of the previous word ("conjugués" -> plural participle).
    const WordClasses* wt = findHash(word_cls_, h);
    if (wt == nullptr) return g;
    float total = 0.0f;
    for (int i = 0; i < wt->count; ++i) {
        const auto& cs = class_shares_[static_cast<size_t>(wt->offset + i)];
        if (!has_backoff_[cs.first]) continue;
        total += cs.second;
        for (int k = 0; k < kClasses; ++k) {
            g.ratio[k] += cs.second * std::pow(10.0f, class_backoff_[cs.first][k] * 0.1f);
        }
    }
    if (total <= 0.0f) return g;
    for (auto& r : g.ratio) r /= total;
    g.on = true;
    return g;
}

float DtwDecoder::grammarScore(const GramCtx& g, const LexiconEntry& entry) const {
    if (!g.on) return 0.0f;
    float m = 0.0f;
    if (entry.cls < 0) {
        m = g.ratio[kClasses - 1];  // "other"
    } else {
        for (int i = 0; i < entry.cls_n; ++i) {
            const auto& cs = class_shares_[static_cast<size_t>(entry.cls + i)];
            m += cs.second * g.ratio[cs.first];
        }
    }
    if (m <= 0.0f) return 0.0f;
    return std::max(-1.5f, std::min(1.0f, std::log10(m)));
}

void DtwDecoder::indexEntry(int i) {
    const LexiconEntry& e = lexicon_[i];
    const std::string& tk = e.trace_key;
    brief_.push_back(Brief{tk[0], tk[1], static_cast<uint8_t>(tk.size())});
    const int f = keyOf(tk.front());
    const int l = keyOf(tk.back());
    if (f < 0 || l < 0) return;
    buckets_[f * kKeys + l].push_back(i);
    first_char_index_[f].push_back(i);
    if (e.elidable) elidable_by_last_[l].push_back(i);
}

void DtwDecoder::updateLayout(const float* key_x, const float* key_y, const bool* has_key, float key_width_px,
                              int n) {
    for (int i = 0; i < kKeys; ++i) {
        const bool in = i < n;
        key_x_[i] = in ? key_x[i] : 0.0f;
        key_y_[i] = in ? key_y[i] : 0.0f;
        has_key_[i] = in && has_key[i];
    }
    arabic_layout_ = has_key_[26];  // alif
    key_width_px_ = key_width_px > 1.0f ? key_width_px : 100.0f;
}

void DtwDecoder::findNearestKeys(float x, float y, int* out_keys, float* out_dist_sq, int& out_count,
                                 float max_dist_sq, int max_keys) const {
    out_count = 0;
    for (int k = 0; k < kKeys; ++k) {
        if (!has_key_[k]) continue;
        const float d2 = distSq(x, y, key_x_[k], key_y_[k]);
        if (d2 > max_dist_sq) continue;

        int pos = out_count;
        while (pos > 0 && out_dist_sq[pos - 1] > d2) {
            if (pos < max_keys) {
                out_dist_sq[pos] = out_dist_sq[pos - 1];
                out_keys[pos] = out_keys[pos - 1];
            }
            --pos;
        }
        if (pos < max_keys) {
            out_dist_sq[pos] = d2;
            out_keys[pos] = k;
            if (out_count < max_keys) ++out_count;
        }
    }
}

std::string DtwDecoder::displayWord(const Scored& s) const {
    if (s.clitic < 0) {
        return lexicon_[s.entry].word;
    }
    return clitics()[s.clitic].display + lexicon_[s.entry].word;
}

void DtwDecoder::scoreCandidate(int entry_idx, int clitic_idx, int point_count,
                                const float* raw_x, const float* raw_y,
                                float start_pen, float end_pen, float trace_path_len,
                                int max_results, std::vector<Scored>& scored) {
    const LexiconEntry& entry = lexicon_[entry_idx];
    const float norm_scale = key_width_px_;
    const float unigram = clitic_idx >= 0
            ? joinedWeight(clitics()[clitic_idx], entry.freq_weight, tuning.elision)
            : entry.freq_weight;
    const uint64_t word_hash = clitic_idx >= 0 ? hashElided(clitic_idx, entry.word) : entry.hash;
    if (isBlockedWord(word_hash) || (clitic_idx >= 0 && isBlockedWord(entry.hash))) {
        return;
    }
    // Grammar: plain words only (an elided form already says what it is: j'aime is a verb).
    const float gram = clitic_idx < 0 ? grammarScore(gram_, entry) : 0.0f;
    const float freq = languageWeight(ctx_, word_hash, unigram, gram) + userBonus(word_hash, ctx_hash_, ctx2_hash_)
                       + memoryBonus(word_hash);
    const float freq_bonus = freq * (arabic_layout_ ? tuning.freq_ar : tuning.freq);
#ifdef GLISS_DEBUG
    const bool dbg = debugWord((clitic_idx >= 0 ? std::string(clitics()[clitic_idx].display) : std::string()) + entry.word);
    const bool full = !dbg && static_cast<int>(scored.size()) == max_results;
#else
    const bool full = static_cast<int>(scored.size()) == max_results;
#endif

    // Optimistic bound before building any geometry (a shrunk template can bring the ends closer).
    const float ends_lb = tuning.shrink_min < 1.0f ? 0.0f : start_pen + end_pen;
    if (full && ends_lb - freq_bonus >= scored.back().cost) {
        return;
    }

    // Key sequence: clitic letters (if any) + the word's trace key.
    const std::string& tk = entry.trace_key;
    const std::string* prefix = clitic_idx >= 0 ? &clitics()[clitic_idx].keys : nullptr;
    const int prefix_len = prefix != nullptr ? static_cast<int>(prefix->size()) : 0;
    const int len = prefix_len + static_cast<int>(tk.size());
    if (len > kMaxKeyLen) {
        return;
    }
    float ideal_len = 0.0f;
    float min_x = kInf, max_x = -kInf, min_y = kInf, max_y = -kInf;
    for (int c = 0; c < len; ++c) {
        const char ch = c < prefix_len ? (*prefix)[c] : tk[c - prefix_len];
        const int ki = keyOf(ch);
        if (ki < 0 || !has_key_[ki]) {
            return;
        }
        raw_word_x_[c] = key_x_[ki];
        raw_word_y_[c] = key_y_[ki];
        min_x = std::min(min_x, raw_word_x_[c]);
        max_x = std::max(max_x, raw_word_x_[c]);
        min_y = std::min(min_y, raw_word_y_[c]);
        max_y = std::max(max_y, raw_word_y_[c]);
        if (c > 0) {
            const float dx = raw_word_x_[c] - raw_word_x_[c - 1];
            const float dy = raw_word_y_[c] - raw_word_y_[c - 1];
            ideal_len += std::sqrt(dx * dx + dy * dy);
        }
    }

    // Path-length pruning: skip words wildly longer/shorter than the gesture.
    const float len_diff = std::abs(trace_path_len - ideal_len);
    if (trace_path_len > norm_scale * 2.5f && len_diff > std::max(trace_path_len * 1.35f, norm_scale * 5.0f)) {
        return;
    }
    const float excess_len = std::max(0.0f, len_diff - norm_scale * 0.8f);
    const float len_pen = tuning.length * excess_len / (norm_scale * 4.0f);

    float temporal_pen = 0.0f;
    if (tuning.temporal > 0.0f && len > 2 && point_count > 2) {
        float sum_temp = 0.0f;
        for (int c = 1; c + 1 < len; ++c) {
            const float frac = static_cast<float>(c) / static_cast<float>(len - 1);
            const int ti = std::min(point_count - 1, static_cast<int>(frac * (point_count - 1) + 0.5f));
            const float tdx = (raw_x[ti] - raw_word_x_[c]) / norm_scale;
            const float tdy = (raw_y[ti] - raw_word_y_[c]) / norm_scale;
            sum_temp += std::sqrt(tdx * tdx + tdy * tdy);
        }
        temporal_pen = tuning.temporal * (sum_temp / static_cast<float>(len - 2));
    }

    const float worst = full ? scored.back().cost : kInf;
    // Drawing the word (resample) and the DTW are the costly part: most words are ruled out before,
    // when the trace is too far from the box around their keys. The margin covers rounding.
    auto tooFar = [&](float cutoff, float x0, float x1, float y0, float y1) {
        return cutoff < kInf * 0.5f && boxDistance(x0, x1, y0, y1, norm_scale) * 0.999f > cutoff;
    };
    bool drawn = false;
    auto draw = [&] {
        if (!drawn) resample(raw_word_x_.data(), raw_word_y_.data(), len, word_x_.data(), word_y_.data(), n_);
        drawn = true;
    };

    // 1) The word as drawn on the keys.
    const float piv_pen = pivotPenalty(len, norm_scale);
    float final_cost = kInf;
    {
        const float fixed = start_pen + end_pen + len_pen + temporal_pen + piv_pen - freq_bonus;
        const float cutoff = full ? worst - fixed : kInf;
        // (A negative bonus shrinks below: the cutoff is then no strict limit.)
        if (cutoff > 0.0f && (freq_bonus < 0.0f || !tooFar(cutoff, min_x, max_x, min_y, max_y))) {
            draw();
            const float dtw = computeDtw(norm_scale, cutoff);
            if (dtw < kInf * 0.5f) {
                // Adaptive Geometry x Language balance: when the trace matches key centres closely
                // (dtw < 0.30), attenuate unigram dominance so accurate traces aren't overridden.
                const float geom_clarity = dtw < 0.30f ? (0.82f + 0.18f * (dtw / 0.30f)) : 1.0f;
                final_cost = dtw + start_pen + end_pen + len_pen + temporal_pen + piv_pen - freq_bonus * geom_clarity;
            }
            GLISS_DBG("  %-12s keys: dtw=%.3f ends=%.3f+%.3f len=%.3f piv=%.3f freq=-%.3f -> %.3f\n",
                      entry.word.c_str(), dtw, start_pen, end_pen, len_pen, piv_pen, freq_bonus, final_cost);
        }
    }

    // 2) Undershoot: quick or short gestures stop before the first/last key centres. The template
    // may shrink toward its centre to the gesture's length (shape tolerance, as in SHARK2), at a
    // cost; a long word still doesn't fit a short flick (bounded shrink, remainder = length
    // mismatch). The better of 1) and 2) counts, so a well-drawn word never loses.
    if (tuning.shrink_min < 1.0f && ideal_len > norm_scale * 0.5f && trace_path_len < ideal_len * 0.9f) {
        const float shrink = std::max(tuning.shrink_min, trace_path_len / ideal_len);
        // Pivot on the chord first key -> last key, placed where the shrunk ends best match the
        // gesture's ends: a finger that starts on J and stops short of E shrinks "je" toward J.
        const float ax = raw_word_x_[0], ay = raw_word_y_[0];
        const float dx = raw_word_x_[len - 1] - ax, dy = raw_word_y_[len - 1] - ay;
        const float d2 = dx * dx + dy * dy;
        float cx, cy;
        if (tuning.shrink_pivot && d2 > norm_scale * norm_scale * 0.25f) {
            const float k = 1.0f - shrink;
            const float proj = dx * ((trace_x_[0] - ax) + (trace_x_[n_ - 1] - raw_word_x_[len - 1]))
                    + dy * ((trace_y_[0] - ay) + (trace_y_[n_ - 1] - raw_word_y_[len - 1]));
            const float t = std::min(1.0f, std::max(0.0f, 0.5f + proj / (2.0f * k * d2)));
            cx = ax + t * dx;
            cy = ay + t * dy;
        } else {  // the word ends where it starts: shrink around its centre
            draw();
            cx = 0.0f;
            cy = 0.0f;
            for (int i = 0; i < n_; ++i) { cx += word_x_[i]; cy += word_y_[i]; }
            cx /= static_cast<float>(n_);
            cy /= static_cast<float>(n_);
        }
        const float sx0 = cx + (ax - cx) * shrink, sy0 = cy + (ay - cy) * shrink;
        const float sx1 = cx + (raw_word_x_[len - 1] - cx) * shrink, sy1 = cy + (raw_word_y_[len - 1] - cy) * shrink;
        const float s_start = tuning.endpoint * std::sqrt(distSq(trace_x_[0], trace_y_[0], sx0, sy0)) / norm_scale;
        const float s_end = tuning.endpoint * std::sqrt(distSq(trace_x_[n_ - 1], trace_y_[n_ - 1], sx1, sy1)) / norm_scale;
        const float s_excess = std::max(0.0f, std::abs(trace_path_len - ideal_len * shrink) - norm_scale * 0.8f);
        const float fixed = s_start + s_end + tuning.length * s_excess / (norm_scale * 4.0f)
                + tuning.shrink_cost * (1.0f - shrink) + temporal_pen - freq_bonus;
        const float cutoff = std::min(worst, final_cost) - fixed;
        if (cutoff > 0.0f && !tooFar(cutoff, cx + (min_x - cx) * shrink, cx + (max_x - cx) * shrink,
                                     cy + (min_y - cy) * shrink, cy + (max_y - cy) * shrink)) {
            draw();
            for (int i = 0; i < n_; ++i) {
                word_x_[i] = cx + (word_x_[i] - cx) * shrink;
                word_y_[i] = cy + (word_y_[i] - cy) * shrink;
            }
            const float dtw = computeDtw(norm_scale, cutoff);
            if (dtw < kInf * 0.5f) final_cost = std::min(final_cost, dtw + fixed);
            GLISS_DBG("  %-12s shrink %.2f: dtw=%.3f ends=%.3f+%.3f -> %.3f\n", entry.word.c_str(), shrink, dtw, s_start,
                      s_end, dtw + fixed);
        }
    }

    // 3) Overshoot: a finger lifted while still moving ends past the last key, along the way it
    // was going ("pas" ending on D, "test" on Y); one that lands while already moving starts
    // before the first key. The word's ends extend along their own direction to meet the
    // gesture's, at a cost. Again only the better reading counts.
    if (tuning.overshoot_max > 0.0f && len >= 2) {
        const float max_ext = tuning.overshoot_max * norm_scale;
        auto extension = [&](int end, int step, float px, float py, float& ux, float& uy) {
            int k = end + step;  // nearest key on the word's path that isn't on the same spot
            while (k >= 0 && k < len && distSq(raw_word_x_[k], raw_word_y_[k], raw_word_x_[end], raw_word_y_[end]) < 1.0f) {
                k += step;
            }
            if (k < 0 || k >= len) return 0.0f;
            ux = raw_word_x_[end] - raw_word_x_[k];
            uy = raw_word_y_[end] - raw_word_y_[k];
            const float n = std::sqrt(ux * ux + uy * uy);
            ux /= n;
            uy /= n;
            const float proj = (px - raw_word_x_[end]) * ux + (py - raw_word_y_[end]) * uy;
            return std::min(max_ext, std::max(0.0f, proj));
        };
        float sux = 0, suy = 0, eux = 0, euy = 0;
        const float e_start = extension(0, 1, trace_x_[0], trace_y_[0], sux, suy);
        const float e_end = extension(len - 1, -1, trace_x_[n_ - 1], trace_y_[n_ - 1], eux, euy);
        if (e_start + e_end > norm_scale * 0.15f) {
            raw_word_x_[0] += sux * e_start;
            raw_word_y_[0] += suy * e_start;
            raw_word_x_[len - 1] += eux * e_end;
            raw_word_y_[len - 1] += euy * e_end;
            const float ox0 = raw_word_x_[0], oy0 = raw_word_y_[0];
            const float ox1 = raw_word_x_[len - 1], oy1 = raw_word_y_[len - 1];
            const float o_start = tuning.endpoint * std::sqrt(distSq(trace_x_[0], trace_y_[0], ox0, oy0)) / norm_scale;
            const float o_end = tuning.endpoint * std::sqrt(distSq(trace_x_[n_ - 1], trace_y_[n_ - 1], ox1, oy1)) / norm_scale;
            const float o_excess = std::max(0.0f, std::abs(trace_path_len - (ideal_len + e_start + e_end)) - norm_scale * 0.8f);
            const float fixed = o_start + o_end + tuning.length * o_excess / (norm_scale * 4.0f)
                    + tuning.overshoot_cost * (e_start + e_end) / norm_scale + temporal_pen - freq_bonus;
            const float cutoff = std::min(worst, final_cost) - fixed;
            if (cutoff > 0.0f && !tooFar(cutoff, std::min(min_x, std::min(ox0, ox1)), std::max(max_x, std::max(ox0, ox1)),
                                         std::min(min_y, std::min(oy0, oy1)), std::max(max_y, std::max(oy0, oy1)))) {
                resample(raw_word_x_.data(), raw_word_y_.data(), len, word_x_.data(), word_y_.data(), n_);
                const float dtw = computeDtw(norm_scale, cutoff);
                if (dtw < kInf * 0.5f) final_cost = std::min(final_cost, dtw + fixed);
                GLISS_DBG("  %-12s overshoot %.2f+%.2f: dtw=%.3f ends=%.3f+%.3f -> %.3f\n", entry.word.c_str(),
                          e_start / norm_scale, e_end / norm_scale, dtw, o_start, o_end, dtw + fixed);
            }
        }
    }
    if (final_cost >= worst || final_cost >= kInf * 0.5f) {
        return;
    }

    // An Arabic joined form the dictionary has: its own, measured frequency counts.
    if (clitic_idx >= 0 && clitics()[clitic_idx].arabic && findHashed(word_hash) >= 0) {
        return;
    }

    // De-duplicate by displayed text (same word can come from two lists or two key paths).
    const Scored cand{entry_idx, clitic_idx, final_cost};
    const std::string display = displayWord(cand);
    for (auto it = scored.begin(); it != scored.end(); ++it) {
        if (displayWord(*it) == display) {
            if (it->cost <= final_cost) {
                return;
            }
            scored.erase(it);
            break;
        }
    }
    auto pos = std::find_if(scored.begin(), scored.end(),
                            [final_cost](const Scored& r) { return r.cost > final_cost; });
    scored.insert(pos, cand);
    if (static_cast<int>(scored.size()) > max_results) {
        scored.pop_back();
    }
}

std::vector<CandidateResult> DtwDecoder::decode(const float* raw_x, const float* raw_y, int point_count, int max_results,
                                                const std::string& context) {
    std::vector<CandidateResult> out;
    if (point_count < 2 || lexicon_.empty() || max_results <= 0) {
        return out;
    }
    std::string prev2, prev1;
    splitContext(context, prev2, prev1);
    ctx_ = contextRange(prev1);
    ctx_hash_ = prev1.empty() ? 0 : hashWord(prev1);
    ctx2_hash_ = prev2.empty() ? 0 : hashWord(prev2);
    gram_ = grammarContext(prev1);

    n_ = std::max(8, std::min(tuning.samples, static_cast<int>(kMaxSamples)));
    resample(raw_x, raw_y, point_count, trace_x_.data(), trace_y_.data(), n_);
    for (int i = 0; i < n_; ++i) {
        const int z = zoneFor(trace_x_[i], trace_y_[i]);
        if (bias_n_[z] >= 5) {
            trace_x_[i] += bias_x_[z] * key_width_px_;
            trace_y_[i] += bias_y_[z] * key_width_px_;
        }
    }
    extractPivots();

    const float gate = key_width_px_ * 2.6f;
    const float gate_sq = gate * gate;
    const float norm_scale = key_width_px_;

    float trace_path_len = 0.0f;
    for (int i = 1; i < n_; ++i) {
        const float dx = trace_x_[i] - trace_x_[i - 1];
        const float dy = trace_y_[i] - trace_y_[i - 1];
        trace_path_len += std::sqrt(dx * dx + dy * dy);
    }

    int start_keys[kMaxEndKeys]{}, end_keys[kMaxEndKeys]{};
    float start_dsq[kMaxEndKeys]{}, end_dsq[kMaxEndKeys]{};
    const int max_start = std::max(1, std::min(tuning.start_keys, static_cast<int>(kMaxEndKeys)));
    const int max_end = std::max(1, std::min(tuning.end_keys, static_cast<int>(kMaxEndKeys)));
    int start_n = 0, end_n = 0;
    findNearestKeys(trace_x_[0], trace_y_[0], start_keys, start_dsq, start_n, gate_sq, max_start);
    findNearestKeys(trace_x_[n_ - 1], trace_y_[n_ - 1], end_keys, end_dsq, end_n, gate_sq, max_end);
    if (start_n == 0 || end_n == 0) {
        return out;
    }

    std::vector<Scored> scored;
    scored.reserve(static_cast<size_t>(max_results) + 1);

    // Remembered traces close to this one: their words get a bonus (memoryBonus).
    mem_hits_.clear();
    std::vector<int> mem_examples;
    if (!memory_.empty() && tuning.memory > 0.0f) {
        float norm[2 * kMemPts];
        if (normalizeTrace(raw_x, raw_y, point_count, norm)) {
            for (size_t i = 0; i < memory_.size(); ++i) {
                const TraceExample& e = memory_[i];
                const float d = traceDistance(norm, e.p.data());
                if (d >= tuning.memory_dist) continue;
                const float b = tuning.memory * (1.0f - d / tuning.memory_dist)
                                * std::min(1.0f, 0.5f + 0.25f * static_cast<float>(e.weight));
                bool found = false;
                for (auto& h : mem_hits_) {
                    if (h.first == e.hash) { h.second = std::max(h.second, b); found = true; }
                }
                if (!found) {
                    mem_hits_.emplace_back(e.hash, b);
                    mem_examples.push_back(static_cast<int>(i));
                }
            }
        }
    }

    for (int si = 0; si < start_n; ++si) {
        const int sk = start_keys[si];
        const float start_pen = tuning.endpoint * std::sqrt(start_dsq[si]) / norm_scale;
        for (int ei = 0; ei < end_n; ++ei) {
            const int ek = end_keys[ei];
            const float end_pen = tuning.endpoint * std::sqrt(end_dsq[ei]) / norm_scale;

            for (int entry_idx : buckets_[sk * kKeys + ek]) {
                scoreCandidate(entry_idx, -1, point_count, raw_x, raw_y,
                               start_pen, end_pen, trace_path_len, max_results, scored);
            }

            // Joined forms starting on this key: l'ami, qu'il, j'aime... والكتاب، سيكتبون...
            const auto& elidable = elidable_by_last_[ek];
            if (elidable.empty()) continue;
            for (int ci = 0; ci < static_cast<int>(clitics().size()); ++ci) {
                if (keyOf(clitics()[ci].keys[0]) != sk) continue;
                const uint16_t bit = clitics()[ci].bit;
                for (int entry_idx : elidable) {
                    if ((lexicon_[entry_idx].elidable & bit) == 0) continue;
                    scoreCandidate(entry_idx, ci, point_count, raw_x, raw_y,
                                   start_pen, end_pen, trace_path_len, max_results, scored);
                }
            }
        }
    }

    // Remembered words whose first or last key is not among the keys tried above (the finger
    // started or ended on a neighbour): scored too, with the real distance to their ends.
    for (int i : mem_examples) {
        TraceExample& e = memory_[static_cast<size_t>(i)];
        resolveExample(e);
        if (e.entry < 0) continue;
        const LexiconEntry& entry = lexicon_[static_cast<size_t>(e.entry)];
        if (entry.trace_key.empty()) continue;
        const int fk = keyOf(e.clitic >= 0 ? clitics()[e.clitic].keys[0] : entry.trace_key.front());
        const int lk = keyOf(entry.trace_key.back());
        if (fk < 0 || lk < 0 || !has_key_[fk] || !has_key_[lk]) continue;
        bool in_start = false, in_end = false;
        for (int si = 0; si < start_n; ++si) in_start = in_start || start_keys[si] == fk;
        for (int ei = 0; ei < end_n; ++ei) in_end = in_end || end_keys[ei] == lk;
        if (in_start && in_end) continue;  // already scored
        const float sdx = trace_x_[0] - key_x_[fk], sdy = trace_y_[0] - key_y_[fk];
        const float edx = trace_x_[n_ - 1] - key_x_[lk], edy = trace_y_[n_ - 1] - key_y_[lk];
        const float start_pen = tuning.endpoint * std::sqrt(sdx * sdx + sdy * sdy) / norm_scale;
        const float end_pen = tuning.endpoint * std::sqrt(edx * edx + edy * edy) / norm_scale;
        scoreCandidate(e.entry, e.clitic, point_count, raw_x, raw_y,
                       start_pen, end_pen, trace_path_len, max_results, scored);
    }
    mem_hits_.clear();

    out.reserve(scored.size());
    for (const auto& s : scored) {
        out.push_back(CandidateResult{displayWord(s), 1.0f / (1.0f + std::max(0.0f, s.cost))});
    }
    return out;
}

// ---- Memory of the user's traces -------------------------------------------------------------

bool DtwDecoder::normalizeTrace(const float* raw_x, const float* raw_y, int point_count, float* out) const {
    if (point_count < 2) return false;
    float min_x = 1e9f, min_y = 1e9f, max_y = -1e9f;
    bool any = false;
    for (int k = 0; k < kKeys; ++k) {
        if (!has_key_[k]) continue;
        any = true;
        min_x = std::min(min_x, key_x_[k]);
        min_y = std::min(min_y, key_y_[k]);
        max_y = std::max(max_y, key_y_[k]);
    }
    if (!any || key_width_px_ <= 0.0f) return false;
    const float row_h = max_y > min_y ? (max_y - min_y) / 2.0f : key_width_px_;
    float xs[kMemPts], ys[kMemPts];
    resample(raw_x, raw_y, point_count, xs, ys, kMemPts);
    for (int i = 0; i < kMemPts; ++i) {
        out[2 * i] = (xs[i] - min_x) / key_width_px_;
        out[2 * i + 1] = (ys[i] - min_y) / row_h;
    }
    return true;
}

float DtwDecoder::traceDistance(const float* a, const float* b) {
    float sum = 0.0f;
    for (int i = 0; i < kMemPts; ++i) {
        const float dx = a[2 * i] - b[2 * i], dy = a[2 * i + 1] - b[2 * i + 1];
        sum += std::sqrt(dx * dx + dy * dy);
    }
    return sum / kMemPts;
}

void DtwDecoder::resolveExample(TraceExample& e) {
    if (e.gen == lex_gen_) return;
    e.gen = lex_gen_;
    e.entry = findEntry(e.word, &e.clitic);
}

uint32_t DtwDecoder::nextValidCharsMask(const std::string& raw_prefix) const {
    const std::string folded = foldToAsciiTraceKey(raw_prefix);
    if (folded.empty()) return 0u;
    const int f = keyOf(folded[0]);
    if (f < 0 || f >= 26) return 0u;
    uint32_t mask = 0u;
    const size_t plen = folded.size();
    for (int idx : first_char_index_[f]) {
        if (brief_[idx].len <= plen || (plen > 1 && brief_[idx].c1 != folded[1])) continue;
        const auto& entry = lexicon_[idx];
        if (entry.trace_key.compare(0, plen, folded) != 0) continue;
        if (isBlockedWord(entry.hash)) continue;
        const int next_k = keyOf(entry.trace_key[plen]);
        if (next_k >= 0 && next_k < 26) {
            mask |= (1u << next_k);
            if (mask == ((1u << 26) - 1u)) break;
        }
    }
    return mask;
}

bool DtwDecoder::hasWord(const std::string& word) const {
    if (word.empty()) return false;
    const uint64_t h = hashWord(word);
    if (isBlockedWord(h)) return false;
    int clitic = -1;
    if (findEntry(word, &clitic) >= 0) return true;
    return std::binary_search(extra_hash_.begin(), extra_hash_.end(), h);
}

int DtwDecoder::findHashed(uint64_t hash, uint16_t clitic_bit) const {
    auto it = std::lower_bound(by_hash_.begin(), by_hash_.end(), hash,
                               [this](int32_t i, uint64_t h) { return lexicon_[i].hash < h; });
    for (; it != by_hash_.end() && lexicon_[*it].hash == hash; ++it) {
        if (clitic_bit == 0 || (lexicon_[*it].elidable & clitic_bit)) return *it;
    }
    for (size_t i = base_count_; i < lexicon_.size(); ++i) {
        if (lexicon_[i].hash == hash && (clitic_bit == 0 || (lexicon_[i].elidable & clitic_bit))) return static_cast<int>(i);
    }
    return -1;
}

int DtwDecoder::findEntry(const std::string& word, int* clitic) const {
    *clitic = -1;
    const int plain = findHashed(hashWord(word));
    if (plain >= 0) return plain;
    // A joined form: l'ami = l' + ami, وسيارتي = و + سيارتي.
    std::string w = word;
    for (size_t p; (p = w.find("\xE2\x80\x99")) != std::string::npos;) w.replace(p, 3, "'");
    for (int ci = 0; ci < static_cast<int>(clitics().size()); ++ci) {
        const std::string d = clitics()[ci].display;
        if (w.size() <= d.size()) continue;
        bool same = true;
        for (size_t k = 0; k < d.size() && same; ++k) {
            same = std::tolower(static_cast<unsigned char>(w[k])) == static_cast<unsigned char>(d[k]);
        }
        if (!same) continue;
        const int base = findHashed(hashWord(w.substr(d.size())), clitics()[ci].bit);
        if (base >= 0) {
            *clitic = ci;
            return base;
        }
    }
    return -1;
}

float DtwDecoder::memoryBonus(uint64_t word_hash) const {
    for (const auto& h : mem_hits_) {
        if (h.first == word_hash) return h.second;
    }
    return 0.0f;
}

void DtwDecoder::learnTrace(const float* raw_x, const float* raw_y, int point_count, const std::string& word,
                            bool corrected) {
    if (word.empty()) return;
    if (point_count >= 2 && key_width_px_ > 1.0f) {
        const std::string folded = foldToAsciiTraceKey(word);
        if (folded.size() >= 2) {
            const int fk = keyOf(folded.front());
            const int lk = keyOf(folded.back());
            if (fk >= 0 && has_key_[fk]) updateZoneBias(raw_x[0], raw_y[0], fk);
            if (lk >= 0 && has_key_[lk]) updateZoneBias(raw_x[point_count - 1], raw_y[point_count - 1], lk);
        }
    }
    TraceExample ex;
    if (!normalizeTrace(raw_x, raw_y, point_count, ex.p.data())) return;
    ex.word = word;
    ex.hash = hashWord(word);
    const float close = 0.6f * tuning.memory_dist;
    bool confirmed = false;
    for (size_t i = 0; i < memory_.size();) {
        TraceExample& e = memory_[i];
        if (traceDistance(ex.p.data(), e.p.data()) < close) {
            if (e.hash == ex.hash) {
                e.weight = std::min(4, e.weight + 1);
                confirmed = true;
            } else if (--e.weight <= 0) {
                memory_.erase(memory_.begin() + static_cast<std::ptrdiff_t>(i));
                continue;
            }
        }
        ++i;
    }
    if (!corrected || confirmed) return;
    if (memory_.size() >= kMemMax) {
        size_t weakest = 0;
        for (size_t i = 1; i < memory_.size(); ++i) {
            if (memory_[i].weight < memory_[weakest].weight) weakest = i;
        }
        memory_.erase(memory_.begin() + static_cast<std::ptrdiff_t>(weakest));
    }
    memory_.push_back(std::move(ex));
}

// First line of the exported memory, when a finger offset was learned: "#bias<TAB>x,y,n;x,y,n;...",
// one group per zone, offsets in key widths. A single tab: older versions skip the line.
static constexpr char kBiasTag[] = "#bias\t";

void DtwDecoder::clearTraceMemory() {
    memory_.clear();
    bias_x_.fill(0.0f);
    bias_y_.fill(0.0f);
    bias_n_.fill(0);
}

void DtwDecoder::parseBiasLine(const char* p) {
    std::array<float, kZones> x{}, y{};
    std::array<int, kZones> n{};
    for (int z = 0; z < kZones; ++z) {
        int used = 0;
        if (sscanf(p, "%f,%f,%d%n", &x[z], &y[z], &n[z], &used) != 3) return;  // damaged: start afresh
        if (!std::isfinite(x[z]) || !std::isfinite(y[z])) return;
        x[z] = std::max(-kMaxBias, std::min(kMaxBias, x[z]));
        y[z] = std::max(-kMaxBias, std::min(kMaxBias, y[z]));
        n[z] = std::max(0, std::min(1000, n[z]));
        p += used;
        if (*p == ';') ++p;
    }
    bias_x_ = x;
    bias_y_ = y;
    bias_n_ = n;
}

std::string DtwDecoder::exportTraceMemory() const {
    std::string out;
    char buf[64];
    if (std::any_of(bias_n_.begin(), bias_n_.end(), [](int n) { return n > 0; })) {
        out += kBiasTag;
        for (size_t z = 0; z < bias_n_.size(); ++z) {
            snprintf(buf, sizeof(buf), "%s%.4f,%.4f,%d", z ? ";" : "", bias_x_[z], bias_y_[z], bias_n_[z]);
            out += buf;
        }
        out += '\n';
    }
    for (const auto& e : memory_) {
        out += e.word;
        out += '\t';
        out += std::to_string(e.weight);
        out += '\t';
        for (int i = 0; i < 2 * kMemPts; ++i) {
            snprintf(buf, sizeof(buf), i ? ",%.3f" : "%.3f", e.p[i]);
            out += buf;
        }
        out += '\n';
    }
    return out;
}

void DtwDecoder::importTraceMemory(const std::string& tsv) {
    clearTraceMemory();
    size_t pos = 0;
    while (pos < tsv.size() && memory_.size() < kMemMax) {
        size_t eol = tsv.find('\n', pos);
        if (eol == std::string::npos) eol = tsv.size();
        const std::string line = tsv.substr(pos, eol - pos);
        pos = eol + 1;
        if (line.compare(0, sizeof(kBiasTag) - 1, kBiasTag) == 0) {
            parseBiasLine(line.c_str() + sizeof(kBiasTag) - 1);
            continue;
        }
        const size_t t1 = line.find('\t');
        const size_t t2 = t1 == std::string::npos ? t1 : line.find('\t', t1 + 1);
        if (t2 == std::string::npos || t1 == 0) continue;
        TraceExample e;
        e.word = line.substr(0, t1);
        e.hash = hashWord(e.word);
        e.weight = std::max(1, std::min(4, atoi(line.c_str() + t1 + 1)));
        const char* p = line.c_str() + t2 + 1;
        int i = 0;
        for (; i < 2 * kMemPts && *p; ++i) {
            char* endp = nullptr;
            e.p[i] = std::strtof(p, &endp);
            if (endp == p) break;
            p = *endp == ',' ? endp + 1 : endp;
        }
        if (i == 2 * kMemPts) memory_.push_back(std::move(e));
    }
}

std::vector<CandidateResult> DtwDecoder::bestSingleNext(const std::string& prev2,
                                                        const std::string& prev1,
                                                        int max_results) const {
    std::vector<CandidateResult> out;
    if (max_results <= 0) return out;
    const std::string eff1 = prev1.empty() ? std::string("<s>") : prev1;
    const uint64_t h1 = hashWord(eff1);
    const uint64_t h2 = prev2.empty() ? 0 : hashWord(prev2);

    struct ScoredWord {
        uint64_t hash;
        std::string word;
        float score;
    };
    std::vector<ScoredWord> merged;
    auto addScore = [&](uint64_t wh, const std::string& w, float s) {
        if (isBlockedWord(wh)) return;
        for (auto& m : merged) {
            if (m.hash == wh) {
                if (s > m.score) m.score = s;
                return;
            }
        }
        merged.push_back(ScoredWord{wh, w, s});
    };

    // 1) Corpus bigrams for prev1, boosted by user pair & trigram bonuses.
    const Range r = contextRange(eff1);
    if (!r.empty()) {
        std::vector<const Bigram*> range;
        range.reserve(r.hi - r.lo);
        for (size_t i = r.lo; i < r.hi; ++i) range.push_back(&bigrams_[i]);
        const size_t top_n = std::min(range.size(), static_cast<size_t>(std::max(max_results * 3, 24)));
        std::partial_sort(range.begin(), range.begin() + static_cast<std::ptrdiff_t>(top_n), range.end(),
                          [](const Bigram* a, const Bigram* b) { return a->weight > b->weight; });
        for (size_t i = 0; i < top_n; ++i) {
            const Bigram* b = range[i];
            std::string w;
            if (b->entry >= 0) w = lexicon_[static_cast<size_t>(b->entry)].word;
            else if (b->entry <= -2) {
                const int own = findHashed(b->word);  // a personal word, written the user's way
                w = own >= 0 ? lexicon_[static_cast<size_t>(own)].word : extra_words_[static_cast<size_t>(-2 - b->entry)];
            }
            else continue;
            float s = b->weight + userBonus(b->word, h1, h2);
            addScore(b->word, w, s);
        }
    }

    // 2) User-learned pairs (including words not in corpus bigrams, e.g. "hey -> comment").
    auto pit = user_next_by_prev_.find(h1);
    if (pit != user_next_by_prev_.end()) {
        for (const auto& e : pit->second) {
            float s = 0.65f + e.bonus * tuning.user;
            if (h2 != 0) {
                auto tit = user_trigram_.find(trigramKey(h2, h1, e.word_hash));
                if (tit != user_trigram_.end()) s += tit->second * tuning.user * 1.35f;
            }
            addScore(e.word_hash, e.word, s);
        }
    }

    // 3) User-learned trigrams (prev2, prev1 -> word) get a strong contextual lift.
    if (h2 != 0) {
        auto tit = user_next_by_trigram_.find(pairKey(h2, h1));
        if (tit != user_next_by_trigram_.end()) {
            for (const auto& e : tit->second) {
                float s = 0.85f + e.bonus * tuning.user * 1.35f;
                addScore(e.word_hash, e.word, s);
            }
        }
    }

    if (merged.empty()) return out;
    const size_t k = std::min(merged.size(), static_cast<size_t>(max_results));
    std::partial_sort(merged.begin(), merged.begin() + static_cast<std::ptrdiff_t>(k), merged.end(),
                      [](const ScoredWord& a, const ScoredWord& b) { return a.score > b.score; });
    out.reserve(k);
    for (size_t i = 0; i < k; ++i) {
        out.push_back(CandidateResult{merged[i].word, merged[i].score});
    }
    return out;
}

std::vector<CandidateResult> DtwDecoder::predictNext(const std::string& context, int max_results) const {
    if (max_results <= 0) return {};
    std::string prev2, prev1;
    splitContext(context, prev2, prev1);
    const std::string eff1 = prev1.empty() ? std::string("<s>") : prev1;
    return bestSingleNext(prev2, eff1, max_results);
}

float DtwDecoder::subCost(char typed, char wanted) const {
    if (typed == wanted) return 0.0f;
    const int a = keyOf(typed), b = keyOf(wanted);
    if (a < 0 || b < 0 || !has_key_[a] || !has_key_[b]) return 1.0f;
    const float dx = (key_x_[a] - key_x_[b]) / key_width_px_;
    const float dy = (key_y_[a] - key_y_[b]) / key_width_px_;
    const float d = std::sqrt(dx * dx + dy * dy);
    // Next key (same row ~1, row above/below ~1.1-1.6 key widths): a slip of the finger.
    if (d < 1.7f) return 0.45f;
    if (d < 2.3f) return 0.8f;
    return 1.0f;
}

float DtwDecoder::typoCost(const std::string& typed, const std::string& key, float budget, bool whole) const {
    constexpr float kMissed = 0.8f;   // a letter of the word not typed
    constexpr float kExtra = 0.8f;    // a typed letter that is not in the word
    constexpr float kDoubled = 0.4f;  // ...the same letter typed twice
    constexpr float kSwap = 0.6f;     // two letters typed in the wrong order
    const int L = static_cast<int>(typed.size());
    const int K = std::min(static_cast<int>(key.size()), L + 3);
    if (L == 0 || L > kMaxKeyLen) return budget + 1.0f;
    if (whole && static_cast<int>(key.size()) > K) return budget + 1.0f;
    // rows[i][j]: cost of typed[0..i) against key[0..j).
    float rows[3][kMaxKeyLen + 4];
    float* prev2 = rows[0];
    float* prev = rows[1];
    float* cur = rows[2];
    for (int j = 0; j <= K; ++j) prev[j] = j * kMissed;
    for (int i = 1; i <= L; ++i) {
        const char t = typed[static_cast<size_t>(i - 1)];
        const bool doubled = i >= 2 && typed[static_cast<size_t>(i - 2)] == t;
        cur[0] = prev[0] + (doubled ? kDoubled : kExtra);
        float row_min = cur[0];
        for (int j = 1; j <= K; ++j) {
            const char w = key[static_cast<size_t>(j - 1)];
            float v = prev[j - 1] + subCost(t, w);
            v = std::min(v, prev[j] + (doubled ? kDoubled : kExtra));
            v = std::min(v, cur[j - 1] + kMissed);
            if (i >= 2 && j >= 2 && t == key[static_cast<size_t>(j - 2)] &&
                typed[static_cast<size_t>(i - 2)] == w) {
                v = std::min(v, prev2[j - 2] + kSwap);
            }
            cur[j] = v;
            row_min = std::min(row_min, v);
        }
        if (row_min > budget) return budget + 1.0f;
        float* tmp = prev2;
        prev2 = prev;
        prev = cur;
        cur = tmp;
    }
    if (whole) return prev[K];
    // The typed letters may stop anywhere in the word: the rest is a completion.
    float best = budget + 1.0f;
    for (int j = 0; j <= K; ++j) best = std::min(best, prev[j]);
    return best;
}

std::string DtwDecoder::autoCorrect(const std::string& raw, const std::string& context) const {
    const std::string folded = foldToAsciiTraceKey(raw);
    const int L = static_cast<int>(folded.size());
    if (L < 4 || keyOf(folded[0]) < 0) return std::string();  // jsp, mdr, tkt: left alone
    std::string prev2, prev1;
    splitContext(context, prev2, prev1);
    const Range ctx = contextRange(prev1);
    const uint64_t ctx_hash = prev1.empty() ? 0 : hashWord(prev1);
    const uint64_t ctx2_hash = prev2.empty() ? 0 : hashWord(prev2);
    const GramCtx gram = grammarContext(prev1);
    const float budget = L <= 4 ? 1.0f : (L <= 7 ? 1.6f : 2.2f);
    const int max_len_diff = static_cast<int>(budget / 0.8f);
    std::array<bool, kKeys> first_ok{};
    for (int k = 0; k < kKeys; ++k) first_ok[k] = subCost(folded[0], keyChar(k)) < 0.5f;
    // Best two distinct words (by trace key: "ou" and "où" are one choice here).
    std::string best_word, best_key;
    float best = -1e9f, second = -1e9f;
    for (size_t i = 0; i < brief_.size(); ++i) {
        const Brief& b = brief_[i];
        if (std::abs(b.len - L) > max_len_diff) continue;
        const int k0 = keyOf(b.c0);
        if (!((k0 >= 0 && first_ok[k0]) || b.c0 == folded[1] || b.c1 == folded[0])) continue;
        const LexiconEntry& entry = lexicon_[i];
        const std::string& tk = entry.trace_key;
        if (isBlockedWord(entry.hash)) continue;
        if (tk == folded) return std::string();  // a real word (accents aside): keep it
        const float lw = languageWeight(ctx, entry.hash, entry.freq_weight, grammarScore(gram, entry))
                         + userBonus(entry.hash, ctx_hash, ctx2_hash);
        if (lw - tuning.typo * 0.4f <= second) continue;  // could not reach the top two
        const float cost = typoCost(folded, tk, budget, true);
        if (cost > budget) continue;
        const float w = lw - tuning.typo * cost;
        if (tk == best_key) {
            if (w > best) { best = w; best_word = entry.word; }
        } else if (w > best) {
            second = best;
            best = w;
            best_word = entry.word;
            best_key = tk;
        } else if (w > second) {
            second = w;
        }
    }
    if (best_word.empty() || best - second < tuning.auto_margin) return std::string();
    return best_word;
}

void DtwDecoder::addResult(std::vector<CandidateResult>& out, int max_results, const std::string& word, float score) {
    if (static_cast<int>(out.size()) == max_results && score <= out.back().score) return;
    for (auto& existing : out) {
        if (existing.word == word) {
            if (score > existing.score) {
                existing.score = score;
                std::sort(out.begin(), out.end(),
                          [](const CandidateResult& a, const CandidateResult& b) { return a.score > b.score; });
            }
            return;
        }
    }
    auto pos = std::find_if(out.begin(), out.end(), [score](const CandidateResult& r) { return r.score < score; });
    out.insert(pos, CandidateResult{word, score});
    if (static_cast<int>(out.size()) > max_results) out.pop_back();
}

std::vector<CandidateResult> DtwDecoder::spelledAs(const std::string& typed, const std::string& context) const {
    std::vector<CandidateResult> out;
    const std::string folded = foldToAsciiTraceKey(typed);
    if (folded.size() < 2) return out;
    const int f = keyOf(folded.front()), l = keyOf(folded.back());
    if (f < 0 || l < 0) return out;
    std::string prev2, prev1;
    splitContext(context, prev2, prev1);
    const Range ctx = contextRange(prev1);
    const uint64_t ctx_hash = prev1.empty() ? 0 : hashWord(prev1);
    const uint64_t ctx2_hash = prev2.empty() ? 0 : hashWord(prev2);
    const GramCtx gram = grammarContext(prev1);
    auto add = [&](const std::string& word, const LexiconEntry& entry, uint64_t hash, float base) {
        if (isBlockedWord(hash) || isBlockedWord(entry.hash)) return;
        addResult(out, 40, word, languageWeight(ctx, hash, base, grammarScore(gram, entry))
                                 + userBonus(hash, ctx_hash, ctx2_hash));
    };
    for (int i : buckets_[f * kKeys + l]) {
        const LexiconEntry& entry = lexicon_[i];
        if (entry.trace_key == folded) add(entry.word, entry, entry.hash, entry.freq_weight);
    }
    for (int ci = 0; ci < static_cast<int>(clitics().size()); ++ci) {
        const Clitic& c = clitics()[ci];
        const size_t kl = c.keys.size();
        if (folded.size() < kl + 2 || folded.compare(0, kl, c.keys) != 0) continue;
        const std::string rest = folded.substr(kl);
        const int rf = keyOf(rest.front());
        if (rf < 0) continue;
        for (int i : buckets_[rf * kKeys + l]) {
            const LexiconEntry& entry = lexicon_[i];
            if ((entry.elidable & c.bit) == 0 || entry.trace_key != rest) continue;
            add(c.display + entry.word, entry, hashElided(ci, entry.word),
                c.arabic ? joinedWeight(c, entry.freq_weight, 1.0f) : entry.freq_weight * 0.98f + 0.12f);
        }
    }
    return out;
}

std::vector<CandidateResult> DtwDecoder::predictPrefix(const std::string& raw_prefix, int max_results,
                                                       const std::string& context) const {
    std::string prev2, prev1;
    splitContext(context, prev2, prev1);
    const Range ctx = contextRange(prev1);
    const uint64_t ctx_hash = prev1.empty() ? 0 : hashWord(prev1);
    const uint64_t ctx2_hash = prev2.empty() ? 0 : hashWord(prev2);
    const GramCtx gram = grammarContext(prev1);
    std::vector<CandidateResult> out;
    std::string folded = foldToAsciiTraceKey(raw_prefix);
    if (folded.empty() || max_results <= 0) {
        return out;
    }
    const int f = keyOf(folded[0]);
    if (f < 0) {
        return out;
    }
    const int L = static_cast<int>(folded.size());
    // Typos are looked for from 3 letters on; one slip for short words, two for longer ones.
    const float budget = L < 3 ? 0.0f : (L <= 4 ? 1.0f : (L <= 7 ? 1.6f : 2.2f));
    out.reserve(static_cast<size_t>(max_results) + 1);
    auto consider_word = [&](const std::string& display_word, const LexiconEntry& entry,
                             uint64_t display_hash, float base_weight, float cost) {
        if (isBlockedWord(display_hash) || isBlockedWord(entry.hash)) return;
        const float w = languageWeight(ctx, display_hash, base_weight, grammarScore(gram, entry))
                        + userBonus(display_hash, ctx_hash, ctx2_hash) - tuning.typo * cost;
        addResult(out, max_results, display_word, w);
    };
    auto consider = [&](const LexiconEntry& entry, float cost) {
        consider_word(entry.word, entry, entry.hash, entry.freq_weight, cost);
    };
    // Exact beginnings first (the usual case), by frequency weight.
    bool typed_is_word = false;
    for (int idx : first_char_index_[f]) {
        if (L > 1 && brief_[idx].c1 != folded[1]) continue;
        const auto& entry = lexicon_[idx];
        if (entry.trace_key.size() < folded.size() ||
            entry.trace_key.compare(0, folded.size(), folded) != 0) {
            continue;
        }
        if (entry.trace_key.size() == folded.size()) typed_is_word = true;
        consider(entry, 0.0f);
    }
    // Joined forms: French elisions typed without the apostrophe ("jétais" -> "j'étais", "lami" ->
    // "l'ami"), Arabic words with what is written stuck in front of them.
    for (int ci = 0; ci < static_cast<int>(clitics().size()); ++ci) {
        const Clitic& c = clitics()[ci];
        const int kl = static_cast<int>(c.keys.size());
        if (L <= kl) continue;
        if (folded.compare(0, static_cast<size_t>(kl), c.keys) != 0) continue;
        const int rk = keyOf(folded[static_cast<size_t>(kl)]);
        if (rk < 0) continue;
        const std::string rest = folded.substr(static_cast<size_t>(kl));
        for (int idx : first_char_index_[rk]) {
            const auto& entry = lexicon_[idx];
            if ((entry.elidable & c.bit) == 0) continue;
            if (entry.trace_key.size() < rest.size() ||
                entry.trace_key.compare(0, rest.size(), rest) != 0) {
                continue;
            }
            if (entry.trace_key.size() == rest.size()) typed_is_word = true;
            if (c.arabic) {
                const uint64_t hash = hashElided(ci, entry.word);
                if (findHashed(hash) >= 0) continue;  // the dictionary's own entry was seen above
                consider_word(c.display + entry.word, entry, hash,
                              joinedWeight(c, entry.freq_weight, 1.0f), 0.0f);
                continue;
            }
            const std::string display = c.display + entry.word;
            const float exact_bonus = (entry.trace_key.size() == rest.size()) ? 0.12f : 0.0f;
            consider_word(display, entry, hashElided(ci, entry.word), entry.freq_weight * 0.98f + exact_bonus, 0.0f);
        }
    }
    // A real word typed is probably meant: corrections must then be clearly more likely.
    const float typo_extra = typed_is_word ? tuning.typo_known : 0.0f;
    if (budget > 0.0f && tuning.typo < 100.0f) {
        // Then words the letters were probably meant for: "znsemble" -> ensemble.
        const int min_len = L - static_cast<int>(budget / 0.8f);
        // The word starts with the first typed letter, a key next to it, or the second typed
        // letter (first one extra / swapped), or the first typed letter is its second (first missed).
        std::array<bool, kKeys> first_ok{};
        for (int k = 0; k < kKeys; ++k) {
            first_ok[k] = subCost(folded[0], keyChar(k)) < 0.5f;
        }
        const char t1 = folded[1];
        for (size_t i = 0; i < brief_.size(); ++i) {
            const Brief& b = brief_[i];
            if (b.len < min_len) continue;
            const int k0 = keyOf(b.c0);
            if (!((k0 >= 0 && first_ok[k0]) || b.c0 == t1 || b.c1 == folded[0])) continue;
            const LexiconEntry& entry = lexicon_[i];
            if (entry.trace_key.compare(0, folded.size(), folded) == 0) continue;  // already exact
            const float best = languageWeight(ctx, entry.hash, entry.freq_weight, grammarScore(gram, entry))
                               + userBonus(entry.hash, ctx_hash, ctx2_hash);
            // Cheapest typo is 0.4: skip the words that could not enter the list anyway.
            if (static_cast<int>(out.size()) == max_results &&
                best - typo_extra - tuning.typo * 0.4f <= out.back().score) {
                continue;
            }
            float cap = budget;
            if (static_cast<int>(out.size()) == max_results) {
                cap = std::min(cap, (best - typo_extra - out.back().score) / tuning.typo);
            }
            const float cost = typoCost(folded, entry.trace_key, cap);
            if (cost <= cap) consider(entry, cost + typo_extra / tuning.typo);
        }
    }
    std::sort(out.begin(), out.end(),
              [](const CandidateResult& a, const CandidateResult& b) { return a.score > b.score; });
    return out;
}

float DtwDecoder::boxDistance(float min_x, float max_x, float min_y, float max_y, float norm_scale) const {
    float d[kMaxSamples];
    for (int i = 0; i < n_; ++i) {
        const float dx = std::max(0.0f, std::max(min_x - trace_x_[i], trace_x_[i] - max_x));
        const float dy = std::max(0.0f, std::max(min_y - trace_y_[i], trace_y_[i] - max_y));
        d[i] = std::sqrt(dx * dx + dy * dy);
    }
    float sum = 0.0f;
    for (int i = 0; i < n_; ++i) sum += d[i];
    return sum / (norm_scale * static_cast<float>(n_));
}

float DtwDecoder::computeDtw(float norm_scale, float cutoff) {
#ifdef GLISS_COUNT
    ++g_dtw;
#endif
    dtw_prev_.fill(kInf);
    dtw_prev_[0] = 0.0f;
    const float max_accum = cutoff >= kInf * 0.5f ? kInf : cutoff * static_cast<float>(n_);

    for (int i = 1; i <= n_; ++i) {
        dtw_curr_[0] = kInf;
        const float tx = trace_x_[i - 1];
        const float ty = trace_y_[i - 1];
        float row_min = kInf;
        for (int j = 1; j <= n_; ++j) {
            const float dx = (tx - word_x_[j - 1]) / norm_scale;
            const float dy = (ty - word_y_[j - 1]) / norm_scale;
            const float d = std::sqrt(dx * dx + dy * dy);
            const float best_prev = std::min(dtw_prev_[j], std::min(dtw_curr_[j - 1], dtw_prev_[j - 1]));
            const float val = d + best_prev;
            dtw_curr_[j] = val;
            if (val < row_min) row_min = val;
        }
        if (row_min > max_accum) {
            return kInf;
        }
        dtw_prev_ = dtw_curr_;
    }
    return dtw_prev_[n_] / static_cast<float>(n_);
}

void DtwDecoder::resample(const float* in_x, const float* in_y, int in_count,
                          float* out_x, float* out_y, int out_count) {
#ifdef GLISS_COUNT
    ++g_resample;
#endif
    if (in_count == 1) {
        for (int i = 0; i < out_count; ++i) {
            out_x[i] = in_x[0];
            out_y[i] = in_y[0];
        }
        return;
    }

    float total_len = 0.0f;
    for (int i = 1; i < in_count; ++i) {
        const float dx = in_x[i] - in_x[i - 1];
        const float dy = in_y[i] - in_y[i - 1];
        total_len += std::sqrt(dx * dx + dy * dy);
    }
    if (total_len < 1e-3f) {
        for (int i = 0; i < out_count; ++i) {
            out_x[i] = in_x[0];
            out_y[i] = in_y[0];
        }
        return;
    }

    out_x[0] = in_x[0];
    out_y[0] = in_y[0];
    const float step = total_len / static_cast<float>(out_count - 1);
    float accum = 0.0f;
    int out_idx = 1;
    float prev_x = in_x[0];
    float prev_y = in_y[0];

    for (int i = 1; i < in_count && out_idx < out_count - 1; ++i) {
        const float cur_x = in_x[i];
        const float cur_y = in_y[i];
        float seg = std::sqrt((cur_x - prev_x) * (cur_x - prev_x) + (cur_y - prev_y) * (cur_y - prev_y));
        while (accum + seg >= step && out_idx < out_count - 1) {
            const float t = (step - accum) / seg;
            const float nx = prev_x + t * (cur_x - prev_x);
            const float ny = prev_y + t * (cur_y - prev_y);
            out_x[out_idx] = nx;
            out_y[out_idx] = ny;
            ++out_idx;
            prev_x = nx;
            prev_y = ny;
            seg = std::sqrt((cur_x - prev_x) * (cur_x - prev_x) + (cur_y - prev_y) * (cur_y - prev_y));
            accum = 0.0f;
        }
        accum += seg;
        prev_x = cur_x;
        prev_y = cur_y;
    }

    while (out_idx < out_count) {
        out_x[out_idx] = in_x[in_count - 1];
        out_y[out_idx] = in_y[in_count - 1];
        ++out_idx;
    }
}

} // namespace gliss_native
