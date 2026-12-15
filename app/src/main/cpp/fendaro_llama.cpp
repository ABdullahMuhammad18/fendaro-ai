// Fendaro AI — on-device GGUF inference bridge (llama.cpp <-> Kotlin)
//
// Design:
//  * One model + one context loaded at a time (phone RAM is shared with the OS).
//  * Every generate() call receives the full chat (roles + contents). The prompt is
//    rendered with the model's own chat template (Jinja, from the GGUF metadata),
//    tokenized, and compared with the tokens already in the KV cache. Only the
//    differing suffix is decoded, so multi-turn chats do not re-process history.
//  * Tokens are streamed back as UTF-8 byte arrays (never NewStringUTF, which breaks
//    on 4-byte sequences such as emoji) through a Kotlin callback that can stop
//    generation by returning false.

#include <jni.h>
#include <atomic>
#include <chrono>
#include <cstdio>
#include <mutex>
#include <string>
#include <vector>
#include <exception>
#include <unistd.h>

#include "llama.h"
#include "common.h"
#include "chat.h"
#include "sampling.h"

#ifdef __ANDROID__
#include <android/log.h>
#define TAG "FendaroLlama"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN, TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)
#else
#define LOGI(...) do { fprintf(stderr, __VA_ARGS__); fprintf(stderr, "\n"); } while (0)
#define LOGW(...) LOGI(__VA_ARGS__)
#define LOGE(...) LOGI(__VA_ARGS__)
#endif

