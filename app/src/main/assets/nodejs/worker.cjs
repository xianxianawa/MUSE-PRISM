'use strict';
// MUSE Node worker：所有音源插件共用一个 Node 实例。
//
// 协议（MUSE_PROVIDER_TECH_DESIGN.md §10.2）：
//   Kotlin → worker : { id, provider, op, args, credentials? }
//   worker → Kotlin : { id, ok, data? | error: {code,message,authExpired?,retryAfterMs?}, cookieUpdates? }
//                     { event: "ready", data: {...} }   启动握手
//
// 插件契约（与 Rhine plugin.cjs 对齐）：
//   module.exports = function create(host) → { dispatchNative(op, args, ctx) → Promise<any> }
//   ctx = { credentials, setCredential(k,v), log, hostApiVersion, pluginDir }

const path = require('path');
const fs = require('fs');
// Rhine v2 插件兼容层（assets/nodejs/rhine-compat.cjs，打包产物）
const rhineCompat = require('./rhine-compat.cjs');
// muse_bridge 由 libmuse-node.so 以 NODE_MODULE_LINKED 注册，必须走 _linkedBinding 而非 require()
const muse = process._linkedBinding('muse_bridge');

const argv = process.argv.slice(2);
function argValue(name, def) {
    const i = argv.indexOf(name);
    return i >= 0 && i + 1 < argv.length ? argv[i + 1] : def;
}
const pluginDirs = (argValue('--plugins', '') || '').split(/[:;]/).filter(Boolean);
const HOST_API = argValue('--host-api', '1.0');

// Android 的 os.tmpdir() 返回 /tmp（不可写）。上游 API 在模块加载时就会 readFileSync(tmp/anonymous_token)，
// 所以在任何插件 require 之前把 tmpdir 重定向到宿主传来的可写目录，并预置上游期望的空文件。
const tmpDir = argValue('--tmpdir', '');
if (tmpDir) {
    fs.mkdirSync(tmpDir, { recursive: true });
    const os = require('os');
    os.tmpdir = () => tmpDir;
    for (const name of ['anonymous_token', 'xeapi_public_key']) {
        const f = path.join(tmpDir, name);
        if (!fs.existsSync(f)) fs.writeFileSync(f, '', 'utf-8');
    }
}

// Node 18 默认不暴露 globalThis.crypto（Web Crypto API 从 Node 19/20 起才挂到全局），
// 而 NodeJS Mobile 自带的是 18.x。上游库（如 @yakult-green-tea/qq-music-api 的 QIMEI 签名）
// 直接用 globalThis.crypto.subtle / getRandomValues，没有 fallback → TypeError。
// node:crypto 的 webcrypto 就是同一个 Web Crypto 实现，挂到全局即可；已有则不动。
if (typeof globalThis.crypto === 'undefined' || !globalThis.crypto || !globalThis.crypto.subtle) {
    globalThis.crypto = require('crypto').webcrypto;
}

// Node 18（nodejs-mobile）常见问题：libnode 编译时没带完整 ICU。
//   - new TextDecoder('utf-8', { fatal: true }) 直接抛 ERR_NO_ICU（Rhine netease 插件模块加载时就用到）
//   - gb18030 等编码在无 ICU 时抛 ERR_ENCODING_NOT_SUPPORTED（Rhine qq 插件用到）
// 这里包一层：先按原参数创建；失败则去掉 fatal/ignoreBOM 重试；还不支持就降级成非 fatal 的 utf-8
// （解码不再抛错，个别字符按替换符处理，比整个插件加载失败好）。
function patchTextDecoder() {
    const util = require('util');
    const Native = globalThis.TextDecoder || util.TextDecoder;
    if (typeof Native !== 'function') return;
    function CompatTextDecoder(label, options) {
        const opts = Object.assign({}, options || {});
        try {
            return new Native(label, opts);
        } catch (e) {
            const code = e && e.code;
            if (code === 'ERR_NO_ICU' || code === 'ERR_ENCODING_NOT_SUPPORTED' || code === 'ERR_INVALID_ARG_TYPE') {
                delete opts.fatal;
                delete opts.ignoreBOM;
                try {
                    return new Native(label, opts);
                } catch (e2) {
                    return new Native('utf-8', {});
                }
            }
            throw e;
        }
    }
    try {
        CompatTextDecoder.prototype = Native.prototype;
        globalThis.TextDecoder = CompatTextDecoder;
    } catch (e) {
        /* ignore */
    }
    try {
        util.TextDecoder = CompatTextDecoder;
    } catch (e) {
        /* ignore */
    }
}
patchTextDecoder();

