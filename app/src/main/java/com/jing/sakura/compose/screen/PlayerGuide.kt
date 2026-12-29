package com.jing.sakura.compose.screen

import androidx.activity.compose.BackHandler
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.StartOffset
import androidx.compose.animation.core.StartOffsetType
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.jing.sakura.TvAudio
import com.jing.sakura.TvOptions
import com.jing.sakura.home.GuidePage
import com.jing.sakura.player.DANMAKU_SCROLL_MS
import com.jing.sakura.player.PlaybackCenterKeyController
import com.jing.sakura.player.SpeedBoostOverlay
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@Composable
internal fun PlayerGuide(
    active: Boolean, replay: Boolean = false, initialPage: GuidePage = GuidePage.Playback,
    onPageChange: (GuidePage) -> Unit = {}, onFinish: () -> Unit
) {
    var page by rememberSaveable { mutableStateOf(initialPage) }
    fun navigate(target: GuidePage?) {
        if (!active) return
        TvAudio.effect()
        if (target == null) onFinish() else {
            page = target
            onPageChange(target)
        }
    }
    fun back() = navigate(when (page) {
        GuidePage.Links -> GuidePage.Mac
        GuidePage.Mac -> GuidePage.Playback
        GuidePage.Playback -> null
    })
    BackHandler(enabled = active, onBack = ::back)
    val handleBack = Modifier.onPreviewKeyEvent {
        // Consume both halves of Back so the enclosing settings dialog stays open.
        if (it.key != Key.Back && it.key != Key.Escape) return@onPreviewKeyEvent false
        if (it.type == KeyEventType.KeyUp) back()
        true
    }
    val duration = motion(230)
    AnimatedContent(page, modifier = handleBack.fillMaxSize().background(Ink), transitionSpec = {
        (fadeIn(tween(duration)) + slideInHorizontally(tween(duration)) {
            if (targetState > initialState) it / 20 else -it / 20
        }) togetherWith fadeOut(tween(duration / 2))
    }, label = "player guide") { visible ->
        // Both pages have a primary action in the same spot. A double tap must not skip the Mac guide.
        fun go(target: GuidePage?) {
            if (visible == page && transition.currentState == EnterExitState.Visible) navigate(target)
        }
        when (visible) {
            GuidePage.Playback -> GuideScreen(
                mac = false, active = active && visible == page, launch = !replay,
                primaryLabel = words("下一步", en = "Next"),
                secondaryLabel = if (replay) words("跳過教學", cn = "跳过教程", en = "Skip guide") else null,
                advance = { go(GuidePage.Mac) }, secondary = { go(null) }
            )
            GuidePage.Mac -> GuideScreen(
                mac = true, active = active && visible == page, launch = !replay,
                primaryLabel = words("掃碼下載", cn = "扫码下载", en = "Scan to download"),
                secondaryLabel = if (replay) words("上一步", en = "Back") else words("跳過", cn = "跳过", en = "Skip"),
                advance = { go(GuidePage.Links) }, secondary = { go(if (replay) GuidePage.Playback else null) }
            )
            GuidePage.Links -> FitWelcomeType(1.12f) {
                AppLinksScreen(back = { go(null) },
                    nextLabel = if (replay) null else words("進入首頁", "入首頁", "进入首页", en = "Go home"))
            }
        }
    }
}

@Composable
private fun GuideScreen(
    mac: Boolean, active: Boolean, launch: Boolean, primaryLabel: String, secondaryLabel: String?,
    advance: () -> Unit, secondary: () -> Unit
) {
    val primary = remember { FocusRequester() }
    Box(Modifier.fillMaxSize().background(Ink)) {
        WelcomeAurora(showStars = false)
        FitWelcomeType(1.16f) {
            Column(Modifier.fillMaxSize().padding(horizontal = 58.dp, vertical = 38.dp)) {
                Logo(104)
                Row(Modifier.weight(1f).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(34.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(if (mac) 15.dp else 11.dp)) {
                        if (mac) PairingSteps(launch) else PlaybackSteps()
                    }
                    GuidePreview(mac, active && !mac)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Action(primaryLabel, Modifier.widthIn(min = 138.dp).focusRequester(primary), onClick = advance)
                    if (secondaryLabel != null) Action(secondaryLabel, Modifier.widthIn(min = 124.dp), onClick = secondary)
                }
            }
        }
    }
    if (active) TakeFocus(primary)
}

