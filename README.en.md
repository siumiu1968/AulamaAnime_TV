<p align="right"><a href="./README.md"><img src="./docs/assets/lang-zh.svg" height="32" alt="繁體中文"></a><a href="./README.yue-Hant.md"><img src="./docs/assets/lang-yue.svg" height="32" alt="廣東話"></a><a href="./README.zh-CN.md"><img src="./docs/assets/lang-cn.svg" height="32" alt="简体中文"></a><a href="./README.en.md"><img src="./docs/assets/lang-en-active.svg" height="32" alt="English (current language)"></a></p>

<picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/opening-en.webp"><img src="./docs/assets/opening-en.svg" width="100%" alt="Aulama Anime TV for Android TV and Google TV"></picture>

**Aulama Anime TV** lets you follow weekly anime releases on Android TV and Google TV. Find out what aired today, start a movie or pick up the episode you were watching on your phone.

**Want English menus and subtitles?** Choose the **4.1 beta** from the releases page. The stable 4.0.0 release has Chinese menus. English subtitle availability varies by title and episode.

<p align="center">
  <a href="https://github.com/siumiu1968/AulamaAnime_TV/releases"><picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/download-en.webp"><img src="./docs/assets/download-en.svg" width="222" alt="Get the beta APK from GitHub Releases"></picture></a>
  <br>
  Android 5.0 or later · <a href="https://github.com/siumiu1968/AulamaAnime_TV/releases/latest">Stable APK</a> · <a href="https://aulama.org/anime/downloads/">Download for macOS</a>
</p>