// 老版本 Node 18 / undici 没有 Headers.getSetCookie()：Rhine qq 插件直接调用它读 Set-Cookie。
// 用原始 set-cookie 头按「逗号 + name=」切分兜底。
if (typeof Headers !== 'undefined' && typeof Headers.prototype.getSetCookie !== 'function') {
    Headers.prototype.getSetCookie = function () {
        const raw = this.get('set-cookie');
        if (!raw) return [];
        return String(raw)
            .split(/,(?=\s*[A-Za-z0-9_\-]+=)/)
            .map((s) => s.trim())
            .filter(Boolean);
    };
}

// 放行的内置模块。插件已被 esbuild 打成单文件，运行时不应再 require 外部包。
// 安全权衡：Rhine v2 插件（来自 Rhine 插件市场）需要 vm / module（netease 载入 upstream
// auth.js/user.js 与动态模块）、child_process（netease 捆绑的 jsdom/Unblock、QQ 的 app.js
// 顶层 require）；这些原本为防逃逸而禁用，现按 Rhine 兼容需要放开。插件本身仍是用户主动
// 安装的第三方代码，和桌面端 Rhine 相同的信任模型。
const ALLOWED_BUILTIN = new Set([
    'http', 'https', 'http2', 'net', 'tls', 'dns', 'crypto', 'url', 'zlib', 'util', 'path', 'querystring',
    'buffer', 'stream', 'events', 'assert', 'os', 'fs', 'string_decoder', 'tty', 'async_hooks', 'timers',
    'vm', 'module', 'child_process', 'worker_threads',
    'fs/promises', 'stream/promises', 'stream/web', 'util/types', 'timers/promises',
    'diagnostics_channel', 'perf_hooks', 'console', 'readline',
]);
const Module = require('module');
const origLoad = Module._load;
Module._load = function (request, parent, isMain) {
    if (Module.isBuiltin(request)) {
        const bare = request.replace(/^node:/, '');
        if (!ALLOWED_BUILTIN.has(bare)) {
            throw new Error(`[muse-worker] 禁止加载内置模块: ${request}`);
        }
        return origLoad.apply(this, arguments);
    }
    // 非内置：只允许相对/绝对路径（esbuild 单文件插件运行时不应再 require 外部包）
    if (request.startsWith('.') || path.isAbsolute(request)) {
        return origLoad.apply(this, arguments);
    }
    throw new Error(`[muse-worker] 禁止加载外部模块: ${request}`);
};

const plugins = new Map(); // id → { manifest, dir, api }

function log(...a) {
    process.stderr.write('[muse-worker] ' + a.map((x) => (typeof x === 'string' ? x : JSON.stringify(x))).join(' ') + '\n');
}

function readManifest(dir) {
    const file = path.join(dir, 'manifest.json');
    if (!fs.existsSync(file)) return null;
    try {
        return JSON.parse(fs.readFileSync(file, 'utf8'));
    } catch (e) {
        log('bad manifest', dir, e.message);
        return null;
    }
}

