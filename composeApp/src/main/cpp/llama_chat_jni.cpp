#include <jni.h>

#include <algorithm>
#include <atomic>
#include <cstdint>
#include <mutex>
#include <string>
#include <vector>

#include "llama.h"

namespace {

std::mutex g_mu;
std::atomic<bool> g_cancel{false};
std::atomic<bool> g_drop{false};
bool g_backend = false;
llama_model * g_model = nullptr;
std::string g_error;
int g_threads = 4;
int g_n_ctx = 4096;

void set_error(const std::string & message) {
    g_error = message;
}

void release_model_locked() {
    if (g_model != nullptr) {
        llama_model_free(g_model);
        g_model = nullptr;
    }
    g_drop = false;
}

bool fill_batch(llama_batch_ext * batch, const llama_token * tokens, int32_t count, llama_pos start, bool logits) {
    llama_batch_ext_clear(batch);
    for (int32_t i = 0; i < count; ++i) {
        const int32_t index = llama_batch_ext_add_token(batch, 0, tokens[i]);
        if (index < 0) return false;
        const llama_pos pos = start + i;
        if (!llama_batch_ext_set_pos(batch, index, &pos)) return false;
    }
    if (logits && !llama_batch_ext_set_output_logits(batch, count - 1, true)) return false;
    return true;
}

std::string piece_of(const llama_vocab * vocab, llama_token token) {
    char small[16];
    const int32_t first = llama_token_to_piece(vocab, token, small, sizeof(small), 0, false);
    if (first == 0) return "";
    if (first > 0) return std::string(small, small + first);
    const int32_t need = -first;
    std::string buffer(static_cast<size_t>(need), '\0');
    const int32_t second = llama_token_to_piece(vocab, token, buffer.data(), need, 0, false);
    if (second < 0) return "";
    buffer.resize(static_cast<size_t>(second));
    return buffer;
}

void emit_piece(JNIEnv * env, jclass bridge, jmethodID on_token, const std::string & piece) {
    if (piece.empty() || on_token == nullptr) return;
    jstring text = env->NewStringUTF(piece.c_str());
    if (text == nullptr) return;
    env->CallStaticVoidMethod(bridge, on_token, text);
    env->DeleteLocalRef(text);
    if (env->ExceptionCheck()) env->ExceptionClear();
}

std::string prompt_for(const std::string & user, const std::string & fallback) {
    const char * tmpl = llama_model_chat_template(g_model, nullptr);
    if (tmpl == nullptr || tmpl[0] == '\0') return fallback;
    llama_chat_message message{"user", user.c_str()};
    const int32_t need = llama_chat_apply_template(tmpl, &message, 1, true, nullptr, 0);
    if (need <= 0) return fallback;
    std::string formatted(static_cast<size_t>(need) + 1, '\0');
    const int32_t wrote = llama_chat_apply_template(
        tmpl, &message, 1, true, formatted.data(), static_cast<int32_t>(formatted.size()));
    if (wrote <= 0) return fallback;
    formatted.resize(static_cast<size_t>(wrote));
    return formatted;
}

}  // namespace

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_arkmobile_shared_LlamaChat_nativeLoad(
    JNIEnv * env,
    jclass,
    jstring path,
    jint n_ctx,
    jint threads
) {
    std::lock_guard<std::mutex> lock(g_mu);
    g_error.clear();
    g_cancel = false;
    g_drop = false;
    if (!g_backend) {
        llama_backend_init();
        g_backend = true;
    }
    release_model_locked();
    const char * file = env->GetStringUTFChars(path, nullptr);
    if (file == nullptr) {
        set_error("The answer model path could not be read.");
        return JNI_FALSE;
    }
    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;
    g_model = llama_model_load_from_file(file, model_params);
    env->ReleaseStringUTFChars(path, file);
    if (g_model == nullptr) {
        set_error("The answer model could not be loaded.");
        return JNI_FALSE;
    }
    if (n_ctx < 512 || threads < 1) {
        release_model_locked();
        set_error("The answer context is not valid.");
        return JNI_FALSE;
    }
    g_threads = threads > 4 ? 4 : threads;
    g_n_ctx = n_ctx;
    return JNI_TRUE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_arkmobile_shared_LlamaChat_nativeStream(
    JNIEnv * env,
    jclass bridge,
    jstring user,
    jstring fallback,
    jint max_tokens
) {
    std::lock_guard<std::mutex> lock(g_mu);
    g_error.clear();
    g_cancel = false;
    if (g_model == nullptr || g_drop) {
        set_error("The answer model is not loaded.");
        return env->NewStringUTF(g_error.c_str());
    }
    if (max_tokens < 1) max_tokens = 1;
    if (max_tokens > 512) max_tokens = 512;
    const char * user_chars = env->GetStringUTFChars(user, nullptr);
    const char * fallback_chars = env->GetStringUTFChars(fallback, nullptr);
    if (user_chars == nullptr || fallback_chars == nullptr) {
        if (user_chars != nullptr) env->ReleaseStringUTFChars(user, user_chars);
        if (fallback_chars != nullptr) env->ReleaseStringUTFChars(fallback, fallback_chars);
        set_error("The prompt could not be read.");
        return env->NewStringUTF(g_error.c_str());
    }
    const std::string user_text(user_chars);
    const std::string fallback_text(fallback_chars);
    env->ReleaseStringUTFChars(user, user_chars);
    env->ReleaseStringUTFChars(fallback, fallback_chars);
    const std::string prompt = prompt_for(user_text, fallback_text);

    const llama_vocab * vocab = llama_model_get_vocab(g_model);
    const int32_t text_len = static_cast<int32_t>(prompt.size());
    const int32_t n_prompt = -llama_tokenize(vocab, prompt.c_str(), text_len, nullptr, 0, true, true);
    if (n_prompt <= 0) {
        set_error("The prompt could not be tokenized.");
        return env->NewStringUTF(g_error.c_str());
    }
    if (n_prompt >= g_n_ctx - 8) {
        set_error("The prompt does not fit in the answer context.");
        return env->NewStringUTF(g_error.c_str());
    }
    std::vector<llama_token> tokens(static_cast<size_t>(n_prompt));
    if (llama_tokenize(vocab, prompt.c_str(), text_len, tokens.data(), n_prompt, true, true) < 0) {
        set_error("The prompt could not be tokenized.");
        return env->NewStringUTF(g_error.c_str());
    }

    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = g_n_ctx;
    ctx_params.n_batch = 512;
    ctx_params.n_ubatch = 512;
    ctx_params.n_threads = g_threads;
    ctx_params.n_threads_batch = g_threads;
    llama_context * ctx = llama_init_from_model(g_model, ctx_params);
    if (ctx == nullptr) {
        set_error("The answer model could not be loaded.");
        if (g_drop) release_model_locked();
        return env->NewStringUTF(g_error.c_str());
    }
    llama_set_n_threads(ctx, g_threads, g_threads);
    llama_batch_ext * batch = llama_batch_ext_init(ctx);
    auto sparams = llama_sampler_chain_default_params();
    sparams.no_perf = true;
    llama_sampler * sampler = llama_sampler_chain_init(sparams);
    llama_sampler_chain_add(sampler, llama_sampler_init_top_k(20));
    llama_sampler_chain_add(sampler, llama_sampler_init_top_p(0.8f, 1));
    llama_sampler_chain_add(sampler, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(sampler, llama_sampler_init_dist(0));
    jmethodID on_token = env->GetStaticMethodID(bridge, "onNativeToken", "(Ljava/lang/String;)V");

    bool failed = false;
    int32_t pos = 0;
    while (pos < n_prompt && !g_cancel && !g_drop) {
        const int32_t count = std::min(512, n_prompt - pos);
        const bool last = pos + count == n_prompt;
        if (!fill_batch(batch, tokens.data() + pos, count, pos, last) ||
            llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
            set_error("The answer model stopped early.");
            failed = true;
            break;
        }
        pos += count;
    }
    const int32_t limit = std::min(max_tokens, g_n_ctx - n_prompt - 1);
    if (!failed && !g_cancel && !g_drop) {
        for (int32_t made = 0; made < limit; ++made) {
            if (g_cancel || g_drop) break;
            const llama_token next = llama_sampler_sample(sampler, ctx, -1);
            if (llama_vocab_is_eog(vocab, next)) break;
            emit_piece(env, bridge, on_token, piece_of(vocab, next));
            if (!fill_batch(batch, &next, 1, pos, true) ||
                llama_process(ctx, LLAMA_PROCESS_TYPE_DECODE, batch) != 0) {
                set_error("The answer model stopped early.");
                break;
            }
            pos += 1;
        }
    }
    llama_sampler_free(sampler);
    llama_batch_ext_free(batch);
    llama_free(ctx);
    if (g_drop) release_model_locked();
    if (failed) return env->NewStringUTF(g_error.c_str());
    return env->NewStringUTF("");
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_arkmobile_shared_LlamaChat_nativeCancel(JNIEnv *, jclass) {
    g_cancel = true;
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_arkmobile_shared_LlamaChat_nativeUnload(JNIEnv *, jclass) {
    g_cancel = true;
    g_drop = true;
    std::unique_lock<std::mutex> lock(g_mu, std::try_to_lock);
    if (lock.owns_lock()) release_model_locked();
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_arkmobile_shared_LlamaChat_nativeLastError(JNIEnv * env, jclass) {
    std::lock_guard<std::mutex> lock(g_mu);
    return env->NewStringUTF(g_error.c_str());
}
