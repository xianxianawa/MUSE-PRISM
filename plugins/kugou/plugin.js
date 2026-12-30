'use strict';
// MUSE 酷狗音乐插件：直接调用 KuGouMusicApi 1.6.3（MakcRe/KuGouMusicApi，MIT）的 module/*.js，
// 不起 express 服务器、不占端口；所有请求由手机上的 Node 直连酷狗接口。
//
// 协议见 plugins/README.md。凭据：ctx.credentials.kugou_token / kugou_userid。
// 扫码状态码（酷狗）：0 过期 / 1 待扫码 / 2 待确认 / 4 成功 —— 和网易云 800–803 不同，这里做映射。
//
// 关键：酷狗 /v5/url 对「设备指纹」敏感。新 mid 若 dfid 为空或每次随机，会触发 SSA 验证码
// （errcode 20028 "本次请求需要验证"）。解法：先 register_dev 拿真 dfid，持久化到
// <pluginDir>/state/device.json，之后所有请求都带同一个 {mid, dfid} 组合。

const path = require('node:path');
const fs = require('node:fs');
const qrcode = require('qrcode');
const kg = require('./kugou-shim.js');

const PROVIDER = 'kugou';
const KUGOU_HOSTS = ['.kugou.com', '.kgimg.com', '.kugou.net'];
const LYRIC_SEARCH = 'https://lyrics.kugou.com/search';

let stateDir = null;
let deviceState = null; // { guid, mid, webgl, dfid }
let registerInflight = null;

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
function logWarn(...args) { try { _log('[kugou] ' + args.join(' ')); } catch { /* ignore */ } }

// ---- 设备指纹 ----

function devicePath() {
    return path.join(stateDir, 'device.json');
}

function loadDevice(host) {
    if (deviceState) return deviceState;
    stateDir = path.join(host.pluginDir, 'state');
    fs.mkdirSync(stateDir, { recursive: true });
    try {
        deviceState = JSON.parse(fs.readFileSync(devicePath(), 'utf8'));
    } catch {
        deviceState = null;
    }
    if (!deviceState || !deviceState.guid || !deviceState.mid) {
        const guid = kg.util.getGuid();
        deviceState = { guid, mid: kg.util.calculateMid(guid), webgl: kg.util.generateWebGLHash(), dfid: '' };
        saveDevice();
    }
    return deviceState;
}

function saveDevice() {
    try {
        fs.writeFileSync(devicePath(), JSON.stringify(deviceState), 'utf8');
    } catch (e) {
        logWarn('device.json 写入失败', e.message);
    }
}

/** server.js 注入的 6 个平台 cookie + 持久化的 dfid + 用户凭据 */
function cookieOf(ctx, extra) {
    const d = deviceState;
    const creds = (ctx && ctx.credentials) || {};
    const c = {
        KUGOU_API_PLATFORM: 'android',
        KUGOU_API_MID: d.mid,
        KUGOU_API_GUID: d.guid,
        KUGOU_API_DEV: d.guid,
        KUGOU_API_MAC: '02:00:00:00:00:00',
        KUGOU_API_WEBGL: d.webgl,
    };
    if (d.dfid) c.dfid = d.dfid;
    if (creds.kugou_token) c.token = String(creds.kugou_token);
    if (creds.kugou_userid) c.userid = String(creds.kugou_userid);
    return Object.assign(c, extra || {});
}

/**
 * 上游 createRequest 对 status===0 / error_code!==0 的响应会 reject(answer)，正常时 resolve(answer)。
 * 这里统一成永远 resolve 的 {status, body, cookie}，让调用方只看 body 判断。
 */
async function callMod(name, params) {
    try {
        return await kg[name](params);
    } catch (e) {
        // 传输层错误（断网 / DNS / 连接拒绝）和上游业务错误要分开：前者应提示「检查网络」而不是「读取失败（502）」。
        // 上游 createRequest 的 catch 会把 axios 抛出的 AxiosError 塞进 answer.body.msg 再 reject（status 固定 502），
        // 所以要先从 body.msg 里把原始错误挖出来；AxiosError 没有.response 就是没连上。
        const raw = (e && e.body && e.body.msg) || e;
        const causeCode = (raw && raw.cause && raw.cause.code) || (raw && raw.code);
        const isAxiosNoResponse = !!(raw && raw.isAxiosError && !raw.response);
        const isNetwork = isAxiosNoResponse || (typeof causeCode === 'string' && /^(ENOTFOUND|EAI_AGAIN|ECONNREFUSED|ECONNRESET|ENETUNREACH|EHOSTUNREACH|ETIMEDOUT|ECONNABORTED|EPIPE|UND_ERR|EAI_FAIL|ERR_NETWORK)$/.test(causeCode));
        return {
            status: (e && e.status) || (isNetwork ? 0 : 502),
            body: (e && e.body) || { status: 0, error_code: isNetwork ? 'NETWORK' : -1, error: (raw && raw.message) || String(raw) },
            cookie: (e && e.cookie) || [],
            network: isNetwork || undefined,
        };
    }
}

/** callMod 结果是传输层错误时抛 NETWORK（宿主映射成 ProviderError.Network，提示「检查网络」），否则返回 false 让调用方继续按业务码判断 */
function failIfNetwork(r) {
    if (r && r.network) fail('NETWORK', '网络连接失败，请检查网络后重试');
    return false;
}

/** 确保 dfid 存在（并发请求共享同一个 register_dev） */
async function ensureDevice() {
    if (deviceState.dfid) return deviceState;
    if (!registerInflight) {
        registerInflight = (async () => {
            try {
                const r = await callMod('registerDev', { cookie: cookieOf() });
                if (r.status === 200 && r.body && r.body.status === 1 && r.body.data && r.body.data.dfid) {
                    deviceState.dfid = r.body.data.dfid;
                    saveDevice();
                    logWarn('device registered dfid=' + deviceState.dfid);
                } else {
                    logWarn('register_dev 失败', JSON.stringify(r.body).slice(0, 200));
                }
            } catch (e) {
                logWarn('register_dev 异常', (e && e.message) || String(e));
            } finally {
                registerInflight = null;
            }
        })();
    }
    await registerInflight;
    return deviceState;
}

