'use strict';
// Rhine v2 插件兼容层（由 scripts/build-rhine-compat.mjs 打包 → app/src/main/assets/nodejs/rhine-compat.cjs）
//
// 背景：Rhine 插件市场（Rhine-Music-Database/Rhine-Plugin-Market）的插件是 v2 契约：
//   module.exports = { create(host) } → { dispatchNative(operation, args: unknown[]) }
//   host = { manifest, cookies(), acceptCookies(json), env(), delay(ms, cb), diagnostics,
//            secretState(), authenticated(), resolveSystemProxy() }
// 而 MUSE 自己的插件是 v1 契约（function create(ctx) + 命名参数对象 + MUSE 模型）。
// 这一层负责：
//   1. 把 Rhine 插件包成 worker 认识的 `{ dispatchNative(op, argsObject, ctx) }`
//   2. 把 MUSE 的 op/命名参数翻译成 Rhine 的 operation/位置参数
//   3. 把 Rhine 的 Entity/Track/Page/PlaybackSource/LyricsDocument/Account 映射成 MUSE 模型
//   4. 分页：Rhine 用 offset + rawCount 推进，MUSE 按 page × pageSize 取；这里自适应地
//      顺序翻页并切成 MUSE 要求的页大小（集合详情靠 detail 返回的完整曲目本地切片）
//   5. 登录：Rhine 的 loginBegin 多数只给 qrText（没图），这里用 qrcode 生成 data URL
//   6. 错误：把 Rhine 的 {code: 401/429/...} 归一成 worker 认识的 AUTH_EXPIRED 等
//
// 不改动 MUSE v1 插件的行为：只有 factory 是 `{ create }` 时才走这一层。

const path = require('node:path');
const fs = require('node:fs');
const QRCode = require('qrcode');

/** 是否 Rhine v2 模块（module.exports = { create: fn }） */
function isRhineModule(factory) {
    return !!(factory && typeof factory === 'object' && typeof factory.create === 'function');
}

// ---------------------------------------------------------------------------
// 小工具
// ---------------------------------------------------------------------------

function str(v) {
    return v === undefined || v === null ? '' : String(v);
}

function cleanText(v) {
    return str(v).replace(/\s+/g, ' ').trim();
}

function toInt(v, fallback) {
    const n = Number(v);
    return Number.isFinite(n) ? Math.round(n) : fallback;
}

/** Rhine extensions 可以有数字/布尔/对象；MUSE Song.extensions 是 Map<String,String> */
function stringifyExtensions(ext) {
    const out = {};
    if (!ext || typeof ext !== 'object' || Array.isArray(ext)) return out;
    for (const [k, v] of Object.entries(ext)) {
        if (v === undefined || v === null) continue;
        out[String(k)] = typeof v === 'object' ? JSON.stringify(v) : String(v);
    }
    return out;
}

/** 凭据里复合值（__qqSessions / __kugou / ytOAuth）以 JSON 字符串存储，取用时还原为对象 */
function parseCredValue(v) {
    if (typeof v !== 'string') return v;
    const t = v.trim();
    if ((t.startsWith('{') && t.endsWith('}')) || (t.startsWith('[') && t.endsWith(']'))) {
        try {
            return JSON.parse(t);
        } catch {
            return v;
        }
    }
    return v;
}

function stringifyCredValue(v) {
    if (v === undefined || v === null) return '';
    if (typeof v === 'object') return JSON.stringify(v);
    return String(v);
}

function museError(code, message, extra) {
    const e = new Error(message || code);
    e.code = code;
    if (extra) Object.assign(e, extra);
    return e;
}

// ---------------------------------------------------------------------------
// 兼容层入口
// ---------------------------------------------------------------------------

/**
 * @param {object} factory  Rhine 插件的 module.exports（{ create }）
 * @param {object} opts     { pluginDir, manifest, hostApiVersion, log, ctx }
 * @returns {{ dispatchNative: (op: string, args: object, ctx: object) => Promise<any> }}
 */
