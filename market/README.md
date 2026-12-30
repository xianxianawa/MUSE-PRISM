# MUSE 自建插件市场

此目录由 `scripts/build-muse-market.mjs` 生成，App 默认市场指向本目录（jsDelivr 镜像为主、raw 为备）。

- `index-v6.json`：App 当前默认读取的版本化索引（避开 jsDelivr @main 旧缓存）；`index.json` 保留为通用入口，旧 `index-v2.json` ~ `index-v5.json` 与旧包保留给旧客户端
- `packages/*.museplugin`：可直接安装的插件包（ZIP，含 manifest 与文件 sha256 清单）；新包文件名带 8 位内容哈希（`<id>-<version>-<sha8>.museplugin`），避免 CDN 对同名文件缓存旧字节导致 size/sha256 校验失败；旧无后缀包名保留给旧索引
- `plugins/<id>/manifest.json`：兼容性预筛用

来源：
- MUSE 官方插件：`plugins/msr`（塞壬唱片）——我们自己加的，其余不再上架（旧 MUSE netease / kugou / qqmusic 均被 Rhine 较新版本替代）
- Rhine 插件市场（[Rhine-Music-Database/Rhine-Plugin-Market](https://github.com/Rhine-Music-Database/Rhine-Plugin-Market)，MIT）：
  rymusic 0.5.4；其余在线音源由下面的修复版覆盖
  逐个文件按 manifest 的 sha256/size 校验后原样重新打包；包内 LICENSE / THIRD-PARTY-NOTICES / sbom 等声明文件保留。
- PRISM 修复版（`market-overrides/`）：**msr 1.0.1 / netease 2.1.10 / qq 2.1.1 / kugou 2.1.2 / bodian 0.1.9 / bilibili 1.9.4**。
  bilibili 1.9.4 在 1.9.3（2026 风控参数 / 412 回退 / Cookie 去重 / 新 CDN 放行并优先 bilivideo / 最新音乐）之上支持**分 P 视频**：
  收藏夹与「我喜欢的音乐」把一个视频的 P1..Pn 展开成多首（`aid`、`aid_p2`…），播放时按所选 P 取对应 cid；其余修复见 `market-overrides/README.md`、`docs/plugin-audit/`。

插件不随 APK 内置：App 默认只有本地音乐，在线音源由用户在本市场按需安装（Android 可见 6 个，rymusic 仅桌面平台自动隐藏）。

重新生成：

```bash
node scripts/build-muse-market.mjs
# 国内网络：NODE_USE_ENV_PROXY=1 HTTPS_PROXY=http://127.0.0.1:7890 node scripts/build-muse-market.mjs
```
