## 繁體中文

- 修復 GG 線路偶發進入播放後一直卡在載入、需退出重入才能播放的問題，包括詳情頁預熱接手後仍停在緩衝狀態的情況。
- 新增無感自動重載機制：當開播逾時或出現暫時性連線錯誤時，播放器會在原地靜默清理舊連線、重新獲取片源並重建串流，畫面與控制列保持平穩不動，不需手動退出重開。
- 若同一線路連續靜默重試數次仍未能開播，會自動切換至下一條可用線路繼續播放。
- 修復片頭從 00:00 開始的作品在剛進入播放時（含預熱接手與隱藏控制列時）偶發不顯示「跳過片頭」按鈕的問題，並確保緩衝不會提前消耗顯示秒數。

## English

- Fixed an issue where GG lines could occasionally hang on loading when entering playback (including after detail-page warmup handoff) until exiting and re-entering the player.
- Added silent in-place playback reload: on startup stalls or transient network errors, the player now clears stale connections, refreshes the stream URL, and rebuilds playback seamlessly without flickering or moving the UI.
- Automatically switches to the next available playback line after silent retry attempts on the current line are exhausted.
- Fixed an issue where the Skip Intro button could fail to appear on entry for episodes whose intro starts at 00:00 (including warmup handoffs and hidden controls), and paused its auto-hide timer while buffering.

## 廣東話

- 修復 GG 線路有時入去播放會一直卡住載入、要退出再重新入先播到嘅問題（包括由詳情頁預熱接手後停喺緩衝嘅情況）。
- 加入背景無感自動重載機制：開播卡住或者遇到暫時性連線錯誤嗰陣，播放器會直接喺原地靜默清走舊連線、重新攞片源同重建播放，畫面同控制列完全唔會閃動或郁動，唔使人手退出再入。
- 如果同一條線路靜默重試幾次之後都仲未載入到，就會自動切換去下一條可用線路繼續播。
- 修復片頭由 00:00 開始嘅動漫一入播放器嗰陣（包括預熱接手同隱藏控制列）唔會彈出「跳過片頭」掣嘅問題，並避免載入緩衝提前扣完顯示時間。

## 简体中文

- 修复 GG 线路偶发进入播放后一直卡在加载、需退出重进才能播放的问题，包括详情页预热接手后仍停在缓冲状态的情况。
- 新增无感自动重载机制：当开播超时或出现暂时性连接错误时，播放器会在原地静默清理旧连接、重新获取片源并重建串流，画面与控制栏保持平稳不动，无需手动退出重开。
- 若同一线路连续静默重试数次仍未能开播，会自动切换至下一条可用线路继续播放。
- 修复片头从 00:00 开始的作品在刚进入播放时（含预热接手与隐藏控制栏时）偶发不显示「跳过片头」按钮的问题，并确保缓冲不会提前消耗显示秒数。
