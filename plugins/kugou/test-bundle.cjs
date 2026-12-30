// 桌面验证打包产物：模拟 worker.cjs 的 create(host) + dispatchNative(op, args, ctx)
// 用法：node test-bundle.cjs [search|lyric|play|vip|qr|suggest|albums|singers|playlists|discover|categories|all] [arg]
// 注意：lyric / play 的 id 是歌曲 hash；没传时自动从搜索结果取第 1 首（需先 search 填元数据缓存）
const path = require('node:path');
const fs = require('node:fs');
const os = require('node:os');

const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'muse-kg-'));
const host = {
    pluginDir: tmp,
    manifest: { id: 'kugou', version: '1.0.0' },
    hostApiVersion: '1.0',
    log: (...a) => { if (process.env.VERBOSE) console.error('[log]', ...a); },
};
// 凭据持久化：扫码成功后存 .test-credentials.json（已 gitignore），下次直接复用
const credsPath = path.join(__dirname, '.test-credentials.json');
const creds = fs.existsSync(credsPath) ? JSON.parse(fs.readFileSync(credsPath, 'utf8')) : {};
const ctx = {
    credentials: creds,
    pluginDir: tmp,
    get(k) { return creds[k]; },
    setCredential(k, v) {
        creds[k] = v;
        if (/token|userid/i.test(k)) fs.writeFileSync(credsPath, JSON.stringify(creds, null, 2));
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
const short = (song) => song && ({ id: song.ref.id, title: song.title, artist: song.artist, album: song.album, durationMs: song.durationMs, coverUrl: song.coverUrl && song.coverUrl.slice(0, 60) + '…', ext: song.extensions });

async function firstSong(keyword = 'Counting Stars') {
    const r = await api.dispatchNative('search', { keyword, page: 1, pageSize: 10 }, ctx);
    // 优先选 Privilege 8 / 0（免费）的歌
    const free = r.items.find((s) => s.extensions.kgPrivilege === '8' || s.extensions.kgPrivilege === '0');
    return free || r.items[0];
}

(async () => {
    const cmd = process.argv[2] || 'search';
    const arg = process.argv[3];
    const t0 = Date.now();
    try {
        if (cmd === 'search') {
            const r = await api.dispatchNative('search', { keyword: arg || 'Counting Stars', page: 1, pageSize: 5 }, ctx);
            dump('search', { total: r.total, more: r.more, n: r.items.length, items: r.items.map(short) });
        } else if (cmd === 'lyric') {
            const song = arg ? { ref: { id: arg } } : await firstSong();
            const r = await api.dispatchNative('getLyrics', { id: song.ref.id }, ctx);
            dump('lyrics ' + song.ref.id.slice(0, 8), { timing: r.timing, n: r.lines.length, first5: r.lines.slice(0, 5) });
        } else if (cmd === 'play') {
            const song = arg ? { ref: { id: arg }, extensions: {} } : await firstSong();
            const r = await api.dispatchNative('resolvePlayback', { id: song.ref.id, qualityId: '128' }, ctx);
            dump('play ' + (song.title || song.ref.id.slice(0, 8)), r && { ...r, url: r.url.slice(0, 110) + '…', fallbackUrls: r.fallbackUrls && r.fallbackUrls.length });
        } else if (cmd === 'vip') {
            const r = await api.dispatchNative('search', { keyword: arg || 'Counting Stars', page: 1, pageSize: 10 }, ctx);
            const vip = r.items.find((s) => s.extensions.kgPrivilege === '10') || r.items[0];
            try {
                const p = await api.dispatchNative('resolvePlayback', { id: vip.ref.id, qualityId: '128' }, ctx);
                dump('vip(anon) ' + vip.title, p && { ...p, url: p.url.slice(0, 100) + '…' });
            } catch (e) { dump('vip(anon) ' + vip.title + ' threw', { code: e.code, message: e.message }); }
        } else if (cmd === 'suggest') {
            const r = await api.dispatchNative('searchSuggest', { keyword: arg || '晴天' }, ctx);
            dump('suggest', r);
        } else if (cmd === 'qr') {
            // 扫码登录：二维码存 /tmp/muse-kg-qr.png，轮询直到成功（和网易云 test-desktop 一致）
            const b = await api.dispatchNative('loginBegin', {}, ctx);
            const img = b.qrImage.replace(/^data:image\/\w+;base64,/, '');
            const qrPath = path.join(os.tmpdir(), 'muse-kg-qr.png');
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
        } else if (cmd === 'albums') {
            const r = await api.dispatchNative('searchAlbums', { keyword: arg || '叶惠美', page: 1, pageSize: 3 }, ctx);
            dump('albums', { total: r.total, n: r.items.length, first: r.items[0] });
        } else if (cmd === 'singers') {
            const r = await api.dispatchNative('searchArtists', { keyword: arg || '周杰伦', page: 1, pageSize: 2 }, ctx);
            dump('singers', { total: r.total, n: r.items.length, first: r.items[0] });
        } else if (cmd === 'playlists') {
            const r = await api.dispatchNative('searchPlaylists', { keyword: arg || '华语经典', page: 1, pageSize: 2 }, ctx);
            dump('playlists', { total: r.total, n: r.items.length, first: r.items[0] });
        } else if (cmd === 'discover') {
            const tabs = await api.dispatchNative('discover', {}, ctx);
            dump('discover tabs', tabs);
            for (const t of tabs) {
                const r = await api.dispatchNative('discoverPage', { id: t.id, page: 1, pageSize: 4 }, ctx);
                const first = r.items[0];
                console.log(`--- ${t.name}(${t.id}): ${r.items.length} 项, more=${r.more}, kind=${first && first.ref.kind}`);
                console.log('    ' + JSON.stringify(first && { title: first.title, artist: first.artist, owner: first.owner, cover: (first.coverUrl || '').slice(0, 60), tracks: first.trackCount, ext: first.extensions && Object.keys(first.extensions) }));
            }
            const p2 = await api.dispatchNative('discoverPage', { id: 'new-albums', page: 2, pageSize: 8 }, ctx);
            console.log(`--- 新碟 第2页(应与第1页相同，上游 page 不生效): ${p2.items.length} 项, more=${p2.more}, first=${p2.items[0] && p2.items[0].title}`);
            const top = await api.dispatchNative('discoverPage', { id: 'toplist', page: 1, pageSize: 20 }, ctx);
            const rank = top.items.find((x) => /飙升/.test(x.title)) || top.items[0];
            console.log(`--- 榜单选中: ${rank.title} ref=${rank.ref.id} owner="${rank.owner}"`);
            const songs = await api.dispatchNative('playlistSongs', { id: rank.ref.id, page: 1, pageSize: 5 }, ctx);
            console.log(`    榜内: ${songs.items.length} 首, more=${songs.more}, first=${songs.items[0] && songs.items[0].title + ' - ' + songs.items[0].artist}`);
        } else if (cmd === 'categories') {
            const cats = await api.dispatchNative('categories', {}, ctx);
            console.log(`=== categories: ${cats.length} 个, 前8: ${cats.slice(0, 8).map((c) => c.name).join(' / ')}`);
            const r = await api.dispatchNative('categorySongs', { id: cats[3].id, page: 1, pageSize: 3 }, ctx);
            console.log(`--- categorySongs(${cats[3].name}): ${r.items.length} 项, more=${r.more}, first=${r.items[0] && r.items[0].title}`);
            const all = await api.dispatchNative('categorySongs', { id: 'all', page: 2, pageSize: 3 }, ctx);
            console.log(`--- categorySongs(all, p2): ${all.items.length} 项, more=${all.more}`);
        } else if (cmd === 'collection') {
            // M9.3 合集详情：热门歌单第 1 个 → getPlaylist + playlistSongs；新碟第 1 张 → getAlbum + albumSongs
            const pl = await api.dispatchNative('discoverPage', { id: 'personalized', page: 1, pageSize: 2 }, ctx);
            const p = pl.items.find((x) => !/^rank:/.test(String(x.ref.id))) || pl.items[0];
            const meta = await api.dispatchNative('getPlaylist', { id: p.ref.id }, ctx);
            console.log(`=== getPlaylist(${p.ref.id}): ${meta && meta.title} | owner=${meta && meta.owner} | tracks=${meta && meta.trackCount} | desc=${meta && meta.description && meta.description.slice(0, 60)}… | tags=${meta && meta.extensions.kgTags}`);
            const s1 = await api.dispatchNative('playlistSongs', { id: p.ref.id, page: 1, pageSize: 5 }, ctx);
            console.log(`--- playlistSongs 第1页: ${s1.items.length} 首, total=${s1.total}, more=${s1.more}`);
            s1.items[0] && console.log('    ' + JSON.stringify({ title: s1.items[0].title, artist: s1.items[0].artist, album: s1.items[0].album, id: s1.items[0].ref.id.slice(0, 8), dur: s1.items[0].durationMs }));
            const s2 = await api.dispatchNative('playlistSongs', { id: p.ref.id, page: 2, pageSize: 5 }, ctx);
            console.log(`--- playlistSongs 第2页: ${s2.items.length} 首, more=${s2.more}, first=${s2.items[0] && s2.items[0].title}`);
            const alb = await api.dispatchNative('discoverPage', { id: 'new-albums', page: 1, pageSize: 1 }, ctx);
            const a = alb.items[0];
            const am = await api.dispatchNative('getAlbum', { id: a.ref.id }, ctx);
            console.log(`=== getAlbum(${a.ref.id}): ${am && am.title} | artist=${am && am.artist} | tracks=${am && am.trackCount} | date=${am && am.releaseDate} | desc=${am && am.description && am.description.slice(0, 40)}…`);
            const as = await api.dispatchNative('albumSongs', { id: a.ref.id, page: 1, pageSize: 50 }, ctx);
            console.log(`--- albumSongs: ${as.items.length} 首, total=${as.total}, more=${as.more}`);
            as.items[0] && console.log('    ' + JSON.stringify({ title: as.items[0].title, artist: as.items[0].artist, album: as.items[0].album, id: as.items[0].ref.id.slice(0, 8), dur: as.items[0].durationMs, cover: (as.items[0].coverUrl || '').slice(0, 50) }));
        } else if (cmd === 'library') {
            // M9.1 用户曲库：userPlaylists + likedSongs 两页（需先 `qr` 登录）
            const acc = await api.dispatchNative('currentAccount', {}, ctx);
            console.log(`=== currentAccount: ${acc && acc.nickname} uid=${acc && acc.uid}`);
            const pl = await api.dispatchNative('userPlaylists', {}, ctx);
            console.log(`=== userPlaylists: ${pl.items.length} 个`);
            for (const p of pl.items) console.log(`    ${JSON.stringify({ title: p.title, id: p.ref.id, tracks: p.trackCount, mine: p.extensions.kgMine })}`);
            const s1 = await api.dispatchNative('likedSongs', { page: 1, pageSize: 5 }, ctx);
            console.log(`--- likedSongs 第1页: ${s1.items.length} 首, total=${s1.total}, more=${s1.more}`);
            s1.items[0] && console.log('    ' + JSON.stringify({ title: s1.items[0].title, artist: s1.items[0].artist, album: s1.items[0].album, dur: s1.items[0].durationMs }));
            const s2 = await api.dispatchNative('likedSongs', { page: 2, pageSize: 5 }, ctx);
            console.log(`--- likedSongs 第2页: ${s2.items.length} 首, more=${s2.more}`);
        } else if (cmd === 'rank') {
            // 排行榜第 1 个 → getPlaylist（rank: 前缀）+ playlistSongs 两页
            const tl = await api.dispatchNative('discoverPage', { id: 'toplist', page: 1, pageSize: 2 }, ctx);
            const t = tl.items[0];
            const meta = await api.dispatchNative('getPlaylist', { id: t.ref.id }, ctx);
            console.log(`=== getPlaylist(${t.ref.id}): ${meta && meta.title} | cover=${meta && meta.coverUrl && meta.coverUrl.slice(0, 50)} | date=${meta && meta.releaseDate} | update=${meta && meta.extensions && meta.extensions.kgRankUpdate}`);
            const s1 = await api.dispatchNative('playlistSongs', { id: t.ref.id, page: 1, pageSize: 5 }, ctx);
            console.log(`--- playlistSongs 第1页: ${s1.items.length} 首, total=${s1.total}, more=${s1.more}`);
            s1.items[0] && console.log('    ' + JSON.stringify({ title: s1.items[0].title, artist: s1.items[0].artist, id: s1.items[0].ref.id }));
            const s2 = await api.dispatchNative('playlistSongs', { id: t.ref.id, page: 2, pageSize: 5 }, ctx);
            console.log(`--- playlistSongs 第2页: ${s2.items.length} 首, more=${s2.more}, first=${s2.items[0] && s2.items[0].title}`);
        } else if (cmd === 'all') {
            const s = await api.dispatchNative('search', { keyword: arg || 'Counting Stars', page: 1, pageSize: 10 }, ctx);
            console.log(`search: total=${s.total} n=${s.items.length}`);
            const song = s.items.find((x) => x.extensions.kgPrivilege === '8' || x.extensions.kgPrivilege === '0') || s.items[0];
            console.log('  picked: ' + song.title + ' - ' + song.artist + ' (' + song.extensions.kgPrivilege + ') ' + song.ref.id.slice(0, 8));
            const l = await api.dispatchNative('getLyrics', { id: song.ref.id }, ctx);
            console.log(`lyrics: timing=${l.timing} n=${l.lines.length} first="${l.lines[0] && l.lines[0].text}"`);
            const p = await api.dispatchNative('resolvePlayback', { id: song.ref.id, qualityId: '128' }, ctx);
            console.log(`play: ${p ? p.url.slice(0, 90) + '… ' + p.format + ' ' + p.tier : null}`);
            const vip = s.items.find((x) => x.extensions.kgPrivilege === '10');
            if (vip) {
                try { const v = await api.dispatchNative('resolvePlayback', { id: vip.ref.id, qualityId: '128' }, ctx); console.log(`vip(anon): ${v ? 'GOT URL?! ' + v.url.slice(0, 60) : null}`); }
                catch (e) { console.log(`vip(anon): threw ${e.code} "${e.message}"`); }
            }
            const sg = await api.dispatchNative('searchSuggest', { keyword: '晴天' }, ctx);
            console.log('suggest: ' + JSON.stringify(sg).slice(0, 120));
            const al = await api.dispatchNative('searchAlbums', { keyword: '魔杰座', page: 1, pageSize: 1 }, ctx);
            console.log(`albums: total=${al.total} first="${al.items[0] && al.items[0].title}"`);
            const ar = await api.dispatchNative('searchArtists', { keyword: '周杰伦', page: 1, pageSize: 1 }, ctx);
            console.log(`singers: total=${ar.total} first="${ar.items[0] && ar.items[0].title}"`);
            const pl = await api.dispatchNative('searchPlaylists', { keyword: '华语经典', page: 1, pageSize: 1 }, ctx);
            console.log(`playlists: total=${pl.total} first="${pl.items[0] && pl.items[0].title}"`);
            const b = await api.dispatchNative('loginBegin', {}, ctx);
            const pr = await api.dispatchNative('loginPoll', { key: b.key }, ctx);
            console.log(`qr: key=${b.key.slice(0, 12)}… img=${b.qrImage.length}chars poll=${JSON.stringify(pr)}`);
        } else {
            console.log('用法: node test-bundle.cjs [search|lyric|play|vip|qr|suggest|albums|singers|playlists|discover|categories|all] [arg]');
        }
        console.log(`(${Date.now() - t0} ms)`);
    } catch (e) {
        console.error('FAILED:', e.code || '', e.message, e.body ? JSON.stringify(e.body).slice(0, 300) : '');
        process.exit(1);
    } finally {
        try { fs.rmSync(tmp, { recursive: true, force: true }); } catch { /* ignore */ }
    }
})();
