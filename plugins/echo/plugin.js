'use strict';
// MUSE echo 测试插件：验证插件加载、分发、凭据注入、cookie 回写全链路。
// 不是真实音源，所有数据都是固定的。

module.exports = function create(host) {
    const log = host.log || (() => {});
    log('echo plugin created', host.pluginDir);

    return {
        async dispatchNative(op, args, ctx) {
            log('echo op=' + op, 'creds=' + Object.keys(ctx.credentials || {}).join(','));
            switch (op) {
                case 'echo':
                    return { op, args, receivedCredentials: Object.keys(ctx.credentials || {}) };
                case 'ping':
                    return { pong: true, node: process.version, pluginVersion: host.manifest.version };
                case 'search': {
                    const q = String((args && args.keyword) || '').trim();
                    const page = (args && args.page) || 1;
                    return {
                        items: [
                            { id: 'echo-1', title: q ? `Echo: ${q}` : 'Echo song', artist: 'MUSE Test', album: 'Echo Album', durationMs: 180000 },
                            { id: 'echo-2', title: 'Second result', artist: 'MUSE Test', album: 'Echo Album', durationMs: 240000 },
                        ],
                        total: 2, page, more: false,
                    };
                }
                case 'lyrics': {
                    return {
                        source: 'echo',
                        timing: 'LINE',
                        lines: [
                            { startMs: 0, text: 'First line from echo plugin' },
                            { startMs: 3000, text: 'Second line from echo plugin' },
                            { startMs: 6000, text: 'Third line from echo plugin' },
                        ],
                    };
                }
                case 'setCookie':
                    // 模拟登录接口：设置 MUSIC_U 并期望 Kotlin 侧回写
                    ctx.setCredential('MUSIC_U', 'echo-token-' + Date.now());
                    return { ok: true };
                case 'authExpired':
                    throw { code: 'AUTH_EXPIRED', message: '模拟登录过期' };
                case 'rateLimited':
                    throw { code: 'RATE_LIMITED', message: '模拟限流', retryAfterMs: 3000 };
                case 'crash':
                    throw new Error('插件内部异常');
                default:
                    throw { code: 'UNSUPPORTED', message: 'echo 插件不支持: ' + op };
            }
        },
    };
};