// ---- 归一化 ----

/** 搜索结果的 Image 是 {size} 模板，替换成具体尺寸 */
function coverUrl(img, size = 300) {
    if (!img) return null;
    const url = String(img).replace('{size}', String(size));
    // 封面 CDN（kgimg.com / kugou.com）都支持 https；App 默认禁明文，升级后不依赖域名白名单
    return url.startsWith('http://') ? `https://${url.slice(7)}` : url;
}

/**
 * hash → 歌曲元数据（title / artist / durationMs / extensions）的小缓存。
 * NodeProvider 的 resolvePlayback / getLyrics 只传 EntityRef.id（= hash），但酷狗的 song_url
 * 要 album_audio_id 才准、歌词搜索要 duration 才能精确匹配。搜索结果经过 mapSong 时顺手记下，
 * 进程内有效（最多 500 条，LRU 淘汰）。
 */
const songMetaCache = new Map();
const META_CACHE_MAX = 500;
function rememberSong(song) {
    if (!song || !song.ref || !song.ref.id) return song;
    const key = String(song.ref.id).toLowerCase();
    songMetaCache.delete(key);
    songMetaCache.set(key, song);
    if (songMetaCache.size > META_CACHE_MAX) songMetaCache.delete(songMetaCache.keys().next().value);
    return song;
}

/**
 * 歌曲条目映射。酷狗有三套字段命名（搜索 /v2/search/song 大写首字母，artist_audios 全小写，
 * album_songs 嵌套 base/audio_info），统一到 ProviderSong。
 * 唯一 id 用 hash（FileHash / hash / audio_info.hash）：song_url 必须用 hash，album_audio_id 辅助。
 */
function mapSong(s) {
    const song = buildSong(s);
    return song ? rememberSong(song) : null;
}

function buildSong(s) {
    const base = s.base || s;
    const info = s.audio_info || s;
    const albumInfo = s.album_info || s.albuminfo || {};
    // rank_audio 的 audio_info 只有 hash_128 / hash_320 / hash_flac，没有裸 hash
    // rank_list 的 songinfo[] 更简：只有 album_audio_id + trans_param.ogg_128_hash
    const hash = s.FileHash || s.hash || info.hash || (s.audio_info && s.audio_info.hash) || s.hash_128 || info.hash_128
        || (s.trans_param && (s.trans_param.ogg_128_hash || s.trans_param.hash));
    if (!hash) return null;
    const albumAudioId = s.Audioid || s.album_audio_id || base.album_audio_id || s.MixSongID || 0;
    const albumId = s.AlbumID || s.album_id || base.album_id || s.albumId || 0;
    // playlist_track_all 的歌手在 singerinfo[]（author_id/author_name），专辑在 albuminfo{album_id,album_name,cover}
    const singers = Array.isArray(s.Singers) && s.Singers.length
        ? s.Singers.map((x) => ({ id: String(x.id || ''), name: x.name || '' }))
        : Array.isArray(s.authors) && s.authors.length
            ? s.authors.map((x) => ({ id: String(x.author_id || ''), name: x.author_name || '' }))
            : Array.isArray(s.singerinfo) && s.singerinfo.length
                ? s.singerinfo.map((x) => ({ id: String(x.author_id || x.id || ''), name: x.author_name || x.name || '' }))
                : (s.SingerName || s.author_name || base.author_name || '').split('、').filter(Boolean).map((n) => ({ id: '', name: n.trim() }));
    const durationMs = s.Duration ? Number(s.Duration) * 1000
        : s.timelength ? Number(s.timelength)
            : s.TimeLength ? Number(s.TimeLength) * 1000
                : (info.duration ? Number(info.duration) : (s.timelen ? Number(s.timelen) : null));
    const cover = s.Image || s.img || s.album_sizable_cover || s.union_cover || s.cover || (albumInfo.cover || albumInfo.sizable_cover) || (s.trans_param && s.trans_param.union_cover) || null;
    // playlist_track_all 的 name 是 "歌手 - 歌名" 格式，songname / audio_name 为空 → 按 " - " 拆掉歌手前缀；
    // 歌手优先用 singerinfo[]，没有再把前缀按分隔符拆成歌手
    // playlist_track_all_new（云歌单）的 name 带 ".mp3" 后缀
    const rawName = String(s.SongName || s.audio_name || base.audio_name || s.songname || s.name || '').replace(/\.(mp3|flac|m4a|ogg)$/i, '');
    let title = rawName;
    const bareName = s.SongName || s.audio_name || base.audio_name || s.songname;
    if (!bareName && typeof rawName === 'string' && rawName.includes(' - ')) {
        const idx = rawName.indexOf(' - ');
        const rest = rawName.slice(idx + 3).trim();
        if (rest) {
            title = rest;
            if (!(singers.length && singers.some((x) => x.name))) {
                singers.push(...rawName.slice(0, idx).split(/[、,&，/]+/).map((n) => n.trim()).filter(Boolean).map((n) => ({ id: '', name: n })));
            }
        }
    }
    return {
        ref: ref('SONG', hash),
        title,
        artist: singers.map((x) => x.name).join(' / '),
        artists: singers,
        albumId: albumId ? String(albumId) : (albumInfo.album_id ? String(albumInfo.album_id) : null),
        album: s.AlbumName || s.album_name || albumInfo.album_name || s.remark || null,
        coverUrl: coverUrl(cover),
        durationMs,
        releaseDate: s.PublishDate || s.publish_date || null,
        isPreview: false,
        extensions: {
            kgAlbumAudioId: String(albumAudioId || 0),
            kgAlbumId: String(albumId || albumInfo.album_id || 0),
            ...(s.privilege != null ? { kgPrivilege: String(s.privilege) } : {}),
            ...(s.Privilege != null ? { kgPrivilege: String(s.Privilege) } : {}),
            ...(s.PayType != null ? { kgPayType: String(s.PayType) } : {}),
            ...(s.pay_type != null ? { kgPayType: String(s.pay_type) } : {}),
        },
    };
}

