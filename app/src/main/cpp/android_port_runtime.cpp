#include <jni.h>
#include <dlfcn.h>
#include <android/log.h>
#include <algorithm>
#include <cstdint>
#include <cmath>
#include <cstring>
#include <memory>
#include <mutex>
#include <string>
#include <vector>
#include "kinetic_port_v1.h"

namespace {
using QueryFn = int32_t (*)(KineticPortInfoV1*);
using RenderFn = int32_t (*)(const char*, const KineticPortFrameV1*);
using ReleaseFn = void (*)();

struct LoadedPort {
    void* library = nullptr;
    QueryFn query = nullptr;
    RenderFn render = nullptr;
    ReleaseFn release = nullptr;
    std::string id;
    std::string version;
    std::mutex mutex;
    ~LoadedPort() {
        std::lock_guard<std::mutex> lock(mutex);
        if (release) release();
        if (library) dlclose(library);
    }
};

jlong fail(JNIEnv* env, const char* message) {
    jclass type = env->FindClass("java/lang/IllegalStateException");
    if (type) env->ThrowNew(type, message);
    return 0;
}

std::string fromJava(JNIEnv* env, jstring value) {
    if (!value) return {};
    const char* chars = env->GetStringUTFChars(value, nullptr);
    if (!chars) return {};
    std::string result(chars);
    env->ReleaseStringUTFChars(value, chars);
    return result;
}
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_kinetic_app_plugins_AndroidPortNative_nativeLoad(JNIEnv* env, jobject, jstring pathValue) {
    const std::string path = fromJava(env, pathValue);
    if (path.empty()) return fail(env, "Native port path is empty.");
    void* library = dlopen(path.c_str(), RTLD_NOW | RTLD_LOCAL);
    if (!library) {
        const char* error = dlerror();
        return fail(env, error ? error : "Unable to load Android port library.");
    }
    auto port = std::make_unique<LoadedPort>();
    port->library = library;
    port->query = reinterpret_cast<QueryFn>(dlsym(library, "kinetic_port_query_v1"));
    port->render = reinterpret_cast<RenderFn>(dlsym(library, "kinetic_port_render_v1"));
    port->release = reinterpret_cast<ReleaseFn>(dlsym(library, "kinetic_port_release_v1"));
    if (!port->query || !port->render || !port->release) {
        return fail(env, "Port is missing one or more required v1 exports.");
    }
    KineticPortInfoV1 info{};
    info.struct_size = sizeof(info);
    const int32_t result = port->query(&info);
    if (result != 0 || info.abi_version != KINETIC_PORT_ABI_VERSION ||
        info.struct_size < sizeof(KineticPortInfoV1) || !info.port_id || !info.port_version) {
        return fail(env, "Port ABI handshake failed or its version is incompatible.");
    }
    port->id = info.port_id;
    port->version = info.port_version;
    if (port->id.empty() || port->id.size() > 80 || port->version.size() > 64) {
        return fail(env, "Port returned invalid identity metadata.");
    }
    return reinterpret_cast<jlong>(port.release());
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_kinetic_app_plugins_AndroidPortNative_nativeInfo(JNIEnv* env, jobject, jlong handle) {
    auto* port = reinterpret_cast<LoadedPort*>(handle);
    if (!port) return nullptr;
    jclass stringClass = env->FindClass("java/lang/String");
    if (!stringClass) return nullptr;
    jobjectArray result = env->NewObjectArray(2, stringClass, nullptr);
    if (!result) return nullptr;
    jstring id = env->NewStringUTF(port->id.c_str());
    jstring version = env->NewStringUTF(port->version.c_str());
    env->SetObjectArrayElement(result, 0, id);
    env->SetObjectArrayElement(result, 1, version);
    env->DeleteLocalRef(id);
    env->DeleteLocalRef(version);
    return result;
}

extern "C" JNIEXPORT jint JNICALL
Java_com_kinetic_app_plugins_AndroidPortNative_nativeRender(
    JNIEnv* env, jobject, jlong handle, jstring effectName, jint width, jint height,
    jint pixelFormat, jint colorSpace, jdouble timeSeconds, jdouble frameRate,
    jlong frameIndex, jbyteArray input, jbyteArray output, jstring parametersJson) {
    auto* port = reinterpret_cast<LoadedPort*>(handle);
    if (!port || !effectName || !input || !output || !parametersJson) return -100;
    if (width <= 0 || height <= 0 || width > 16384 || height > 16384 ||
        !std::isfinite(timeSeconds) || timeSeconds < 0.0 ||
        !std::isfinite(frameRate) || frameRate < 0.1 || frameRate > 1000.0 || frameIndex < 0) return -101;
    if (colorSpace != 1 && colorSpace != 2) return -101;
    const uint64_t bpp = pixelFormat == 1 ? 4 : (pixelFormat == 2 ? 8 : 0);
    const uint64_t required = static_cast<uint64_t>(width) * static_cast<uint64_t>(height) * bpp;
    if (!bpp || required == 0 || required > 256ULL * 1024ULL * 1024ULL ||
        static_cast<uint64_t>(env->GetArrayLength(input)) != required ||
        static_cast<uint64_t>(env->GetArrayLength(output)) < required) return -102;

    std::vector<uint8_t> source(static_cast<size_t>(required));
    std::vector<uint8_t> destination(static_cast<size_t>(required));
    env->GetByteArrayRegion(input, 0, static_cast<jsize>(required), reinterpret_cast<jbyte*>(source.data()));
    if (env->ExceptionCheck()) return -103;
    std::string effect = fromJava(env, effectName);
    std::string params = fromJava(env, parametersJson);
    if (effect.empty() || effect.size() > 256 || params.size() > 64 * 1024) return -104;

    KineticPortFrameV1 frame{};
    frame.struct_size = sizeof(frame);
    frame.width = static_cast<uint32_t>(width);
    frame.height = static_cast<uint32_t>(height);
    frame.pixel_format = static_cast<uint32_t>(pixelFormat);
    frame.color_space = static_cast<uint32_t>(colorSpace);
    frame.composition_time_seconds = timeSeconds;
    frame.frame_rate = frameRate;
    frame.frame_index = static_cast<uint64_t>(frameIndex);
    frame.input_pixels = source.data();
    frame.output_pixels = destination.data();
    frame.input_bytes = required;
    frame.output_bytes = required;
    frame.parameter_json = params.c_str();
    uint32_t cancelled = 0;
    frame.cancel_flag = &cancelled;

    int32_t status;
    {
        std::lock_guard<std::mutex> lock(port->mutex);
        status = port->render(effect.c_str(), &frame);
    }
    if (status != 0) return status;
    env->SetByteArrayRegion(output, 0, static_cast<jsize>(required), reinterpret_cast<const jbyte*>(destination.data()));
    return env->ExceptionCheck() ? -105 : 0;
}

extern "C" JNIEXPORT void JNICALL
Java_com_kinetic_app_plugins_AndroidPortNative_nativeUnload(JNIEnv*, jobject, jlong handle) {
    delete reinterpret_cast<LoadedPort*>(handle);
}
