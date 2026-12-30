// 桌面验证：模拟 worker.cjs 的 create(host) + dispatchNative(op, args, ctx)
// 用法：node test-bundle.cjs [all|search|lyric|play|albums|artists|album|albumsongs|discover|suggest] [arg]
// 零依赖，直接 require plugin.js（不走 esbuild）。
const path = require('node:path');
const fs = require('node:fs');
const os = require('node:os');

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'muse-msr-'));
const host = {
    pluginDir: tmp,
    manifest: { id: 'msr', version: '1.0.0' },
    hostApiVersion: '1.0',
    log: (...a) => { if (process.env.VERBOSE) console.error('[log]', ...a); },
};
const creds = {};
const ctx = {
    credentials: creds,
    pluginDir: tmp,
    get(k) { return creds[k]; },
    setCredential(k, v) { creds[k] = v; },
    log: host.log,
};
const api = require(path.join(__dirname, 'plugin.js'))(host);

const dump = (label, v, max = 1500) => {
    const s = JSON.stringify(v, null, 2);
    console.log(`=== ${label} ===`);
    console.log(s.length > max ? s.slice(0, max) + '\n…' : s);
};
const short = (s) => s && ({ id: s.ref.id, title: s.title, artist: s.artist, album: s.album, cover: s.coverUrl && s.coverUrl.slice(0, 50) + '…', ext: s.extensions });

(async () => {
    const cmd = process.argv[2] || 'all';
    const arg = process.argv[3];
    const t0 = Date.now();
    try {
        if (cmd === 'search') {
            const r = await api.dispatchNative('search', { keyword: arg || 'December', page: 1, pageSize: 5 }, ctx);
            dump('search', { total: r.total, more: r.more, items: r.items.map(short) });
        } else if (cmd === 'lyric') {
            const r = await api.dispatchNative('getLyrics', { id: arg || '697679' }, ctx);
            dump('lyrics', { timing: r.timing, n: r.lines.length, first5: r.lines.slice(0, 5) });
        } else if (cmd === 'play') {
            const r = await api.dispatchNative('resolvePlayback', { id: arg || '048752' }, ctx);
            dump('play', r && { ...r, url: r.url.slice(0, 110) + '…' });
        } else if (cmd === 'albums') {
            const r = await api.dispatchNative('searchAlbums', { keyword: arg || 'Arknights', page: 1, pageSize: 3 }, ctx);
            dump('albums', { total: r.total, items: r.items.map((x) => ({ id: x.ref.id, title: x.title, cover: x.coverUrl && x.coverUrl.slice(0, 50) })) });
        } else if (cmd === 'artists') {
            const r = await api.dispatchNative('searchArtists', { keyword: arg || '', page: 1, pageSize: 5 }, ctx);
            dump('artists', { total: r.total, items: r.items });
        } else if (cmd === 'album') {
            const r = await api.dispatchNative('getAlbum', { id: arg || '6647' }, ctx);
            dump('album', r);
        } else if (cmd === 'albumsongs') {
            const r = await api.dispatchNative('albumSongs', { id: arg || '6647', page: 1, pageSize: 100 }, ctx);
            dump('albumSongs', { total: r.total, items: r.items.map(short) });
        } else if (cmd === 'discover') {
            const d = await api.dispatchNative('discover', {}, ctx);
            console.log('sections: ' + JSON.stringify(d));
            const r = await api.dispatchNative('discoverPage', { id: 'latest', pageSize: 3 }, ctx);
            dump('discoverPage latest', { n: r.items.length, total: r.total, first3: r.items.slice(0, 3).map((x) => x.title) });
        } else if (cmd === 'suggest') {
            const r = await api.dispatchNative('searchSuggest', { keyword: arg || 'Operation' }, ctx);
            dump('suggest', r);
        } else if (cmd === 'all') {
            const ping = await api.dispatchNative('ping', {}, ctx);
            console.log('ping: ' + JSON.stringify(ping));
            const s = await api.dispatchNative('search', { keyword: arg || 'December', page: 1, pageSize: 10 }, ctx);
            console.log(`search "${arg || 'December'}": total=${s.total} n=${s.items.length}`);
            for (const x of s.items.slice(0, 3)) console.log(`  ${x.ref.id} ${x.title} - ${x.artist} [${x.album}] ${x.coverUrl ? 'cover✓' : 'cover✗'}`);
            const l = await api.dispatchNative('getLyrics', { id: s.items[0].ref.id }, ctx);
            console.log(`lyrics(${s.items[0].title}): timing=${l.timing} n=${l.lines.length} first="${l.lines[0] && l.lines[0].text}"`);
            const p = await api.dispatchNative('resolvePlayback', { id: s.items[0].ref.id }, ctx);
            console.log(`play: ${p ? p.format + ' ' + p.tier + ' ' + p.url.slice(0, 80) + '…' : null}`);
            const al = await api.dispatchNative('searchAlbums', { keyword: 'Arknights', page: 1, pageSize: 3 }, ctx);
            console.log(`albums "Arknights": total=${al.total} first="${al.items[0] && al.items[0].title}"`);
            const ar = await api.dispatchNative('searchArtists', { keyword: 'Mili', page: 1, pageSize: 3 }, ctx);
            console.log(`artists "Mili": total=${ar.total} ${ar.items.map((x) => x.title + '(' + x.extensions.msrSongCount + ')').join(', ')}`);
            const ad = await api.dispatchNative('getAlbum', { id: '6647' }, ctx);
            console.log(`getAlbum 6647: ${ad.title} tracks=${ad.trackCount}`);
            const as = await api.dispatchNative('albumSongs', { id: '6647' }, ctx);
            console.log(`albumSongs 6647: ${as.items.map((x) => x.title).join(' | ')}`);
            const asg = await api.dispatchNative('searchSuggest', { keyword: 'Operation' }, ctx);
            console.log('suggest "Operation": ' + JSON.stringify(asg).slice(0, 150));
            const d = await api.dispatchNative('discover', {}, ctx);
            const dp = await api.dispatchNative('discoverPage', { id: 'latest', pageSize: 5 }, ctx);
            console.log(`discover: ${d.map((x) => x.name).join('/')} latest5=${dp.items.map((x) => x.title).join(' | ')}`);
            const acc = await api.dispatchNative('currentAccount', {}, ctx);
            console.log('currentAccount: ' + JSON.stringify(acc));
        } else {
            console.log('用法: node test-bundle.cjs [all|search|lyric|play|albums|artists|album|albumsongs|discover|suggest] [arg]');
        }
        console.log(`(${Date.now() - t0} ms)`);
    } catch (e) {
        console.error('FAILED:', e.code || '', e.message);
        process.exit(1);
    } finally {
        try { fs.rmSync(tmp, { recursive: true, force: true }); } catch { /* ignore */ }
    }
})();
