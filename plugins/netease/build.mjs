// 网易云插件构建脚本：被 scripts/build-plugin.mjs 调用（plugin.json 的 buildScript 字段）。
// 职责：esbuild 把 plugin.js + @neteasecloudmusicapienhanced/api 4.41.1 打成单文件 → .build/plugin.cjs
//
// 移动端不可用 / 不需要的依赖替换为空 stub：
// - jsdom：只被 register_checktoken_v2（eapi 设备注册）用。stub 后 request.js 走 fallback（weapi），
//   搜索/播放/歌词/登录不受影响。
// - pac-proxy-agent / tunnel：系统代理，Android 不需要。
// - music-metadata：只被 cloud.js（云盘）用，未注册该接口。
'use strict';

import { build } from 'esbuild';
import { fileURLToPath } from 'node:url';
import { dirname, join } from 'node:path';
import { writeFileSync, mkdirSync, readFileSync } from 'node:fs';

const here = dirname(fileURLToPath(import.meta.url));
const workDir = join(here, '.build');
mkdirSync(workDir, { recursive: true });

const stubs = {
    jsdom: 'export default class JSDOM { constructor() { throw new Error("jsdom not available on mobile"); } }; export class VirtualConsole {}',
    'pac-proxy-agent': 'import http from "http"; export class PacProxyAgent extends http.Agent {}',
    tunnel: 'export default { httpsOverHttp: () => null };',
    'music-metadata': 'export const parseFile = async () => { throw new Error("not available"); }; export const parseBuffer = parseFile;',
};
const alias = {};
for (const name of Object.keys(stubs)) {
    const f = join(workDir, name.replace(/[/@]/g, '_') + '.stub.js');
    writeFileSync(f, stubs[name]);
    alias[name] = f;
}

// nodejs-mobile 的 Node 不含 ICU（--without-intl），`new TextDecoder('utf-8', { fatal: true })` 会抛
// ERR_NO_ICU。fatal 只是严格模式（无效字节抛错而非替换为 U+FFFD），对解密后的 JSON.parse 没有影响。
const patchNoIcu = {
    name: 'patch-textdecoder-no-icu',
    setup(b) {
        b.onLoad({ filter: /[/\\]util[/\\]crypto\.js$/ }, async (args) => {
            const src = readFileSync(args.path, 'utf8');
            const patched = src.replace(
                /new TextDecoder\((['"])utf-8\1,\s*\{\s*fatal:\s*true\s*\}\)/g,
                "new TextDecoder('utf-8')",
            );
            if (patched === src) console.warn('  [patch] crypto.js: 未找到 TextDecoder fatal，跳过');
            return { contents: patched, loader: 'js', resolveDir: dirname(args.path) };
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
    plugins: [patchNoIcu],
    // Node 内置模块不打进去；worker 的 Module._load 白名单已覆盖
    external: [],
    banner: {
        js: '// MUSE netease plugin — bundles @neteasecloudmusicapienhanced/api 4.41.1 (MIT) and unblockmusic-utils (LGPL-3.0)',
    },
    define: { 'process.env.NODE_ENV': '"production"' },
});

const size = readFileSync(outFile).length;
console.log(`  esbuild → ${outFile}  ${(size / 1024 / 1024).toFixed(1)} MB`);
