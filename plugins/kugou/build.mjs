// 酷狗插件构建脚本：被 scripts/build-plugin.mjs 调用（plugin.json 的 buildScript 字段）。
// 职责：esbuild 把 plugin.js + upstream/（KuGouMusicApi 1.6.3 源码）打成单文件 → .build/plugin.cjs
//
// 上游 main.js 用 fs.readdirSync 动态 require module/*.js，esbuild 无法静态分析；kugou-shim.js
// 用字面量 require 逐个列出用到的模块替代。server.js（express）/ dotenv 不打包。
//
// 上游对无 ICU 的 Node 友好：crypto.js 的 TextDecoder 用 typeof 守卫 + 无参构造，
// 不需要 ADR-015 / ADR-016 那样的 TextDecoder 补丁。依赖全是纯 JS（crypto-js / big-integer /
// node-forge / pako / axios / qrcode）。
'use strict';

import { build } from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';
import { readFileSync, mkdirSync } from 'node:fs';

const here = dirname(fileURLToPath(import.meta.url));
const workDir = join(here, '.build');
mkdirSync(workDir, { recursive: true });

// 上游 util/runtime.js 在顶层 require('dotenv').config()：我们不起服务器、不读 .env，stub 掉
import { writeFileSync } from 'node:fs';
const stubs = {
    dotenv: 'module.exports = { config: () => ({ parsed: {} }) };',
};
const alias = {};
for (const name of Object.keys(stubs)) {
    const f = join(workDir, name + '.stub.js');
    writeFileSync(f, stubs[name]);
    alias[name] = f;
}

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
    external: [],
    banner: {
        js: '// MUSE kugou plugin — bundles KuGouMusicApi 1.6.3 (MIT, github.com/MakcRe/KuGouMusicApi), axios (MIT), crypto-js (MIT), big-integer (MIT), node-forge (BSD), pako (MIT), qrcode (MIT)',
    },
    // 不 define process.env.platform：上游 runtime.js 会按 .env 运行时赋值（'lite' = 概念版），esbuild 常量替换会警告
    define: { 'process.env.NODE_ENV': '"production"' },
});

const size = readFileSync(outFile).length;
console.log(`  esbuild → ${outFile}  ${(size / 1024 / 1024).toFixed(2)} MB`);
