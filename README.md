<p align="right"><a href="./README.md"><img src="./docs/assets/lang-zh-active.svg" height="36" alt="繁體中文（目前語言）"></a><a href="./README.yue-Hant.md"><img src="./docs/assets/lang-yue.svg" height="36" alt="廣東話"></a><a href="./README.zh-CN.md"><img src="./docs/assets/lang-cn.svg" height="36" alt="简体中文"></a></p>

<picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/opening-zh.webp"><img src="./docs/assets/opening-zh.svg" width="100%" alt="Aulama Anime TV · Android TV / Google TV"></picture>

**Aulama Anime TV** 專為 Android TV 和 Google TV 設計。拿起遙控器，看看今天哪部更新了，或從昨晚停下的那一幕繼續看。

<p align="center">
  <a href="https://github.com/siumiu1968/AulamaAnime_TV/releases/latest"><picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/download-zh.webp"><img src="./docs/assets/download-zh.svg" width="222" alt="下載正式版 APK"></picture></a>
  <br>
  需 Android 5.0 或以上 · <a href="https://github.com/siumiu1968/AulamaAnime_TV/releases">所有電視版本</a> · <a href="https://aulama.org/anime/downloads/">下載 macOS 版（DMG）</a>
</p>

**電視正式版 3.3.7** 已支援本機 4K 升頻和投放續播。**macOS 版已開放下載**，可單獨使用。要由 Mac 協助電視處理畫面，或在電視上看彈幕，需使用 **TV 4.0 測試版**。

