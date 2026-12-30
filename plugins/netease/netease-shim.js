// esbuild 入口：静态引用 NeteaseCloudMusicApi 的模块，替代 main.js 的 fs.readdirSync 动态 require。
// 只打包 MUSE 用到的接口 + util/，不带 server.js / express / jsdom。
// 注意：所有 require 必须是字面量，esbuild 才能静态分析；不要用模板字符串拼路径。
'use strict';

const { cookieToJson, generateRandomChineseIP } = require('@neteasecloudmusicapienhanced/api/util/index.js');
const request = require('@neteasecloudmusicapienhanced/api/util/request.js');
const { loadNeapiKey } = require('@neteasecloudmusicapienhanced/api/util/neapiKey.js');
const encrypt = require('@neteasecloudmusicapienhanced/api/util/crypto.js');
const { APP_CONF } = require('@neteasecloudmusicapienhanced/api/util/config.json');
const registerNeapikey = require('@neteasecloudmusicapienhanced/api/module/register_neapikey.js');
const axios = require('axios');

// 只注册我们用到的接口（按需增删）
const MODULES = {
    search: require('@neteasecloudmusicapienhanced/api/module/search.js'),
    searchSuggest: require('@neteasecloudmusicapienhanced/api/module/search_suggest.js'),
    searchHot: require('@neteasecloudmusicapienhanced/api/module/search_hot_detail.js'),
    songDetail: require('@neteasecloudmusicapienhanced/api/module/song_detail.js'),
    songUrlV1: require('@neteasecloudmusicapienhanced/api/module/song_url_v1.js'),
    songUrl: require('@neteasecloudmusicapienhanced/api/module/song_url.js'),
    songUrlMatch: require('@neteasecloudmusicapienhanced/api/module/song_url_match.js'),
    lyric: require('@neteasecloudmusicapienhanced/api/module/lyric.js'),
    lyricNew: require('@neteasecloudmusicapienhanced/api/module/lyric_new.js'),
    album: require('@neteasecloudmusicapienhanced/api/module/album.js'),
    albumNewest: require('@neteasecloudmusicapienhanced/api/module/album_newest.js'),
    artists: require('@neteasecloudmusicapienhanced/api/module/artists.js'),
    artistAlbum: require('@neteasecloudmusicapienhanced/api/module/artist_album.js'),
    artistSongs: require('@neteasecloudmusicapienhanced/api/module/artist_songs.js'),
    playlistDetail: require('@neteasecloudmusicapienhanced/api/module/playlist_detail.js'),
    playlistTracks: require('@neteasecloudmusicapienhanced/api/module/playlist_tracks.js'),
    playlistTrackAdd: require('@neteasecloudmusicapienhanced/api/module/playlist_track_add.js'),
    playlistTrackDelete: require('@neteasecloudmusicapienhanced/api/module/playlist_track_delete.js'),
    playlistCatlist: require('@neteasecloudmusicapienhanced/api/module/playlist_catlist.js'),
    playlistSubscribe: require('@neteasecloudmusicapienhanced/api/module/playlist_subscribe.js'),
    playlistCreate: require('@neteasecloudmusicapienhanced/api/module/playlist_create.js'),
    playlistNameUpdate: require('@neteasecloudmusicapienhanced/api/module/playlist_name_update.js'),
    playlistDelete: require('@neteasecloudmusicapienhanced/api/module/playlist_delete.js'),
    topPlaylist: require('@neteasecloudmusicapienhanced/api/module/top_playlist.js'),
    toplist: require('@neteasecloudmusicapienhanced/api/module/toplist.js'),
    personalized: require('@neteasecloudmusicapienhanced/api/module/personalized.js'),
    personalizedNewsong: require('@neteasecloudmusicapienhanced/api/module/personalized_newsong.js'),
    recommendSongs: require('@neteasecloudmusicapienhanced/api/module/recommend_songs.js'),
    userAccount: require('@neteasecloudmusicapienhanced/api/module/user_account.js'),
    userPlaylist: require('@neteasecloudmusicapienhanced/api/module/user_playlist.js'),
    likelist: require('@neteasecloudmusicapienhanced/api/module/likelist.js'),
    like: require('@neteasecloudmusicapienhanced/api/module/like.js'),
    loginQrKey: require('@neteasecloudmusicapienhanced/api/module/login_qr_key.js'),
    loginQrCreate: require('@neteasecloudmusicapienhanced/api/module/login_qr_create.js'),
    loginQrCheck: require('@neteasecloudmusicapienhanced/api/module/login_qr_check.js'),
    loginCellphone: require('@neteasecloudmusicapienhanced/api/module/login_cellphone.js'),
    captchaSent: require('@neteasecloudmusicapienhanced/api/module/captcha_sent.js'),
    loginRefresh: require('@neteasecloudmusicapienhanced/api/module/login_refresh.js'),
    registerAnonimous: require('@neteasecloudmusicapienhanced/api/module/register_anonimous.js'),
};

