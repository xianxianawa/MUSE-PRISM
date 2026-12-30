// 桌面测试 harness：在电脑 Node 上直接跑 plugin.js，验证网易云 API 真实可用性。
// 用法：node plugins/netease/test-desktop.mjs [search|lyrics|resolve|qr]
'use strict';

const path = require('path');
const os = require('os');
const fs = require('fs');

// 模拟 worker 的 tmpdir 处理（Android 上 /tmp 不可写，这里桌面无所谓但保持一致）
const tmp = path.join(os.tmpdir(), 'muse-netease-test');
fs.mkdirSync(tmp, { recursive: true });
os.tmpdir = () => tmp;
for (const n of ['anonymous_token', 'xeapi_public_key']) {
    const f = path.join(tmp, n);
    if (!fs.existsSync(f)) fs.writeFileSync(f, '', 'utf-8');
}

const bundle = process.argv[2] === 'bundle';
const pluginPath = bundle ? path.join(__dirname, '.build', 'plugin.cjs') : path.join(__dirname, 'plugin.js');
const manifest = JSON.parse(fs.readFileSync(path.join(__dirname, 'plugin.json'), 'utf8'));

const credsPath = path.join(__dirname, '.test-credentials.json');
const savedCreds = fs.existsSync(credsPath) ? JSON.parse(fs.readFileSync(credsPath, 'utf8')) : {};
const creds = { ...savedCreds };

const ctx = {
    pluginDir: __dirname,
    manifest,
    hostApiVersion: '1.0',
    log: (...a) => console.error('[log]', ...a),
    credentials: creds,
    getCredential: (k) => creds[k],
    setCredential: (k, v) => {
        creds[k] = v;
        if (/^MUSIC_U$/.test(k)) {
            fs.writeFileSync(credsPath, JSON.stringify(creds, null, 2));
            console.error('[creds] saved MUSIC_U to .test-credentials.json');
        }
    },
};

console.error(`加载 ${bundle ? 'bundle' : '源码'}: ${pluginPath}`);
const create = require(pluginPath);
const plugin = create(ctx);

const cmd = process.argv[2] || 'search';
const arg = process.argv[3] || '周杰伦';

