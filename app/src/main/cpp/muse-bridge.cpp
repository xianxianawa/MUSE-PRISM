#include "node.h"
#include "uv.h"
#include "muse-bridge.h"

#include <cstring>
#include <cstdlib>
#include <mutex>
#include <queue>
#include <string>

// 单通道桥接：Kotlin ↔ worker.cjs 之间只走一条 JSON-line 通道。
// 协议见 docs/MUSE_PROVIDER_TECH_DESIGN.md §10.2。

namespace {

muse_bridge_cb g_embedder_cb = nullptr;

v8::Isolate* g_isolate = nullptr;
v8::Persistent<v8::Function> g_listener;
uv_async_t* g_async = nullptr;
std::mutex g_mutex;
std::queue<std::string> g_queue;
bool g_listener_set = false;

// 在 Node 线程执行：取出所有排队消息，逐条调 JS 监听器。
void FlushQueue(uv_async_t* handle) {
    (void)handle;
    for (;;) {
        std::string msg;
        {
            std::lock_guard<std::mutex> lock(g_mutex);
            if (g_queue.empty()) break;
            msg = std::move(g_queue.front());
            g_queue.pop();
        }
        v8::HandleScope scope(g_isolate);
        v8::Local<v8::Function> fn = v8::Local<v8::Function>::New(g_isolate, g_listener);
        v8::Local<v8::Value> global = g_isolate->GetCurrentContext()->Global();
        v8::Local<v8::String> arg = v8::String::NewFromUtf8(
            g_isolate, msg.c_str(), v8::NewStringType::kNormal).ToLocalChecked();
        v8::Local<v8::Value> argv[1] = {arg};
        v8::TryCatch try_catch(g_isolate);
        (void)fn->Call(g_isolate->GetCurrentContext(), global, 1, argv);
        if (try_catch.HasCaught()) {
            v8::String::Utf8Value err(g_isolate, try_catch.Exception());
            fprintf(stderr, "[muse_bridge] listener threw: %s\n", *err ? *err : "<unknown>");
        }
    }
}

// JS: muse_bridge.onMessage(fn)
void Method_OnMessage(const v8::FunctionCallbackInfo<v8::Value>& args) {
    v8::Isolate* isolate = args.GetIsolate();
    if (args.Length() != 1 || !args[0]->IsFunction()) {
        isolate->ThrowException(v8::Exception::TypeError(
            v8::String::NewFromUtf8(isolate, "onMessage(fn) expects a function").ToLocalChecked()));
        return;
    }
    std::lock_guard<std::mutex> lock(g_mutex);
    g_isolate = isolate;
    g_listener.Reset(isolate, v8::Local<v8::Function>::Cast(args[0]));
    if (g_async == nullptr) {
        g_async = (uv_async_t*)malloc(sizeof(uv_async_t));
        uv_async_init(uv_default_loop(), g_async, FlushQueue);
    }
    g_listener_set = true;
}

// JS: muse_bridge.send(jsonString) → Kotlin
void Method_Send(const v8::FunctionCallbackInfo<v8::Value>& args) {
    v8::Isolate* isolate = args.GetIsolate();
    if (args.Length() != 1 || !args[0]->IsString()) {
        isolate->ThrowException(v8::Exception::TypeError(
            v8::String::NewFromUtf8(isolate, "send(message) expects a string").ToLocalChecked()));
        return;
    }
    v8::String::Utf8Value msg(isolate, args[0]);
    if (g_embedder_cb && *msg) {
        g_embedder_cb(*msg);
    }
}

// JS: muse_bridge.isListenerSet() → boolean（用于 Kotlin 侧判断 worker 是否就绪）
void Method_Info(const v8::FunctionCallbackInfo<v8::Value>& args) {
    v8::Isolate* isolate = args.GetIsolate();
    v8::Local<v8::Object> info = v8::Object::New(isolate);
    info->Set(
        isolate->GetCurrentContext(),
        v8::String::NewFromUtf8(isolate, "nodeVersion", v8::NewStringType::kNormal).ToLocalChecked(),
        v8::String::NewFromUtf8(isolate, NODE_VERSION_STRING, v8::NewStringType::kNormal).ToLocalChecked());
    args.GetReturnValue().Set(info);
}

void Init(v8::Local<v8::Object> exports) {
    NODE_SET_METHOD(exports, "onMessage", Method_OnMessage);
    NODE_SET_METHOD(exports, "send", Method_Send);
    NODE_SET_METHOD(exports, "info", Method_Info);
}

}  // namespace

void muse_bridge_register_cb(muse_bridge_cb cb) {
    g_embedder_cb = cb;
}

void muse_bridge_notify(const char* message) {
    {
        std::lock_guard<std::mutex> lock(g_mutex);
        if (!g_listener_set || g_async == nullptr) {
            fprintf(stderr, "[muse_bridge] drop message: listener not registered\n");
            return;
        }
        g_queue.emplace(message);
    }
    uv_async_send(g_async);
}

NODE_MODULE_LINKED(muse_bridge, Init);
