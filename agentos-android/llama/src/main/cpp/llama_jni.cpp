// Thin JNI bridge for com.agentos.llama.LlamaInference. The core call sequence
// (load model -> tokenize -> decode loop -> grammar-constrained sample -> free)
// mirrors llama.cpp's own examples/simple/simple.cpp, pinned to release b9995.
//
// One llama_model is loaded once (nativeLoadModel) and reused; nativeGenerate
// creates a fresh llama_context per call rather than keeping one resident, so
// independent classification calls never share KV-cache state.
//
// nativeOpenContext/nativeGenerateCached/nativeCloseContext are the resident
// alternative: one llama_context with several sequences, one per task (intent
// classification, prescription extraction, ...). Each sequence keeps the KV of
// its previous prompt; a new prompt reuses the longest token prefix it shares
// with that previous prompt (the task's fixed instructions) and decodes only the
// rest. Measured on the F34 (phase_d/vlm_eval/MODEL_CONSOLIDATION.md): Qwen2-VL-2B
// classification 37 s -> 5.4 s with the same output.
#include <algorithm>
#include <android/log.h>
#include <chrono>
#include <cmath>
#include <jni.h>
#include <functional>
#include <string>
#include <vector>

#include "ggml-cpu.h"
#include "llama.h"
#include "mtmd-helper.h"
#include "mtmd.h"

#define LOG_TAG "AgentOsLlamaJni"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

// llama.cpp/mtmd log lines (model and KV buffer sizes, clip's flash-attention decision, warnings) to logcat.
void ggml_log_to_logcat(ggml_log_level level, const char *text, void *) {
    int prio;
    switch (level) {
        case GGML_LOG_LEVEL_ERROR: prio = ANDROID_LOG_ERROR; break;
        case GGML_LOG_LEVEL_WARN: prio = ANDROID_LOG_WARN; break;
        case GGML_LOG_LEVEL_INFO: prio = ANDROID_LOG_INFO; break;
        default: return;
    }
    __android_log_write(prio, "AgentOsGgml", text);
}

bool g_backends_loaded = false;

void ensure_backends_loaded() {
    if (!g_backends_loaded) {
        llama_log_set(ggml_log_to_logcat, nullptr);
        ggml_backend_load_all();
        g_backends_loaded = true;
    }
}

std::string jstring_to_string(JNIEnv *env, jstring value) {
    const char *chars = env->GetStringUTFChars(value, nullptr);
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}

std::vector<llama_token> tokenize(const llama_vocab *vocab, const std::string &text) {
    const int n = -llama_tokenize(vocab, text.c_str(), (int32_t) text.size(), nullptr, 0, true, true);
    std::vector<llama_token> tokens(n);
    if (llama_tokenize(vocab, text.c_str(), (int32_t) text.size(), tokens.data(), (int32_t) tokens.size(), true, true) < 0) {
        tokens.clear();
    }
    return tokens;
}

// Same chain nativeGenerate builds: optional grammar, a repetition penalty primed with the prompt
// tokens (see nativeGenerate's comments for why priming is required), greedy.
llama_sampler *make_sampler(const llama_vocab *vocab, const std::string &grammar,
                            const std::vector<llama_token> &prompt_tokens, int penaltyLastN, float repeatPenalty) {
    llama_sampler_chain_params params = llama_sampler_chain_default_params();
    params.no_perf = true;
    llama_sampler *sampler = llama_sampler_chain_init(params);
    if (!grammar.empty()) {
        llama_sampler *grammar_sampler = llama_sampler_init_grammar(vocab, grammar.c_str(), "root");
        if (grammar_sampler != nullptr) {
            llama_sampler_chain_add(sampler, grammar_sampler);
        } else {
            LOGE("Grammar failed to parse — generating unconstrained");
        }
    }
    llama_sampler *rep_penalty = llama_sampler_init_penalties(penaltyLastN, repeatPenalty, 0.0f, 0.0f);
    if (penaltyLastN > 0) {
        for (llama_token t : prompt_tokens) {
            llama_sampler_accept(rep_penalty, t);
        }
    }
    llama_sampler_chain_add(sampler, rep_penalty);
    llama_sampler_chain_add(sampler, llama_sampler_init_greedy());
    return sampler;
}