@Composable
private fun PlaybackSteps() {
    PageTitle(words("播放器操作", en = "Player controls"), 32)
    GuideStep(words("播放與暫停", "播放同暫停", "播放与暂停", en = "Play and pause"),
        words("控制列收起時，短按 OK 暫停或繼續播放。\n按上、下鍵可顯示控制列。",
            "收起控制列後，撳一下 OK 暫停或繼續播放。\n撳上、下掣可以叫返控制列。",
            "控制栏收起时，短按 OK 暂停或继续播放。\n按上、下键可显示控制栏。", en = "With controls hidden, OK pauses or resumes.\nPress Up or Down to show the controls."),
        "OK", words("上、下鍵", "上、下掣", "上、下键", en = "Up or Down"))
    GuideStep(words("長按 OK 加速", "撳實 OK 加速", "长按 OK 加速", en = "Hold OK for 2×"),
        words("按住半秒開始 2× 播放，鬆手恢復原速。\n按滿 3 秒出現鎖頭，鬆手後仍以 2× 播放。\n按返回鍵解除鎖定。",
            "撳住半秒就會用 2× 播放，放手回復原速。\n撳滿 3 秒見到鎖頭，放手都會繼續用 2× 播放。\n撳返回掣解除鎖定。",
            "按住半秒开始 2× 播放，松手恢复原速。\n按满 3 秒出现锁图标，松手后仍以 2× 播放。\n按返回键解除锁定。", en = "Hold for half a second to play at 2×.\nRelease to return to your previous speed.\nHold for 3 seconds to lock. Press Back to unlock."),
        "2×", words("3 秒", en = "3 seconds"), words("返回鍵", "返回掣", "返回键", en = "Back"))
    GuideStep(words("快退與快進", "快退同快進", "快退与快进", en = "Rewind and fast-forward"),
        words("在進度條上按左右鍵，按得越久移動越快。\n選好位置後按 OK 確認。",
            "喺進度條撳左右掣，撳得越耐就移得越快。\n揀好位置再撳 OK 確認。",
            "在进度条上按左右键，按得越久移动越快。\n选好位置后按 OK 确认。", en = "On the progress bar, press Left or Right.\nHold to move faster. Press OK to confirm."),
        words("左右鍵", "左右掣", "左右键", en = "Left or Right"), "OK")
}

@Composable
private fun PairingSteps(launch: Boolean) {
    PageTitle(if (launch) words("macOS 版正式上線", cn = "macOS 版正式上线", en = "Now on macOS")
        else words("連接 Mac 增強畫質", cn = "连接 Mac 增强画质", en = "4K with your Mac"), 32)
    GuideStep(words("準備兩部裝置", "準備兩部機", "准备两台设备", en = "Set up both devices"),
        words("安裝並開啟 Aulama Anime macOS 版。\n兩端須連上同一網路，登入相同的 Aulama ID。",
            "安裝同開啟 Aulama Anime macOS 版。\n兩部機要用同一個網絡同 Aulama ID。",
            "安装并打开 Aulama Anime macOS 版。\n两端连接同一网络，登录同一 Aulama ID。", en = "Install and open Aulama Anime on your Mac.\nUse the same network and Aulama ID."),
        words("同一網路", "同一個網絡", "同一网络", en = "same network"), "Aulama ID")
    GuideStep(words("從電視發起連線", "喺電視開始連線", "从电视发起连接", en = "Connect from the TV"),
        words("在 Mac 帳戶選單開啟「電視 4K 協作」。\n在電視播放器的「4K」選「連接 MacBook」。",
            "喺 Mac 帳戶選單開啟「電視 4K 協作」。\n喺電視播放器嘅「4K」揀「連接 MacBook」。",
            "在 Mac 账号菜单开启「电视 4K 协作」。\n在电视播放器的「4K」选「连接 MacBook」。", en = "Open TV 4K in the Mac account menu.\nIn the TV player, select Quality → Connect Mac."),
        words("電視 4K 協作", cn = "电视 4K 协作", en = "TV 4K"), words("連接 MacBook", cn = "连接 MacBook", en = "Connect Mac"))
    GuideStep(words("完成配對", cn = "完成配对", en = "Finish pairing"),
        words("在 Mac 輸入電視顯示的 6 位數字。\n配對後，可到電視「設定」的「帳戶」查看連線。",
            "喺 Mac 輸入電視顯示嘅 6 位數字。\n配對後，去電視「設定」入面嘅「帳戶」睇連線。",
            "在 Mac 上输入电视显示的 6 位数字。\n配对后，可到电视「设置」的「账号」查看连接。", en = "On your Mac, enter the 6 digits shown on TV.\nCheck Settings → Account on your TV."),
        words("6 位數字", cn = "6 位数字", en = "6 digits"))
}

