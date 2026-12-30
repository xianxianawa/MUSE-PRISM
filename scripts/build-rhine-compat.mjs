// 打包 Rhine v2 兼容层：scripts/rhine-compat.src.cjs（含 qrcode 依赖）→ app/src/main/assets/nodejs/rhine-compat.cjs
// 用法：node scripts/build-rhine-compat.mjs
// 依赖复用 plugins/kugou/node_modules 里的 esbuild 与 qrcode（pnpm 安装，不额外引依赖）。
import esbuild from '../plugins/kugou/node_modules/esbuild/lib/main.js';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { readFileSync } from 'node:fs';

const { build } = esbuild;
const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const outFile = join(root, 'app', 'src', 'main', 'assets', 'nodejs', 'rhine-compat.cjs');

await build({
    entryPoints: [join(root, 'scripts', 'rhine-compat.src.cjs')],
    outfile: outFile,
    bundle: true,
    platform: 'node',
    format: 'cjs',
    target: 'node18',
    nodePaths: [join(root, 'plugins', 'kugou', 'node_modules')],
    legalComments: 'inline',
    logLevel: 'warning',
    banner: {
        js: '// MUSE Rhine v2 插件兼容层（自动生成，勿手改；源：scripts/rhine-compat.src.cjs，打包脚本：scripts/build-rhine-compat.mjs）',
    },
    define: { 'process.env.NODE_ENV': '"production"' },
});

const size = readFileSync(outFile).length;
console.log(`  rhine-compat.cjs  ${(size / 1024).toFixed(0)} KB  → ${outFile}`);
