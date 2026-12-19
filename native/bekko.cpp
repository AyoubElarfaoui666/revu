#include "llama.h"
#include <cmath>
#include <cstring>
#include <iostream>
#include <memory>
#include <mutex>
#include <stdexcept>
#include <string>
#include <vector>

struct Encoder {
    std::unique_ptr<llama_model, decltype(&llama_model_free)> model{nullptr, llama_model_free};
    std::unique_ptr<llama_context, decltype(&llama_free)> ctx{nullptr, llama_free};

    int dim = 0;
    enum llama_pooling_type pool_type = LLAMA_POOLING_TYPE_UNSPECIFIED;
    bool is_rank = false;
    bool has_mem = false;
    uint32_t n_cls = 0;
    uint32_t yes_idx = 0;

    explicit Encoder(const char *path) {
        static std::once_flag init;
        std::call_once(init, [] {
#ifdef __ANDROID__
            llama_log_set([](ggml_log_level, const char *, void *) {}, nullptr);
#endif
            llama_backend_init();
        });
        auto mp = llama_model_default_params();
        mp.n_gpu_layers = 0;
        model.reset(llama_model_load_from_file(path, mp));
        if (!model) throw std::runtime_error("model");

        auto cp = llama_context_default_params();
        cp.embeddings = true;
        // Let llama.cpp honor the GGUF's native pooling type:
        //   MEAN (1) for Bekko A8M / A25M (ModernBERT)
        //   LAST (3) for Harrier 270M (gemma-embedding)
        //   RANK (4) for Qwen3-Reranker-0.6B (Voodisss llama.cpp conversion)
        cp.pooling_type = LLAMA_POOLING_TYPE_UNSPECIFIED;
        cp.n_ctx = cp.n_batch = cp.n_ubatch = 512;
        cp.n_threads = cp.n_threads_batch = 2;
        ctx.reset(llama_init_from_model(model.get(), cp));
        if (!ctx) throw std::runtime_error("context");

        dim = llama_model_n_embd_out(model.get());
        pool_type = llama_pooling_type(ctx.get());
        is_rank = (pool_type == LLAMA_POOLING_TYPE_RANK);
        has_mem = (llama_get_memory(ctx.get()) != nullptr);
        if (is_rank) {
            n_cls = llama_model_n_cls_out(model.get());
            if (n_cls == 0) throw std::runtime_error("rank_head");
            yes_idx = 0;
            for (uint32_t i = 0; i < n_cls; ++i) {
                const char *lbl = llama_model_cls_label(model.get(), i);
                if (lbl && (std::strcmp(lbl, "yes") == 0 || std::strcmp(lbl, "YES") == 0)) {
                    yes_idx = i;
                    break;
                }
            }
        }
    }

    void reset() {
        if (auto mem = llama_get_memory(ctx.get())) llama_memory_clear(mem, true);
    }

    std::vector<float> encode(const std::string &s) {
        llama_token ids[4096];
        auto vocab = llama_model_get_vocab(model.get());
        int n = llama_tokenize(vocab, s.data(), s.size(), ids, 4096, !is_rank, is_rank);
        if (n <= 0) throw std::runtime_error("tokenizer");
        if (n > 512) {
            if (is_rank) throw std::runtime_error("shorten prompt");
            // Keep final special/EOS token at the end for LAST-token and MEAN pooling.
            ids[511] = ids[n - 1];
            n = 512;
        }
        reset();
        auto batch = llama_batch_get_one(ids, n);
        int rc = has_mem ? llama_decode(ctx.get(), batch) : llama_encode(ctx.get(), batch);
        if (rc != 0) throw std::runtime_error(has_mem ? "decode" : "encode");

        const float *v = llama_get_embeddings_seq(ctx.get(), 0);
        if (!v) throw std::runtime_error("pooling");

        if (is_rank) {
            float score = v[yes_idx];
            if (!std::isfinite(score)) throw std::runtime_error("nonfinite");
            // Qwen3 RANK head in llama.cpp already applies ggml_soft_max over [yes, no].
            // If a single-logit rank model is ever loaded, map logit via sigmoid.
            if (n_cls == 1 && (score < 0.0f || score > 1.0f)) {
                score = 1.0f / (1.0f + std::exp(-score));
            }
            if (score < 0.0f || score > 1.0f) throw std::runtime_error("rank_range");
            return {score};
        }

        if (dim <= 0 || dim > 8192) throw std::runtime_error("dim");
        double sum = 0.0;
        for (int i = 0; i < dim; ++i) sum += double(v[i]) * double(v[i]);
        if (!std::isfinite(sum) || sum <= 0.0) throw std::runtime_error("norm");
        const double inv = 1.0 / std::sqrt(sum);
        std::vector<float> out(dim);
        for (int i = 0; i < dim; ++i) out[i] = static_cast<float>(v[i] * inv);
        return out;
    }
};

#ifdef __ANDROID__
#include <jni.h>
static std::string bytes(JNIEnv *env, jbyteArray a) {
    std::string s(env->GetArrayLength(a), '\0');
    env->GetByteArrayRegion(a, 0, s.size(), reinterpret_cast<jbyte *>(s.data()));
    return s;
}
extern "C" JNIEXPORT jlong JNICALL Java_org_rivu_app_Bekko_open(JNIEnv *env, jobject, jbyteArray path) {
    try { return reinterpret_cast<jlong>(new Encoder(bytes(env, path).c_str())); }
    catch (...) { return 0; }
}
extern "C" JNIEXPORT jfloatArray JNICALL Java_org_rivu_app_Bekko_vector(JNIEnv *env, jobject, jlong ptr, jbyteArray text) {
    try {
        auto values = reinterpret_cast<Encoder *>(ptr)->encode(bytes(env, text));
        auto result = env->NewFloatArray(values.size());
        if (result) env->SetFloatArrayRegion(result, 0, values.size(), values.data());
        return result;
    } catch (...) { return nullptr; }
}
extern "C" JNIEXPORT void JNICALL Java_org_rivu_app_Bekko_release(JNIEnv *, jobject, jlong ptr) {
    delete reinterpret_cast<Encoder *>(ptr);
}
#else
int main(int argc, char **argv) {
    if (argc < 2) return 1;
    bool info_only = (argc >= 3 && std::string(argv[2]) == "--info");
    Encoder model(argv[1]);
    if (info_only) {
        std::cout << "dim=" << model.dim
                  << " pool=" << static_cast<int>(model.pool_type)
                  << " is_rank=" << model.is_rank
                  << " has_mem=" << model.has_mem
                  << " n_cls=" << model.n_cls
                  << " yes_idx=" << model.yes_idx << "\n";
        return 0;
    }
    std::string line;
    while (std::getline(std::cin, line)) {
        // Allow escaped \n in stdin lines so multi-line prompts (Harrier / Qwen3) work cleanly in CLI tests.
        std::string text;
        text.reserve(line.size());
        for (size_t i = 0; i < line.size(); ++i) {
            if (line[i] == '\\' && i + 1 < line.size() && line[i + 1] == 'n') {
                text.push_back('\n');
                ++i;
            } else {
                text.push_back(line[i]);
            }
        }
        auto vec = model.encode(text);
        for (size_t i = 0; i < vec.size(); ++i) {
            if (i) std::cout << ' ';
            std::cout << vec[i];
        }
        std::cout << "\n";
    }
    return 0;
}
#endif
