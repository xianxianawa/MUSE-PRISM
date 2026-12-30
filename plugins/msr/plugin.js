'use strict';
// MUSE 塞壬唱片（Monster Siren / MSR，鹰角网络官方唱片站）插件。
//
// 这是目前唯一一个**官方公开接口**的音源：monster-siren.hypergryph.com/api/* 无需 key、
// 无签名、无设备指纹、无登录；音频是 hycdn.cn 上的 .wav 无损直链（不校验 Referer / UA，支持 Range）。
// 所以这个插件零第三方依赖，只用 worker 白名单里的 node:https，不走 esbuild 打包。
//
// 协议见 plugins/README.md。歌曲 id = cid（如 "048752"），专辑 id = albumCid。
//
// 接口（2026-12-29 核实）：
//   GET /api/songs                全量歌曲 946 首（74 KB），没有分页；歌曲搜索靠本地过滤
//   GET /api/song/{cid}           {sourceUrl, lyricUrl?, mvUrl?, artists[]}
//   GET /api/albums               全量专辑 307 张 [{cid,name,belong,coverUrl,artistes[]}]
//   GET /api/album/{cid}/detail   {name,intro,coverUrl,coverDeUrl,songs[{cid,name,artistes}]}
//   GET /api/search?keyword=      {albums:{list[],end},news:{list[],end}} —— 只搜专辑名

const https = require('node:https');
const fs = require('node:fs');
const path = require('node:path');

const PROVIDER = 'msr';
const API = 'monster-siren.hypergryph.com';
const MEDIA_HOSTS = ['.hycdn.cn', '.hypergryph.com'];

function ref(kind, id) {
    return { providerId: PROVIDER, kind, id: String(id) };
}

function fail(code, message, extra) {
    const e = new Error(message || code);
    e.code = code;
    Object.assign(e, extra || {});
    throw e;
}

let _log = () => {};
function logWarn(...args) { try { _log('[msr] ' + args.join(' ')); } catch { /* ignore */ } }

// ---- HTTP ----

const UA = 'Mozilla/5.0 (Linux; Android 14) MUSE-PRISM/0.1';

function request(url, { headers = {}, timeout = 15000, asBuffer = false } = {}) {
    return new Promise((resolve, reject) => {
        const req = https.get(url, { headers: { 'User-Agent': UA, Accept: 'application/json, */*', ...headers }, timeout }, (res) => {
            const chunks = [];
            res.on('data', (c) => chunks.push(c));
            res.on('end', () => {
                const body = Buffer.concat(chunks);
                if (res.statusCode < 200 || res.statusCode >= 300) {
                    const e = new Error(`HTTP ${res.statusCode}`);
                    e.code = 'UPSTREAM';
                    e.status = res.statusCode;
                    reject(e);
                    return;
                }
                resolve(asBuffer ? body : body.toString('utf8'));
            });
        });
        req.on('timeout', () => req.destroy(new Error('timeout')));
        req.on('error', (e) => { e.code = 'NETWORK'; reject(e); });
    });
}

async function getJSON(pathname) {
    const text = await request(`https://${API}${pathname}`, { headers: { Referer: `https://${API}/` } });
    let body;
    try { body = JSON.parse(text); } catch { fail('UPSTREAM', '响应不是 JSON'); }
    if (body.code !== 0) fail('UPSTREAM', `接口错误（code=${body.code} ${body.msg || ''}）`.trim());
    return body.data;
}

async function getText(url) {
    return request(url, { asBuffer: false });
}

// ---- 缓存：全量目录（歌曲 / 专辑）在进程内缓存 10 分钟，磁盘缓存 24 小时 ----

let stateDir = null;
let songsCache = null; // [{cid,name,albumCid,artists[]}]
let albumsCache = null; // [{cid,name,belong,coverUrl,artistes[]}]
let inflight = null;
const MEM_TTL = 10 * 60 * 1000;
const DISK_TTL = 24 * 60 * 60 * 1000;

function cachePath(name) { return path.join(stateDir, name); }

function readDisk(name) {
    try {
        const meta = JSON.parse(fs.readFileSync(cachePath(name + '.meta'), 'utf8'));
        if (Date.now() - meta.t > DISK_TTL) return null;
        return JSON.parse(fs.readFileSync(cachePath(name), 'utf8'));
    } catch { return null; }
}

