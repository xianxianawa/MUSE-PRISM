'use strict';
// MUSE 网易云音乐插件：把 NeteaseCloudMusicApi 的原始返回归一化为 core:model 的 JSON 形状。
//
// 协议见 plugins/README.md。凭据：ctx.credentials.MUSIC_U（cookie 字符串）。
// 替代音源：song_url_v1 在 4.41.1 内置 UnblockNeteaseMusic（unblockmusic-utils），
//           返回的 url 若来自非 163 域名，isAlternative = true。

const api = require('./netease-shim.js');

const PROVIDER = 'netease';
const NETEASE_HOSTS = ['.music.126.net', '.music.163.com', '.126.net'];

function ref(kind, id) {
    return { providerId: PROVIDER, kind, id: String(id) };
}

/** 把 cookie 对象拼成请求头字符串 */
function cookieHeader(credentials) {
    if (!credentials) return '';
    if (typeof credentials.cookie === 'string' && credentials.cookie) return credentials.cookie;
    const parts = [];
    for (const [k, v] of Object.entries(credentials)) {
        if (k === 'cookie' || k === '__proto__') continue;
        if (v != null && v !== '') parts.push(`${k}=${v}`);
    }
    return parts.join('; ');
}

/** 从响应的 set-cookie 提取需要回写的字段（只回写 MUSIC_U / __csrf / NMTID 等关键项） */
function collectCookieUpdates(result) {
    const updates = {};
    const raw = result && (result.cookie || (result.body && result.body.cookie));
    if (!raw) return updates;
    const list = Array.isArray(raw) ? raw : String(raw).split(';');
    for (const item of list) {
        const eq = item.indexOf('=');
        if (eq < 0) continue;
        const k = item.slice(0, eq).trim();
        const v = item.slice(eq + 1).trim();
        if (/^(MUSIC_U|__csrf|NMTID|MUSIC_A_T|MUSIC_R_T|__remember_me)$/.test(k)) updates[k] = v;
    }
    return updates;
}

function fail(code, message, extra) {
    const e = new Error(message || code);
    e.code = code;
    Object.assign(e, extra || {});
    throw e;
}

/** 网易云 body.code → 协议错误码 */
function checkBody(result, op) {
    if (!result) fail('UPSTREAM', `${op}: 空响应`);
    const body = result.body ?? result;
    const code = body && body.code;
    if (code === 301 || code === 401 || code === -462) fail('AUTH_EXPIRED', '登录已过期，请重新登录网易云');
    if (code === 400 && /频繁|frequent/i.test(body.msg || body.message || '')) fail('RATE_LIMITED', '请求过于频繁', { retryAfterMs: 5000 });
    if (code === 250) fail('AUTH_EXPIRED', '需要登录网易云后才能使用此功能');
    if (code !== undefined && code !== 200 && code !== 0) fail('UPSTREAM', body.msg || body.message || body.msg || `网易云返回 ${code}`);
    return body;
}

function withCookie(query, ctx) {
    const cookie = cookieHeader(ctx.credentials);
    return cookie ? { ...query, cookie } : { ...query };
}

// ---- 归一化 ----

function mapArtist(ar) {
    return { id: String(ar.id), name: ar.name || '' };
}

function mapSong(s) {
    const ar = s.ar || s.artists || (s.ar_id ? [] : []);
    const artists = (ar || []).map(mapArtist);
    const al = s.al || (s.album && typeof s.album === 'object' ? s.album : null);
    const privilege = s.privilege || {};
    return {
        ref: ref('SONG', s.id),
        title: s.name || '',
        artist: artists.map((a) => a.name).join(' / '),
        artists,
        albumId: al ? String(al.id) : (s.album?.id ? String(s.album.id) : null),
        album: al ? al.name : (typeof s.album === 'string' ? s.album : null),
        coverUrl: al && al.picUrl ? al.picUrl : (s.cover || null),
        durationMs: s.dt ?? (s.duration ? Number(s.duration) : null),
        releaseDate: s.publishTime ? new Date(s.publishTime).toISOString().slice(0, 10) : null,
        isPreview: privilege.fee === 1 || privilege.playMaxBrLevel === 'none' ? false : (privilege.freeTrialInfo != null),
        extensions: {
            ...(privilege.fee != null ? { neteaseFee: String(privilege.fee) } : {}),
            ...(privilege.maxbr ? { neteaseMaxBr: String(privilege.maxbr) } : {}),
            ...(s.fee != null ? { neteaseSongFee: String(s.fee) } : {}),
            ...(s.hr ? { neteaseHires: '1' } : {}),
        },
    };
}

