#pragma once

#include <array>
#include <cstddef>
#include <cstdint>
#include <string>
#include <unordered_map>
#include <vector>

namespace gliss_native {

struct LexiconEntry {
    std::string word;
    std::string trace_key;
    float freq_weight;
    uint16_t elidable = 0;  // bitmask of the clitics it accepts in front (l' d' j'... و ال ب س)
    uint64_t hash = 0;     // hashWord(word): key into the bigram table
    int32_t cls = -1;      // grammatical classes: offset into class_shares_ (-1: none, "other")
    uint8_t cls_n = 0;
};

/** "prev word" pair: weight on the same 0..1+ scale as freq_weight, from P(word | prev). */
struct Bigram {
    uint64_t prev;
    uint64_t word;
    float weight;
    int32_t entry;  // lexicon index of `word`, or -(i + 2) for extra_words_[i], or -1
};

struct CandidateResult {
    std::string word;
    float score;
};

/**
 * Gesture decoder: resampled-trace DTW against ideal key paths, bucketed by (first, last) key.
 *
 * French elision (the original Swype behaviour): swiping "cest" gives "c'est", "lami" gives
 * "l'ami", "jaime" gives "j'aime"... The apostrophe is never part of the gesture. Lexicalised
 * forms (c'est, aujourd'hui, jusqu'à...) live in the dictionary; the productive clitics
 * l' d' j' n' s' m' t' qu' are generated at decode time in front of the words whose dictionary
 * line allows them (j'/m'/t'/s'/n' before verbs only, see tools/build_lexicons.py).
 *
 * Arabic: "and", "the", "with", "for" and "will" are written stuck to the next word (وسيارتي,
 * وبالكتاب, سيكتبون). The frequent joined forms are in the dictionary, the others are generated the
 * same way in front of the words that accept them (tools/build_lexicon_ar.py).
 *
 * Context: a bigram table (tools/build_bigrams.py) raises the words that usually follow the
 * previous word ("je" -> pense, not pensez; sentence start "<s>" -> bonjour). The language
 * score of a candidate is max(unigram weight, bigram weight), minus a small penalty when the
 * previous word is known but the pair was never seen.
 */
class DtwDecoder {
public:
    // Scoring knobs (tuned with tools/native_harness/eval.cpp; see its README section).
    struct Tuning {
        float freq = 0.85f;      // bonus per unit of frequency weight
        float freq_ar = 0.7f;     // the same on an Arabic keyboard: denser keys, more words alike
        float endpoint = 0.4f;    // cost per key width between gesture ends and word ends
        float length = 0.12f;     // path-length mismatch
        float temporal = 0.0f;    // letters reached in order along the gesture
        int samples = 40;         // resampled points per path (<= kMaxSamples)
        float elision = 0.78f;    // elided forms are rarer than their base: weight * elision + delta
        float unseen = -0.05f;    // previous word known, pair never seen in the corpus
        float context = 1.15f;    // scale of bigram weights (tuned on held-out subtitles)
        float context_ar = 1.0f;  // ...on an Arabic keyboard
        float shrink_min = 0.7f;  // quick gestures stop short: the word's shape may shrink to this scale...
        float shrink_cost = 2.0f; // ...at this cost per unit of shrink
        bool shrink_pivot = true; // shrink toward the best-matching point of the chord (else the centre)
        float overshoot_max = 1.2f;  // the word may extend past its ends by up to this many key widths...
        float overshoot_cost = 0.25f;// ...at this cost per key width (a finger lifted while still moving)
        int start_keys = 4;      // candidate first keys (nearest to where the gesture starts)
        int end_keys = 8;         // candidate last keys: a short gesture stops well before its last key
        float user = 1.0f;        // scale of the learned user bonus (words the user keeps/rejects)
        float grammar = 0.15f;    // grammatical agreement with the previous word, when the pair is unknown...
        float grammar_hit = 0.0f; // ...and when it is known (the pair already says it)
        float memory = 0.6f;      // remembered corrected traces: bonus for the word written last time...
        float memory_dist = 1.5f; // ...when the new trace is closer than this (mean distance, key units)
        float typo = 1.0f;        // typed words: language-weight cost per unit of typo (see typoCost)
        float typo_known = 0.5f;  // ...plus this when the letters already make a dictionary word
        float auto_margin = 0.4f; // auto-correction: the best word must lead the next one by this
    };
    Tuning tuning;