@Composable
private fun GuideStep(title: String, body: String, vararg keyPoints: String) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Heading(title, 19)
        Text(buildAnnotatedString {
            append(body)
            for (point in keyPoints) {
                val start = body.indexOf(point)
                if (start >= 0) addStyle(GuideEmphasis, start, start + point.length)
            }
        }, color = Color(0xffd1d4e5), fontSize = 15.sp, lineHeight = 22.sp)
    }
}

private val GuidePreviewWidth = 368.dp

@Composable
private fun GuidePreview(pairing: Boolean, playing: Boolean) {
    Column(Modifier.width(GuidePreviewWidth), horizontalAlignment = if (pairing) Alignment.CenterHorizontally else Alignment.Start,
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16f / 9)
            .guideLandscape(sunHeight = if (pairing) .46f else .54f).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
            if (pairing) MacPreview() else {
                BoostDemo(playing)
                CommentDemo(playing)
            }
        }
        if (pairing) {
            Text(words("讓 Mac 為相容的電視即時升頻至 4K，\n也可以單獨開啟 HDR 增強。",
                "用 Mac 幫支援嘅電視即時升頻至 4K，\n亦可以單獨開啟 HDR 增強。",
                "让 Mac 为兼容的电视实时提升画质至 4K，\n也可以单独开启 HDR 增强。", en = "Use your Mac for 4K on supported TVs.\nHDR also works on its own."),
                color = Fog, textAlign = TextAlign.Center, fontSize = 15.sp, lineHeight = 23.sp)
        } else if (LocalTvLanguage.current == TvLanguage.English) {
            GuideStep("Subtitles and comments",
                "If the timing is off, switch to\nEnglish Sub (Backup) in Details.\nTurn on Show comments in Chat.",
                "English Sub (Backup)", "Chat", "Show comments")
        } else {
            GuideStep(words("開啟彈幕", "開彈幕", "开启弹幕", en = "On-screen comments"),
                words("在控制列選「彈幕」，開啟「顯示彈幕」，\n就能看到其他觀眾的留言。\n可調整字體大小、不透明度和行數。",
                    "喺控制列揀「彈幕」，開啟「顯示彈幕」，\n就睇到其他人嘅留言。\n你可以調校字體大小、不透明度同行數。",
                    "在控制栏选择「弹幕」，开启「显示弹幕」，\n就能看到其他观众的留言。\n可调整字号、不透明度和行数。", en = "Turn on Show comments in Comments.\nAdjust text size, opacity and rows."),
                words("顯示彈幕", cn = "显示弹幕", en = "Show comments"))
        }
    }
}

