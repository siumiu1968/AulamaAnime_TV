<p align="right"><a href="./README.md"><img src="./docs/assets/lang-zh.svg" height="36" alt="繁體中文"></a><a href="./README.yue-Hant.md"><img src="./docs/assets/lang-yue-active.svg" height="36" alt="廣東話（而家用緊嘅語言）"></a><a href="./README.zh-CN.md"><img src="./docs/assets/lang-cn.svg" height="36" alt="简体中文"></a></p>

<picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/opening-yue.webp"><img src="./docs/assets/opening-yue.svg" width="100%" alt="Aulama Anime TV · Android TV / Google TV"></picture>

**Aulama Anime TV** 專為 Android TV 同 Google TV 而設。攞起個遙控，睇吓今日邊套出咗新一集，或者由尋晚睇到嗰幕繼續睇。

<p align="center">
  <a href="https://github.com/siumiu1968/AulamaAnime_TV/releases/latest"><picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/download-zh.webp"><img src="./docs/assets/download-zh.svg" width="222" alt="下載正式版 APK"></picture></a>
  <br>
  適用於 Android 5.0 或以上 · <a href="https://github.com/siumiu1968/AulamaAnime_TV/releases">所有電視版本</a> · <a href="https://aulama.org/anime/downloads/">下載 macOS 版（DMG）</a>
</p>

**電視正式版 3.3.7** 支援本機 4K 升頻同投放續播。**macOS 版已經有得下載**，可以單獨用。想用 Mac 幫電視處理畫面，或者喺電視睇彈幕，就要用 **TV 4.0 測試版**。

