# Rhine 客户端架构研究

> 依据：`docs/ARCHITECTURE.md`、`docs/插件系统.md`、README §从源码构建、§图形后端、Flutter 仓库目录结构。
> 研究对象：主仓库（Qt/C++，751★）与 Android 仓库（`Rhine-Music-Database-Flutter`，5,760 commits）。

## 1. 技术栈事实

| 层 | 主仓库（桌面/iOS） | Android 仓库（Flutter） |
| --- | --- | --- |
| 语言 | C++（GitHub 主语言标记） | Dart + 保留的 C++ |
| UI | Qt 6.12 / QML + 自研 NativeHUD + RhiScene | Flutter（`lib/`、`pubspec.yaml`、`integration_test/`） |
| 渲染后端 | Vulkan / D3D12 / OpenGL / Metal（Qt RHI） | Flutter 渲染 + 保留的 Qt 子模块 |
| 音频 | FFmpeg（Win/Linux）、AVPlayer（macOS/iOS） | 未核实（Flutter 侧） |
| 插件运行时 | Node.js Worker（桌面 QProcess / iOS NodeMobile） | **保留了 `MusicBridge/`**，推测仍用 NodeMobile |
| 构建 | CMake + Ninja + npm（`npm run build`） | CMakeLists.txt 仍存在 + Flutter 工具链 |
| 平台目录 | — | `android/`、`linux/`、`ohos/`（鸿蒙） |
| 依赖体积 | Windows 安装包 ~114 MB | APK ~114 MB（含 FFmpeg + Qt/Flutter + Node） |

**Android 仓库的本质**：从主仓库 fork 后**叠加** Flutter 层，而不是重写。保留了 `Qt/`、`MusicBridge/`、`CMakeLists.txt`、`FidelityFX-SDK` 子模块、`Rhine-Plugin-Market` 子模块。这意味着：
- Android 版**继承了全部 Node.js 插件运行时**及其安全边界问题。
- APK 体积 114 MB 与桌面版相当，对移动端偏大。
- 两套 UI 技术（QML + Flutter）并存，维护成本高。

## 2. Host 组合架构

```
                    ┌──────────────────────────────────────────┐
                    │ Host（权威）                               │
                    │  MusicProviders · AccountService · Cache  │
                    │  PlaybackService（桌面独立进程/移动端进程内）│
                    └───────┬──────────────────────────────────┘
                            │
        ┌───────────────────┼────────────────────┐
        ▼                   ▼                    ▼
   ProviderRegistry     StorageService      PlatformService
   ├ local（core）                                 
   ├ siren（core）                                 
   └ 第三方插件 ──► BridgeProcess ──► Node Worker ──► 适配器 ──► 上游
```

### 2.1 Host 职责

- 持有 `MusicProviders`，负责请求合并、缓存、账号代数、现有 UI/IPC 入口。
- **排队时只传请求标识**，执行时重新获取凭据（避免凭据过期后用旧值）。
- 关闭时先断开进程回调，再结束运行时。

### 2.2 播放服务

| 平台 | 模式 | 说明 |
| --- | --- | --- |
| 桌面在线模式 | **独立进程** `PlaybackService` | GUI 通过 `PlaybackConnection` 发送命令并持有快照；服务持有权威队列、播放设备、播放缓存；GUI 断开通常触发服务关闭 |
| 桌面离线自测 / iOS / Android | **进程内** | GUI、Host、播放器在同一进程 |

**MUSE 对应**：Android 只有进程内 `MediaSessionService` 一种模式，但"服务持有权威队列、UI 持有快照"的设计原则应保留。

### 2.3 存储与缓存

- 统一缓存管理 + SQLite 持久化（v1.3.25 起，`RHINE_ENABLE_SQL_CACHE`）。
- **单写入边界**：缓存写入由服务独占。
- 歌词和封面各自独立策略。
- 本地资料库使用 TagLib 读标签，索引独立于 Host。

## 3. 渲染架构（仅记录，不移植）