// An illustrative comment only. Never fetch episode data or override the viewer's preferences.
@Composable
private fun CommentDemo(playing: Boolean) {
    val animate = motion() > 0 && !TvOptions.constrained
    val phase = if (playing && animate) rememberInfiniteTransition(label = "guide comment").animateFloat(
        0f, 1f, infiniteRepeatable(tween(DANMAKU_SCROLL_MS, easing = LinearEasing),
            initialStartOffset = StartOffset(DANMAKU_SCROLL_MS / 4, StartOffsetType.FastForward)), label = "scroll"
    ) else null
    Box(Modifier.fillMaxWidth().offset(y = (-38).dp).clipToBounds(), contentAlignment = Alignment.Center) {
        Text(words("這片夕陽好美！", "個日落好靚呀！", "这片晚霞真美！", en = "What a sunset!"),
            modifier = Modifier.graphicsLayer {
                translationX = (.5f - (phase?.value ?: .5f)) * (GuidePreviewWidth.toPx() + size.width)
            }, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.Black,
            style = TextStyle(shadow = Shadow(Color.Black, Offset(0f, 2f), 5f)))
    }
}

// Use the player's own rendering and thresholds, without starting a decoder or taking key events.
@Composable
private fun BoostDemo(playing: Boolean) {
    val context = LocalContext.current
    val overlay = remember(context) { SpeedBoostOverlay(context) }
    val animate = motion() > 0 && !TvOptions.constrained
    AndroidView(factory = { overlay }, modifier = Modifier.fillMaxSize())
    LaunchedEffect(playing, animate, overlay) {
        overlay.showBoost(null)
        overlay.updateCharge(.72f, 45, 100)
        if (!playing || !animate) return@LaunchedEffect
        val hold = PlaybackCenterKeyController()
        while (isActive) {
            overlay.showBoost(null)
            hold.onKeyDown(0L, 0)
            val start = withInfiniteAnimationFrameMillis { it }
            var elapsed = 0L
            while (elapsed < PlaybackCenterKeyController.LOCK_THRESHOLD_MS) {
                elapsed = withInfiniteAnimationFrameMillis { it } - start
                // Simulate repeats, or the player's lost-key guard cancels the hold mid-demo.
                hold.onKeyDown(elapsed, repeatCount = 1)
                overlay.updateCharge(hold.charge(elapsed), 9_000L + 2 * elapsed, 25_000L)
            }
            overlay.lockBoost()
            hold.cancel()
            delay(1800)
        }
    }
}

// A static backdrop keeps the demonstration independent of network, history and playback.
private fun Modifier.guideLandscape(sunHeight: Float) = drawWithCache {
    val w = size.width
    val h = size.height
    val sky = Brush.verticalGradient(0f to Color(0xff292868), .38f to Color(0xff9966bd),
        .62f to Color(0xffff91a0), .72f to Color(0xffffc49a), 1f to Color(0xff653a80))
    fun ridge(vararg heights: Float) = Path().apply {
        moveTo(0f, h)
        heights.forEachIndexed { i, y -> lineTo(w * i / heights.lastIndex, h * y) }
        lineTo(w, h)
        close()
    }
    val far = ridge(.43f, .49f, .56f, .47f, .53f, .61f, .54f, .60f, .69f, .64f, .59f, .48f, .55f, .45f)
    val near = ridge(.35f, .46f, .49f, .57f, .59f, .68f, .73f, .79f, .75f, .69f, .68f, .61f, .58f, .52f)
    val front = ridge(.54f, .65f, .72f, .74f, .82f, .89f, .92f, .88f, .83f, .8f, .68f, .6f)
    val sun = Offset(w * .68f, h * sunHeight)
    val glow = Brush.radialGradient(listOf(Color(0xffffdb99), Color.Transparent), sun, h * .46f)
    // Rasterize the opaque scene once. A separate AA clip on each ridge leaks the pale sky.
    val scene = ImageBitmap(w.toInt().coerceAtLeast(1), h.toInt().coerceAtLeast(1))
    CanvasDrawScope().draw(this, layoutDirection, Canvas(scene), size) {
        drawRect(sky)
        drawRect(glow)
        drawCircle(Color(0xfffff4ca), h * .125f, sun)
        drawPath(far, Color(0xff815184))
        drawPath(near, Color(0xff43356b))
        drawPath(front, Color(0xff1b1d40))
    }
    val landscape = ShaderBrush(ImageShader(scene))
    onDrawBehind { drawRoundRect(landscape, cornerRadius = CornerRadius(18.dp.toPx())) }
}
