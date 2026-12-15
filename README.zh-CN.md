# Aulama Anime TV

[繁體中文](./README.md) · [廣東話](./README.yue-Hant.md) · **简体中文**

<p align="center">
  <img src="./docs/assets/cover.png" width="760" alt="Aulama Anime TV Android TV 动漫 App 首页界面">
</p>

用遥控器搜索动漫、查看每日时间表、播放预览，随时从上次的进度继续观看。支持 Android TV 和 Google TV，最低系统版本为 Android 5.0。

[下载最新正式版 APK](https://github.com/siumiu1968/AulamaAnime_TV/releases/latest) · [所有版本](https://github.com/siumiu1968/AulamaAnime_TV/releases)

<a href="https://github.com/siumiu1968/AulamaAnime_TV/releases/latest"><img alt="最新正式版" src="https://img.shields.io/github/v/release/siumiu1968/AulamaAnime_TV?display_name=tag&sort=semver&label=%E6%AD%A3%E5%BC%8F%E7%89%88&color=16a085"></a>
  <img alt="支持 Android 5.0 或更高版本" src="https://img.shields.io/badge/Android-5.0%2B-3DDC84?logo=android&logoColor=white">
  <img alt="GitHub 累计下载次数" src="https://img.shields.io/github/downloads/siumiu1968/AulamaAnime_TV/total?label=%E7%B4%AF%E8%AE%A1%E4%B8%8B%E8%BD%BD&color=4f8ad9">

## 4.0.0 功能预览（测试中）

不确定电视架构时，请选 **Universal** 通用版。已知是 32 位或 64 位 ARM 系统，可分别选较小的 **ARM32** 或 **ARM64**。将 APK 传到电视并打开安装。

电视盒子存储空间有限，可以选 **Lite 精简版**，各种架构通用。首次设置时会暂存吉祥物动画，完成后自动清除。网络较慢时会显示内置人物图。想离线播放完整开场动画，请选以上版本。

首次安装时先确认界面语言，再选择访客模式或登录 Aulama ID。从旧版升级会保留原有设置，首次打开时会显示 4.0 更新介绍。访客试用期从首次安装起算一个月，更新不会重置期限。登录后可跨设备同步进度和收藏。

| 操作 | 遥控器 |
| --- | --- |
| 切换精选作品 | 聚焦「查看详情」后按左右键。按下键前往「为你推荐」。 |
| 预览作品 | 默认停留 5 秒开始预览，播放满 60 秒后进入播放器。在「设置 → 预览与播放」按左右键调整停留时间（3 至 30 秒）和预览播放时间（15 至 180 秒），或关闭「自动进入播放器」。「发现」页不会自动预览。 |
| 跳过片头或片尾 | 有时间数据时，提示出现后按 OK。 |
| 临时加速 | 控制栏收起后长按 OK，松开恢复。按住三秒可锁定两倍速，再按一次解除。 |
| 自定义弹幕 | 在播放控制栏选「弹幕」，切换开关、字体大小、不透明度和行数。 |
| 继续观看 | 在「记录」按日期查找作品，按「继续观看」接着看。已收藏的作品可在「收藏」找到。 |
| 反馈问题 | 打开「设置 → 反馈问题」，用手机扫码或发邮件至 support@aulama.org。 |

在「设置」切换粤语、繁体中文或简体中文，调整预览、精简动画和闲置休眠时间。支持 4K 输出的设备可在播放器调整画质。平衡模式先在原始分辨率处理动画线条，减少高分辨率运算。实际流畅度取决于设备和片源。

## 界面预览

| 为你推荐 | 发现 |
| --- | --- |
| ![为你推荐](./docs/screenshots/home-updates.webp) | ![发现](./docs/screenshots/discover.webp) |

| 时间表 | 我的片库 |
| --- | --- |
| ![时间表](./docs/screenshots/timeline.webp) | ![我的片库](./docs/screenshots/library.webp) |

| 作品详情 | 相关作品 |
| --- | --- |
| ![作品详情](./docs/screenshots/detail.webp) | ![相关作品](./docs/screenshots/related-anime.webp) |

| 播放控制 | 弹幕设置 |
| --- | --- |
| ![播放控制](./docs/screenshots/player.webp) | ![弹幕设置](./docs/screenshots/danmaku.webp) |

影片由第三方来源提供，播放可能受片源、网络或所在地区影响。

[反馈问题](https://github.com/siumiu1968/AulamaAnime_TV/issues/new) · 请附上电视型号、系统和应用版本及复现步骤，请勿公开账号信息。

## 致谢

本项目参考并扩展 [peacefulprogram/sakura-animation](https://github.com/peacefulprogram/sakura-animation)，并针对 Aulama 品牌界面、中文搜索、来源协调、播放稳定性和 Android TV 遥控操作持续调整。

---

如果 Aulama Anime TV 对你有所帮助，点击一颗 **Star** 就是最直接的支持，也能让更多希望在 Android TV／Google TV 观看动漫的用户找到这个项目。
