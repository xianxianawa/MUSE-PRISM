# MUSE 自建插件市场

此目录由 `scripts/build-muse-market.mjs` 生成，App 默认市场指向本目录（jsDelivr 镜像为主、raw 为备）。

- `index-v4.json`：App 当前默认读取的版本化索引（避开 jsDelivr @main 旧缓存）；`index.json` 保留为通用入口，旧 `index-v2.json` / `index-v3.json` 与旧包保留给旧客户端
- `packages/*.museplugin`：可直接安装的插件包（ZIP，含 manifest 与文件 sha256 清单）
- `plugins/<id>/manifest.json`：兼容性预筛用

来源：
- MUSE 官方插件：`plugins/msr`（塞壬唱片）——我们自己加的，其余不再上架（旧 MUSE netease / kugou / qqmusic 均被 Rhine 较新版本替代）
- Rhine 插件市场（[Rhine-Music-Database/Rhine-Plugin-Market](https://github.com/Rhine-Music-Database/Rhine-Plugin-Market)，MIT）：
  netease 2.1.9 / qq 2.1.0 / kugou 2.1.1 / bodian 0.1.8 / rymusic 0.5.4
  逐个文件按 manifest 的 sha256/size 校验后原样重新打包；包内 LICENSE / THIRD-PARTY-NOTICES / sbom 等声明文件保留。
- MUSE 修复版（`market-overrides/`）：**bilibili 1.9.3**（基于上游 1.9.1 + PR #22 重定向修复，由 MUSE 打补丁：
  补 2026 风控参数 `dm_img_*` / `avid` / `web_location`、412 时回退旧 playurl、Cookie 去重、放行 `*.mountaintoys.cn`
  等新 CDN 并优先使用 `bilivideo` 备用地址；发现页「音乐分区」改为真正不同的「最新音乐」）；LICENSE 仍为 MIT，补丁与说明见 `market-overrides/README.md`。

插件不随 APK 内置：App 默认只有本地音乐，在线音源由用户在本市场按需安装（Android 可见 6 个，rymusic 仅桌面平台自动隐藏）。

重新生成：

```bash
node scripts/build-muse-market.mjs
# 国内网络：NODE_USE_ENV_PROXY=1 HTTPS_PROXY=http://127.0.0.1:7890 node scripts/build-muse-market.mjs
```
