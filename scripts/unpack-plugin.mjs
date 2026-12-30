#!/usr/bin/env node
'use strict';
// 把 .museplugin（ADR-014 ZIP）解到目录，方便 adb push + run-as 部署到模拟器复测。
//
// 用法：node scripts/unpack-plugin.mjs build-plugins/kugou-1.1.1.museplugin [--out <dir>]
//
// 无外部依赖：只读本地文件头（STORE / deflate），忽略中央目录。

import { readFileSync, writeFileSync, mkdirSync } from 'node:fs';
import { inflateRawSync } from 'node:zlib';
import { dirname, join, basename } from 'node:path';

const [, , pkg, ...rest] = process.argv;
if (!pkg) {
    console.error('用法：node scripts/unpack-plugin.mjs <xxx.museplugin> [--out <dir>]');
    process.exit(2);
}
const outIdx = rest.indexOf('--out');
const out = outIdx >= 0 ? rest[outIdx + 1] : join('.build-logs', 'unpack', basename(pkg).replace(/\.museplugin$/, ''));

const buf = readFileSync(pkg);
let off = 0;
let count = 0;
while (off + 4 <= buf.length) {
    const sig = buf.readUInt32LE(off);
    if (sig !== 0x04034b50) break; // 到中央目录或结束
    const method = buf.readUInt16LE(off + 8);
    const csize = buf.readUInt32LE(off + 18);
    const nameLen = buf.readUInt16LE(off + 26);
    const extraLen = buf.readUInt16LE(off + 28);
    const name = buf.slice(off + 30, off + 30 + nameLen).toString('utf8');
    const dataStart = off + 30 + nameLen + extraLen;
    const data = buf.slice(dataStart, dataStart + csize);
    const content = method === 8 ? inflateRawSync(data) : data;
    const target = join(out, name);
    mkdirSync(dirname(target), { recursive: true });
    writeFileSync(target, content);
    count++;
    off = dataStart + csize;
}
console.log(`解包 ${count} 个文件 → ${out}`);
