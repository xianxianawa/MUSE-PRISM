// 生成插件市场索引（对齐 Rhine MARKETPLACE.md §1 / §6 的 index.json）
// 用法：node scripts/build-market.mjs
//   扫 build-plugins/*.museplugin，每个 id 取最高版本，展示字段读源目录 plugins/<id>/plugin.json，
//   写 market/index.json 并把包复制到 market/packages/。
//   market/ 目录可直接 file:// 联调，也可整目录推到 GitHub 当市场仓库。
import { createHash } from 'node:crypto';
import { readFileSync, writeFileSync, mkdirSync, readdirSync, copyFileSync, existsSync, rmSync } from 'node:fs';
import { join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const srcDir = join(root, 'build-plugins');
const outDir = join(root, 'market');
const pkgDir = join(outDir, 'packages');

const sha256 = (buf) => createHash('sha256').update(buf).digest('hex');

/** 不上架的插件 id（开发期自测用） */
const EXCLUDED = new Set(['echo']);

const verCmp = (a, b) => {
    const pa = a.split('.').map((x) => parseInt(x, 10) || 0);
    const pb = b.split('.').map((x) => parseInt(x, 10) || 0);
    for (let i = 0; i < Math.max(pa.length, pb.length); i++) {
        const d = (pa[i] || 0) - (pb[i] || 0);
        if (d) return d;
    }
    return 0;
};

// 1. 按 id 分组取最高版本
const latest = new Map();
for (const f of readdirSync(srcDir).filter((f) => f.endsWith('.museplugin'))) {
    const m = /^(.+)-(\d+\.\d+\.\d+)\.museplugin$/.exec(f);
    if (!m) continue;
    const [, id, ver] = m;
    if (EXCLUDED.has(id)) continue;
    const cur = latest.get(id);
    if (!cur || verCmp(ver, cur.ver) > 0) latest.set(id, { ver, file: f });
}

// 2. 读源目录 plugin.json，拼条目
if (existsSync(outDir)) rmSync(outDir, { recursive: true });
mkdirSync(pkgDir, { recursive: true });
const plugins = [];
for (const [id, { ver, file }] of [...latest.entries()].sort()) {
    const buf = readFileSync(join(srcDir, file));
    const pj = JSON.parse(readFileSync(join(root, 'plugins', id, 'plugin.json'), 'utf8'));
    const target = `packages/${file}`;
    copyFileSync(join(srcDir, file), join(outDir, target));
    const d = pj.display || {};
    plugins.push({
        id,
        name: d.name || id,
        description: d.detail || '',
        version: pj.version || ver,
        publisher: pj.publisher || null,
        license: pj.license || null,
        path: `plugins/${id}`,
        entry: { file: pj.entry?.file || 'plugin.cjs' },
        // 只走 package 附件安装；files 留空（Rhine 约定：有 package 时优先整体下载）
        files: [],
        package: { url: target, size: buf.length, sha256: sha256(buf) },
    });
    console.log(`  ${id.padEnd(10)} ${pj.version || ver}  ${file}  ${buf.length} B`);
}

const index = { schemaVersion: 1, plugins };
writeFileSync(join(outDir, 'index.json'), JSON.stringify(index, null, 4) + '\n');
console.log(`\nmarket/index.json  ${plugins.length} 个插件 → ${outDir}`);
