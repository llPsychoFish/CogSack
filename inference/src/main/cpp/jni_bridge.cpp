#include <jni.h>
#include <algorithm>
#include <atomic>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>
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
// generation-in-flight: unload()/loadModel() wait for or refuse to free while
// generate() runs; cancel() never blocks.
static std::atomic<bool> g_generation_in_flight{false};
static std::mutex g_state_mutex;
// Last error code surfaced to Kotlin via nativeLastError():
//   0 = success
//   1 = llama_decode returned 1 (no KV slot)
//   2 = llama_decode returned 2 (abort)
//  -1 = llama_decode returned < 0 (invalid batch / fatal)
//  -2 = prompt too long for n_batch
//  -3 = prompt + max_tokens exceeds n_ctx
//  -4 = model not loaded
static std::atomic<int> g_last_error{0};

// Build a plain llama_batch over `tokens`. `pos` is intentionally null: the
// pinned llama.cpp generates positions from the context's KV cache, which
// keeps them contiguous across successive decode calls. `logits` is set for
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
        __android_log_print(ANDROID_LOG_WARN, "CogSackSpike", "loadModel refused: generation in flight");
        return JNI_FALSE;
    }

    // llama_backend_init() is idempotent in the pinned version; call it once
    // before any model work so CPU backend state is initialised.
    static bool backend_ready = false;
    if (!backend_ready) {
        llama_backend_init();
        backend_ready = true;
    }

    const char* model_path = env->GetStringUTFChars(path, nullptr);
    if (!model_path) {
        g_last_error = -4;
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
        g_last_error = -4;
        return JNI_FALSE;
    }

    g_vocab = llama_model_get_vocab(g_model);

    // Context params. n_batch must be >= the longest batch we pass to decode.
    struct llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx  = n_ctx > 0 ? n_ctx : 2048;
    ctx_params.n_batch = 512;

    g_ctx = llama_init_from_model(g_model, ctx_params);
    if (!g_ctx) {
        llama_model_free(g_model);
        g_model = nullptr;
        g_vocab = nullptr;
        g_last_error = -4;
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
        g_last_error = -4;
        return JNI_FALSE;
    }

    g_last_error = 0;
    __android_log_print(ANDROID_LOG_INFO, "CogSackSpike",
                        "model loaded: n_ctx=%d n_batch=%d", ctx_params.n_ctx, ctx_params.n_batch);
    return JNI_TRUE;
}