async function main() {
    const t0 = Date.now();
    let r;
    switch (cmd) {
        case 'bundle':
        case 'search':
            r = await plugin.dispatchNative('search', { keyword: arg, page: 1, pageSize: 5 }, ctx);
            break;
        case 'lyrics':
            r = await plugin.dispatchNative('getLyrics', { id: arg }, ctx);
            console.log(JSON.stringify(r, null, 2).slice(0, 2500));
            return;
        case 'resolve':
            r = await plugin.dispatchNative('resolvePlayback', { id: arg, qualityId: process.env.QUALITY || 'exhigh' }, ctx);
            break;
        case 'legacyurl': {
            // 直接调 weapi 版 song_url 做对比
            const api = require(path.join(__dirname, 'netease-shim.js'));
            await api.ensureConfig();
            const res = await api.songUrl({ id: arg, br: 320000 }, ctx.credentials.cookie ? { cookie: ctx.credentials.cookie } : {});
            console.log(JSON.stringify(res.body, null, 2).slice(0, 1200));
            return;
        }
        case 'unblock': {
            const api = require(path.join(__dirname, 'netease-shim.js'));
            await api.ensureConfig();
            const res = await api.songUrlV1({ id: arg, level: process.env.QUALITY || 'exhigh', unblock: 'true' }, {});
            console.log(JSON.stringify(res.body, null, 2).slice(0, 1500));
            return;
        }
        case 'match': {
            const api = require(path.join(__dirname, 'netease-shim.js'));
            await api.ensureConfig();
            const res = await api.songUrlMatch({ id: arg, source: process.env.SOURCE || '' }, {});
            console.log(JSON.stringify(res.body, null, 2).slice(0, 1500));
            return;
        }
        case 'account':
            r = await plugin.dispatchNative('currentAccount', {}, ctx);
            break;
        case 'collection': {
            // M9.3 合集详情：推荐歌单第 1 个 → getPlaylist + playlistSongs；新专辑第 1 张 → getAlbum + albumSongs
            const pl = await plugin.dispatchNative('discoverPage', { id: 'personalized', page: 1, pageSize: 2 }, ctx);
            const p = pl.items[0];
            const meta = await plugin.dispatchNative('getPlaylist', { id: p.ref.id }, ctx);
            console.log(`=== getPlaylist(${p.ref.id}): ${meta && meta.title} | owner=${meta && meta.owner} | tracks=${meta && meta.trackCount} | desc=${meta && meta.description && meta.description.slice(0, 60)}…`);
            const s1 = await plugin.dispatchNative('playlistSongs', { id: p.ref.id, page: 1, pageSize: 5 }, ctx);
            console.log(`--- playlistSongs 第1页: ${s1.items.length} 首, total=${s1.total}, more=${s1.more}`);
            s1.items[0] && console.log('    ' + JSON.stringify({ title: s1.items[0].title, artist: s1.items[0].artist, album: s1.items[0].album, id: s1.items[0].ref.id, dur: s1.items[0].durationMs }));
            const s2 = await plugin.dispatchNative('playlistSongs', { id: p.ref.id, page: 2, pageSize: 5 }, ctx);
            console.log(`--- playlistSongs 第2页: ${s2.items.length} 首, more=${s2.more}, first=${s2.items[0] && s2.items[0].title}`);
            const alb = await plugin.dispatchNative('discoverPage', { id: 'newest', page: 1, pageSize: 1 }, ctx);
            const a = alb.items[0];
            const am = await plugin.dispatchNative('getAlbum', { id: a.ref.id }, ctx);
            console.log(`=== getAlbum(${a.ref.id}): ${am && am.title} | artist=${am && am.artist} | tracks=${am && am.trackCount} | date=${am && am.releaseDate} | desc=${am && am.description && am.description.slice(0, 40)}…`);
            const as = await plugin.dispatchNative('albumSongs', { id: a.ref.id, page: 1, pageSize: 100 }, ctx);
            console.log(`--- albumSongs: ${as.items.length} 首, total=${as.total}, more=${as.more}`);
            as.items[0] && console.log('    ' + JSON.stringify({ title: as.items[0].title, artist: as.items[0].artist, album: as.items[0].album, id: as.items[0].ref.id, dur: as.items[0].durationMs }));
            console.log(`(${Date.now() - t0}ms)`);
            return;
        }
        case 'library': {
            // M9.1 用户曲库：userPlaylists + likedSongs 两页（需先 `qr` 登录）
            const acc = await plugin.dispatchNative('currentAccount', {}, ctx);
            console.log(`=== currentAccount: ${acc && acc.nickname} uid=${acc && acc.uid}`);
            const pl = await plugin.dispatchNative('userPlaylists', {}, ctx);
            console.log(`=== userPlaylists: ${pl.items.length} 个`);
            for (const p of pl.items.slice(0, 8)) console.log(`    ${JSON.stringify({ title: p.title, id: p.ref.id, tracks: p.trackCount, owner: p.owner })}`);
            const s1 = await plugin.dispatchNative('playlistSongs', { id: pl.items[0] && pl.items[0].ref.id, page: 1, pageSize: 3 }, ctx);
            console.log(`--- 我的歌单第1个 playlistSongs: ${s1.items.length} 首, total=${s1.total}`);
            s1.items[0] && console.log('    ' + JSON.stringify({ title: s1.items[0].title, artist: s1.items[0].artist }));
            const l1 = await plugin.dispatchNative('likedSongs', { page: 1, pageSize: 5 }, ctx);
            console.log(`--- likedSongs 第1页: ${l1.items.length} 首, total=${l1.total}, more=${l1.more}`);
            l1.items[0] && console.log('    ' + JSON.stringify({ title: l1.items[0].title, artist: l1.items[0].artist, id: l1.items[0].ref.id }));
            const l2 = await plugin.dispatchNative('likedSongs', { page: 2, pageSize: 5 }, ctx);
            console.log(`--- likedSongs 第2页: ${l2.items.length} 首, more=${l2.more}, first=${l2.items[0] && l2.items[0].title}`);
            console.log(`(${Date.now() - t0}ms)`);
            return;
        }
        case 'rank': {
            // 排行榜第 1 个（网易云榜单 id 直接当歌单 id）→ getPlaylist + playlistSongs 两页
            const tl = await plugin.dispatchNative('discoverPage', { id: 'toplist', page: 1, pageSize: 2 }, ctx);
            const t = tl.items[0];
            const meta = await plugin.dispatchNative('getPlaylist', { id: t.ref.id }, ctx);
            console.log(`=== getPlaylist(${t.ref.id}): ${meta && meta.title} | tracks=${meta && meta.trackCount} | desc=${meta && meta.description && meta.description.slice(0, 40)}`);
            const s1 = await plugin.dispatchNative('playlistSongs', { id: t.ref.id, page: 1, pageSize: 5 }, ctx);
            console.log(`--- playlistSongs 第1页: ${s1.items.length} 首, total=${s1.total}, more=${s1.more}`);
            s1.items[0] && console.log('    ' + JSON.stringify({ title: s1.items[0].title, artist: s1.items[0].artist }));
            const s2 = await plugin.dispatchNative('playlistSongs', { id: t.ref.id, page: 2, pageSize: 5 }, ctx);
            console.log(`--- playlistSongs 第2页: ${s2.items.length} 首, more=${s2.more}, first=${s2.items[0] && s2.items[0].title}`);
            console.log(`(${Date.now() - t0}ms)`);
            return;
        }
        case 'qr':
            r = await plugin.dispatchNative('loginBegin', {}, ctx);
              if (r && r.qrUrl) {
                  console.log('\n二维码 URL: ' + r.qrUrl);
                  console.log('key: ' + r.key + '\n');
                  // 二维码存 %TEMP%/muse-ne-qr.png 方便桌面扫码
                  const qrPath = path.join(os.tmpdir(), 'muse-ne-qr.png');
                  if (r.qrImage) fs.writeFileSync(qrPath, Buffer.from(r.qrImage.replace(/^data:image\/\w+;base64,/, ''), 'base64'));
                  console.log('二维码已存: ' + qrPath + '\n');
                if (process.env.QR_NO_POLL) {
                    console.log('qrImage(base64) 长度: ' + (r.qrImage || '').length);
                    return;
                }
                // 轮询
                for (let i = 0; i < 60; i++) {
                    await new Promise((res) => setTimeout(res, 2000));
                    const p = await plugin.dispatchNative('loginPoll', { key: r.key }, ctx);
                    console.error(`  [${i}] ${p.pending || 'ok'}`);
                    if (!p.pending) {
                        console.log(JSON.stringify(p, null, 2));
                        return;
                    }
                    if (p.pending === 'expired') { console.log('二维码已过期'); return; }
                }
            }
            return;
        case 'ping':
            r = await plugin.dispatchNative('ping', {}, ctx);
            break;
        default:
            r = await plugin.dispatchNative(cmd, JSON.parse(arg || '{}'), ctx);
    }
    console.log(JSON.stringify(r, null, 2));
    console.error(`用时 ${Date.now() - t0}ms`);
}

main().catch((e) => {
    console.error('ERROR:', e.code || '', e.message);
    if (e.stack && process.env.DEBUG) console.error(e.stack);
    process.exit(1);
});
