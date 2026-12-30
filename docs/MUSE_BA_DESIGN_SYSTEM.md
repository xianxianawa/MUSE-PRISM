# MUSE · 蔚蓝档案（Blue Archive）风格设计系统

> 参考：`ba-frontend-style` v3.4.0（https://github.com/Tommhy0/ba-frontend-style ，参考副本在 `.build-logs/ba-frontend-style/`）。
> 本文是 MUSE 的 Compose 落地规范：所有页面只使用 `core:design` 提供的 BA 主题与组件，不直接照抄 Web CSS，也不引入第二套色板。

## 1. 设计语言要点

- **配色**：藏青 / 深蓝结构 + 青蓝操作面 + 浅蓝背景 + 白色内容卡 + 少量黄色强调；**UI 不使用紫色**。
- **按钮填充只有四种**：青蓝 `#72DAFF`（主操作）、浅蓝 `#EAF4FF`（次操作）、白 `#FFFFFF`、黄 `#FFD340`（确认 / 进入）。
  藏青、深蓝、灰色只用于文字、描边、背景与结构线；错误 / 警告用文字色、图标或描边表达，不用红色「危险」按钮。
- **形状**：内容正立、背景倾斜。斜切（10° 通用按钮 / 30° 强调卡与章节牌）按部件选择；密集列表用平直圆角内容条。
- **字体**：粗体圆润中文黑体（系统无衬线加粗）+ 适度负字距；正文保持可读性。
- **图标**：Material Rounded 图标，统一藏青 / 蓝灰着色，尺寸 20–24dp；选中态品牌蓝。
- **背景**：浅蓝渐变 + 淡网格 + 交点十字 + 细点 + 宽斜向亮带，两层几何亮层 1.25s 往返呼吸（只动背景）。根容器已统一绘制，页面内容透明叠加即可。
- **动效**：按下缩到 0.95（167ms）；尊重「减少动效」设置（`LocalReduceMotion`）。
- **品牌标志**：`BaBrandLogo`（MUSE 生成图）**只在首页顶层使用一次**；其他页面标题用 `MuseTopBar`，不再重复 logo。弹窗 / 设置 / 空态不复制 logo。

## 2. 颜色（`com.muse.core.design.BaColors`）

| 名称 | 色值 | 用途 |
|---|---|---|
| `Navy` | `#2D4C72` | 深蓝结构：标题、章节牌、按钮文字 |
| `Ink` | `#2D4664` | 藏青正文主色 |
| `Icon` | `#466397` | 蓝灰图标 |
| `Muted` / `Muted2` | `#4C5866` / `#5A626E` | 次要文字 |
| `Cyan` | `#72DAFF` | 青蓝主操作面 / 斜边装饰 |
| `CyanDeep` | `#36B7ED` | 进度条 / 选中图标 / 渐变深档 |
| `Blue` | `#128AFA` | 品牌蓝（logo、强调文字、图标选中） |
| `Pale` | `#EAF4FF` | 浅蓝次操作面 / 选中底 |
| `Yellow` / `YellowFill` | `#FFEE00` / `#FFD340` | 强调线 / 黄色确认按钮 |
| `Paper` | `#FFFFFF` | 白卡 / 顶栏 / 底栏 |
| `Sky` / `SkyDeep` | `#EAF4FB` / `#B7E0F6` | 页面底色（根背景已绘制） |
| `Popup` / `PopupHeader` | `#F0F2F3` / `#EEF3F4` | 弹窗面 / 标题带 |
| `InputBg` / `Line` / `LineSoft` / `LineStrong` | `#F3F8FC` / `#D4E2EB` / `#DCE9F2` / `#A6BFD1` | 输入框 / 描边 / 分隔 |
| `DisabledBg` / `DisabledText` | `#DCE3E9` / `#617386` | 禁用态 |
| `ErrorText` / `ErrorContainer` | `#913333` / `#FBE9E9` | 错误文字 / 浅底 |
| `WarningText` / `WarningBg` | `#8A5A00` / `#FFF3D6` | 警告文字 / 浅底 |
| `SuccessText` / `SuccessBg` | `#1F6E5A` / `#E3F7F1` | 成功文字 / 浅底 |

Material `colorScheme` 也已映射好（`primary=Blue`、`surface=Paper`、`background=Sky`、`onSurface=Ink`、`onSurfaceVariant=Muted`、`outline=LineStrong`、`outlineVariant=Line`、`error=ErrorText`…）。**不要再硬编码旧的黑白灰 / 紫 / 橙。**

## 3. 组件（`com.muse.core.design.component.*`）