- Engine 驱动状态和帧 → NativeHUD 生成绘制命令与命中区 → RhiScene 消费场景数据。
- Qt Quick、呈现窗口、FSR、FG 留在应用目标；播放服务**不链接** RhineCore、QML 或渲染资源。
- 抗锯齿：FXAA / SSAA(2x) / MSAA(8x) / TAA；上采样：EASU+RCAS / FSR3；帧生成。
- 性能策略：窗口遮挡/静止时渲染休眠；3D 远距离 LOD；自动滚动时动态分辨率；HUD 局部重绘；纹理复用；减少后台唤醒与写盘。

**MUSE 对应**：Compose 自带渲染优化，MUSE 不需要自建渲染管线。但"静止时不做无效渲染""按需加载/释放资源"的思想适用于 Compose（如 `LazyColumn`、`derivedStateOf`、避免无谓重组）。

## 4. 身份、更新与诊断

- `AppIdentity` 提供版本和提交标题。
- 更新器随 NativeHud 构造，正式版在线启动 8 秒后按偏好检查（可 `RHINE_ENABLE_UPDATER=OFF`）。
- Sentry 按进程初始化，10% 采样（可 `RHINE_ENABLE_SENTRY=OFF`）。
- Crashpad 本地诊断独立于 Sentry。

## 5. 发行渠道

| 渠道 | 内容 |
| --- | --- |
| `community`（默认） | 全功能：插件、更新器、Sentry、DSP、SQL 缓存、D3D12、FidelityFX |
| `appstore`（iOS） | 仅 DSP + SQL 缓存；禁用更新器和 Sentry；默认只注册 Apple Music；**不打包 MusicBridge / NodeMobile / 插件** |
| `core-only`（默认构建） | 保留插件系统但无预装插件 |
| `--plugins=full` | 预装全部第三方插件 |

**`appstore` 渠道的存在很说明问题**：当需要过审时，Rhine 自己也把 Node 运行时和第三方逆向插件**全部剥离**，只保留官方 MusicKit。这从侧面印证了这些插件的合规风险。

## 6. 测试策略（可借鉴）

- `npm test` 离线测试覆盖：播放状态、账号隔离、输入法交互、窗口行为、依赖锁定、打包资源。
- `ctest -R '^qt_(provider_|plugin_)'`：来源注册/移除、账号隔离、市场解析、安装事务、登录后初始化。
- `check-contract-freeze.cjs`：**契约锁**，SDK 变更必须显式更新。
- `check-provider-literals.cjs`：禁止 Qt 层出现 provider 字面量（强制依赖抽象）。
- 测试用**匿名 fixture**，不依赖真实账号。
- 文档诚实声明："**无法替代真实账号、在线音源及跨平台实机测试**"。

## 7. MUSE 架构映射

| Rhine | MUSE（Kotlin 原生） |
| --- | --- |
| Host（权威状态） | `PlaybackService`（MediaSessionService）持有队列、播放器、缓存；UI 通过 `MediaController` + `StateFlow` 持有快照 |
| MusicProviders / ProviderRegistry | `core/provider/ProviderRegistry`：注册 `MusicProvider` 实现，管理启用/禁用 |
| Node Worker + 适配器 | **移除**。Provider 是编译期 Kotlin 类，通过 Hilt 注入 |
| BridgeProcess IPC | **移除**。同进程直接调用 |
| AccountService（钥匙串/DPAPI） | `EncryptedSharedPreferences` + Android Keystore；每 Provider 独立命名空间 |
| SQLite 缓存 | Room：`cache` 表 + `provider_id` + `account_scope` 列；歌词/封面独立表 |
| PlaybackService 进程 | `MediaSessionService`（系统自动提升前台） |
| TagLib 本地资料库 | `MediaStore` + `MediaMetadataRetriever` + 自解析 ID3v2/FLAC |
| Qt RHI 渲染 | Jetpack Compose + Material 3 |
| Sentry | **不接入** |
| 更新器 | 可选：GitHub Release 检查（后期） |
| 契约锁 / provider 字面量检查 | Kotlin `interface MusicProvider` 作为契约 + 单元测试验证 Provider 隔离 |
| `appstore` 渠道 | MUSE 本身就只做合规音源，无需渠道区分 |