namespace {

// Status codes shared with LlamaNative.kt
constexpr int ST_DONE          = 0;   // end-of-generation token
constexpr int ST_MAX_TOKENS    = 1;   // hit max output length
constexpr int ST_STOPPED       = 2;   // user pressed stop / callback returned false
constexpr int ST_CONTEXT_FULL  = 3;   // KV cache full
constexpr int ERR_NOT_LOADED   = -1;
constexpr int ERR_TEMPLATE     = -2;
constexpr int ERR_PROMPT_LONG  = -3;
constexpr int ERR_DECODE       = -4;
constexpr int ERR_EXCEPTION    = -5;
constexpr int ERR_LOAD_MODEL   = -10;
constexpr int ERR_LOAD_CONTEXT = -11;

std::mutex                       g_mutex;
std::atomic<bool>                g_stop{false};
bool                             g_backend_ready = false;
llama_model                    * g_model = nullptr;
llama_context                  * g_ctx   = nullptr;
common_chat_templates_ptr        g_tmpls;
std::vector<llama_token>         g_cache;      // tokens currently held in KV cache (seq 0)
int                              g_n_batch = 512;

struct Stats {
    double prompt_tokens = 0;
    double reused_tokens = 0;
    double gen_tokens    = 0;
    double prompt_ms     = 0;
    double gen_ms        = 0;
} g_stats;

#ifdef __ANDROID__
void android_log_cb(ggml_log_level level, const char * text, void *) {
    int prio = ANDROID_LOG_DEBUG;
    if (level == GGML_LOG_LEVEL_ERROR) prio = ANDROID_LOG_ERROR;
    else if (level == GGML_LOG_LEVEL_WARN) prio = ANDROID_LOG_WARN;
    else if (level == GGML_LOG_LEVEL_INFO) prio = ANDROID_LOG_INFO;
    __android_log_write(prio, "llama.cpp", text);
}
#endif

double now_ms() {
    using namespace std::chrono;
    return (double) duration_cast<microseconds>(steady_clock::now().time_since_epoch()).count() / 1000.0;
}

std::string jstr(JNIEnv * env, jstring s) {
    if (!s) return {};
    // Kotlin passes UTF-8 bytes for message text, but paths/roles are ASCII-safe here.
    const char * c = env->GetStringUTFChars(s, nullptr);
    std::string out(c ? c : "");
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

std::string jbytes_to_string(JNIEnv * env, jbyteArray arr) {
    if (!arr) return {};
    const jsize n = env->GetArrayLength(arr);
    std::string out((size_t) n, '\0');
    if (n > 0) env->GetByteArrayRegion(arr, 0, n, reinterpret_cast<jbyte *>(&out[0]));
    return out;
}

// Length of the longest prefix of `s` made of complete UTF-8 sequences.
size_t valid_utf8_prefix(const std::string & s) {
    size_t i = 0, last_ok = 0;
    const size_t n = s.size();
    while (i < n) {
        const unsigned char c = (unsigned char) s[i];
        size_t len;
        if (c < 0x80) len = 1;
        else if ((c & 0xE0) == 0xC0) len = 2;
        else if ((c & 0xF0) == 0xE0) len = 3;
        else if ((c & 0xF8) == 0xF0) len = 4;
        else { len = 1; } // invalid lead byte: pass through as a single byte
        if (i + len > n) break; // incomplete sequence at the end
        i += len;
        last_ok = i;
    }
    return last_ok;
}

void free_all() {
    g_tmpls.reset();
    if (g_ctx)   { llama_free(g_ctx);         g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    g_cache.clear();
}

// Builds the chat messages from parallel Java arrays (roles: String[], contents: byte[][] UTF-8).
std::vector<common_chat_msg> read_messages(JNIEnv * env, jobjectArray roles, jobjectArray contents) {
    std::vector<common_chat_msg> msgs;
    const jsize n = env->GetArrayLength(roles);
    msgs.reserve((size_t) n);
    for (jsize i = 0; i < n; i++) {
        auto jr = (jstring)    env->GetObjectArrayElement(roles, i);
        auto jc = (jbyteArray) env->GetObjectArrayElement(contents, i);
        common_chat_msg m;
        m.role    = jstr(env, jr);
        m.content = jbytes_to_string(env, jc);
        msgs.push_back(std::move(m));
        env->DeleteLocalRef(jr);
        env->DeleteLocalRef(jc);
    }
    return msgs;
}

bool render_prompt(const std::vector<common_chat_msg> & msgs, bool thinking, std::string & out, std::string & err) {
    common_chat_templates_inputs in;
    in.messages              = msgs;
    in.add_generation_prompt = true;
    in.use_jinja             = true;
    in.enable_thinking       = thinking;
    try {
        auto p = common_chat_templates_apply(g_tmpls.get(), in);
        out = p.prompt.str();
        return true;
    } catch (const std::exception & e) {
        err = e.what();
        LOGW("jinja template failed (%s), falling back to legacy formatter", e.what());
    }
    try {
        in.use_jinja = false;
        auto p = common_chat_templates_apply(g_tmpls.get(), in);
        out = p.prompt.str();
        return true;
    } catch (const std::exception & e) {
        err = e.what();
    }
    return false;
}

bool decode_tokens(const std::vector<llama_token> & tokens, size_t from) {
    common_batch batch(g_ctx);
    for (size_t i = from; i < tokens.size(); i += (size_t) g_n_batch) {
        if (g_stop.load()) return false;
        batch.clear();
        const size_t n = std::min((size_t) g_n_batch, tokens.size() - i);
        for (size_t j = 0; j < n; j++) {
            const size_t idx = i + j;
            batch.add(tokens[idx], (llama_pos) idx, 0, idx == tokens.size() - 1);
        }
        if (llama_process(g_ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
            LOGE("llama_process failed during prompt decode at %zu", i);
            return false;
        }
    }
    return true;
}

} // namespace

extern "C" {

JNIEXPORT void JNICALL
Java_online_fendaro_ai_llm_local_LlamaNative_nativeInit(JNIEnv * env, jobject, jstring nativeLibDir) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_backend_ready) return;
#ifdef __ANDROID__
    llama_log_set(android_log_cb, nullptr);
#endif
    const std::string dir = jstr(env, nativeLibDir);
    if (!dir.empty()) ggml_backend_load_all_from_path(dir.c_str());
    llama_backend_init();
    g_backend_ready = true;
    LOGI("backend ready: %s", llama_print_system_info());
}

JNIEXPORT jint JNICALL
Java_online_fendaro_ai_llm_local_LlamaNative_nativeLoad(JNIEnv * env, jobject, jstring jpath,
                                                       jint nCtx, jint nThreads, jint nBatch, jboolean useMmap) {
    std::lock_guard<std::mutex> lock(g_mutex);
    try {
        free_all();
        const std::string path = jstr(env, jpath);

        llama_model_params mp = llama_model_default_params();
        mp.load_mode    = useMmap == JNI_TRUE ? LLAMA_LOAD_MODE_MMAP : LLAMA_LOAD_MODE_NONE;
        mp.n_gpu_layers = 0; // CPU backends only (most reliable on Exynos/Mali)
        g_model = llama_model_load_from_file(path.c_str(), mp);
        if (!g_model) { LOGE("failed to load model %s", path.c_str()); return ERR_LOAD_MODEL; }

        const int train_ctx = llama_model_n_ctx_train(g_model);
        int n_ctx = nCtx > 0 ? nCtx : 4096;
        if (train_ctx > 0 && n_ctx > train_ctx) n_ctx = train_ctx;

        int threads = nThreads > 0 ? nThreads : 4;
        g_n_batch = nBatch > 0 ? nBatch : 512;

        llama_context_params cp = llama_context_default_params();
        cp.n_ctx           = (uint32_t) n_ctx;
        cp.n_batch         = (uint32_t) g_n_batch;
        cp.n_ubatch        = (uint32_t) g_n_batch;
        cp.n_threads       = threads;
        cp.n_threads_batch = threads;
        g_ctx = llama_init_from_model(g_model, cp);
        if (!g_ctx) { free_all(); return ERR_LOAD_CONTEXT; }

        g_tmpls = common_chat_templates_init(g_model, "");
        g_cache.clear();
        LOGI("model loaded: ctx=%d threads=%d batch=%d", n_ctx, threads, g_n_batch);
        return 0;
    } catch (const std::exception & e) {
        LOGE("load exception: %s", e.what());
        free_all();
        return ERR_EXCEPTION;
    }
}

JNIEXPORT jboolean JNICALL
Java_online_fendaro_ai_llm_local_LlamaNative_nativeIsLoaded(JNIEnv *, jobject) {
    return (g_model && g_ctx) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jstring JNICALL
Java_online_fendaro_ai_llm_local_LlamaNative_nativeModelInfo(JNIEnv * env, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model) return env->NewStringUTF("");
    char desc[256] = {0};
    llama_model_desc(g_model, desc, sizeof(desc));
    const bool has_tmpl = g_tmpls && common_chat_templates_was_explicit(g_tmpls.get());
    char buf[768];
    snprintf(buf, sizeof(buf),
             "{\"desc\":\"%s\",\"sizeBytes\":%llu,\"params\":%llu,\"trainCtx\":%d,\"ctx\":%u,\"hasTemplate\":%s}",
             desc,
             (unsigned long long) llama_model_size(g_model),
             (unsigned long long) llama_model_n_params(g_model),
             llama_model_n_ctx_train(g_model),
             g_ctx ? llama_n_ctx(g_ctx) : 0u,
             has_tmpl ? "true" : "false");
    return env->NewStringUTF(buf);
}

JNIEXPORT jint JNICALL
Java_online_fendaro_ai_llm_local_LlamaNative_nativeContextSize(JNIEnv *, jobject) {
    return g_ctx ? (jint) llama_n_ctx(g_ctx) : 0;
}

JNIEXPORT jint JNICALL
Java_online_fendaro_ai_llm_local_LlamaNative_nativeCountTokens(JNIEnv * env, jobject,
                                                              jobjectArray roles, jobjectArray contents,
                                                              jboolean thinking) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_model || !g_ctx) return ERR_NOT_LOADED;
    try {
        auto msgs = read_messages(env, roles, contents);
        std::string prompt, err;
        if (!render_prompt(msgs, thinking == JNI_TRUE, prompt, err)) return ERR_TEMPLATE;
        auto toks = common_tokenize(g_ctx, prompt, true, true);
        return (jint) toks.size();
    } catch (const std::exception & e) {
        LOGE("count exception: %s", e.what());
        return ERR_EXCEPTION;
    }
}

