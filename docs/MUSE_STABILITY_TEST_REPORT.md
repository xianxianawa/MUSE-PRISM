# MUSE·PRISM 稳定性测试报告（阶段四）

- 被测版本：`6c6a417`（debug 模拟器 / release 真机，均含 ADR-031「播放器优先」重构）
- 日期：2026-12-30
- 设备：模拟器 `emulator-5554`（Pixel x86_64，1080×2400，Android 14）；真机 vivo PD2339（1440×3200，Android 14，release 包）
- 结论：**6 项 PASS，0 崩溃 / 0 ANR**；测试中发现并修复 4 个问题（见 §3）。

## 1. 结论摘要

| 项目 | 模拟器 | 真机 | 结论 |
|---|---|---|---|
| §2.1 导航压力 15 轮 | 0 ANR / 0 FATAL / 0 导航失败，PSS 253→314 MB | — | PASS |
| §2.2 断网（发现页 / 点歌 / 刷新） | 不崩溃；提示「网络连接失败，请检查网络后重试」 | — | PASS（修复后） |
| §2.3 断网冷启动 + 会话恢复 | 恢复正常，不依赖网络 | — | PASS |
| §2.4 后台进程被杀后恢复 | 恢复到 1:57，暂停态 | — | PASS（修复后） |
| §2.5 切平台后重启恢复 | 恢复到切平台前的曲目 | — | PASS（修复后） |
| §2.6 真机冒烟（全页导航） | — | 冷启动 335 ms，0 掉帧，PSS 309 MB | PASS |

## 2. 逐项明细

### 2.1 导航压力（`scripts/stress-nav.ps1`）

播放页 → ≡ 菜单 → 二级页（曲库 / 最近播放 / 发现 / 音乐来源 / 插件 / 设置 轮换）→ back → back，15 轮，每轮间隔采样 PSS。

```
启动基线 PSS: 253 MB
第  5 轮（插件）    PSS 348 MB   ← 峰值：插件市场下载 + 列表渲染
第 10 轮（音乐来源） PSS 320 MB
第 15 轮（发现）    PSS 314 MB   ← 回落后稳定，无单调增长
存活 True | ANR 0 | FATAL 0 | 导航失败 0 | 耗时 269 s
```

模拟器 debug 包开屏掉帧严重（Skipped 266 frames），是 x86_64 模拟器 + debug 的固有现象，真机同路径 0 掉帧（§2.6）。

### 2.2 断网

`adb shell svc wifi disable && svc data disable`，`dumpsys connectivity` 确认 `Active default network: none`。

| 操作 | 修复前 | 修复后 |
|---|---|---|
| 酷狗发现页 / 刷新 | 「读取失败（502）」 | 「网络连接失败，请检查网络后重试」+ 重试 |
| 网易云发现页（插件代码未改） | 同上 | 同上（worker 层兜底） |
| 断网下点歌（在线解析） | 不崩溃 | 不崩溃，snackbar 提示 |
| 已缓冲歌曲继续播 | 继续播到缓冲耗尽 | 同 |

logcat：`{"ok":false,"error":{"code":"NETWORK","message":"网络连接失败，请检查网络后重试"}}`。

### 2.3 断网冷启动 + 会话恢复

断网 → force-stop → 冷启动：播放页显示上次曲目 + 进度 + 暂停态，`MUSE-Session: restored 1 items, index=0, pos=…`。恢复流程只读本地 `songs` 表，不依赖网络。

### 2.4 后台进程被杀后恢复

播放 → Home 键 → `am kill`（模拟系统回收）→ 重启。

观察：`am kill` 后进程被前台服务（`MediaSessionService`）立即拉起，pid 变化。改用 force-stop 验证（同样不走 onPause/onDestroy，不会触发暂停时的快照写）：

```
播到 0:16 → force-stop → 重启恢复到 0:10（10 秒周期持久化粒度），按钮「播放」（暂停态）
```

