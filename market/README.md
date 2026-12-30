# MUSE 自建插件市场

此目录由 `scripts/build-muse-market.mjs` 生成，App 默认市场指向本目录（GitHub raw / jsDelivr 镜像）。

- `index.json`：插件索引（MUSE 官方插件 + Rhine 插件市场 MIT 插件的镜像）
- `packages/*.museplugin`：可直接安装的插件包（ZIP，含 manifest 与文件 sha256 清单）
- `plugins/<id>/manifest.json`：兼容性预筛用

来源：
- MUSE 官方插件：`plugins/msr`（塞壬唱片）——我们自己加的，其余不再上架（旧 MUSE netease / kugou / qqmusic 均被 Rhine 较新版本替代）
- Rhine 插件市场（[Rhine-Music-Database/Rhine-Plugin-Market](https://github.com/Rhine-Music-Database/Rhine-Plugin-Market)，MIT）：
  netease 2.1.9 / qq 2.1.0 / kugou 2.1.1 / bodian 0.1.8 / bilibili 1.9.1 / rymusic 0.5.4
  逐个文件按 manifest 的 sha256/size 校验后原样重新打包；包内 LICENSE / THIRD-PARTY-NOTICES / sbom 等声明文件保留。

随 APK 内置（`app/src/main/assets/bundled-plugins/`）：msr + Rhine 的 netease / qq / kugou / bodian / bilibili（共 6 个，rymusic 仅桌面平台不内置）。

重新生成：

```bash
node scripts/build-muse-market.mjs
# 国内网络：NODE_USE_ENV_PROXY=1 HTTPS_PROXY=http://127.0.0.1:7890 node scripts/build-muse-market.mjs
```
