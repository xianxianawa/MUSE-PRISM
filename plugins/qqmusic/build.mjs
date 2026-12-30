// QQ 音乐插件构建脚本：被 scripts/build-plugin.mjs 调用（plugin.json 的 buildScript 字段）。
// 职责：esbuild 把 plugin.js + @yakult-green-tea/qq-music-api 3.4.0 打成单文件 → .build/plugin.cjs
//
// 调用方式：不起 Koa 服务器，直接 require 库的 service / handler 层（和库自己的
// `controllers/operation.js` 一样手工拼 request 对象）。所以 koa 全家桶不会被引用；但库的
// `node/index.js`、`app.js` 顶层 require 了它们，为保险仍提供 stub。
//
// nodejs-mobile 的 Node 不含 ICU（--without-intl），`new TextDecoder(label, { ...options })`
// 会抛 ERR_NO_ICU，`new TextDecoder('gb18030')` 则需要 full-icu。补丁把所有带 label/options
// 的 TextDecoder 改成无参构造（= UTF-8）：fatal / ignoreBOM 只是严格模式，解码结果随后都经
// JSON.parse 或正则校验；gb18030 回退分支在上游实际返回 UTF-8 的今天不会命中。
'use strict';

import { build } from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';
import { writeFileSync, mkdirSync, readFileSync, existsSync } from 'node:fs';

const here = dirname(fileURLToPath(import.meta.url));
const workDir = join(here, '.build');
mkdirSync(workDir, { recursive: true });

// 上游 package.json 的 exports 只开放了 "." / "./node" / "./serverless" / "./mqtt"，
// 我们要直接 require dist/src 里的 service / handler（绕过 Koa），esbuild 遵守 exports 会拒绝。
// 这个插件把 `@yakult-green-tea/qq-music-api/dist/src/<path>` 重定向到 node_modules 下的路径
// （不 realpath：pnpm 把依赖放在 .pnpm/<pkg>/node_modules/，只有经过符号链接路径才能让
// esbuild 找到 axios / ws）。
const PKG = '@yakult-green-tea/qq-music-api';
const pkgRoot = join(here, 'node_modules', PKG);
const bypassExports = {
    name: 'bypass-package-exports',
    setup(b) {
        b.onResolve({ filter: new RegExp(`^${PKG.replace(/[/@]/g, '\\$&')}/dist/src/`) }, async (args) => {
            const rel = args.path.slice(PKG.length + 1); // dist/src/...
            const linked = join(pkgRoot, rel);
            const file = existsSync(linked) ? linked : existsSync(linked + '.js') ? linked + '.js' : null;
            if (!file) return { errors: [{ text: `bypassExports: ${rel} 不存在` }] };
            // 交给 esbuild 的标准解析（相对路径不受 exports 限制），保留 resolveDir 让后续 axios/ws 可找到
            return b.resolve(file, { resolveDir: args.resolveDir, kind: args.kind });
        });
    },
};

const stubs = {
    koa: 'export default class Koa { use() { return this; } listen() { throw new Error("koa stub"); } }',
    'koa-router': 'export default class Router { get() { return this; } post() { return this; } routes() { return async () => {}; } allowedMethods() { return async () => {}; } }',
    'koa-bodyparser': 'export default () => async () => {};',
    'koa-static': 'export default () => async () => {};',
    // ws 的可选原生加速 addon。必须 stub 成"抛错"而不是空模块：ws 的加载逻辑是
    // `try { bufferUtil = require('bufferutil') } catch {}` 然后按 `bufferUtil != null` 分支，
    // 空对象 {} 会让 ws 以为有 addon 可用，Sender.frame 调 bu.mask 时 TypeError（真机/模拟器都复现）。
    // 抛错走 ws 自己的 JS fallback，而且被 ws 的 try/catch 吞掉，不会触发 worker 白名单报错。
    bufferutil: 'throw new Error("bufferutil is not available; ws falls back to JS");',
    'utf-8-validate': 'throw new Error("utf-8-validate is not available; ws falls back to JS");',
};
const alias = {};
for (const name of Object.keys(stubs)) {
    const f = join(workDir, name.replace(/[/@]/g, '_') + '.stub.js');
    writeFileSync(f, stubs[name]);
    alias[name] = f;
}

/** 把 `new TextDecoder(<任何带 label 或 options 的形式>)` 改成 `new TextDecoder()` */
const TD = /new TextDecoder\(\s*(?:['"][^'"]+['"]\s*(?:,\s*\{[^}]*\})?\s*|\{[^}]*\})\)/g;
const patchedFiles = [];
const patchNoIcu = {
    name: 'patch-textdecoder-no-icu',
    setup(b) {
        b.onLoad({ filter: /[/\\](cgi|cloud|preferences|bytes|crypto|sealedSession|ptlogin)\.js$/ }, async (args) => {
            const src = readFileSync(args.path, 'utf8');
            const patched = src.replace(TD, 'new TextDecoder()');
            if (patched !== src) {
                patchedFiles.push(args.path.split(/[\\/]/).slice(-2).join('/'));
                return { contents: patched, loader: 'js', resolveDir: dirname(args.path) };
            }
            return null;
        });
    },
};

const outFile = join(workDir, 'plugin.cjs');

await build({
    entryPoints: [join(here, 'plugin.js')],
    outfile: outFile,
    bundle: true,
    platform: 'node',
    format: 'cjs',
    target: 'node18',
    legalComments: 'inline',
    logLevel: 'warning',
    alias,
    plugins: [bypassExports, patchNoIcu],
    external: [],
    banner: {
        js: '// MUSE qqmusic plugin — bundles @yakult-green-tea/qq-music-api 3.4.0 (MIT), ws (MIT), axios (MIT), zod (MIT)',
    },
    define: { 'process.env.NODE_ENV': '"production"' },
});

const size = readFileSync(outFile).length;
console.log(`  esbuild → ${outFile}  ${(size / 1024 / 1024).toFixed(2)} MB`);
console.log(`  [patch] TextDecoder 补丁命中: ${patchedFiles.length ? patchedFiles.join(', ') : '（无）'}`);