[Switch to English](#switch-to-english) · [Find a show](#find-a-show) · [Remote controls](#remote-controls) · [Playback settings](#playback-settings) · [4K and Mac pairing](#4k-and-mac-pairing)

## Switch to English

**Installing for the first time?** Open the [releases page](https://github.com/siumiu1968/AulamaAnime_TV/releases), find the latest **4.1.0-beta** entry and expand **Assets**. Download the universal `.apk` file. The same file works on 32-bit and 64-bit Android TV devices.

1. Copy the APK to your TV over your home network or with a USB drive. Open it in the TV’s file manager and follow the installation prompts.
2. Choose **English** on the welcome screen.
3. To sign in with your Aulama ID, scan the QR code on your phone and confirm there. You can also try guest mode for one month from the first installation. Some titles require you to sign in.

**Already using a Chinese version?** Use the profile icon at the top right to open Settings. These labels will help you find the right options before the language changes.

| What you need | Where to go |
| --- | --- |
| Get the beta from 4.0 | **設定** → **系統與更新** → **更新頻道**. Press OK to select **搶先版** (Preview), then choose **檢查更新** (Check for updates). |
| Change the language after updating | **設定** → **介面與音效** → **介面語言**. Press left or right to select **English**, then leave the selection there until the interface switches. |
| Change it back | **Settings → Interface and sound → Language**. Select 繁體中文, 廣東話 or 简体中文. |

For English subtitles, open a title and look for **English Sub**. If a backup source is available, check that it has the episode you want. An English subtitle track does not imply an English dub.

## Find a show

On **Home**, highlight **View details** and press left or right to browse featured titles. Press down for recommendations and recent releases. The screenshots below show the Chinese interface.

<picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/cover.png"><img src="./docs/screenshots/home-featured.webp" width="100%" alt="Browsing featured titles, recommendations and the weekly schedule with a TV remote"></picture>

- **Schedule** shows when episodes are due in your local time in the English beta. Use left or right to change days and down to browse the shows.
- **Discover** lets you filter by genre and year.
- **Search** lets you enter a title on your phone. Connect both devices to the same Wi-Fi network and scan the QR code on the search screen. You can also use voice search on supported TVs.

Open a title to read the synopsis, save it to **Favorites** or choose an episode. Press down from the episode row to browse related titles. For a film, choose **Play movie** or **Resume movie**.

| Choose an episode | Browse related titles |
| :---: | :---: |
| ![Title details and episode list](./docs/screenshots/detail.webp) | ![Related anime below the episodes](./docs/screenshots/related-anime.webp) |

## Remote controls

<picture><source media="(prefers-reduced-motion: reduce)" srcset="./docs/assets/ok-en.webp"><img src="./docs/assets/ok-en.svg" width="100%" alt="Hold OK for 2× speed, keep holding for three seconds to lock it, then press OK again to restore the previous speed"></picture>

| To | Use the remote |
| --- | --- |
| Pause or resume | Tap <kbd>OK</kbd> during playback. |
| Speed up briefly | Hold <kbd>OK</kbd> for half a second to play at 2×. Release before three seconds to return to your previous speed. |
| Lock 2× speed | Hold <kbd>OK</kbd> for three seconds in total. Tap <kbd>OK</kbd> or <kbd>Back</kbd> to restore your previous speed. |
| Skip an opening or ending | Press <kbd>OK</kbd> when the skip prompt appears. If it disappears while the segment is still playing, press ↑ or ↓ to bring it back. |
| Stay for a post-credits scene | When the next episode countdown starts, choose to keep watching the current episode. |
| Seek | On the progress bar, tap ← or → to jump five seconds for videos up to 30 minutes long, or ten seconds for longer videos. Hold to move faster. |
| Switch episodes or sources | Open the episode list. Use ↑ or ↓ to choose an episode, or press ← and then <kbd>OK</kbd> to see the available sources. Select a source, then confirm the episode. |
| Exit | Press <kbd>Back</kbd> to close an open menu or the controls. Press it again to leave the player. |

| Playback controls | Choosing a source |
| :---: | :---: |
| ![Player controls and timeline](./docs/screenshots/player.webp) | ![Sources with available episode counts](./docs/screenshots/sources.webp) |

## Playback settings

Open **Settings** from the profile icon.

- **Previews & playback** lets you mute previews, adjust the delay or turn off **Auto-open player**. By default, a preview starts after five seconds and opens the player after one minute of playback.
- **Comments** controls the scrolling messages over the video, also called *danmaku*. English comments are off by default. When enabled, the app can use [Google Translate](https://cloud.google.com/translate) on supported devices to translate Chinese comments from the same episode. The first use may download a language model. Adjust the text size, opacity and number of rows to keep the picture clear.
- **System and updates** lets you switch between the **Stable** and **Preview** update channels. Changing channels affects future updates.

The player uses opening and ending times from AniSkip, Anime Skip and IntroDB, along with episode and source corrections. Skip prompts appear when timings are available and the corresponding setting is on.

## Continue watching on another device

Sign in with the same Aulama ID on your TV, the [web player](https://aulama.org/anime/), [Android phone or Mac](https://aulama.org/anime/downloads/) to sync progress and favorites. **History** helps you find an episode by date. **Favorites** shows when a saved series has a new episode.

To move a video from the web player or Mac to your TV, open the TV app, choose the cast option on the other device and select your TV. Casting works without 4K pairing.

## 4K and Mac pairing

Supported TVs can upscale 1080p video to 4K during playback. Open **4K** in the player and try Balanced first. If playback stays smooth, try Quality. Turn upscaling off to return to the original picture.

| Balanced | Quality |
| :---: | :---: |
| ![Balanced 4K mode](./docs/screenshots/4k-balanced.webp) | ![Quality 4K mode](./docs/screenshots/4k-quality.webp) |

To let a Mac help process the picture, [download the macOS app](https://aulama.org/anime/downloads/) on an Apple silicon Mac running macOS 14 or later.

1. Connect the Mac and TV to the same local network. Open both apps and sign in with the same Aulama ID.
2. Enable TV 4K in the Mac account menu. In the TV player, choose **4K → Connect Mac**.
3. Enter the six-digit code shown on your TV into the Mac app. On supported devices, you can adjust 4K upscaling and HDR enhancement separately.

## About the project

Aulama Anime TV uses Kotlin, Jetpack Compose for TV and AndroidX Media3 ExoPlayer. [siumiu1968](https://github.com/siumiu1968) designed and developed the app, building on [sakura-animation](https://github.com/peacefulprogram/sakura-animation). The [AniLuma4K](https://github.com/siumiu1968/AniLuma4K) upscaler builds on work by bloc97 and the [Anime4K](https://github.com/bloc97/Anime4K) contributors.

Videos stream from third-party sources. Playback may use temporary buffering or caching. Availability depends on your region, network and the source. All rights belong to the respective copyright holders.

[Report an issue](https://github.com/siumiu1968/AulamaAnime_TV/issues/new) or email [support@aulama.org](mailto:support@aulama.org). Include the app version and steps to reproduce the problem. Keep account details and sign-in QR codes private.

[All TV releases](https://github.com/siumiu1968/AulamaAnime_TV/releases) · [Stable APK](https://github.com/siumiu1968/AulamaAnime_TV/releases/latest)