function writeDisk(name, data) {
    try {
        fs.mkdirSync(stateDir, { recursive: true });
        fs.writeFileSync(cachePath(name), JSON.stringify(data), 'utf8');
        fs.writeFileSync(cachePath(name + '.meta'), JSON.stringify({ t: Date.now() }), 'utf8');
    } catch (e) { logWarn('缓存写入失败', e.message); }
}

/** 全量歌曲 + 专辑目录。并发请求共享同一个 in-flight。 */
async function loadCatalog(host) {
    if (!stateDir) stateDir = path.join(host.pluginDir, 'state');
    const now = Date.now();
    if (songsCache && albumsCache && now - songsCache.t < MEM_TTL) return { songs: songsCache.list, albums: albumsCache.list };
    if (inflight) return inflight;
    inflight = (async () => {
        try {
            const [songs, albums] = await Promise.all([getJSON('/api/songs'), getJSON('/api/albums')]);
            const songList = (songs.list || []).filter((s) => s && s.cid);
            const albumList = (Array.isArray(albums) ? albums : albums.list || []).filter((a) => a && a.cid);
            songsCache = { t: now, list: songList };
            albumsCache = { t: now, list: albumList };
            writeDisk('songs.json', songList);
            writeDisk('albums.json', albumList);
            return { songs: songList, albums: albumList };
        } catch (e) {
            // 上游不可用时退回磁盘缓存（可能是过期的）
            const s = readDisk('songs.json'), a = readDisk('albums.json');
            if (s && a) {
                logWarn('目录拉取失败，使用磁盘缓存', e.message);
                songsCache = { t: 0, list: s };
                albumsCache = { t: 0, list: a };
                return { songs: s, albums: a };
            }
            throw e;
        } finally {
            inflight = null;
        }
    })();
    return inflight;
}

// ---- 归一化 ----

function mapSong(s, album) {
    return {
        ref: ref('SONG', s.cid),
        title: s.name || '',
        artist: (s.artists || s.artistes || []).join(' / '),
        artists: (s.artists || s.artistes || []).map((n) => ({ id: '', name: n })),
        albumId: s.albumCid ? String(s.albumCid) : null,
        album: album ? album.name : null,
        coverUrl: album ? album.coverUrl : null,
        durationMs: null, // 列表接口没有时长，只有 /api/song 才有 sourceUrl
        releaseDate: null,
        isPreview: false,
        extensions: {
            msrLossless: '1', // 全站 wav
            ...(album && album.belong ? { msrBelong: album.belong } : {}),
        },
    };
}

function mapAlbum(a) {
    return {
        ref: ref('ALBUM', a.cid),
        title: a.name || '',
        artist: (a.artistes || a.artists || []).join(' / '),
        artists: (a.artistes || a.artists || []).map((n) => ({ id: '', name: n })),
        coverUrl: a.coverUrl || null,
        releaseDate: null,
        trackCount: a.songs ? a.songs.length : null,
        extensions: {
            // belong = 作品归属（arknights / exastris / endfield …），唱片墙按它筛选
            ...(a.belong ? { msrBelong: a.belong } : {}),
            // 只有 /api/album/{cid}/detail 有简介；列表接口没有
            ...(a.intro ? { msrIntro: String(a.intro) } : {}),
        },
    };
}

function page(items, total, more, page_ = 1) {
    return { items, rawCount: items.length, total: total ?? null, more: !!more, page: page_ };
}

// ---- 歌词 ----

const TIME_TAG = /\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]/g;

function toMs(m, s, ms) {
    const frac = (ms || '0').padEnd(3, '0');
    return Math.round(Number(m) * 60_000 + Number(s) * 1000 + Number(frac));
}

function parseLrc(lrc) {
    const out = [];
    if (!lrc) return out;
    for (const raw of String(lrc).split(/\r?\n/)) {
        TIME_TAG.lastIndex = 0;
        let m;
        const tags = [];
        while ((m = TIME_TAG.exec(raw))) tags.push(toMs(m[1], m[2], m[3]));
        if (!tags.length) continue;
        const text = raw.replace(TIME_TAG, '').trim();
        for (const t of tags) out.push({ startMs: t, text });
    }
    return out.sort((a, b) => a.startMs - b.startMs);
}

