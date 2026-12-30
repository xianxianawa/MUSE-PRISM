'use strict';
// MUSE QQ 音乐插件：直接调用 @yakult-green-tea/qq-music-api 3.4.0 的 service / handler 层
// （不起 Koa，不占端口；所有请求由手机上的 Node 直连 QQ 音乐接口）。
//
// 协议见 plugins/README.md。凭据：ctx.credentials.qqmusic_session（opaque token，session 本体在
// <pluginDir>/state/auth-sessions.json，由库自己读写）。扫码状态码与网易云一致：800/801/802/803。

const path = require('node:path');
const fs = require('node:fs');

// 构建后所有依赖都打进 plugin.cjs；但 esbuild 对 require(...) 动态路径不分析，
// 所以这里用字面量路径逐个 require（和 netease-shim.js 同一思路）。
const qq = require('@yakult-green-tea/qq-music-api/dist/src/services/auth/nodeLoginService.js');
const { searchResult, searchTypeOf } = require('@yakult-green-tea/qq-music-api/dist/src/services/search/search.js');
const { searchSuggestionsResult } = require('@yakult-green-tea/qq-music-api/dist/src/services/search/suggest.js');
const { getLyricOperation } = require('@yakult-green-tea/qq-music-api/dist/src/routes/operations/getLyric.js');
const { createGetMusicPlay } = require('@yakult-green-tea/qq-music-api/dist/src/routes/operations/getMusicPlay.js');
const { getSongInfo } = require('@yakult-green-tea/qq-music-api/dist/src/routes/operations/getSongInfo.js');
const { setLegacyHttpTransport } = require('@yakult-green-tea/qq-music-api/dist/src/services/httpTransport.js');
const { createAxiosLegacyTransport } = require('@yakult-green-tea/qq-music-api/dist/src/node/request.js');
const { userInfo, _guid } = require('@yakult-green-tea/qq-music-api/dist/src/config/index.js');
const { loginStatus } = require('@yakult-green-tea/qq-music-api/dist/src/routes/operations/loginStatus.js');
// 发现页：歌单分类 / 分类歌单 / 新歌 / 新碟 / 排行榜，全部匿名可读（库注释："公开内容，一律匿名读"）
const catalog = require('@yakult-green-tea/qq-music-api/dist/src/services/recommend/catalog.js');
const { recommendPlaylistsResult, recommendPlaylistsLimitOf } = require('@yakult-green-tea/qq-music-api/dist/src/services/recommend/recommendPlaylists.js');
// 合集详情：歌单走匿名 CGI（code 10 / 隐私拒绝时带凭据重读），专辑走 v8 专辑接口
const songListDetail = require('@yakult-green-tea/qq-music-api/dist/src/services/songLists/songListDetail.js').default;
const getAlbumInfo = require('@yakult-green-tea/qq-music-api/dist/src/services/album/getAlbumInfo.js').default;
// 歌手页：资料 / 歌曲走 singers catalog（匿名 musicu，和发现页同一套 okResult），
// 专辑走 routes/operations/getSingerAlbum（u_common 的 GetAlbumList，回包原样透传）
const { singerDetailResult, singerSongsResult } = require('@yakult-green-tea/qq-music-api/dist/src/services/singers/catalog.js');
const { getSingerAlbum } = require('@yakult-green-tea/qq-music-api/dist/src/routes/operations/getSingerAlbum.js');

const PROVIDER = 'qqmusic';
const QQ_HOSTS = ['.qq.com', '.qqmusic.qq.com', '.tc.qq.com', '.qqmusic.tc.qq.com', '.stream.qqmusic.qq.com'];

let service = null;
let stateDir = null;

function ref(kind, id) {
    return { providerId: PROVIDER, kind, id: String(id) };
}

function fail(code, message, extra) {
    const e = new Error(message || code);
    e.code = code;
    Object.assign(e, extra || {});
    throw e;
}

// ---- 状态持久化（登录 session、设备指纹）----
// 库要求同步 load()/save()；文件放 <pluginDir>/state/，和设备指纹同目录。
// 这是宿主私有目录，不是 CredentialStore，所以 MUSIC_U 那套脱敏不适用；但 token 本身是
// opaque 查找键，没有 musickey 不会泄露凭据。

function statePath(name) {
    return path.join(stateDir, name);
}

function makeAuthSessionRepository() {
    const file = statePath('auth-sessions.json');
    return {
        kind: 'muse-file',
        load() {
            try {
                return JSON.parse(fs.readFileSync(file, 'utf8'));
            } catch {
                return [];
            }
        },
        save(sessions) {
            try {
                fs.mkdirSync(stateDir, { recursive: true });
                fs.writeFileSync(file, JSON.stringify(sessions), 'utf8');
            } catch (e) {
                logWarn('auth-sessions.json 写入失败', e.message);
            }
        },
    };
}

