# HG Player · Android

一个精简的 HGhub 插件协议（HPP 1.0）宿主，直接加载本仓库的 `plugins/huangguo.js`，也能导入其他 HPP 单文件数据源插件。

## 结构

| 部分 | 实现 |
| --- | --- |
| 界面 + 插件运行时 | WebView（`assets/`），插件以 ES 模块加载，`host.js` 实现 `hg.*` |
| 网络 `hg.http` | 原生 OkHttp（无 CORS 限制、可设 Referer/UA、Cookie 罐、磁盘缓存） |
| 封面 `ResourceRef.transform` | 原生拦截 `/hgimg`，按 `aes-cbc` 解密后交给 WebView |
| 竖屏播放 | WebView `<video>` + hls.js（`assets/hls.min.js`），原生 `/hgmedia` 代理按流的 `headers` 取清单、密钥、分片并改写 m3u8，Range 透传 |
| 横屏播放 | Media3 ExoPlayer，失败自动换流，返回竖屏时接着播 |

## 功能

- **推荐**（默认页）：TikTok 式竖屏连刷，数据来自插件 `feed`（没有就用首页分区），上下滑换剧，播完自动下一集，预取下一条
- 详情点集：进入该剧的竖屏剧集流，上下滑切集
- 播放页：点按暂停、拖动进度、选集面板、倍速、横屏原生播放
- 首页分区（banner / row / grid）、查看更多、继续观看
- 分类与排序、榜单、无限滚动
- 搜索、热搜、搜索历史；粘贴 `huangguoai.com/video/{id}` 链接直达（`matchUrl`），也支持从浏览器「分享」或打开链接跳进来
- 详情：分集、多播放列表、已看标记、断点续播
- 图文栏目（正文 HTML 已做白名单过滤）
- 插件管理：从 manifest 或 .js 地址导入、更新、删除；成人内容开关（默认关）

首次启动会自动导入本仓库的 manifest。

## 构建

推送 `android/**` 后 GitHub Actions 自动出包，APK 在 Release `android-latest` 和工作流 Artifacts 里。本地：

```bash
cd android
gradle assembleDebug   # 需要 JDK 17 + Android SDK 34
```

调试签名固定在 `app/debug.keystore`（公开的调试密钥，仅用于让每次构建都能覆盖安装）。

## 未实现

`hg.crypto`、`hg.html`、`hg.cookies`、`hg.webview`、解析器插件（`kind: page`）、字幕、播放线路切换、插件设置表单。用到这些的插件调用时会得到 `UNSUPPORTED`。