// ---- 本地搜索 ----

function normalize(s) {
    return String(s || '').toLowerCase().replace(/\s+/g, ' ').trim();
}

/** 关键词按空白拆成多个 token，每个 token 都要命中（歌名或歌手）才算匹配 */
function searchSongs(list, keyword) {
    const tokens = normalize(keyword).split(' ').filter(Boolean);
    if (!tokens.length) return [];
    const scored = [];
    for (const s of list) {
        const name = normalize(s.name);
        const artists = normalize((s.artists || []).join(' '));
        let score = 0;
        let all = true;
        for (const t of tokens) {
            if (name.startsWith(t)) score += 3;
            else if (name.includes(t)) score += 2;
            else if (artists.includes(t)) score += 1;
            else { all = false; break; }
        }
        if (all) scored.push([score, s]);
    }
    scored.sort((a, b) => b[0] - a[0]);
    return scored.map((x) => x[1]);
}

function searchAlbumsLocal(list, keyword) {
    const q = normalize(keyword);
    return list.filter((a) => normalize(a.name).includes(q) || normalize((a.artistes || []).join(' ')).includes(q));
}

// ---- 入口 ----

module.exports = function create(host) {
    _log = host.log || (() => {});

    return {
        async dispatchNative(op, args, ctx) {
            const a = args || {};
            switch (op) {
                case 'ping':
                    return { pong: true, plugin: 'msr', version: host.manifest.version, api: 'msr-public' };

                case 'search': {
                    const { songs, albums } = await loadCatalog(host);
                    const albumById = new Map(albums.map((x) => [String(x.cid), x]));
                    const hits = searchSongs(songs, a.keyword || '');
                    const pageNum = a.page || 1;
                    const limit = a.pageSize || 30;
                    const start = (pageNum - 1) * limit;
                    const items = hits.slice(start, start + limit).map((s) => mapSong(s, albumById.get(String(s.albumCid))));
                    return page(items, hits.length, start + limit < hits.length, pageNum);
                }
                case 'searchAlbums': {
                    const { albums } = await loadCatalog(host);
                    const hits = searchAlbumsLocal(albums, a.keyword || '');
                    const pageNum = a.page || 1;
                    const limit = a.pageSize || 30;
                    const start = (pageNum - 1) * limit;
                    return page(hits.slice(start, start + limit).map(mapAlbum), hits.length, start + limit < hits.length, pageNum);
                }
                case 'searchArtists': {
                    // 塞壬没有歌手实体接口；把歌曲列表里的 artists 去重做虚拟歌手
                    const { songs } = await loadCatalog(host);
                    const q = normalize(a.keyword || '');
                    const seen = new Map();
                    for (const s of songs) for (const n of s.artists || []) if (!q || normalize(n).includes(q)) seen.set(n, (seen.get(n) || 0) + 1);
                    const hits = [...seen.entries()].sort((x, y) => y[1] - x[1]);
                    const pageNum = a.page || 1;
                    const limit = a.pageSize || 30;
                    const start = (pageNum - 1) * limit;
                    const items = hits.slice(start, start + limit).map(([name, count]) => ({ ref: ref('ARTIST', name), title: name, coverUrl: null, extensions: { msrSongCount: String(count) } }));
                    return page(items, hits.length, start + limit < hits.length, pageNum);
                }
                case 'searchPlaylists':
                    // 塞壬没有歌单概念；专辑就是唯一的集合
                    return page([], 0, false, a.page || 1);
                case 'searchSuggest': {
                    const { songs } = await loadCatalog(host);
                    const seen = new Set();
                    const out = [];
                    for (const s of searchSongs(songs, a.keyword || '')) {
                        if (!seen.has(s.name)) { seen.add(s.name); out.push(s.name); }
                        if (out.length >= 8) break;
                    }
                    return out;
                }

                case 'getAlbum': {
                    const { albums } = await loadCatalog(host);
                    const meta = albums.find((x) => String(x.cid) === String(a.id));
                    const d = await getJSON(`/api/album/${encodeURIComponent(a.id)}/detail`);
                    if (!d) return meta ? mapAlbum(meta) : null;
                    // 详情接口没有 artistes / belong，用目录里的补
                    return mapAlbum({ ...meta, ...d, artistes: (meta && meta.artistes) || d.artistes || [] });
                }
                case 'albumSongs': {
                    const d = await getJSON(`/api/album/${encodeURIComponent(a.id)}/detail`);
                    const songs = (d && d.songs || []).map((s) => mapSong({ ...s, albumCid: a.id }, d));
                    const start = ((a.page || 1) - 1) * (a.pageSize || 100);
                    return page(songs.slice(start, start + (a.pageSize || 100)), songs.length, false, a.page, a.pageSize);
                }
                case 'getArtist':
                    // 虚拟歌手：没有独立详情页
                    return a.id ? { ref: ref('ARTIST', a.id), title: String(a.id), coverUrl: null, extensions: {} } : null;
                case 'artistSongs': {
                    const { songs, albums } = await loadCatalog(host);
                    const albumById = new Map(albums.map((x) => [String(x.cid), x]));
                    const name = normalize(a.id);
                    const hits = songs.filter((s) => (s.artists || []).some((n) => normalize(n) === name));
                    const start = ((a.page || 1) - 1) * (a.pageSize || 50);
                    const limit = a.pageSize || 50;
                    return page(hits.slice(start, start + limit).map((s) => mapSong(s, albumById.get(String(s.albumCid)))), hits.length, start + limit < hits.length, a.page, limit);
                }
                case 'artistAlbums': {
                    const { albums } = await loadCatalog(host);
                    const name = normalize(a.id);
                    const hits = albums.filter((x) => (x.artistes || []).some((n) => normalize(n) === name));
                    const start = ((a.page || 1) - 1) * (a.pageSize || 30);
                    return page(hits.slice(start, start + (a.pageSize || 30)).map(mapAlbum), hits.length, false, a.page, a.pageSize);
                }

                case 'resolvePlayback': {
                    // 每次都重新拿 sourceUrl：直链带时效签名，缓存会过期
                    const d = await getJSON(`/api/song/${encodeURIComponent(a.id)}`);
                    if (!d || !d.sourceUrl) return null;
                    return {
                        url: d.sourceUrl,
                        format: 'wav',
                        tier: 'LOSSLESS',
                        qualityId: 'wav',
                        expiresAtMs: Date.now() + 30 * 60 * 1000,
                        isAlternative: false,
                    };
                }

                case 'getLyrics': {
                    const d = await getJSON(`/api/song/${encodeURIComponent(a.id)}`);
                    if (!d || !d.lyricUrl) return { source: PROVIDER, timing: 'NONE', lines: [] };
                    const lrc = await getText(d.lyricUrl);
                    const lines = parseLrc(lrc);
                    if (!lines.length) return { source: PROVIDER, timing: 'NONE', lines: [], plainText: lrc };
                    return { source: PROVIDER, timing: 'LINE', lines };
                }

                case 'songDetail': {
                    const { albums } = await loadCatalog(host);
                    const albumById = new Map(albums.map((x) => [String(x.cid), x]));
                    const d = await getJSON(`/api/song/${encodeURIComponent(a.id)}`);
                    if (!d) return null;
                    return mapSong(d, albumById.get(String(d.albumCid)));
                }

                case 'discover':
                    return [
                        { id: 'latest', name: '最新专辑' },
                        { id: 'all', name: '全部专辑' },
                    ];
                case 'discoverPage': {
                    const { albums } = await loadCatalog(host);
                    // /api/albums 返回顺序即发布顺序（新 → 旧）
                    const pageNum = a.page || 1;
                    const limit = a.pageSize || 20;
                    const start = (pageNum - 1) * limit;
                    // latest 只有第一页（前 limit 张）；all 翻完整个目录
                    const list = a.id === 'latest' ? albums.slice(0, limit) : albums.slice(start, start + limit);
                    const more = a.id === 'latest' ? false : start + limit < albums.length;
                    return page(list.map(mapAlbum), albums.length, more, pageNum);
                }

                case 'currentAccount':
                    return null; // 无账号体系
                case 'logout':
                    return { ok: true };

                default:
                    fail('UNSUPPORTED', `塞壬唱片插件不支持: ${op}`);
            }
        },
    };
};