function createRhineApi(factory, opts) {
    const manifest = opts.manifest || {};
    const providerId = String(manifest.id || '');
    const pluginDir = opts.pluginDir || '';
    const logFn = typeof opts.log === 'function' ? opts.log : () => {};
    const baseCtx = opts.ctx; // worker 的 plugin.ctx；credentials 每次请求被 makeCtx 覆盖
    const currentCtx = () => baseCtx;

    // 数据目录：<filesDir>/plugin-data/<id>（不在插件目录里，重装插件不丢状态文件）
    const dataDir = path.resolve(pluginDir, '..', '..', 'plugin-data', providerId || 'unknown');
    try {
        fs.mkdirSync(dataDir, { recursive: true });
    } catch (e) {
        logFn('[rhine] mkdir dataDir failed', e && e.message);
    }

    // 每个插件实例一份跨请求内存状态（QQ 会话 / 酷狗凭据 / rymusic YTOAuth 等）。
    // Rhine host 约定：secretState[key] 持久化成 cookies 的 `__key` 项（重启后 host.cookies() 里还在）。
    const secretStateTarget = {};
    function syncSecretStateFromCreds() {
        const ctx = currentCtx();
        const creds = (ctx && ctx.credentials) || {};
        for (const [k, v] of Object.entries(creds)) {
            if (!k.startsWith('__') || k.length <= 2) continue;
            secretStateTarget[k.slice(2)] = parseCredValue(v);
        }
    }
    const secretState = new Proxy(secretStateTarget, {
        set(target, prop, value) {
            target[prop] = value;
            try {
                const ctx = currentCtx();
                if (ctx && typeof ctx.setCredential === 'function') {
                    ctx.setCredential(
                        '__' + String(prop),
                        value === undefined || value === null ? '' : stringifyCredValue(value),
                    );
                }
            } catch (e) {
                logFn('[rhine] persist secretState failed', e && e.message);
            }
            return true;
        },
    });
    // 环境变量：runtime.env，$dataDir → 数据目录，$variant → 酷狗版本（默认 standard）
    const envMap = {};
    try {
        const rawEnv = (manifest.runtime && manifest.runtime.env) || {};
        for (const [k, v] of Object.entries(rawEnv)) {
            if (typeof v !== 'string') {
                envMap[k] = v;
                continue;
            }
            envMap[k] = v.replace(/\$dataDir/g, dataDir).replace(/\$variant/g, 'standard');
        }
        if (envMap.RHINE_KUGOU_EDITION === '$variant') envMap.RHINE_KUGOU_EDITION = 'standard';
    } catch (e) {
        logFn('[rhine] env resolve failed', e && e.message);
    }

    // ---- 缓存 ----
    const pageCache = new Map(); // cacheKey → Map(offset → Rhine Page)
    const detailCache = new Map(); // "kind:id" → { at, promise }
    const entityCache = new Map(); // "kind:id" → raw Rhine entity（用于 detail 的 ref 补全）
    const rawTrackCache = new Map(); // id → raw Rhine Track（播放 / 歌词复用）
    let lastCredSig = '';

    function clearDataCaches() {
        pageCache.clear();
        detailCache.clear();
    }

    function credSignature() {
        const ctx = currentCtx();
        const creds = (ctx && ctx.credentials) || {};
        return Object.keys(creds)
            .sort()
            .map((k) => `${k}=${stringifyCredValue(creds[k])}`)
            .join('\u0001');
    }

    // ---- host 适配 ----
    function cookies() {
        const ctx = currentCtx();
        const creds = (ctx && ctx.credentials) || {};
        const out = {};
        for (const [k, v] of Object.entries(creds)) out[k] = parseCredValue(v);
        // MUSE: 实现 Rhine manifest.credentials.inject / responseSecrets 映射（如酷狗 inject.__kugou ←
        // responseSecrets.kugouCredentials、QQ inject.__qqSessions ← qqSessions）。兼容层把 secretState
        // 持久化为 __<key>；缺这层映射时酷狗插件读 cookies.__kugou 恒为空，登录 token / dfid 每次请求都丢。
        const credsMeta = manifest.credentials && typeof manifest.credentials === 'object' ? manifest.credentials : {};
        const inject = credsMeta.inject && typeof credsMeta.inject === 'object' ? credsMeta.inject : {};
        const responseSecrets =
            credsMeta.responseSecrets && typeof credsMeta.responseSecrets === 'object' ? credsMeta.responseSecrets : {};
        for (const [injectName, spec] of Object.entries(inject)) {
            const secretRef = spec && typeof spec === 'object' ? spec.secret : undefined;
            if (typeof secretRef !== 'string') continue;
            const responseKey = Object.keys(responseSecrets).find((key) => responseSecrets[key] === secretRef);
            if (!responseKey) continue;
            const stored = out['__' + responseKey];
            if (stored !== undefined && out[injectName] === undefined) out[injectName] = stored;
        }
        return out;
    }

    function applyCookies(input) {
        const ctx = currentCtx();
        if (!ctx || typeof ctx.setCredential !== 'function') return;
        let data = input;
        if (typeof input === 'string') {
            try {
                data = JSON.parse(input);
            } catch {
                data = [input];
            }
        }
        let entries = [];
        if (Array.isArray(data)) {
            entries = data;
        } else if (data && typeof data === 'object') {
            entries = Object.entries(data).map(([name, value]) => ({ name, value }));
        }
        let changed = false;
        for (const item of entries) {
            let name = '';
            let value = '';
            if (typeof item === 'string') {
                const first = item.split(';')[0];
                const eq = first.indexOf('=');
                if (eq <= 0) continue;
                name = first.slice(0, eq).trim();
                value = first.slice(eq + 1).trim();
            } else if (item && typeof item === 'object') {
                name = str(item.name || item.key || item.field).trim();
                value = item.value !== undefined ? item.value : item.val;
                if (!name) continue;
            } else {
                continue;
            }
            if (!name) continue;
            const stored = stringifyCredValue(value);
            // 不把本地已有凭据覆盖成空串：服务端 Set-Cookie 可能以空值 / Max-Age=0 删除 Cookie，
            // 风控 412 等异常响应也可能带这种清理头；登录态只应由用户显式退出登录来清除。
            if (stored === '') continue;
            ctx.setCredential(name, stored);
            changed = true;
        }
        if (changed) clearDataCaches();
    }

    function hasAnyCredential() {
        const creds = cookies();
        return Object.keys(creds).some((k) => {
            const v = creds[k];
            if (v === undefined || v === null) return false;
            if (typeof v === 'string') return v.length > 0;
            if (typeof v === 'object') return true;
            return true;
        });
    }

    // Rhine 契约：create(host) 每次请求都会重新调用（插件可能在 create 时快照 cookies/会话）。
    // 所以每个请求都构建一个新 host 并 create 一次；跨请求状态放 secretState / 模块级缓存。
    function makeHost() {
        return {
            manifest,
            cookies,
            acceptCookies: (json) => applyCookies(json),
            env: () => envMap,
            delay: (ms, cb) => {
                const t = setTimeout(() => {
                    try {
                        if (typeof cb === 'function') cb();
                    } catch (e) {
                        logFn('[rhine] delay callback threw', e && e.message);
                    }
                }, Math.max(0, Number(ms) || 0));
                if (t && typeof t.unref === 'function') t.unref();
                return t;
            },
            diagnostics: { record() {}, add() {}, emit() {}, flush() {}, start() { return () => {}; } },
            secretState: () => secretState,
            authenticated: () => hasAnyCredential(),
            resolveSystemProxy: async () => null,
            // 外层 host.request 仅留给没有自带 transport 的插件；内置 transport 的插件会在 localHost 上覆盖它
            request(route, params, callback) {
                if (typeof callback === 'function') {
                    callback(
                        JSON.stringify({ body: { code: 503, message: 'host.request 不可用' }, cookies: [] }),
                        '',
                    );
                }
            },
        };
    }

    // 当前请求的运行时（每次 dispatchNative 重新 create）
    let runtime = null;

    async function rhine(operation, argsArray) {
        return await runtime.dispatchNative(operation, Array.isArray(argsArray) ? argsArray : []);
    }

    function hasOp(op) {
        const ops = manifest.operations;
        if (!ops || typeof ops !== 'object') return true;
        return ops[op] === true;
    }

    // ---- 错误归一 ----
    function toMuseError(e) {
        if (!e) return museError('UPSTREAM', '未知错误');
        if (typeof e === 'object' && typeof e.code === 'string' && /^[A-Z_]+$/.test(e.code)) return e;
        const num = Number(e && e.code);
        const message = cleanText(e && e.message) || '未知错误';
        const authExpired = !!(e && (e.authExpired || num === 401));
        // Rhine 插件对「功能不支持」的表示不统一：有的用 HTTP 400 + errorKey（bilibili: `*.unsupported`），
        // 有的在 message 里写「暂不支持的操作」。这两种都应映射成 UNSUPPORTED，否则 UI 会把「没有这个功能」
        // 当成参数错误或上游故障来提示（阶段二验收发现：bilibili artistAlbums）。
        // 只匹配明确指「功能」的措辞，避免把「这首歌不支持播放」之类的内容限制误判。
        const unsupported = !!(e && (
            (typeof e.errorKey === 'string' && /unsupported|not[_-]?supported/i.test(e.errorKey)) ||
            /暂不支持的操作|不支持的操作|插件不支持|插件暂不支持/.test(message)
        ));
        const out = new Error(message);
        if (authExpired) out.code = 'AUTH_EXPIRED';
        else if (num === 429) out.code = 'RATE_LIMITED';
        else if (unsupported) out.code = 'UNSUPPORTED';
        else if (num === 400) out.code = 'INVALID_ARGUMENT';
        else if (num === 404) out.code = 'NOT_FOUND';
        else out.code = 'UPSTREAM';
        out.authExpired = authExpired;
        if (e && e.retryAfterMs !== undefined) out.retryAfterMs = e.retryAfterMs;
        if (e && e.retryAfter !== undefined) out.retryAfterMs = e.retryAfter;
        return out;
    }

    // ---- 模型映射 ----
    function artistsOf(t) {
        const list = Array.isArray(t && t.artists) ? t.artists : [];
        return list
            .filter((a) => a && typeof a === 'object')
            .map((a) => ({ id: str(a.id !== undefined ? a.id : a.mid), name: cleanText(a.name !== undefined ? a.name : a.title) }))
            .filter((a) => a.name.length > 0);
    }

    function rememberEntity(e) {
        if (!e || typeof e !== 'object') return;
        if (e.kind && e.id !== undefined && e.id !== null) entityCache.set(`${e.kind}:${e.id}`, e);
        if (e.kind === 'song' && e.id !== undefined && e.id !== null) rawTrackCache.set(str(e.id), e);
        // 限制缓存大小
        if (rawTrackCache.size > 800) {
            const first = rawTrackCache.keys().next().value;
            rawTrackCache.delete(first);
        }
    }

    function mapSong(t) {
        if (!t || typeof t !== 'object') return null;
        rememberEntity(t);
        const id = str(t.id !== undefined ? t.id : t.songID);
        if (!id) return null;
        const artists = artistsOf(t);
        const artist = cleanText(t.artist) || artists.map((a) => a.name).join(' / ');
        const dur = Number(t.duration !== undefined ? t.duration : t.durationMs);
        const cover = str(t.cover || t.coverUrl || t.pic);
        const albumId = t.albumID !== undefined ? t.albumID : t.albumId;
        const album = cleanText(t.album);
        const date = str(t.date || t.releaseDate);
        const title = cleanText(t.title) || '未知歌曲';
        return {
            ref: { providerId, kind: 'SONG', id },
            title,
            artist,
            artists,
            ...(albumId !== undefined && albumId !== null && str(albumId) !== '' ? { albumId: str(albumId) } : {}),
            ...(album ? { album } : {}),
            ...(cover ? { coverUrl: cover } : {}),
            ...(Number.isFinite(dur) && dur > 0 ? { durationMs: Math.round(dur) } : {}),
            ...(date ? { releaseDate: date } : {}),
            extensions: stringifyExtensions(t.extensions),
        };
    }

    function mapAlbum(a) {
        if (!a || typeof a !== 'object') return null;
        rememberEntity(a);
        const id = str(a.id);
        if (!id) return null;
        const artists = artistsOf(a);
        const cover = str(a.cover || a.coverUrl);
        const date = str(a.date || a.releaseDate);
        const count = Number(a.trackCount !== undefined ? a.trackCount : a.total);
        return {
            ref: { providerId, kind: 'ALBUM', id },
            title: cleanText(a.title) || '未知专辑',
            artist: cleanText(a.artist) || artists.map((x) => x.name).join(' / '),
            artists,
            ...(cover ? { coverUrl: cover } : {}),
            ...(date ? { releaseDate: date } : {}),
            ...(Number.isFinite(count) && count > 0 ? { trackCount: Math.round(count) } : {}),
            ...(a.description ? { description: cleanText(a.description) } : {}),
            extensions: stringifyExtensions(a.extensions),
        };
    }

    function mapArtist(a) {
        if (!a || typeof a !== 'object') return null;
        rememberEntity(a);
        const id = str(a.id);
        if (!id) return null;
        const cover = str(a.cover || a.coverUrl);
        return {
            ref: { providerId, kind: 'ARTIST', id },
            title: cleanText(a.title || a.artist || a.name) || '未知歌手',
            ...(cover ? { coverUrl: cover } : {}),
            extensions: stringifyExtensions(a.extensions),
        };
    }

    function mapPlaylist(p) {
        if (!p || typeof p !== 'object') return null;
        rememberEntity(p);
        const id = str(p.id);
        if (!id) return null;
        const cover = str(p.cover || p.coverUrl || p.pic);
        const count = Number(p.trackCount !== undefined ? p.trackCount : p.total);
        const owner = cleanText(p.artist || p.creator || p.owner);
        const ext = stringifyExtensions(p.extensions);
        // 合集详情页对歌单只认 extensions["kgPublishDate"] 显示日期；把 Rhine 的 date 映射进去
        if (p.date && !ext.kgPublishDate) ext.kgPublishDate = str(p.date);
        return {
            ref: { providerId, kind: 'PLAYLIST', id },
            title: cleanText(p.title) || '未知歌单',
            ...(owner ? { owner } : {}),
            ...(cover ? { coverUrl: cover } : {}),
            ...(Number.isFinite(count) && count > 0 ? { trackCount: Math.round(count) } : {}),
            ...(p.description ? { description: cleanText(p.description) } : {}),
            extensions: ext,
        };
    }

    function mapEntity(e) {
        if (!e || typeof e !== 'object') return null;
        const kind = str(e.kind).toLowerCase();
        if (kind === 'song') return mapSong(e);
        if (kind === 'album') return mapAlbum(e);
        if (kind === 'artist') return mapArtist(e);
        if (kind === 'playlist') return mapPlaylist(e);
        return null;
    }

    function mapItems(items, mapper) {
        if (!Array.isArray(items)) return [];
        const out = [];
        for (const it of items) {
            try {
                const mapped = mapper(it);
                if (mapped) out.push(mapped);
            } catch (e) {
                logFn('[rhine] map item failed', e && e.message);
            }
        }
        return out;
    }

    function mapPage(page, mapper) {
        const src = page && typeof page === 'object' ? page : {};
        const items = mapItems(src.items, mapper);
        const rawCount = Number.isFinite(Number(src.rawCount)) ? Math.max(0, Math.round(Number(src.rawCount))) : items.length;
        const total = src.total !== undefined && src.total !== null && Number.isFinite(Number(src.total)) ? Math.round(Number(src.total)) : undefined;
        const more = !!src.more;
        const notice = src.notice ? cleanText(src.notice) : undefined;
        const incomplete = !!src.incomplete;
        return {
            items,
            rawCount,
            ...(total !== undefined ? { total } : {}),
            more,
            ...(notice ? { notice } : {}),
            ...(incomplete ? { incomplete: true } : {}),
        };
    }

    function mapPlayback(src) {
        if (!src || typeof src !== 'object' || !src.url) return null;
        const tierMap = {
            auto: 'STANDARD',
            standard: 'STANDARD',
            hq: 'HQ',
            lossless: 'LOSSLESS',
            hires: 'HIRES',
            master: 'MASTER',
            original: 'ORIGINAL',
        };
        const tier = tierMap[str(src.tier).toLowerCase()] || 'STANDARD';
        const bitrate = Number(src.bitrate || src.bitrateKbps || 0);
        const qualityId = src.qualityId !== undefined ? src.qualityId : src.providerTier;
        return {
            url: str(src.url),
            ...(src.format ? { format: str(src.format).toLowerCase() } : {}),
            tier,
            ...(qualityId !== undefined && qualityId !== null && str(qualityId) !== '' ? { qualityId: str(qualityId) } : {}),
            ...(Number.isFinite(bitrate) && bitrate > 0
                ? { bitrateKbps: Math.max(1, Math.round(bitrate > 10000 ? bitrate / 1000 : bitrate)) }
                : {}),
            isPreview: !!(src.isPreview || src.preview || src.trial || src.isTrial),
            isAlternative: false,
        };
    }

    function mapAccount(a) {
        if (!a || typeof a !== 'object') return null;
        const uid = str(a.uid !== undefined ? a.uid : a.id !== undefined ? a.id : a.mid);
        const nickname = cleanText(a.nickname || a.name || a.uname || a.userName);
        if (!uid && !nickname) return null;
        return {
            uid,
            nickname: nickname || uid || '已登录',
            ...(a.avatarUrl || a.avatar || a.face ? { avatarUrl: str(a.avatarUrl || a.avatar || a.face) } : {}),
            isVip: !!(a.isVip || a.vip || a.isVIP),
        };
    }

    function mapLyrics(doc) {
        if (!doc || typeof doc !== 'object') return null;
        const rawLines = Array.isArray(doc.lines) ? doc.lines : [];
        const lines = rawLines
            .filter((l) => l && typeof l === 'object')
            .map((l) => {
                const startMs = Math.max(0, Math.round(Number(l.startMs !== undefined ? l.startMs : l.time !== undefined ? l.time : 0) || 0));
                const endMsNum = Number(l.endMs);
                const words = Array.isArray(l.words)
                    ? l.words
                          .filter((w) => w && typeof w === 'object')
                          .map((w) => ({
                              startMs: Math.max(0, Math.round(Number(w.startMs) || 0)),
                              ...(Number.isFinite(Number(w.endMs)) ? { endMs: Math.max(0, Math.round(Number(w.endMs))) } : {}),
                              text: str(w.text !== undefined ? w.text : w.word),
                          }))
                    : undefined;
                const text = str(l.text !== undefined ? l.text : l.content);
                const translation = l.translation !== undefined && l.translation !== null ? str(l.translation) : '';
                return {
                    startMs,
                    ...(Number.isFinite(endMsNum) && endMsNum > startMs ? { endMs: Math.round(endMsNum) } : {}),
                    text,
                    ...(translation ? { translation } : {}),
                    ...(words && words.length ? { words } : {}),
                };
            });
        const timingRaw = str(doc.timing).toLowerCase();
        let timing = 'NONE';
        if (timingRaw === 'word') timing = 'WORD';
        else if (timingRaw === 'line') timing = 'LINE';
        else if (lines.length > 0) {
            const hasWords = lines.some((l) => l.words && l.words.length > 0);
            timing = hasWords ? 'WORD' : 'LINE';
        }
        return {
            source: str(doc.source || providerId) || providerId || 'rhine',
            ...(doc.language ? { language: str(doc.language) } : {}),
            timing,
            offsetMs: Math.round(Number(doc.offsetMs) || 0),
            lines,
            ...(doc.plainText ? { plainText: str(doc.plainText) } : {}),
        };
    }

    // ---- 分页：MUSE (page, pageSize) → Rhine (offset + rawCount 推进) ----
    //
    // Rhine 各插件 / 各 op 的每页条数不统一（bilibili 20、netease likedSongs 100、…）。
    // 所以不假设页大小：从 offset=0 顺序翻页，按 rawCount 推进，积累到覆盖 [start, start+count)
    // 后切出 MUSE 要的那一段；同一 offset 的页缓存在内存里，翻下一页时只补新页。
    async function slicePage(cacheKey, fetchPage, start, count) {
        let bucket = pageCache.get(cacheKey);
        if (!bucket) {
            bucket = new Map();
            pageCache.set(cacheKey, bucket);
            if (pageCache.size > 64) {
                const firstKey = pageCache.keys().next().value;
                pageCache.delete(firstKey);
            }
        }
        const target = start + count;
        const all = [];
        let offset = 0;
        let lastPage = null;
        let guard = 0;
        while (all.length < target) {
            let page = bucket.get(offset);
            if (page === undefined) {
                page = await fetchPage(offset);
                bucket.set(offset, page);
            }
            lastPage = page;
            const items = Array.isArray(page && page.items) ? page.items : [];
            all.push(...items);
            if (!page || page.more === false || items.length === 0) break;
            const raw = Number(page.rawCount);
            const advance = Number.isFinite(raw) && raw > 0 ? Math.round(raw) : items.length;
            if (advance <= 0) break;
            offset += advance;
            if (++guard > 40) break; // 防御：最多翻 40 页
        }
        const items = all.slice(start, start + count);
        let more;
        if (all.length > target) more = true;
        else if (lastPage && lastPage.more === false) more = false;
        else more = !!(lastPage && lastPage.more) && all.length >= target;
        const totalNum = lastPage && lastPage.total !== undefined && lastPage.total !== null ? Number(lastPage.total) : NaN;
        const notice = lastPage && lastPage.notice ? cleanText(lastPage.notice) : '';
        return {
            items,
            rawCount: items.length,
            ...(Number.isFinite(totalNum) ? { total: Math.round(totalNum) } : {}),
            more,
            ...(notice ? { notice } : {}),
        };
    }

    // ---- 详情缓存（合集元数据 + 完整曲目；MUSE 的 getX 与 xSongs 并发调用会共享同一个请求） ----
    function refFor(kind, id) {
        const cached = entityCache.get(`${kind}:${id}`);
        const ref = cached && typeof cached === 'object' ? { ...cached } : {};
        return {
            ...ref,
            provider: providerId,
            kind,
            id: str(id),
            key: `${providerId}:${kind}:${id}`,
        };
    }

    function detailFor(kind, id) {
        const key = `${kind}:${id}`;
        const hit = detailCache.get(key);
        if (hit && Date.now() - hit.at < 5 * 60 * 1000) return hit.promise;
        const promise = rhine('detail', [refFor(kind, id)]).then((res) => {
            let tuple;
            if (Array.isArray(res)) tuple = res;
            else if (res && typeof res === 'object' && Array.isArray(res.items)) tuple = res.items;
            else tuple = [res, [], []];
            const entity = tuple[0] || null;
            const tracks = Array.isArray(tuple[1]) ? tuple[1] : [];
            if (entity) rememberEntity(entity);
            for (const t of tracks) {
                if (t && typeof t === 'object' && t.id !== undefined) rawTrackCache.set(str(t.id), t);
            }
            return [entity, tracks, Array.isArray(tuple[2]) ? tuple[2] : []];
        });
        detailCache.set(key, { at: Date.now(), promise });
        promise.catch(() => {
            const cur = detailCache.get(key);
            if (cur && cur.promise === promise) detailCache.delete(key);
        });
        return promise;
    }

    async function getTrack(id) {
        const key = str(id);
        if (rawTrackCache.has(key)) return rawTrackCache.get(key);
        const arr = await rhine('songs', [[key]]);
        const list = Array.isArray(arr) ? arr : Array.isArray(arr && arr.items) ? arr.items : [];
        const t = list.find((x) => x && str(x.id) === key) || list[0] || null;
        if (t) rawTrackCache.set(key, t);
        return t;
    }

    async function collectionPage(kind, id, page, pageSize) {
        const start = (page - 1) * pageSize;
        let tuple = null;
        let detailError = null;
        try {
            tuple = await detailFor(kind, id);
        } catch (e) {
            detailError = e;
        }
        const entity = Array.isArray(tuple) ? tuple[0] : null;
        const tracks = Array.isArray(tuple) ? tuple[1] : [];
        // Rhine 的 album/playlist 曲目统一由 detail 返回（netease/qq 的 trackPage 只支持 artist，
        // bilibili 的 trackPage 只支持 UP 主；kugou detail 内部自己翻页拿完整列表）
        if (tracks.length > 0) {
            const slice = tracks.slice(start, start + pageSize);
            const declared = Number(entity && entity.trackCount);
            const total = Number.isFinite(declared) && declared > tracks.length ? declared : tracks.length;
            return {
                items: mapItems(slice, mapSong),
                rawCount: slice.length,
                total,
                more: start + pageSize < tracks.length,
            };
        }
        if (kind === 'artist' && hasOp('trackPage')) {
            const ref = refFor(kind, id);
            const res = await slicePage(`trackPage:${kind}:${id}`, (off) => rhine('trackPage', [ref, off]), start, pageSize);
            const mapped = mapPage(res, mapSong);
            mapped.rawCount = mapped.items.length;
            return mapped;
        }
        if (detailError) throw detailError;
        return { items: [], rawCount: 0, total: 0, more: false };
    }

    // ---- 登录辅助 ----
    function defaultLoginMethod() {
        const raw = manifest.login && manifest.login.methods;
        const list = Array.isArray(raw) ? raw : raw && typeof raw === 'object' ? [raw] : [];
        const qr = list.find((m) => m && str(m.type).toLowerCase() === 'qr') || list[0];
        return qr && qr.id !== undefined ? str(qr.id) : undefined;
    }

    // ---- MUSE op 分发 ----
    async function handle(op, args) {
        const a = args && typeof args === 'object' ? args : {};

        switch (op) {
            case 'ping':
                return { pong: true, plugin: providerId, version: manifest.version };

            case 'search': {
                const keyword = str(a.keyword);
                const page = Math.max(1, toInt(a.page, 1));
                const pageSize = Math.max(1, toInt(a.pageSize, 20));
                const start = (page - 1) * pageSize;
                const res = await slicePage(
                    `search:song:${keyword}`,
                    (off) => rhine('search', [keyword, 'song', off]),
                    start,
                    pageSize,
                );
                return mapPage(res, mapSong);
            }
            case 'searchAlbums':
            case 'searchArtists':
            case 'searchPlaylists': {
                const kind = op === 'searchAlbums' ? 'album' : op === 'searchArtists' ? 'artist' : 'playlist';
                const keyword = str(a.keyword);
                const page = Math.max(1, toInt(a.page, 1));
                const pageSize = Math.max(1, toInt(a.pageSize, 20));
                const start = (page - 1) * pageSize;
                const res = await slicePage(
                    `search:${kind}:${keyword}`,
                    (off) => rhine('search', [keyword, kind, off]),
                    start,
                    pageSize,
                );
                const mapper = kind === 'album' ? mapAlbum : kind === 'artist' ? mapArtist : mapPlaylist;
                const mapped = mapPage(res, mapper);
                mapped.rawCount = mapped.items.length;
                return mapped;
            }

            case 'getSong': {
                const t = await getTrack(a.id);
                return t ? mapSong(t) : null;
            }
            case 'getAlbum': {
                try {
                    const tuple = await detailFor('album', str(a.id));
                    return mapAlbum(tuple[0]);
                } catch (e) {
                    const err = toMuseError(e);
                    // 插件不支持该条目类型 / 条目不存在 → 当作「没有元数据」；
                    // 网络 / 上游错误向上抛，合集页会保留卡片带来的标题占位并显示错误可重试
                    if (err.code === 'NOT_FOUND' || err.code === 'INVALID_ARGUMENT' || err.code === 'UNSUPPORTED') return null;
                    throw err;
                }
            }
            case 'getArtist': {
                try {
                    const tuple = await detailFor('artist', str(a.id));
                    return mapArtist(tuple[0]);
                } catch (e) {
                    const err = toMuseError(e);
                    if (err.code === 'NOT_FOUND' || err.code === 'INVALID_ARGUMENT' || err.code === 'UNSUPPORTED') return null;
                    throw err;
                }
            }
            case 'getPlaylist': {
                try {
                    const tuple = await detailFor('playlist', str(a.id));
                    return mapPlaylist(tuple[0]);
                } catch (e) {
                    const err = toMuseError(e);
                    if (err.code === 'NOT_FOUND' || err.code === 'INVALID_ARGUMENT' || err.code === 'UNSUPPORTED') return null;
                    throw err;
                }
            }
            case 'albumSongs':
            case 'playlistSongs':
            case 'artistSongs': {
                const kind = op === 'albumSongs' ? 'album' : op === 'playlistSongs' ? 'playlist' : 'artist';
                const page = Math.max(1, toInt(a.page, 1));
                const pageSize = Math.max(1, toInt(a.pageSize, 20));
                return await collectionPage(kind, str(a.id), page, pageSize);
            }
            case 'artistAlbums': {
                const page = Math.max(1, toInt(a.page, 1));
                const pageSize = Math.max(1, toInt(a.pageSize, 20));
                const start = (page - 1) * pageSize;
                const id = str(a.id);
                const res = await slicePage(
                    `artistAlbums:${id}`,
                    (off) => rhine('artistAlbums', [id, off]),
                    start,
                    pageSize,
                );
                const mapped = mapPage(res, mapAlbum);
                mapped.rawCount = mapped.items.length;
                return mapped;
            }

            case 'resolvePlayback': {
                const track = await getTrack(a.id);
                if (!track) throw museError('INVALID_ARGUMENT', '找不到歌曲信息');
                const qualityId = a.qualityId ? str(a.qualityId) : str(manifest.quality && manifest.quality.default) || undefined;
                const src = await rhine('playback', [track, qualityId, false]);
                const mapped = mapPlayback(src);
                if (!mapped) throw museError('UPSTREAM', '该歌曲暂无可播放的音源');
                return mapped;
            }

            case 'getLyrics': {
                const track = await getTrack(a.id);
                if (!track) return null;
                const doc = await rhine('lyrics', [track]);
                return mapLyrics(doc);
            }

            case 'discover': {
                const d = manifest.discover;
                if (!d || d.enabled === false) return [];
                const tabs = Array.isArray(d.tabs) ? d.tabs : [];
                return tabs
                    // 部分 Rhine 插件在 manifest 里列了 history 但未实现（调 discover('history') 会抛错）
                    .filter((t) => t && t.id !== undefined && str(t.id) !== 'history')
                    .map((t) => ({ id: str(t.id), name: cleanText(t.label || t.name || t.title) || str(t.id) }));
            }
            case 'discoverPage':
            case 'categorySongs': {
                const sectionId = op === 'discoverPage' ? str(a.id) : 'categories';
                const category = op === 'categorySongs' ? str(a.id) : undefined;
                const page = Math.max(1, toInt(a.page, 1));
                const pageSize = Math.max(1, toInt(a.pageSize, 20));
                const start = (page - 1) * pageSize;
                const res = await slicePage(
                    `discover:${sectionId}:${category || ''}`,
                    (off) => rhine('discover', [sectionId, off, category]),
                    start,
                    pageSize,
                );
                return mapPage(res, mapEntity);
            }
            case 'categories': {
                if (!hasOp('categories')) return [];
                const res = await rhine('categories', []);
                const list = Array.isArray(res) ? res : Array.isArray(res && res.items) ? res.items : [];
                return list
                    .map((c) => {
                        if (c && typeof c === 'object') {
                            const id = str(c.id !== undefined ? c.id : c.value !== undefined ? c.value : c.name);
                            const name = cleanText(c.name || c.label || c.title) || id;
                            return id ? { id, name } : null;
                        }
                        const s = str(c);
                        return s ? { id: s, name: s } : null;
                    })
                    .filter(Boolean);
            }

            case 'currentAccount': {
                // netease / qq / rymusic 未登录时 account() 抛 authExpired 错误而不是返回 null；
                // MUSE 约定未登录返回 null（PlatformSession 用 runCatching 兜底，但这里显式归一更干净）
                try {
                    const acc = await rhine('account', []);
                    return mapAccount(acc);
                } catch (e) {
                    const err = toMuseError(e);
                    if (err.code === 'AUTH_EXPIRED') return null;
                    throw err;
                }
            }
            case 'loginBegin': {
                const method = defaultLoginMethod();
                const res = await rhine('loginBegin', method !== undefined ? [method] : []);
                if (!res || typeof res !== 'object') throw museError('UPSTREAM', '二维码生成失败');
                let qrImage = str(res.qrImage);
                const qrText = str(res.qrText || res.qrUrl || res.url);
                if (!qrImage && qrText) {
                    try {
                        qrImage = await QRCode.toDataURL(qrText, { margin: 1, width: 320 });
                    } catch (e) {
                        logFn('[rhine] QR generate failed', e && e.message);
                    }
                }
                const timeout = Number(res.expiresInMs) || Number(manifest.login && manifest.login.pollTimeoutMs) || 180000;
                return {
                    qrUrl: qrText,
                    qrImage,
                    key: str(res.token !== undefined ? res.token : res.key),
                    expiresInMs: Math.round(timeout),
                };
            }
            case 'loginPoll': {
                const res = await rhine('loginPoll', [str(a.key)]);
                if (!res || typeof res !== 'object') return { pending: 'waiting' };
                const status = str(res.status).toLowerCase();
                if (status === 'waiting' || status === 'scanned' || status === 'expired') return { pending: status };
                if (status === 'confirmed') {
                    let acc = res.account || null;
                    if (!acc) {
                        try {
                            acc = await rhine('account', []);
                        } catch (e) {
                            logFn('[rhine] account after login failed', e && e.message);
                            acc = null;
                        }
                    }
                    return mapAccount(acc) || { uid: '', nickname: '已登录', isVip: false };
                }
                const direct = mapAccount(res);
                if (direct && (res.uid !== undefined || res.nickname !== undefined)) return direct;
                return { pending: 'waiting' };
            }
            case 'logout': {
                if (hasOp('logout')) {
                    try {
                        await rhine('logout', []);
                    } catch (e) {
                        logFn('[rhine] logout failed', e && e.message);
                    }
                }
                // netease / qq / kugou / bilibili 没有 logout op；清空本 Provider 的凭据（含 __ 隐藏会话）
                const ctx = currentCtx();
                const creds = (ctx && ctx.credentials) || {};
                for (const key of Object.keys(creds)) {
                    if (ctx && typeof ctx.setCredential === 'function') ctx.setCredential(key, '');
                }
                clearDataCaches();
                return {};
            }

            case 'userPlaylists': {
                // netease / qq 的 userPlaylists(uid) 需要 uid；bilibili/bodian/kugou 可省略。
                // 先读一次账号拿 uid，失败（未登录）就让插件自己报错。
                let uid = '';
                try {
                    const acc = await rhine('account', []);
                    if (acc && typeof acc === 'object') uid = str(acc.uid !== undefined ? acc.uid : acc.id !== undefined ? acc.id : acc.mid);
                } catch (e) {
                    const err = toMuseError(e);
                    if (err.code === 'AUTH_EXPIRED') throw err;
                }
                const res = await rhine('userPlaylists', uid ? [uid] : []);
                const page = Array.isArray(res) ? { items: res, more: false } : res;
                const mapped = mapPage(page, mapPlaylist);
                mapped.rawCount = mapped.items.length;
                return mapped;
            }
            case 'likedSongs': {
                const page = Math.max(1, toInt(a.page, 1));
                const pageSize = Math.max(1, toInt(a.pageSize, 20));
                const start = (page - 1) * pageSize;
                const res = await slicePage('liked', (off) => rhine('likedSongs', [off]), start, pageSize);
                const mapped = mapPage(res, mapSong);
                mapped.rawCount = mapped.items.length;
                return mapped;
            }
              case 'likeSong': {
                  if (!hasOp('mutate')) throw museError('UNSUPPORTED', '该插件不支持收藏写入');
                  await rhine('mutate', ['/like', { id: str(a.id), like: !!a.like }]);
                  return {};
              }
              case 'likedState': {
                  // 平台侧「是否已喜欢/已收藏」：Rhine 各插件统一 op likedState([ids]) → { [id]: 'subscribed' | 'not-subscribed' | 'unknown' }
                  if (!hasOp('likedState')) return {};
                  const ids = (Array.isArray(a.ids) ? a.ids : [a.ids]).map((v) => str(v)).filter(Boolean);
                  if (!ids.length) return {};
                  const res = await rhine('likedState', [ids]);
                  return res && typeof res === 'object' && !Array.isArray(res) ? res : {};
              }
              case 'addToPlaylist': {
                  // Rhine 各插件的共同写契约：mutate('/playlist/tracks', { pid, tracks, op })
                  // （B 站 / 网易云 / QQ / 酷狗 / 波点 均已实现；单首曲目逐首调用，便于插件确认结果）
                  if (!hasOp('mutate')) throw museError('UNSUPPORTED', '该插件不支持编辑歌单');
                  const pid = str(a.playlistId);
                  const songIds = (Array.isArray(a.songIds) ? a.songIds : [a.songIds]).map((v) => str(v)).filter(Boolean);
                  if (!pid || !songIds.length) throw museError('INVALID_ARGUMENT', '歌单或歌曲参数无效');
                  for (const track of songIds) {
                      await rhine('mutate', ['/playlist/tracks', { pid, tracks: track, op: 'add' }]);
                  }
                  return {};
              }
              case 'createPlaylist': {
                  if (!hasOp('mutate')) throw museError('UNSUPPORTED', '该插件不支持新建收藏夹');
                  const name = str(a.name).trim();
                  if (!name) throw museError('INVALID_ARGUMENT', '收藏夹名称不能为空');
                  const res = await rhine('mutate', ['/playlist/create', { name }]);
                  // 各插件返回形态略有差异：{ item, playlist } / { playlist } / { id, name } / 直接实体
                  let raw = res && typeof res === 'object' ? (res.item || res.playlist || null) : null;
                  if (!raw && res && typeof res === 'object') {
                      if (res.id !== undefined || res.tid !== undefined || res.playlistId !== undefined) raw = res;
                      else if (res.body && typeof res.body === 'object') raw = res.body.playlist || res.body.item || res.body;
                  }
                  let mapped = mapPlaylist(raw);
                  if (!mapped) {
                      // 网易云等插件创建后只回 id / 不回完整实体：回读一次用户歌单，按名称（或最新）定位
                      try {
                          let uid = '';
                          try {
                              const acc = await rhine('account', []);
                              if (acc && typeof acc === 'object') uid = str(acc.uid !== undefined ? acc.uid : acc.id !== undefined ? acc.id : acc.mid);
                          } catch (e) { /* ignore */ }
                          const listRes = await rhine('userPlaylists', uid ? [uid] : []);
                          const page = Array.isArray(listRes) ? { items: listRes } : listRes;
                          const items = mapItems(page && page.items, mapPlaylist);
                          mapped = items.find((p) => p.title === name) || items[0] || null;
                      } catch (e) {
                          logFn('[rhine] reload playlists after create failed', e && e.message);
                      }
                  }
                  if (!mapped) throw museError('UPSTREAM', '收藏夹已创建，但未能读取新建收藏夹信息');
                  return mapped;
              }

            default:
                throw museError('UNSUPPORTED', `MUSE 适配层不支持操作：${op}`);
        }
    }

    return {
        async dispatchNative(op, args, ctx) {
            // 每次请求开始检查凭据是否变化（登录 / 退出后清掉分页与详情缓存）
            const sig = credSignature();
            if (sig !== lastCredSig) {
                lastCredSig = sig;
                clearDataCaches();
            }
            syncSecretStateFromCreds();
            try {
                // 按 Rhine 契约：每次请求重新 create(host)（插件可能在 create 时快照 cookies）
                runtime = factory.create(makeHost());
                if (!runtime || typeof runtime.dispatchNative !== 'function') {
                    throw museError('PLUGIN_NOT_FOUND', 'Rhine 插件没有返回 dispatchNative');
                }
                return await handle(op, args || {}, ctx);
            } catch (e) {
                throw toMuseError(e);
            }
        },
    };
}

module.exports = { isRhineModule, createRhineApi };
