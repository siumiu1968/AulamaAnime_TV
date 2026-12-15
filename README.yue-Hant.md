# Aulama Anime TV

[繁體中文](./README.md) · **廣東話** · [简体中文](./README.zh-CN.md)

<p align="center">
  <img src="./docs/assets/cover.png" width="760" alt="Aulama Anime TV Android TV 動漫 App 首頁介面">
</p>

用遙控器搵動畫、睇每日時間表同預覽，仲可以由上次停低嘅位置繼續睇。支援 Android TV 同 Google TV，最低系統版本係 Android 5.0。

[下載最新正式版 APK](https://github.com/siumiu1968/AulamaAnime_TV/releases/latest) · [所有版本](https://github.com/siumiu1968/AulamaAnime_TV/releases)

<a href="https://github.com/siumiu1968/AulamaAnime_TV/releases/latest"><img alt="最新正式版" src="https://img.shields.io/github/v/release/siumiu1968/AulamaAnime_TV?display_name=tag&sort=semver&label=%E6%AD%A3%E5%BC%8F%E7%89%88&color=16a085"></a>
  <img alt="支援 Android 5.0 或以上" src="https://img.shields.io/badge/Android-5.0%2B-3DDC84?logo=android&logoColor=white">
  <img alt="GitHub 累計下載次數" src="https://img.shields.io/github/downloads/siumiu1968/AulamaAnime_TV/total?label=%E7%B4%AF%E8%A8%88%E4%B8%8B%E8%BC%89&color=4f8ad9">

## 4.0.0 功能預覽（測試中）

唔知部電視用邊款就揀 **Universal** 通用版。知道係 32 位或者 64 位 ARM 系統，就可以分別揀細啲嘅 **ARM32** 或 **ARM64**。將 APK 傳去電視，再開啟安裝。

電視盒唔夠位，可以揀 **Lite 精簡版**，各種架構都用得。第一次設定嗰陣會暫存吉祥物動畫，完成後自動清走。網絡慢就會顯示內置人物圖。想離線睇完整開場動畫，就揀上面嘅版本。

第一次安裝先揀介面語言，再揀訪客或者登入 Aulama ID。由舊版升級會保留原本嘅設定，第一次開啟會見到 4.0 更新介紹。訪客由第一次安裝起試用一個月，更新唔會重新計時。登入後可以跨裝置同步進度同收藏。

| 操作 | 遙控器 |
| --- | --- |
| 揀精選作品 | 焦點喺「查看詳情」嗰陣按左右鍵。按落就去到「為你推介」。 |
| 睇預覽 | 預設停喺封面 5 秒就播預覽，播滿 60 秒就入播放器。喺「設定 → 預覽同播放」用左右鍵調校停留時間（3 至 30 秒）同預覽播放時間（15 至 180 秒），亦可以關閉「自動進入播放器」。「發現」頁唔會自動播預覽。 |
| 跳過片頭片尾 | 有時間資料嘅集數，見到提示就可以撳 OK。 |
| 加速播放 | 控制列收起之後撳實 OK，放手就還原。撳實三秒可以鎖定兩倍速，再撳一次解除。 |
| 設定彈幕 | 喺播放器揀「彈幕」，可以開關、改字體大小、不透明度同行數。 |
| 繼續睇 | 喺「紀錄」按日期搵返上次睇緊嗰套，撳「繼續睇」。收藏咗嘅作品可以喺「收藏」搵到。 |
| 回報問題 | 開「設定 → 回報問題」，用手機掃碼或者寄電郵去 support@aulama.org。 |

喺「設定」可以揀廣東話、繁體中文或者簡體中文，亦可以調校預覽、精簡動畫同閒置休眠時間。支援 4K 輸出嘅裝置可以喺播放器揀畫質。平衡模式會喺原片解像度先處理動畫線條，減少高解像度運算。實際表現視乎裝置同片源。

## 介面預覽

| 為你推介 | 發現 |
| --- | --- |
| ![為你推介](./docs/screenshots/home-updates.webp) | ![發現](./docs/screenshots/discover.webp) |

| 時間表 | 我的片庫 |
| --- | --- |
| ![時間表](./docs/screenshots/timeline.webp) | ![我的片庫](./docs/screenshots/library.webp) |

| 作品詳情 | 相關作品 |
| --- | --- |
| ![作品詳情](./docs/screenshots/detail.webp) | ![相關作品](./docs/screenshots/related-anime.webp) |

| 播放控制 | 彈幕設定 |
| --- | --- |
| ![播放控制](./docs/screenshots/player.webp) | ![彈幕設定](./docs/screenshots/danmaku.webp) |

片源由第三方提供，播放會受片源、網絡同地區影響。

[回報問題](https://github.com/siumiu1968/AulamaAnime_TV/issues/new) · 請寫低電視型號、系統同 App 版本，仲有點樣重現問題，唔好公開帳戶資料。

## 致謝

本專案參考並延伸 [peacefulprogram/sakura-animation](https://github.com/peacefulprogram/sakura-animation)，再針對 Aulama 品牌介面、中文搜尋、來源協調、播放穩定性同 Android TV 遙控操作持續調整。

---

覺得 Aulama Anime TV 幫到你？按一下 **Star** 就係最直接嘅支持，亦令更多想喺 Android TV／Google TV 睇動漫嘅用戶更容易搵到呢個專案。