function loadPlugin(dir) {
    const manifest = readManifest(dir);
    if (!manifest) return null;
    const entry = path.join(dir, manifest.entry.file);
    if (!fs.existsSync(entry)) {
        log('entry missing', entry);
        return null;
    }
    const ctx = {
        pluginDir: dir,
        manifest,
        hostApiVersion: HOST_API,
        log,
        // 每次请求由 makeCtx 覆盖为本次请求的凭据快照（普通可写属性）
        credentials: {},
        getCredential(key) { return ctx.credentials[key]; },
        setCredential(key, value) { ctx.credentials[key] = value; },
    };
    let api;
    let rhine = false;
    try {
        delete require.cache[require.resolve(entry)];
        const factory = require(entry);
        if (typeof factory === 'function') {
            api = factory(ctx);
        } else if (rhineCompat.isRhineModule(factory)) {
            // Rhine v2 插件：module.exports = { create(host) }，内部是位置参数 + Rhine 模型；
            // 由兼容层包成 MUSE 的 dispatchNative(op, argsObject, ctx)
            api = rhineCompat.createRhineApi(factory, {
                pluginDir: dir,
                manifest,
                hostApiVersion: HOST_API,
                log,
                ctx,
            });
            rhine = true;
        } else {
            api = factory;
        }
    } catch (e) {
        log('plugin load failed', manifest.id, e.stack || e.message);
        return null;
    }
    if (!api || typeof api.dispatchNative !== 'function') {
        log('plugin missing dispatchNative', manifest.id);
        return null;
    }
    return { manifest, dir, api, ctx, rhine };
}

function scanPlugins() {
    plugins.clear();
    for (const root of pluginDirs) {
        if (!fs.existsSync(root)) continue;
        for (const name of fs.readdirSync(root)) {
            const dir = path.join(root, name);
            if (!fs.statSync(dir).isDirectory() || name.startsWith('.')) continue;
            const plugin = loadPlugin(dir);
            if (plugin) {
                if (plugins.has(plugin.manifest.id)) {
                    log('duplicate plugin id, first wins:', plugin.manifest.id);
                } else {
                    plugins.set(plugin.manifest.id, plugin);
                    log('loaded', plugin.manifest.id, plugin.manifest.version);
                }
            }
        }
    }
}

function send(obj) {
    muse.send(JSON.stringify(obj));
}

function ok(id, data, cookieUpdates) {
    const r = { id, ok: true };
    if (data !== undefined) r.data = data;
    if (cookieUpdates) r.cookieUpdates = cookieUpdates;
    send(r);
}

function fail(id, code, message, extra) {
    const error = Object.assign({ code, message: String(message).slice(0, 500) }, extra || {});
    const r = { id, ok: false, error };
    // 失败响应也可能带回 cookie 更新（插件在错误路径清凭据 / 刷新会话）；提到顶层供宿主回写
    if (error.cookieUpdates) r.cookieUpdates = error.cookieUpdates;
    send(r);
}

// Node 传输层错误码（断网 / DNS / 连接拒绝 / 超时）。各插件的 HTTP 库（axios / node-fetch / http.request）
// 抛错时形态不一：有的挂在 e.code，有的在 e.cause.code，有的只在 message 里带 "fetch failed"。
// 这里统一识别并映射成 NETWORK，让 UI 提示「检查网络」而不是「读取失败（502）」。
const NETWORK_CODES = new Set([
    'ENOTFOUND', 'EAI_AGAIN', 'EAI_FAIL', 'ECONNREFUSED', 'ECONNRESET', 'ENETUNREACH', 'EHOSTUNREACH',
    'ETIMEDOUT', 'ECONNABORTED', 'EPIPE', 'ERR_NETWORK', 'UND_ERR_CONNECT', 'UND_ERR_SOCKET', 'E_NET_UNREACH',
]);
const NETWORK_MESSAGE = /fetch failed|getaddrinfo |connect (?:ECONN|ETIMEDOUT)|network (?:is )?unreachable|socket hang up|ECONNREFUSED|ENOTFOUND|ENETUNREACH|ETIMEDOUT|ECONNABORTED/i;

function isNetworkError(e) {
    // 库 reject 字符串的情况很少，但也兜一下
    if (typeof e === 'string') return NETWORK_MESSAGE.test(e);
    if (!e || typeof e !== 'object') return false;
    const codes = [e.code, e.errno, e.syscall === 'getaddrinfo' && 'ENOTFOUND', e.cause && e.cause.code];
    if (codes.some((c) => typeof c === 'string' && NETWORK_CODES.has(c))) return true;
    // axios 的 ERR_BAD_RESPONSE / ECONNABORTED 自带 response；有 response 说明连上了服务器，不算本机断网
    if (e.response && e.response.status) return false;
    // 有的库 reject 的是普通对象 / 字符串（不是 Error 实例），message 可能为空，退回到 String(e)
    const text = typeof e.message === 'string' && e.message ? e.message : String(e);
    return NETWORK_MESSAGE.test(text);
}