    static constexpr int kMaxSamples = 64;
    /**
     * Keys a word can be traced on: a-z are 0..25, the Arabic letters 26..57 (see
     * appendFoldedCodepoint). A trace key stores key k as the byte 'a' + k.
     */
    static constexpr int kKeys = 64;
    static constexpr int kBuckets = kKeys * kKeys;
    static int keyOf(char c) {
        const int k = static_cast<int>(static_cast<uint8_t>(c)) - 'a';
        return k >= 0 && k < kKeys ? k : -1;
    }
    static char keyChar(int k) { return static_cast<char>('a' + k); }
    static constexpr int kMaxKeyLen = 40;
    static constexpr int kClasses = 15;  // tools/build_classes.py

    /**
     * Parses "word<TAB>weight[<TAB>clitics]" lines. clitics lists the French elisions the word
     * accepts as letters of "ldjnsmtq" (l' d' j' n' s' m' t' qu'); no column means none. Lines starting with '#' are directives:
     * For Arabic, letters of "wabf": w (و ف), a (the article ال and وال بال لل...), b (ب ل), f (س).
     *   "#lang<TAB>fr" -> following words are French (elision enabled); "ar": Arabic joined forms;
     *                     any other code: no clitics.
     *   "#bigrams" -> following lines are "prev<TAB>word<TAB>weight" (until the next "#lang").
     *   "#classes" -> grammar (tools/build_classes.py): "w<TAB>word<TAB>k:share,...",
     *                 "p<TAB>prev<TAB>15 ratios", "c<TAB>k<TAB>15 ratios" (log10 x10).
     * custom_words get a strong weight and accept l'/d' if any French list is loaded.
     */
    void loadTsvUtf8(const char* data, size_t len, const std::vector<std::string>& custom_words);
    /** Replaces the personal words, leaving the dictionary itself as it is. */
    void setCustomWords(const std::vector<std::string>& words);
    /**
     * Writes / reads back the parsed dictionary (without the personal words). `stamp` identifies its
     * source: a file with another stamp, or a damaged one, is not loaded (false).
     */
    bool saveDictionary(const std::string& path, uint64_t stamp) const;
    bool loadDictionary(const std::string& path, uint64_t stamp);
    /** Takes the dictionary and personal words of `other`, which gets the current ones. Quick. */
    void swapDictionary(DtwDecoder& other);
    /** n key positions, indexed as keyOf() (26 for a Latin layout; kKeys at most). */
    void updateLayout(const float* key_x, const float* key_y, const bool* has_key, float key_width_px, int n = 26);
    /** context: previous word ("" or "<s>" at the start of a sentence). */
    std::vector<CandidateResult> decode(const float* raw_x, const float* raw_y, int point_count, int max_results,
                                        const std::string& context = std::string());
    std::vector<CandidateResult> predictPrefix(const std::string& raw_prefix, int max_results,
                                               const std::string& context = std::string()) const;
    /**
     * Auto-correction of a word typed key by key that the dictionary does not know: the whole
     * word it was most likely meant to be ("znsemble" -> "ensemble"), or "" when no word stands
     * out clearly (then the letters are kept: a name, slang...).
     */
    std::string autoCorrect(const std::string& typed, const std::string& context = std::string()) const;

    /** Most likely next words after `context` (next-word suggestions). */
    std::vector<CandidateResult> predictNext(const std::string& context, int max_results) const;

    /**
     * Learned habits: bonus (may be negative) added to the language weight of `word`, or of
     * `word` right after `prev` when prev is not empty. 0 removes it. Survives dictionary reloads.
     */
    void setUserBonus(const std::string& prev, const std::string& word, float bonus);
    void clearUserBonuses() {
        user_word_.clear();
        user_pair_.clear();
        user_trigram_.clear();
        user_next_by_prev_.clear();
        user_next_by_trigram_.clear();
    }

    /**
     * Memory of the user's own traces (fat fingers, habits): after a gesture whose word is known,
     * `corrected` when the decoder's first choice was not that word (picked / erased and rewritten).
     * A corrected trace is remembered; a later trace close to it raises that word, even when its
     * first or last key is off. Close examples of the same word grow stronger, of another word weaker.
     * Uses the current layout: call after updateLayout().
     */
    void learnTrace(const float* raw_x, const float* raw_y, int point_count, const std::string& word, bool corrected);
    /**
     * Everything learned from the traces: the finger offset of each zone ("#bias" line, see
     * updateZoneBias), then one example per line: "word<TAB>weight<TAB>x,y,x,y..." (normalised trace).
     */
    std::string exportTraceMemory() const;
    /** Replaces both; an empty text forgets them. */
    void importTraceMemory(const std::string& tsv);
    void clearTraceMemory();
    size_t traceMemorySize() const { return memory_.size(); }

    /**
     * The words written with exactly the letters of `typed`, accents aside ("deja" -> déjà), elided
     * forms included, best first. Scored as in predictPrefix().
     */
    std::vector<CandidateResult> spelledAs(const std::string& typed, const std::string& context = std::string()) const;