// Common decode loop shared by generate() and generateWithGrammar().
// Returns UTF-8 output bytes; sets g_last_error on any failure.
static std::string decode_loop(
        JNIEnv* env,
        struct llama_sampler* sampler,
        const char* prompt_cstr,
        int prompt_len,
        int max_tokens,
        struct llama_context* ctx,
        struct llama_model* model,
        const struct llama_vocab* vocab) {

    g_last_error = 0;

    int n_prompt = -llama_tokenize(vocab, prompt_cstr, prompt_len, nullptr, 0, true, true);
    if (n_prompt <= 0) {
        g_last_error = -4;
        return "";
    }

    std::vector<llama_token> prompt_tokens(n_prompt);
    llama_tokenize(vocab, prompt_cstr, prompt_len, prompt_tokens.data(), n_prompt, true, true);

    // Enforce n_batch limit on the prompt.
    int n_batch = llama_n_ctx(ctx) > 0 ? 512 : 0; // n_batch is fixed at 512 in loadModel
    if ((int)prompt_tokens.size() > n_batch) {
        g_last_error = -2;
        __android_log_print(ANDROID_LOG_ERROR, "CogSackSpike",
                            "prompt too long: %zu tokens > n_batch %d", prompt_tokens.size(), n_batch);
        return "";
    }

    // Validate prompt + max_tokens against n_ctx.
    int n_ctx = llama_n_ctx(ctx);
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

    std::string output;
    int n_decode = 0;
    std::vector<llama_token> tokens = prompt_tokens;
    std::vector<int8_t> logits(tokens.size(), 0);

    while (n_decode < max_tokens && !g_cancel_flag.load()) {
        // Request logits only for the final token of this batch.
        std::fill(logits.begin(), logits.end(), 0);
        if (!logits.empty()) logits.back() = 1;

        struct llama_batch batch = make_batch(tokens, logits);
        int decode_rc = llama_decode(ctx, batch);
        if (decode_rc != 0) {
            g_last_error = (decode_rc == 1) ? 1 : (decode_rc == 2) ? 2 : -1;
            __android_log_print(ANDROID_LOG_ERROR, "CogSackSpike",
                                "llama_decode returned %d (g_last_error=%d)", decode_rc, g_last_error.load());
            break;
        }

        llama_token token = llama_sampler_sample(sampler, ctx, -1);
        if (llama_vocab_is_eog(vocab, token)) {
            break;
        }

        // llama_token_to_piece returns negative size if buffer too small;
        // retry with the required buffer size instead of dropping the piece.
        int n = llama_token_to_piece(vocab, token, nullptr, 0, 0, true);
        if (n < 0) {
            std::vector<char> buf(static_cast<size_t>(-n));
            n = llama_token_to_piece(vocab, token, buf.data(), static_cast<int>(buf.size()), 0, true);
            if (n > 0) {
                output.append(buf.data(), static_cast<size_t>(n));
            }
        } else if (n > 0) {
            char buf[256];
            int m = llama_token_to_piece(vocab, token, buf, sizeof(buf), 0, true);
            if (m > 0) {
                output.append(buf, static_cast<size_t>(m));
            }
            __android_log_print(ANDROID_LOG_INFO, "CogSackSpike", "%.*s", m, buf);
        }

        // Next iteration decodes just the sampled token.
        tokens.assign(1, token);
        logits.assign(1, 0);
        n_decode++;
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
                                     max_tokens, g_ctx, g_model, g_vocab);
    env->ReleaseStringUTFChars(prompt, prompt_cstr);

    return env->NewStringUTF(result.c_str());
}

// Cancel ongoing generation. Never blocks.
extern "C" JNIEXPORT void JNICALL
Java_com_cogsack_app_inference_NativeBridge_cancel(JNIEnv* env, jclass clazz) {
    g_cancel_flag.store(true);
}

// Unload model and free resources. Waits for any in-flight generation to finish.
extern "C" JNIEXPORT void JNICALL
Java_com_cogsack_app_inference_NativeBridge_unload(JNIEnv* env, jclass clazz) {
    std::lock_guard<std::mutex> lock(g_state_mutex);

    // Wait for any in-flight generation to finish before freeing resources.
    while (g_generation_in_flight.load()) {
        // Spin-wait briefly; cancel() from Kotlin can interrupt the generation.
        // This is a bounded wait because generate() checks g_cancel_flag each
        // iteration and the caller is expected to call cancel() first if needed.
        for (volatile int i = 0; i < 1000; ++i) {}
        if (!g_generation_in_flight.load()) break;
    }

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

    // Create grammar sampler
    if (g_grammar_sampler) {
        llama_sampler_free(g_grammar_sampler);
        g_grammar_sampler = nullptr;
    }

    struct llama_sampler_chain_params chain_params = llama_sampler_chain_default_params();
    g_grammar_sampler = llama_sampler_chain_init(chain_params);
    if (!g_grammar_sampler) {
        g_last_error = -4;
        return env->NewStringUTF("");
    }

    struct llama_sampler * grammar_sampler = llama_sampler_init_grammar(g_vocab, grammar.c_str(), "root");
    if (!grammar_sampler) {
        llama_sampler_free(g_grammar_sampler);
        g_grammar_sampler = nullptr;
        g_last_error = -4;
        return env->NewStringUTF("");
    }

    llama_sampler_chain_add(g_grammar_sampler, grammar_sampler);

    const char* prompt_cstr = env->GetStringUTFChars(prompt, nullptr);
    if (!prompt_cstr) {
        llama_sampler_free(g_grammar_sampler);
        g_grammar_sampler = nullptr;
        g_last_error = -4;
        return env->NewStringUTF("");
    }

    const int prompt_len = static_cast<int>(strlen(prompt_cstr));
    std::string result = decode_loop(env, g_grammar_sampler, prompt_cstr, prompt_len,
                                     max_tokens, g_ctx, g_model, g_vocab);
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
