#include <jni.h>
#include <algorithm>
#include <atomic>
#include <cstring>
#include <string>
#include <vector>
#include <android/log.h>
#include "llama.h"

// File-level statics for model, context and sampler (one model at a time).
// NOTE (00-04): llama_batch_ext is a C++ struct holding std::vector /
// std::unordered_set members. It is NOT layout-compatible with the C struct
// llama_batch. Casting one to the other (the 00-02 implementation) made
// llama_decode read garbage pointers and crashed with SIGSEGV in
// llama_batch_compat::init. We now always pass a real, stack-built llama_batch.
static struct llama_model *  g_model   = nullptr;
static struct llama_context * g_ctx     = nullptr;
static struct llama_sampler * g_sampler = nullptr;
static struct llama_sampler * g_grammar_sampler = nullptr;
static const struct llama_vocab * g_vocab = nullptr;
static std::atomic<bool> g_cancel_flag{false};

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

// Load model from GGUF file
extern "C" JNIEXPORT jboolean JNICALL
Java_com_cogsack_app_inference_NativeBridge_loadModel(JNIEnv* env, jclass clazz, jstring path, jint n_ctx) {
    // llama_backend_init() is idempotent in the pinned version; call it once
    // before any model work so CPU backend state is initialised.
    static bool backend_ready = false;
    if (!backend_ready) {
        llama_backend_init();
        backend_ready = true;
    }

    const char* model_path = env->GetStringUTFChars(path, nullptr);

    // Clean up any existing model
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

    // Model params
    struct llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0; // CPU only for spike

    g_model = llama_model_load_from_file(model_path, model_params);
    env->ReleaseStringUTFChars(path, model_path);

    if (!g_model) {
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
        return JNI_FALSE;
    }

    // Greedy sampler is enough for the spike (no grammar/params until Phase 1).
    g_sampler = llama_sampler_init_greedy();
    if (!g_sampler) {
        llama_free(g_ctx);
        g_ctx = nullptr;
        llama_model_free(g_model);
        g_model = nullptr;
        g_vocab = nullptr;
        return JNI_FALSE;
    }

    __android_log_print(ANDROID_LOG_INFO, "CogSackSpike",
                        "model loaded: n_ctx=%d n_batch=%d", ctx_params.n_ctx, ctx_params.n_batch);
    return JNI_TRUE;
}

// Generate tokens from prompt
extern "C" JNIEXPORT jstring JNICALL
Java_com_cogsack_app_inference_NativeBridge_generate(JNIEnv* env, jclass clazz, jstring prompt, jint max_tokens) {
    if (!g_ctx || !g_model || !g_vocab || !g_sampler) {
        return env->NewStringUTF("");
    }

    const char* prompt_cstr = env->GetStringUTFChars(prompt, nullptr);
    const int prompt_len = static_cast<int>(strlen(prompt_cstr));
    int n_prompt = -llama_tokenize(g_vocab, prompt_cstr, prompt_len, nullptr, 0, true, true);
    std::vector<llama_token> prompt_tokens(n_prompt > 0 ? n_prompt : 0);
    if (n_prompt > 0) {
        llama_tokenize(g_vocab, prompt_cstr, prompt_len, prompt_tokens.data(), n_prompt, true, true);
    }
    env->ReleaseStringUTFChars(prompt, prompt_cstr);

    if (prompt_tokens.empty()) {
        return env->NewStringUTF("");
    }

    g_cancel_flag = false;

    std::string output;
    int n_decode = 0;
    std::vector<llama_token> tokens = prompt_tokens;
    std::vector<int8_t> logits(tokens.size(), 0);

    while (n_decode < max_tokens && !g_cancel_flag) {
        // Request logits only for the final token of this batch.
        std::fill(logits.begin(), logits.end(), 0);
        logits.back() = 1;

        struct llama_batch batch = make_batch(tokens, logits);
        if (llama_decode(g_ctx, batch) != 0) {
            __android_log_print(ANDROID_LOG_ERROR, "CogSackSpike", "llama_decode failed");
            break;
        }

        llama_token token = llama_sampler_sample(g_sampler, g_ctx, -1);
        if (llama_vocab_is_eog(g_vocab, token)) {
            break;
        }

        char buf[256];
        int n = llama_token_to_piece(g_vocab, token, buf, sizeof(buf), 0, true);
        if (n > 0) {
            output.append(buf, n);
            __android_log_print(ANDROID_LOG_INFO, "CogSackSpike", "%s", buf);
        }

        // Next iteration decodes just the sampled token.
        tokens.assign(1, token);
        logits.assign(1, 0);
        n_decode++;
    }

    return env->NewStringUTF(output.c_str());
}

