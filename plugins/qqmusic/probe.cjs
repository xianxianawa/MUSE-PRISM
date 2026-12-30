// 桌面探针：直接调 service 层，验证搜索 / 歌词 / 播放 URL 的真实返回结构
// 用法：node probe.cjs [search|lyric|play|qr]
const path = require('node:path');
const pkg = path.join(__dirname, 'node_modules', '@yakult-green-tea', 'qq-music-api', 'dist', 'src');
const { createNodeQrLoginService } = require(path.join(pkg, 'services/auth/nodeLoginService'));
const { searchResult } = require(path.join(pkg, 'services/search/search'));
const { setLegacyHttpTransport, getLegacyHttpTransport } = require(path.join(pkg, 'services/httpTransport'));
const { createAxiosLegacyTransport } = require(path.join(pkg, 'node/request'));
const { createGetMusicPlay } = require(path.join(pkg, 'routes/operations/getMusicPlay'));
const { getLyricOperation } = require(path.join(pkg, 'routes/operations/getLyric'));
const { userInfo, _guid } = require(path.join(pkg, 'config'));

// 和 controllers/musicPlayOperation.js 一样，给匿名分支提供 uin/guid
const musicPlay = createGetMusicPlay(() => ({ uin: userInfo.uin || '0', guid: _guid ? `${_guid}` : '1429839143' }));

/** 构造一个 handler 需要的最小 request 对象（绕过 Koa） */
const fakeReq = (params, query, svc) => ({
    runtime: 'node',
    method: 'GET',
    params,
    query: (k) => query[k],
    queryRaw: (k) => query[k],
    body: async () => undefined,
    get contentType() { return undefined; },
    get token() { return undefined; },
    service: async () => svc,
});

// 和 startQQMusicApi 一样的初始化，但不起服务器
setLegacyHttpTransport(createAxiosLegacyTransport());
const service = createNodeQrLoginService({
    deviceStatePath: null, // 只放内存
    sessionRepository: {
        kind: 'probe-memory',
        load() { return this._s || []; },
        save(s) { this._s = s; },
    },
});

const dump = (label, v) => {
    const s = JSON.stringify(v, null, 2);
    console.log(`=== ${label} ===`);
    console.log(s.length > 3000 ? s.slice(0, 3000) + '\n…(truncated)' : s);
};

(async () => {
    const cmd = process.argv[2] || 'search';
    if (cmd === 'rawalbum') {
        const r = await searchResult({ keyword: process.argv[3] || '叶惠美', type: 'album', page: 1, limit: 2 }, null);
        dump('album raw[0]', r.body?.items?.[0]);
    } else if (cmd === 'rawplaylist') {
        const r = await searchResult({ keyword: process.argv[3] || '华语经典', type: 'playlist', page: 1, limit: 2 }, null);
        dump('playlist raw[0]', r.body?.items?.[0]);
    } else if (cmd === 'rawsinger') {
        const r = await searchResult({ keyword: process.argv[3] || '周杰伦', type: 'singer', page: 1, limit: 2 }, null);
        dump('singer raw[0]', r.body?.items?.[0]);
    } else if (cmd === 'search') {
        const r = await searchResult({ keyword: process.argv[3] || '周杰伦 晴天', type: 'song', page: 1, limit: 5 }, null);
        dump('search status/headers', { status: r.status, headers: r.headers });
        const b = r.body;
        dump('search body 顶层 keys', Object.keys(b || {}));
        dump('total/more/items.length', { total: b.total, more: b.more, n: b.items?.length });
        dump('第一首（完整）', b.items?.[0]);
        dump('各首 pay/mid/name', (b.items || []).map((s) => ({ mid: s.mid, name: s.name, singer: s.singer?.[0]?.name, pay_play: s.pay?.pay_play, interval: s.interval })));
    } else if (cmd === 'lyric') {
        const r = await getLyricOperation(fakeReq({}, { songmid: process.argv[3] || '004OvpGV2ZMcdl', isFormat: 'false', trans: '1' }, service));
        dump('lyric', r.body);
    } else if (cmd === 'play') {
        const r = await musicPlay(fakeReq({}, { songmid: process.argv[3] || '004OvpGV2ZMcdl', quality: process.argv[4] || '128' }, service));
        dump('getMusicPlay(anonymous)', r.body);
    } else if (cmd === 'qr') {
        const key = await service.createSession('qq');
        const img = await service.createQr(key);
        console.log('key=', key);
        console.log('imageUrl[:80]=', String(img).slice(0, 80));
        const c = await service.checkQr(key, 3000);
        dump('checkQr', c);
        service.closeQrSessions();
    }
})().catch((e) => { console.error('ERR', e); process.exit(1); });
