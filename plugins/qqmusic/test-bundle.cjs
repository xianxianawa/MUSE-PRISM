// 桌面验证打包产物：模拟 worker.cjs 的 create(host) + dispatchNative(op, args, ctx)
// 用法：node test-bundle.cjs [search|lyric|play|vip|qr|library|rank|collection|suggest|discover|categories]
// 登录态：`qr` 扫码后 session 存 .build/state/ + .test-credentials.json（都已 gitignore），下次直接复用
const path = require('node:path');
const fs = require('node:fs');
const os = require('node:os');

const tmp = path.join(__dirname, '.build', 'state');
fs.mkdirSync(tmp, { recursive: true });
const host = {
    pluginDir: tmp,
    manifest: { id: 'qqmusic', version: '1.0.0' },
    hostApiVersion: '1.0',
    log: (...a) => { if (process.env.VERBOSE) console.error('[log]', ...a); },
};
const credsPath = path.join(__dirname, '.test-credentials.json');
const creds = fs.existsSync(credsPath) ? JSON.parse(fs.readFileSync(credsPath, 'utf8')) : {};
const ctx = {
    credentials: creds,
    pluginDir: tmp,
    get(k) { return creds[k]; },
    setCredential(k, v) {
        creds[k] = v;
        fs.writeFileSync(credsPath, JSON.stringify(creds, null, 2));
    },
    log: host.log,
};
const factory = require(path.join(__dirname, '.build', 'plugin.cjs'));
const api = factory(host);

const dump = (label, v, max = 1800) => {
    const s = JSON.stringify(v, null, 2);
    console.log(`=== ${label} ===`);
    console.log(s.length > max ? s.slice(0, max) + '\n…' : s);
};