JNIEXPORT jint JNICALL
Java_online_fendaro_ai_llm_local_LlamaNative_nativeGenerate(JNIEnv * env, jobject,
                                                           jobjectArray roles, jobjectArray contents,
                                                           jfloat temp, jfloat topP, jint topK, jfloat minP,
                                                           jfloat repeatPenalty, jint maxTokens,
                                                           jboolean thinking, jobject callback) {
    std::lock_guard<std::mutex> lock(g_mutex);
    g_stop.store(false);
    g_stats = Stats{};
    if (!g_model || !g_ctx) return ERR_NOT_LOADED;

    jclass cbClass = env->GetObjectClass(callback);
    jmethodID onToken = env->GetMethodID(cbClass, "onToken", "([B)Z");
    if (!onToken) return ERR_EXCEPTION;

    common_sampler * smpl = nullptr;
    int status = ST_DONE;
    try {
        auto msgs = read_messages(env, roles, contents);
        std::string prompt, err;
        if (!render_prompt(msgs, thinking == JNI_TRUE, prompt, err)) {
            LOGE("template error: %s", err.c_str());
            return ERR_TEMPLATE;
        }

        auto tokens = common_tokenize(g_ctx, prompt, true, true);
        const int n_ctx = (int) llama_n_ctx(g_ctx);
        if (tokens.empty()) return ERR_TEMPLATE;
        if ((int) tokens.size() >= n_ctx - 8) return ERR_PROMPT_LONG;

        // ---- prompt cache reuse: keep the longest common prefix already in KV ----
        size_t n_keep = 0;
        while (n_keep < g_cache.size() && n_keep < tokens.size() && g_cache[n_keep] == tokens[n_keep]) n_keep++;
        if (n_keep == tokens.size()) n_keep = tokens.size() - 1; // need logits for the last token
        llama_memory_t mem = llama_get_memory(g_ctx);
        if (!llama_memory_seq_rm(mem, 0, (llama_pos) n_keep, -1)) {
            // Some architectures (recurrent / hybrid) cannot drop a partial sequence.
            llama_memory_clear(mem, false);
            n_keep = 0;
        }
        g_cache.resize(n_keep);

        const double t0 = now_ms();
        if (!decode_tokens(tokens, n_keep)) {
            llama_memory_clear(mem, false);
            g_cache.clear();
            return g_stop.load() ? ST_STOPPED : ERR_DECODE;
        }
        g_cache = tokens;
        g_stats.prompt_tokens = (double) tokens.size();
        g_stats.reused_tokens = (double) n_keep;
        g_stats.prompt_ms     = now_ms() - t0;

        // ---- sampling ----
        common_params_sampling sp;
        sp.temp           = temp;
        sp.top_p          = topP;
        sp.top_k          = topK;
        sp.min_p          = minP;
        sp.penalty_repeat = repeatPenalty;
        sp.penalty_last_n = 64;
        smpl = common_sampler_init(g_model, sp);
        if (!smpl) return ERR_EXCEPTION;

        const llama_vocab * vocab = llama_model_get_vocab(g_model);
        common_batch batch(g_ctx);
        std::string pending;
        int n_gen = 0;
        const double t1 = now_ms();

        auto emit = [&](const std::string & text) -> bool {
            if (text.empty()) return true;
            jbyteArray arr = env->NewByteArray((jsize) text.size());
            env->SetByteArrayRegion(arr, 0, (jsize) text.size(), reinterpret_cast<const jbyte *>(text.data()));
            const jboolean keep = env->CallBooleanMethod(callback, onToken, arr);
            env->DeleteLocalRef(arr);
            if (env->ExceptionCheck()) { env->ExceptionClear(); return false; }
            return keep == JNI_TRUE;
        };

        while (true) {
            if (g_stop.load())                         { status = ST_STOPPED;      break; }
            if (maxTokens > 0 && n_gen >= maxTokens)   { status = ST_MAX_TOKENS;   break; }
            if ((int) g_cache.size() >= n_ctx - 1)     { status = ST_CONTEXT_FULL; break; }

            const llama_token id = common_sampler_sample(smpl, g_ctx, -1);
            common_sampler_accept(smpl, id, true);
            if (llama_vocab_is_eog(vocab, id))         { status = ST_DONE;         break; }

            pending += common_token_to_piece(g_ctx, id, false);
            const size_t ok = valid_utf8_prefix(pending);
            if (ok > 0) {
                const bool keep = emit(pending.substr(0, ok));
                pending.erase(0, ok);
                if (!keep) { g_stop.store(true); }
            }

            batch.clear();
            batch.add(id, (llama_pos) g_cache.size(), 0, true);
            if (llama_process(g_ctx, LLAMA_PROCESS_TYPE_DECODE, batch.get()) != 0) {
                status = ERR_DECODE;
                break;
            }
            g_cache.push_back(id);
            n_gen++;
        }
        if (!pending.empty()) emit(pending);
        g_stats.gen_tokens = (double) n_gen;
        g_stats.gen_ms     = now_ms() - t1;
    } catch (const std::exception & e) {
        LOGE("generate exception: %s", e.what());
        status = ERR_EXCEPTION;
        if (g_ctx) llama_memory_clear(llama_get_memory(g_ctx), false);
        g_cache.clear();
    }
    if (smpl) common_sampler_free(smpl);
    return status;
}

