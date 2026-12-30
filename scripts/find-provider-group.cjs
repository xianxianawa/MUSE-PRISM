// 模拟器 UI 测试辅助：慢滚搜索结果列表找某个 provider 的分组标题，并打印其下的歌曲
// 用法：node scripts/find-provider-group.cjs <providerId> [maxScrolls]
// 搜索页分组标题显示的是插件 display.name（酷狗音乐 / 网易云音乐 / 塞壬唱片 / QQ 音乐），
// 这里同时匹配 id 和已知 display name。
const { execFileSync } = require('child_process');
const fs = require('fs');
const os = require('os');
const path = require('path');

const ADB = 'D:\\Android\\sdk\\platform-tools\\adb.exe';
const S = 'emulator-5554';
const target = process.argv[2] || 'msr';
const maxScrolls = Number(process.argv[3] || 12);
const DISPLAY_NAMES = { kugou: '酷狗音乐', netease: '网易云音乐', msr: '塞壬唱片', qqmusic: 'QQ 音乐' };
const titleSet = new Set([target, DISPLAY_NAMES[target]].filter(Boolean));

const adb = (...args) => execFileSync(ADB, ['-s', S, ...args], { encoding: 'utf8' });
function dump() {
    adb('shell', 'uiautomator', 'dump', '/sdcard/ui.xml');
    const tmp = path.join(os.tmpdir(), 'ui_e.xml');
    execFileSync(ADB, ['-s', S, 'pull', '/sdcard/ui.xml', tmp], { stdio: 'ignore' });
    adb('shell', 'rm', '/sdcard/ui.xml');
    return fs.readFileSync(tmp, 'utf8');
}
function texts(x) {
    const out = [];
    const re = /<node[^>]*text="([^"]{1,60})"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/g;
    let m;
    while ((m = re.exec(x))) out.push({ t: m[1], x1: +m[2], y1: +m[3], x2: +m[4], y2: +m[5] });
    return out;
}

console.log('键盘: ' + (adb('shell', 'dumpsys', 'input_method').match(/mInputShown=\w+/) || [''])[0]);
let found = false;
for (let i = 0; i < maxScrolls && !found; i++) {
    const list = texts(dump());
    const hdr = list.find((n) => titleSet.has(n.t) && n.y1 > 300 && n.y1 < 1900);
    if (hdr) {
        found = true;
        console.log(`=== ${target} 分组 y=${hdr.y1} (第 ${i} 次滚动) ===`);
        list.filter((n) => n.y1 >= hdr.y1 && n.y1 < hdr.y1 + 320).slice(0, 6).forEach((n) => console.log(`  '${n.t}' y=${n.y1}`));
        break;
    }
    adb('shell', 'input', 'swipe', '540', '1500', '540', '1100', '600');
    execFileSync(process.execPath, ['-e', 'setTimeout(()=>{},700)']);
}
if (!found) {
    const list = texts(dump());
    const known = new Set([...Object.keys(DISPLAY_NAMES), ...Object.values(DISPLAY_NAMES)]);
    console.log(`${maxScrolls} 次未找到 ${target} header; 当前可见 provider 标题: ` + list.filter((n) => known.has(n.t)).map((n) => `${n.t}@${n.y1}`).join(', '));
    console.log('屏幕末尾: ' + list.slice(-6).map((n) => n.t).join(' | '));
}