[本機 4K 升頻](#本機-4k-升頻) · [macOS 版與電視協作](#macos-版與電視協作) · [安裝與登入](#安裝與登入) · [遙控器指南](#遙控器指南) · [播放設定](#播放設定) · [版本里程碑](#版本里程碑)

## 介面操作示範

以下示範取自測試版。可以從首頁切換精選作品，往下瀏覽推薦，再到「發現」和「時間表」找新番。正式版的選單和操作可能略有不同。

<picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/cover.png"><img src="./docs/screenshots/home-featured.webp" width="100%" alt="用遙控器瀏覽首頁、發現和時間表"></picture>

## 本機 4K 升頻

**電視可以自行升頻，無需連接電腦。** 在支援的裝置上開啟 4K，可即時將相容的 1080p 動畫升頻至 3840 × 2160，片源本身仍是 1080p。

**TV 4.0 測試版** 的播放器整合了 AniLuma4K。播放 24 fps 動畫時，每幀只有約 42 毫秒的處理時間，播放器會依裝置選擇保留線條細節的方式。

- **部分 Android TV** 使用輕量模型，從 [Anime4K x2 S](https://github.com/bloc97/Anime4K/blob/master/glsl/Upscale/Anime4K_Upscale_CNN_x2_S.glsl) 的升頻結果學習如何重建線條。
- **Google TV Streamer** 的「畫質」模式則由 GPU 先橫向、再縱向放大畫面，按相鄰像素的亮度差調整銳化強度，減少細線閃爍。

在 [AniLuma4K 獨立播放器實測](https://github.com/siumiu1968/AniLuma4K/blob/main/android-tv/benchmarks/README.md#sustained-playback)中，Android TV 和 Google TV Streamer（平衡模式）各自把同一段 1080p SDR 影片升頻至 4K，連續播放 **61 分鐘**，平均 **24 fps**。

在正式版的播放控制列選「畫質」，先試「4K・平衡」，播放流暢再試「4K・畫質」。選「畫質・關閉」即可切回原畫。下圖是 TV 4.0 測試版的「4K」選單，用左右鍵調整。

| 平衡 | 畫質 |
| :---: | :---: |
| ![4K 滑桿調至「平衡」](./docs/screenshots/4k-balanced.webp) | ![4K 滑桿調至「畫質」](./docs/screenshots/4k-quality.webp) |

## macOS 版與電視協作

[下載 Aulama Anime macOS 版](https://aulama.org/anime/downloads/)　適用於配備 **Apple 晶片**、執行 **macOS 14 或以上版本** 的 Mac。

下載中心會依瀏覽器語言選擇安裝說明，也可手動切換「安裝語言」。打開 DMG，將 **Aulama Anime** 拖到「應用程式」資料夾，再從該處打開。目前版本未經 Apple 公證。如首次開啟受阻，請先確認檔案來自官網，再參閱下載頁的「首次打開時遭到阻擋？」。

### 讓 Mac 幫電視處理畫面（TV 4.0 測試版）

1. Mac 和電視連上同一個區域網路，打開兩邊的 App，登入同一個 **Aulama ID**。
2. 在 Mac 帳戶選單開啟「電視 4K 協作」。在電視播放器選「4K」→「連接 MacBook」。
3. 在 Mac 輸入電視顯示的 **6 位數配對碼**。在支援的裝置上，可分別調整 4K 升頻和 HDR 增強。

配對後，兩部裝置在同一網路上會自動嘗試重新連線。打開 Mac 上的「管理電視」，可查看哪些電視正在使用協作功能。Mac 依負載最多可同時協助 4 部電視，資源不足時優先處理最近開始播放的電視，其他電視可繼續播放原片。

## 安裝與登入

Android 電視盒也可以安裝。採用通用 APK，32 位元和 64 位元裝置使用同一個安裝檔。

1. 在[最新正式版](https://github.com/siumiu1968/AulamaAnime_TV/releases/latest)的 **Assets** 下載副檔名為 `.apk` 的安裝檔，透過 USB 隨身碟或區域網路傳到電視。
2. 用電視的檔案管理器開啟 APK，依畫面提示安裝。升級時直接覆蓋安裝，保留原有資料。
3. 打開 App，選擇用 Aulama ID 登入。用手機掃描電視上的 QR Code，再於手機確認。部分作品需要登入才能查看詳情或播放。

| 選擇介面語言 | 登入或試用 |
| :---: | :---: |
| ![選擇介面語言](./docs/screenshots/welcome.webp) | ![登入或試用](./docs/screenshots/sign-in.webp) |

**想先試用？** 正式版選「免登入使用」，觀看紀錄和收藏會留在這部電視。TV 4.0 測試版選「訪客試用」，試用期從首次安裝起算一個月，更新不會重新計時。登入時若看到匯入提示，請先核對帳戶，再選「匯入帳戶」或「分開保留」。

## 今晚看什麼？

**打開首頁**，把焦點移到「查看詳情」。按左右鍵換一部精選，往下按就能瀏覽「為你推介」、「今日更新」和「最新劇場版」。封面左上角有評分，下方標示更新時間或完結狀態。

![首頁「為你推介」的焦點框、評分與更新時間](./docs/screenshots/home-updates.webp)

**只記得播出日？** 在「時間表」按左右鍵選日期，按下鍵選作品。TV 4.0 測試版預設選中昨天，方便補看深夜更新。星期日按右就回到星期一，星期一按左也能回到星期日。

想按題材或年份找作品，可以到「發現」選「篩選」。瀏覽時不會自動播放預覽。

| 按星期找新集數 | 依題材和年份篩選 |
| :---: | :---: |
| ![按星期找新集數](./docs/screenshots/timeline.webp) | ![依題材和年份篩選](./docs/screenshots/discover.webp) |

**片名太長，不想用遙控器逐字輸入？** 讓手機與電視連上同一個 Wi-Fi，掃描「搜尋」頁的 QR Code，直接在手機打字。也可以試試別名、簡繁體片名或日文原名。支援語音輸入的電視還能用語音搜尋。

**找到想看的作品後，按 OK 查看詳情。** 選「簡介」展開故事內容，把「正序」切換成「倒序」，讓最新一集排到前面。從集數列再往下按，就能找到相關作品。

| 選集、收藏與展開簡介 | 往下看相關作品 |
| :---: | :---: |
| ![選集、收藏與展開簡介](./docs/screenshots/detail.webp) | ![往下看相關作品](./docs/screenshots/related-anime.webp) |

## 遙控器指南

播放時，控制列顯示或收起都可以長按 **OK／確認鍵** 加速。以下操作以 TV 4.0 測試版為例。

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
| 調整畫質 | 選「4K」，用左右鍵調整。播放不順時，先降低升頻強度或關閉增強。 |
| 回到上一層 | 按返回鍵收起選單或控制列，再按返回離開播放器。 |

| 進度條與播放控制 | 片頭跳過提示 |
| :---: | :---: |
| ![進度條與播放控制](./docs/screenshots/player.webp) | ![片頭跳過提示](./docs/screenshots/skip-intro.webp) |

### 看到一半，怎樣換集或換線路？

在控制列選「集數」，用上下鍵選集，按 OK 播放。有多條線路時，從集數清單按左鍵，再按 OK 查看線路。

**TV 4.0 測試版** 會在每條線路旁顯示集數，綠色代表集數最多。選好線路會先回到集數清單，選定一集並按 <kbd>OK</kbd> 才會切換。若播放失敗，播放器會自動嘗試其他提供同一集的線路。

| 從集數清單按左鍵 | 選擇可用線路 |
| :---: | :---: |
| ![從集數清單按左鍵](./docs/screenshots/episodes.webp) | ![選擇可用線路](./docs/screenshots/sources.webp) |

## 找回上次看到的那一幕

- **繼續觀看**　首頁會列出尚未看完的作品，以及追到最新一集後又有更新的收藏。還沒看完的那一集，連預覽也會從上次停下的位置開始。
- **紀錄**　正式版從「我的片庫」查看最近觀看。TV 4.0 測試版將「紀錄」和「收藏」分開，還能用「月曆」按日期找回看過的作品。
- **收藏**　在詳情頁按「收藏」。作品有新集數時，封面會顯示提示。登入同一個 Aulama ID，收藏與進度就能跨裝置同步。

| 近期觀看與續播 | 按月份瀏覽收藏 |
| :---: | :---: |
| ![近期觀看與續播](./docs/screenshots/history.webp) | ![按月份瀏覽收藏](./docs/screenshots/library.webp) |

<details>
<summary>看看怎樣用月曆找作品</summary>

![月曆上的標記代表當天有觀看紀錄](./docs/screenshots/calendar.webp)

</details>

## 播放設定

從右上角頭像進入「設定」。以下以 **TV 4.0 測試版** 為例，正式版 3.3.7 支援繁體和簡體中文，尚未提供彈幕。

- **預覽與播放**　封面預設停留 **5 秒** 開始預覽，可調成 3 至 30 秒。預覽實際播放滿 **60 秒** 後會進入播放器，可調成 15 至 180 秒。用左右鍵調整時間。只想看片段，就關閉「自動進入播放器」。想安靜選片，開啟「預覽靜音」即可。
- **彈幕**　登入後可在播放控制列開啟彈幕。覺得擋住畫面，可以調低不透明度、縮小字體或減少行數。
- **介面與音效**　切換繁體中文、廣東話或簡體中文，調整介面音效，或開啟「精簡動畫」。
- **系統與更新**　在「更新頻道」選「正式版」只接收正式更新，選「搶先版」也會收到較新的測試版本。

| 預覽時間與靜音 | 彈幕字體、透明度與行數 |
| :---: | :---: |
| ![預覽時間與靜音](./docs/screenshots/preview.webp) | ![彈幕字體、透明度與行數](./docs/screenshots/danmaku.webp) |

## 換個螢幕，接著看

在 [macOS 版](https://aulama.org/anime/downloads/)、[Android 手機版](https://aulama.org/anime/downloads/) 或[網頁版](https://aulama.org/anime/)登入同一個 Aulama ID，就能同步收藏和觀看進度。

**想把正在看的那一集投到電視？** 在電視打開 Aulama Anime TV，確認已登入同一個帳戶。在 Mac 或網頁播放器選「投放至電視」，再選電視名稱，即可從目前位置接著看。投放不需要 4K 協作配對。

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
| **4.0 測試版** | 改善本機 4K 升頻，加入 Mac 協作、HDR 增強和彈幕。改善介面捲動和焦點切換，播放器可先看各線路的集數再選集。 |
| **3.3** | 讓海報自然過渡到影片預覽，按時間整理片庫，改善逐集進度同步、續播與評分顯示。 |
| **3.2** | 支援多條播放線路與自動回退，加入收藏新集提示。長按 OK 可鎖定兩倍速，片頭片尾更容易跳過。 |
| **2.9–3.1** | 片名跟著封面換色，長標題平滑捲動，轉場也跟著遙控器方向滑動。搜尋開始支援別名和日文原名。 |
| **2.6–2.8** | 電視支援 Aulama ID 和個人化推介。網頁看了一半的作品，可以投放到電視接著看。 |

[查看所有版本](https://github.com/siumiu1968/AulamaAnime_TV/releases) · [下載最新正式版 APK](https://github.com/siumiu1968/AulamaAnime_TV/releases/latest)

如果這個 App 讓你在電視上追番更方便，歡迎在 GitHub 點一顆 **Star**，支持我繼續開發。