JNIEXPORT void JNICALL
Java_online_fendaro_ai_llm_local_LlamaNative_nativeStop(JNIEnv *, jobject) {
    g_stop.store(true);
}

JNIEXPORT jdoubleArray JNICALL
Java_online_fendaro_ai_llm_local_LlamaNative_nativeStats(JNIEnv * env, jobject) {
    jdouble vals[5] = { g_stats.prompt_tokens, g_stats.reused_tokens, g_stats.gen_tokens,
                        g_stats.prompt_ms, g_stats.gen_ms };
    jdoubleArray arr = env->NewDoubleArray(5);
    env->SetDoubleArrayRegion(arr, 0, 5, vals);
    return arr;
}

JNIEXPORT void JNICALL
Java_online_fendaro_ai_llm_local_LlamaNative_nativeClearCache(JNIEnv *, jobject) {
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_ctx) llama_memory_clear(llama_get_memory(g_ctx), false);
    g_cache.clear();
}

JNIEXPORT void JNICALL
Java_online_fendaro_ai_llm_local_LlamaNative_nativeUnload(JNIEnv *, jobject) {
    g_stop.store(true);
    std::lock_guard<std::mutex> lock(g_mutex);
    free_all();
}

JNIEXPORT jstring JNICALL
Java_online_fendaro_ai_llm_local_LlamaNative_nativeSystemInfo(JNIEnv * env, jobject) {
    return env->NewStringUTF(llama_print_system_info());
}

} // extern "C"
