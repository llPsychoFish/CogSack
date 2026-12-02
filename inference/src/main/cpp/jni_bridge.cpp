#include <jni.h>
#include <string>
#include <vector>
#include <android/log.h>
#include "llama.h"

// File-level statics for model, context, batch, sampler (one model at a time)
static struct llama_model* g_model = nullptr;
static struct llama_context* g_ctx = nullptr;
static struct llama_batch_ext* g_batch = nullptr;
static struct llama_sampler* g_sampler = nullptr;
static const struct llama_vocab* g_vocab = nullptr;
static std::atomic<bool> g_cancel_flag{false};

// Tracer export: returns llama.cpp version string
extern "C" JNIEXPORT jstring JNICALL
Java_com_cogsack_app_inference_NativeBridge_nativeVersion(JNIEnv* env, jclass clazz) {
    const char* version = llama_print_system_info();
    return env->NewStringUTF(version);
}

// Load model from GGUF file
extern "C" JNIEXPORT jboolean JNICALL
Java_com_cogsack_app_inference_NativeBridge_loadModel(JNIEnv* env, jclass clazz, jstring path, jint n_ctx) {
    const char* model_path = env->GetStringUTFChars(path, nullptr);
    
    // Clean up any existing model
    if (g_batch) {
        llama_batch_ext_free(g_batch);
        g_batch = nullptr;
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
    
    // Model params
    struct llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0; // CPU only for spike
    
    g_model = llama_model_load_from_file(model_path, model_params);
    env->ReleaseStringUTFChars(path, model_path);
    
    if (!g_model) {
        return JNI_FALSE;
    }
    
    // Get vocab
    g_vocab = llama_model_get_vocab(g_model);
    
    // Context params
    struct llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = n_ctx > 0 ? n_ctx : 2048;
    ctx_params.n_batch = 512;
    
    g_ctx = llama_init_from_model(g_model, ctx_params);
    if (!g_ctx) {
        llama_model_free(g_model);
        g_model = nullptr;
        return JNI_FALSE;
    }
    
    // Initialize batch using new API
    g_batch = llama_batch_ext_init(g_ctx);
    if (!g_batch) {
        llama_free(g_ctx);
        g_ctx = nullptr;
        llama_model_free(g_model);
        g_model = nullptr;
        return JNI_FALSE;
    }
    
    // Initialize sampler (greedy for spike)
    g_sampler = llama_sampler_init_greedy();
    if (!g_sampler) {
        llama_batch_ext_free(g_batch);
        g_batch = nullptr;
        llama_free(g_ctx);
        g_ctx = nullptr;
        llama_model_free(g_model);
        g_model = nullptr;
        return JNI_FALSE;
    }
    
    return JNI_TRUE;
}

// Generate tokens from prompt
extern "C" JNIEXPORT jstring JNICALL
Java_com_cogsack_app_inference_NativeBridge_generate(JNIEnv* env, jclass clazz, jstring prompt, jint max_tokens) {
    if (!g_ctx || !g_model || !g_vocab || !g_batch || !g_sampler) {
        return env->NewStringUTF("");
    }
    
    const char* prompt_cstr = env->GetStringUTFChars(prompt, nullptr);
    
    // Tokenize prompt using vocab
    int n_prompt = -llama_tokenize(g_vocab, prompt_cstr, strlen(prompt_cstr), nullptr, 0, true, true);
    std::vector<llama_token> prompt_tokens(n_prompt);
    llama_tokenize(g_vocab, prompt_cstr, strlen(prompt_cstr), prompt_tokens.data(), n_prompt, true, true);
    env->ReleaseStringUTFChars(prompt, prompt_cstr);
    
    // Clear batch and add prompt tokens
    llama_batch_ext_clear(g_batch);
    for (int i = 0; i < n_prompt; i++) {
        llama_batch_ext_add_token(g_batch, 0, prompt_tokens[i]);
    }
    // Set logits for the last token
    llama_batch_ext_set_output_logits(g_batch, 0, true);
    
    // Reset cancel flag
    g_cancel_flag = false;
    
    std::string output;
    int n_decode = 0;
    
    while (n_decode < max_tokens && !g_cancel_flag) {
        // Evaluate
        if (llama_decode(g_ctx, *reinterpret_cast<struct llama_batch*>(g_batch)) != 0) {
            break;
        }
        
        // Sample
        llama_token token = llama_sampler_sample(g_sampler, g_ctx, -1);
        
        // Check for EOS
        if (llama_vocab_is_eog(g_vocab, token)) {
            break;
        }
        
        // Convert token to string
        char buf[256];
        int n = llama_token_to_piece(g_vocab, token, buf, sizeof(buf), 0, true);
        if (n > 0) {
            output.append(buf, n);
            __android_log_print(ANDROID_LOG_INFO, "CogSackSpike", "%s", buf);
        }
        
        // Prepare next batch
        llama_batch_ext_clear(g_batch);
        llama_batch_ext_add_token(g_batch, 0, token);
        llama_batch_ext_set_output_logits(g_batch, 0, true);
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
    if (g_sampler) {
        llama_sampler_free(g_sampler);
        g_sampler = nullptr;
    }
    if (g_batch) {
        llama_batch_ext_free(g_batch);
        g_batch = nullptr;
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

// Get stats: prompt processing ms and tokens/sec
extern "C" JNIEXPORT jstring JNICALL
Java_com_cogsack_app_inference_NativeBridge_stats(JNIEnv* env, jclass clazz) {
    if (!g_ctx) {
        return env->NewStringUTF("{}");
    }
    
    // Get timing info
    struct llama_perf_context_data perf = llama_perf_context(g_ctx);
    
    // Build JSON manually (simple approach for spike)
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