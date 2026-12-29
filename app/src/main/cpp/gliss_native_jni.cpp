#include "dtw_decoder.h"

#include <jni.h>
#include <algorithm>
#include <string>
#include <vector>

using gliss_native::CandidateResult;
using gliss_native::DtwDecoder;

namespace {
jstring utf8ToJString(JNIEnv* env, const std::string& utf8) {
    std::vector<jchar> u16;
    u16.reserve(utf8.size());
    const unsigned char* s = reinterpret_cast<const unsigned char*>(utf8.data());
    size_t i = 0;
    const size_t len = utf8.size();
    while (i < len) {
        uint32_t cp = 0;
        unsigned char c = s[i];
        if (c < 0x80) {
            cp = c;
            i += 1;
        } else if ((c & 0xE0) == 0xC0 && i + 1 < len) {
            cp = ((c & 0x1F) << 6) | (s[i + 1] & 0x3F);
            i += 2;
        } else if ((c & 0xF0) == 0xE0 && i + 2 < len) {
            cp = ((c & 0x0F) << 12) | ((s[i + 1] & 0x3F) << 6) | (s[i + 2] & 0x3F);
            i += 3;
        } else if ((c & 0xF8) == 0xF0 && i + 3 < len) {
            cp = ((c & 0x07) << 18) | ((s[i + 1] & 0x3F) << 12)
                 | ((s[i + 2] & 0x3F) << 6) | (s[i + 3] & 0x3F);
            i += 4;
        } else {
            cp = 0xFFFD;
            i += 1;
        }
        if (cp <= 0xFFFF) {
            u16.push_back(static_cast<jchar>(cp));
        } else {
            cp -= 0x10000;
            u16.push_back(static_cast<jchar>(0xD800 + (cp >> 10)));
            u16.push_back(static_cast<jchar>(0xDC00 + (cp & 0x3FF)));
        }
    }
    return env->NewString(u16.data(), static_cast<jsize>(u16.size()));
}

jobjectArray toJniStringArrayAndScores(
        JNIEnv* env, const std::vector<CandidateResult>& results, jfloatArray outScores) {
    jclass str_cls = env->FindClass("java/lang/String");
    jsize n = static_cast<jsize>(results.size());
    if (outScores) {
        n = std::min(n, env->GetArrayLength(outScores));
    }
    jobjectArray out_words = env->NewObjectArray(n, str_cls, nullptr);
    if (outScores && n > 0) {
        jfloat* sc = env->GetFloatArrayElements(outScores, nullptr);
        for (jsize i = 0; i < n; ++i) {
            sc[i] = results[i].score;
        }
        env->ReleaseFloatArrayElements(outScores, sc, 0);
    }
    for (jsize i = 0; i < n; ++i) {
        jstring s = utf8ToJString(env, results[i].word);
        env->SetObjectArrayElement(out_words, i, s);
        env->DeleteLocalRef(s);
    }
    return out_words;
}

std::string toStdString(JNIEnv* env, jstring js) {
    if (!js) return std::string();
    const char* utf = env->GetStringUTFChars(js, nullptr);
    std::string out = utf ? utf : "";
    if (utf) env->ReleaseStringUTFChars(js, utf);
    return out;
}
} // namespace

static std::vector<std::string> toStdStrings(JNIEnv* env, jobjectArray words) {
    std::vector<std::string> out;
    if (!words) return out;
    const jsize n = env->GetArrayLength(words);
    out.reserve(static_cast<size_t>(n));
    for (jsize i = 0; i < n; ++i) {
        auto jstr = static_cast<jstring>(env->GetObjectArrayElement(words, i));
        if (!jstr) continue;
        out.push_back(toStdString(env, jstr));
        env->DeleteLocalRef(jstr);
    }
    return out;
}