(async () => {
    const cmd = process.argv[2] || 'search';
    const t0 = Date.now();
    if (cmd === 'search') {
        const r = await api.dispatchNative('search', { keyword: process.argv[3] || '周杰伦', page: 1, pageSize: 5 }, ctx);
        dump('search', { total: r.total, more: r.more, n: r.items.length, first: r.items[0] });
    } else if (cmd === 'lyric') {
        const r = await api.dispatchNative('getLyrics', { id: process.argv[3] || '004OvpGV2ZMcdl' }, ctx);
        dump('lyrics', { timing: r.timing, n: r.lines.length, first3: r.lines.slice(0, 3) });
    } else if (cmd === 'play') {
        const r = await api.dispatchNative('resolvePlayback', { id: process.argv[3] || '004OvpGV2ZMcdl', qualityId: '128' }, ctx);
        dump('play', r && { ...r, url: r.url.slice(0, 100) + '…' });
    } else if (cmd === 'vip') {
        try {
            const r = await api.dispatchNative('resolvePlayback', { id: '0039MnYb0qxYhV', qualityId: '128' }, ctx);
            dump('vip(anon)', r);
        } catch (e) { dump('vip(anon) threw', { code: e.code, message: e.message }); }
    } else if (cmd === 'suggest') {
        const r = await api.dispatchNative('searchSuggest', { keyword: '晴天' }, ctx);
        dump('suggest', r);
    } else if (cmd === 'detail') {
        const r = await api.dispatchNative('songDetail', { id: process.argv[3] || '004OvpGV2ZMcdl' }, ctx);
        dump('detail', r);
    } else if (cmd === 'qr') {
        // 扫码登录：二维码存 %TEMP%/muse-qq-qr.png，轮询直到成功
        const b = await api.dispatchNative('loginBegin', {}, ctx);
        const img = b.qrImage.replace(/^data:image\/\w+;base64,/, '');
        const qrPath = path.join(os.tmpdir(), 'muse-qq-qr.png');
        fs.writeFileSync(qrPath, Buffer.from(img, 'base64'));
        console.log(`二维码已存: ${qrPath}  key=${b.key}`);
        let acc = null;
        for (let i = 0; i < 60; i++) {
            await new Promise((r) => setTimeout(r, 2000));
            const p = await api.dispatchNative('loginPoll', { key: b.key }, ctx);
            if (p && p.pending === 'expired') { console.error('\nERR 二维码已过期'); process.exit(1); }
            if (p && p.pending) { process.stdout.write(`\r  ${p.message || p.pending}   `); continue; }
            acc = p;
            break;
        }
        console.log('');
        if (!acc) { console.error('ERR 轮询超时'); process.exit(1); }
        dump('loginPoll', acc);
        dump('currentAccount', await api.dispatchNative('currentAccount', {}, ctx));
    } else if (cmd === 'library') {
        // M9.1 用户曲库：userPlaylists + likedSongs 两页（需先 `qr` 登录）
        const acc = await api.dispatchNative('currentAccount', {}, ctx);
        console.log(`=== currentAccount: ${acc && acc.nickname} uid=${acc && acc.uid}`);
        const pl = await api.dispatchNative('userPlaylists', {}, ctx);
        console.log(`=== userPlaylists: ${pl.items.length} 个`);
        for (const p of pl.items.slice(0, 8)) console.log(`    ${JSON.stringify({ title: p.title, id: p.ref.id, tracks: p.trackCount, owner: p.owner })}`);
        const s1 = await api.dispatchNative('likedSongs', { page: 1, pageSize: 5 }, ctx);
        console.log(`--- likedSongs 第1页: ${s1.items.length} 首, total=${s1.total}, more=${s1.more}`);
        s1.items[0] && console.log('    ' + JSON.stringify({ title: s1.items[0].title, artist: s1.items[0].artist, album: s1.items[0].album, id: s1.items[0].ref.id }));
        const s2 = await api.dispatchNative('likedSongs', { page: 2, pageSize: 5 }, ctx);
        console.log(`--- likedSongs 第2页: ${s2.items.length} 首, more=${s2.more}, first=${s2.items[0] && s2.items[0].title}`);
    } else if (cmd === 'albums') {
        const r = await api.dispatchNative('searchAlbums', { keyword: '叶惠美', page: 1, pageSize: 3 }, ctx);
        dump('albums', { n: r.items.length, first: r.items[0] });
    } else if (cmd === 'singers') {
        const r = await api.dispatchNative('searchArtists', { keyword: '周杰伦', page: 1, pageSize: 2 }, ctx);
        dump('singers', { n: r.items.length, first: r.items[0] });
    } else if (cmd === 'playlists') {
        const r = await api.dispatchNative('searchPlaylists', { keyword: '华语经典', page: 1, pageSize: 2 }, ctx);
        dump('playlists', { n: r.items.length, first: r.items[0] });
    } else if (cmd === 'discover') {
        const tabs = await api.dispatchNative('discover', {}, ctx);
        dump('discover tabs', tabs);
        for (const t of tabs) {
            const r = await api.dispatchNative('discoverPage', { id: t.id, page: 1, pageSize: 4 }, ctx);
            const first = r.items[0];
            console.log(`--- ${t.name}(${t.id}): ${r.items.length} 项, more=${r.more}, kind=${first && first.ref.kind}`);
            console.log('    ' + JSON.stringify(first && { title: first.title, artist: first.artist, owner: first.owner, cover: (first.coverUrl || '').slice(0, 60), tracks: first.trackCount }));
        }
        // 新碟第二页
        const p2 = await api.dispatchNative('discoverPage', { id: 'new-albums', page: 2, pageSize: 4 }, ctx);
        console.log(`--- 新碟 第2页: ${p2.items.length} 项, more=${p2.more}`);
        // 榜单第一首的点播链路
        const top = await api.dispatchNative('discoverPage', { id: 'toplist', page: 1, pageSize: 20 }, ctx);
        const songs = await api.dispatchNative('playlistSongs', { id: top.items[0].ref.id, page: 1, pageSize: 3 }, ctx);
        console.log(`--- ${top.items[0].title} 榜内: ${songs.items.length} 首, more=${songs.more}, first=${songs.items[0] && songs.items[0].title}`);
    } else if (cmd === 'categories') {
        const cats = await api.dispatchNative('categories', {}, ctx);
        console.log(`=== categories: ${cats.length} 个, 前6: ${cats.slice(0, 6).map((c) => c.name).join(' / ')}`);
        const r = await api.dispatchNative('categorySongs', { id: cats[3].id, page: 1, pageSize: 3 }, ctx);
        console.log(`--- categorySongs(${cats[3].name}): ${r.items.length} 项, more=${r.more}, first=${r.items[0] && r.items[0].title}`);
    } else if (cmd === 'collection') {
        // M9.3 合集详情：推荐歌单第 1 个 → getPlaylist + playlistSongs；新碟第 1 张 → getAlbum + albumSongs
        const pl = await api.dispatchNative('discoverPage', { id: 'personalized', page: 1, pageSize: 2 }, ctx);
        const p = pl.items.find((x) => !/^top:/.test(String(x.ref.id))) || pl.items[0];
        const meta = await api.dispatchNative('getPlaylist', { id: p.ref.id }, ctx);
        console.log(`=== getPlaylist(${p.ref.id}): ${meta && meta.title} | owner=${meta && meta.owner} | tracks=${meta && meta.trackCount} | desc=${meta && meta.description && meta.description.slice(0, 60)}…`);
        const s1 = await api.dispatchNative('playlistSongs', { id: p.ref.id, page: 1, pageSize: 5 }, ctx);
        console.log(`--- playlistSongs 第1页: ${s1.items.length} 首, total=${s1.total}, more=${s1.more}`);
        s1.items[0] && console.log('    ' + JSON.stringify({ title: s1.items[0].title, artist: s1.items[0].artist, album: s1.items[0].album, id: s1.items[0].ref.id, dur: s1.items[0].durationMs }));
        const s2 = await api.dispatchNative('playlistSongs', { id: p.ref.id, page: 2, pageSize: 5 }, ctx);
        console.log(`--- playlistSongs 第2页: ${s2.items.length} 首, more=${s2.more}, first=${s2.items[0] && s2.items[0].title}`);
        const alb = await api.dispatchNative('discoverPage', { id: 'new-albums', page: 1, pageSize: 1 }, ctx);
        const a = alb.items[0];
        const am = await api.dispatchNative('getAlbum', { id: a.ref.id }, ctx);
        console.log(`=== getAlbum(${a.ref.id}): ${am && am.title} | artist=${am && am.artist} | tracks=${am && am.trackCount} | date=${am && am.releaseDate} | desc=${am && am.description && am.description.slice(0, 40)}…`);
        const as = await api.dispatchNative('albumSongs', { id: a.ref.id, page: 1, pageSize: 100 }, ctx);
        console.log(`--- albumSongs: ${as.items.length} 首, total=${as.total}, more=${as.more}`);
        as.items[0] && console.log('    ' + JSON.stringify({ title: as.items[0].title, artist: as.items[0].artist, album: as.items[0].album, id: as.items[0].ref.id, dur: as.items[0].durationMs, cover: (as.items[0].coverUrl || '').slice(0, 50) }));
    } else if (cmd === 'rank') {
        // 排行榜第 1 个 → getPlaylist（top: 前缀）+ playlistSongs 两页
        const tl = await api.dispatchNative('discoverPage', { id: 'toplist', page: 1, pageSize: 2 }, ctx);
        const t = tl.items[0];
        const meta = await api.dispatchNative('getPlaylist', { id: t.ref.id }, ctx);
        console.log(`=== getPlaylist(${t.ref.id}): ${meta && meta.title} | tracks=${meta && meta.trackCount} | cover=${meta && meta.coverUrl && meta.coverUrl.slice(0, 50)} | period=${meta && meta.extensions && meta.extensions.qqPeriod}`);
        const s1 = await api.dispatchNative('playlistSongs', { id: t.ref.id, page: 1, pageSize: 5 }, ctx);
        console.log(`--- playlistSongs 第1页: ${s1.items.length} 首, total=${s1.total}, more=${s1.more}`);
        s1.items[0] && console.log('    ' + JSON.stringify({ title: s1.items[0].title, artist: s1.items[0].artist, id: s1.items[0].ref.id }));
        const s2 = await api.dispatchNative('playlistSongs', { id: t.ref.id, page: 2, pageSize: 5 }, ctx);
        console.log(`--- playlistSongs 第2页: ${s2.items.length} 首, more=${s2.more}, first=${s2.items[0] && s2.items[0].title}`);
    }
    console.log(`(${Date.now() - t0}ms)`);
    process.exit(0); // MQTT 监听会挂住事件循环
})().catch((e) => { console.error('ERR', e.code || '', e.message); if (process.env.VERBOSE) console.error(e.stack); process.exit(1); });