[本機 4K 升頻](#本機-4k-升頻) · [macOS 版同電視協作](#macos-版同電視協作) · [安裝同登入](#安裝同登入) · [遙控器點用](#遙控器點用) · [播放設定](#播放設定) · [版本里程碑](#版本里程碑)

## 介面操作示範

以下示範係用測試版拍嘅。喺首頁撳左右轉精選，向下睇推薦，再去「發現」同「時間表」搵新番。正式版嘅選單同操作可能有少少分別。

<picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/cover.png"><img src="./docs/screenshots/home-featured.webp" width="100%" alt="用遙控器睇首頁、發現同時間表"></picture>

## 本機 4K 升頻

**唔使駁電腦，電視自己都可以升頻。** 喺支援嘅裝置開啟 4K，就可以即時將相容嘅 1080p 動畫升頻到 3840 × 2160，片源本身仍然係 1080p。

**TV 4.0 測試版** 嘅播放器用咗 AniLuma4K。播 24 fps 動畫，每格畫面得大約 42 毫秒處理時間，播放器會按硬件揀合適嘅方法保留線條細節。

- **部分 Android TV** 用輕量模型，從 [Anime4K x2 S](https://github.com/bloc97/Anime4K/blob/master/glsl/Upscale/Anime4K_Upscale_CNN_x2_S.glsl) 嘅升頻結果學習點樣重建線條。
- **Google TV Streamer** 嘅「畫質」模式就用 GPU 先打橫、再打直放大畫面，按相鄰像素嘅光暗差距調校銳化力度，減少幼線閃爍。

我哋用 [AniLuma4K 獨立播放器實測](https://github.com/siumiu1968/AniLuma4K/blob/main/android-tv/benchmarks/README.md#sustained-playback)，Android TV 同 Google TV Streamer（平衡模式）各自將同一段 1080p SDR 影片升頻到 4K，連續播咗 **61 分鐘**，平均 **24 fps**。

喺正式版嘅播放控制列揀「畫質」，先試「4K・平衡」，播得順再試「4K・畫質」。揀「畫質・關閉」就轉返原畫。下圖係 TV 4.0 測試版嘅「4K」選單，撳左右掣調校。

| 平衡 | 畫質 |
| :---: | :---: |
| ![4K 滑桿調到「平衡」](./docs/screenshots/4k-balanced.webp) | ![4K 滑桿調到「畫質」](./docs/screenshots/4k-quality.webp) |

## macOS 版同電視協作

[下載 Aulama Anime macOS 版](https://aulama.org/anime/downloads/)　適用於配備 **Apple 晶片**、用緊 **macOS 14 或以上版本** 嘅 Mac。

下載中心會跟瀏覽器語言揀安裝說明，你亦可以自己揀「安裝語言」。打開 DMG，將 **Aulama Anime** 拖入「應用程式」，再喺嗰度開啟。呢個版本未經 Apple 公證。第一次開唔到嘅話，先確認個檔案係由官網下載，再睇下載頁嘅「首次開啟受阻？」。

### 用 Mac 幫電視處理畫面（TV 4.0 測試版）

1. Mac 同電視連上同一個區域網絡，兩邊都開住 App，登入同一個 **Aulama ID**。
2. 喺 Mac 帳戶選單開啟「電視 4K 協作」。喺電視播放器揀「4K」→「連接 MacBook」。
3. 喺 Mac 輸入電視顯示嘅 **6 位數字配對碼**。裝置支援嘅話，可以分開調校 4K 升頻同 HDR 增強。

配對之後，兩部機喺同一個網絡就會自動嘗試連返。喺 Mac 撳「管理電視」，可以睇到邊幾部電視用緊協作功能。Mac 會按負載同時幫最多 4 部電視處理畫面。算力唔夠嗰陣，最近開始播片嘅電視優先，其他電視可以繼續播原片。

## 安裝同登入

Android 電視盒都裝到。用通用 APK，32 位元同 64 位元都係裝同一個檔案。

1. 去[最新正式版](https://github.com/siumiu1968/AulamaAnime_TV/releases/latest)，喺 **Assets** 下載檔名以 `.apk` 結尾嘅安裝檔。用 USB 手指或者屋企嘅網絡傳去電視。
2. 用電視嘅檔案管理器打開 APK，跟畫面提示安裝。舊版用戶直接覆蓋安裝，就可以保留原有資料。
3. 開 App，揀用 Aulama ID 登入。用手機掃電視上面嘅 QR Code，再喺手機確認。有啲作品要登入先睇到詳情同播到片。

| 揀介面語言 | 登入或者試睇 |
| :---: | :---: |
| ![揀介面語言](./docs/screenshots/welcome.webp) | ![登入或者試睇](./docs/screenshots/sign-in.webp) |

**想試睇先？** 正式版揀「免登入使用」，紀錄同收藏會留喺呢部電視。TV 4.0 測試版揀「以訪客身份試睇」，由第一次安裝起計一個月，更新唔會重新計。登入時見到匯入提示，記得睇清楚係邊個帳戶，再揀「匯入帳戶」或者「分開保留」。

## 今晚想睇邊套？

**想睇今日有咩更新**，喺首頁「睇詳情」撳左右掣轉精選，再撳落去就有「為你推介」、「今日更新」同「最新劇場版」。封面左上角有評分，下面會寫幾時更新，或者係咪已經完咗。

![首頁「為你推介」嘅焦點框、評分同更新時間](./docs/screenshots/home-updates.webp)

**淨係記得逢星期幾播？** 去「時間表」撳左右揀日子，再撳落去揀戲。TV 4.0 測試版一入去會揀定尋日，方便追返夜晚先更新嗰啲新番。星期日撳右就返到星期一，星期一撳左就返到星期日。

想按題材或者年份搵戲，可以去「發現」撳「篩選」。喺度揀戲嗰陣唔會自動播預覽。

| 按星期搵新一集 | 揀題材同年份 |
| :---: | :---: |
| ![按星期搵新一集](./docs/screenshots/timeline.webp) | ![揀題材同年份](./docs/screenshots/discover.webp) |

**片名咁長，唔想用遙控逐個字打？** 手機同電視連同一個 Wi-Fi，掃「搵動漫」頁面嘅 QR Code，就可以用手機打字。記得套戲嘅別名、簡繁體片名或者日文原名都可以試吓。部電視支援語音輸入嘅話，仲可以直接講個名。

**揀啱就撳 OK** 入詳情。撳「簡介」睇晒成段介紹，將「正序」轉做「倒序」就會見到最新一集排喺最前。由集數嗰行再撳落去，仲有「你可能都鍾意」。

| 揀集數、收藏同睇簡介 | 你可能都鍾意 |
| :---: | :---: |
| ![揀集數、收藏同睇簡介](./docs/screenshots/detail.webp) | ![你可能都鍾意](./docs/screenshots/related-anime.webp) |

## 遙控器點用

播緊嗰陣，就算控制列收埋咗，都可以撳實 **OK／確認掣** 加速。以下用 TV 4.0 測試版做示範。

<picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/ok-yue.webp"><img src="./docs/assets/ok-yue.svg" width="100%" alt="撳實 OK 暫時加速，撳夠三秒鎖定兩倍速，再撳一下還原"></picture>

| 想點睇 | 遙控點撳 |
| --- | --- |
| 暫停或者繼續 | 撳一下 <kbd>OK</kbd>。 |
| 暫時用兩倍速 | 撳實 <kbd>OK</kbd> 約 0.5 秒就會用 2× 播。未夠 3 秒就放手，會變返原本嘅速度。 |
| 鎖定兩倍速 | 由撳低 <kbd>OK</kbd> 嗰刻計，撳夠 **3 秒**，放手都會繼續用 2× 播。撳返回掣或者再撳一下 OK，就會變返原速。 |
| 跳過片頭或者片尾 | 見到提示就可以撳 <kbd>OK</kbd> 跳過。提示會喺 5 秒後收起。片頭或者片尾未播完，撳 ↑ 或 ↓ 就會揀返粒掣，再撳 <kbd>OK</kbd> 確認。 |
| 睇下一集或者等彩蛋 | 片尾倒數嗰陣，揀「下一集」就會接住播。想聽埋首片尾曲或者等彩蛋，揀「繼續播放」。 |
| 快退或者快進 | 喺進度條撳一下 ← 或 →，片長 30 分鐘或以下每次跳 5 秒，超過 30 分鐘就跳 10 秒。撳實會愈嚟愈快，長片嘅最高速度亦會高啲。 |
| 自己揀速度 | 撳控制列嘅倍速掣，由 **0.5× 到 2×** 有七個速度揀。 |
| 較畫質 | 揀「4K」，撳左右掣調校。播得唔順就試吓調低升頻強度，或者閂咗畫質增強。 |
| 返上一層 | 撳返回掣收埋選單或者控制列，再撳返回就離開播放器。 |

| 進度條同播放控制 | 跳過片頭提示 |
| :---: | :---: |
| ![進度條同播放控制](./docs/screenshots/player.webp) | ![跳過片頭提示](./docs/screenshots/skip-intro.webp) |

### 睇到一半想轉集或者轉線路？

喺控制列揀「集數」，撳上下揀集，再撳 OK 播放。有幾條線路嘅話，喺集數清單撳左，再撳 OK 睇線路。

**TV 4.0 測試版** 會喺每條線路旁邊顯示集數，綠色代表集數最多。揀完線路會先返去集數清單，揀好一集再撳 <kbd>OK</kbd> 先會轉線。播唔到嗰陣，播放器會自動試其他有同一集嘅線路。

| 喺集數清單撳左掣 | 揀播放線路 |
| :---: | :---: |
| ![喺集數清單撳左掣](./docs/screenshots/episodes.webp) | ![揀播放線路](./docs/screenshots/sources.webp) |

## 搵返上次睇到嗰幕

- **繼續觀看**　未睇完嗰啲，仲有追到最新又出咗新一集嘅收藏，都喺首頁搵到。未睇完嗰集，連預覽都會由上次停低嗰度開始播。
- **紀錄**　正式版喺「我的片庫」睇返最近睇過嘅作品。TV 4.0 測試版將「紀錄」同「收藏」分開，仲可以喺「月曆」揀日子，搵返嗰日睇過嘅戲。
- **收藏**　入詳情撳「收藏」。出咗新一集，封面就有提示。唔同裝置登入同一個 Aulama ID，就可以同步進度同收藏。

| 最近睇過同續播 | 按月份睇收藏 |
| :---: | :---: |
| ![最近睇過同續播](./docs/screenshots/history.webp) | ![按月份睇收藏](./docs/screenshots/library.webp) |

<details>
<summary>睇吓點用月曆搵返套戲</summary>

![月曆上有標記嘅日子就有觀看紀錄](./docs/screenshots/calendar.webp)

</details>

## 播放設定

撳右上角個頭像入「設定」。下面用 **TV 4.0 測試版** 做示範，正式版 3.3.7 支援繁體同簡體中文，暫時未有彈幕。

- **預覽同播放**　預設停喺封面 **5 秒** 開始播預覽，可以較 3 至 30 秒。預覽播夠 **60 秒** 就入播放器，可以較 15 至 180 秒。撳左右掣較時間。淨係想睇片段就閂咗「自動進入播放器」。想靜靜哋揀片，就開「預覽靜音」。
- **彈幕**　登入咗就可以喺播放控制列開彈幕。覺得遮住畫面，可以調低不透明度、較細啲字或者減少行數。
- **介面同音效**　揀廣東話、繁體中文或者簡體中文，開關介面音效，或者開「精簡動畫」。
- **系統同更新**　喺「更新頻道」揀「正式版」就只收正式更新，揀「搶先版」就連新啲嘅測試版都會收到。

| 預覽時間同靜音 | 彈幕字體、透明度同行數 |
| :---: | :---: |
| ![預覽時間同靜音](./docs/screenshots/preview.webp) | ![彈幕字體、透明度同行數](./docs/screenshots/danmaku.webp) |

## 出街都可以接住睇

喺 [macOS 版](https://aulama.org/anime/downloads/)、[Android 手機版](https://aulama.org/anime/downloads/) 或者[網頁版](https://aulama.org/anime/)登入同一個 Aulama ID，就可以同步收藏同觀看進度。

**想將睇緊嗰集投放到電視？** 喺電視開住 Aulama Anime TV，確認登入咗同一個帳戶。喺 Mac 或者網頁播放器揀「投放到電視」，再揀返部電視個名，就可以由同一個位繼續睇。淨係投放唔使做 4K 協作配對。

鍾意研究畫質嘅話，可以睇埋另一個獨立專案 **[AniLuma4K](https://github.com/siumiu1968/AniLuma4K)**。佢可以喺瀏覽器即時幫動畫提升解像度，亦可以將 SDR 轉做 HDR，兩樣可以分開用。

## 用咗咩技術

電視版用 **Kotlin** 同 **Jetpack Compose for TV** 製作介面同遙控器導覽，用 **AndroidX Media3 ExoPlayer** 播放 HLS 串流。OkHttp 負責網絡請求，Coil 載入同快取封面，Room 儲存本機紀錄。網頁版用 React、TypeScript 同 JavaScript，兩個版本共用 Node.js 後端。

## 片頭同片尾時間

播放器會參考 **AniSkip、Anime Skip 同 IntroDB** 嘅時間標記。同一集用唔同線路播，片頭有時會相差幾秒。Aulama 會將逐集核對過嘅修正儲存喺伺服器，亦可以為個別線路設定專屬時間。播放時會優先用適用嘅人工修正，未有標記嘅段落再用第三方資料補上。

## 影片來源同版權聲明

所有影片串流都嚟自網上公開嘅第三方來源。Aulama Anime TV 唔會建立或者永久儲存影片庫，播放期間可能會有短暫緩衝或者快取。影片版權屬於各權利人，播唔播到視乎來源、網絡同所在地區。

## 開發同鳴謝

由 [siumiu1968](https://github.com/siumiu1968) 設計同開發。專案喺 [sakura-animation](https://github.com/peacefulprogram/sakura-animation) 嘅基礎上繼續開發。

多謝 bloc97 同 [Anime4K](https://github.com/bloc97/Anime4K) 嘅貢獻者。我哋用 Anime4K x2 S 處理電腦生成嘅線條圖，再透過[知識蒸餾](https://github.com/siumiu1968/AniLuma4K/blob/main/android-tv/distill.py)訓練電視用嘅輕量模型。Aulama 負責針對電視硬件優化運算、即時繪製畫面，同埋整合到播放器。

遇到問題可以喺 [GitHub 回報](https://github.com/siumiu1968/AulamaAnime_TV/issues/new)，或者電郵去 [support@aulama.org](mailto:support@aulama.org)。記得寫埋電視型號、App 版本同點樣遇到個問題，唔好公開帳戶資料或者登入 QR Code。

## 版本里程碑

| 版本 | 呢一代有咩唔同 |
| --- | --- |
| **4.0 測試版** | 改善電視本機 4K 升頻，加入 Mac 協作、HDR 增強同彈幕。掃封面同轉焦點更流暢，喺播放器轉線前可以先睇每條線有幾多集。 |
| **3.3** | 封面自然過渡到影片預覽，片庫按時間分組，每一集嘅進度同步、續播同評分顯示都執得更仔細。 |
| **3.2** | 有多條線路揀，播唔到會試其他可用線路。收藏出新一集會有提示，撳實 OK 可以鎖定兩倍速，跳過片頭片尾都方便咗。 |
| **2.9–3.1** | 片名跟封面轉色，太長會慢慢捲動，轉場會跟住遙控撳嘅方向滑過去。搵戲亦可以用別名同日文原名。 |
| **2.6–2.8** | 電視可以用 Aulama ID 登入，睇到個人化推介。喺網頁睇到一半，仲可以投放去電視接住睇。 |

[睇晒所有版本](https://github.com/siumiu1968/AulamaAnime_TV/releases) · [下載最新正式版 APK](https://github.com/siumiu1968/AulamaAnime_TV/releases/latest)

如果你鍾意用 Aulama Anime TV 追番，去 GitHub 畀粒 **Star**，支持我繼續開發。