extern "C" {

JNIEXPORT jlong JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeCreate(JNIEnv*, jclass) {
    return reinterpret_cast<jlong>(new DtwDecoder());
}

JNIEXPORT void JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeDestroy(JNIEnv*, jclass, jlong handle) {
    delete reinterpret_cast<DtwDecoder*>(handle);
}

JNIEXPORT void JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeLoadTsvUtf8(
        JNIEnv* env, jclass, jlong handle, jbyteArray tsvBytes, jobjectArray customWords) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    if (!decoder || !tsvBytes) return;

    const std::vector<std::string> custom = toStdStrings(env, customWords);
    const jsize len = env->GetArrayLength(tsvBytes);
    jbyte* ptr = env->GetByteArrayElements(tsvBytes, nullptr);
    decoder->loadTsvUtf8(reinterpret_cast<const char*>(ptr), static_cast<size_t>(len), custom);
    env->ReleaseByteArrayElements(tsvBytes, ptr, JNI_ABORT);
}

JNIEXPORT void JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeSetCustomWords(
        JNIEnv* env, jclass, jlong handle, jobjectArray words) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    if (decoder) decoder->setCustomWords(toStdStrings(env, words));
}

JNIEXPORT jboolean JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeSaveDictionary(
        JNIEnv* env, jclass, jlong handle, jstring path, jlong stamp) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    return decoder && path && decoder->saveDictionary(toStdString(env, path), static_cast<uint64_t>(stamp))
            ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeLoadDictionary(
        JNIEnv* env, jclass, jlong handle, jstring path, jlong stamp) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    return decoder && path && decoder->loadDictionary(toStdString(env, path), static_cast<uint64_t>(stamp))
            ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeSwapDictionary(JNIEnv*, jclass, jlong handle, jlong other) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    auto* from = reinterpret_cast<DtwDecoder*>(other);
    if (decoder && from) decoder->swapDictionary(*from);
}

JNIEXPORT jobjectArray JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeSpelledAs(
        JNIEnv* env, jclass, jlong handle, jstring typed, jstring context, jfloatArray outScores) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    if (!decoder || !typed) {
        return env->NewObjectArray(0, env->FindClass("java/lang/String"), nullptr);
    }
    return toJniStringArrayAndScores(
            env, decoder->spelledAs(toStdString(env, typed), toStdString(env, context)), outScores);
}

JNIEXPORT void JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeUpdateLayout(
        JNIEnv* env, jclass, jlong handle, jfloatArray keyX, jfloatArray keyY, jbooleanArray hasKey, jfloat keyWidthPx) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    if (!decoder || !keyX || !keyY || !hasKey) return;

    jfloat* kx = env->GetFloatArrayElements(keyX, nullptr);
    jfloat* ky = env->GetFloatArrayElements(keyY, nullptr);
    jboolean* hk = env->GetBooleanArrayElements(hasKey, nullptr);

    const int n = std::min<int>(DtwDecoder::kKeys, std::min(env->GetArrayLength(keyX), std::min(
            env->GetArrayLength(keyY), env->GetArrayLength(hasKey))));
    bool has_key_bool[DtwDecoder::kKeys]{};
    for (int i = 0; i < n; ++i) {
        has_key_bool[i] = (hk[i] == JNI_TRUE);
    }
    decoder->updateLayout(kx, ky, has_key_bool, keyWidthPx, n);

    env->ReleaseFloatArrayElements(keyX, kx, JNI_ABORT);
    env->ReleaseFloatArrayElements(keyY, ky, JNI_ABORT);
    env->ReleaseBooleanArrayElements(hasKey, hk, JNI_ABORT);
}

JNIEXPORT jobjectArray JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeDecode(
        JNIEnv* env, jclass, jlong handle, jfloatArray rawX, jfloatArray rawY, jint pointCount, jint maxResults,
        jstring context, jfloatArray outScores) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    if (!decoder || !rawX || !rawY) {
        return env->NewObjectArray(0, env->FindClass("java/lang/String"), nullptr);
    }
    const std::string ctx = toStdString(env, context);
    jfloat* rx = env->GetFloatArrayElements(rawX, nullptr);
    jfloat* ry = env->GetFloatArrayElements(rawY, nullptr);
    std::vector<CandidateResult> results = decoder->decode(
            rx, ry, static_cast<int>(pointCount), static_cast<int>(maxResults), ctx);
    env->ReleaseFloatArrayElements(rawX, rx, JNI_ABORT);
    env->ReleaseFloatArrayElements(rawY, ry, JNI_ABORT);

    return toJniStringArrayAndScores(env, results, outScores);
}

