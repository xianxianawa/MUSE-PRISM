#!/usr/bin/env node
'use strict';
// 把 plugins/<id>/ 打成 .museplugin（ADR-014）。
//
// 用法：node scripts/build-plugin.mjs plugins/echo [--out build-plugins]
//
// 产物：ZIP（STORE），根目录平铺 manifest.json + plugin.cjs + 其他声明文件。
// manifest 由 plugin.json + 文件 SHA-256 自动生成。
//
// 无外部依赖：esbuild 可选（有 package.json 时打包），ZIP 用内置 zlib + 手写中央目录。

import { createHash } from 'node:crypto';
import { deflateRawSync } from 'node:zlib';
import { readFileSync, writeFileSync, readdirSync, statSync, mkdirSync, existsSync } from 'node:fs';
import { join, relative, resolve, basename } from 'node:path';
import { execFileSync } from 'node:child_process';

const args = process.argv.slice(2);
const pluginDirArg = args[0];
const outIdx = args.indexOf('--out');
const outDir = resolve(outIdx >= 0 ? args[outIdx + 1] : 'build-plugins');
if (!pluginDirArg) {
    console.error('用法：node scripts/build-plugin.mjs <插件目录> [--out 目录]');
    process.exit(2);
}
const pluginDir = resolve(pluginDirArg);
const specPath = join(pluginDir, 'plugin.json');
if (!existsSync(specPath)) {
    console.error('缺少 ' + specPath);
    process.exit(2);
}
const spec = JSON.parse(readFileSync(specPath, 'utf8'));

// 1. 可选 esbuild 打包：entry 字段指向源文件，产物 plugin.cjs
const workDir = join(pluginDir, '.build');
mkdirSync(workDir, { recursive: true });
let entrySource = join(pluginDir, spec.entry.file);
if (spec.buildScript) {
    // 插件自带构建脚本（如 netease 的 esbuild 流程），由它产出 .build/plugin.cjs
    console.log('运行插件构建脚本 ' + spec.buildScript);
    execFileSync(process.execPath, [join(pluginDir, spec.buildScript)], { stdio: 'inherit', cwd: pluginDir });
    const built = join(pluginDir, '.build', 'plugin.cjs');
    if (!existsSync(built)) throw new Error('构建脚本未产出 .build/plugin.cjs');
} else if (spec.bundle === false) {
    // 直接复制源文件
    writeFileSync(join(workDir, 'plugin.cjs'), readFileSync(entrySource));
} else {
    try {
        const esbuild = await import('esbuild');
        await esbuild.build({
            entryPoints: [entrySource],
            outfile: join(workDir, 'plugin.cjs'),
            bundle: true,
            platform: 'node',
            format: 'cjs',
            target: 'node18',
            // 保留依赖的 /** @license */ 注释：MIT / BSD 要求副本里带版权声明
            legalComments: 'inline',
            logLevel: 'warning',
            external: spec.external || [],
        });
    } catch (e) {
        if (e.code === 'ERR_MODULE_NOT_FOUND') {
            console.warn('esbuild 不可用，直接复制源文件（仅适用于无依赖的插件）');
            writeFileSync(join(workDir, 'plugin.cjs'), readFileSync(entrySource));
        } else throw e;
    }
}

// 2. 收集要打包的文件：plugin.cjs + spec.files[] + 许可证
const files = new Map(); // relPath → Buffer
files.set('plugin.cjs', readFileSync(join(workDir, 'plugin.cjs')));
for (const f of spec.files || []) {
    const p = join(pluginDir, f);
    if (!existsSync(p)) throw new Error('声明文件不存在：' + f);
    files.set(f.replace(/\\/g, '/'), readFileSync(p));
}
for (const auto of ['LICENSE', 'THIRD-PARTY-NOTICES.md', 'sbom.cdx.json']) {
    const p = join(pluginDir, auto);
    if (existsSync(p) && !files.has(auto)) files.set(auto, readFileSync(p));
}

// 3. 生成 manifest
const sha = (buf) => createHash('sha256').update(buf).digest('hex');
const entryBuf = files.get('plugin.cjs');
const manifest = {
    schemaVersion: 1,
    apiVersion: spec.apiVersion || '1.0',
    id: spec.id,
    version: spec.version,
    requiresHost: spec.requiresHost || '>=1.0',
    kind: spec.kind || 'third-party',
    publisher: spec.publisher || null,
    license: spec.license || null,
    entry: { file: 'plugin.cjs', sha256: sha(entryBuf), size: entryBuf.length },
    files: [...files.entries()]
        .filter(([k]) => k !== 'plugin.cjs')
        .map(([path, buf]) => ({ path, sha256: sha(buf), size: buf.length })),
    display: spec.display || null,
    capabilities: spec.capabilities || null,
    login: spec.login || null,
    credentials: spec.credentials || null,
    quality: spec.quality || null,
    lyrics: spec.lyrics || null,
    media: spec.media || null,
};
const manifestBuf = Buffer.from(JSON.stringify(manifest, null, 4) + '\n', 'utf8');
files.set('manifest.json', manifestBuf);