let _log = () => {};
function logWarn(...args) { try { _log('[qqmusic] ' + args.join(' ')); } catch { /* ignore */ } }

/** 和 startQQMusicApi 一样初始化，但不起服务器 */
function ensureService(host) {
    if (service) return service;
    stateDir = path.join(host.pluginDir, 'state');
    fs.mkdirSync(stateDir, { recursive: true });
    service = qq.createNodeQrLoginService({
        deviceStatePath: statePath('device.json'),
        // 上游 createNodeQrLoginService 读的是 options.sessionRepository（不是 authSessionRepository）；
        // 之前 key 写错导致一直用内存仓库，重启后会话全丢 → 掉登录
        sessionRepository: makeAuthSessionRepository(),
        onAuthEvent: (ev) => { if (ev.level !== 'debug') logWarn(ev.event, ev.details ? JSON.stringify(ev.details) : ''); },
        onLoginFailure: (f) => {
            // 真机排障：TypeError 一类本地错误的上游 code 全是 undefined，只看 stage 定位不到，
            // 把错误 stack 带出来（不含凭证）
            logWarn('login-failure', f.stage, f.channel || '', f.state || '', f.error && f.error.stack ? String(f.error.stack).split('\n').slice(0, 4).join(' | ') : '');
        },
    });
    return service;
}

/** 当前 session token（登录后由 checkQr 803 写入 ctx） */
function tokenOf(ctx) {
    return (ctx.credentials && ctx.credentials.qqmusic_session) || undefined;
}

/** 构造 handler 需要的最小 request（绕过 Koa；字段见 controllers/operation.js） */
function fakeReq(svc, ctx, query = {}, params = {}, body) {
    const token = tokenOf(ctx);
    return {
        runtime: 'node',
        method: body === undefined ? 'GET' : 'POST',
        params,
        query: (k) => query[k],
        queryRaw: (k) => query[k],
        body: async () => body,
        get contentType() { return body === undefined ? undefined : 'application/json'; },
        get token() { return token; },
        get tokenSource() { return token ? 'header' : undefined; },
        get fetchSite() { return undefined; },
        service: async () => svc,
        unverifiedWritesEnabled: false,
    };
}

// ---- 归一化 ----

function mapSong(s) {
    const singers = (s.singer || []).map((x) => ({ id: String(x.mid || x.id), name: x.name || '' }));
    // 搜索结果 / 歌单曲目：song 有 mid / name / album{mid,pmid,name}
    // 专辑曲目（getAlbumInfo 的 data.list[]）：songmid / songname / 同级的 albummid / albumname
    const album = s.album || ((s.albummid || s.albumname) ? { mid: s.albummid, name: s.albumname, pmid: s.albumpmid } : {});
    const pay = s.pay || {};
    const f = s.file || {};
    return {
        ref: ref('SONG', s.mid || s.songmid),
        title: s.name || s.title || s.songname || '',
        artist: singers.map((x) => x.name).join(' / '),
        artists: singers,
        albumId: album.mid ? String(album.mid) : null,
        album: album.name || album.title || null,
        coverUrl: album.pmid ? `https://y.qq.com/music/photo_new/T002R300x300M000${album.pmid}.jpg` : (album.mid ? `https://y.qq.com/music/photo_new/T002R300x300M000${album.mid}.jpg` : null),
        durationMs: s.interval ? Number(s.interval) * 1000 : (s.duration ? Number(s.duration) : null),
        releaseDate: album.time_public || null,
        isPreview: false,
        extensions: {
            ...(s.id != null ? { qqSongId: String(s.id) } : {}),
            ...(s.songid != null ? { qqSongId: String(s.songid) } : {}),
            ...(s.albumid != null ? { qqAlbumId: String(s.albumid) } : {}),
            ...(pay.pay_play != null ? { qqPayPlay: String(pay.pay_play) } : {}),
            ...((f.size_flac || s.sizeflac) ? { qqHasFlac: '1' } : {}),
            ...((f.size_320mp3 || f.size_320 || s.size320) ? { qqHas320: '1' } : {}),
            ...(s.action && s.action.switch != null ? { qqActionSwitch: String(s.action.switch) } : {}),
        },
    };
}