JNIEXPORT jobjectArray JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativePredictPrefix(
        JNIEnv* env, jclass, jlong handle, jstring prefix, jint maxResults, jstring context, jfloatArray outScores) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    if (!decoder || !prefix) {
        return env->NewObjectArray(0, env->FindClass("java/lang/String"), nullptr);
    }
    std::vector<CandidateResult> results = decoder->predictPrefix(
            toStdString(env, prefix), static_cast<int>(maxResults), toStdString(env, context));
    return toJniStringArrayAndScores(env, results, outScores);
}

JNIEXPORT jstring JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeAutoCorrect(
        JNIEnv* env, jclass, jlong handle, jstring typed, jstring context) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    if (!decoder || !typed) return env->NewStringUTF("");
    std::string w = decoder->autoCorrect(toStdString(env, typed), toStdString(env, context));
    return env->NewStringUTF(w.c_str());
}

JNIEXPORT jobjectArray JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativePredictNext(
        JNIEnv* env, jclass, jlong handle, jstring context, jint maxResults, jfloatArray outScores) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    if (!decoder) {
        return env->NewObjectArray(0, env->FindClass("java/lang/String"), nullptr);
    }
    std::vector<CandidateResult> results = decoder->predictNext(toStdString(env, context), static_cast<int>(maxResults));
    return toJniStringArrayAndScores(env, results, outScores);
}

JNIEXPORT void JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeSetUserBonus(
        JNIEnv* env, jclass, jlong handle, jstring prev, jstring word, jfloat bonus) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    if (!decoder || !word) return;
    decoder->setUserBonus(toStdString(env, prev), toStdString(env, word), static_cast<float>(bonus));
}

JNIEXPORT void JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeClearUserBonuses(JNIEnv*, jclass, jlong handle) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    if (decoder) decoder->clearUserBonuses();
}

JNIEXPORT void JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeLearnTrace(
        JNIEnv* env, jclass, jlong handle, jfloatArray rawX, jfloatArray rawY, jstring word, jboolean corrected) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    if (!decoder || !rawX || !rawY || !word) return;
    const jsize n = std::min(env->GetArrayLength(rawX), env->GetArrayLength(rawY));
    jfloat* rx = env->GetFloatArrayElements(rawX, nullptr);
    jfloat* ry = env->GetFloatArrayElements(rawY, nullptr);
    decoder->learnTrace(rx, ry, static_cast<int>(n), toStdString(env, word), corrected == JNI_TRUE);
    env->ReleaseFloatArrayElements(rawX, rx, JNI_ABORT);
    env->ReleaseFloatArrayElements(rawY, ry, JNI_ABORT);
}

JNIEXPORT jbyteArray JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeExportTraceMemory(JNIEnv* env, jclass, jlong handle) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    const std::string s = decoder ? decoder->exportTraceMemory() : std::string();
    jbyteArray out = env->NewByteArray(static_cast<jsize>(s.size()));
    env->SetByteArrayRegion(out, 0, static_cast<jsize>(s.size()), reinterpret_cast<const jbyte*>(s.data()));
    return out;
}

JNIEXPORT void JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeImportTraceMemory(
        JNIEnv* env, jclass, jlong handle, jbyteArray utf8) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    if (!decoder || !utf8) return;
    const jsize n = env->GetArrayLength(utf8);
    std::string s(static_cast<size_t>(n), '\0');
    env->GetByteArrayRegion(utf8, 0, n, reinterpret_cast<jbyte*>(&s[0]));
    decoder->importTraceMemory(s);
}

JNIEXPORT jint JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeNextCharMask(JNIEnv* env, jclass, jlong handle, jstring prefix) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    if (!decoder || !prefix) return 0;
    return static_cast<jint>(decoder->nextValidCharsMask(toStdString(env, prefix)));
}

JNIEXPORT jboolean JNICALL
Java_io_github_dizi0_gliss_engine_NativeDtwBridge_nativeHasWord(JNIEnv* env, jclass, jlong handle, jstring word) {
    auto* decoder = reinterpret_cast<DtwDecoder*>(handle);
    return decoder && word && decoder->hasWord(toStdString(env, word)) ? JNI_TRUE : JNI_FALSE;
}

} // extern "C"
