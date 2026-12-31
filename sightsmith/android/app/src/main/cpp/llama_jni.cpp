// The bridge between Kotlin and llama.cpp.
//
// Four calls, nothing clever: load a model file, answer a prompt, report how fast it
// ran, free everything. The engine runs on the CPU, on arm64, with no network.

#include <jni.h>

#include <algorithm>
#include <chrono>
#include <string>
#include <thread>
#include <vector>

#include "llama.h"

namespace {

struct Engine {
    llama_model * model = nullptr;
    llama_context * ctx = nullptr;
    llama_sampler * sampler = nullptr;
    double tokens_per_second = 0.0;
};

Engine * as_engine(jlong handle) {
    return reinterpret_cast<Engine *>(handle);
}

std::string to_string(JNIEnv * env, jstring value) {
    if (value == nullptr) return std::string();
    const char * chars = env->GetStringUTFChars(value, nullptr);
    std::string out(chars == nullptr ? "" : chars);
    if (chars != nullptr) env->ReleaseStringUTFChars(value, chars);
    return out;
}

}  // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_dev_saptam_sightsmith_LlamaCppEngine_nativeLoad(
        JNIEnv * env, jobject /* thiz */, jstring path) {
    llama_backend_init();

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0;

    const std::string file = to_string(env, path);
    llama_model * model = llama_load_model_from_file(file.c_str(), model_params);
    if (model == nullptr) return 0;

    const unsigned cores = std::thread::hardware_concurrency();
    llama_context_params context_params = llama_context_default_params();
    context_params.n_ctx = 1024;
    context_params.n_batch = 256;
    context_params.n_threads = static_cast<int32_t>(std::max(2u, std::min(6u, cores)));
    context_params.n_threads_batch = context_params.n_threads;

    llama_context * ctx = llama_new_context_with_model(model, context_params);
    if (ctx == nullptr) {
        llama_free_model(model);
        return 0;
    }

    llama_sampler_chain_params sampler_params = llama_sampler_chain_default_params();
    llama_sampler * sampler = llama_sampler_chain_init(sampler_params);
    llama_sampler_chain_add(sampler, llama_sampler_init_greedy());

    Engine * engine = new Engine();
    engine->model = model;
    engine->ctx = ctx;
    engine->sampler = sampler;
    return reinterpret_cast<jlong>(engine);
}

JNIEXPORT jstring JNICALL
Java_dev_saptam_sightsmith_LlamaCppEngine_nativeGenerate(
        JNIEnv * env, jobject /* thiz */, jlong handle, jstring prompt, jint max_tokens) {
    Engine * engine = as_engine(handle);
    if (engine == nullptr) return env->NewStringUTF("");

    const std::string text = to_string(env, prompt);

    std::vector<llama_token> tokens(text.size() + 16);
    int32_t count = llama_tokenize(engine->model, text.c_str(),
                                   static_cast<int32_t>(text.size()),
                                   tokens.data(), static_cast<int32_t>(tokens.size()),
                                   true, true);
    if (count < 0) {
        tokens.resize(static_cast<size_t>(-count));
        count = llama_tokenize(engine->model, text.c_str(),
                               static_cast<int32_t>(text.size()),
                               tokens.data(), static_cast<int32_t>(tokens.size()),
                               true, true);
    }
    if (count <= 0) return env->NewStringUTF("");
    tokens.resize(static_cast<size_t>(count));

    if (llama_decode(engine->ctx, llama_batch_get_one(tokens.data(), count)) != 0) {
        return env->NewStringUTF("");
    }

    std::string answer;
    int32_t produced = 0;
    const auto started = std::chrono::steady_clock::now();

    for (int32_t i = 0; i < max_tokens; ++i) {
        llama_token next = llama_sampler_sample(engine->sampler, engine->ctx, -1);
        if (llama_token_is_eog(engine->model, next)) break;

        char piece[256];
        const int32_t length = llama_token_to_piece(engine->model, next, piece,
                                                    sizeof(piece), 0, true);
        if (length > 0) answer.append(piece, static_cast<size_t>(length));
        ++produced;

        if (llama_decode(engine->ctx, llama_batch_get_one(&next, 1)) != 0) break;
    }

    const auto finished = std::chrono::steady_clock::now();
    const double seconds =
        std::chrono::duration_cast<std::chrono::milliseconds>(finished - started).count() / 1000.0;
    engine->tokens_per_second = seconds > 0.0 ? produced / seconds : 0.0;

    return env->NewStringUTF(answer.c_str());
}

JNIEXPORT jdouble JNICALL
Java_dev_saptam_sightsmith_LlamaCppEngine_nativeTokensPerSecond(
        JNIEnv * /* env */, jobject /* thiz */, jlong handle) {
    Engine * engine = as_engine(handle);
    return engine == nullptr ? 0.0 : engine->tokens_per_second;
}

JNIEXPORT void JNICALL
Java_dev_saptam_sightsmith_LlamaCppEngine_nativeFree(
        JNIEnv * /* env */, jobject /* thiz */, jlong handle) {
    Engine * engine = as_engine(handle);
    if (engine == nullptr) return;
    if (engine->sampler != nullptr) llama_sampler_free(engine->sampler);
    if (engine->ctx != nullptr) llama_free(engine->ctx);
    if (engine->model != nullptr) llama_free_model(engine->model);
    delete engine;
}

}  // extern "C"