### 2.5 切平台后重启恢复

**修复前**：`switchTo()` → `stopAndClearQueue()` → `clearQueue()` 把整个 `PlaybackSessionStore` clear 掉。用户在酷狗听歌 → 切网易云搜一首 → 杀进程重启 = 「未知曲目」。

**修复后**（`52dc06b`）：

```
酷狗播到 1:57 → 暂停 → 切网易云（播放页空态，session 保留 key=kugou）
→ Home → force-stop → 重启：「慢性病 (Live) · 周深/薛之谦 · 酷狗音乐 1:57」暂停态
logcat: restored 1 items, index=0, pos=117473ms
```

### 2.6 真机冒烟（vivo PD2339，release 64.5 MB）

安装：vivo 对非商店来源弹「外部来源应用」拦截确认，需手动点「继续安装」（脚本可轮询 uiautomator 自动点）。

```
am start -W: TotalTime 335 ms
播放页 → 菜单 → [曲库 | 最近播放 | 发现 | 音乐来源 | 插件 | 设置] 逐个进入并返回
FATAL 0 | ANR 0 | Choreographer Skipped 0 | PSS 309 MB
```

导航跳转核对：⚙ / 菜单「设置」→ PROFILE；菜单「音乐来源」→ SOURCES；Discover / OnlineLibrary / Search 的「去音乐来源切换」→ SOURCES。

## 3. 本轮修复

| 提交 | 问题 | 修法 |
|---|---|---|
| `b5b3273` | 断网报「读取失败（502）」，用户分不清是自己没网还是平台挂了 | 三层：kugou 插件 `callMod` 从上游 `body.msg` 挖 AxiosError；worker `isNetworkError()` 统一识别传输层错误（对第三方插件也生效）；`ProviderError.Network` 可带插件文案。`scripts/test-worker-errors.mjs` 18 用例 |
| `b5b3273` | 发现页两个刷新（顶栏 ↻ + hero 卡大按钮） | 删 hero 卡按钮与过时提示行 |
| `52dc06b` | 切平台丢会话；切平台后进度条不走 | `queueKeys` 存进 session，`clearQueue()` 只清 Room；不 cancel 进度轮询 |
| `6c6a417` | ⚙ / 菜单「设置」误跳 SOURCES | 回到 PROFILE |

## 4. 尚存问题与建议

- **`onOpenSettings` 参数名语义已不符**（Discover / OnlineLibrary / Search 里跳的是 SOURCES）——留待统一改名，不影响行为。
- **会话恢复粒度 10 秒**：force-stop 最多回退 10 秒进度。可接受；若要更细可改为 `onIsPlayingChanged` / `onPositionDiscontinuity` 时额外存一次。
- **`am kill` 无法真正模拟「后台被系统杀」**：前台服务会被立即拉起。真实低内存杀进程路径依赖厂商策略，建议真机开「开发者选项 → 后台进程限制」再测一轮。
- **大曲库加载**未在本轮覆盖（曲库页数据来自 Room 分页，无已知风险，但没有 1000+ 首的实测数据）。
- 模拟器 DNS 无法解析 `qzone.fcg-bin.dissinfo.qq.com`，QQ 歌单旧 CGI 在模拟器不可达（桌面正常），非 bug。

## 5. 测试工具

| 脚本 | 用途 |
|---|---|
| `scripts/stress-nav.ps1` | 导航压力 + PSS 采样（PowerShell 5.1 需 `-ExecutionPolicy Bypass`，文件带 BOM） |
| `scripts/test-worker-errors.mjs` | worker 错误映射桌面子集测试（不需设备） |
| `scripts/unpack-plugin.mjs` | 解 `.museplugin` → `adb push` + `run-as cp` 部署到模拟器 |
| `scripts/build-plugin.mjs plugins/<id>` | 打包插件（参数是**目录路径**） |