// 4. 写 ZIP（DEFLATE，UTF-8 文件名）
const chunks = [];
const central = [];
let offset = 0;
const crcTable = makeCrcTable();
for (const [name, data] of files) {
    const nameBuf = Buffer.from(name, 'utf8');
    const crc = crc32(data, crcTable);
    const compressed = deflateRawSync(data, { level: 9 });
    const useDeflate = compressed.length < data.length;
    const stored = useDeflate ? compressed : data;
    const method = useDeflate ? 8 : 0;
    // local file header
    const lfh = Buffer.alloc(30);
    lfh.writeUInt32LE(0x04034b50, 0);
    lfh.writeUInt16LE(20, 4); // version needed
    lfh.writeUInt16LE(0x0800, 6); // UTF-8 flag
    lfh.writeUInt16LE(method, 8);
    lfh.writeUInt16LE(0, 10); lfh.writeUInt16LE(0x5121, 12); // time/date (固定，可重现)
    lfh.writeUInt32LE(crc, 14);
    lfh.writeUInt32LE(stored.length, 18);
    lfh.writeUInt32LE(data.length, 22);
    lfh.writeUInt16LE(nameBuf.length, 26);
    lfh.writeUInt16LE(0, 28);
    chunks.push(lfh, nameBuf, stored);
    central.push({ nameBuf, crc, method, stored: stored.length, size: data.length, offset });
    offset += lfh.length + nameBuf.length + stored.length;
}
const cdStart = offset;
for (const c of central) {
    const cdh = Buffer.alloc(46);
    cdh.writeUInt32LE(0x02014b50, 0);
    cdh.writeUInt16LE(20, 4); cdh.writeUInt16LE(20, 6);
    cdh.writeUInt16LE(0x0800, 8);
    cdh.writeUInt16LE(c.method, 10);
    cdh.writeUInt16LE(0, 12); cdh.writeUInt16LE(0x5121, 14);
    cdh.writeUInt32LE(c.crc, 16);
    cdh.writeUInt32LE(c.stored, 20);
    cdh.writeUInt32LE(c.size, 24);
    cdh.writeUInt16LE(c.nameBuf.length, 28);
    cdh.writeUInt16LE(0, 30); cdh.writeUInt16LE(0, 32);
    cdh.writeUInt16LE(0, 34); cdh.writeUInt16LE(0, 36);
    cdh.writeUInt32LE(0, 38);
    cdh.writeUInt32LE(c.offset, 42);
    chunks.push(cdh, c.nameBuf);
    offset += cdh.length + c.nameBuf.length;
}
const eocd = Buffer.alloc(22);
eocd.writeUInt32LE(0x06054b50, 0);
eocd.writeUInt16LE(0, 4); eocd.writeUInt16LE(0, 6);
eocd.writeUInt16LE(central.length, 8); eocd.writeUInt16LE(central.length, 10);
eocd.writeUInt32LE(offset - cdStart, 12);
eocd.writeUInt32LE(cdStart, 16);
eocd.writeUInt16LE(0, 20);
chunks.push(eocd);

mkdirSync(outDir, { recursive: true });
const outName = `${manifest.id}-${manifest.version.replace('+', '_')}.museplugin`;
const outPath = join(outDir, outName);
const outBuf = Buffer.concat(chunks);
writeFileSync(outPath, outBuf);

console.log(`插件 ${manifest.id} v${manifest.version}`);
console.log(`  entry  plugin.cjs  ${(entryBuf.length / 1024).toFixed(1)} KB  sha256=${manifest.entry.sha256.slice(0, 16)}…`);
for (const f of manifest.files) console.log(`  file   ${f.path}  ${f.size} B`);
console.log(`  产物   ${outPath}  ${(outBuf.length / 1024).toFixed(1)} KB`);
console.log(`  SHA256 ${sha(outBuf)}`);

// ---- helpers ----
function makeCrcTable() {
    const t = new Uint32Array(256);
    for (let n = 0; n < 256; n++) {
        let c = n;
        for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
        t[n] = c >>> 0;
    }
    return t;
}
function crc32(buf, table) {
    let c = 0xffffffff;
    for (let i = 0; i < buf.length; i++) c = table[(c ^ buf[i]) & 0xff] ^ (c >>> 8);
    return (c ^ 0xffffffff) >>> 0;
}
