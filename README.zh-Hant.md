<p align="right"><a href="./README.md"><img src="./docs/assets/lang-zh-active.svg" height="36" alt="繁體中文（目前語言）"></a><a href="./README.yue-Hant.md"><img src="./docs/assets/lang-yue.svg" height="36" alt="廣東話"></a><a href="./README.zh-CN.md"><img src="./docs/assets/lang-cn.svg" height="36" alt="简体中文"></a></p>

<picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/opening-zh.webp"><img src="./docs/assets/opening-zh.svg" width="100%" alt="Aulama Anime TV · Android TV / Google TV"></picture>

**Aulama Anime TV** 專為 Android TV 和 Google TV 設計。拿起遙控器，看看今天哪部更新了，或從昨晚停下的那一幕繼續看。

<p align="center">
  <a href="https://github.com/siumiu1968/AulamaAnime_TV/releases/latest"><picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/download-zh.webp"><img src="./docs/assets/download-zh.svg" width="222" alt="下載正式版 APK"></picture></a>
  <br>
  需 Android 5.0 或以上 · <a href="https://github.com/siumiu1968/AulamaAnime_TV/releases">所有版本</a>
</p>

[本機 4K 升頻](#本機-4k-升頻) · [安裝與登入](#安裝與登入) · [遙控器指南](#遙控器指南) · [播放設定](#播放設定) · [版本里程碑](#版本里程碑)

## 介面操作示範

從首頁切換精選作品，往下瀏覽推薦，再到「發現」和「時間表」找新番。影片與截圖取自測試版，部分畫面與正式版略有不同。

<picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/cover.png"><img src="./docs/screenshots/home-featured.webp" width="100%" alt="用遙控器瀏覽首頁、發現和時間表"></picture>

## 本機 4K 升頻

**不用連接電腦，也能在電視上即時升頻至 4K。** Aulama 將自家開發的 AniLuma4K 電視版整合到播放器。支援的裝置可在本機將相容的 1080p 動畫升頻至 3840 × 2160，片源本身仍是 1080p。

播放 24 fps 動畫時，每隔約 42 毫秒就要顯示一幀。為了在這段時間內盡量保留髮絲和眼睛輪廓等細節，我們會按裝置選擇處理方式。

- **部分 Android TV** 使用輕量模型，從 [Anime4K x2 S](https://github.com/bloc97/Anime4K/blob/master/glsl/Upscale/Anime4K_Upscale_CNN_x2_S.glsl) 的升頻結果學習如何重建線條。
- **Google TV Streamer** 的「畫質」模式則由 GPU 先橫向、再縱向放大畫面，按相鄰像素的亮度差調整銳化強度，減少細線閃爍。

在 [AniLuma4K 獨立播放器實測](https://github.com/siumiu1968/AniLuma4K/blob/main/android-tv/benchmarks/README.md#sustained-playback)中，Android TV 和 Google TV Streamer（平衡模式）各自把同一段 1080p SDR 影片升頻至 4K，連續播放 **61 分鐘**，平均 **24 fps**。

播放時打開控制列，選「畫質」，用左右鍵調整。建議先試「平衡」，播放流暢再試「畫質」。選「關閉」即可切回原畫。

| 平衡 | 畫質 |
| :---: | :---: |
| ![4K 滑桿調至「平衡」](./docs/screenshots/4k-balanced.webp) | ![4K 滑桿調至「畫質」](./docs/screenshots/4k-quality.webp) |

**同樣輸出 4K，細節處理仍有差別。** 電視版優先維持播放流暢，簡化了高效能電腦版的影像修復流程。我們正在測試 [Mac 協作模式](https://github.com/siumiu1968/AniLuma4K/tree/main/android-tv/assist)，讓同一區域網路內的 Mac 負責較繁重的畫面處理，再把影片傳回電視播放。

## 安裝與登入

Android 電視盒也可以安裝。採用通用 APK，32 位元和 64 位元裝置使用同一個安裝檔。

1. 在[最新正式版](https://github.com/siumiu1968/AulamaAnime_TV/releases/latest)的 **Assets** 下載副檔名為 `.apk` 的安裝檔，透過 USB 隨身碟或區域網路傳到電視。
2. 用電視的檔案管理器開啟 APK，依畫面提示安裝。升級時直接覆蓋安裝，保留原有資料。
3. 開啟 App。選「登入 Aulama ID」，用手機掃描電視上的 QR Code，再於手機確認登入。部分作品需要登入才能查看詳情或播放。

| 選擇介面語言 | 登入或試用 |
| :---: | :---: |
| ![選擇介面語言](./docs/screenshots/welcome.webp) | ![登入或試用](./docs/screenshots/sign-in.webp) |

**可以先選「訪客試用」。** 試用期從首次安裝起算一個月，更新不會重新計時。觀看紀錄和收藏先留在這部電視。登入時若看到匯入提示，可選「匯入帳戶」同步到自己的帳戶，或選「分開保留」讓資料留在訪客模式。與家人共用電視時，先確認登入的是誰的帳戶。

## 今晚看什麼？

**打開首頁**，把焦點移到「查看詳情」。按左右鍵換一部精選，往下按就能瀏覽「為你推介」、「今日更新」和「最新劇場版」。封面左上角有評分，下方標示更新時間或完結狀態。

![首頁「為你推介」的焦點框、評分與更新時間](./docs/screenshots/home-updates.webp)

**只記得播出日？** 在「時間表」左右切換星期，再往下選作品。想慢慢挑，就打開「發現」，按「篩選」選擇電視動畫或劇場版，再按題材和年份縮小範圍。「發現」不會自動播放預覽。

| 按星期找新集數 | 依題材和年份篩選 |
| :---: | :---: |
| ![按星期找新集數](./docs/screenshots/timeline.webp) | ![依題材和年份篩選](./docs/screenshots/discover.webp) |

**片名太長，不想用遙控器逐字輸入？** 讓手機與電視連上同一個 Wi-Fi，掃描「搜尋」頁的 QR Code，直接在手機打字。也可以試試別名、簡繁體片名或日文原名。支援語音輸入的電視還能用語音搜尋。

**找到想看的作品後，按 OK 查看詳情。** 選「簡介」展開故事內容，把「正序」切換成「倒序」，讓最新一集排到前面。從集數列再往下按，就能找到相關作品。

| 選集、收藏與展開簡介 | 往下看相關作品 |
| :---: | :---: |
| ![選集、收藏與展開簡介](./docs/screenshots/detail.webp) | ![往下看相關作品](./docs/screenshots/related-anime.webp) |

## 遙控器指南

播放時，控制列顯示或收起都可以長按 **OK／確認鍵** 加速。

<picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/ok-zh.webp"><img src="./docs/assets/ok-zh.svg" width="100%" alt="長按 OK 暫時加速，按滿三秒鎖定兩倍速，再按一下還原"></picture>

| 想做什麼 | 遙控器操作 |
| --- | --- |
| 暫停或繼續 | 短按一次 <kbd>OK</kbd>。 |
| 暫時加速 | 按住 <kbd>OK</kbd> 約 0.5 秒開始 2× 播放。未滿 3 秒就鬆手，會回到原本的速度。 |
| 鎖定兩倍速 | 從按下 <kbd>OK</kbd> 起算，持續按滿 **3 秒**，放手後仍會以 2× 播放。按返回鍵或再按一下 OK 即可恢復原速。 |
| 跳過片頭或片尾 | 有跳過提示時，按 <kbd>OK</kbd> 跳過。提示會在 5 秒後收起。片頭或片尾還沒結束時，按 ↑ 或 ↓ 就能重新選中提示，再按 <kbd>OK</kbd> 確認。 |
| 看下一集或留下看彩蛋 | 片尾倒數時選「下一集」就能接著看。想聽完片尾曲或等彩蛋，選「繼續播放」。 |
| 快退或快進 | 在進度條上短按 ← 或 →，片長 30 分鐘以內每次跳 5 秒，超過 30 分鐘每次跳 10 秒。按住會逐漸加速，長片的最高速度更快。 |
| 指定播放速度 | 選控制列的倍速按鈕，從 **0.5× 到 2×** 共七種速度中挑選。 |
| 調整畫質 | 選「畫質」查看增強模式。播放不順時，選「畫質・關閉」切回原畫。 |
| 回到上一層 | 按返回鍵收起選單或控制列，再按返回離開播放器。 |

| 進度條與播放控制 | 片頭跳過提示 |
| :---: | :---: |
| ![進度條與播放控制](./docs/screenshots/player.webp) | ![片頭跳過提示](./docs/screenshots/skip-intro.webp) |

### 看到一半，怎樣換集或換線路？

在控制列選「集數」，用上下鍵選集，按 OK 播放。有多條線路時，從集數清單按左鍵，再按 OK 查看線路。

**新版預覽**　線路旁會顯示集數，綠色代表集數最多。選好線路後會回到集數清單，選定一集再按 OK 才會切換。

| 從集數清單按左鍵 | 選擇可用線路 |
| :---: | :---: |
| ![從集數清單按左鍵](./docs/screenshots/episodes.webp) | ![選擇可用線路](./docs/screenshots/sources.webp) |

## 找回上次看到的那一幕

- **繼續觀看**　首頁會列出尚未看完的作品，以及追到最新一集後又有更新的收藏。還沒看完的那一集，連預覽也會從上次停下的位置開始。
- **紀錄**　忘記片名，只記得上星期六看過？開啟「月曆」，選那一天就能找回作品。最近看過的也可以直接選「今日」或「昨日」。
- **收藏**　在詳情頁按「收藏」。作品有新集數時，封面會顯示提示。登入同一個 Aulama ID，收藏與進度就能跨裝置同步。

| 近期觀看與續播 | 按月份瀏覽收藏 |
| :---: | :---: |
| ![近期觀看與續播](./docs/screenshots/history.webp) | ![按月份瀏覽收藏](./docs/screenshots/library.webp) |

<details>
<summary>看看怎樣用月曆找作品</summary>

![月曆上的標記代表當天有觀看紀錄](./docs/screenshots/calendar.webp)

</details>

## 播放設定

從右上角頭像進入「設定」。可以分別調整開始預覽和進入播放器的時間。

- **預覽與播放**　封面預設停留 **5 秒** 開始預覽，可調成 3 至 30 秒。預覽實際播放滿 **60 秒** 後會進入播放器，可調成 15 至 180 秒。用左右鍵調整時間。只想看片段，就關閉「自動進入播放器」。想安靜選片，開啟「預覽靜音」即可。
- **彈幕**　登入後可在播放控制列開啟彈幕。覺得擋住畫面，可以調低不透明度、縮小字體或減少行數。
- **介面與音效**　切換繁體中文、廣東話或簡體中文，調整介面音效，或開啟「精簡動畫」。
- **系統與更新**　在「更新頻道」選「正式版」只接收正式更新，選「搶先版」也會收到較新的測試版本。

| 預覽時間與靜音 | 彈幕字體、透明度與行數 |
| :---: | :---: |
| ![預覽時間與靜音](./docs/screenshots/preview.webp) | ![彈幕字體、透明度與行數](./docs/screenshots/danmaku.webp) |

## 換個螢幕，接著看

出門用 [Android 手機版](https://aulama.org/anime/downloads/)，在電腦打開 [Aulama Anime 網頁版](https://aulama.org/anime/)。電視上也可以到「設定 → 網頁版與 Android App」，用手機掃描對應的 QR Code。

**在電腦看到一半，想換到客廳？** 先在電視上打開 Aulama Anime TV，用和網頁相同的 Aulama ID 登入。在網頁播放器選「投放至電視」，再選這部電視，就能從同一集、同一個位置接著看。

如果你也喜歡研究畫質，可以看看獨立專案 **[AniLuma4K](https://github.com/siumiu1968/AniLuma4K)**。它在瀏覽器中即時提升動畫解析度，還能把 SDR 轉成 HDR，兩項功能可以分開使用。

## 技術簡介

電視版以 **Kotlin** 和 **Jetpack Compose for TV** 製作介面與遙控器導覽，使用 **AndroidX Media3 ExoPlayer** 播放 HLS 串流。OkHttp 負責網路請求，Coil 載入及快取封面，Room 保存本機紀錄。網頁版使用 React、TypeScript 和 JavaScript，兩個版本共用 Node.js 後端。

## 片頭與片尾時間

播放器參考 **AniSkip、Anime Skip 和 IntroDB** 的時間標記。不同播放線路的同一集，片頭可能相差幾秒。Aulama 會將逐集核對的修正保存在伺服器，亦可為個別線路設定專屬時間。播放時優先採用適用的人工修正，缺少的段落再由第三方資料補足。

## 影片來源與版權聲明

影片串流均來自網路上的公開第三方來源。Aulama Anime TV 不建立或永久儲存影片庫，播放時可能產生暫時緩衝或快取。影片版權歸各權利人所有，播放情況視乎來源、網路及所在地區而定。

## 開發與致謝

由 [siumiu1968](https://github.com/siumiu1968) 設計與開發。專案參考並延伸自 [sakura-animation](https://github.com/peacefulprogram/sakura-animation)。

感謝 bloc97 與 [Anime4K](https://github.com/bloc97/Anime4K) 的貢獻者。我們以 Anime4K x2 S 處理合成線條圖，透過[知識蒸餾](https://github.com/siumiu1968/AniLuma4K/blob/main/android-tv/distill.py)訓練電視用的輕量模型。Aulama 負責電視端的硬體適配、即時渲染與播放器整合。

遇到問題可[在 GitHub 回報](https://github.com/siumiu1968/AulamaAnime_TV/issues/new)或來信 [support@aulama.org](mailto:support@aulama.org)，附上電視型號、App 版本和操作步驟。請勿公開帳戶資料或登入 QR Code。

## 版本里程碑

| 版本 | 這一代的改變 |
| --- | --- |
| **測試版** | 全面打磨介面細節，讓封面滑動、焦點切換、選集和選單開合更絲滑流暢。新增彈幕，分開紀錄與收藏，加入月曆和自訂預覽時間。 |
| **3.3** | 讓海報自然過渡到影片預覽，按時間整理片庫，改善逐集進度同步、續播與評分顯示。 |
| **3.2** | 支援多條播放線路與自動回退，加入收藏新集提示。長按 OK 可鎖定兩倍速，片頭片尾更容易跳過。 |
| **2.9–3.1** | 片名跟著封面換色，長標題平滑捲動，轉場也跟著遙控器方向滑動。搜尋開始支援別名和日文原名。 |
| **2.6–2.8** | 電視支援 Aulama ID 和個人化推介。網頁看了一半的作品，可以投放到電視接著看。 |

[查看所有版本](https://github.com/siumiu1968/AulamaAnime_TV/releases) · [下載最新正式版 APK](https://github.com/siumiu1968/AulamaAnime_TV/releases/latest)

如果這個 App 讓你在電視上追番更方便，歡迎在 GitHub 點一顆 **Star**，支持我繼續開發。