// Greedy sampling with the grammar applied lazily, as llama.cpp's common_sampler_sample does: pick
// the best token under `chain` (penalties + greedy) first and check only that token against the
// grammar; apply the grammar to the whole vocabulary only when it is rejected. For greedy decoding
// the result is identical to applying the grammar first (penalties only rescale logits; the grammar
// only masks), but checking one candidate instead of ~151k (Qwen's vocabulary) per token is much
// cheaper — on the F34 the eager form made classification ~8.9 s vs ~5.4 s in llama-server.
llama_token sample_grammar_lazy(llama_context *ctx, const llama_vocab *vocab, llama_sampler *chain, llama_sampler *grammar,
                                std::vector<llama_token_data> &cur) {
    const float *logits = llama_get_logits_ith(ctx, -1);
    const int n_vocab = llama_vocab_n_tokens(vocab);
    auto fill = [&]() {
        cur.resize(n_vocab);
        for (llama_token t = 0; t < n_vocab; t++) {
            cur[t] = llama_token_data{t, logits[t], 0.0f};
        }
    };
    fill();
    llama_token_data_array arr = {cur.data(), cur.size(), -1, false};
    llama_sampler_apply(chain, &arr);
    llama_token token = arr.data[arr.selected].id;
    if (grammar != nullptr) {
        llama_token_data single = {token, 1.0f, 0.0f};
        llama_token_data_array one = {&single, 1, -1, false};
        llama_sampler_apply(grammar, &one);
        if (std::isinf(single.logit) && single.logit < 0) {
            fill();
            arr = {cur.data(), cur.size(), -1, false};
            llama_sampler_apply(grammar, &arr);
            llama_sampler_apply(chain, &arr);
            token = arr.data[arr.selected].id;
        }
        llama_sampler_accept(grammar, token);
    }
    llama_sampler_accept(chain, token);
    return token;
}

struct CachedSession {
    llama_context *ctx;
    // Persistent worker threads for every decode on this context, as llama-server attaches. Without
    // one, ggml creates and joins its worker threads on every llama_decode — once per generated
    // token — and on the F34 the workers barely ran (one thread at ~96%, three freshly created
    // threads at ~10%): ~210 ms/token in the app vs ~135 ms/token in llama-server.
    ggml_threadpool *threadpool;
    int n_batch;
    // Prompt tokens whose KV each sequence currently holds, position i = token i.
    std::vector<std::vector<llama_token>> seq_tokens;
    int last_n_prompt = 0;
    int last_n_reused = 0;
    int last_n_generated = 0;
};

// Decodes tokens[from..] into sequence `seq` at positions from.., in n_batch chunks, requesting
// logits only for the final prompt token.
bool decode_prompt(CachedSession *s, int seq, const std::vector<llama_token> &tokens, size_t from) {
    llama_batch batch = llama_batch_init(s->n_batch, 0, 1);
    bool ok = true;
    for (size_t start = from; start < tokens.size() && ok; start += s->n_batch) {
        const size_t end = std::min(tokens.size(), start + (size_t) s->n_batch);
        batch.n_tokens = 0;
        for (size_t i = start; i < end; i++) {
            const int k = batch.n_tokens++;
            batch.token[k] = tokens[i];
            batch.pos[k] = (llama_pos) i;
            batch.n_seq_id[k] = 1;
            batch.seq_id[k][0] = seq;
            batch.logits[k] = (i == tokens.size() - 1);
        }
        ok = llama_decode(s->ctx, batch) == 0;
    }
    llama_batch_free(batch);
    return ok;
}

