#!/usr/bin/env node
'use strict';
// worker.cjs mapError / isNetworkError 的桌面子集测试。
// 用法：node scripts/test-worker-errors.mjs
//
// worker.cjs 是宿主 assets，没有 bundler / 测试框架；这里把它顶部的纯函数切出来跑断言。

import { readFileSync } from 'node:fs';

const src = readFileSync(new URL('../app/src/main/assets/nodejs/worker.cjs', import.meta.url), 'utf8');
const start = src.indexOf('const NETWORK_CODES');
const end = src.indexOf('// 把插件的 cookie 更新收集起来');
if (start < 0 || end < 0) {
    console.error('FAIL: 没在 worker.cjs 里找到 isNetworkError / mapError');
    process.exit(2);
}
const ctx = {};
new Function('ctx', src.slice(start, end) + '\nctx.isNetworkError = isNetworkError; ctx.mapError = mapError;')(ctx);
const { isNetworkError, mapError } = ctx;

const cases = [
    // ---- 本机断网：期望 NETWORK ----
    ['Node fetch TypeError + cause ENOTFOUND', { message: 'fetch failed', cause: { code: 'ENOTFOUND' } }, true],
    ['Node getaddrinfo ENOTFOUND 直接抛', Object.assign(new Error('getaddrinfo ENOTFOUND music.example.com'), { code: 'ENOTFOUND', errno: -3008, syscall: 'getaddrinfo' }), true],
    ['axios AxiosError 无 response', Object.assign(new Error('getaddrinfo ENOTFOUND x'), { isAxiosError: true, code: 'ENOTFOUND' }), true],
    ['axios 超时 ECONNABORTED（无 response）', Object.assign(new Error('timeout of 10000ms exceeded'), { isAxiosError: true, code: 'ECONNABORTED' }), true],
    ['undici UND_ERR_CONNECT', { code: 'UND_ERR_CONNECT', message: 'connect ECONNREFUSED 1.2.3.4:443' }, true],
    ['http.request ECONNRESET', { code: 'ECONNRESET', message: 'read ECONNRESET' }, true],
    ['纯 message "connect ETIMEDOUT"', new Error('connect ETIMEDOUT 10.0.0.1:443'), true],
    ['纯 message "socket hang up"', new Error('socket hang up'), true],
    ['库 reject 了字符串 "connect ENETUNREACH …"', 'connect ENETUNREACH 10.0.0.1:443', true],
    ['非 Error 对象带 cause.code', { code: undefined, message: 'fetch failed', cause: { code: 'ECONNREFUSED' } }, true],
    // ---- 不是本机断网：期望原样透传 ----
    ['axios 有 response 5xx（上游挂了）', Object.assign(new Error('Request failed with status code 503'), { isAxiosError: true, code: 'ERR_BAD_RESPONSE', response: { status: 503 } }), false],
    ['插件业务 fail(AUTH_EXPIRED)', Object.assign(new Error('这首歌需要登录酷狗音乐后播放'), { code: 'AUTH_EXPIRED' }), false],
    ['插件 fail(UPSTREAM) 文案含「超时」', Object.assign(new Error('上游接口超时（504）'), { code: 'UPSTREAM' }), false],
    ['插件 fail(NETWORK) 显式（mapError 应原样保留）', Object.assign(new Error('网络连接失败，请检查网络后重试'), { code: 'NETWORK' }), false],
    ['普通 Error', new Error('Cannot read properties of undefined'), false],
    ['字符串', 'oops', false],
    ['null', null, false],
    ['空 code 空 message 的对象（应显示「未知错误」）', { code: '', message: undefined, authExpired: false }, false, '未知错误'],
];

let ok = 0;
for (const [name, e, want, wantMessage] of cases) {
    const got = isNetworkError(e);
    const m = mapError(e);
    const pass = got === want && (want ? m.code === 'NETWORK' : true) && (!wantMessage || m.message === wantMessage);
    if (pass) ok++;
    console.log((pass ? 'PASS' : 'FAIL') + '  ' + name.padEnd(44) + ' → network=' + got + '  code=' + m.code + (m.code === 'UPSTREAM' ? '  msg=' + m.message : ''));
}
console.log(ok + '/' + cases.length + ' 通过');
process.exit(ok === cases.length ? 0 : 1);
