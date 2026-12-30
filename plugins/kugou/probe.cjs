// 桌面探针：直接 require upstream/module/*.js，用 createRequest 作为 useAxios，
// 注入和 server.js 一致的设备 cookie，打印原始返回结构（排查字段名用）。
// 用法：node probe.cjs <search|url|lyric|qr|qrcheck|albums|artists|playlists|album|playlist|artist> [args...]
const path = require('path');
const fs = require('fs');
const util = require('./upstream/util/util.js');
const { createRequest } = require('./upstream/util/request.js');

const mod = (name) => require(path.join(__dirname, 'upstream/module', name + '.js'));

// server.js 的设备标识注入（Node 下 WebGL hash 随机）
const statePath = path.join(__dirname, '.build', 'device.json');
fs.mkdirSync(path.dirname(statePath), { recursive: true });
let device = {};
try { device = JSON.parse(fs.readFileSync(statePath, 'utf8')); } catch {}
if (!device.guid) {
  const guid = util.getGuid();
  device = {
    guid,
    mid: util.calculateMid(guid),
    webgl: util.generateWebGLHash(),
  };
  fs.writeFileSync(statePath, JSON.stringify(device));
}
const deviceCookie = {
  KUGOU_API_PLATFORM: 'android',
  KUGOU_API_MID: device.mid,
  KUGOU_API_GUID: device.guid,
  KUGOU_API_DEV: device.guid,
  KUGOU_API_MAC: '02:00:00:00:00:00',
  KUGOU_API_WEBGL: device.webgl,
};

const call = (name, params = {}) => {
  const cookie = Object.assign({}, deviceCookie, params.cookie || {});
  return Promise.resolve(mod(name)(Object.assign({}, params, { cookie }), createRequest));
};

const show = (label, v, depth = 3) => {
  const s = JSON.stringify(v, (k, x) => (typeof x === 'string' && x.length > 160 ? x.slice(0, 160) + '…' : x), 2);
  console.log(`\n=== ${label} ===\n` + (s.length > 3500 ? s.slice(0, 3500) + '…' : s));
};

(async () => {
  const [cmd, ...args] = process.argv.slice(2);
  try {
    switch (cmd) {
      case 'search': {
        const type = args[1] || 'song';
        const r = await call('search', { keywords: args[0] || 'Counting Stars', page: 1, pagesize: 5, type });
        show(`search type=${type} status=${r.status}`, r.body);
        break;
      }
      case 'url': {
        const r = await call('song_url', { hash: args[0], album_id: args[1] || 0, album_audio_id: args[2] || 0, quality: args[3] || '128' });
        show('song_url status=' + r.status, r.body);
        break;
      }
      case 'lyric': {
        const r = await call('lyric', { id: args[0], accesskey: args[1], fmt: 'lrc', decode: true });
        show('lyric status=' + r.status, { status: r.body.status, keys: Object.keys(r.body), content: String(r.body.content || '').slice(0, 400) });
        break;
      }
      case 'qr': {
        const r = await call('login_qr_key', {});
        show('login_qr_key status=' + r.status, r.body);
        break;
      }
      case 'qrcheck': {
        const r = await call('login_qr_check', { key: args[0] });
        show('login_qr_check status=' + r.status, r.body);
        break;
      }
      case 'album': {
        const r = await call('album_detail', { album_id: args[0] });
        show('album_detail status=' + r.status, r.body);
        break;
      }
      case 'playlist': {
        const r = await call('playlist_detail', { id: args[0] });
        show('playlist_detail status=' + r.status, r.body);
        break;
      }
      case 'artist': {
        const r = await call('artist_detail', { id: args[0] });
        show('artist_detail status=' + r.status, r.body);
        break;
      }
      default:
        console.log('用法: node probe.cjs <search|url|lyric|qr|qrcheck|album|playlist|artist> [args...]');
    }
  } catch (e) {
    console.error('FAILED:', e && e.status, JSON.stringify(e && e.body, null, 2).slice(0, 2000), e && e.message);
    process.exit(1);
  }
})();