const api = {};
for (const [name, mod] of Object.entries(MODULES)) {
    api[name] = (data = {}) => {
        const cookie = typeof data.cookie === 'string' ? cookieToJson(data.cookie) : data.cookie;
        return mod({ ...data, cookie }, request);
    };
}

/**
 * 上游 server 启动时的初始化（generateConfig.js）：xeapi 公钥 / 匿名 token / neapi 注册。
 * 公钥写到 os.tmpdir()（worker 已重定向到可写目录）。失败不致命：搜索/歌词走 weapi，不依赖 xeapi。
 */
let initialized = null;
async function ensureConfig() {
    if (initialized) return initialized;
    initialized = (async () => {
        const fs = require('fs');
        const path = require('path');
        const os = require('os');
        const tmp = os.tmpdir();
        global.cnIp = global.cnIp || generateRandomChineseIP();
        try {
            // xeapi 公钥必须最先：register_anonimous / song_url_v1 都依赖它
            let current = {};
            try {
                current = JSON.parse(fs.readFileSync(path.resolve(tmp, 'xeapi_public_key'), 'utf-8'));
            } catch (_) {}
            const fresh = current && (current.sk || current.publicKey) && (!current.nextUpdateTime || Date.now() < current.nextUpdateTime);
            let publicKey = fresh ? current : null;
            if (!publicKey) {
                publicKey = await fetchXeapiPublicKey(current.version || '', global.deviceId || '');
            }
            fs.writeFileSync(path.resolve(tmp, 'xeapi_public_key'), JSON.stringify(publicKey), 'utf-8');
        } catch (e) {
            console.error('[netease] xeapi public key failed:', e.message);
        }
        try {
            const res = await api.registerAnonimous({});
            const cookieObj = typeof res.body.cookie === 'string' ? cookieToJson(res.body.cookie) : res.body.cookie;
            if (cookieObj && cookieObj.MUSIC_A) {
                fs.writeFileSync(path.resolve(tmp, 'anonymous_token'), cookieObj.MUSIC_A, 'utf-8');
            }
        } catch (e) {
            console.error('[netease] anonymous token failed:', e.message);
        }
        try {
            const current = loadNeapiKey();
            await registerNeapikey({ version: current ? current.version : 0, behavior: current ? 'update' : 'open' }, null);
        } catch (e) {
            // neapi 只被少数新接口使用；搜索/歌词/播放 URL 都不走它，失败可忽略
            console.error('[netease] neapi register skipped:', e.message);
        }
    })();
    return initialized;
}

/**
 * 拉取 xeapi 公钥（复刻 register_xeapikey.js，但接受服务端新格式 {publicKey, version, nextUpdateTime}）。
 * 上游 4.41.1 的校验要求 publicKey.sk，4.42.0 修了但 engines 要 node>=22。
 */
async function fetchXeapiPublicKey(currentKeyVersion, deviceId) {
    const nonce = Array.from({ length: 16 }, () => Math.floor(Math.random() * 10)).join('');
    const timestamp = String(Date.now());
    const data = {
        appVersion: '9.5.61', currentKeyVersion, deviceId: deviceId || '', nonce, os: 'android', requestType: 'active',
        signature: encrypt.xeapiSign(timestamp, nonce), t1: '', t2: '', timestamp, uid: '',
    };
    const res = await axios({
        method: 'POST',
        url: APP_CONF.apiDomain + '/api/bsr/sk/get',
        headers: {
            'User-Agent': 'NeteaseMusic/9.5.61.260802021928(9005061);Dalvik/2.1.0 (Linux; U; Android 12; HBN-AL00 Build/cd737a2.0)',
            Cookie: deviceId ? `deviceId=${encodeURIComponent(deviceId)}` : '',
        },
        data: new URLSearchParams(data).toString(),
        proxy: false,
    });
    const d = res.data && res.data.data;
    if (!d || !d.encryptedData) throw new Error('xeapi public key request failed: ' + JSON.stringify(res.data).slice(0, 200));
    if (d.signature && encrypt.xeapiSign(d.timestamp, nonce) !== d.signature) {
        throw new Error('xeapi public key response signature mismatch');
    }
    const publicKey = encrypt.xeapiDecryptPublicKey(d.encryptedData);
    if (!publicKey.sk && !publicKey.publicKey) throw new Error('xeapi public key response missing key');
    return { ...publicKey, deviceId: deviceId || '' };
}

api.ensureConfig = ensureConfig;
module.exports = api;
