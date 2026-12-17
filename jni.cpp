#include <jni.h>
#include <string>
#include <vector>
#include <atomic>
#include "llama.h"

static std::atomic<bool> g_stop{false};
struct Handle { llama_model* model; };

// Tamamlanmış UTF-8 dizilerini döndürür, eksik kuyruğu pending içinde bırakır.
static std::string take_valid(std::string& pending) {
    std::string out;
    size_t i = 0, n = pending.size();
    while (i < n) {
        unsigned char c = pending[i];
        size_t len = c < 0x80 ? 1 : (c >> 5) == 6 ? 2 : (c >> 4) == 14 ? 3 : (c >> 3) == 30 ? 4 : 0;
        if (len == 0) { i++; continue; }
        if (i + len > n) break;
        bool ok = true;
        for (size_t k = 1; k < len; k++) if ((pending[i + k] & 0xC0) != 0x80) ok = false;
        if (ok) out.append(pending, i, len);
        i += ok ? len : 1;
    }
    pending.erase(0, i);
    return out;
}

static std::string bytes_to_str(JNIEnv* env, jbyteArray a) {
    jsize n = env->GetArrayLength(a);
    std::string s(n, '\0');
    env->GetByteArrayRegion(a, 0, n, reinterpret_cast<jbyte*>(&s[0]));
    return s;
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_jarvis_ai_LlamaBridge_nativeLoad(JNIEnv* env, jobject, jstring path) {
    static bool inited = false;
    if (!inited) { llama_backend_init(); inited = true; }
    const char* p = env->GetStringUTFChars(path, nullptr);
    llama_model_params mp = llama_model_default_params();
    mp.use_mmap = true;
    llama_model* m = llama_model_load_from_file(p, mp);
    env->ReleaseStringUTFChars(path, p);
    if (!m) return 0;
    return reinterpret_cast<jlong>(new Handle{m});
}

extern "C" JNIEXPORT void JNICALL
Java_com_jarvis_ai_LlamaBridge_nativeFree(JNIEnv*, jobject, jlong h) {
    auto* hd = reinterpret_cast<Handle*>(h);
    if (!hd) return;
    llama_model_free(hd->model);
    delete hd;
}

extern "C" JNIEXPORT void JNICALL
Java_com_jarvis_ai_LlamaBridge_nativeStop(JNIEnv*, jobject) { g_stop = true; }

extern "C" JNIEXPORT jstring JNICALL
Java_com_jarvis_ai_LlamaBridge_nativeGenerate(JNIEnv* env, jobject, jlong h,
        jobjectArray roles, jobjectArray contents, jint maxTok, jint nCtx, jint threads, jobject cb) {
    g_stop = false;
    auto* hd = reinterpret_cast<Handle*>(h);
    if (!hd) return env->NewStringUTF("ERR_NOMODEL");
    llama_model* model = hd->model;
    const llama_vocab* vocab = llama_model_get_vocab(model);

    // Sohbet şablonu
    jsize nm = env->GetArrayLength(roles);
    std::vector<std::string> r(nm), c(nm);
    std::vector<llama_chat_message> msgs(nm);
    for (jsize i = 0; i < nm; i++) {
        auto jr = (jstring)env->GetObjectArrayElement(roles, i);
        const char* rs = env->GetStringUTFChars(jr, nullptr);
        r[i] = rs;
        env->ReleaseStringUTFChars(jr, rs);
        c[i] = bytes_to_str(env, (jbyteArray)env->GetObjectArrayElement(contents, i));
        msgs[i] = {r[i].c_str(), c[i].c_str()};
    }
    std::string tmpl = "chatml";
    {
        std::vector<char> tb(32768);
        int rr = llama_model_meta_val_str(model, "tokenizer.chat_template", tb.data(), tb.size());
        if (rr > 0 && rr < (int)tb.size()) tmpl.assign(tb.data(), rr);
    }
    std::vector<char> buf(16384);
    int len = llama_chat_apply_template(tmpl.c_str(), msgs.data(), msgs.size(), true, buf.data(), buf.size());
    if (len < 0) len = llama_chat_apply_template("chatml", msgs.data(), msgs.size(), true, buf.data(), buf.size());
    if (len < 0) return env->NewStringUTF("ERR_TEMPLATE");
    if (len > (int)buf.size()) {
        buf.resize(len);
        len = llama_chat_apply_template(tmpl.c_str(), msgs.data(), msgs.size(), true, buf.data(), buf.size());
        if (len < 0) return env->NewStringUTF("ERR_TEMPLATE");
    }
    std::string prompt(buf.data(), len);

    // Tokenize
    int nt = -llama_tokenize(vocab, prompt.c_str(), prompt.size(), nullptr, 0, false, true);
    if (nt <= 0) return env->NewStringUTF("ERR_TOKENIZE");
    std::vector<llama_token> toks(nt);
    if (llama_tokenize(vocab, prompt.c_str(), prompt.size(), toks.data(), nt, false, true) < 0)
        return env->NewStringUTF("ERR_TOKENIZE");
    if (nt + 16 > nCtx) return env->NewStringUTF("ERR_CTX");

    llama_context_params cp = llama_context_default_params();
    cp.n_ctx = nCtx;
    cp.n_batch = 256;
    cp.n_ubatch = 256;
    cp.n_threads = threads;
    cp.n_threads_batch = threads;
    llama_context* ctx = llama_init_from_model(model, cp);
    if (!ctx) return env->NewStringUTF("ERR_ALLOC");

    llama_sampler* smpl = llama_sampler_chain_init(llama_sampler_chain_default_params());
    llama_sampler_chain_add(smpl, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(smpl, llama_sampler_init_top_p(0.9f, 1));
    llama_sampler_chain_add(smpl, llama_sampler_init_temp(0.4f));
    llama_sampler_chain_add(smpl, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    std::string err;
    // Prompt'u parça parça işle
    for (int i = 0; i < nt && err.empty(); i += 256) {
        if (g_stop) break;
        int cnt = std::min(256, nt - i);
        llama_batch b = llama_batch_get_one(toks.data() + i, cnt);
        if (llama_decode(ctx, b) != 0) err = "ERR_DECODE";
    }

    jclass cls = env->GetObjectClass(cb);
    jmethodID mid = env->GetMethodID(cls, "onToken", "([B)Z");
    std::string pending;
    int generated = 0;
    while (err.empty() && !g_stop && generated < maxTok && nt + generated < nCtx - 1) {
        llama_token t = llama_sampler_sample(smpl, ctx, -1);
        if (llama_vocab_is_eog(vocab, t)) break;
        char pb[256];
        int pl = llama_token_to_piece(vocab, t, pb, sizeof(pb), 0, true);
        if (pl > 0) pending.append(pb, pl);
        std::string out = take_valid(pending);
        if (!out.empty()) {
            jbyteArray arr = env->NewByteArray(out.size());
            env->SetByteArrayRegion(arr, 0, out.size(), reinterpret_cast<const jbyte*>(out.data()));
            jboolean cont = env->CallBooleanMethod(cb, mid, arr);
            env->DeleteLocalRef(arr);
            if (!cont) break;
        }
        llama_batch b = llama_batch_get_one(&t, 1);
        if (llama_decode(ctx, b) != 0) { err = "ERR_DECODE"; break; }
        generated++;
    }
    llama_sampler_free(smpl);
    llama_free(ctx);
    return env->NewStringUTF(err.c_str());
}