// Greedy generation on `seq` from position `pos0` (the first position after the prompt), the
// logits for the first token already computed. Shared by the text and image paths.
// [on_piece], when set, receives each token's bytes as soon as it is sampled (streaming, see
// LlamaInference.PieceListener); a piece can end mid-way through a UTF-8 character.
std::string generate_tokens(CachedSession *s, const llama_vocab *vocab, int seq, llama_pos pos0, int maxTokens,
                            llama_sampler *sampler, llama_sampler *grammar_sampler, int *n_generated_out,
                            const std::function<void(const char *, int)> &on_piece = nullptr) {
    std::vector<llama_token_data> cur;
    llama_batch one = llama_batch_init(1, 0, 1);
    std::string result;
    int n_generated = 0;
    while (n_generated < maxTokens) {
        const llama_token token = sample_grammar_lazy(s->ctx, vocab, sampler, grammar_sampler, cur);
        if (llama_vocab_is_eog(vocab, token)) {
            break;
        }
        char piece[256];
        const int n = llama_token_to_piece(vocab, token, piece, sizeof(piece), 0, true);
        if (n > 0) {
            result.append(piece, n);
            if (on_piece) {
                on_piece(piece, n);
            }
        }
        n_generated++;
        one.n_tokens = 1;
        one.token[0] = token;
        one.pos[0] = pos0 + n_generated - 1;
        one.n_seq_id[0] = 1;
        one.seq_id[0][0] = seq;
        one.logits[0] = true;
        if (llama_decode(s->ctx, one)) {
            LOGE("llama_decode failed during generation");
            break;
        }
    }
    llama_batch_free(one);
    *n_generated_out = n_generated;
    return result;
}

} // namespace

