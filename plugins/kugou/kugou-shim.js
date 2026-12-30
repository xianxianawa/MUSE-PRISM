// esbuild 入口：静态引用 KuGouMusicApi 1.6.3 的模块，替代 main.js 的 fs.readdirSync 动态 require。
// 只打包 MUSE 用到的接口 + util/，不带 server.js / express / dotenv。
// 注意：所有 require 必须是字面量，esbuild 才能静态分析；不要用模板字符串拼路径。
//
// 上游模块签名统一为 (params, useAxios) => Promise<{status, body, cookie[], headers}>，
// 和网易云完全一致。main.js 的包装只是 cookie 字符串→对象 + 注入 createRequest。
'use strict';

const axios = require('axios');
const request = require('./upstream/util/request.js');
const util = require('./upstream/util/util.js');

// 只注册我们用到的接口（按需增删）
const MODULES = {
    search: require('./upstream/module/search.js'),
    songUrl: require('./upstream/module/song_url.js'),
    lyric: require('./upstream/module/lyric.js'),
    registerDev: require('./upstream/module/register_dev.js'),
    loginQrKey: require('./upstream/module/login_qr_key.js'),
    loginQrCheck: require('./upstream/module/login_qr_check.js'),
    userDetail: require('./upstream/module/user_detail.js'),
    playlistTrackAll: require('./upstream/module/playlist_track_all.js'),
    albumSongs: require('./upstream/module/album_songs.js'),
    artistAudios: require('./upstream/module/artist_audios.js'),
    artistAlbums: require('./upstream/module/artist_albums.js'),
    playlistDetail: require('./upstream/module/playlist_detail.js'),
    albumDetail: require('./upstream/module/album_detail.js'),
    artistDetail: require('./upstream/module/artist_detail.js'),
    // 发现页：推荐/分类歌单、歌单分类、新歌、新碟、排行榜（公开内容，匿名可读）
    topPlaylist: require('./upstream/module/top_playlist.js'),
    playlistTags: require('./upstream/module/playlist_tags.js'),
    topSong: require('./upstream/module/top_song.js'),
    topAlbum: require('./upstream/module/top_album.js'),
    rankList: require('./upstream/module/rank_list.js'),
    rankAudio: require('./upstream/module/rank_audio.js'),
    // 用户曲库：我的歌单（含「我喜欢」）、云歌单曲目（M9.1）
    userPlaylist: require('./upstream/module/user_playlist.js'),
    playlistTrackAllNew: require('./upstream/module/playlist_track_all_new.js'),
};

const api = { request, util, axios };
for (const [name, mod] of Object.entries(MODULES)) {
    api[name] = (data = {}) => {
        const cookie = typeof data.cookie === 'string' ? util.cookieToJson(data.cookie) : data.cookie;
        return Promise.resolve(mod({ ...data, cookie: cookie || {} }, request.createRequest));
    };
}

module.exports = api;
