// 扫描 dist/src 里 nodejs-mobile (Node 18, --without-intl) 可能不兼容的调用
const fs = require('node:fs');
const path = require('node:path');
const root = path.join(__dirname, 'node_modules', '@yakult-green-tea', 'qq-music-api', 'dist', 'src');
const checks = [
    ['TextDecoder(opts)', /TextDecoder\(\s*['"]\w+['"]\s*,\s*\{/],
    ['toLocale*', /\.toLocale\w*\(/],
    ['Intl.', /\bIntl\./],
    ['String.normalize', /\.normalize\(\s*['"]NF/],
    ['toString(utf16/ucs2/latin1/base64url)', /\.toString\(\s*['"](utf16\w*|ucs2|latin1|base64url|hex)['"]/],
    ['crypto.hash()', /\bcrypto\.hash\(/],
    ['structuredClone', /\bstructuredClone\(/],
    ['Array.fromAsync', /Array\.fromAsync/],
    ['fetch(', /(?<![\w$.])fetch\(/],
    ['AbortSignal.timeout', /AbortSignal\.timeout/],
    ['Blob/File', /\bnew (Blob|File)\(/],
    ['node:test', /node:test/],
    ['using', /^\s*(?:await\s+)?using\s+\w+\s*=/m],
    ['Symbol.dispose', /Symbol\.dispose/],
    ['Error cause', /new \w*Error\([^)]*\{\s*cause/],
    ['Object.groupBy', /Object\.groupBy/],
    ['String.isWellFormed', /isWellFormed|toWellFormed/],
];
const hits = new Map();
const walk = (dir) => {
    for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
        const f = path.join(dir, e.name);
        if (e.isDirectory()) { walk(f); continue; }
        if (!f.endsWith('.js')) continue;
        const c = fs.readFileSync(f, 'utf8');
        for (const [name, re] of checks) {
            if (re.test(c)) {
                if (!hits.has(name)) hits.set(name, []);
                hits.get(name).push(path.relative(root, f));
            }
        }
    }
};
walk(root);
for (const [name, files] of hits) console.log(`${name}\n  ${files.slice(0, 6).join('\n  ')}${files.length > 6 ? `\n  …+${files.length - 6}` : ''}`);
if (!hits.size) console.log('（无命中）');