extern "C" JNIEXPORT jlong JNICALL
Java_com_agentos_llama_LlamaInference_nativeLoadModel(JNIEnv *env, jobject, jstring modelPath, jboolean repackWeights) {
    ensure_backends_loaded();

    const std::string path = jstring_to_string(env, modelPath);

    llama_model_params model_params = llama_model_default_params();
    model_params.n_gpu_layers = 0; // CPU only — see root CLAUDE.md (generic NNAPI/CPU, no vendor delegate)
    // Repacking copies the weights into an interleaved layout for faster CPU kernels; the copy is
    // anonymous memory as large as the model itself (934 MiB for Qwen2-VL-2B Q4_K_M), on top of
    // the memory-mapped file. See LlamaInference.load.
    model_params.use_extra_bufts = repackWeights;

    llama_model *model = llama_model_load_from_file(path.c_str(), model_params);
    if (model == nullptr) {
        LOGE("Failed to load model from %s", path.c_str());
        return 0;
    }

    LOGI("Loaded model from %s", path.c_str());
    return reinterpret_cast<jlong>(model);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_agentos_llama_LlamaInference_nativeGenerate(
    JNIEnv *env, jobject, jlong handle, jstring promptJ, jstring grammarJ, jint maxTokens,
    jint repeatPenaltyLastN, jfloat repeatPenalty) {
    auto *model = reinterpret_cast<llama_model *>(handle);
    if (model == nullptr) {
        LOGE("nativeGenerate called with a null model handle");
        return env->NewStringUTF("");
    }

    const std::string prompt = jstring_to_string(env, promptJ);
    const std::string grammar = jstring_to_string(env, grammarJ);
    const llama_vocab *vocab = llama_model_get_vocab(model);

    // Tokenize the prompt.
    const int n_prompt = -llama_tokenize(vocab, prompt.c_str(), (int32_t) prompt.size(), nullptr, 0, true, true);
    std::vector<llama_token> prompt_tokens(n_prompt);
    if (llama_tokenize(vocab, prompt.c_str(), (int32_t) prompt.size(), prompt_tokens.data(),
                        (int32_t) prompt_tokens.size(), true, true) < 0) {
        LOGE("Failed to tokenize prompt");
        return env->NewStringUTF("");
    }

    // Fresh context per call — no state carried between independent classifications.
    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = n_prompt + maxTokens;
    ctx_params.n_batch = std::max(n_prompt, 1);
    ctx_params.no_perf = true;

    llama_context *ctx = llama_init_from_model(model, ctx_params);
    if (ctx == nullptr) {
        LOGE("Failed to create llama_context");
        return env->NewStringUTF("");
    }

    llama_sampler_chain_params sampler_params = llama_sampler_chain_default_params();
    sampler_params.no_perf = true;
    llama_sampler *sampler = llama_sampler_chain_init(sampler_params);
    if (!grammar.empty()) {
        // llama_sampler_init_grammar returns null if grammar_str fails to parse — must
        // check before adding to the chain, otherwise llama_sampler_chain_apply
        // segfaults dereferencing the null sampler.
        llama_sampler *grammar_sampler = llama_sampler_init_grammar(vocab, grammar.c_str(), "root");
        if (grammar_sampler != nullptr) {
            llama_sampler_chain_add(sampler, grammar_sampler);
        } else {
            LOGE("Grammar failed to parse — generating unconstrained");
        }
    }
    // AGENTOS_HANDWRITTEN_PRESCRIPTION_OCR_PLAN.md's recall-gap investigation, 2026-09-24: 83%
    // of all missed medications in a real 15-document test run traced to one cause — Gemma
    // regurgitating its own system-prompt few-shot examples verbatim instead of reading the real
    // OCR text. Root cause, confirmed by reading this exact sampler chain: pure greedy decoding
    // below has never had a repetition penalty, so nothing discourages the model from picking
    // the same high-probability continuation (an exact memorized string) over and over. Scoped,
    // opt-in per the plan's own decision, not a global behavior change — 0/1.0 are llama.cpp's
    // own documented "disabled" values for penalty_last_n/penalty_repeat, so any existing caller
    // that doesn't pass new values (GemmaIntentClassifier included) gets byte-identical behavior
    // to before this change; only PrescriptionParser's own LlamaInference.generate() call passes
    // real values. penalty_freq/penalty_present left at their own disabled defaults (0.0f) —
    // penalty_repeat alone is the standard, most-understood lever for exactly this "stop
    // repeating a specific token/short pattern" failure mode; the frequency/presence penalties
    // are a broader, less-targeted tool this fix doesn't need.
    //
    // Real-hardware finding, same investigation: adding this sampler to the chain alone did NOT
    // stop the regurgitation on retest — confirmed why by reading llama_sampler_sample's own
    // implementation (llama-sampler.cpp): it calls llama_sampler_accept() automatically for each
    // *generated* token, but prompt tokens are fed to the context purely via llama_decode below,
    // never through any sampler's accept() — so the penalty's own history ring buffer starts
    // every call completely empty, blind to the few-shot "ZolvaX" text sitting right there in the
    // prompt. The model's first-ever emission of a token has nothing in its own output history to
    // clash with, so nothing gets penalized. llama.cpp's own reference wrapper
    // (common/sampling.cpp's common_sampler_accept) confirms the correct pattern: it feeds every
    // prompt token through the full sampler chain unconditionally, while explicitly gating the
    // *grammar* sampler to skip them (grammar validity only applies to the model's own output,
    // not its input) — so `rep_penalty` is deliberately built as its own object, primed directly
    // (bypassing the shared chain entirely, so grammar's own parse state is never touched by
    // prompt content) with the real prompt tokens, and only added to the chain once already
    // primed.
    //
    // Second real-hardware finding, same investigation: llama_sampler_init_penalties itself
    // clamps a negative penalty_last_n to 0 (`penalty_last_n = std::max(penalty_last_n, 0)`,
    // llama-sampler.cpp) — the header's own "-1 = context size" comment describes a convention
    // llama.cpp's higher-level common_sampler wrapper resolves *before* calling this raw
    // function, not something this function does itself; passing -1 straight through would have
    // silently landed on "disabled," the opposite of intended. Resolved here instead, matching
    // the same ctx_params.n_ctx sizing already used above.
    const int resolvedPenaltyLastN = repeatPenaltyLastN < 0 ? (n_prompt + maxTokens) : repeatPenaltyLastN;
    llama_sampler *rep_penalty = llama_sampler_init_penalties(resolvedPenaltyLastN, repeatPenalty, 0.0f, 0.0f);
    if (resolvedPenaltyLastN > 0) {
        for (llama_token t : prompt_tokens) {
            llama_sampler_accept(rep_penalty, t);
        }
    }
    llama_sampler_chain_add(sampler, rep_penalty);
    llama_sampler_chain_add(sampler, llama_sampler_init_greedy());

    std::string result;
    llama_batch batch = llama_batch_get_one(prompt_tokens.data(), (int32_t) prompt_tokens.size());

    for (int n_pos = 0, n_decoded = 0; n_pos + batch.n_tokens < n_prompt + maxTokens && n_decoded < maxTokens;) {
        if (llama_decode(ctx, batch)) {
            LOGE("llama_decode failed");
            break;
        }
        n_pos += batch.n_tokens;

        llama_token new_token = llama_sampler_sample(sampler, ctx, -1);
        if (llama_vocab_is_eog(vocab, new_token)) {
            break;
        }

        char piece[256];
        int n = llama_token_to_piece(vocab, new_token, piece, sizeof(piece), 0, true);
        if (n > 0) {
            result.append(piece, n);
        }
        n_decoded++;

        batch = llama_batch_get_one(&new_token, 1);
    }

    llama_sampler_free(sampler);
    llama_free(ctx);

    LOGI("Generated %zu chars", result.size());
    return env->NewStringUTF(result.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_agentos_llama_LlamaInference_nativeFree(JNIEnv *, jobject, jlong handle) {
    auto *model = reinterpret_cast<llama_model *>(handle);
    if (model != nullptr) {
        llama_model_free(model);
    }
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_agentos_llama_LlamaInference_nativeOpenContext(
    JNIEnv *, jobject, jlong modelHandle, jint nCtx, jint nSeq, jint nThreads, jint nUbatch) {
    auto *model = reinterpret_cast<llama_model *>(modelHandle);
    if (model == nullptr) {
        return 0;
    }
    llama_context_params ctx_params = llama_context_default_params();
    ctx_params.n_ctx = nCtx;
    ctx_params.n_batch = 512;
    // The compute buffer is reserved for logits on every token of a ubatch: n_ubatch x 152k vocab
    // x 4 bytes, ~300 MiB at 512 for Qwen2-VL. See LlamaInference.openContext.
    ctx_params.n_ubatch = nUbatch;
    ctx_params.n_seq_max = nSeq;
    ctx_params.kv_unified = true; // one shared KV buffer; n_ctx is the budget across all sequences
    ctx_params.n_threads = nThreads;
    ctx_params.n_threads_batch = nThreads;
    ctx_params.no_perf = true;
    llama_context *ctx = llama_init_from_model(model, ctx_params);
    if (ctx == nullptr) {
        LOGE("Failed to create resident llama_context (n_ctx=%d, n_seq=%d)", nCtx, nSeq);
        return 0;
    }
    ggml_threadpool_params tpp = ggml_threadpool_params_default(nThreads);
    ggml_threadpool *threadpool = ggml_threadpool_new(&tpp);
    if (threadpool != nullptr) {
        llama_attach_threadpool(ctx, threadpool, threadpool);
    } else {
        LOGE("ggml_threadpool_new failed — decoding with per-call threads");
    }
    auto *session = new CachedSession{ctx, threadpool, 512, std::vector<std::vector<llama_token>>(nSeq)};
    LOGI("Opened resident context: n_ctx=%d n_seq=%d n_threads=%d", nCtx, nSeq, nThreads);
    return reinterpret_cast<jlong>(session);
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_agentos_llama_LlamaInference_nativeGenerateCached(
    JNIEnv *env, jobject, jlong sessionHandle, jlong modelHandle, jint seq, jstring promptJ, jstring grammarJ,
    jint maxTokens, jint repeatPenaltyLastN, jfloat repeatPenalty, jobject listener) {
    auto *s = reinterpret_cast<CachedSession *>(sessionHandle);
    auto *model = reinterpret_cast<llama_model *>(modelHandle);
    if (s == nullptr || model == nullptr || seq < 0 || seq >= (jint) s->seq_tokens.size()) {
        LOGE("nativeGenerateCached: bad session/model/sequence");
        return env->NewStringUTF("");
    }
    const llama_vocab *vocab = llama_model_get_vocab(model);
    const std::vector<llama_token> tokens = tokenize(vocab, jstring_to_string(env, promptJ));
    const std::string grammar = jstring_to_string(env, grammarJ);
    const int n_prompt = (int) tokens.size();
    if (n_prompt == 0 || n_prompt + maxTokens > (int) llama_n_ctx(s->ctx)) {
        LOGE("nativeGenerateCached: prompt of %d tokens + %d does not fit n_ctx %u", n_prompt, maxTokens, llama_n_ctx(s->ctx));
        return env->NewStringUTF("");
    }

    // Longest prefix this sequence already holds; at least the last prompt token is re-decoded so
    // its logits exist to sample from.
    std::vector<llama_token> &cached = s->seq_tokens[seq];
    size_t common = 0;
    while (common < cached.size() && common < tokens.size() && cached[common] == tokens[common]) {
        common++;
    }
    if (common == tokens.size()) {
        common--;
    }
    llama_memory_t mem = llama_get_memory(s->ctx);
    llama_memory_seq_rm(mem, seq, (llama_pos) common, -1);
    cached.resize(common);
    if (!decode_prompt(s, seq, tokens, common)) {
        // Most likely the shared KV buffer is full of the other sequences' prompts: drop every
        // cached sequence and decode this prompt from scratch.
        LOGI("Resident decode failed with %zu cached tokens; clearing all sequences and retrying", common);
        llama_memory_clear(mem, true);
        for (auto &t : s->seq_tokens) {
            t.clear();
        }
        common = 0;
        if (!decode_prompt(s, seq, tokens, 0)) {
            LOGE("Resident decode failed after clearing the cache");
            return env->NewStringUTF("");
        }
    }
    cached = tokens;

    const int penaltyN = repeatPenaltyLastN < 0 ? (n_prompt + maxTokens) : repeatPenaltyLastN;
    llama_sampler *sampler = make_sampler(vocab, "", tokens, penaltyN, repeatPenalty);
    llama_sampler *grammar_sampler = grammar.empty() ? nullptr : llama_sampler_init_grammar(vocab, grammar.c_str(), "root");
    if (!grammar.empty() && grammar_sampler == nullptr) {
        LOGE("Grammar failed to parse — generating unconstrained");
    }
    int n_generated = 0;
    // Streaming: each piece goes to listener.onPiece(byte[]). A Java exception stops the streaming
    // (it is cleared so generation itself still finishes and returns the whole text).
    std::function<void(const char *, int)> on_piece = nullptr;
    jmethodID on_piece_id = nullptr;
    if (listener != nullptr) {
        jclass cls = env->GetObjectClass(listener);
        on_piece_id = env->GetMethodID(cls, "onPiece", "([B)V");
        env->DeleteLocalRef(cls);
    }
    bool streaming = on_piece_id != nullptr;
    if (streaming) {
        on_piece = [&](const char *bytes, int n) {
            if (!streaming) return;
            jbyteArray array = env->NewByteArray(n);
            env->SetByteArrayRegion(array, 0, n, reinterpret_cast<const jbyte *>(bytes));
            env->CallVoidMethod(listener, on_piece_id, array);
            env->DeleteLocalRef(array);
            if (env->ExceptionCheck()) {
                env->ExceptionClear();
                streaming = false;
                LOGE("Streaming listener threw; continuing without it");
            }
        };
    }
    const std::string result = generate_tokens(s, vocab, seq, (llama_pos) n_prompt, maxTokens, sampler, grammar_sampler, &n_generated, on_piece);
    llama_sampler_free(sampler);
    if (grammar_sampler != nullptr) {
        llama_sampler_free(grammar_sampler);
    }
    // Keep only the prompt's KV: the next prompt for this task shares its instructions, never this
    // answer.
    llama_memory_seq_rm(mem, seq, (llama_pos) n_prompt, -1);
    s->last_n_prompt = n_prompt;
    s->last_n_reused = (int) common;
    s->last_n_generated = n_generated;
    return env->NewStringUTF(result.c_str());
}

extern "C" JNIEXPORT jintArray JNICALL
Java_com_agentos_llama_LlamaInference_nativeLastStats(JNIEnv *env, jobject, jlong sessionHandle) {
    auto *s = reinterpret_cast<CachedSession *>(sessionHandle);
    jint values[3] = {0, 0, 0};
    if (s != nullptr) {
        values[0] = s->last_n_prompt;
        values[1] = s->last_n_reused;
        values[2] = s->last_n_generated;
    }
    jintArray out = env->NewIntArray(3);
    env->SetIntArrayRegion(out, 0, 3, values);
    return out;
}

// Persist one sequence's KV + its token list (llama_state_seq_save_file), so a reloaded model can
// restore a long fixed prompt instead of re-decoding it: on the F34 the CLASSIFY instructions take
// ~68 s to decode cold but the model is unloaded after a few idle minutes (2026-11-06).
extern "C" JNIEXPORT jboolean JNICALL
Java_com_agentos_llama_LlamaInference_nativeSaveSequence(JNIEnv *env, jobject, jlong sessionHandle, jint seq, jstring pathJ) {
    auto *s = reinterpret_cast<CachedSession *>(sessionHandle);
    if (s == nullptr || seq < 0 || seq >= (jint) s->seq_tokens.size() || s->seq_tokens[seq].empty()) return JNI_FALSE;
    const std::string path = jstring_to_string(env, pathJ);
    const auto &t = s->seq_tokens[seq];
    const size_t n = llama_state_seq_save_file(s->ctx, path.c_str(), seq, t.data(), t.size());
    LOGI("Saved sequence %d (%zu tokens, %zu bytes) to %s", (int) seq, t.size(), n, path.c_str());
    return n > 0 ? JNI_TRUE : JNI_FALSE;
}

// Restores what nativeSaveSequence wrote into `seq` (same model file required; llama.cpp checks).
// Returns the number of tokens restored, 0 on failure (the caller then just decodes as before).
extern "C" JNIEXPORT jint JNICALL
Java_com_agentos_llama_LlamaInference_nativeLoadSequence(JNIEnv *env, jobject, jlong sessionHandle, jint seq, jstring pathJ) {
    auto *s = reinterpret_cast<CachedSession *>(sessionHandle);
    if (s == nullptr || seq < 0 || seq >= (jint) s->seq_tokens.size()) return 0;
    const std::string path = jstring_to_string(env, pathJ);
    std::vector<llama_token> tokens(llama_n_ctx(s->ctx));
    size_t count = 0;
    llama_memory_seq_rm(llama_get_memory(s->ctx), seq, -1, -1);
    const size_t n = llama_state_seq_load_file(s->ctx, path.c_str(), seq, tokens.data(), tokens.size(), &count);
    if (n == 0 || count == 0) {
        LOGE("Could not restore sequence %d from %s", (int) seq, path.c_str());
        llama_memory_seq_rm(llama_get_memory(s->ctx), seq, -1, -1);
        s->seq_tokens[seq].clear();
        return 0;
    }
    tokens.resize(count);
    s->seq_tokens[seq] = tokens;
    LOGI("Restored sequence %d: %zu tokens from %s", (int) seq, count, path.c_str());
    return (jint) count;
}

extern "C" JNIEXPORT void JNICALL
Java_com_agentos_llama_LlamaInference_nativeCloseContext(JNIEnv *, jobject, jlong sessionHandle) {
    auto *s = reinterpret_cast<CachedSession *>(sessionHandle);
    if (s != nullptr) {
        llama_free(s->ctx);
        if (s->threadpool != nullptr) {
            ggml_threadpool_free(s->threadpool);
        }
        delete s;
    }
}

// Vision (Milestone 2): the multimodal projector for the loaded model, via llama.cpp's mtmd.
// flashAttn: llama_flash_attn_type (-1 auto, 0 disabled, 1 enabled).
extern "C" JNIEXPORT jlong JNICALL
Java_com_agentos_llama_LlamaInference_nativeLoadVision(
    JNIEnv *env, jobject, jlong modelHandle, jstring mmprojPathJ, jint nThreads, jboolean warmup, jint flashAttn) {
    auto *model = reinterpret_cast<llama_model *>(modelHandle);
    if (model == nullptr) {
        return 0;
    }
    const std::string path = jstring_to_string(env, mmprojPathJ);
    mtmd_helper_log_set(ggml_log_to_logcat, nullptr);
    mtmd_context_params params = mtmd_context_params_default();
    params.use_gpu = false;
    params.print_timings = false;
    params.n_threads = nThreads;
    // See LlamaInference.loadVision: clip's warmup for Qwen2-VL reserves buffers for a 46x46-token
    // image, which got the app killed by lmkd on the F34; the caller chooses.
    params.warmup = warmup;
    params.flash_attn_type = (llama_flash_attn_type) flashAttn;
    mtmd_context *vision = mtmd_init_from_file(path.c_str(), model, params);
    if (vision == nullptr) {
        LOGE("Failed to load vision projector from %s", path.c_str());
        return 0;
    }
    LOGI("Loaded vision projector from %s", path.c_str());
    return reinterpret_cast<jlong>(vision);
}

// Generates on `seq` from a prompt containing mtmd's media marker and one RGB image (w*h*3 bytes).
// The sequence is cleared first: an image prompt shares no useful prefix with the previous one.
extern "C" JNIEXPORT jstring JNICALL
Java_com_agentos_llama_LlamaInference_nativeGenerateWithImage(
    JNIEnv *env, jobject, jlong sessionHandle, jlong modelHandle, jlong visionHandle, jint seq, jbyteArray rgbJ,
    jint width, jint height, jstring promptJ, jstring grammarJ, jint maxTokens) {
    auto *s = reinterpret_cast<CachedSession *>(sessionHandle);
    auto *model = reinterpret_cast<llama_model *>(modelHandle);
    auto *vision = reinterpret_cast<mtmd_context *>(visionHandle);
    if (s == nullptr || model == nullptr || vision == nullptr || seq < 0 || seq >= (jint) s->seq_tokens.size()) {
        LOGE("nativeGenerateWithImage: bad session/model/vision/sequence");
        return env->NewStringUTF("");
    }
    const jsize n_bytes = env->GetArrayLength(rgbJ);
    if (width <= 0 || height <= 0 || n_bytes != width * height * 3) {
        LOGE("nativeGenerateWithImage: %d bytes for a %dx%d RGB image", n_bytes, width, height);
        return env->NewStringUTF("");
    }
    std::vector<unsigned char> rgb(n_bytes);
    env->GetByteArrayRegion(rgbJ, 0, n_bytes, reinterpret_cast<jbyte *>(rgb.data()));
    const std::string prompt = jstring_to_string(env, promptJ);
    const std::string grammar = jstring_to_string(env, grammarJ);
    const llama_vocab *vocab = llama_model_get_vocab(model);

    llama_memory_t mem = llama_get_memory(s->ctx);
    llama_memory_seq_rm(mem, seq, -1, -1);
    s->seq_tokens[seq].clear();

    mtmd_bitmap *bitmap = mtmd_bitmap_init((uint32_t) width, (uint32_t) height, rgb.data());
    mtmd_input_chunks *chunks = mtmd_input_chunks_init();
    mtmd_input_text text = {prompt.c_str(), prompt.size(), true, true};
    const mtmd_bitmap *bitmaps[1] = {bitmap};
    std::string result;
    int n_generated = 0;
    llama_pos n_past = 0;
    using clock = std::chrono::steady_clock;
    const auto t0 = clock::now();
    const bool tokenized = mtmd_tokenize(vision, chunks, &text, bitmaps, 1) == 0;
    const auto t1 = clock::now();
    const bool evaluated = tokenized && mtmd_helper_eval_chunks(vision, s->ctx, chunks, 0, seq, s->n_batch, true, &n_past) == 0;
    const auto t2 = clock::now();
    if (!tokenized) {
        LOGE("mtmd_tokenize failed (does the prompt contain the media marker?)");
    } else if (!evaluated) {
        LOGE("mtmd_helper_eval_chunks failed");
    } else {
        llama_sampler *sampler = make_sampler(vocab, "", {}, 0, 1.0f);
        llama_sampler *grammar_sampler = grammar.empty() ? nullptr : llama_sampler_init_grammar(vocab, grammar.c_str(), "root");
        result = generate_tokens(s, vocab, seq, n_past, maxTokens, sampler, grammar_sampler, &n_generated);
        llama_sampler_free(sampler);
        if (grammar_sampler != nullptr) {
            llama_sampler_free(grammar_sampler);
        }
    }
    const auto t3 = clock::now();
    const auto ms = [](clock::time_point a, clock::time_point b) {
        return (long long) std::chrono::duration_cast<std::chrono::milliseconds>(b - a).count();
    };
    LOGI("image %dx%d: tokenize %lldms, encode+decode %lldms (%d positions), generate %lldms (%d tokens)",
         width, height, ms(t0, t1), ms(t1, t2), (int) n_past, ms(t2, t3), n_generated);
    mtmd_input_chunks_free(chunks);
    mtmd_bitmap_free(bitmap);
    llama_memory_seq_rm(mem, seq, -1, -1);
    s->last_n_prompt = (int) n_past;
    s->last_n_reused = 0;
    s->last_n_generated = n_generated;
    return env->NewStringUTF(result.c_str());
}

extern "C" JNIEXPORT void JNICALL
Java_com_agentos_llama_LlamaInference_nativeFreeVision(JNIEnv *, jobject, jlong visionHandle) {
    auto *vision = reinterpret_cast<mtmd_context *>(visionHandle);
    if (vision != nullptr) {
        mtmd_free(vision);
    }
}
