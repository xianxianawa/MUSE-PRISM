# 贡献指南

MUSE·PRISM 是个人项目，欢迎提 Issue 和 PR。几条约定：

## 提 Issue

- **音源失效**（搜索 / 播放 / 登录报错）：请附上平台、操作、错误提示原文、`adb logcat | grep MUSE-NODE` 的相关行（**去掉 cookie / token 等凭据**）。
- **崩溃 / ANR**：附机型、Android 版本、复现步骤、`logcat -b crash` 输出。
- **UI 问题**：附截图 + 系统字体大小 / 深色模式状态。

## 提 PR

1. Fork → 新建分支（`fix/xxx` 或 `feat/xxx`）。
2. 改动尽量小而聚焦，一个 PR 一件事。
3. 提交前：
   ```bash
   ./gradlew test                        # JVM 单元测试
   node scripts/test-worker-errors.mjs   # worker 错误映射
   ```
   改了插件（`plugins/*/plugin.js`）的话：`node --check plugins/<id>/plugin.js` 并把 `plugin.json` 的 `version` 升一位 patch。
4. Commit message 用中文或英文均可，首行 `type(scope): 摘要`（`feat` / `fix` / `docs` / `chore` / `refactor`）。
5. PR 描述里说明**改了什么、为什么、怎么验证的**。验证需要设备的话写清步骤。

## 代码约定

- **换行**：仓库统一 LF（`.gitattributes` 已声明），`*.bat` 例外。
- **不要手改生成物**：
  - `app/src/main/assets/nodejs/rhine-compat.cjs` ← 源在 `scripts/rhine-compat.src.cjs`，用 `node scripts/build-rhine-compat.mjs` 重新生成
  - `plugins/*/.build/`、`build-plugins/`、`market/` 是打包产物，已 gitignore
- **架构决策**：影响模块边界 / 数据流 / 依赖选型的改动，先在 `docs/MUSE_IMPLEMENTATION_DECISIONS.md` 加一条 ADR 再动手。
- **凭据**：任何情况下不要把真实 cookie / token / 账号信息写进代码、测试、日志或文档。`.test-credentials.json` 已 gitignore，但也不该出现在提交里。
- **品牌**：MUSE / PRISM 名称与视觉语言是项目自有，不要引入其他游戏的素材或名称。

## 音源插件开发

插件协议见 `docs/MUSE_PROVIDER_TECH_DESIGN.md` 与 `app/src/main/assets/nodejs/worker.cjs` 的 `dispatch()`。最小插件示例在 `plugins/echo/`。

- 宿主与插件之间是 JSON-line 协议（stdin / stdout），插件抛的 `Error` 若 `code` 是大写串（如 `AUTH_EXPIRED` / `NETWORK` / `RATE_LIMITED`）会映射成 `ProviderError` 子类，UI 据此给不同提示。
- 传输层错误（断网 / DNS / 连接拒绝）worker 会自动识别成 `NETWORK`，插件不必自己判断；但若插件的 HTTP 库把错误包成了业务码（如上游统一兜底 502），需要在插件层先把原始错误挖出来（参考 `plugins/kugou/plugin.js` 的 `callMod` + `failIfNetwork`）。

## 许可证

本项目以 [MIT License](LICENSE) 发布。提交 Pull Request 即表示你同意自己的贡献以同一许可证发布。
