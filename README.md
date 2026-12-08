# HG Player · 黄果短剧 Android 客户端

[huangguoai.com](https://huangguoai.com) 的第三方 Android 客户端：TikTok 式竖屏连刷，Kotlin + Jetpack Compose + Media3 ExoPlayer 原生实现，直连站点公开接口。

> **含成人内容**，仅供成年人使用。本仓库只包含客户端代码，不提供、不存储任何音视频内容。

**下载**：[hgplayer.apk](https://github.com/hacksynth/huangguo-player/releases/download/android-latest/hgplayer.apk)（Release [`android-latest`](https://github.com/hacksynth/huangguo-player/releases/tag/android-latest)，每次推送自动构建；签名固定，可直接覆盖安装，Android 7.0+）

## 功能

- **推荐**：竖屏连刷，上下滑换剧，停稳即播，预取下一部；一集播完自动接下一集
- **剧集流**：从详情或观看记录进入，上下滑切集，自动续播上次位置
- 播放页：点按暂停、拖动进度、选集面板、收藏、倍速（0.75–2x）、横屏全屏（带系统控制条）
- **发现**：全部 / 各分类，排序（最近更新 / 当前最热 / 小蓝原创），排行榜（热播 / 推荐 / 潜力）
- **搜索**：热搜、搜索记录，粘贴 `huangguoai.com/video/{id}` 链接直达
- **我的**：继续观看、收藏、图文专栏、自动连播开关
- 从浏览器打开或分享站点链接，直接跳到对应剧集
- 界面跟随 Material You 壁纸取色（Android 12+），老系统回落到琥珀色；底栏各页统一主题色，视频区域固定纯黑

## 结构

| 路径 | 内容 |
| --- | --- |
| `android/app/src/main/java/com/hacksynth/hgplayer/data/` | `Net` OkHttp 与封面解密，`Api` 站点接口与数据映射，`Store` 本地记录 / 收藏 / 设置 |
| `android/.../player/ShortsController.kt` | 竖屏流的播放控制：单个 ExoPlayer 跟随当前页，换源、换流、续播、自动连播 |
| `android/.../ui/` | Compose 界面：`Shorts` 竖屏流，`Screens` 各页面，`AppRoot` 导航与底栏，`Theme` |
| `.github/workflows/android.yml` | 构建 APK，发布到 Release `android-latest`，只保留一个 `hgplayer.apk` |

## 实现要点

**封面是加密的。** 图床（`pic.` 开头的域名，现在是 `pic.gwvoos.com`）返回 AES-128-CBC、无填充的密文，key/iv 是站点 `crypto-image-protocol.js` 里写死的 16 字节 ASCII。客户端在 Coil 的 OkHttp 拦截器里解密，解密后的图片进磁盘缓存；已经是明文图片的直接放行，图文正文里的图片也走同一条路。

**播放接口的请求体必须是空 JSON。** `POST /api/videos/{id}/episodes/{ep}/playback`，body `{}`，带上 `id` / `ep` 会被判为「播放参数无效」。返回正片 / HEVC / 预览三条 HLS（分片 AES-128），`timestamp` 是签名过期时间，过期前复用、过期重取；正片失败自动换 HEVC，再失败重新取地址。

**取流要带 Referer。** 清单、密钥、分片都经 `OkHttpDataSource` 带上站点 Referer 和 UA。

**榜单字段和列表不同。** 列表用 `id`，榜单用 `video_id` + `metrics` + `rank`。排序参数是 `hot_window`，「小蓝原创」= `sort=hot_window&is_original=1`。

## 构建

CI 用 JDK 17 + Gradle 8.7 执行 `gradle assembleDebug`（AGP 8.5，Kotlin 1.9，Compose BOM 2024.06）。本地：

```bash
cd android && gradle assembleDebug
```

## 变更

### 0.2（原生重写）

- 放弃 HGhub 兼容，删除 HPP 插件、manifest 和 WebView 宿主，全部改为原生 Compose。
- 竖屏流改用 ExoPlayer，滑动更顺，支持预取与横屏全屏。
- 新增收藏、搜索记录、自动连播开关、图文正文图片解密。
- 界面改为 Material You 动态取色。
- 最后一个 HGhub 版本保留在 tag [`hghub-final`](https://github.com/hacksynth/huangguo-player/tree/hghub-final)。

### 0.1

- HGhub 插件（HPP 1.0）+ WebView 精简宿主，竖屏连刷。

## 说明

第三方内容源的可用性由上游决定。使用前请自行判断所在地法律法规与站点条款。
