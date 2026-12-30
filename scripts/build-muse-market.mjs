#!/usr/bin/env node
'use strict';
// 生成 MUSE 自建插件市场（公开仓库里的 market/ 目录，App 默认市场指向这里）。
//
// 组成：
//   1. MUSE 官方插件：build-plugins/ 下的 msr（塞壬唱片；旧版 netease / kugou / qqmusic 不再上架，
//      网易云 / 酷狗 / QQ 音乐统一使用 Rhine 市场的较新版本）
//   2. Rhine 插件市场（Rhine-Music-Database/Rhine-Plugin-Market，全部 MIT）的 6 个插件：
//      netease / qq / kugou / bodian / bilibili / rymusic —— 下载 manifest 与文件、按 manifest
//      的 sha256/size 逐个校验后重新打包成 .museplugin，镜像进自己的市场。
//   同一 id 取版本更高的一方（Rhine 的 netease 2.1.9 / kugou 2.1.1 覆盖 MUSE 的 2.0.0 / 1.1.1；
//   MUSE 独有只保留塞壬唱片 msr。QQ 音乐统一用 Rhine 的 qq 2.1.0，MUSE 旧版 qqmusic 不再上架/内置）。
//   3. MUSE 本地覆写包（market-overrides/*.museplugin）：对上游插件的本地修复版（如 bilibili 1.9.2：
//      补 2026 风控参数、412 回退旧接口、Cookie 去重、放行 PCDN 域名），版本高于等于上游时覆盖之。
//   注：插件不随 APK 自动安装——App 默认只有本地音乐，所有在线音源都由用户在本市场按需安装。
//
// 产物：
//   market/index.json
//   market/index-v6.json（App 当前默认读取的版本化索引；旧 index-v2..v5 与旧包保留给旧客户端）
//   market/packages/<id>-<version>-<sha8>.museplugin（文件名带内容哈希，CDN 旧缓存不会命中新包）
//   market/plugins/<id>/manifest.json   （市场兼容性预筛用）
//
// 用法：node scripts/build-muse-market.mjs [--rhine-base <url>] [--skip-rhine]
//   国内网络可配合代理：NODE_USE_ENV_PROXY=1 HTTPS_PROXY=http://127.0.0.1:7890 node scripts/build-muse-market.mjs
import { createHash } from 'node:crypto';
import { deflateRawSync, inflateRawSync } from 'node:zlib';
import {
    readFileSync, writeFileSync, mkdirSync, readdirSync, copyFileSync, existsSync, rmSync, statSync, unlinkSync,
} from 'node:fs';
import { join, dirname, relative } from 'node:path';
import { fileURLToPath } from 'node:url';

const root = join(dirname(fileURLToPath(import.meta.url)), '..');
const srcDir = join(root, 'build-plugins');
const outDir = join(root, 'market');
const pkgDir = join(outDir, 'packages');
const metaDir = join(outDir, 'plugins');

const argv = process.argv.slice(2);
const argOf = (name, def) => {
    const i = argv.indexOf(name);
    return i >= 0 && argv[i + 1] ? argv[i + 1] : def;
};
const skipRhine = argv.includes('--skip-rhine');
const RHINE_BASES = [
    argOf('--rhine-base', 'https://raw.githubusercontent.com/Rhine-Music-Database/Rhine-Plugin-Market/main'),
    'https://gcore.jsdelivr.net/gh/Rhine-Music-Database/Rhine-Plugin-Market@main',
].filter(Boolean);

const sha256 = (buf) => createHash('sha256').update(buf).digest('hex');
/**
 * 包文件名带内容哈希：jsDelivr 对同名文件（如 qq-2.1.1.museplugin）会长期缓存旧字节，
 * 而索引已指向新 size/sha256 → 下载校验必失败（gcore 曾缓存 715307 B 旧包，新包 715349 B）。
 * 文件名随内容变化后，每次修复都是全新 URL，CDN 无法再拿旧包糊弄新索引；旧文件名保留给旧索引。
 */
