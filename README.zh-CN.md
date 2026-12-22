<p align="right"><a href="./README.md"><img src="./docs/assets/lang-zh.svg" height="36" alt="繁體中文"></a><a href="./README.yue-Hant.md"><img src="./docs/assets/lang-yue.svg" height="36" alt="廣東話"></a><a href="./README.zh-CN.md"><img src="./docs/assets/lang-cn-active.svg" height="36" alt="简体中文（当前语言）"></a></p>

<picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/opening-cn.webp"><img src="./docs/assets/opening-cn.svg" width="100%" alt="Aulama Anime TV · Android TV / Google TV"></picture>

**Aulama Anime TV** 专为 Android TV 和 Google TV 设计。拿起遥控器，看看今天更新了哪几部，或者从昨晚暂停的那一幕接着看。

<p align="center">
  <a href="https://github.com/siumiu1968/AulamaAnime_TV/releases/latest"><picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/download-cn.webp"><img src="./docs/assets/download-cn.svg" width="222" alt="下载正式版 APK"></picture></a>
  <br>
  需 Android 5.0 或更高版本 · <a href="https://github.com/siumiu1968/AulamaAnime_TV/releases">所有电视版本</a> · <a href="https://aulama.org/anime/downloads/">下载 macOS 版（DMG）</a>
</p>

**电视正式版 3.3.7** 已支持本地 4K 超分和投屏续播。**macOS 版已开放下载**，可以单独使用。要让 Mac 协助电视处理画面，或在电视上看弹幕，需使用 **TV 4.0 测试版**。

