// The parsed dictionary as a file, read back in a fraction of the time the TSV text takes to parse.
// Local to one phone and one app version (see `stamp`): never exchanged, no portable format needed.
#include "dtw_decoder.h"

#include <algorithm>
#include <cstdio>
#include <cstring>
#include <fcntl.h>
#include <sys/mman.h>
#include <sys/stat.h>
#include <type_traits>
#include <unistd.h>

namespace gliss_native {

namespace {
constexpr uint64_t kMagic = 0x3230434944534C47ULL;  // "GLSDIC02": change it with the format

struct DiskEntry {
    uint64_t hash;
    float freq_weight;
    int32_t cls;
    uint16_t elidable;
    uint8_t cls_n;
    uint8_t word_len;
    uint8_t key_len;  // 0: the trace key is the word itself
    uint8_t zero[3];
};

struct Header {
    uint64_t magic;
    uint64_t stamp;
    uint64_t body_size;
    uint64_t checksum;
};

/** Of 8-byte blocks: every section is padded to 8. */
uint64_t checksum(uint64_t h, const char* p, size_t n) {
    for (size_t i = 0; i + 8 <= n; i += 8) {
        uint64_t v;
        std::memcpy(&v, p + i, 8);
        h = (h ^ v) * 0x9E3779B97F4A7C15ULL;
        h ^= h >> 32;
    }
    return h;
}

class Writer {
public:
    explicit Writer(FILE* f) : f_(f) {}

    template <class T>
    void section(const T* data, size_t count) {
        static_assert(std::is_trivially_copyable<T>::value, "raw bytes");
        const uint64_t bytes = count * sizeof(T);
        put(reinterpret_cast<const char*>(&bytes), sizeof(bytes));
        put(reinterpret_cast<const char*>(data), bytes);
    }

    bool ok = true;
    uint64_t size = 0;
    uint64_t sum = 0;

private:
    void put(const char* p, size_t n) {
        const size_t whole = n & ~static_cast<size_t>(7);
        write(p, whole);
        if (whole < n) {
            char last[8] = {};
            std::memcpy(last, p + whole, n - whole);
            write(last, 8);
        }
    }
    void write(const char* p, size_t n) {
        if (n == 0) return;
        ok = ok && fwrite(p, 1, n, f_) == n;
        sum = checksum(sum, p, n);
        size += n;
    }
    FILE* f_;
};

class Reader {
public:
    Reader(const char* p, size_t n) : p_(p), end_(p + n) {}

    /** The next section's bytes; *bytes is a multiple of `unit`, or ok turns false. */
    const char* section(size_t* bytes, size_t unit) {
        *bytes = 0;
        uint64_t n = 0;
        if (!ok || static_cast<size_t>(end_ - p_) < sizeof(n)) return fail();
        std::memcpy(&n, p_, sizeof(n));
        p_ += sizeof(n);
        const size_t left = static_cast<size_t>(end_ - p_);
        if (n > left || n % unit != 0) return fail();
        const char* data = p_;
        p_ += std::min(left, (static_cast<size_t>(n) + 7) & ~static_cast<size_t>(7));
        *bytes = static_cast<size_t>(n);
        return data;
    }

    template <class T>
    void into(std::vector<T>& out) {
        size_t bytes = 0;
        const char* data = section(&bytes, sizeof(T));
        out.resize(bytes / sizeof(T));
        if (bytes > 0) std::memcpy(static_cast<void*>(out.data()), data, bytes);
    }

    template <class T>
    void into(T& out) {
        size_t bytes = 0;
        const char* data = section(&bytes, sizeof(T));
        if (bytes != sizeof(T)) ok = false;
        else std::memcpy(static_cast<void*>(&out), data, bytes);
    }