function mapAlbum(al) {
    // 搜索结果：albumname / singer / img / publish_time / songcount
    // 新碟（top_album）：albumname / singername / imgurl / publishtime / songcount
    // 专辑详情（album_detail 的 data[0]）：album_name / author_name / authors[] / sizable_cover / publish_date / intro
    const authors = Array.isArray(al.authors) && al.authors.length
        ? al.authors.map((x) => ({ id: String(x.author_id || ''), name: x.author_name || '' }))
        : [];
    const singerName = al.singer || al.singername || al.author_name || (authors.map((x) => x.name).join(' / '));
    return {
        ref: ref('ALBUM', al.albumid || al.album_id || al.albumId || al.AlbumID),
        title: al.albumname || al.album_name || al.AlbumName || '',
        artist: Array.isArray(al.singers) && al.singers.length ? al.singers.map((x) => x.name).join(' / ') : singerName,
        artists: Array.isArray(al.singers) && al.singers.length ? al.singers.map((x) => ({ id: String(x.id || ''), name: x.name || '' })) : authors,
        // 歌手专辑条目的 cover 是裸文件名（"202411…jpg"），完整 URL 在 sizable_cover，所以 URL 字段优先
        coverUrl: coverUrl(al.img || al.imgurl || al.sizable_cover || al.cover || al.Image || al.AlbumImage),
        releaseDate: al.publish_time || al.publishtime || al.publish_date || al.PublishDate || null,
        trackCount: al.songcount ?? al.song_count ?? al.count ?? al.AudioCount ?? null,
        description: (al.intro && String(al.intro).trim()) || null,
        extensions: {
            ...(al.language ? { kgLanguage: String(al.language) } : {}),
            ...(al.singerid || al.singer_id ? { kgSingerId: String(al.singerid || al.singer_id) } : {}),
        },
    };
}

function mapArtist(a) {
    // 搜索结果（type=author）：AuthorId / AuthorName / Avatar / AudioCount / AlbumCount / FansNum
    // 歌手详情（/kmr/v3/author 的 data）：author_id / author_name / sizable_avatar({size} 模板) / intro / song_count / album_count / fansnums / birthday
    return {
        ref: ref('ARTIST', a.AuthorId || a.author_id || a.id),
        title: a.AuthorName || a.author_name || a.name || '',
        coverUrl: coverUrl(a.Avatar || a.avatar || a.sizable_avatar || a.FirstFrameImage, 300),
        extensions: {
            ...(a.AudioCount != null || a.song_count != null ? { kgSongCount: String(a.AudioCount ?? a.song_count) } : {}),
            ...(a.AlbumCount != null || a.album_count != null ? { kgAlbumCount: String(a.AlbumCount ?? a.album_count) } : {}),
            ...(a.FansNum != null || a.fansnums != null ? { kgFansNum: String(a.FansNum ?? a.fansnums) } : {}),
            ...(a.intro ? { kgIntro: String(a.intro) } : {}),
            ...(a.birthday ? { kgBirthday: String(a.birthday) } : {}),
        },
    };
}

function mapPlaylist(p) {
    // 歌单 id 用 global_collection_id（collection_<type>_<userid>_<listid>_0）：playlist/track/all 只认它；
    // specialid 只在搜索 /v2/search type=special 的条目上有，拿它当 id 调曲目会失败（ADR-017）
    return {
        ref: ref('PLAYLIST', p.global_collection_id || p.gid || p.listid || p.specialid || p.id),
        title: p.specialname || p.name || p.list_name || '',
        owner: p.nickname || p.list_create_username || null,
        coverUrl: coverUrl(p.img || p.cover || p.imgurl || p.flexible_cover || p.pic || p.sizable_cover, 300),
        trackCount: p.song_count ?? p.songcount ?? p.count ?? null,
        description: (p.intro && String(p.intro).trim()) || null,
        extensions: {
            ...(p.total_play_count != null ? { kgPlayCount: String(p.total_play_count) } : {}),
            ...(p.play_count != null ? { kgPlayCount: String(p.play_count) } : {}),
            ...(p.collectcount != null ? { kgCollectCount: String(p.collectcount) } : {}),
            ...(p.collect_total != null ? { kgCollectCount: String(p.collect_total) } : {}),
            ...(p.tags ? { kgTags: Array.isArray(p.tags) ? p.tags.map((t) => (typeof t === 'string' ? t : t.tag_name)).filter(Boolean).join(',') : String(p.tags) } : {}),
            ...(p.publish_date || p.publishtime ? { kgPublishDate: String(p.publish_date || p.publishtime) } : {}),
        },
    };
}

function page(items, total, more, page_ = 1) {
    return { items, rawCount: items.length, total: total ?? null, more: !!more, page: page_ };
}