    /** Whether the dictionary has `word` (any case), elided forms included (l'ami). */
    bool hasWord(const std::string& word) const;

    /** Bitmask of ASCII letters ('a'..'z' -> bits 0..25) that can follow `prefix` in the lexicon. */
    uint32_t nextValidCharsMask(const std::string& prefix) const;

    size_t lexiconSize() const { return lexicon_.size(); }
    size_t bigramCount() const { return bigrams_.size(); }

    /** FNV-1a of the lower-cased word (ASCII + Latin-1 + œ; ’ read as '). */
    static uint64_t hashWord(const std::string& utf8_word, uint64_t seed = kHashSeed);
    static constexpr uint64_t kHashSeed = 1469598103934665603ULL;

    static std::string foldToAsciiTraceKey(const std::string& utf8_word);
    static bool isElidableFrench(const std::string& word, const std::string& trace_key);

    struct UserNextEntry {
        uint64_t word_hash;
        std::string word;
        float bonus;
    };

private:
    struct Range {
        size_t lo = 0;
        size_t hi = 0;
        bool empty() const { return lo == hi; }
    };

    struct Scored {
        int entry;
        int clitic;  // -1: plain word
        float cost;
    };

    /** What a scan of the whole dictionary needs to skip most words, packed: {key[0], key[1], length}. */
    struct Brief {
        char c0, c1;
        uint8_t len;
    };

    void clearDictionary();
    /** Builds what is derived from the dictionary once it is in place. */
    void finishDictionary();
    void indexEntry(int i);
    /** Adds to `out` (kept sorted, best first, at most max_results) unless it is there already. */
    static void addResult(std::vector<CandidateResult>& out, int max_results, const std::string& word, float score);
    /** Mean distance (key widths) from the trace to a box: the DTW with a path inside it is no less. */
    float boxDistance(float min_x, float max_x, float min_y, float max_y, float norm_scale) const;
    void finishBigrams();
    void parseClassLine(const char* p, const char* end);
    Range contextRange(const std::string& context) const;
    /** Grammar of the context: per class, P(class | previous word) / P(class). */
    struct GramCtx {
        bool on = false;
        std::array<float, kClasses> ratio{};
    };
    GramCtx grammarContext(const std::string& context) const;
    /** log10 agreement of a word's classes with the context, in [-1.5, 1] (0: unknown). */
    float grammarScore(const GramCtx& g, const LexiconEntry& entry) const;
    float languageWeight(const Range& ctx, uint64_t word_hash, float base, float grammar = 0.0f) const;  // grammar: grammarScore()
    void scoreCandidate(int entry_idx, int clitic_idx, int point_count,
                        const float* raw_x, const float* raw_y,
                        float start_pen, float end_pen, float trace_path_len,
                        int max_results, std::vector<Scored>& scored);
    std::string displayWord(const Scored& s) const;
    float computeDtw(float norm_scale, float cutoff);
    static constexpr int kMaxEndKeys = 8;
    void findNearestKeys(float x, float y, int* out_keys, float* out_dist_sq, int& out_count, float max_dist_sq,
                         int max_keys) const;
    static void resample(const float* in_x, const float* in_y, int in_count,
                         float* out_x, float* out_y, int out_count);

    std::array<float, kKeys> key_x_{};
    std::array<float, kKeys> key_y_{};
    std::array<bool, kKeys> has_key_{};
    float key_width_px_ = 100.0f;
    bool arabic_layout_ = false;
    /**
     * Keyboard-aware cost of reading the typed letters as the start of `key` (the rest of the word
     * is a free completion): a neighbouring key costs less than a far one, a missed, extra,
     * doubled or swapped letter has its own price. Returns > budget once it can only be larger.
     */
    float typoCost(const std::string& typed, const std::string& key, float budget, bool whole = false) const;
    float subCost(char typed, char wanted) const;
    int n_ = 40;  // active sample count (tuning.samples, clamped)

