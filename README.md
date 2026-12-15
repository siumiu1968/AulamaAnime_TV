# Aulama Anime TV

**繁體中文** · [廣東話](./README.yue-Hant.md) · [简体中文](./README.zh-CN.md)

<p align="center">
  <img src="./docs/assets/cover.png" width="760" alt="Aulama Anime TV Android TV 動漫 App 首頁介面">
</p>

用遙控器搜尋動漫、查看每日時間表、播放預覽及接續上次進度。支援 Android TV 和 Google TV，最低系統版本為 Android 5.0。

[下載最新正式版 APK](https://github.com/siumiu1968/AulamaAnime_TV/releases/latest) · [所有版本](https://github.com/siumiu1968/AulamaAnime_TV/releases)

<a href="https://github.com/siumiu1968/AulamaAnime_TV/releases/latest"><img alt="最新正式版" src="https://img.shields.io/github/v/release/siumiu1968/AulamaAnime_TV?display_name=tag&sort=semver&label=%E6%AD%A3%E5%BC%8F%E7%89%88&color=16a085"></a>
  <img alt="支援 Android 5.0 或以上" src="https://img.shields.io/badge/Android-5.0%2B-3DDC84?logo=android&logoColor=white">
  <img alt="GitHub 累計下載次數" src="https://img.shields.io/github/downloads/siumiu1968/AulamaAnime_TV/total?label=%E7%B4%AF%E8%A8%88%E4%B8%8B%E8%BC%89&color=4f8ad9">

## 4.0.0 功能預覽（測試中）

不確定電視架構時，請選 **Universal** 通用版。已知是 32 位元或 64 位元 ARM 系統，可分別選較小的 **ARM32** 或 **ARM64**。將 APK 傳到電視並開啟安裝。

電視盒儲存空間有限，可以選 **Lite 精簡版**，各種架構通用。首次設定時會暫存吉祥物動畫，完成後自動清除。網絡較慢時會顯示內置人物圖。想離線播放完整開場動畫，請選以上版本。

首次安裝時先確認介面語言，再選擇訪客模式或登入 Aulama ID。從舊版升級會保留原有設定，首次開啟時會顯示 4.0 更新介紹。訪客試用期由首次安裝起計一個月，更新不會重設期限。登入後可跨裝置同步進度和收藏。

| 操作 | 遙控器 |
| --- | --- |
| 切換精選作品 | 聚焦「查看詳情」後按左右鍵。按下鍵前往「為你推介」。 |
| 預覽作品 | 預設停留 5 秒開始預覽，播放滿 60 秒後進入播放器。在「設定 → 預覽與播放」按左右鍵調整停留時間（3 至 30 秒）和預覽播放時間（15 至 180 秒），或關閉「自動進入播放器」。「發現」頁不會自動預覽。 |
| 跳過片頭或片尾 | 有時間資料時，提示出現後按 OK。 |
| 暫時加速 | 控制列收起後長按 OK。鬆開還原，按住三秒可鎖定 2 倍速，再按一次解除。 |
| 自訂彈幕 | 在播放控制列選「彈幕」，切換開關、字體大小、不透明度和行數。 |
| 接續觀看 | 在「紀錄」按日期尋找作品，按「繼續觀看」接續進度。已收藏的作品可在「收藏」找到。 |
| 回報問題 | 開啟「設定 → 回報問題」，用手機掃碼或寄電郵至 support@aulama.org。 |

在「設定」切換廣東話、繁體中文或簡體中文，調整預覽、精簡動畫與閒置休眠時間。支援 4K 輸出的裝置可在播放器調整畫質。平衡模式先在原始解像度處理動畫線條，減少高解像度運算。實際流暢度取決於裝置與片源。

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

影片由第三方來源提供，播放可能受片源、網絡或所在地區影響。

[回報問題](https://github.com/siumiu1968/AulamaAnime_TV/issues/new) · 請附上電視型號、系統和 App 版本及重現步驟，切勿公開帳戶資料。

## 致謝

本專案參考並延伸 [peacefulprogram/sakura-animation](https://github.com/peacefulprogram/sakura-animation)，並針對 Aulama 品牌介面、中文搜尋、來源協調、播放穩定性與 Android TV 遙控操作持續調整。

---

若 Aulama Anime TV 對您有所幫助，按下一顆 **Star** 就是最直接的支持，也能讓更多想在 Android TV／Google TV 觀看動漫的用戶找到本專案。
