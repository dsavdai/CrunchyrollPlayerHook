# Crunchyroll Player Hook (LSPosed Module)

极简无界面 LSPosed 模块，针对 Crunchyroll Android 官方客户端 (`com.crunchyroll.crunchyroid`) 播放器提供原生倍速菜单扩展与全套手势控制，安装后在 LSPosed 中勾选 Crunchyroll 并重启即可生效。

## 功能特性

1. **更多倍速选项 (`0.5x` / `0.75x` / `1.0x` / `1.25x` / `1.5x` / `1.75x` / `2.0x`)**
   - 自动解锁 Crunchyroll 原生播放器设置中的倍速菜单功能开关（`PlaybackSpeedConfigurationImpl`）。
   - 自动将原版仅含 `0.5x / 0.75x / 1.0x` 的倍速表扩展加入 `1.25x`、`1.5x`、`1.75x`、`2.0x`。
   - 内置 DexKit 2.3.1 字节码特征定位 + 按版本缓存，兼容 R8 混淆升级；若未来大幅改版导致原生菜单未命中，将自动启用顶部半透明倍速快捷按钮作为兜底。

2. **长按当前倍速 2 倍 + 左右滑动微调临时倍速**
   - 在播放器空白区域长按（380ms），自动以**当前倍速的 2 倍**播放（例如 `1.0x → 2.0x`、`1.25x → 2.5x`、`1.5x → 3.0x`、`1.75x → 3.5x`、`2.0x → 4.0x`），松手立即恢复原倍速。
   - 长按期间保持手指不松并**左右滑动**，可以按 `0.25x` 步进实时微调当前临时倍速（范围 `0.25x ~ 6.0x`），顶部悬浮胶囊实时显示当前倍速与恢复提示。

3. **左右滑动调播放进度**
   - 普通水平左右滑动调节视频播放进度（全屏宽约对应 90 秒，短片自动缩放），居中 HUD 实时显示快进/快退秒数、目标时间与进度条，松手执行精准 Seek，避免频繁拖拽触发 DRM 卡顿。

4. **全局双击暂停/恢复 & 左侧亮度 / 右侧音量**
   - **全局双击暂停/恢复**：禁用官方播放器左侧/右侧双击快进快退，改为在播放器任意空白区域双击立即暂停或恢复播放（附带居中播放/暂停 HUD 提示，且不触发控制栏误闪）；保留单击显隐控制栏。
   - 播放器左半屏上下滑动：平滑调节窗口亮度（自动适配不同 ROM 的最大亮度刻度），居中 HUD 实时显示亮度百分比与进度条。
   - 播放器右半屏上下滑动：平滑调节媒体音量（`STREAM_MUSIC`），居中 HUD 实时显示音量图标/静音状态与进度条。
   - 自动避让屏幕四周系统边缘手势区域及播放器按钮/进度条/跳过片头等交互控件。

5. **全 App 界面 + 番剧详情/简介简体中文汉化**
   - **静态离线词典（0ms 瞬时生效）**：通过 Hook `Resources`、`TextView`（保留原字体/颜色 Span 及 `CollapsibleTextView` 末尾“展开/收起”点击事件）及 DexKit 定位的 Jetpack Compose 文本入口，覆盖导航、首页、分类筛选、账号设置、播放器菜单、逗号分隔多语言/分级提示列表，以及 `Season N`、`Season 1 Part 2`、`Start Watching S1 E1`、`15m left`、`Winter 2026` 等动态文案。
   - **番剧简介 / 剧集简介 / 剧集标题异步翻译 + 本地磁盘缓存**：对详情页（`ShowPageActivity` / `WatchScreenActivity`）的动态英文简介与剧集标题自动异步翻译为简体中文（免 API Key），并持久化缓存在本地，再次打开零延迟显示。

## 安装与使用

1. 安装编译好的 APK（`app-release.apk` 或 `app-debug.apk`）。
2. 打开 **LSPosed Manager → 模块 → Crunchyroll Player Hook**。
3. 启用模块，确认作用域已勾选 **Crunchyroll (`com.crunchyroll.crunchyroid`)**（默认已通过 `xposedscope` 自动推荐）。
4. 强行停止并重新打开 Crunchyroll 即可生效。

## 从源码构建

```bash
./gradlew testDebugUnitTest assembleRelease
```

编译产物位于：
- `app/build/outputs/apk/release/app-release.apk`
- `app/build/outputs/apk/debug/app-debug.apk`