const pkgFileName = (id, version, buf) => `${id}-${version}-${sha256(buf).slice(0, 8)}.museplugin`;
const verCmp = (a, b) => {
    const pa = String(a).split('-')[0].split('.').map((x) => parseInt(x, 10) || 0);
    const pb = String(b).split('-')[0].split('.').map((x) => parseInt(x, 10) || 0);
    for (let i = 0; i < Math.max(pa.length, pb.length); i++) {
        const d = (pa[i] || 0) - (pb[i] || 0);
        if (d) return d;
    }
    return 0;
};

async function fetchBuf(url, tries = 3) {
    let lastErr;
    for (let i = 0; i < tries; i++) {
        try {
            const r = await fetch(url, { signal: AbortSignal.timeout(60000) });
            if (!r.ok) throw new Error(`HTTP ${r.status} ${url}`);
            return Buffer.from(await r.arrayBuffer());
        } catch (e) {
            lastErr = e;
            if (i + 1 < tries) await new Promise((r) => setTimeout(r, 800 * (i + 1)));
        }
    }
    throw lastErr;
}

/** 先试主源，失败回退镜像 */
async function fetchAny(pathOnMarket) {
    let lastErr;
    for (const base of RHINE_BASES) {
        try {
            const url = `${base.replace(/\/$/, '')}/${pathOnMarket.replace(/^\//, '')}`;
            return { buf: await fetchBuf(url), base };
        } catch (e) {
            lastErr = e;
        }
    }
    throw lastErr;
}