function mapAlbum(al) {
    // 搜索结果：albummid / singer(字符串) / pic / song_num / publish_date
    // 新碟（newAlbums）：mid / singers[] / publishDate / trackCount
    // 专辑详情（getAlbumInfo 的 data）：mid / singername+singermid / aDate / total_song_num / desc / list[]
    // 歌手专辑（GetAlbumList 的 albumList[]）：albumMid / albumName / pmid / singerName(字符串) / publishDate / totalNum
    const singersRaw = al.singer ?? al.singers ?? al.singerName ?? (al.singername ? [{ mid: al.singermid, name: al.singername }] : []);
    const singers = typeof singersRaw === 'string'
        ? [{ id: String(al.singer_id || al.singerMid || ''), name: singersRaw }]
        : (singersRaw || []).map((x) => ({ id: String(x.mid || x.id || ''), name: x.name || '' }));
    const coverMid = al.pmid || al.albummid || al.albumMid || al.mid;
    return {
        ref: ref('ALBUM', al.albummid || al.albumMid || al.mid),
        title: al.name || al.title || al.albumName || '',
        artist: singers.map((x) => x.name).join(' / '),
        artists: singers,
        coverUrl: al.pic || al.cover || (coverMid ? `https://y.gtimg.cn/music/photo_new/T002R300x300M000${coverMid}.jpg` : null),
        releaseDate: al.publish_date || al.publishDate || al.time_public || al.aDate || null,
        trackCount: al.song_num ?? al.size ?? al.trackCount ?? al.total_song_num ?? al.totalNum ?? al.cur_song_num ?? null,
        description: (al.desc && String(al.desc).trim()) || null,
        extensions: {
            ...(al.company ? { qqCompany: String(al.company) } : {}),
            ...(al.lan ? { qqLanguage: String(al.lan) } : {}),
            ...(al.genre ? { qqGenre: String(al.genre) } : {}),
            ...(al.albumType ? { qqAlbumType: String(al.albumType) } : {}),
        },
    };
}

/** 歌手资料（singerDetailResult 的 body.singer）：mid / name / pic / desc / wiki / birthday */
function mapArtist(s) {
    if (!s || !s.mid) return null;
    return {
        ref: ref('ARTIST', s.mid),
        title: s.name || '',
        coverUrl: coverUrl(s.pic),
        extensions: {
            ...(s.id != null ? { qqSingerId: String(s.id) } : {}),
            ...(s.desc ? { qqDesc: String(s.desc) } : {}),
            ...(s.birthday ? { qqBirthday: String(s.birthday) } : {}),
            ...(s.foreignName ? { qqForeignName: String(s.foreignName) } : {}),
        },
    };
}

function mapSinger(s) {
    return {
        ref: ref('ARTIST', s.singerMID || s.singerMid || s.mid),
        title: s.singerName || s.name || s.title || '',
        coverUrl: coverUrl(s.singerPic),
        extensions: {
            ...(s.songNum != null ? { qqSongNum: String(s.songNum) } : {}),
            ...(s.albumNum != null ? { qqAlbumNum: String(s.albumNum) } : {}),
            ...(s.id != null ? { qqSingerId: String(s.id) } : {}),
        },
    };
}

/** 封面 URL：上游给的是 http://y.gtimg.cn/…，App 默认禁明文，升级成 https（CDN 支持） */
function coverUrl(u) {
    if (!u) return null;
    const s = String(u);
    return s.startsWith('http://') ? `https://${s.slice(7)}` : s;
}

function mapPlaylist(p) {
    return {
        ref: ref('PLAYLIST', p.dissid || p.tid || p.disstid),
        title: p.dissname || p.title || p.name || '',
        owner: p.nickname || (p.creator && (p.creator.name || p.creator.nick)) || null,
        coverUrl: coverUrl(p.logo || p.disspic || p.picurl || p.imgurl),
        trackCount: p.songnum ?? p.total_song_num ?? null,
        // 歌单详情（cdlist[0]）才有简介；目录条目可能带 desc
        description: (p.desc && String(p.desc).replace(/<br\s*\/?>/gi, '\n').trim()) || null,
        extensions: {
            ...(p.listennum != null ? { qqListenNum: String(p.listennum) } : {}),
            ...(p.visitnum != null ? { qqVisitNum: String(p.visitnum) } : {}),
            ...(p.play_cnt != null ? { qqPlayCount: String(p.play_cnt) } : {}),
        },
    };
}

/** searchCatalog 的条目按 type 转成统一形状 */
function mapSearchItem(type, item) {
    if (type === 'song') return mapSong(item);
    if (type === 'album') return mapAlbum(item);
    if (type === 'singer') return mapSinger(item);
    if (type === 'playlist') return mapPlaylist(item);
    return null;
}

function page(items, total, more, page_ = 1, pageSize = 30) {
    return { items, rawCount: items.length, total: total ?? null, more: !!more, page: page_ };
}

/**
 * 读歌单详情（cdlist[0]）。匿名 CGI 对算法歌单（百万收藏、歌手漫游……）只回 code 10，
 * 隐私歌单回 subcode 4000 —— 这两种情况上游 service 会用带凭据的接口重读，所以要传
 * readWithCredential（已登录时）。和 routes/operations/getSongListDetail.js 的逻辑一致。
 */