| 组件 | 说明 |
|---|---|
| `MuseTopBar(title, onBack?, subtitle?, actions)` | BA 白底顶栏 + 左侧三角拼片 + 粗体藏青标题 + 短黄线；返回键自动是浅蓝圆角方块。页面里**固定在最上方**（`Column { MuseTopBar; LazyColumn(weight(1f)) }`） |
| `MuseBottomNav(items, currentRoute, onSelect)` | 白色半透明底栏 + 顶部青线 + 藏青标签 + 黄色选中下划线（根壳层已使用） |
| `BaBackground` / `BaBackdrop` | 背景已由 `MuseApp` 根容器绘制，普通页面**不要**重复铺底 |
| `BaCard(onClick?, accent=true, contentPadding, content)` | 斜切平行四边形白卡（与播放页封面大方块同款）：左青粗斜边 + 左下浅蓝三角 + 右侧渐淡拼片 + 纸片投影；全 app 列表条目 / 面板 / 网格卡统一使用。左右各斜 14dp，内容左右留白 ≥ 18dp |
| `BaSlantCard(onClick?, slant, contentPadding, content)` | 整体斜切的强调卡（顶层入口、精选摘要、hero 区），少量使用 |
| `BaButton(text, onClick, style, enabled, loading, icon, ...)` | 斜切按钮；`style`: `Primary`（青蓝，默认）/ `Secondary`（浅蓝）/ `White` / `Accent`（黄）/ `Ghost`（文字） |
| `BaIconButton(onClick, icon, contentDescription, style, tint?)` | 44dp 浅蓝圆角方形图标按钮 |
| `BaTag(text, style)` | 小标签：`Navy` / `Pale` / `Cyan` / `Yellow` / `Outline` / `Muted` |
| `BaChip(text, selected, onClick)` | 胶囊可选 chip（筛选项 / 快捷词） |
| `BaTextField(value, onValueChange, placeholder?, label?, leadingIcon?, trailingIcon?)` | BA 输入框（圆角 6dp、`InputBg` 底、聚焦品牌蓝描边） |
| `BaSwitch(checked, onCheckedChange)` | BA 开关（开=青蓝） |
| `BaNotice(text, tone = Info/Warning/Error/Success, action?)` | 提示条：浅底 + 左侧细彩条 |
| `BaSectionHeader(index?, title, tag?)` | 藏青斜切章节牌 + 白字 + 青边；右侧可带小号 tag（如 `01 插件市场 MARKETPLACE`） |
| `BaDialog(onDismissRequest, title, confirmButton?, dismissButton?, content)` | BA 弹窗：黑遮罩 + 浅灰面 + 标题带（居中标题 + 黄线 + 关闭叉）+ 可滚动内容 + 右下按钮 |
| `BaEmptyState(title, message?, icon?, action?)` | 空态 |
| `BaLoading(text?)` | 加载中 |
| `SongRow(title, subtitle, onClick, coverUrl?, isCurrent?, isPlaying?, badge?, badgeKind?, trailing?, index?, durationText?)` | 平直歌曲行（BA 内容条）；要显示序号 / 时长时用新参数 |
| `AlbumCard(title, subtitle, onClick, coverUrl?, badge?, badgeKind?, ...)` | 白卡专辑 / 歌单卡 |
| `SourceBadge(text, kind)` | 藏青 / 黄 / 青来源标签 |
| `GlassPanel` | 半透明面板（仅浮层） |
| `NowPlayingIndicator(isPlaying)` | 三条青蓝跳动竖线 |
| `BaBrandLogo(modifier)` | MUSE 品牌标题图（仅首页一次） |

## 4. 页面改造规则

1. **保留业务逻辑**：ViewModel、数据流、路由参数、回调、能力判断、状态文案、错误处理、无障碍 `contentDescription` 全部保留；只重写 `@Composable` 的视觉与布局。
2. **页面骨架**：`Column(Modifier.fillMaxSize()) { MuseTopBar(...); LazyColumn(Modifier.weight(1f), contentPadding = PaddingValues(bottom = 24.dp)) { ... } }`（需要时用 `Box` 叠 Snackbar）。顶栏固定，列表滚动。
3. **不要用 Material 默认按钮 / 输入框 / 对话框 / 开关**（`Button`、`OutlinedButton`、`TextButton`、`OutlinedTextField`、`AlertDialog`、`Switch`）；分别用 `BaButton`、`BaIconButton`、`BaTextField`、`BaDialog`、`BaSwitch`。可以保留 Material 的 `Text`、`Icon`、`CircularProgressIndicator`（着色 `BaColors.CyanDeep`）、`HorizontalDivider(color = BaColors.Line)`、`Slider`（尽量自绘）等无皮肤组件。
4. **背景**：不要给页面加纯色背景（根容器已是 BA 背景）；卡片 / 顶栏 / 底栏 / 弹窗才用白或浅灰面。
5. **色彩**：用 `BaColors` 或 `MaterialTheme.colorScheme`；错误文字用 `BaColors.ErrorText`，警告用 `WarningText/WarningBg`。
6. **斜切适度**：章节牌、斜切按钮、强调卡承担识别感；列表行、表单、密集工具栏用平直圆角 + 青边。
7. **长文本 / 小屏**：长标题允许 2 行 + 省略；窄屏不硬做 30° 大斜切；触控热区 ≥ 44dp。
8. **清理**：删掉旧 `PrismColors` 引用、旧的 `MuseTopBar` 固定高度依赖、未使用 import；文件末尾不要留死代码。
9. **不要改** `core/design`（Lead 负责）、`MuseApp.kt`、`HomeScreen.kt`；跨文件改动只限自己负责的文件（必要时可改对应 ViewModel 里的纯展示辅助字段，避免动业务逻辑）。
10. 所有用户可见文案保持中文；不要再引入新图标库。

## 5. 参考截图 / 文档

- `.build-logs/ba-frontend-style/examples/word-ladder/preview.webp`（整体观感）
- `.build-logs/ba-frontend-style/references/design-system.md`（配色 / 组件 / 字距 / 斜角）
- `.build-logs/ba-frontend-style/references/background-and-cards.md`（卡片 / 青边 / 呼吸背景）
- `.build-logs/ba-frontend-style/references/navigation.md`（底栏 / 图标）
- `.build-logs/ba-frontend-style/references/content-and-controls.md`（内容条 / 选择控件）
- `.build-logs/ba-frontend-style/references/popups.md`（弹窗）
- `.build-logs/ba-frontend-style/references/variant-system.md`（按钮 / 控件变体矩阵）