// ---- 极简 ZIP 写入（DEFLATE，UTF-8 文件名，时间戳固定可重现） ----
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
function writeZip(files) {
    const table = makeCrcTable();
    const chunks = [];
    const central = [];
    let offset = 0;
    for (const [name, data] of files) {
        const nameBuf = Buffer.from(name, 'utf8');
        const crc = crc32(data, table);
        const compressed = deflateRawSync(data, { level: 9 });
        const useDeflate = compressed.length < data.length;
        const stored = useDeflate ? compressed : data;
        const method = useDeflate ? 8 : 0;
        const lfh = Buffer.alloc(30);
        lfh.writeUInt32LE(0x04034b50, 0);
        lfh.writeUInt16LE(20, 4);
        lfh.writeUInt16LE(0x0800, 6);
        lfh.writeUInt16LE(method, 8);
        lfh.writeUInt16LE(0, 10); lfh.writeUInt16LE(0x5121, 12);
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
    return Buffer.concat(chunks);
}
function readZipEntry(buf, entryName) {
    // 只用于读 MUSE 包里的小 manifest.json：找 local header 后解 deflate / 直接 slice
    let i = 0;
    while (i + 30 <= buf.length) {
        if (buf.readUInt32LE(i) !== 0x04034b50) { i += 1; continue; }
        const method = buf.readUInt16LE(i + 8);
        const csize = buf.readUInt32LE(i + 18);
        const nameLen = buf.readUInt16LE(i + 26);
        const extraLen = buf.readUInt16LE(i + 28);
        const name = buf.subarray(i + 30, i + 30 + nameLen).toString('utf8');
        const dataStart = i + 30 + nameLen + extraLen;
        const data = buf.subarray(dataStart, dataStart + csize);
        if (name === entryName) {
            if (method === 0) return data;
            if (method === 8) return inflateRawSync(data);
            throw new Error('不支持的压缩方式 ' + method);
        }
        i = dataStart + csize;
    }
    throw new Error('ZIP 中找不到 ' + entryName);
}
// =====================================================================
// 1. 准备输出目录（保留旧版本索引与旧插件包，避免已安装的旧版 App 市场 404）
// =====================================================================
if (!existsSync(outDir)) mkdirSync(outDir, { recursive: true });
mkdirSync(pkgDir, { recursive: true });
mkdirSync(metaDir, { recursive: true });

// =====================================================================
// 2. 收集 MUSE 官方插件（build-plugins/，每个 id 取最高版本）
// =====================================================================
const EXCLUDED = new Set(['echo', 'qqmusic', 'netease', 'kugou']);
const museLatest = new Map();
for (const f of readdirSync(srcDir).filter((f) => f.endsWith('.museplugin'))) {
    const m = /^(.+)-(\d+\.\d+\.\d+)\.museplugin$/.exec(f);
    if (!m) continue;
    const [, id, ver] = m;
    if (EXCLUDED.has(id)) continue;
    const cur = museLatest.get(id);
    if (!cur || verCmp(ver, cur.ver) > 0) museLatest.set(id, { ver, file: f });
}

// =====================================================================
// 3. 拉取 Rhine 市场索引 + 逐个下载插件文件并校验
// =====================================================================
const rhineEntries = new Map(); // id → prepared entry
if (!skipRhine) {
    const { buf: idxBuf } = await fetchAny('index.json');
    const idx = JSON.parse(idxBuf.toString('utf8'));
    console.log(`Rhine 市场索引：${idx.plugins.length} 个插件`);
    for (const p of idx.plugins) {
        const dir = p.path || `plugins/${p.id}`;
        try {
            const { buf: manifestBuf } = await fetchAny(`${dir}/manifest.json`);
            const manifest = JSON.parse(manifestBuf.toString('utf8'));
            const entryFile = manifest.entry?.file || p.entry?.file || 'plugin.cjs';
            const fileSpecs = [
                { path: entryFile, sha256: manifest.entry?.sha256, size: manifest.entry?.size },
                ...(manifest.files || []).map((f) => ({ path: f.path, sha256: f.sha256, size: f.size })),
            ].filter((f) => f.path);

            const files = new Map();
            files.set('manifest.json', manifestBuf);
            let total = manifestBuf.length;
            const downloadOne = async (spec) => {
                const { buf } = await fetchAny(`${dir}/${spec.path}`);
                if (spec.size != null && buf.length !== spec.size) {
                    throw new Error(`${p.id} ${spec.path} 大小不符：期望 ${spec.size} 实际 ${buf.length}`);
                }
                if (spec.sha256 && sha256(buf) !== spec.sha256) {
                    throw new Error(`${p.id} ${spec.path} sha256 不符`);
                }
                return [spec.path, buf];
            };
            // 顺序下载（每个文件内部走主源+镜像重试），避免并发被限流
            for (const spec of fileSpecs) {
                const [path, buf] = await downloadOne(spec);
                files.set(path, buf);
                total += buf.length;
            }
            const zipBuf = writeZip(files);
            const outName = pkgFileName(p.id, manifest.version || p.version, zipBuf);
            writeFileSync(join(pkgDir, outName), zipBuf);
            mkdirSync(join(metaDir, p.id), { recursive: true });
            writeFileSync(join(metaDir, p.id, 'manifest.json'), manifestBuf);
            rhineEntries.set(p.id, {
                id: p.id,
                name: p.name || manifest.display?.name || p.id,
                description: p.description || manifest.display?.detail || '',
                version: manifest.version || p.version,
                publisher: p.publisher || manifest.publisher || null,
                license: p.license || manifest.license || null,
                path: `plugins/${p.id}`,
                entry: { file: entryFile },
                files: [],
                package: { url: `packages/${outName}`, size: zipBuf.length, sha256: sha256(zipBuf) },
                _source: 'rhine',
            });
            console.log(`  [Rhine] ${p.id.padEnd(9)} ${String(manifest.version || p.version).padEnd(7)} ${(zipBuf.length / 1024).toFixed(1).padStart(8)} KB  ${fileSpecs.length} 文件  sha256 校验通过`);
        } catch (e) {
            console.error(`  [Rhine] ${p.id} 失败：${e.message}`);
            process.exitCode = 1;
        }
    }
}

// =====================================================================
// 3b. MUSE 本地覆写包（上游插件修复版），版本 >= 上游时覆盖
// =====================================================================
const overrideDir = join(root, 'market-overrides');
if (existsSync(overrideDir)) {
    for (const f of readdirSync(overrideDir).filter((x) => x.endsWith('.museplugin')).sort()) {
        try {
            const buf = readFileSync(join(overrideDir, f));
            const manifestBuf = readZipEntry(buf, 'manifest.json');
            const manifest = JSON.parse(manifestBuf.toString('utf8'));
            const cur = rhineEntries.get(manifest.id);
            if (cur && verCmp(cur.version, manifest.version) > 0) {
                console.log(`  [MUSE 修复] ${manifest.id} ${manifest.version} 低于 Rhine ${cur.version}，跳过`);
                continue;
            }
            const outName = pkgFileName(manifest.id, manifest.version, buf);
            writeFileSync(join(pkgDir, outName), buf);
            mkdirSync(join(metaDir, manifest.id), { recursive: true });
            writeFileSync(join(metaDir, manifest.id, 'manifest.json'), manifestBuf);
            const display = manifest.display || {};
            rhineEntries.set(manifest.id, {
                id: manifest.id,
                name: display.name || manifest.id,
                description: display.detail || '',
                version: manifest.version,
                publisher: manifest.publisher || null,
                license: manifest.license || cur?.license || 'MIT',
                path: `plugins/${manifest.id}`,
                entry: { file: manifest.entry?.file || 'plugin.cjs' },
                files: [],
                package: { url: `packages/${outName}`, size: buf.length, sha256: sha256(buf) },
                _source: 'muse-fork',
            });
            console.log(`  [MUSE 修复] ${manifest.id.padEnd(9)} ${String(manifest.version).padEnd(7)} ${(buf.length / 1024).toFixed(1).padStart(8)} KB  ${f}`);
        } catch (e) {
            console.error(`  [MUSE 修复] ${f} 失败：${e.message}`);
            process.exitCode = 1;
        }
    }
}

// =====================================================================
// 4. 合并：同 id 取版本更高者；MUSE 与 Rhine 同名插件加区分后缀
// =====================================================================
const merged = new Map();
for (const [id, e] of rhineEntries) merged.set(id, e);

const rhineNames = new Set([...rhineEntries.values()].map((e) => e.name));
for (const [id, { ver, file }] of museLatest) {
    const pj = JSON.parse(readFileSync(join(root, 'plugins', id, 'plugin.json'), 'utf8'));
    const d = pj.display || {};
    const existing = merged.get(id);
    if (existing) {
        if (verCmp(existing.version, pj.version || ver) >= 0) {
            console.log(`  [MUSE]  ${id.padEnd(9)} ${pj.version || ver} 被 Rhine ${existing.version} 覆盖（同 id，取更高版本）`);
            continue;
        }
        console.log(`  [MUSE]  ${id.padEnd(9)} ${pj.version || ver} 覆盖 Rhine ${existing.version}`);
    }
    const buf = readFileSync(join(srcDir, file));
    const target = `packages/${pkgFileName(id, pj.version || ver, buf)}`;
    copyFileSync(join(srcDir, file), join(outDir, target));
    // 兼容性预筛要读 market/plugins/<id>/manifest.json
    mkdirSync(join(metaDir, id), { recursive: true });
    writeFileSync(join(metaDir, id, 'manifest.json'), readZipEntry(buf, 'manifest.json'));

    let name = d.name || id;
    let description = d.detail || '';
    if (rhineNames.has(name)) {
        name = `${name}（MUSE 版）`;
        description = `${description}${description ? ' · ' : ''}MUSE 内置轻量实现`;
    }
    merged.set(id, {
        id,
        name,
        description,
        version: pj.version || ver,
        publisher: pj.publisher || null,
        license: pj.license || null,
        path: `plugins/${id}`,
        entry: { file: pj.entry?.file || 'plugin.cjs' },
        files: [],
        package: { url: target, size: buf.length, sha256: sha256(buf) },
        _source: 'muse',
    });
    console.log(`  [MUSE]  ${id.padEnd(9)} ${String(pj.version || ver).padEnd(7)} ${(buf.length / 1024).toFixed(1).padStart(8)} KB`);
}

// 顺序：MUSE 独有（msr）→ Rhine（按原名顺序）
const order = ['msr', 'netease', 'qq', 'kugou', 'bodian', 'bilibili', 'rymusic'];
const plugins = [...merged.values()]
    .sort((a, b) => {
        const ia = order.indexOf(a.id); const ib = order.indexOf(b.id);
        return (ia < 0 ? 99 : ia) - (ib < 0 ? 99 : ib) || a.id.localeCompare(b.id);
    })
    .map(({ _source, ...entry }) => entry);

const index = { schemaVersion: 1, plugins };
const indexText = JSON.stringify(index, null, 4) + '\n';
writeFileSync(join(outDir, 'index.json'), indexText);
// 版本化索引：jsDelivr 对 @main 分支有缓存（旧内容可能保留数小时），App 默认读这个带版本号的文件名；
// 以后市场内容有变化时递增 INDEX_VERSION 并同步改 App 的 PluginMarket.DEFAULT_INDEX_URL。
const INDEX_VERSION = 6;
writeFileSync(join(outDir, `index-v${INDEX_VERSION}.json`), indexText);

// 清理「被覆盖的上游版本」留下的未引用哈希包（旧无后缀包保留给旧索引；旧 index 不引用哈希名）
const referencedPkgs = new Set(plugins.map((p) => p.package.url));
for (const f of readdirSync(pkgDir)) {
    if (/^[a-z0-9]+-\d+\.\d+\.\d+-[0-9a-f]{8}\.museplugin$/.test(f) && !referencedPkgs.has(`packages/${f}`)) {
        unlinkSync(join(pkgDir, f));
        console.log(`  [清理] 未被当前索引引用的哈希包 ${f}`);
    }
}

writeFileSync(join(outDir, 'README.md'),
    '# MUSE 自建插件市场\n\n' +
    '此目录由 `scripts/build-muse-market.mjs` 生成，App 默认市场指向本目录（jsDelivr 镜像为主、raw 为备）。\n\n' +
      '- `index-v6.json`：App 当前默认读取的版本化索引（避开 jsDelivr @main 旧缓存）；`index.json` 保留为通用入口，旧 `index-v2.json` ~ `index-v5.json` 与旧包保留给旧客户端\n' +
    '- `packages/*.museplugin`：可直接安装的插件包（ZIP，含 manifest 与文件 sha256 清单）；新包文件名带 8 位内容哈希（`<id>-<version>-<sha8>.museplugin`），避免 CDN 对同名文件缓存旧字节导致 size/sha256 校验失败；旧无后缀包名保留给旧索引\n' +
    '- `plugins/<id>/manifest.json`：兼容性预筛用\n\n' +
    '来源：\n' +
    '- MUSE 官方插件：`plugins/msr`（塞壬唱片）——我们自己加的，其余不再上架（旧 MUSE netease / kugou / qqmusic 均被 Rhine 较新版本替代）\n' +
      '- Rhine 插件市场（[Rhine-Music-Database/Rhine-Plugin-Market](https://github.com/Rhine-Music-Database/Rhine-Plugin-Market)，MIT）：\n' +
      '  rymusic 0.5.4；其余在线音源由下面的修复版覆盖\n' +
    '  逐个文件按 manifest 的 sha256/size 校验后原样重新打包；包内 LICENSE / THIRD-PARTY-NOTICES / sbom 等声明文件保留。\n' +
      '- PRISM 修复版（`market-overrides/`）：**msr 1.0.1 / netease 2.1.10 / qq 2.1.1 / kugou 2.1.2 / bodian 0.1.9 / bilibili 1.9.4**。\n' +
      '  bilibili 1.9.4 在 1.9.3（2026 风控参数 / 412 回退 / Cookie 去重 / 新 CDN 放行并优先 bilivideo / 最新音乐）之上支持**分 P 视频**：\n' +
      '  收藏夹与「我喜欢的音乐」把一个视频的 P1..Pn 展开成多首（`aid`、`aid_p2`…），播放时按所选 P 取对应 cid；其余修复见 `market-overrides/README.md`、`docs/plugin-audit/`。\n\n' +
    '插件不随 APK 内置：App 默认只有本地音乐，在线音源由用户在本市场按需安装（Android 可见 6 个，rymusic 仅桌面平台自动隐藏）。\n\n' +
    '重新生成：\n\n```bash\nnode scripts/build-muse-market.mjs\n# 国内网络：NODE_USE_ENV_PROXY=1 HTTPS_PROXY=http://127.0.0.1:7890 node scripts/build-muse-market.mjs\n```\n');

console.log(`\nmarket/index.json  ${plugins.length} 个插件 → ${outDir}`);
for (const p of plugins) console.log(`  ${p.id.padEnd(9)} ${p.name.padEnd(18)} ${p.version}  ${p.package.url}`);
