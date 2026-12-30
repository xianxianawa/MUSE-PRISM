// 模拟器 UI 测试：dump 当前页面所有文本 + 可点击节点
const { execFileSync } = require('child_process');
const fs = require('fs'), os = require('os'), path = require('path');
const ADB = 'D:\\Android\\sdk\\platform-tools\\adb.exe', S = 'emulator-5554';
const adb = (...a) => execFileSync(ADB, ['-s', S, ...a], { encoding: 'utf8' });
function dump() { adb('shell', 'uiautomator', 'dump', '/sdcard/ui.xml'); const t = path.join(os.tmpdir(), 'ui_e.xml'); execFileSync(ADB, ['-s', S, 'pull', '/sdcard/ui.xml', t], { stdio: 'ignore' }); adb('shell', 'rm', '/sdcard/ui.xml'); return fs.readFileSync(t, 'utf8'); }
const sleep = (ms) => execFileSync(process.execPath, ['-e', `setTimeout(()=>{},${ms})`]);
const shot = (name) => { adb('shell', 'screencap', '-p', '/sdcard/s.png'); execFileSync(ADB, ['-s', S, 'pull', '/sdcard/s.png', 'docs/screenshots/' + name], { stdio: 'ignore' }); adb('shell', 'rm', '/sdcard/s.png'); };
const nodes = (x) => [...x.matchAll(/<node[^>]*text="([^"]*)"[^>]*clickable="(true|false)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"/g)]
    .map(m => ({ t: m[1], clickable: m[2] === 'true', x1: +m[3], y1: +m[4], x2: +m[5], y2: +m[6] }))
    .filter(n => n.t || n.clickable);

const cmd = process.argv[2] || 'dump';
(async () => {
    if (cmd === 'tab') { adb('shell', 'input', 'tap', process.argv[3], process.argv[4]); await sleep(2500); }
    if (cmd === 'tap') { adb('shell', 'input', 'tap', process.argv[3], process.argv[4]); await sleep(2500); }
    if (cmd === 'shot') { shot(process.argv[3]); console.log('shot ' + process.argv[3]); return; }
    const list = nodes(dump());
    // 只打印有文字的，按 y 排
    list.filter(n => n.t).forEach(n => console.log(`  '${n.t.slice(0, 60)}' [${n.x1},${n.y1}]${n.clickable ? ' *' : ''}`));
})();
