#ifndef MUSE_BRIDGE_H
#define MUSE_BRIDGE_H

// JS 侧 require('muse_bridge') 的 C++ 实现；由 native-lib.cpp 的 JNI 层驱动。
// 线程模型：JS 调用发生在 Node 线程（V8 事件循环），Kotlin 调用 send() 来自任意线程，
// 消息通过 uv_async 投递回 Node 线程，保证 V8 对象只在 Node 线程访问。

typedef void (*muse_bridge_cb)(const char* message);

// 注册 Kotlin 侧回调（JS → Kotlin 方向）。在 startNode 前调用一次。
void muse_bridge_register_cb(muse_bridge_cb cb);

// Kotlin → JS：把一条 JSON 消息投递到 Node 事件循环（线程安全，会拷贝字符串）。
void muse_bridge_notify(const char* message);

#endif