function mapError(e) {
    if (isNetworkError(e)) {
        return { code: 'NETWORK', message: '网络连接失败，请检查网络后重试' };
    }
    // 协议错误码必须是非空的大写串；空串 / undefined 都按未知错误走 UPSTREAM
    if (e && typeof e === 'object' && typeof e.code === 'string' && /^[A-Z_]+$/.test(e.code) && e.message) {
        return { code: e.code, message: e.message, authExpired: e.authExpired, retryAfterMs: e.retryAfterMs };
    }
    // 普通对象 String() 出来是 "[object Object]"，没有信息量，归到「未知错误」
    const fallback = e && (typeof e.message === 'string' && e.message ? e.message : (typeof e === 'string' && e) || (e instanceof Error && String(e)) || '');
    return { code: 'UPSTREAM', message: fallback || '未知错误' };
}

// 把插件的 cookie 更新收集起来；ctx.setCredential 调用会记录到 dirty
const dirtyCreds = new Map();
function makeCtx(plugin, requestCreds) {
    dirtyCreds.delete(plugin);
    const base = plugin.ctx;
    base.credentials = Object.assign({}, requestCreds || {});
    const snapshot = new Map(Object.entries(base.credentials));
    base.setCredential = (k, v) => { base.credentials[k] = v; };
    base.getCredential = (k) => base.credentials[k];
    base.__takeUpdates = () => {
        const updates = {};
        for (const [k, v] of Object.entries(base.credentials)) {
            if (snapshot.get(k) !== v) updates[k] = v;
        }
        return updates;
    };
    return base;
}

async function dispatch(msg) {
    const { id, provider, op, args } = msg;
    if (op === '__ping') return ok(id, { pong: true, node: process.version, plugins: [...plugins.keys()] });
    if (op === '__plugins') {
        return ok(id, [...plugins.values()].map((p) => ({
            id: p.manifest.id,
            version: p.manifest.version,
            displayName: p.manifest.displayName || (p.manifest.display && p.manifest.display.name) || p.manifest.id,
            capabilities: p.manifest.capabilities || {}, login: p.manifest.login || {},
        })));
    }
    if (op === '__reload') { scanPlugins(); return ok(id, [...plugins.keys()]); }
    if (op === '__exit') { ok(id, true); setTimeout(() => process.exit(0), 10); return; }
    // MUSE Provider 握手（NodeProvider.initialize / health）：Rhine 插件没有 ping op，统一在 worker 应答
    if (op === 'ping') {
        const p = plugins.get(provider);
        if (!p) return fail(id, 'PLUGIN_NOT_FOUND', `插件未安装: ${provider}`);
        return ok(id, { pong: true, plugin: provider, version: p.manifest.version });
    }

    const plugin = plugins.get(provider);
    if (!plugin) return fail(id, 'PLUGIN_NOT_FOUND', `插件未安装: ${provider}`);
    const ctx = makeCtx(plugin, msg.credentials);
    try {
        const data = await plugin.api.dispatchNative(op, args || {}, ctx);
        const updates = ctx.__takeUpdates();
        ok(id, data === undefined ? null : data, Object.keys(updates).length ? updates : undefined);
    } catch (e) {
        log('dispatch failed', provider, op, e && (e.stack || e.message));
        const updates = ctx.__takeUpdates();
        const mapped = mapError(e);
        fail(id, mapped.code, mapped.message, {
            authExpired: mapped.authExpired,
            retryAfterMs: mapped.retryAfterMs,
            cookieUpdates: Object.keys(updates).length ? updates : undefined,
        });
    }
}

muse.onMessage((line) => {
    let msg;
    try { msg = JSON.parse(line); } catch (e) { log('bad json', line.slice(0, 100)); return; }
    if (typeof msg.id !== 'number') return;
    dispatch(msg).catch((e) => fail(msg.id, 'UPSTREAM', e && e.message));
});

scanPlugins();
send({ event: 'ready', data: { node: process.version, hostApi: HOST_API, plugins: [...plugins.keys()] } });
log('ready; plugins:', [...plugins.keys()].join(',') || '(none)');