/** 发现页模块统一校验：status 200 + body.status === 1，返回 body.data；否则抛 UPSTREAM */
function discoverData(r) {
    failIfNetwork(r);
    if (r.status !== 200 || !r.body || r.body.status !== 1) {
        fail('UPSTREAM', `读取失败（${(r.body && (r.body.error_code || r.body.status)) || r.status} ${r.body && r.body.error_msg || ''}）`.trim());
    }
    return r.body.data;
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

/** 上游 search.js 的 type=lyric 走 complexsearch 路由，返回的是歌曲列表而非歌词候选（没有 accesskey）。
 *  酷狗歌词的真实流程：lyrics.kugou.com/search（无需签名）→ candidates[0].{id, accesskey}
 *  → lyric({id, accesskey, fmt:'lrc', decode:true})。 */
async function findLyricCandidate(song, ctx) {
    const keyword = [song.title, song.artist].filter(Boolean).join(' - ');
    const params = { ver: 1, man: 'yes', client: 'pc', keyword };
    if (song.ref.id) params.hash = String(song.ref.id).toLowerCase();
    if (song.durationMs) params.duration = Math.round(song.durationMs);
    const aa = song.extensions && song.extensions.kgAlbumAudioId;
    if (aa && aa !== '0') params.album_audio_id = aa;
    const r = await kg.axios.get(LYRIC_SEARCH, { params, responseType: 'arraybuffer', timeout: 10000, proxy: false });
    const body = typeof r.data === 'string' ? JSON.parse(r.data) : JSON.parse(Buffer.from(r.data).toString('utf8'));
    const cands = body.candidates || [];
    if (!cands.length) return null;
    // 优先精确 hash 匹配，其次 score 最高（candidates 默认按 score 降序）
    const exact = cands.find((c) => (c.hash || '').toLowerCase() === params.hash);
    return exact || cands[0];
}

// ---- 播放 ----

const QUALITY_TIER = { '128': 'STANDARD', '320': 'HQ', flac: 'LOSSLESS', high: 'HIRES', viper_atmos: 'HIRES', viper_tape: 'HIRES', super: 'HIRES' };

function isAlternativeUrl(url) {
    if (!url) return false;
    try {
        const host = new URL(url).hostname;
        return !KUGOU_HOSTS.some((h) => host.endsWith(h));
    } catch {
        return false;
    }
}

function tierFromBody(body) {
    const br = Number(body.bitRate || 0);
    if (body.extName === 'flac') return 'LOSSLESS';
    if (br >= 900000) return 'LOSSLESS';
    if (br >= 300000) return 'HQ';
    return 'STANDARD';
}

// ---- 账号 ----

function mapAccount(body) {
    const d = (body && body.data) || body || {};
    const nick = d.nickname || d.nick_name || d.userName || '';
    const uid = d.userid || d.userId || d.user_id;
    if (!uid && !nick) return null;
    return {
        uid: String(uid ?? ''),
        nickname: nick,
        avatarUrl: d.pic || d.avatar || d.head_pic || null,
        isVip: !!(d.is_vip || d.vipType || d.vip_type || (d.vip && d.vip.status)),
    };
}

// ---- 入口 ----

module.exports = function create(host) {
    _log = host.log || (() => {});
    loadDevice(host);

    return {
        async dispatchNative(op, args, ctx) {
            const a = args || {};
            switch (op) {
                case 'ping':
                    return { pong: true, plugin: 'kugou', version: host.manifest.version, api: '1.6.3' };

                case 'search': {
                    await ensureDevice();
                    const pageNum = a.page || 1;
                    const limit = a.pageSize || 30;
                    const r = await callMod('search', { keywords: a.keyword, page: pageNum, pagesize: limit, type: 'song', cookie: cookieOf(ctx) });
                    failIfNetwork(r);
                    if (r.status !== 200 || !r.body || r.body.status !== 1) fail('UPSTREAM', `搜索失败（${r.body && r.body.error_code} ${r.body && r.body.error_msg || ''}）`.trim());
                    const d = r.body.data || {};
                    const items = (d.lists || []).map(mapSong).filter(Boolean);
                    const total = Number(d.total) || 0;
                    return page(items, total, pageNum * limit < total, pageNum);
                }
                case 'searchAlbums':
                case 'searchArtists':
                case 'searchPlaylists': {
                    await ensureDevice();
                    const type = { searchAlbums: 'album', searchArtists: 'author', searchPlaylists: 'special' }[op];
                    const pageNum = a.page || 1;
                    const limit = a.pageSize || 30;
                    const r = await callMod('search', { keywords: a.keyword, page: pageNum, pagesize: limit, type, cookie: cookieOf(ctx) });
                    failIfNetwork(r);
                    if (r.status !== 200 || !r.body || r.body.status !== 1) fail('UPSTREAM', `搜索失败（${r.body && r.body.error_code}）`);
                    const d = r.body.data || {};
                    const mapper = { album: mapAlbum, author: mapArtist, special: mapPlaylist }[type];
                    const items = (d.lists || []).map(mapper).filter(Boolean);
                    const total = Number(d.total) || 0;
                    return page(items, total, pageNum * limit < total, pageNum);
                }
                case 'searchSuggest': {
                    // 上游没有酷狗 suggest 模块；用 song 搜索取歌名去重
                    await ensureDevice();
                    const r = await callMod('search', { keywords: a.keyword || '', page: 1, pagesize: 10, type: 'song', cookie: cookieOf(ctx) });
                    const d = (r.body && r.body.data) || {};
                    const seen = new Set();
                    const out = [];
                    for (const s of d.lists || []) {
                        const t = (s.SongName || '').trim();
                        if (t && !seen.has(t)) { seen.add(t); out.push(t); }
                        if (out.length >= 8) break;
                    }
                    return out;
                }

                // ---- 发现 ----

                case 'discover':
                    return [
                        { id: 'personalized', name: '推荐歌单' },
                        { id: 'new-songs', name: '新歌' },
                        { id: 'new-albums', name: '新碟' },
                        { id: 'toplist', name: '排行榜' },
                    ];

                case 'discoverPage': {
                    await ensureDevice();
                    const pageNum = a.page || 1;
                    const limit = a.pageSize || 20;
                    const cookie = cookieOf(ctx);
                    if (a.id === 'personalized') {
                        // /v2/special_recommend：categoryid 0 = 推荐；has_next 控翻页
                        const d = discoverData(await callMod('topPlaylist', { page: pageNum, pagesize: limit, cookie }));
                        const items = (d.special_list || []).map(mapPlaylist).filter(Boolean);
                        return page(items, null, !!d.has_next, pageNum);
                    }
                    if (a.id === 'new-songs') {
                        // 新歌速递「全部」Tab；每页固定，上游按 page/pagesize 切
                        const list = discoverData(await callMod('topSong', { tab: 'all', page: pageNum, pagesize: limit, cookie }));
                        const items = (Array.isArray(list) ? list : []).map(mapSong).filter(Boolean);
                        return page(items, null, items.length >= limit, pageNum);
                    }
                    if (a.id === 'new-albums') {
                        // /v1/mobile_newalbum_sp 按地区分组返回（chn/eur/jpn/kor），每组 pagesize 条，四组拼成一页。
                        // 实测 page 参数不生效（第 N 页都返回同一批），所以不分页，一次给够
                        const per = Math.max(1, Math.ceil(limit / 4));
                        const d = discoverData(await callMod('topAlbum', { page: 1, pagesize: per, cookie }));
                        const groups = ['chn', 'eur', 'jpn', 'kor'];
                        const items = [];
                        for (const g of groups) for (const al of d[g] || []) items.push(mapAlbum(al));
                        return page(items, null, false, 1);
                    }
                    if (a.id === 'toplist') {
                        // /ocean/v6/rank/list：56 个榜一次性返回，不分页。每个榜映射成 Playlist 卡，
                        // 前三首预览放 owner；点开走 playlistSongs 识别 "rank:" 前缀
                        const d = discoverData(await callMod('rankList', { cookie }));
                        const items = (d.info || [])
                            .filter((r) => r.rankid != null)
                            .map((r) => {
                                const preview = (r.songinfo || []).slice(0, 3).map(mapSong).filter(Boolean);
                                return {
                                    ref: ref('PLAYLIST', 'rank:' + r.rankid),
                                    title: r.rankname || '',
                                    owner: preview.map((s) => s.title).join(' / ') || (r.update_frequency ? '更新频率：' + r.update_frequency : null),
                                    coverUrl: coverUrl(r.imgurl || r.img_cover, 500),
                                    trackCount: null,
                                    extensions: {
                                        kgRankId: String(r.rankid),
                                        ...(r.update_frequency ? { kgRankUpdate: String(r.update_frequency) } : {}),
                                        ...(r.rank_id_publish_date ? { kgRankTime: String(r.rank_id_publish_date) } : {}),
                                        previewTitles: preview.map((s) => s.title),
                                    },
                                };
                            });
                        return page(items, null, false, pageNum);
                    }
                    fail('UNSUPPORTED', `未知发现分区: ${a.id}`);
                }

                case 'categories': {
                    await ensureDevice();
                    // 歌单分类：场景/语种/风格…（每组 20+ 个子标签，取每组前 5 个避免分类条过长）
                    const list = discoverData(await callMod('playlistTags', { cookie: cookieOf(ctx) }));
                    const out = [{ id: 'all', name: '全部' }];
                    for (const g of Array.isArray(list) ? list : []) {
                        for (const s of (g.son || []).slice(0, 5)) {
                            if (s.tag_id != null) out.push({ id: String(s.tag_id), name: s.tag_name || '' });
                        }
                    }
                    return out;
                }
                case 'categorySongs': {
                    await ensureDevice();
                    const pageNum = a.page || 1;
                    const limit = a.pageSize || 20;
                    const cookie = cookieOf(ctx);
                    if (a.id === 'all') {
                        const d = discoverData(await callMod('topPlaylist', { page: pageNum, pagesize: limit, cookie }));
                        const items = (d.special_list || []).map(mapPlaylist).filter(Boolean);
                        return page(items, null, !!d.has_next, pageNum);
                    }
                    // 分类歌单：top_playlist 的 categoryid 就是 playlist_tags 的 tag_id
                    const d = discoverData(await callMod('topPlaylist', { category_id: Number(a.id) || 0, page: pageNum, pagesize: limit, cookie }));
                    const items = (d.special_list || []).map(mapPlaylist).filter(Boolean);
                    return page(items, null, !!d.has_next, pageNum);
                }
                case 'getPlaylist': {
                    // /v3/get_list_info：ids 逗号分隔的 global_collection_id，返回 data[0] 元数据（无曲目）
                    await ensureDevice();
                    if (!a.id) fail('INVALID_ARGUMENT', 'getPlaylist 需要 id');
                    // `rank:<rankid>`：rank/list 一次返回全部榜，按 rankid 找（和 discoverPage 的榜卡一致）
                    const rank = /^rank:(\d+)$/.exec(String(a.id));
                    if (rank) {
                        const d = discoverData(await callMod('rankList', { cookie: cookieOf(ctx) }));
                        const r = (d.info || []).find((x) => String(x.rankid) === rank[1]);
                        if (!r) return null;
                        const preview = (r.songinfo || []).slice(0, 3).map(mapSong).filter(Boolean);
                        return {
                            ref: ref('PLAYLIST', 'rank:' + r.rankid),
                            title: r.rankname || '',
                            owner: preview.map((s) => s.title).join(' / ') || (r.update_frequency ? '更新频率：' + r.update_frequency : null),
                            coverUrl: coverUrl(r.imgurl || r.img_cover, 500),
                            trackCount: null,
                            description: r.intro || null,
                            releaseDate: r.rank_id_publish_date || null,
                            extensions: {
                                kgRankId: String(r.rankid),
                                ...(r.update_frequency ? { kgRankUpdate: String(r.update_frequency) } : {}),
                                ...(r.rank_id_publish_date ? { kgRankTime: String(r.rank_id_publish_date) } : {}),
                            },
                        };
                    }
                    const r = await callMod('playlistDetail', { ids: String(a.id), cookie: cookieOf(ctx) });
                    const d = discoverData(r);
                    const info = Array.isArray(d) ? d[0] : d;
                    return info && (info.specialname || info.list_name || info.name) ? mapPlaylist(info) : null;
                }

                case 'getAlbum': {
                    // /kmr/v2/albums：data[0] 是专辑元数据（album_name / author_name / intro / sizable_cover）
                    await ensureDevice();
                    if (!a.id) fail('INVALID_ARGUMENT', 'getAlbum 需要 id');
                    const r = await callMod('albumDetail', { id: a.id, cookie: cookieOf(ctx) });
                    const d = discoverData(r);
                    const info = Array.isArray(d) ? d[0] : d;
                    if (!info || !(info.album_name || info.albumname)) return null;
                    const album = mapAlbum(info);
                    // album_detail 不带曲目数，album_songs 的 total 有（pagesize=1 只取计数）
                    if (album.trackCount == null) {
                        try {
                            const rs = await callMod('albumSongs', { id: a.id, page: 1, pagesize: 1, cookie: cookieOf(ctx) });
                            const t = rs.body && rs.body.data && Number(rs.body.data.total);
                            if (t > 0) album.trackCount = t;
                        } catch { /* 计数拿不到不影响详情 */ }
                    }
                    return album;
                }

                case 'albumSongs': {
                    // /v1/album_audio/lite：data.songs[]（base/audio_info/album_info 嵌套）+ data.total
                    await ensureDevice();
                    if (!a.id) fail('INVALID_ARGUMENT', 'albumSongs 需要 id');
                    const pageNum = a.page || 1;
                    // pagesize 上限 50（实测 100 → 20010 invalid param）
                    const limit = Math.min(Math.max(a.pageSize || 30, 1), 50);
                    const r = await callMod('albumSongs', { id: a.id, page: pageNum, pagesize: limit, cookie: cookieOf(ctx) });
                    const d = discoverData(r);
                    const songs = (d.songs || []).map(mapSong).filter(Boolean);
                    const total = Number(d.total) || songs.length;
                    return page(songs, total, pageNum * limit < total, pageNum);
                }

                case 'playlistSongs': {
                    await ensureDevice();
                    const pageNum = a.page || 1;
                    const limit = a.pageSize || 20;
                    if (/^rank:\d+$/.test(String(a.id))) {
                        // /openapi/kmr/v2/rank/audio 整榜歌曲，分 page/pagesize
                        const rankId = Number(String(a.id).slice(5));
                        const d = discoverData(await callMod('rankAudio', { rankid: rankId, page: pageNum, pagesize: limit, cookie: cookieOf(ctx) }));
                        const total = Number(d.total) || 0;
                        const songs = (d.songlist || []).map(mapSong).filter(Boolean);
                        return page(songs, total, pageNum * limit < total, pageNum);
                    }
                    // 真实歌单：/pubsongs/v2/get_other_list_file_nofilt 分 page/pagesize（上限 100，同 Rhine），
                    // 首页 data.list_info 带歌单元数据（intro / create_user_username / publish_date）
                    const limit2 = Math.min(Math.max(limit, 1), 100);
                    const r = await callMod('playlistTrackAll', { id: String(a.id), page: pageNum, pagesize: limit2, cookie: cookieOf(ctx) });
                    const d = discoverData(r);
                    const songs = (d.songs || []).map(mapSong).filter(Boolean);
                    const total = Number(d.count) || songs.length;
                    return page(songs, total, pageNum * limit2 < total, pageNum);
                }

                case 'resolvePlayback': {
                    await ensureDevice();
                    const quality = a.qualityId || '128';
                    const hash = String(a.id || '').toLowerCase();
                    // NodeProvider 只传 hash；album_id / album_audio_id 从搜索时的元数据缓存取（可选，提高命中率）
                    const ext = (songMetaCache.get(hash) || {}).extensions || {};
                    const r = await callMod('songUrl', {
                        hash,
                        album_id: Number(ext.kgAlbumId) || 0,
                        album_audio_id: Number(ext.kgAlbumAudioId) || 0,
                        quality,
                        cookie: cookieOf(ctx),
                    });
                    const b = r.body || {};
                    // 正常：status 1 + url[]。VIP 歌有两种拒绝形态：
                    //   a) error_code 35104 / 35164（quality_degradable）
                    //   b) status 3 + priv_status 0 + fail_process []（纯版权限制，没有任何 url）
                    const urls = [].concat(b.url || [], b.backupUrl || [], b.play_url ? [b.play_url] : []).filter((u) => typeof u === 'string' && u.startsWith('http'));
                    if (!urls.length) {
                        const code = Number(b.error_code || b.errcode || 0);
                        const msg = b.error || b.message || b.error_msg || '';
                        if (code === 20028 || /验证/.test(msg)) fail('UPSTREAM', '酷狗要求安全验证（SSA），请稍后再试');
                        // 没拿到 URL 且不是网络/验证问题 → 版权/付费限制，匿名拿不到
                        failIfNetwork(r);
                        if (r.status !== 200 || code >= 35100 || code === 20010 || /auth|login|vip|pay|版权|付费/i.test(msg) || Number(b.status) !== 1) {
                            fail('AUTH_EXPIRED', '这首歌需要登录酷狗音乐后播放');
                        }
                        fail('UPSTREAM', `获取播放链接失败（${code} ${msg}）`.trim());
                    }
                    const url = urls.find((u) => u.startsWith('https://')) || urls[0];
                    return {
                        url,
                        fallbackUrls: urls.length > 1 ? urls.slice(1) : undefined,
                        format: (b.extName || 'mp3').toLowerCase().replace(/^mp4$/, 'm4a'),
                        tier: QUALITY_TIER[quality] || tierFromBody(b),
                        qualityId: quality,
                        expiresAtMs: Date.now() + 60 * 60 * 1000,
                        isAlternative: isAlternativeUrl(url),
                    };
                }

                case 'getLyrics': {
                    await ensureDevice();
                    // NodeProvider 只传 EntityRef.id（= hash）。先查搜索时填的元数据缓存（拿 title/artist/duration
                    // 提高歌词匹配率），miss 则只靠 hash 搜（lyrics.kugou.com 支持 hash 单独匹配）。
                    const hash = String(a.id || '').toLowerCase();
                    const meta = songMetaCache.get(hash) || { ref: { id: hash }, title: '', artist: '', durationMs: null, extensions: {} };
                    let candidate = null;
                    try {
                        candidate = await findLyricCandidate(meta, ctx);
                    } catch (e) {
                        logWarn('lyric search 失败', e && e.message);
                    }
                    if (!candidate) return { source: PROVIDER, timing: 'NONE', lines: [] };
                    const r = await callMod('lyric', { id: candidate.id, accesskey: candidate.accesskey, fmt: 'lrc', decode: true, cookie: cookieOf(ctx) });
                    const lrc = r.body && (r.body.decodeContent || r.body.content);
                    if (!lrc) return { source: PROVIDER, timing: 'NONE', lines: [] };
                    const lines = parseLrc(lrc);
                    if (!lines.length) return { source: PROVIDER, timing: 'NONE', lines: [], plainText: lrc };
                    return { source: PROVIDER, timing: 'LINE', lines };
                }

                case 'getArtist': {
                    // /kmr/v3/author：data 是歌手元数据（author_name / sizable_avatar / intro / song_count …）
                    await ensureDevice();
                    if (!a.id) fail('INVALID_ARGUMENT', 'getArtist 需要 id');
                    const r = await callMod('artistDetail', { id: a.id, cookie: cookieOf(ctx) });
                    const d = discoverData(r);
                    const info = Array.isArray(d) ? d[0] : d;
                    if (!info || !(info.author_name || info.AuthorName)) return null;
                    return mapArtist({ ...info, author_id: info.author_id || a.id });
                }

                case 'artistSongs': {
                    // /kmr/v1/audio_group/author：data 是数组（全小写字段，hash 在顶层）+ body.total
                    // sort=hot 走上游的 1（最热）；pagesize 上限未知，和搜索一样保守用 50
                    await ensureDevice();
                    if (!a.id) fail('INVALID_ARGUMENT', 'artistSongs 需要 id');
                    const pageNum = a.page || 1;
                    const limit = Math.min(Math.max(a.pageSize || 30, 1), 50);
                    const r = await callMod('artistAudios', { id: a.id, page: pageNum, pagesize: limit, sort: 'hot', cookie: cookieOf(ctx) });
                    const d = discoverData(r);
                    const songs = (Array.isArray(d) ? d : (d.info || d.songs || [])).map(mapSong).filter(Boolean);
                    const total = Number(r.body && r.body.total) || songs.length;
                    return page(songs, total, pageNum * limit < total, pageNum);
                }

                case 'artistAlbums': {
                    // /kmr/v1/author/albums：data 是数组（album_id / album_name / authors[] / sizable_cover / publish_date）+ body.total
                    await ensureDevice();
                    if (!a.id) fail('INVALID_ARGUMENT', 'artistAlbums 需要 id');
                    const pageNum = a.page || 1;
                    const limit = Math.min(Math.max(a.pageSize || 30, 1), 50);
                    const r = await callMod('artistAlbums', { id: a.id, page: pageNum, pagesize: limit, sort: 'hot', cookie: cookieOf(ctx) });
                    const d = discoverData(r);
                    const items = (Array.isArray(d) ? d : (d.info || [])).map(mapAlbum).filter(Boolean);
                    const total = Number(r.body && r.body.total) || items.length;
                    return page(items, total, pageNum * limit < total, pageNum);
                }

                case 'getSong':
                case 'songDetail': {
                    await ensureDevice();
                    // 宿主 getSong 只传 { id }（= hash）。上游没有按 hash 查详情的模块：
                    // 先查进程内元数据缓存（搜索 / 曲目列表经过 mapSong 时记下的），命中则零网络请求
                    const cached = songMetaCache.get(String(a.id || '').toLowerCase());
                    if (cached) return cached;
                    // 上游没有按 hash 查详情的模块；用搜索接口反查（title/artist 由调用方给）
                    const kw = [a.title, a.artist].filter(Boolean).join(' ') || a.keyword || '';
                    if (!kw) return null;
                    const r = await callMod('search', { keywords: kw, page: 1, pagesize: 5, type: 'song', cookie: cookieOf(ctx) });
                    const hash = String(a.id || '').toLowerCase();
                    const hit = ((r.body && r.body.data && r.body.data.lists) || []).find((s) => String(s.FileHash || '').toLowerCase() === hash);
                    return hit ? mapSong(hit) : null;
                }

                // ---- 用户曲库（M9.1）----

                case 'userPlaylists': {
                    // /v7/get_all_list：自建（type 0）+ 收藏（type 1）歌单一次分页返回；官方「我喜欢」（is_def 2）
                    // 由 likedSongs 单独展示，这里过滤掉。收藏副本有独立 listid，展示用来源歌单的全局 id
                    await ensureDevice();
                    const creds = (ctx && ctx.credentials) || {};
                    if (!creds.kugou_token) fail('AUTH_EXPIRED', '请先登录酷狗音乐');
                    const rows = [];
                    const seen = new Set();
                    const pageSize = Math.min(Math.max(a.pageSize || 30, 1), 100);
                    for (let p = 1; p <= 20; p++) {
                        const d = discoverData(await callMod('userPlaylist', { page: p, pagesize: pageSize, cookie: cookieOf(ctx) }));
                        const entries = d.info || d.lists || [];
                        for (const row of entries) {
                            const key = String(row.type ?? 0) + ':' + String(row.listid);
                            if (!seen.has(key)) { seen.add(key); rows.push(row); }
                        }
                        if (entries.length < pageSize) break;
                    }
                    const items = rows
                        .filter((r) => !(Number(r.type) === 0 && Number(r.is_def) === 2))
                        .map((r) => {
                            const pl = mapPlaylist(r);
                            // 收藏的歌单：ref 指回来源歌单（list_create_gid），这样从曲库点进去能播
                            if (Number(r.type) === 1 && (r.list_create_gid || r.parent_global_collection_id)) {
                                pl.ref = ref('PLAYLIST', r.list_create_gid || r.parent_global_collection_id);
                            }
                            pl.extensions = {
                                ...pl.extensions,
                                kgMine: Number(r.type) === 0 ? '1' : '0',
                                kgListId: String(r.listid),
                                ...(r.create_time ? { kgCreateTime: String(r.create_time) } : {}),
                                ...(r.update_time ? { kgUpdateTime: String(r.update_time) } : {}),
                            };
                            return pl;
                        })
                        .filter(Boolean);
                    return page(items, items.length, false, 1);
                }

                case 'likedSongs': {
                    // 「我喜欢」= is_def 2 的官方歌单，曲目走 playlist_track_all_new（同 Rhine library.mjs）
                    await ensureDevice();
                    const creds = (ctx && ctx.credentials) || {};
                    if (!creds.kugou_token) fail('AUTH_EXPIRED', '请先登录酷狗音乐');
                    const d = discoverData(await callMod('userPlaylist', { page: 1, pagesize: 100, cookie: cookieOf(ctx) }));
                    const fav = (d.info || []).find((r) => Number(r.type) === 0 && Number(r.is_def) === 2);
                    if (!fav) return page([], 0, false, a.page || 1);
                    const pageNum = a.page || 1;
                    const limit = Math.min(Math.max(a.pageSize || 50, 1), 100);
                    const t = discoverData(await callMod('playlistTrackAllNew', { listid: fav.listid, page: pageNum, pagesize: limit, cookie: cookieOf(ctx) }));
                    const songs = (t.info || t.songs || []).map(mapSong).filter(Boolean);
                    const total = Number(t.count) || songs.length;
                    return page(songs, total, pageNum * limit < total, pageNum);
                }

                case 'currentAccount': {
                    const creds = (ctx && ctx.credentials) || {};
                    if (!creds.kugou_token) return null;
                    await ensureDevice();
                    const r = await callMod('userDetail', { cookie: cookieOf(ctx) });
                    const code = Number(r.body && r.body.error_code || 0);
                    // token 失效：上游返回 20001 / 20018 / 20020 → 清凭据让上层重新登录
                    if (code === 20001 || code === 20018 || code === 20020) {
                        ctx.setCredential('kugou_token', '');
                        fail('AUTH_EXPIRED', '酷狗登录已失效，请重新扫码登录');
                    }
                    const acc = mapAccount(r.body);
                    if (!acc) ctx.setCredential('kugou_token', '');
                    // user_detail 不回 userid，用扫码时存的凭据补上（曲库页 user_playlist 要用）
                    if (acc && !acc.uid) acc.uid = String(creds.kugou_userid || '');
                    return acc;
                }

                case 'loginBegin': {
                    await ensureDevice();
                    const r = await callMod('loginQrKey', { cookie: cookieOf(ctx) });
                    const d = r.body && r.body.data;
                    const key = d && d.qrcode;
                    if (!key) fail('UPSTREAM', `获取登录二维码失败（${r.body && r.body.error_code}）`);
                    // 上游直接返回 qrcode_img（data URL）；没有就本地生成
                    let qrImage = d.qrcode_img || '';
                    if (!qrImage) {
                        const url = `https://h5.kugou.com/apps/loginQRCode/html/index.html?qrcode=${key}`;
                        qrImage = await qrcode.toDataURL(url, { margin: 1, width: 320 });
                    }
                    return { qrUrl: '', qrImage, key, expiresInMs: 3 * 60 * 1000 };
                }

                case 'loginPoll': {
                    await ensureDevice();
                    if (!a.key) fail('INVALID_ARGUMENT', 'loginPoll 需要 key');
                    const r = await callMod('loginQrCheck', { key: a.key, cookie: cookieOf(ctx) });
                    const d = (r.body && r.body.data) || {};
                    // 酷狗：0 过期 / 1 待扫码 / 2 待确认 / 4 成功
                    if (Number(d.status) === 4) {
                        if (!d.token) fail('AUTH_EXPIRED', '扫码成功但未拿到 token');
                        ctx.setCredential('kugou_token', String(d.token));
                        ctx.setCredential('kugou_userid', String(d.userid || ''));
                        try {
                            const acc = mapAccount((await callMod('userDetail', { cookie: cookieOf(ctx) })).body);
                            if (acc) return acc;
                        } catch (e) {
                            logWarn('user_detail 失败', (e && e.message) || '');
                        }
                        return { uid: String(d.userid || ''), nickname: '已登录', avatarUrl: null, isVip: false };
                    }
                    if (Number(d.status) === 2) return { pending: 'scanned', message: '已扫码，请在手机上确认' };
                    if (Number(d.status) === 1) return { pending: 'waiting', message: '等待扫码' };
                    if (Number(d.status) === 0) return { pending: 'expired', message: '二维码已过期' };
                    fail('UPSTREAM', `扫码状态异常（status=${d.status}）`);
                }

                case 'logout': {
                    ctx.setCredential('kugou_token', '');
                    ctx.setCredential('kugou_userid', '');
                    return { ok: true };
                }

                default:
                    fail('UNSUPPORTED', `酷狗插件不支持: ${op}`);
            }
        },
    };
};
