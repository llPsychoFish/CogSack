#include <jni.h>
#include <algorithm>
#include <atomic>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>
#include <sys/stat.h>
#include <unistd.h>
#include <vector>
#include <android/log.h>
#include "llama.h"

// File-level statics for model, context and sampler (one model at a time).
// Guarded by g_state_mutex so loadModel/unload cannot free while generate() runs.
static struct llama_model *  g_model   = nullptr;
static struct llama_context * g_ctx     = nullptr;
static struct llama_sampler * g_sampler = nullptr;
static struct llama_sampler * g_grammar_sampler = nullptr;
static const struct llama_vocab * g_vocab = nullptr;
static std::atomic<bool> g_cancel_flag{false};
// generation-in-flight: generate() holds g_state_mutex for its whole run, so
// unload()/loadModel() are serialised against it by the mutex. The flag is kept
// for logs/diagnostics and to short-circuit loadModel() refusal paths.
static std::atomic<bool> g_generation_in_flight{false};
static std::mutex g_state_mutex;
// Last error code surfaced to Kotlin via nativeLastError():
//   0 = success
//   1 = llama_decode returned 1 (no KV slot)
//   2 = llama_decode returned 2 (abort)
//  -1 = llama_decode returned < 0 (invalid batch / fatal)
//  -2 = prompt does not fit in n_ctx
//  -3 = prompt + max_tokens exceeds n_ctx
//  -4 = model not loaded / bad argument
//  -5 = insufficient available RAM to load model safely
//  -6 = invalid, missing, empty, or unreadable model file
//  -7 = loadModel refused because generation is in flight
//  -8 = llama_model_load_from_file returned null (model allocation failed)
//  -9 = llama_init_from_model returned null (context initialization failed)
// -10 = llama_sampler_init_greedy returned null (sampler initialization failed)
static std::atomic<int> g_last_error{0};

static long long read_mem_available_bytes() {
    FILE* f = std::fopen("/proc/meminfo", "r");
    if (!f) return -1;
    char line[256];
    long long avail_kb = -1;
    while (std::fgets(line, sizeof(line), f)) {
        long long kb = 0;
        if (std::sscanf(line, "MemAvailable: %lld kB", &kb) == 1) {
            avail_kb = kb;
            break;
        }
    }
    std::fclose(f);
    return avail_kb > 0 ? avail_kb * 1024LL : -1;
}

// Build a plain llama_batch over `tokens`. `pos` is intentionally null: the
// pinned llama.cpp derives positions from the context's KV cache
// (llama_batch_compat::init), which keeps them contiguous across successive
// decode calls, including the prompt chunks decoded below. `logits` is set for
// the final token so llama_sampler_sample(ctx, -1) can read its output.
static struct llama_batch make_batch(
        std::vector<llama_token> & tokens,
        std::vector<int8_t> & logits) {
    struct llama_batch batch{};
    batch.n_tokens = static_cast<int32_t>(tokens.size());
    batch.token    = tokens.empty() ? nullptr : tokens.data();
    batch.embd     = nullptr;
    batch.pos      = nullptr;
    batch.n_seq_id = nullptr;
    batch.seq_id   = nullptr;
    batch.logits   = logits.empty() ? nullptr : logits.data();
    return batch;
}

// Tracer export: returns llama.cpp version string
extern "C" JNIEXPORT jstring JNICALL
Java_com_cogsack_app_inference_NativeBridge_nativeVersion(JNIEnv* env, jclass clazz) {
    const char* version = llama_print_system_info();
    return env->NewStringUTF(version);
}

// Last error code from the most recent generate()/generateWithGrammar() call.
// Kotlin side uses this to distinguish decode failure from empty output.
extern "C" JNIEXPORT jint JNICALL
Java_com_cogsack_app_inference_NativeBridge_nativeLastError(JNIEnv* env, jclass clazz) {
    return static_cast<jint>(g_last_error.load());
}

