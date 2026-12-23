#include <dlfcn.h>
#include <jni.h>
#include <stdint.h>
#include "zstd/zstd.h"

// Host unit tests override this, as the desktop zstd-jni library hides the ZSTD_* symbols.
#ifndef ZSTD_LIBRARY
#define ZSTD_LIBRARY "libzstd-jni-1.5.6-9.so"
#endif

namespace {
// Use the same libzstd as the decoder in the pinned zstd-jni AAR.
struct Api {
    void* library = dlopen(ZSTD_LIBRARY, RTLD_NOW | RTLD_LOCAL);

    template<typename F>
    F load(const char* name) {
        return library ? reinterpret_cast<F>(dlsym(library, name)) : nullptr;
    }

    decltype(&ZSTD_createCCtx) create = load<decltype(create)>("ZSTD_createCCtx");
    decltype(&ZSTD_freeCCtx) release = load<decltype(release)>("ZSTD_freeCCtx");
    decltype(&ZSTD_CCtx_setParameter) set = load<decltype(set)>("ZSTD_CCtx_setParameter");
    decltype(&ZSTD_compressStream2) compress = load<decltype(compress)>("ZSTD_compressStream2");
    decltype(&ZSTD_isError) failed = load<decltype(failed)>("ZSTD_isError");
    decltype(&ZSTD_getErrorName) error = load<decltype(error)>("ZSTD_getErrorName");
};

const Api api;

void fail(JNIEnv* env, const char* message) {
    env->ThrowNew(env->FindClass("java/io/IOException"), message);
}

bool check(JNIEnv* env, size_t result) {
    if (!api.failed(result)) return true;
    fail(env, api.error(result));
    return false;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_termux_app_backup_NativeZstd_create(JNIEnv* env, jclass) {
    if (!api.create || !api.release || !api.set || !api.compress || !api.failed || !api.error) {
        fail(env, "Zstd library unavailable");
        return 0;
    }
    ZSTD_CCtx* ctx = api.create();
    if (!ctx) {
        fail(env, "Cannot allocate Zstd encoder");
        return 0;
    }
    if (!check(env, api.set(ctx, ZSTD_c_compressionLevel, 6)) ||
        !check(env, api.set(ctx, ZSTD_c_nbWorkers, 4)) ||
        !check(env, api.set(ctx, ZSTD_c_checksumFlag, 1))) {
        api.release(ctx);
        return 0;
    }
    return reinterpret_cast<jlong>(ctx);
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_termux_app_backup_NativeZstd_encode(JNIEnv* env, jclass, jlong handle,
        jobject source, jint offset, jint count, jobject destination, jboolean finish) {
    auto* ctx = reinterpret_cast<ZSTD_CCtx*>(handle);
    void* src = env->GetDirectBufferAddress(source);
    void* dst = env->GetDirectBufferAddress(destination);
    jlong capacity = env->GetDirectBufferCapacity(destination);
    if (!ctx || !src || !dst || offset < 0 || count < offset ||
        count > env->GetDirectBufferCapacity(source) || capacity <= 0 || capacity > INT32_MAX) {
        fail(env, "Invalid Zstd buffer");
        return 0;
    }
    ZSTD_inBuffer input{src, static_cast<size_t>(count), static_cast<size_t>(offset)};
    ZSTD_outBuffer output{dst, static_cast<size_t>(capacity), 0};
    size_t remaining = api.compress(ctx, &output, &input, finish ? ZSTD_e_end : ZSTD_e_continue);
    if (!check(env, remaining)) return 0;
    // Low word is the output length. The high word is the new input position,
    // or -1 once the final frame and checksum have been fully written.
    uint64_t position = finish && remaining == 0 ? UINT32_MAX : input.pos;
    return static_cast<jlong>((position << 32) | output.pos);
}

extern "C" JNIEXPORT void JNICALL
Java_com_termux_app_backup_NativeZstd_release(JNIEnv*, jclass, jlong handle) {
    api.release(reinterpret_cast<ZSTD_CCtx*>(handle));
}