async function readPlaylistDetail(disstid, host, ctx) {
    const token = tokenOf(ctx);
    const r = await songListDetail({
        method: 'get',
        params: { disstid },
        option: {},
        ...(token ? { readWithCredential: async (id) => (await ensureService(host)).getAuthenticatedSongListDetail(token, id) } : {}),
    });
    if (r.status !== 200) fail('UPSTREAM', `读取歌单失败（${r.status}）`);
    const resp = (r.body || {}).response || {};
    const d = Array.isArray(resp.cdlist) ? resp.cdlist[0] : null;
    if (!d || typeof d.dissname !== 'string' || !d.dissname.trim()) return null;
    return d;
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

function mergeTranslation(lines, tLrc) {
    const trans = parseLrc(tLrc);
    if (!trans.length) return lines;
    return lines.map((ln) => {
        const t = trans.find((x) => Math.abs(x.startMs - ln.startMs) <= 80);
        return t ? { ...ln, translation: t.text } : ln;
    });
}

function mapLyrics(body) {
    if (!body) return null;
    const resp = body.response || body;
    const lyric = resp.lyric || '';
    const trans = resp.trans || '';
    if (!lyric) return { source: PROVIDER, timing: 'NONE', lines: [] };
    let lines = parseLrc(lyric);
    if (!lines.length) return { source: PROVIDER, timing: 'NONE', lines: [], plainText: lyric };
    lines = mergeTranslation(lines, trans);
    return { source: PROVIDER, timing: 'LINE', lines };
}

// ---- 播放 ----

/** QQ 的 quality 字串 → tier */
const QUALITY_TIER = { '128': 'STANDARD', '192': 'HQ', '320': 'HQ', m4a: 'HQ', flac: 'LOSSLESS', hires: 'HIRES', ai: 'LOSSLESS' };
const QUALITY_FORMAT = { '128': 'mp3', '192': 'mp3', '320': 'mp3', m4a: 'mp4', flac: 'flac', hires: 'flac', ai: 'flac' };

function isAlternativeUrl(url) {
    if (!url) return false;
    try {
        const host = new URL(url).hostname;
        return !QQ_HOSTS.some((h) => host.endsWith(h) || host === h.slice(1));
    } catch {
        return false;
    }
}

/** 从 vkey URL 路径推断音质（M500=128, M800=320, C400=flac 之类） */
function tierFromUrl(url) {
    const m = /\/([A-Z]\d{3})[A-Z0-9]+\.(mp3|flac|m4a|ogg)(?:\?|$)/i.exec(url || '');
    if (!m) return null;
    const prefix = m[1].toUpperCase();
    if (prefix.startsWith('C4') || m[2].toLowerCase() === 'flac') return 'LOSSLESS';
    if (prefix.startsWith('M8') || prefix.startsWith('M7')) return 'HQ';
    if (prefix.startsWith('O6')) return 'HQ';
    if (prefix.startsWith('F0')) return 'LOSSLESS';
    return 'STANDARD';
}

function formatFromUrl(url) {
    return (/\.(mp3|flac|m4a|aac|ogg)(?:\?|$)/i.exec(url || '') || [])[1]?.toLowerCase() || 'mp3';
}

// ---- 账号 ----

function mapAccount(detail) {
    if (!detail) return null;
    const d = detail.data || detail;
    // loginStatus / userDetail 的形状不同，都兜一下。
    // getLoginStatus 实际返回 { data: { profile: { musicid, str_musicid, info: { nick, logo } } } }
    // （昵称在 profile.info 里，uin 是 profile.musicid），之前少兜了这一层导致解析成 null → 误清凭据 → 掉登录
    const profile = d.profile || d.creator || d;
    const info = (profile && profile.info) || profile;
    const nick = info.nick || info.nickname || info.name || '';
    const uin = profile.musicid || profile.str_musicid || info.uin || info.uin_str || info.mid || info.id;
    if (!uin && !nick) return null;
    return {
        uid: String(uin ?? ''),
        nickname: nick,
        avatarUrl: info.logo || info.headpic || info.avatarUrl || info.head_pic || info.pic || null,
        isVip: !!(d.vip !== undefined ? d.vip : (profile.vip || info.vip || info.isVip || info.is_vip)),
    };
}

// ---- 入口 ----

module.exports = function create(host) {
    _log = host.log || (() => {});
    // 上游所有走 y_common 的 service（搜索 / 歌单详情 / 专辑详情……）都要先有 HTTP transport；
    // 之前只在 ensureService 里注册，匿名 op（discoverPage / getPlaylist）没触发登录服务就会报
    // "Legacy QQ HTTP transport is not registered"。这里注册一次，幂等。
    setLegacyHttpTransport(createAxiosLegacyTransport());

    return {
        async dispatchNative(op, args, ctx) {
            const a = args || {};
            switch (op) {
                case 'ping':
                    return { pong: true, plugin: 'qqmusic', version: host.manifest.version, api: '3.4.0' };

                case 'search': {
                    const svc = ensureService(host);
                    const limit = a.pageSize || 30;
                    const pageNum = a.page || 1;
                    const r = await searchResult({ keyword: a.keyword, type: 'song', page: pageNum, limit }, await sessionOf(svc, ctx));
                    if (r.status !== 200) fail('UPSTREAM', `搜索失败（${r.status}）`);
                    const b = r.body || {};
                    const items = (b.items || []).map(mapSong).filter(Boolean);
                    return page(items, b.total, b.more, pageNum, limit);
                }
                case 'searchAlbums':
                case 'searchArtists':
                case 'searchPlaylists': {
                    const svc = ensureService(host);
                    const type = { searchAlbums: 'album', searchArtists: 'singer', searchPlaylists: 'playlist' }[op];
                    const limit = a.pageSize || 30;
                    const r = await searchResult({ keyword: a.keyword, type, page: a.page || 1, limit }, await sessionOf(svc, ctx));
                    if (r.status !== 200) fail('UPSTREAM', `搜索失败（${r.status}）`);
                    const b = r.body || {};
                    const items = (b.items || []).map((x) => mapSearchItem(type, x)).filter(Boolean);
                    return page(items, b.total, b.more, a.page || 1, limit);
                }
                case 'searchSuggest': {
                    const r = await searchSuggestionsResult(a.keyword || '');
                    const b = r.body || {};
                    return (b.items || []).map((x) => (typeof x === 'string' ? x : x.keyword || x.title || '')).filter(Boolean);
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
                    const pageNum = a.page || 1;
                    const limit = a.pageSize || 20;
                    const body = (r) => {
                        if (r.status !== 200) fail('UPSTREAM', `读取失败（${r.status}）`);
                        return r.body || {};
                    };
                    if (a.id === 'personalized') {
                        // 匿名按热度推荐；登录后由库按账号推荐。上游一次给 limit 条，不分页
                        const r = await recommendPlaylistsResult(undefined, recommendPlaylistsLimitOf(limit));
                        const items = (body(r).playlists || []).map(mapPlaylist);
                        return page(items, items.length, false, pageNum, limit);
                    }
                    if (a.id === 'new-songs') {
                        // 新歌速递：上游按地区一次给一批、不分页，必须指定地区（1 内地 / 2 港台 / 3 欧美 / 4 韩国 / 5 日本）。
                        // 发现页只展示最新的几首，固定取内地
                        const r = await catalog.newSongsResult('1');
                        const items = (body(r).songs || []).map(mapSong);
                        return page(items, items.length, false, pageNum, limit);
                    }
                    if (a.id === 'new-albums') {
                        const offset = (pageNum - 1) * limit;
                        const r = await catalog.newAlbumsResult({ area: '1', offset, limit });
                        const b = body(r);
                        const items = (b.albums || []).map(mapAlbum);
                        return page(items, b.total, b.more, pageNum, limit);
                    }
                    if (a.id === 'toplist') {
                        // 每个榜单映射成一个 Playlist 卡（ref.id = 榜 id），点开走 playlistSongs
                        const r = await catalog.toplistsResult();
                        const b = body(r);
                        const items = (b.groups || []).flatMap((g) => g.toplists || []).map((t) => ({
                            ref: ref('PLAYLIST', `top:${t.id}`),
                            title: t.title || '',
                            owner: (t.preview || []).slice(0, 3).map((p) => p.title).join(' / ') || null,
                            coverUrl: coverUrl(t.cover),
                            trackCount: t.total ?? null,
                            extensions: {
                                qqToplist: String(t.id),
                                ...(t.period ? { qqPeriod: String(t.period) } : {}),
                                ...(t.listenNum != null ? { qqListenNum: String(t.listenNum) } : {}),
                            },
                        }));
                        return page(items, items.length, false, pageNum, limit);
                    }
                    fail('UNSUPPORTED', `未知发现分区: ${a.id}`);
                }

                case 'categories':
                    // 歌单分类：热门推荐组展开 + 其余组
                    {
                        const r = await catalog.playlistCategoriesResult();
                        const b = (r.body || {});
                        const flat = (b.groups || []).flatMap((g) => (g.categories || []).map((c) => ({ id: String(c.id), name: c.name })));
                        return [{ id: 'all', name: '全部' }, ...flat];
                    }

                case 'categorySongs': {
                    const pageNum = a.page || 1;
                    const limit = a.pageSize || 20;
                    if (!a.id || a.id === 'all') {
                        // "全部" = 推荐歌单
                        const r = await recommendPlaylistsResult(undefined, recommendPlaylistsLimitOf(limit));
                        const items = (r.body?.playlists || []).map(mapPlaylist);
                        return page(items, items.length, false, pageNum, limit);
                    }
                    const r = await catalog.categoryPlaylistsResult({ id: a.id, page: pageNum, limit });
                    if (r.status !== 200) fail('UPSTREAM', `读取分类歌单失败（${r.status}）`);
                    const b = r.body || {};
                    const items = (b.playlists || b.items || []).map(mapPlaylist);
                    return page(items, b.total, b.more, pageNum, limit);
                }

                case 'getPlaylist': {
                    if (!a.id) fail('INVALID_ARGUMENT', 'getPlaylist 需要 id');
                    // `top:<榜单id>`：榜单元数据在 toplistSongsResult 的 body.toplist 里（和 discoverPage 的榜卡一致）
                    const top = /^top:(\d+)$/.exec(String(a.id));
                    if (top) {
                        const r = await catalog.toplistSongsResult({ id: top[1], offset: 0, limit: 1 });
                        if (r.status !== 200) fail('UPSTREAM', `读取榜单失败（${r.status}）`);
                        const t = (r.body || {}).toplist;
                        if (!t) return null;
                        return {
                            ref: ref('PLAYLIST', `top:${t.id || top[1]}`),
                            title: t.title || '',
                            owner: null,
                            coverUrl: coverUrl(t.cover || t.headPic),
                            trackCount: t.total ?? null,
                            description: t.intro || t.desc || null,
                            releaseDate: t.updateTime ? String(t.updateTime).slice(0, 10) : null,
                            extensions: {
                                qqToplist: String(t.id || top[1]),
                                ...(t.period ? { qqPeriod: String(t.period) } : {}),
                                ...(t.listenNum != null ? { qqListenNum: String(t.listenNum) } : {}),
                            },
                        };
                    }
                    const d = await readPlaylistDetail(a.id, host, ctx);
                    return d ? mapPlaylist(d) : null;
                }

                case 'getAlbum': {
                    if (!a.id) fail('INVALID_ARGUMENT', 'getAlbum 需要 id');
                    const r = await getAlbumInfo({ method: 'get', params: { albummid: a.id }, options: {} });
                    if (r.status !== 200) fail('UPSTREAM', `读取专辑失败（${r.status}）`);
                    const resp = (r.body || {}).response || {};
                    if (Number(resp.code) !== 0 || !resp.data) return null;
                    return mapAlbum(Object.assign({}, resp.data, { mid: resp.data.mid || a.id }));
                }

                case 'albumSongs': {
                    if (!a.id) fail('INVALID_ARGUMENT', 'albumSongs 需要 id');
                    const r = await getAlbumInfo({ method: 'get', params: { albummid: a.id }, options: {} });
                    if (r.status !== 200) fail('UPSTREAM', `读取专辑失败（${r.status}）`);
                    const resp = (r.body || {}).response || {};
                    if (Number(resp.code) !== 0 || !resp.data) fail('UPSTREAM', '专辑不存在或无权读取');
                    const songs = (resp.data.list || []).map(mapSong).filter(Boolean);
                    const pageNum = a.page || 1;
                    const limit = a.pageSize || songs.length || 1;
                    const start = (pageNum - 1) * limit;
                    return page(songs.slice(start, start + limit), songs.length, start + limit < songs.length, pageNum, limit);
                }

                case 'getArtist': {
                    if (!a.id) fail('INVALID_ARGUMENT', 'getArtist 需要 id');
                    // SingerInfoInter.GetSingerDetail（匿名）。mid 不合法 / 歌手不存在都回 4xx
                    const r = await singerDetailResult(String(a.id));
                    if (r.status !== 200) fail('UPSTREAM', `歌手资料失败（${r.status}）`);
                    return mapArtist((r.body || {}).singer);
                }

                case 'artistSongs': {
                    // song_list_server.GetSingerSongList（匿名，按 begin/number 分页，上游 number 上限 30）
                    if (!a.id) fail('INVALID_ARGUMENT', 'artistSongs 需要 id');
                    const pageNum = a.page || 1;
                    const limit = a.pageSize || 30;
                    const offset = (pageNum - 1) * limit;
                    const r = await singerSongsResult({ mid: String(a.id), offset, limit });
                    if (r.status !== 200) fail('UPSTREAM', `歌手歌曲失败（${r.status}）`);
                    const b = r.body || {};
                    const items = (b.songs || []).map(mapSong).filter(Boolean);
                    return page(items, b.total, b.more ?? (offset + items.length < (b.total || 0)), pageNum, limit);
                }

                case 'artistAlbums': {
                    // AlbumListServer.GetAlbumList（匿名）：回包 response.singer.data.albumList[] + total
                    if (!a.id) fail('INVALID_ARGUMENT', 'artistAlbums 需要 id');
                    const pageNum = a.page || 1;
                    const limit = a.pageSize || 30;
                    // 上游 getSingerAlbum 的 begin 直接读 query.page（是偏移量不是页码），这里换算
                    const r = await getSingerAlbum(fakeReq(null, ctx, { singermid: String(a.id), page: (pageNum - 1) * limit, limit }));
                    if (r.status !== 200) fail('UPSTREAM', `歌手专辑失败（${r.status}）`);
                    const singer = ((r.body || {}).response || {}).singer || {};
                    if (Number(singer.code) !== 0) fail('UPSTREAM', `歌手专辑失败（${singer.code}）`);
                    const data = singer.data || {};
                    const items = (data.albumList || []).map(mapAlbum).filter(Boolean);
                    const total = Number(data.total) || items.length;
                    return page(items, total, pageNum * limit < total, pageNum, limit);
                }

                case 'playlistSongs': {
                    // 支持两种 id：真实歌单 disstid/tid；`top:<榜单id>` → 榜内歌曲
                    const pageNum = a.page || 1;
                    const limit = a.pageSize || 20;
                    const top = /^top:(\d+)$/.exec(String(a.id || ''));
                    if (top) {
                        const r = await catalog.toplistSongsResult({ id: top[1], offset: (pageNum - 1) * limit, limit });
                        if (r.status !== 200) fail('UPSTREAM', `读取榜单失败（${r.status}）`);
                        const b = r.body || {};
                        const items = (b.songs || []).map(mapSong);
                        return page(items, b.toplist?.total, pageNum * limit < (b.toplist?.total || 0), pageNum, limit);
                    }
                    // 真实歌单：匿名 CGI 一次返回全部曲目（实测 263 首一次到齐），本地分页
                    const d = await readPlaylistDetail(a.id, host, ctx);
                    if (!d) fail('NOT_FOUND', '歌单不存在或无权读取');
                    const songs = (d.songlist || []).map(mapSong).filter(Boolean);
                    const start = (pageNum - 1) * limit;
                    return page(songs.slice(start, start + limit), songs.length, start + limit < songs.length, pageNum, limit);
                }

                case 'resolvePlayback': {
                    const svc = ensureService(host);
                    const token = tokenOf(ctx);
                    const quality = a.qualityId || '128';
                    if (token) {
                        // 登录态：走库的鉴权播放，可拿 320 / flac / hires
                        const url = await svc.getMusicPlay(token, a.id, quality, a.mediaId);
                        if (url && typeof url === 'string' && url.startsWith('http')) {
                            return {
                                url,
                                format: formatFromUrl(url),
                                tier: QUALITY_TIER[quality] || tierFromUrl(url) || 'STANDARD',
                                qualityId: quality,
                                expiresAtMs: Date.now() + 60 * 60 * 1000,
                                isAlternative: false,
                            };
                        }
                        // 库返回 null：凭证被拒或无权限 → 清 token 让上层重新登录
                        ctx.setCredential('qqmusic_session', '');
                        fail('AUTH_EXPIRED', 'QQ 音乐登录已失效，请重新扫码登录');
                    }
                    // 匿名：走 CgiGetVkey（和库的 /getMusicPlay 匿名分支一样）
                    const handler = createGetMusicPlay(() => ({ uin: userInfo.uin || '0', guid: _guid ? `${_guid}` : '1429839143' }));
                    const r = await handler(fakeReq(svc, ctx, { songmid: a.id, quality: quality === 'best' ? 'best' : '128' }, {}));
                    const entry = r.body && r.body.data && r.body.data.playUrl && r.body.data.playUrl[a.id];
                    if (entry && entry.url) {
                        const ext = formatFromUrl(entry.url);
                        return {
                            url: entry.url,
                            format: ext,
                            tier: quality === 'best' ? 'STANDARD' : (tierFromUrl(entry.url) || 'STANDARD'),
                            qualityId: '128',
                            expiresAtMs: Date.now() + 60 * 60 * 1000,
                            isAlternative: isAlternativeUrl(entry.url),
                        };
                    }
                    if (entry && entry.restriction) {
                        // 匿名拿不到链接且上游明确说是权限问题（result 104003 = 需登录/付费）→ 引导登录
                        const codes = entry.restriction.codes || {};
                        if (codes.result === 104003 || /login|vip|pay|auth/i.test(entry.restriction.key || '')) {
                            fail('AUTH_EXPIRED', '这首歌需要登录 QQ 音乐后播放');
                        }
                        return null;
                    }
                    return null;
                }

                case 'getLyrics': {
                    const svc = ensureService(host);
                    const r = await getLyricOperation(fakeReq(svc, ctx, { songmid: a.id, isFormat: 'false', trans: a.withTranslation === false ? '0' : '1' }));
                    if (r.status !== 200) fail('UPSTREAM', `歌词失败（${r.status}）`);
                    return mapLyrics(r.body) || { source: PROVIDER, timing: 'NONE', lines: [] };
                }

                case 'getSong':
                case 'songDetail': {
                    const svc = ensureService(host);
                    const r = await getSongInfo(fakeReq(svc, ctx, {}, { songmid: a.id }));
                    if (r.status !== 200) fail('UPSTREAM', `歌曲详情失败（${r.status}）`);
                    const info = r.body && r.body.response && r.body.response.songinfo && r.body.response.songinfo.data && r.body.response.songinfo.data.track_info;
                    return info ? mapSong(info) : null;
                }

                case 'currentAccount': {
                    const token = tokenOf(ctx);
                    if (!token) return null;
                    const svc = ensureService(host);
                    const r = await loginStatus(fakeReq(svc, ctx));
                    const acc = mapAccount(r.body);
                    if (!acc) ctx.setCredential('qqmusic_session', '');
                    return acc;
                }

                // ---- 用户曲库（M9.1）----

                case 'userPlaylists': {
                    // service.getUserPlaylists(token, uid)：自建 + 收藏一次返回 v_playlist[]（bFinish=false 时可续读）
                    const token = tokenOf(ctx);
                    if (!token) fail('AUTH_EXPIRED', '请先登录 QQ 音乐');
                    const svc = ensureService(host);
                    const status = await loginStatus(fakeReq(svc, ctx));
                    const acc = mapAccount(status.body);
                    if (!acc || !acc.uid) fail('AUTH_EXPIRED', '读取 QQ 账号失败，请重新登录');
                    const data = await svc.getUserPlaylists(token, acc.uid);
                    const list = (data && Array.isArray(data.v_playlist) ? data.v_playlist : []).map(mapPlaylist).filter(Boolean);
                    // v_playlist 条目的 tid 才是歌单 id（dissid 在这个接口里是目录 id）
                    for (const p of list) {
                        const raw = (data.v_playlist || []).find((x) => String(x.tid) === String(p.ref.id) || String(x.dissid) === String(p.ref.id));
                        if (raw && raw.tid) p.ref = ref('PLAYLIST', String(raw.tid));
                    }
                    return page(list, list.length, false, 1);
                }

                case 'likedSongs': {
                    // service.getUserLikedSongs(token, offset, limit)：songlist[] + total_song_num（上限 100/页）
                    const token = tokenOf(ctx);
                    if (!token) fail('AUTH_EXPIRED', '请先登录 QQ 音乐');
                    const svc = ensureService(host);
                    const pageNum = a.page || 1;
                    const limit = Math.min(Math.max(a.pageSize || 50, 1), 100);
                    const data = await svc.getUserLikedSongs(token, (pageNum - 1) * limit, limit);
                    if (!data) fail('AUTH_EXPIRED', 'QQ 登录已失效，请重新登录');
                    const songs = (Array.isArray(data.songlist) ? data.songlist : []).map(mapSong).filter(Boolean);
                    const total = Number.isSafeInteger(data.total_song_num) ? data.total_song_num : songs.length;
                    return page(songs, total, data.hasmore === true || Number(data.hasmore) === 1 || pageNum * limit < total, pageNum);
                }

                case 'loginBegin': {
                    const svc = ensureService(host);
                    const key = await svc.createSession('qq');
                    const qrImage = await svc.createQr(key);
                    return { qrUrl: '', qrImage, key, expiresInMs: 3 * 60 * 1000 };
                }

                case 'loginPoll': {
                    const svc = ensureService(host);
                    if (!a.key) fail('INVALID_ARGUMENT', 'loginPoll 需要 key');
                    const result = await svc.checkQr(a.key, 2000);
                    if (result.code === 803) {
                        // cookie = "qqmusic_session=<token>"；token 由库的 resolver 签发并持久化到仓库
                        const m = /qqmusic_session=([^;]+)/.exec(result.cookie || '');
                        const token = m && m[1];
                        if (!token) fail('AUTH_EXPIRED', '扫码成功但未拿到会话 token');
                        ctx.setCredential('qqmusic_session', token);
                        const acc = mapAccount(await svc.getLoginStatus(token));
                        return acc || { uid: '', nickname: '已登录', avatarUrl: null, isVip: false };
                    }
                    if (result.code === 801) return { pending: 'waiting', message: result.message };
                    if (result.code === 802) return { pending: 'scanned', message: result.message };
                    if (result.code === 800) return { pending: 'expired', message: result.message };
                    fail('UPSTREAM', `扫码状态异常（code=${result.code}）${result.message ? '：' + result.message : ''}`);
                }

                case 'logout': {
                    const svc = ensureService(host);
                    try { await svc.logout(tokenOf(ctx)); } catch (e) { logWarn('logout:', e.message); }
                    ctx.setCredential('qqmusic_session', '');
                    return { ok: true };
                }

                default:
                    fail('UNSUPPORTED', `QQ 音乐插件不支持: ${op}`);
            }
        },
    };
};

/** 当前 ctx 凭据对应的 AuthSession（有则带凭证搜索，无则匿名） */
async function sessionOf(svc, ctx) {
    const token = tokenOf(ctx);
    if (!token) return null;
    try {
        return await svc.lookupSession(token);
    } catch {
        return null;
    }
}
