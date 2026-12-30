// RKNN NPU JNI 封装：dlopen 设备自带 /vendor/lib64/librknnrt.so（RK3568）
// 输入：uint8 NHWC RGB；输出：float32（want_float=1）
#include <jni.h>
#include <dlfcn.h>
#include <android/log.h>
#include <cstring>
#include <vector>
#include "rknn_api.h"

#define LOG_TAG "SR71RKNN"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

typedef int (*fn_init)(rknn_context*, void*, uint32_t, uint32_t, rknn_init_extend*);
typedef int (*fn_destroy)(rknn_context);
typedef int (*fn_query)(rknn_context, rknn_query_cmd, void*, uint32_t);
typedef int (*fn_inputs_set)(rknn_context, uint32_t, rknn_input[]);
typedef int (*fn_run)(rknn_context, rknn_run_extend*);
typedef int (*fn_outputs_get)(rknn_context, uint32_t, rknn_output[], rknn_output_extend*);
typedef int (*fn_outputs_release)(rknn_context, uint32_t, rknn_output[]);

static void* gLib = nullptr;
static fn_init p_init = nullptr;
static fn_destroy p_destroy = nullptr;
static fn_query p_query = nullptr;
static fn_inputs_set p_inputs_set = nullptr;
static fn_run p_run = nullptr;
static fn_outputs_get p_outputs_get = nullptr;
static fn_outputs_release p_outputs_release = nullptr;

static bool loadRknn() {
    if (gLib) return true;
    const char* paths[] = {"librknnrt.so", "/vendor/lib64/librknnrt.so"};
    for (const char* p : paths) {
        gLib = dlopen(p, RTLD_NOW | RTLD_GLOBAL);
        if (gLib) { LOGI("dlopen 成功：%s", p); break; }
    }
    if (!gLib) { LOGE("dlopen librknnrt.so 失败：%s", dlerror()); return false; }
    p_init = (fn_init)dlsym(gLib, "rknn_init");
    p_destroy = (fn_destroy)dlsym(gLib, "rknn_destroy");
    p_query = (fn_query)dlsym(gLib, "rknn_query");
    p_inputs_set = (fn_inputs_set)dlsym(gLib, "rknn_inputs_set");
    p_run = (fn_run)dlsym(gLib, "rknn_run");
    p_outputs_get = (fn_outputs_get)dlsym(gLib, "rknn_outputs_get");
    p_outputs_release = (fn_outputs_release)dlsym(gLib, "rknn_outputs_release");
    if (!p_init || !p_destroy || !p_query || !p_inputs_set || !p_run ||
        !p_outputs_get || !p_outputs_release) {
        LOGE("dlsym 失败");
        return false;
    }
    // 打印运行时版本
    rknn_sdk_version ver{};
    if (p_query(0, RKNN_QUERY_SDK_VERSION, &ver, sizeof(ver)) == 0) {
        LOGI("RKNN runtime: api=%s drv=%s", ver.api_version, ver.drv_version);
    }
    return true;
}

extern "C" {

// 初始化：传入 rknn 模型字节，返回上下文句柄（0=失败）
JNIEXPORT jlong JNICALL
Java_com_sr71_radar_ai_RknnEngine_nativeInit(JNIEnv* env, jclass, jbyteArray model) {
    if (!loadRknn()) return 0;
    jsize len = env->GetArrayLength(model);
    std::vector<char> buf(len);
    env->GetByteArrayRegion(model, 0, len, (jbyte*)buf.data());
    rknn_context ctx = 0;
    int ret = p_init(&ctx, buf.data(), (uint32_t)len, 0, nullptr);
    if (ret != 0) { LOGE("rknn_init 失败 ret=%d", ret); return 0; }
    rknn_input_output_num io{};
    if (p_query(ctx, RKNN_QUERY_IN_OUT_NUM, &io, sizeof(io)) == 0) {
        LOGI("模型加载 OK：输入 %u 输出 %u", io.n_input, io.n_output);
    }
    return (jlong)ctx;
}

// 推理：rgb = uint8 NHWC（w*h*3），outFloats 接收输出 0 的 float 数据
// 返回输出 float 个数，负数=失败
JNIEXPORT jint JNICALL
Java_com_sr71_radar_ai_RknnEngine_nativeRun(JNIEnv* env, jclass, jlong ctx,
                                         jbyteArray rgb, jint w, jint h,
                                         jfloatArray outFloats) {
    if (!ctx) return -1;
    jsize rgbLen = env->GetArrayLength(rgb);
    rknn_input input{};
    input.index = 0;
    input.size = (uint32_t)rgbLen;
    input.pass_through = 0;
    input.type = RKNN_TENSOR_UINT8;
    input.fmt = RKNN_TENSOR_NHWC;
    std::vector<uint8_t> buf(rgbLen);
    env->GetByteArrayRegion(rgb, 0, rgbLen, (jbyte*)buf.data());
    input.buf = buf.data();
    int ret = p_inputs_set((rknn_context)ctx, 1, &input);
    if (ret != 0) { LOGE("inputs_set ret=%d", ret); return -2; }
    ret = p_run((rknn_context)ctx, nullptr);
    if (ret != 0) { LOGE("run ret=%d", ret); return -3; }
    rknn_input_output_num io{};
    p_query((rknn_context)ctx, RKNN_QUERY_IN_OUT_NUM, &io, sizeof(io));
    std::vector<rknn_output> outs(io.n_output);
    for (uint32_t i = 0; i < io.n_output; i++) {
        outs[i].index = i;
        outs[i].want_float = 1;
        outs[i].is_prealloc = 0;
    }
    ret = p_outputs_get((rknn_context)ctx, io.n_output, outs.data(), nullptr);
    if (ret != 0) { LOGE("outputs_get ret=%d", ret); return -4; }
    uint32_t nFloats = outs[0].size / sizeof(float);
    jsize cap = env->GetArrayLength(outFloats);
    uint32_t n = nFloats < (uint32_t)cap ? nFloats : (uint32_t)cap;
    env->SetFloatArrayRegion(outFloats, 0, n, (jfloat*)outs[0].buf);
    p_outputs_release((rknn_context)ctx, io.n_output, outs.data());
    return (jint)n;
}

JNIEXPORT void JNICALL
Java_com_sr71_radar_ai_RknnEngine_nativeRelease(JNIEnv*, jclass, jlong ctx) {
    if (ctx) p_destroy((rknn_context)ctx);
}

}