// Load model from GGUF file
extern "C" JNIEXPORT jboolean JNICALL
Java_com_cogsack_app_inference_NativeBridge_loadModel(JNIEnv* env, jclass clazz, jstring path, jint n_ctx) {
    std::lock_guard<std::mutex> lock(g_state_mutex);

    // Refuse to load while a generation is in flight.
    if (g_generation_in_flight.load()) {
        g_last_error = -7;
        __android_log_print(ANDROID_LOG_WARN, "CogSackSpike", "loadModel refused: generation in flight");
        return JNI_FALSE;
    }

    g_last_error = 0;

    // llama_backend_init() is idempotent in the pinned version; call it once
    // before any model work so CPU backend state is initialised.
    static bool backend_ready = false;
    if (!backend_ready) {
        llama_backend_init();
        backend_ready = true;
    }

    const char* model_path = env->GetStringUTFChars(path, nullptr);
    if (!model_path) {
        g_last_error = -6;
        __android_log_print(ANDROID_LOG_ERROR, "CogSackSpike", "loadModel refused: null or invalid path");
        return JNI_FALSE;
    }

    struct stat st{};
    if (stat(model_path, &st) != 0 || !S_ISREG(st.st_mode) || st.st_size <= 0 || access(model_path, R_OK) != 0) {
        __android_log_print(ANDROID_LOG_ERROR, "CogSackSpike", "loadModel refused: unreadable, non-regular, or empty file");
        env->ReleaseStringUTFChars(path, model_path);
        g_last_error = -6;
        return JNI_FALSE;
    }

    const int ctx_val = n_ctx > 0 ? n_ctx : 2048;
    const long long runtime_floor = 96LL * 1024LL * 1024LL + static_cast<long long>(ctx_val) * 16LL * 1024LL;
    const long long mem_avail = read_mem_available_bytes();
    if (mem_avail > 0 && static_cast<long long>(st.st_size) + runtime_floor > mem_avail) {
        __android_log_print(
            ANDROID_LOG_ERROR,
            "CogSackSpike",
            "loadModel refused: file=%lld + floor=%lld exceeds MemAvailable=%lld (n_ctx=%d)",
            static_cast<long long>(st.st_size),
            runtime_floor,
            mem_avail,
            ctx_val
        );
        env->ReleaseStringUTFChars(path, model_path);
        g_last_error = -5;
        return JNI_FALSE;
    }

    // Clean up any existing model
    if (g_sampler) {
        llama_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    if (g_grammar_sampler) {
        llama_sampler_free(g_grammar_sampler);
        g_grammar_sampler = nullptr;
    }
    if (g_ctx) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_vocab = nullptr;

    // Model params
    struct llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0; // CPU only

    g_model = llama_model_load_from_file(model_path, model_params);
    env->ReleaseStringUTFChars(path, model_path);

    if (!g_model) {
        g_last_error = -8;
        __android_log_print(ANDROID_LOG_ERROR, "CogSackSpike", "llama_model_load_from_file returned null");
        return JNI_FALSE;
    }

    g_vocab = llama_model_get_vocab(g_model);

    // Context params. n_batch is the maximum number of tokens per decode call;
    // decode_loop() chunks longer prompts to respect it.
    struct llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx  = ctx_val;
    ctx_params.n_batch = 512;

    g_ctx = llama_init_from_model(g_model, ctx_params);
    if (!g_ctx) {
        llama_model_free(g_model);
        g_model = nullptr;
        g_vocab = nullptr;
        g_last_error = -9;
        __android_log_print(ANDROID_LOG_ERROR, "CogSackSpike", "llama_init_from_model returned null (n_ctx=%d)", ctx_val);
        return JNI_FALSE;
    }

    // Greedy sampler for unconstrained generation.
    g_sampler = llama_sampler_init_greedy();
    if (!g_sampler) {
        llama_free(g_ctx);
        g_ctx = nullptr;
        llama_model_free(g_model);
        g_model = nullptr;
        g_vocab = nullptr;
        g_last_error = -10;
        __android_log_print(ANDROID_LOG_ERROR, "CogSackSpike", "llama_sampler_init_greedy returned null");
        return JNI_FALSE;
    }

    g_last_error = 0;
    __android_log_print(ANDROID_LOG_INFO, "CogSackSpike",
                        "model loaded: n_ctx=%d n_batch=%d", ctx_params.n_ctx, ctx_params.n_batch);
    return JNI_TRUE;
}

// Common decode loop shared by generate() and generateWithGrammar().
// Returns UTF-8 output bytes; sets g_last_error on any failure.
//
// Pushes each decoded piece to a Kotlin callback as it is produced.
//
// The callback is invoked on the thread that entered JNI — always a JVM thread
// (the coroutine dispatcher thread), so no AttachCurrentThread is needed and no
// JNIEnv can outlive its call. Local references are released per token so a long
// generation cannot overflow the local reference table.
struct TokenEmitter {
    JNIEnv* env = nullptr;
    jobject callback = nullptr;
    jmethodID method = nullptr;

    // Returns false when the Kotlin side is unusable (exception thrown, OOM).
    bool emit(const std::string& piece) {
        if (env == nullptr || callback == nullptr || method == nullptr) return false;
        jstring text = env->NewStringUTF(piece.c_str());
        if (text == nullptr) {
            if (env->ExceptionCheck()) env->ExceptionClear();
            return false;
        }
        env->CallVoidMethod(callback, method, text);
        env->DeleteLocalRef(text);
        if (env->ExceptionCheck()) {
            env->ExceptionClear();
            return false;
        }
        return true;
    }
};

// Grammar filtering needs a selector at the end of the chain: a grammar sampler
// alone only filters logits, and llama_sampler_sample() aborts without one.
// Returns null on failure; the caller owns the returned sampler.
static struct llama_sampler* make_grammar_sampler(const struct llama_vocab* vocab, const std::string& grammar) {
    struct llama_sampler_chain_params chain_params = llama_sampler_chain_default_params();
    struct llama_sampler* chain = llama_sampler_chain_init(chain_params);
    if (!chain) return nullptr;

    struct llama_sampler* grammar_sampler = llama_sampler_init_grammar(vocab, grammar.c_str(), "root");
    if (!grammar_sampler) {
        llama_sampler_free(chain);
        return nullptr;
    }
    llama_sampler_chain_add(chain, grammar_sampler);

    struct llama_sampler* greedy = llama_sampler_init_greedy();
    if (!greedy) {
        llama_sampler_free(chain);
        return nullptr;
    }
    llama_sampler_chain_add(chain, greedy);
    return chain;
}

// The prompt is decoded in chunks of at most n_batch tokens (a single decode
// call rejects larger batches), then one token at a time is sampled/decoded.
// When `emitter` is non-null each sampled piece is also pushed to Kotlin.
static std::string decode_loop(
        JNIEnv* env,
        struct llama_sampler* sampler,
        const char* prompt_cstr,
        int prompt_len,
        int max_tokens,
        struct llama_context* ctx,
        struct llama_model* model,
        const struct llama_vocab* vocab,
        TokenEmitter* emitter) {

    g_last_error = 0;

    int n_prompt = -llama_tokenize(vocab, prompt_cstr, prompt_len, nullptr, 0, true, true);
    if (n_prompt <= 0) {
        g_last_error = -4;
        return "";
    }

    std::vector<llama_token> prompt_tokens(static_cast<size_t>(n_prompt));
    if (llama_tokenize(vocab, prompt_cstr, prompt_len, prompt_tokens.data(), n_prompt, true, true) != n_prompt) {
        g_last_error = -4;
        return "";
    }

    const int n_ctx   = static_cast<int>(llama_n_ctx(ctx));
    const int n_batch = static_cast<int>(llama_n_batch(ctx));
    if (n_ctx <= 0 || n_batch <= 0) {
        g_last_error = -1;
        __android_log_print(ANDROID_LOG_ERROR, "CogSackSpike",
                            "invalid context geometry: n_ctx=%d n_batch=%d", n_ctx, n_batch);
        return "";
    }

    // A prompt is limited only by n_ctx; longer prompts are chunked below.
    if (n_prompt > n_ctx) {
        g_last_error = -2;
        __android_log_print(ANDROID_LOG_ERROR, "CogSackSpike",
                            "prompt too long: %d tokens > n_ctx %d", n_prompt, n_ctx);
        return "";
    }

    // Validate prompt + max_tokens against n_ctx.
    if (n_prompt + max_tokens > n_ctx) {
        g_last_error = -3;
        __android_log_print(ANDROID_LOG_ERROR, "CogSackSpike",
                            "prompt + max_tokens (%d + %d) > n_ctx %d", n_prompt, max_tokens, n_ctx);
        return "";
    }

    // Clear the KV cache so each generate() call is an independent generation.
    llama_memory_clear(llama_get_memory(ctx), true);

    // Reset perf counters so stats() reports per-generation numbers.
    llama_perf_context_reset(ctx);

    g_generation_in_flight.store(true);
    g_cancel_flag.store(false);

    // Prompt pass: at most n_batch tokens per decode call.
    for (int offset = 0; offset < n_prompt; offset += n_batch) {
        const int count = std::min(n_batch, n_prompt - offset);
        std::vector<llama_token> chunk(prompt_tokens.begin() + offset,
                                       prompt_tokens.begin() + offset + count);
        std::vector<int8_t> chunk_logits(static_cast<size_t>(count), 0);
        chunk_logits.back() = 1;

        struct llama_batch batch = make_batch(chunk, chunk_logits);
        const int rc = llama_decode(ctx, batch);
        if (rc != 0) {
            g_last_error = (rc == 1) ? 1 : (rc == 2) ? 2 : -1;
            __android_log_print(ANDROID_LOG_ERROR, "CogSackSpike",
                                "llama_decode(prompt) returned %d (g_last_error=%d)",
                                rc, g_last_error.load());
            g_generation_in_flight.store(false);
            return "";
        }
        if (g_cancel_flag.load()) {
            g_generation_in_flight.store(false);
            return "";
        }
    }

    std::string output;
    std::vector<llama_token> step_tokens(1);
    std::vector<int8_t> step_logits(1, 1);

    for (int n_decode = 0; n_decode < max_tokens && !g_cancel_flag.load(); ++n_decode) {
        llama_token token = llama_sampler_sample(sampler, ctx, -1);
        if (llama_vocab_is_eog(vocab, token)) {
            break;
        }

        // llama_token_to_piece returns negative size if the buffer is too small;
        // query the size first, then convert into an exactly-sized buffer.
        std::string piece;
        int n = llama_token_to_piece(vocab, token, nullptr, 0, 0, true);
        if (n < 0) {
            std::vector<char> buf(static_cast<size_t>(-n));
            const int m = llama_token_to_piece(vocab, token, buf.data(),
                                               static_cast<int>(buf.size()), 0, true);
            if (m > 0) {
                piece.assign(buf.data(), static_cast<size_t>(m));
            }
        } else if (n > 0) {
            std::vector<char> buf(static_cast<size_t>(n));
            const int m = llama_token_to_piece(vocab, token, buf.data(), n, 0, true);
            if (m > 0) {
                piece.assign(buf.data(), static_cast<size_t>(m));
            }
        }

        output.append(piece);

        if (emitter != nullptr && !piece.empty()) {
            // The consumer is gone or threw; stop rather than decode into a void.
            if (!emitter->emit(piece)) {
                break;
            }
        }

        // Decode the sampled token so the next iteration has logits.
        step_tokens[0] = token;
        step_logits[0] = 1;
        struct llama_batch batch = make_batch(step_tokens, step_logits);
        const int rc = llama_decode(ctx, batch);
        if (rc != 0) {
            g_last_error = (rc == 1) ? 1 : (rc == 2) ? 2 : -1;
            __android_log_print(ANDROID_LOG_ERROR, "CogSackSpike",
                                "llama_decode(token) returned %d (g_last_error=%d)",
                                rc, g_last_error.load());
            break;
        }
    }

    g_generation_in_flight.store(false);
    return output;
}

// Generate tokens from prompt
extern "C" JNIEXPORT jstring JNICALL
Java_com_cogsack_app_inference_NativeBridge_generate(JNIEnv* env, jclass clazz, jstring prompt, jint max_tokens) {
    std::lock_guard<std::mutex> lock(g_state_mutex);

    if (!g_ctx || !g_model || !g_vocab || !g_sampler) {
        g_last_error = -4;
        return env->NewStringUTF("");
    }

    // Do NOT reset g_cancel_flag here: a cancel issued before/while entering
    // generate() must be honoured. It is reset inside decode_loop().

    const char* prompt_cstr = env->GetStringUTFChars(prompt, nullptr);
    if (!prompt_cstr) {
        g_last_error = -4;
        return env->NewStringUTF("");
    }

    const int prompt_len = static_cast<int>(strlen(prompt_cstr));
    std::string result = decode_loop(env, g_sampler, prompt_cstr, prompt_len,
                                     max_tokens, g_ctx, g_model, g_vocab, nullptr);
    env->ReleaseStringUTFChars(prompt, prompt_cstr);

    return env->NewStringUTF(result.c_str());
}

// Cancel ongoing generation. Never blocks.
extern "C" JNIEXPORT void JNICALL
Java_com_cogsack_app_inference_NativeBridge_cancel(JNIEnv* env, jclass clazz) {
    g_cancel_flag.store(true);
}

// Unload model and free resources. Blocks on g_state_mutex until any in-flight
// generate() returns, so resources are never freed under a running decode.
extern "C" JNIEXPORT void JNICALL
Java_com_cogsack_app_inference_NativeBridge_unload(JNIEnv* env, jclass clazz) {
    std::lock_guard<std::mutex> lock(g_state_mutex);

    if (g_grammar_sampler) {
        llama_sampler_free(g_grammar_sampler);
        g_grammar_sampler = nullptr;
    }
    if (g_sampler) {
        llama_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    if (g_ctx) {
        llama_free(g_ctx);
        g_ctx = nullptr;
    }
    if (g_model) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_vocab = nullptr;
    g_last_error = 0;
    g_cancel_flag.store(false);
}

// Generate with grammar constraint
extern "C" JNIEXPORT jstring JNICALL
Java_com_cogsack_app_inference_NativeBridge_generateWithGrammar(JNIEnv* env, jclass clazz, jstring prompt, jint max_tokens, jstring grammar_str) {
    std::lock_guard<std::mutex> lock(g_state_mutex);

    if (!g_ctx || !g_model || !g_vocab || !g_sampler) {
        g_last_error = -4;
        return env->NewStringUTF("");
    }

    const char* grammar_cstr = env->GetStringUTFChars(grammar_str, nullptr);
    if (!grammar_cstr) {
        g_last_error = -4;
        return env->NewStringUTF("");
    }
    std::string grammar(grammar_cstr);
    env->ReleaseStringUTFChars(grammar_str, grammar_cstr);

    // Create grammar sampler chain
    if (g_grammar_sampler) {
        llama_sampler_free(g_grammar_sampler);
        g_grammar_sampler = nullptr;
    }

    g_grammar_sampler = make_grammar_sampler(g_vocab, grammar);
    if (!g_grammar_sampler) {
        g_last_error = -4;
        return env->NewStringUTF("");
    }

    const char* prompt_cstr = env->GetStringUTFChars(prompt, nullptr);
    if (!prompt_cstr) {
        llama_sampler_free(g_grammar_sampler);
        g_grammar_sampler = nullptr;
        g_last_error = -4;
        return env->NewStringUTF("");
    }

    const int prompt_len = static_cast<int>(strlen(prompt_cstr));
    std::string result = decode_loop(env, g_grammar_sampler, prompt_cstr, prompt_len,
                                     max_tokens, g_ctx, g_model, g_vocab, nullptr);
    env->ReleaseStringUTFChars(prompt, prompt_cstr);

    // Free the grammar sampler after this call so the next generate() uses greedy.
    llama_sampler_free(g_grammar_sampler);
    g_grammar_sampler = nullptr;

    return env->NewStringUTF(result.c_str());
}

// Get stats: prompt processing ms and tokens/sec (per-generation after llama_perf_context_reset)
extern "C" JNIEXPORT jstring JNICALL
Java_com_cogsack_app_inference_NativeBridge_stats(JNIEnv* env, jclass clazz) {
    std::lock_guard<std::mutex> lock(g_state_mutex);

    if (!g_ctx) {
        return env->NewStringUTF("{}");
    }

    struct llama_perf_context_data perf = llama_perf_context(g_ctx);

    char json[512];
    double tokens_per_sec = 0.0;
    if (perf.t_eval_ms > 0) {
        tokens_per_sec = perf.n_eval / (perf.t_eval_ms / 1000.0);
    }
    snprintf(json, sizeof(json),
             "{\"prompt_ms\":%.2f,\"tokens_per_sec\":%.2f,\"n_tokens\":%d,\"n_prompt\":%d}",
             perf.t_p_eval_ms, tokens_per_sec, perf.n_eval, perf.n_p_eval);

    return env->NewStringUTF(json);
}

// Streaming generate: same contract as generate()/generateWithGrammar(), except
// each decoded piece is pushed to callback.onToken(String) as it is produced and
// nothing is returned as a string. Returns the g_last_error code (0 = success).
//
// Blocks the calling thread while holding g_state_mutex, exactly like generate(),
// so unload()/loadModel() still cannot free the model mid-stream. Cancellation is
// the existing g_cancel_flag, checked once per token by decode_loop().
extern "C" JNIEXPORT jint JNICALL
Java_com_cogsack_app_inference_NativeBridge_generateStreaming(
        JNIEnv* env, jclass clazz, jstring prompt, jint max_tokens, jstring grammar_str, jobject callback) {
    std::lock_guard<std::mutex> lock(g_state_mutex);

    if (!g_ctx || !g_model || !g_vocab || !g_sampler || callback == nullptr) {
        g_last_error = -4;
        return static_cast<jint>(g_last_error.load());
    }

    jclass callback_class = env->GetObjectClass(callback);
    if (callback_class == nullptr) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        g_last_error = -4;
        return static_cast<jint>(g_last_error.load());
    }
    jmethodID on_token = env->GetMethodID(callback_class, "onToken", "(Ljava/lang/String;)V");
    env->DeleteLocalRef(callback_class);
    if (on_token == nullptr) {
        if (env->ExceptionCheck()) env->ExceptionClear();
        g_last_error = -4;
        return static_cast<jint>(g_last_error.load());
    }

    // Grammar is optional for streaming; an empty string means unconstrained.
    std::string grammar;
    if (grammar_str != nullptr) {
        const char* grammar_cstr = env->GetStringUTFChars(grammar_str, nullptr);
        if (grammar_cstr == nullptr) {
            g_last_error = -4;
            return static_cast<jint>(g_last_error.load());
        }
        grammar.assign(grammar_cstr);
        env->ReleaseStringUTFChars(grammar_str, grammar_cstr);
    }

    struct llama_sampler* streaming_sampler = g_sampler;
    if (!grammar.empty()) {
        streaming_sampler = make_grammar_sampler(g_vocab, grammar);
        if (streaming_sampler == nullptr) {
            g_last_error = -4;
            return static_cast<jint>(g_last_error.load());
        }
    }

    const char* prompt_cstr = env->GetStringUTFChars(prompt, nullptr);
    if (!prompt_cstr) {
        if (streaming_sampler != g_sampler) llama_sampler_free(streaming_sampler);
        g_last_error = -4;
        return static_cast<jint>(g_last_error.load());
    }

    TokenEmitter emitter{env, callback, on_token};
    const int prompt_len = static_cast<int>(strlen(prompt_cstr));
    decode_loop(env, streaming_sampler, prompt_cstr, prompt_len,
                max_tokens, g_ctx, g_model, g_vocab, &emitter);
    env->ReleaseStringUTFChars(prompt, prompt_cstr);

    // The chain is per-call; g_sampler belongs to the loaded model.
    if (streaming_sampler != g_sampler) {
        llama_sampler_free(streaming_sampler);
    }

    return static_cast<jint>(g_last_error.load());
}