function mapAlbum(al) {
    const artists = (al.artists || al.ar || []).map(mapArtist);
    return {
        ref: ref('ALBUM', al.id),
        title: al.name || '',
        artist: artists.map((a) => a.name).join(' / '),
        artists,
        coverUrl: al.picUrl || al.cover || null,
        releaseDate: al.publishTime ? new Date(al.publishTime).toISOString().slice(0, 10) : null,
        trackCount: al.size ?? al.count ?? null,
        description: (al.description && String(al.description).trim()) || null,
        extensions: al.subType ? { neteaseSubType: al.subType } : {},
    };
}

function mapArtistEntity(a) {
    return {
        ref: ref('ARTIST', a.id),
        title: a.name || '',
        coverUrl: a.img1v1Url || a.picUrl || a.cover || null,
        extensions: a.alias && a.alias.length ? { neteaseAlias: a.alias.join(' / ') } : {},
    };
}

function mapPlaylist(p) {
    const creator = p.creator || {};
    return {
        ref: ref('PLAYLIST', p.id),
        title: p.name || '',
        owner: creator.nickname || null,
        coverUrl: p.coverImgUrl || p.picUrl || null,
        trackCount: p.trackCount ?? (p.tracks ? p.tracks.length : null),
        description: (p.description && String(p.description).trim()) || null,
        extensions: {
            ...(p.playCount != null ? { neteasePlayCount: String(p.playCount) } : {}),
            ...(p.subscribedCount != null ? { neteaseSubscribedCount: String(p.subscribedCount) } : {}),
        },
    };
}

function page(items, total, more, page_ = 1, pageSize = 30) {
    return { items, rawCount: items.length, total: total ?? null, more: more ?? (items.length >= pageSize), page: page_ };
}

// ---- 歌词 ----