// Cancel ongoing generation
extern "C" JNIEXPORT void JNICALL
Java_com_cogsack_app_inference_NativeBridge_cancel(JNIEnv* env, jclass clazz) {
    g_cancel_flag = true;
}

// Unload model and free resources
extern "C" JNIEXPORT void JNICALL
Java_com_cogsack_app_inference_NativeBridge_unload(JNIEnv* env, jclass clazz) {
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
    g_cancel_flag = false;
}

// Generate with grammar constraint
extern "C" JNIEXPORT jstring JNICALL
Java_com_cogsack_app_inference_NativeBridge_generateWithGrammar(JNIEnv* env, jclass clazz, jstring prompt, jint max_tokens, jstring grammar_str) {
    if (!g_ctx || !g_model || !g_vocab || !g_sampler) {
        return env->NewStringUTF("");
    }

    const char* grammar_cstr = env->GetStringUTFChars(grammar_str, nullptr);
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
        return env->NewStringUTF("");
    }

    // Initialize grammar sampler
    // Note: llama_sampler_init_grammar takes a grammar string and optional root rule
    struct llama_sampler * grammar_sampler = llama_sampler_init_grammar(g_vocab, grammar.c_str(), "root");
    if (!grammar_sampler) {
        llama_sampler_free(g_grammar_sampler);
        g_grammar_sampler = nullptr;
        return env->NewStringUTF("");
    }

    llama_sampler_chain_add(g_grammar_sampler, grammar_sampler);

    const char* prompt_cstr = env->GetStringUTFChars(prompt, nullptr);
    const int prompt_len = static_cast<int>(strlen(prompt_cstr));
    int n_prompt = -llama_tokenize(g_vocab, prompt_cstr, prompt_len, nullptr, 0, true, true);
    std::vector<llama_token> prompt_tokens(n_prompt > 0 ? n_prompt : 0);
    if (n_prompt > 0) {
        llama_tokenize(g_vocab, prompt_cstr, prompt_len, prompt_tokens.data(), n_prompt, true, true);
    }
    env->ReleaseStringUTFChars(prompt, prompt_cstr);

    if (prompt_tokens.empty()) {
        return env->NewStringUTF("");
    }

    g_cancel_flag = false;

    std::string output;
    int n_decode = 0;
    std::vector<llama_token> tokens = prompt_tokens;
    std::vector<int8_t> logits(tokens.size(), 0);

    while (n_decode < max_tokens && !g_cancel_flag) {
        std::fill(logits.begin(), logits.end(), 0);
        logits.back() = 1;

        struct llama_batch batch = make_batch(tokens, logits);
        if (llama_decode(g_ctx, batch) != 0) {
            break;
        }

        // Apply grammar constraint
        llama_token token = llama_sampler_sample(g_grammar_sampler, g_ctx, -1);
        if (llama_vocab_is_eog(g_vocab, token)) {
            break;
        }

        char buf[256];
        int n = llama_token_to_piece(g_vocab, token, buf, sizeof(buf), 0, true);
        if (n > 0) {
            output.append(buf, n);
        }

        tokens.assign(1, token);
        logits.assign(1, 0);
        n_decode++;
    }

    return env->NewStringUTF(output.c_str());
}

// Get stats: prompt processing ms and tokens/sec
extern "C" JNIEXPORT jstring JNICALL
Java_com_cogsack_app_inference_NativeBridge_stats(JNIEnv* env, jclass clazz) {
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
