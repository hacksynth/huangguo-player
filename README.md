# 黄果短剧 · HGhub 插件 + HG Player

按 [HGhub 插件协议（HPP 1.0）](https://github.com/Minireel/HGhub/blob/main/docs/plugin-protocol/README.md) 编写的单文件插件，接入 [huangguoai.com](https://huangguoai.com) 的短剧内容；附带一个基于该插件的 Android 播放器 **HG Player**。

> **含成人内容**：`meta.mature = true`，宿主默认隐藏，需在设置里打开成人内容后才会出现。
> 本仓库只包含解析代码，不提供、不存储任何音视频内容。

## 仓库结构

| 路径 | 内容 |
| --- | --- |
| `plugins/huangguo.js` | HPP 插件本体 |
| `manifest.json` | 插件列表，供宿主订阅 |
| `android/` | HG Player，Android 播放器（HPP 精简宿主） |
| `.github/workflows/android.yml` | 构建 APK 并发布到 Release `android-latest` |

## Android 播放器（HG Player）

不装 HGhub 也能看：直接装 APK，首次启动会自动导入本仓库的 manifest。

**下载**：[hgplayer.apk](https://github.com/hacksynth/huangguo-player/releases/download/android-latest/hgplayer.apk)（Release [`android-latest`](https://github.com/hacksynth/huangguo-player/releases/tag/android-latest)，每次推送 `android/**` 自动更新；签名固定，可直接覆盖安装）

| 部分 | 实现 |
| --- | --- |
| 界面 + 插件运行时 | WebView 以 ES 模块加载插件，`host.js` 实现 `hg.*` |
| 网络 | 原生 OkHttp：无 CORS 限制，可设 Referer / UA，带 Cookie 罐与磁盘缓存 |
| 封面 | 原生拦截图片请求，按 `ResourceRef.transform` 做 AES-CBC 解密 |
| 播放 | 竖屏连刷：WebView `<video>` + hls.js，清单 / 密钥 / 分片经原生代理带上 Referer/UA；横屏切到 Media3 ExoPlayer |

功能：**TikTok 式「推荐」竖屏连刷**（上下滑换剧，播完自动下一集，右侧选集 / 详情 / 横屏 / 倍速，进度条拖动）、从详情点集进入同样的竖屏剧集流（上下滑切集）、首页分区与继续观看、分类 / 排序 / 榜单、搜索与热搜、粘贴或分享 `huangguoai.com/video/{id}` 链接直达、分集与断点续播、图文栏目、插件导入 / 更新 / 删除、成人内容开关（默认关）。

也能导入其他 HPP 单文件数据源插件。暂未实现 `hg.crypto` / `hg.html` / `hg.cookies` / `hg.webview`、解析器插件、字幕和线路切换，用到这些的插件会收到 `UNSUPPORTED`。详见 [`android/README.md`](android/README.md)。

## 在 HGhub 中导入

HGhub → **插件中心 → 导入与订阅**，粘贴下面任一地址：

| 用途 | 地址 |
| --- | --- |
| 插件列表（推荐） | `https://raw.githubusercontent.com/hacksynth/huangguo-player/main/manifest.json` |
| 单个插件 | `https://raw.githubusercontent.com/hacksynth/huangguo-player/main/plugins/huangguo.js` |
| jsDelivr 镜像（GitHub Raw 不通时） | `https://cdn.jsdelivr.net/gh/hacksynth/huangguo-player@main/manifest.json` |

导入后确认状态为 **已就绪**，再从首页、分类或搜索进入详情点集播放。

## 能力

| 能力 | 内容 |
| --- | --- |
| `home` | 热播榜 banner、最近更新网格、各分类行，均带「查看更多」 |
| `feed` | 全站信息流，卡片带 `entryEpisodeId` 可直接连播 |
| `catalog` | 全部 / 4 个分类 / 排行榜（热播、推荐、潜力），排序：最近更新、当前最热、小蓝原创 |
| `search` | 关键词搜索与分页，`trending` 取站点热搜词 |
| `media` | 详情（分集、演职员、互动状态）、HLS 播放（正片 / HEVC / 预览）、`matchUrl` 识别 `/video/{id}/` 链接 |
| `articles` | 站点图文 / 评测栏目列表与正文 |
| `endpoints` | 主站单线路 |

## 实现要点

**封面是加密的。** 站点把图床协议写死在 `crypto-image-protocol.js` 里，AES-128-CBC、无填充，16 字节 ASCII key/iv。插件按 HPP 的 `ResourceRef.transform` 交给宿主原生解密，不额外占用插件运行时：

```js
{ url, transform: { type: 'aes-cbc', key, iv, padding: 'none' } }
```

key/iv 是站点脚本里的 16 字节 ASCII 常量，插件在运行时用 `hg.codec.base64Encode` 转成 HPP 要求的 Base64。图床按 `pic.` 前缀识别，所以图床换域名（如现在的 `pic.gwvoos.com`）也不用改插件。

**播放接口的请求体必须是空 JSON。** `POST /api/videos/{id}/episodes/{ep}/playback`，body `{}`。带上 `id` / `ep` 会被上游判为「播放参数无效」。响应里的 `timestamp` 是签名过期时间（约 2 小时），写进 `expiresAt`，让宿主提前刷新。

**榜单条目字段和列表不同。** 列表用 `id`，榜单用 `video_id` + `metrics` + `rank`，不做兼容映射会得到一个空的热播榜且不报错。

**排序参数是 `hot_window`。** 「小蓝原创」= `sort=hot_window&is_original=1`（全站 1781 部中约 209 部），不是 `sort=hot`。

## 已知限制

- 分类「AI换脸」「AI魔改」上游已下线，接口返回空列表，前端表现为空分类，属正常。
- 只读公开接口，不含登录、评论、收藏等账号侧能力。
- 站点改版后相关方法会抛 `UPSTREAM_CHANGED`，提示更新插件。

## 变更

### Android 0.1（HG Player）

- 新增 `android/`：HPP 精简宿主 + ExoPlayer 播放，GitHub Actions 自动出包。

### 1.1.0

- 封面改走站点当前的 `pic.qnlycc.cn` + AES-CBC 协议（旧实现的图床白名单已过期）。
- 榜单条目兼容 `video_id` / `metrics` / `rank`，热播榜分区恢复。
- 排序修正为 `hot_window` 与 `is_original`。
- 补齐 `feed`、`articles`、`matchUrl`。
- 分页按 `pagination.pages` 收敛，末页 `next` 返回 `null`。

## 说明

第三方内容源的可用性由上游决定。使用前请自行判断所在地法律法规与站点条款。