    std::vector<LexiconEntry> lexicon_;                   // dictionary, then the personal words
    size_t base_count_ = 0;                               // words of the dictionary itself
    std::vector<Brief> brief_;                            // same indices as lexicon_
    std::vector<int32_t> by_hash_;                        // dictionary words, sorted by (hash, index)
    std::vector<uint64_t> extra_hash_;                    // hashes of extra_words_, sorted
    bool any_french_ = false;
    std::array<std::vector<int>, kBuckets> buckets_;
    std::array<std::vector<int>, kKeys> first_char_index_;
    std::array<std::vector<int>, kKeys> elidable_by_last_;  // elidable entries, by last key
    std::vector<Bigram> bigrams_;                         // sorted by (prev, word)
    std::vector<std::string> extra_words_;                // bigram targets missing from the lexicon (j'ai...)
    std::vector<CandidateResult> bestSingleNext(const std::string& prev2, const std::string& prev1,
                                                int max_results) const;
    Range ctx_;                                           // context of the decode in progress
    uint64_t ctx_hash_ = 0;                               // hash of the previous word (0: none)
    uint64_t ctx2_hash_ = 0;                              // hash of the word before previous (0: none)
    GramCtx gram_;                                        // grammar of the decode in progress
    struct ClassShare {
        uint8_t first;    // class
        float second;     // share of the word's uses
    };
    std::vector<ClassShare> class_shares_; // (class, share) runs, see LexiconEntry::cls
    struct WordClasses {
        uint64_t hash;
        int32_t offset;
        int32_t count;
    };
    struct PrevClasses {
        uint64_t hash;
        std::array<int8_t, 16> ratio;                     // kClasses used
    };
    std::vector<WordClasses> word_cls_;                   // sorted by word hash -> run
    std::vector<PrevClasses> prev_cls_;                   // "p" lines, sorted by prev hash
    std::array<std::array<int8_t, kClasses>, kClasses> class_backoff_{};    // "c" lines
    std::array<bool, kClasses> has_backoff_{};
    std::unordered_map<uint64_t, float> user_word_;       // learned bonus by word hash
    std::unordered_map<uint64_t, float> user_pair_;       // learned bonus by pairKey(prev, word)
    std::unordered_map<uint64_t, float> user_trigram_;    // learned bonus by trigramKey(prev2, prev1, word)
    std::unordered_map<uint64_t, std::vector<UserNextEntry>> user_next_by_prev_;
    std::unordered_map<uint64_t, std::vector<UserNextEntry>> user_next_by_trigram_;
    static uint64_t pairKey(uint64_t prev, uint64_t word) { return prev * 0x9E3779B97F4A7C15ull ^ word; }
    static uint64_t trigramKey(uint64_t prev2, uint64_t prev1, uint64_t word) {
        return pairKey(pairKey(prev2, prev1), word);
    }
    static constexpr int kMaxPivots = 6;
    std::array<float, kMaxPivots> pivot_x_{};
    std::array<float, kMaxPivots> pivot_y_{};
    int pivot_count_ = 0;
    void extractPivots();
    float pivotPenalty(int len, float norm_scale) const;

    // Per-zone motor bias (3 cols x 2 rows) learned from validated gestures ("rodage moteur"), in
    // key widths so it holds on any keyboard size. Saved with the trace memory.
    static constexpr int kZones = 6;
    static constexpr float kMaxBias = 0.22f;
    std::array<float, kZones> bias_x_{};
    std::array<float, kZones> bias_y_{};
    std::array<int, kZones> bias_n_{};
    void parseBiasLine(const char* p);
    int zoneFor(float x, float y) const;
    void updateZoneBias(float raw_x, float raw_y, int key_idx);

    float userBonus(uint64_t word_hash, uint64_t ctx_hash, uint64_t ctx2_hash = 0) const;
    bool isBlockedWord(uint64_t word_hash) const;

    static constexpr int kMemPts = 24;
    static constexpr size_t kMemMax = 400;
    struct TraceExample {
        std::array<float, 2 * kMemPts> p{};
        std::string word;
        uint64_t hash = 0;
        int weight = 1;
        int entry = -2;      // lexicon index (-1: not in the lexicon), resolved for lex_gen
        int clitic = -1;
        uint32_t gen = 0;
    };
    /** Trace resampled to kMemPts points, in key widths / row heights from the top-left key. */
    bool normalizeTrace(const float* raw_x, const float* raw_y, int point_count, float* out) const;
    static float traceDistance(const float* a, const float* b);
    void resolveExample(TraceExample& e);
    /** Lexicon index of `word` (-1: none); *clitic set when it is an elided form. */
    /** Index of the first word with this hash (accepting that clitic, if any), or -1. */
    int findHashed(uint64_t hash, uint16_t clitic_bit = 0) const;
    int findEntry(const std::string& word, int* clitic) const;
    float memoryBonus(uint64_t word_hash) const;
    std::vector<TraceExample> memory_;
    std::vector<std::pair<uint64_t, float>> mem_hits_;    // decode in progress: word hash -> bonus
    uint32_t lex_gen_ = 1;

    std::array<float, kMaxSamples> trace_x_{};
    std::array<float, kMaxSamples> trace_y_{};
    std::array<float, kMaxSamples> word_x_{};
    std::array<float, kMaxSamples> word_y_{};
    std::array<float, kMaxKeyLen + 4> raw_word_x_{};
    std::array<float, kMaxKeyLen + 4> raw_word_y_{};
    std::array<float, kMaxSamples + 1> dtw_prev_{};
    std::array<float, kMaxSamples + 1> dtw_curr_{};
};

} // namespace gliss_native