    bool ok = true;

private:
    const char* fail() {
        ok = false;
        return p_;
    }
    const char* p_;
    const char* end_;
};
}  // namespace

bool DtwDecoder::saveDictionary(const std::string& path, uint64_t stamp) const {
    std::vector<DiskEntry> entries;
    std::string text;
    entries.reserve(base_count_);
    for (size_t i = 0; i < base_count_; ++i) {
        const LexiconEntry& e = lexicon_[i];
        if (e.word.size() > 255 || e.trace_key.size() > 255) return false;
        const bool same = e.trace_key == e.word;
        entries.push_back(DiskEntry{e.hash, e.freq_weight, e.cls, e.elidable, e.cls_n,
                                    static_cast<uint8_t>(e.word.size()),
                                    static_cast<uint8_t>(same ? 0 : e.trace_key.size()), {}});
        text += e.word;
        if (!same) text += e.trace_key;
    }
    std::string extra;
    for (const auto& w : extra_words_) {
        extra += w;
        extra.push_back('\n');
    }

    const std::string tmp = path + ".tmp";
    FILE* f = fopen(tmp.c_str(), "wb");
    if (f == nullptr) return false;
    Header h{kMagic, stamp, 0, 0};
    bool ok = fwrite(&h, sizeof(h), 1, f) == 1;
    Writer w(f);
    w.section(entries.data(), entries.size());
    w.section(text.data(), text.size());
    w.section(bigrams_.data(), bigrams_.size());
    w.section(extra.data(), extra.size());
    w.section(by_hash_.data(), by_hash_.size());
    w.section(class_shares_.data(), class_shares_.size());
    w.section(word_cls_.data(), word_cls_.size());
    w.section(prev_cls_.data(), prev_cls_.size());
    w.section(&class_backoff_, 1);
    w.section(&has_backoff_, 1);
    w.section(&any_french_, 1);
    h.body_size = w.size;
    h.checksum = w.sum;
    ok = ok && w.ok && fseek(f, 0, SEEK_SET) == 0 && fwrite(&h, sizeof(h), 1, f) == 1;
    ok = fclose(f) == 0 && ok;
    if (!ok || rename(tmp.c_str(), path.c_str()) != 0) {
        remove(tmp.c_str());
        return false;
    }
    return true;
}

bool DtwDecoder::loadDictionary(const std::string& path, uint64_t stamp) {
    const int fd = open(path.c_str(), O_RDONLY | O_CLOEXEC);
    if (fd < 0) return false;
    struct stat st {};
    void* map = MAP_FAILED;
    const size_t size = fstat(fd, &st) == 0 ? static_cast<size_t>(st.st_size) : 0;
    if (size > sizeof(Header)) map = mmap(nullptr, size, PROT_READ, MAP_PRIVATE, fd, 0);
    close(fd);
    if (map == MAP_FAILED) return false;

    const char* data = static_cast<const char*>(map);
    Header h;
    std::memcpy(&h, data, sizeof(h));
    const char* body = data + sizeof(h);
    bool ok = h.magic == kMagic && h.stamp == stamp && h.body_size == size - sizeof(h)
              && checksum(0, body, size - sizeof(h)) == h.checksum;
    if (ok) {
        clearDictionary();
        Reader r(body, size - sizeof(h));
        size_t entry_bytes = 0, text_bytes = 0;
        const char* entries = r.section(&entry_bytes, sizeof(DiskEntry));
        const char* text = r.section(&text_bytes, 1);
        const size_t count = entry_bytes / sizeof(DiskEntry);
        lexicon_.reserve(count + 64);
        size_t at = 0;
        for (size_t i = 0; i < count && r.ok; ++i) {
            DiskEntry d;
            std::memcpy(&d, entries + i * sizeof(d), sizeof(d));
            if (at + d.word_len + d.key_len > text_bytes) {
                r.ok = false;
                break;
            }
            LexiconEntry e;
            e.word.assign(text + at, d.word_len);
            at += d.word_len;
            if (d.key_len == 0) e.trace_key = e.word;
            else e.trace_key.assign(text + at, d.key_len);
            at += d.key_len;
            e.freq_weight = d.freq_weight;
            e.elidable = d.elidable;
            e.hash = d.hash;
            e.cls = d.cls;
            e.cls_n = d.cls_n;
            lexicon_.push_back(std::move(e));
        }
        r.into(bigrams_);
        size_t extra_bytes = 0;
        const char* extra = r.section(&extra_bytes, 1);
        for (size_t from = 0; from < extra_bytes;) {
            const char* nl = static_cast<const char*>(std::memchr(extra + from, '\n', extra_bytes - from));
            if (nl == nullptr) break;
            const size_t to = static_cast<size_t>(nl - extra);
            extra_words_.emplace_back(extra + from, to - from);
            from = to + 1;
        }
        r.into(by_hash_);
        r.into(class_shares_);
        r.into(word_cls_);
        r.into(prev_cls_);
        r.into(class_backoff_);
        r.into(has_backoff_);
        r.into(any_french_);
        ok = r.ok && !lexicon_.empty() && by_hash_.size() == lexicon_.size();
        if (ok) finishDictionary();
        else clearDictionary();
    }
    munmap(map, size);
    return ok;
}

}  // namespace gliss_native