[本地 4K 超分](#本地-4k-超分) · [macOS 版与电视协作](#macos-版与电视协作) · [安装与登录](#安装与登录) · [遥控器指南](#遥控器指南) · [播放设置](#播放设置) · [版本里程碑](#版本里程碑)

## 界面操作演示

以下演示来自测试版。可以从首页切换精选作品，向下浏览推荐，再到「发现」和「时间表」找新番。正式版的菜单和操作可能略有不同。

<picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/cover.png"><img src="./docs/screenshots/home-featured.webp" width="100%" alt="用遥控器浏览首页、发现和时间表"></picture>

## 本地 4K 超分

**电视可以独立完成超分，无需连接电脑。** 在支持的设备上开启 4K，可实时将兼容的 1080p 动画提升至 3840 × 2160，片源本身仍是 1080p。

**TV 4.0 测试版** 的播放器集成了 AniLuma4K。播放 24 fps 动画时，每帧只有约 42 毫秒的处理时间，播放器会根据设备选择保留线条细节的方式。

- **部分 Android TV** 使用轻量模型，从 [Anime4K x2 S](https://github.com/bloc97/Anime4K/blob/master/glsl/Upscale/Anime4K_Upscale_CNN_x2_S.glsl) 的超分辨率处理结果中学习如何重建线条。
- **Google TV Streamer** 的「画质」模式则由 GPU 先横向、再纵向放大画面，根据相邻像素的亮度差调整锐化强度，减少细线闪烁。

在 [AniLuma4K 独立播放器实测](https://github.com/siumiu1968/AniLuma4K/blob/main/android-tv/benchmarks/README.md#sustained-playback)中，Android TV 和 Google TV Streamer（平衡模式）分别将同一段 1080p SDR 视频提升至 4K，连续播放 **61 分钟**，平均 **24 fps**。

在正式版的播放控制栏选「画质」，先试「4K・平衡」，播放流畅后再试「4K・画质」。选「画质・关闭」即可切回原画。下图是 TV 4.0 测试版的「4K」菜单，用左右键调节。

| 平衡 | 画质 |
| :---: | :---: |
| ![4K 滑杆调至「平衡」](./docs/screenshots/4k-balanced.webp) | ![4K 滑杆调至「画质」](./docs/screenshots/4k-quality.webp) |

## macOS 版与电视协作

[下载 Aulama Anime macOS 版](https://aulama.org/anime/downloads/)　适用于配备 **Apple 芯片**、运行 **macOS 14 或更高版本** 的 Mac。

下载中心会根据浏览器语言选择安装说明，也可手动切换「安装语言」。打开 DMG，将 **Aulama Anime** 拖入「应用程序」文件夹，再从那里打开。当前版本未经 Apple 公证。如果首次打开时受阻，请先确认文件来自官网，再参阅下载页的「首次打开时被阻止？」。

### 让 Mac 帮电视处理画面（TV 4.0 测试版）

1. Mac 和电视连接同一局域网，打开两端的应用，登录同一个 **Aulama ID**。
2. 在 Mac 账号菜单开启「电视 4K 协作」。在电视播放器选择「4K」→「连接 MacBook」。
3. 在 Mac 上输入电视显示的 **6 位数字配对码**。在支持的设备上，可以分别调节 4K 超分和 HDR 增强。

配对后，两台设备在同一网络下会自动尝试重新连接。打开 Mac 上的「管理电视」，可以查看哪些电视正在使用协作功能。Mac 根据负载最多可同时协助 4 台电视，算力不足时优先处理最近开始播放的电视，其他电视可继续播放原片。

## 安装与登录

安卓电视盒子也可以安装。使用通用 APK，32 位和 64 位设备使用同一个安装包。

1. 在[最新正式版](https://github.com/siumiu1968/AulamaAnime_TV/releases/latest)的 **Assets** 中下载以 `.apk` 结尾的安装包，通过 U 盘或局域网传到电视。
2. 用电视上的文件管理器打开 APK，按提示安装。升级时直接覆盖安装，可以保留原有数据。
3. 打开应用，选择用 Aulama ID 登录。用手机扫描电视上的二维码，再在手机上确认。部分作品需要登录才能查看详情或播放。

| 选择界面语言 | 登录或试用 |
| :---: | :---: |
| ![选择界面语言](./docs/screenshots/welcome.webp) | ![登录或试用](./docs/screenshots/sign-in.webp) |

**想先试用？** 正式版选「免登录使用」，观看记录和收藏会保存在这台电视上。TV 4.0 测试版选「访客试用」，试用期从首次安装起算一个月，更新不会重置期限。登录时如果看到导入提示，请先核对账号，再决定是否导入。

## 今晚看什么？

**打开首页**，将焦点移到「查看详情」。按左右键切换精选作品，向下浏览「为你推荐」「今日更新」和「最新剧场版」。封面左上角显示评分，下方标有更新时间或完结状态。

![首页「为你推荐」的焦点框、评分和更新时间](./docs/screenshots/home-updates.webp)

**只记得播出日？** 在「时间表」按左右键选日期，按下键选片。TV 4.0 测试版默认选中昨天，方便补看深夜更新。周日按右就回到周一，周一按左也能回到周日。

想按题材或年份找作品，可以到「发现」选「筛选」。浏览时不会自动播放预览。

| 按星期找新番 | 按题材和年份筛选 |
| :---: | :---: |
| ![按星期找新番](./docs/screenshots/timeline.webp) | ![按题材和年份筛选](./docs/screenshots/discover.webp) |

**片名太长，不想用遥控器逐字输入？** 手机和电视连上同一个 Wi-Fi，扫描「搜寻」页的二维码，就能用手机打字。还可以试试别名、简繁体片名或日文原名。电视支持语音输入的话，也可以直接说出片名。

**找到想看的作品**，按 OK 打开详情。选「简介」展开故事介绍，把「正序」切到「倒序」，让最新一集排到最前面。从剧集列表再往下按，还能找到相关作品。

| 选集、收藏和展开简介 | 向下浏览相关作品 |
| :---: | :---: |
| ![选集、收藏和展开简介](./docs/screenshots/detail.webp) | ![向下浏览相关作品](./docs/screenshots/related-anime.webp) |

## 遥控器指南

播放时，无论控制栏是否显示，都可以长按 **OK／确认键** 加速。以下操作以 TV 4.0 测试版为例。

<picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/ok-cn.webp"><img src="./docs/assets/ok-cn.svg" width="100%" alt="长按 OK 临时加速，按满三秒锁定两倍速，再按一次恢复原速"></picture>

| 想做什么 | 遥控器操作 |
| --- | --- |
| 暂停或继续 | 短按一次 <kbd>OK</kbd>。 |
| 临时加速 | 按住 <kbd>OK</kbd> 约 0.5 秒开始 2× 播放。未满 3 秒就松手，会恢复原来的速度。 |
| 锁定两倍速 | 从按下 <kbd>OK</kbd> 开始计时，持续按满 **3 秒**，松手后仍以 2× 播放。按返回键或再按一下 OK 即可恢复原速。 |
| 跳过片头或片尾 | 出现跳过提示时，按 <kbd>OK</kbd> 跳过。提示会在 5 秒后收起。片头或片尾还没结束时，按 ↑ 或 ↓ 就能重新选中提示，再按 <kbd>OK</kbd> 确认。 |
| 看下一集或留下看彩蛋 | 片尾倒计时时选「下一集」就能接着看。想听完片尾曲或等彩蛋，选「继续播放」。 |
| 快退或快进 | 在进度条上短按 ← 或 →，片长不超过 30 分钟时每次跳 5 秒，超过 30 分钟则跳 10 秒。按住会逐渐加速，长片的最高速度更快。 |
| 调整播放速度 | 选择控制栏里的倍速按钮，可选 **0.5× 到 2×** 共七档速度。 |
| 调整画质 | 选「4K」，用左右键调节。播放卡顿时，先降低超分强度或关闭增强。 |
| 返回上一层 | 按返回键收起菜单或控制栏，再按返回离开播放器。 |

| 进度条和播放控制 | 跳过片头提示 |
| :---: | :---: |
| ![进度条和播放控制](./docs/screenshots/player.webp) | ![跳过片头提示](./docs/screenshots/skip-intro.webp) |

### 看到一半，怎么换集或切换线路？

在控制栏选择「集数」，用上下键选集，按 OK 播放。有多条线路时，从剧集列表按左键，再按 OK 查看线路。

**TV 4.0 测试版** 会在每条线路旁显示集数，绿色代表集数最多。选好线路后会先回到剧集列表，选定一集并按 <kbd>OK</kbd> 才会切换。如果播放失败，播放器会自动尝试其他提供同一集的线路。

| 从剧集列表按左键 | 选择播放线路 |
| :---: | :---: |
| ![从剧集列表按左键](./docs/screenshots/episodes.webp) | ![选择播放线路](./docs/screenshots/sources.webp) |

## 找回上次看到的那一幕

- **继续观看**　首页会列出还没看完的作品，以及追平后又有更新的收藏。没看完的那一集，连预览也会从上次暂停的位置开始。
- **记录**　正式版从「我的片库」查看最近观看。TV 4.0 测试版将「记录」和「收藏」分开，还能用「日历」按日期找回看过的作品。
- **收藏**　在详情页按「收藏」。有新一集时，封面会显示提示。登录同一个 Aulama ID，收藏和进度就能跨设备同步。

| 最近观看与续播 | 按月份浏览收藏 |
| :---: | :---: |
| ![最近观看与续播](./docs/screenshots/history.webp) | ![按月份浏览收藏](./docs/screenshots/library.webp) |

<details>
<summary>看看怎么用日历找作品</summary>

![日历上的标记表示当天有观看记录](./docs/screenshots/calendar.webp)

</details>

## 播放设置

从右上角头像进入「设置」。以下以 **TV 4.0 测试版** 为例，正式版 3.3.7 支持简体和繁体中文，暂未提供弹幕。

- **预览与播放**　默认停在封面 **5 秒** 后开始预览，可调为 3 至 30 秒。预览实际播放满 **60 秒** 后自动进入播放器，可调为 15 至 180 秒。用左右键调整时间。只想看片段，可以关掉「自动进入播放器」。想安静选片，就打开「预览静音」。
- **弹幕**　登录后可在播放控制栏打开弹幕。如果弹幕挡住画面，可以调低不透明度、缩小字号或减少行数。
- **界面与音效**　切换简体中文、繁体中文或粤语，调整界面音效，或开启「精简动画」。
- **系统与更新**　在「更新频道」选择「正式版」只接收正式更新，选择「抢先版」也会收到较新的测试版本。

| 预览时间与静音 | 弹幕字号、透明度与行数 |
| :---: | :---: |
| ![预览时间与静音](./docs/screenshots/preview.webp) | ![弹幕字号、透明度与行数](./docs/screenshots/danmaku.webp) |

## 换个屏幕，接着看

在 [macOS 版](https://aulama.org/anime/downloads/)、[Android 手机版](https://aulama.org/anime/downloads/) 或[网页版](https://aulama.org/anime/)登录同一个 Aulama ID，就能同步收藏和观看进度。

**想把正在看的这一集投到电视上？** 在电视上打开 Aulama Anime TV，确认已登录同一个账号。在 Mac 或网页播放器选择「投放到电视」，再选择电视名称，就能从当前位置接着看。投屏无需进行 4K 协作配对。

喜欢研究画质的话，可以看看独立项目 **[AniLuma4K](https://github.com/siumiu1968/AniLuma4K)**。它能在浏览器里实时提升动画分辨率，还可以把 SDR 转成 HDR，两项功能可以分别开启。

## 技术简介

电视版使用 **Kotlin** 和 **Jetpack Compose for TV** 构建界面与遥控器导航，通过 **AndroidX Media3 ExoPlayer** 播放 HLS 视频流。OkHttp 负责网络请求，Coil 加载并缓存封面，Room 保存本地记录。网页版使用 React、TypeScript 和 JavaScript，两个版本共用 Node.js 后端。

## 片头与片尾时间

播放器参考 **AniSkip、Anime Skip 和 IntroDB** 的时间标记。同一集在不同播放线路上的片头可能相差几秒。Aulama 将逐集核对的修正保存在服务器上，也可以为个别线路设置专属时间。播放时优先采用适用的人工修正，缺少的片段再由第三方数据补充。

## 视频来源与版权声明

视频流均来自网络上的公开第三方来源。Aulama Anime TV 不建立或永久存储视频库，播放时可能产生临时缓冲或缓存。视频版权归各权利人所有，播放情况受来源、网络和所在地区影响。

## 开发与致谢

由 [siumiu1968](https://github.com/siumiu1968) 设计与开发。项目基于 [sakura-animation](https://github.com/peacefulprogram/sakura-animation) 继续开发。

感谢 bloc97 和 [Anime4K](https://github.com/bloc97/Anime4K) 的贡献者。我们使用 Anime4K x2 S 处理合成线条图，通过[知识蒸馏](https://github.com/siumiu1968/AniLuma4K/blob/main/android-tv/distill.py)训练电视端的轻量模型。Aulama 负责电视端的硬件适配、实时渲染和播放器集成。

遇到问题请[提交反馈](https://github.com/siumiu1968/AulamaAnime_TV/issues/new)或发邮件至 [support@aulama.org](mailto:support@aulama.org)，附上电视型号、应用版本和操作步骤。请勿公开账户信息或登录二维码。

## 版本里程碑

| 版本 | 这一代的变化 |
| --- | --- |
| **4.0 测试版** | 优化本地 4K 超分，加入 Mac 协作、HDR 增强和弹幕。改善界面滚动和焦点切换，播放器可先看各线路的集数再选集。 |
| **3.3** | 让海报自然过渡到视频预览，按时间整理片库，改进分集进度同步、续播和评分显示。 |
| **3.2** | 支持多条播放线路，播放失败时自动尝试其他可用线路。收藏有新集时会收到提示，长按 OK 可以锁定两倍速，跳过片头片尾也更方便。 |
| **2.9–3.1** | 片名跟随封面变色，长标题平滑滚动，转场也会跟着遥控器按键的方向滑动。搜索开始支持别名和日文原名。 |
| **2.6–2.8** | 电视支持 Aulama ID 和个性化推荐。在网页上看到一半，可以投放到电视接着看。 |

[查看所有版本](https://github.com/siumiu1968/AulamaAnime_TV/releases) · [下载最新正式版 APK](https://github.com/siumiu1968/AulamaAnime_TV/releases/latest)

如果你喜欢用 Aulama Anime TV 追番，欢迎在 GitHub 点一颗 **Star**，支持我继续开发。