const TIME_TAG = /\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]/g;
const WORD_TAG = /<(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?>([^\s<]*)/g;

function toMs(m, s, ms) {
    const frac = (ms || '0').padEnd(3, '0');
    return Math.round(Number(m) * 60_000 + Number(s) * 1000 + Number(frac));
}

/** 解析 LRC 行 → [{startMs, text}]；支持一行多标签 */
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

/** 解析 yrc 逐字歌词 → 行（含 words） */
function parseYrc(yrc) {
    const lines = [];
    if (!yrc) return lines;
    for (const raw of String(yrc).split(/\r?\n/)) {
        if (!raw.trim() || raw.startsWith('[')) {
            // 元数据行
            continue;
        }
        const parts = raw.split(/\]\s*,?\s*(?=\d|\[)/).filter(Boolean);
        // yrc 格式：[start,dur](start,dur,0)word(start,dur,0)word...
        const head = /^\[(\d+),(\d+)\]/.exec(raw);
        if (!head) continue;
        const lineStart = Number(head[1]);
        const lineDur = Number(head[2]);
        const words = [];
        WORD_TAG.lastIndex = 0;
        const re = /\((\d+),(\d+),\d+\)([^(]*)/g;
        let m;
        while ((m = re.exec(raw))) {
            words.push({ startMs: Number(m[1]), endMs: Number(m[1]) + Number(m[2]), text: m[3] });
        }
        lines.push({
            startMs: lineStart,
            endMs: lineStart + lineDur,
            text: words.map((w) => w.text).join('').replace(/\s+/g, ' ').trim(),
            words: words.filter((w) => w.text.trim().length > 0),
        });
    }
    return lines.sort((a, b) => a.startMs - b.startMs);
}

/** 合并原文与翻译（按 startMs 对齐，容差 80ms） */
function mergeTranslation(lines, tLyric) {
    const trans = parseLrc(tLyric);
    if (!trans.length) return lines;
    return lines.map((ln) => {
        const t = trans.find((x) => Math.abs(x.startMs - ln.startMs) <= 80);
        return t ? { ...ln, translation: t.text } : ln;
    });
}

function mapLyrics(body) {
    if (!body || (!body.lrc && !body.yrc && !body.lyric)) return null;
    let lines;
    let timing = 'LINE';
    if (body.yrc && body.yrc.lyric) {
        lines = parseYrc(body.yrc.lyric);
        if (lines.length) timing = 'WORD';
    }
    if (!lines || !lines.length) {
        lines = parseLrc(body.lrc ? body.lrc.lyric : body.lyric);
    }
    if (!lines.length) {
        // 无纯音乐/无歌词标记
        return { source: PROVIDER, timing: 'NONE', lines: [], plainText: body.lrc && body.lrc.lyric ? null : undefined };
    }
    lines = mergeTranslation(lines, body.tlyric && body.tlyric.lyric);
    return {
        source: PROVIDER,
        language: body.lyricUser && body.lyricUser.language ? body.lyricUser.language.split('|')[0] : null,
        timing,
        lines,
    };
}

function mapAccount(body) {
    const profile = body && body.profile;
    if (!profile) return null;
    return {
        uid: String(profile.userId),
        nickname: profile.nickname || '',
        avatarUrl: profile.avatarUrl || null,
        isVip: !!(body.account && (body.account.vipType > 0 || body.account.vipType === 11)),
    };
}

// ---- 音质 ----

const QUALITY_LEVEL = { standard: 'standard', higher: 'exhigh', exhigh: 'exhigh', lossless: 'lossless', hires: 'hires', jymaster: 'jymaster' };
const LEVEL_TIER = { standard: 'STANDARD', higher: 'HQ', exhigh: 'HQ', lossless: 'LOSSLESS', hires: 'HIRES', jymaster: 'MASTER' };
const LEVEL_FORMAT = { standard: 'mp3', higher: 'mp3', exhigh: 'mp3', lossless: 'flac', hires: 'flac', jymaster: 'flac' };

function isAlternativeUrl(url) {
    if (!url) return false;
    try {
        const host = new URL(url).hostname;
        return !NETEASE_HOSTS.some((h) => host.endsWith(h) || host === h.slice(1));
    } catch {
        return false;
    }
}

// ---- 入口 ----

module.exports = function create(host) {
    const log = host.log || (() => {});

    async function call(op, query, ctx, extra) {
        const fn = api[op];
        if (typeof fn !== 'function') fail('UNSUPPORTED', `网易云插件不支持: ${op}`);
        await api.ensureConfig();
        const result = await fn(withCookie(query, ctx), extra);
        const updates = collectCookieUpdates(result);
        for (const [k, v] of Object.entries(updates)) ctx.setCredential(k, v);
        return result;
    }

    return {
        async dispatchNative(op, args, ctx) {
            const a = args || {};
            switch (op) {
                case 'ping':
                    return { pong: true, plugin: 'netease', version: host.manifest.version, api: '4.41.1' };

                case 'search': {
                    const limit = a.pageSize || 30;
                    const offset = ((a.page || 1) - 1) * limit;
                    const r = await call('search', { keywords: a.keyword, type: 1, limit, offset }, ctx);
                    const b = checkBody(r, 'search');
                    const result = b.result || {};
                    return page((result.songs || []).map(mapSong), result.songCount, offset + limit < (result.songCount || 0), a.page, limit);
                }
                case 'searchAlbums': {
                    const limit = a.pageSize || 30;
                    const offset = ((a.page || 1) - 1) * limit;
                    const r = await call('search', { keywords: a.keyword, type: 10, limit, offset }, ctx);
                    const b = checkBody(r, 'searchAlbums');
                    const result = b.result || {};
                    return page((result.albums || []).map(mapAlbum), result.albumCount, offset + limit < (result.albumCount || 0), a.page, limit);
                }
                case 'searchArtists': {
                    const limit = a.pageSize || 30;
                    const offset = ((a.page || 1) - 1) * limit;
                    const r = await call('search', { keywords: a.keyword, type: 100, limit, offset }, ctx);
                    const b = checkBody(r, 'searchArtists');
                    const result = b.result || {};
                    return page((result.artists || []).map(mapArtistEntity), result.artistCount, offset + limit < (result.artistCount || 0), a.page, limit);
                }
                case 'searchPlaylists': {
                    const limit = a.pageSize || 30;
                    const offset = ((a.page || 1) - 1) * limit;
                    const r = await call('search', { keywords: a.keyword, type: 1000, limit, offset }, ctx);
                    const b = checkBody(r, 'searchPlaylists');
                    const result = b.result || {};
                    return page((result.playlists || []).map(mapPlaylist), result.playlistCount, offset + limit < (result.playlistCount || 0), a.page, limit);
                }

                case 'getSong': {
                    const r = await call('songDetail', { ids: String(a.id) }, ctx);
                    const b = checkBody(r, 'getSong');
                    const s = b.songs && b.songs[0];
                    if (!s) return null;
                    const song = mapSong(s);
                    const priv = b.privileges && b.privileges[0];
                    if (priv) song.extensions = { ...song.extensions, neteaseFee: String(priv.fee), neteaseMaxBr: String(priv.maxbr || 0) };
                    return song;
                }
                case 'getAlbum': {
                    const r = await call('album', { id: a.id }, ctx);
                    const b = checkBody(r, 'getAlbum');
                    return b.album ? mapAlbum(b.album) : null;
                }
                case 'getArtist': {
                    const r = await call('artists', { id: a.id }, ctx);
                    const b = checkBody(r, 'getArtist');
                    return b.data ? mapArtistEntity(b.data) : null;
                }
                case 'getPlaylist': {
                    const r = await call('playlistDetail', { id: a.id }, ctx);
                    const b = checkBody(r, 'getPlaylist');
                    return b.playlist ? mapPlaylist(b.playlist) : null;
                }
                case 'albumSongs': {
                    const r = await call('album', { id: a.id }, ctx);
                    const b = checkBody(r, 'albumSongs');
                    const songs = (b.songs || []).map(mapSong);
                    const start = ((a.page || 1) - 1) * (a.pageSize || 1000);
                    return page(songs.slice(start, start + (a.pageSize || songs.length)), songs.length, false, a.page, a.pageSize);
                }
                case 'playlistSongs': {
                    // 上游 playlist_detail 写死 n=100000 一次返回全部曲目（limit/offset 不生效），本地分页
                    const r = await call('playlistDetail', { id: a.id }, ctx);
                    const b = checkBody(r, 'playlistSongs');
                    const pl = b.playlist || {};
                    const songs = (pl.tracks || []).filter(Boolean).map(mapSong);
                    const total = pl.trackCount ?? songs.length;
                    const limit = a.pageSize || songs.length || 1;
                    const start = ((a.page || 1) - 1) * limit;
                    return page(songs.slice(start, start + limit), total, start + limit < total, a.page, limit);
                }
                case 'artistSongs': {
                    const r = await call('artistSongs', { id: a.id, limit: a.pageSize || 50, offset: ((a.page || 1) - 1) * (a.pageSize || 50), order: 'hot' }, ctx);
                    const b = checkBody(r, 'artistSongs');
                    return page((b.songs || []).map(mapSong), b.total, b.more ?? false, a.page, a.pageSize);
                }
                case 'artistAlbums': {
                    const r = await call('artistAlbum', { id: a.id, limit: a.pageSize || 30, offset: ((a.page || 1) - 1) * (a.pageSize || 30) }, ctx);
                    const b = checkBody(r, 'artistAlbums');
                    return page((b.hotAlbums || []).map(mapAlbum), b.artist && b.artist.albumSize, b.more ?? false, a.page, a.pageSize);
                }

                case 'resolvePlayback': {
                    const level = QUALITY_LEVEL[a.qualityId] || a.qualityId || 'exhigh';
                    // 先走网易云原始接口；无 URL（VIP/灰色）时走 UnblockNeteaseMusic 替代音源
                    let d = null;
                    let fromUnblock = false;
                    try {
                        const r = await call('songUrlV1', { id: a.id, level, encodeType: 'flac' }, ctx);
                        const b = checkBody(r, 'resolvePlayback');
                        d = b.data && b.data[0];
                    } catch (e) {
                        if (e.code !== 'UPSTREAM') throw e;
                        log('songUrlV1 failed, trying unblock:', e.message);
                    }
                    if (!d || !d.url) {
                        // 用户未关闭替代音源时才尝试（ADR-008：UI 必须显示"替代音源"）
                        if (a.allowAlternative === false) return null;
                        try {
                            const u = await call('songUrlV1', { id: a.id, level, encodeType: 'flac', unblock: 'true' }, ctx);
                            const ub = checkBody(u, 'resolvePlayback.unblock');
                            const ud = ub.data && ub.data[0];
                            if (ud && ud.url) {
                                d = ud;
                                fromUnblock = true;
                            }
                        } catch (e) {
                            log('unblock failed:', e.message);
                        }
                    }
                    if (!d || !d.url) return null;
                    const lv = d.level || level;
                    // 替代音源 type 字段不可靠（固定写 flac），从 URL 后缀推断
                    const ext = (/\.(mp3|flac|m4a|aac|ogg|wav)(?:\?|$)/i.exec(d.url) || [])[1]?.toLowerCase();
                    return {
                        url: d.url,
                        format: fromUnblock ? (ext || 'mp3') : (d.type || LEVEL_FORMAT[lv] || 'mp3'),
                        tier: LEVEL_TIER[lv] || 'STANDARD',
                        qualityId: lv,
                        bitrateKbps: d.br ? Math.round(d.br / 1000) : null,
                        expiresAtMs: d.expi ? Date.now() + d.expi * 1000 : null,
                        sizeBytes: d.size ?? null,
                        isAlternative: fromUnblock || isAlternativeUrl(d.url),
                        alternativeSource: fromUnblock ? (d.source || 'unm') : null,
                    };
                }

                case 'getLyrics': {
                    // 优先 lyric_new（含 yrc 逐字），失败回退 lyric
                    let r;
                    try {
                        r = await call('lyricNew', { id: a.id, cp: false, tv: 0, lv: 0, rv: 0, kv: 0, yv: 0, ytv: 0, yrv: 0 }, ctx);
                    } catch (e) {
                        log('lyricNew failed, fallback lyric:', e.message);
                        r = await call('lyric', { id: a.id, tv: -1, lv: -1, rv: -1, kv: -1 }, ctx);
                    }
                    const b = checkBody(r, 'getLyrics');
                    return mapLyrics(b) || { source: PROVIDER, timing: 'NONE', lines: [] };
                }

                case 'discover':
                    return [
                        { id: 'personalized', name: '推荐歌单' },
                        { id: 'recommend', name: '每日推荐' },
                        { id: 'newest', name: '新专辑' },
                        { id: 'toplist', name: '排行榜' },
                    ];
                case 'discoverPage': {
                    if (a.id === 'personalized') {
                        const r = await call('personalized', { limit: a.pageSize || 30 }, ctx);
                        const b = checkBody(r, 'discoverPage');
                        return { items: (b.result || []).map(mapPlaylist), rawCount: (b.result || []).length, total: null, more: false };
                    }
                    if (a.id === 'recommend') {
                        const r = await call('recommendSongs', { limit: a.pageSize || 30, offset: ((a.page || 1) - 1) * (a.pageSize || 30) }, ctx);
                        const b = checkBody(r, 'discoverPage');
                        return page((b.data && b.data.dailySongs || []).map(mapSong), b.data && b.data.dailySongs ? b.data.dailySongs.length : 0, false, a.page, a.pageSize);
                    }
                    if (a.id === 'newest') {
                        const r = await call('albumNewest', {}, ctx);
                        const b = checkBody(r, 'discoverPage');
                        return { items: (b.albums || []).map(mapAlbum), rawCount: (b.albums || []).length, total: null, more: false };
                    }
                    if (a.id === 'toplist') {
                        const r = await call('toplist', {}, ctx);
                        const b = checkBody(r, 'discoverPage');
                        return { items: (b.list || []).map(mapPlaylist), rawCount: (b.list || []).length, total: null, more: false };
                    }
                    fail('UNSUPPORTED', `未知发现分区: ${a.id}`);
                }
                case 'categories':
                    return [{ id: 'all', name: '全部' }, { id: 'zh', name: '华语' }, { id: 'eu', name: '欧美' }, { id: 'jp', name: '日语' }, { id: 'kr', name: '韩语' }];
                case 'categorySongs': {
                    const r = await call('topPlaylist', { cat: a.id || 'all', limit: a.pageSize || 50, offset: ((a.page || 1) - 1) * (a.pageSize || 50), order: 'hot' }, ctx);
                    const b = checkBody(r, 'categorySongs');
                    return { items: (b.playlists || []).map(mapPlaylist), rawCount: (b.playlists || []).length, total: b.total, more: b.more };
                }

                case 'currentAccount': {
                    const r = await call('userAccount', {}, ctx);
                    const b = checkBody(r, 'currentAccount');
                    return mapAccount(b);
                }
                case 'loginBegin': {
                    const k = await call('loginQrKey', {}, ctx);
                    const kb = checkBody(k, 'loginBegin');
                    const key = kb.data && kb.data.unikey;
                    if (!key) fail('UPSTREAM', '获取二维码 key 失败');
                    const q = await call('loginQrCreate', { key, qrimg: true }, ctx);
                    const qb = checkBody(q, 'loginBegin');
                    return { qrUrl: qb.data.qrurl, qrImage: qb.data.qrimg, key, expiresInMs: 5 * 60 * 1000 };
                }
                case 'loginPoll': {
                    const r = await call('loginQrCheck', { key: a.key }, ctx);
                    const b = r.body || {};
                    // 官方状态码：800 过期, 801 待扫码, 802 已扫码待确认, 803 授权成功
                    if (b.code === 803) {
                        const updates = collectCookieUpdates(r);
                        // 严格校验：只有拿到非空 MUSIC_U 才算登录成功，否则按失败处理
                        if (!updates.MUSIC_U) fail('AUTH_EXPIRED', '扫码授权未返回 MUSIC_U，请在手机上确认登录');
                        for (const [k, v] of Object.entries(updates)) ctx.setCredential(k, v);
                        const acc = await call('userAccount', {}, ctx);
                        return mapAccount(checkBody(acc, 'loginPoll'));
                    }
                    if (b.code === 801) return { pending: 'waiting', message: b.message };
                    if (b.code === 802) return { pending: 'scanned', message: b.message };
                    if (b.code === 800) return { pending: 'expired', message: b.message };
                    fail('UPSTREAM', `扫码状态异常（code=${b.code}）${b.message ? '：' + b.message : ''}`);
                }
                case 'sendSmsCode': {
                    const r = await call('captchaSent', { phone: a.phone, ctcode: a.countryCode || 86 }, ctx);
                    checkBody(r, 'sendSmsCode');
                    return { ok: true };
                }
                case 'loginWithSmsCode': {
                    const r = await call('loginCellphone', { phone: a.phone, captcha: a.code, countrycode: a.countryCode || 86 }, ctx);
                    for (const [k, v] of Object.entries(collectCookieUpdates(r))) ctx.setCredential(k, v);
                    const b = checkBody(r, 'loginWithSmsCode');
                    return mapAccount(b);
                }
                case 'loginWithCookie': {
                    ctx.setCredential('MUSIC_U', a.cookie);
                    const r = await call('loginRefresh', {}, ctx);
                    const acc = await call('userAccount', {}, ctx);
                    return mapAccount(checkBody(acc, 'loginWithCookie'));
                }
                case 'logout': {
                    for (const k of Object.keys(ctx.credentials || {})) if (/^(MUSIC_U|__csrf|MUSIC_A_T|MUSIC_R_T)$/.test(k)) ctx.setCredential(k, '');
                    return { ok: true };
                }

                case 'userPlaylists': {
                    const acc = await call('userAccount', {}, ctx);
                    const ab = checkBody(acc, 'userPlaylists');
                    const uid = ab.profile && ab.profile.userId;
                    if (!uid) return null;
                    const r = await call('userPlaylist', { uid, limit: a.pageSize || 100, offset: ((a.page || 1) - 1) * (a.pageSize || 100) }, ctx);
                    const b = checkBody(r, 'userPlaylists');
                    return page((b.playlist || []).map(mapPlaylist), b.playlist ? b.playlist.length : 0, false, a.page, a.pageSize);
                }
                case 'likedSongs': {
                    const r = await call('likelist', {}, ctx);
                    const b = checkBody(r, 'likedSongs');
                    const ids = (b.ids || []);
                    const start = ((a.page || 1) - 1) * (a.pageSize || 50);
                    const slice = ids.slice(start, start + (a.pageSize || 50));
                    if (!slice.length) return page([], ids.length, false, a.page, a.pageSize);
                    const d = await call('songDetail', { ids: slice.join(',') }, ctx);
                    const db = checkBody(d, 'likedSongs');
                    return page((db.songs || []).map(mapSong), ids.length, start + slice.length < ids.length, a.page, a.pageSize);
                }
                case 'likeSong': {
                    const r = await call('like', { id: a.id, like: !!a.like }, ctx);
                    checkBody(r, 'likeSong');
                    return { ok: true };
                }
                case 'addToPlaylist': {
                    const r = await call('playlistTrackAdd', { pid: a.playlistId, tracks: (a.songIds || []).join(',') }, ctx);
                    checkBody(r, 'addToPlaylist');
                    return { ok: true };
                }

                default:
                    fail('UNSUPPORTED', `网易云插件不支持: ${op}`);
            }
        },
    };
};
