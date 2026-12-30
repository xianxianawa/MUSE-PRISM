// JNI 入口：com.muse.core.noderuntime.NodeJniBridge 的 native 方法。
// node::Start() 会阻塞调用线程直到 Node 退出，Kotlin 侧在专用线程调用。
#include <jni.h>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>
#include <unistd.h>
#include <pthread.h>
#include <android/log.h>

#include "node.h"
#include "muse-bridge.h"

namespace {

JavaVM* g_vm = nullptr;
jclass g_bridge_class = nullptr;      // 全局引用 com.muse.noderuntime.NodeJniBridge
jmethodID g_on_message = nullptr;     // static void onMessageFromNode(String)
std::mutex g_vm_mutex;

constexpr const char* kTag = "MUSE-NODE";

// stdout/stderr → logcat（nodejs-mobile 官方做法）
int g_pipe_stdout[2];
int g_pipe_stderr[2];

void* StdoutThread(void*) {
    char buf[2048];
    ssize_t n;
    while ((n = read(g_pipe_stdout[0], buf, sizeof buf - 1)) > 0) {
        if (n > 0 && buf[n - 1] == '\n') --n;
        buf[n] = 0;
        __android_log_write(ANDROID_LOG_INFO, kTag, buf);
    }
    return nullptr;
}

void* StderrThread(void*) {
    char buf[2048];
    ssize_t n;
    while ((n = read(g_pipe_stderr[0], buf, sizeof buf - 1)) > 0) {
        if (n > 0 && buf[n - 1] == '\n') --n;
        buf[n] = 0;
        __android_log_write(ANDROID_LOG_WARN, kTag, buf);
    }
    return nullptr;
}

void StartLogRedirect() {
    setvbuf(stdout, nullptr, _IONBF, 0);
    pipe(g_pipe_stdout);
    dup2(g_pipe_stdout[1], STDOUT_FILENO);
    setvbuf(stderr, nullptr, _IONBF, 0);
    pipe(g_pipe_stderr);
    dup2(g_pipe_stderr[1], STDERR_FILENO);
    pthread_t t;
    pthread_create(&t, nullptr, StdoutThread, nullptr);
    pthread_detach(t);
    pthread_create(&t, nullptr, StderrThread, nullptr);
    pthread_detach(t);
}

// JS → Kotlin：在 Node 线程被调用，需要自己拿 JNIEnv。
void OnMessageFromNode(const char* message) {
    std::lock_guard<std::mutex> lock(g_vm_mutex);
    if (g_vm == nullptr || g_bridge_class == nullptr) return;
    JNIEnv* env = nullptr;
    bool attached = false;
    jint st = g_vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6);
    if (st == JNI_EDETACHED) {
        if (g_vm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
        attached = true;
    } else if (st != JNI_OK) {
        return;
    }
    jstring jmsg = env->NewStringUTF(message ? message : "");
    if (jmsg) {
        env->CallStaticVoidMethod(g_bridge_class, g_on_message, jmsg);
        env->DeleteLocalRef(jmsg);
    }
    if (env->ExceptionCheck()) {
        env->ExceptionDescribe();
        env->ExceptionClear();
    }
    // 不 Detach：Node 线程会反复回调，反复 attach/detach 开销大且 Node 的
    // ThreadExit 析构会被 Android 的 detach 清掉。线程退出时 VM 自动清理。
    (void)attached;
}

}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    g_vm = vm;
    return JNI_VERSION_1_6;
}

// Kotlin → Node：投递一条 JSON 消息。线程安全。
extern "C" JNIEXPORT void JNICALL
Java_com_muse_core_noderuntime_NodeJniBridge_sendMessage(
    JNIEnv* env, jclass, jstring message) {
    if (!message) return;
    const char* utf = env->GetStringUTFChars(message, nullptr);
    if (utf) {
        muse_bridge_notify(utf);
        env->ReleaseStringUTFChars(message, utf);
    }
}

// 启动 Node 运行时。阻塞直到 worker 脚本退出。
// argv: ["node", "<worker.cjs 绝对路径>", ...]
extern "C" JNIEXPORT jint JNICALL
Java_com_muse_core_noderuntime_NodeJniBridge_startNodeWithArguments(
    JNIEnv* env, jclass, jobjectArray arguments) {
    if (g_bridge_class == nullptr) {
        jclass local = env->FindClass("com/muse/core/noderuntime/NodeJniBridge");
        if (!local) {
            env->ExceptionClear();
            __android_log_write(ANDROID_LOG_ERROR, kTag, "NodeJniBridge class not found");
            return -1;
        }
        g_bridge_class = (jclass)env->NewGlobalRef(local);
        env->DeleteLocalRef(local);
        g_on_message = env->GetStaticMethodID(g_bridge_class, "onMessageFromNode", "(Ljava/lang/String;)V");
        if (!g_on_message) {
            env->ExceptionClear();
            __android_log_write(ANDROID_LOG_ERROR, kTag, "onMessageFromNode not found");
            return -1;
        }
    }

    // libuv 要求 argv 在连续内存上
    jsize argc = env->GetArrayLength(arguments);
    std::vector<std::string> storage;
    storage.reserve(argc);
    size_t total = 0;
    for (jsize i = 0; i < argc; i++) {
        auto js = (jstring)env->GetObjectArrayElement(arguments, i);
        const char* utf = env->GetStringUTFChars(js, nullptr);
        storage.emplace_back(utf ? utf : "");
        env->ReleaseStringUTFChars(js, utf);
        env->DeleteLocalRef(js);
        total += storage.back().size() + 1;
    }
    std::vector<char> buffer(total);
    std::vector<char*> argv(argc);
    char* cursor = buffer.data();
    for (jsize i = 0; i < argc; i++) {
        argv[i] = cursor;
        std::memcpy(cursor, storage[i].c_str(), storage[i].size() + 1);
        cursor += storage[i].size() + 1;
    }

    muse_bridge_register_cb(&OnMessageFromNode);
    StartLogRedirect();

    __android_log_print(ANDROID_LOG_INFO, kTag, "starting node %s", NODE_VERSION_STRING);
    int rc = node::Start(static_cast<int>(argc), argv.data());
    __android_log_print(ANDROID_LOG_INFO, kTag, "node exited with %d", rc);
    return static_cast<jint>(rc);
}
