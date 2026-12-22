package com.jing.sakura.compose.screen

import android.graphics.BitmapFactory
import android.os.Build
import androidx.activity.compose.BackHandler
import kotlinx.coroutines.flow.first
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.withSave
import com.jing.sakura.R
import com.jing.sakura.SetupMusic
import com.jing.sakura.TvAudio
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.TvLanguagePreferences
import com.jing.sakura.compose.theme.animeDisplayFontFamily
import com.jing.sakura.home.SupportAudience
import com.jing.sakura.home.WelcomePage
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay

// Keeps a single playing track across the welcome, support and device pairing screens.
@Composable
internal fun SetupSoundtrack(enabled: Boolean, active: Boolean) {
    val context = LocalContext.current
    val music = remember(context) { SetupMusic(context) }
    DisposableEffect(music) { onDispose { music.stop() } }
    LaunchedEffect(enabled, active) {
        if (!active) music.stop()
        else if (!enabled) music.fadeOut()
        else {
            try {
                music.start()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                music.stop()
            }
        }
    }
}

@Composable
internal fun FirstLaunchSetup(
    audience: SupportAudience, nextIsHome: Boolean, initialPage: WelcomePage,
    onPageChange: (WelcomePage) -> Unit, onExit: () -> Unit, onDismiss: (WelcomePage) -> Unit
) {
    val languages = TvLanguagePreferences.get(LocalContext.current)
    val upgrade = audience == SupportAudience.Upgrade
    var page by rememberSaveable(audience) { mutableStateOf(initialPage) }
    var choosing by rememberSaveable(audience) {
        mutableStateOf(page == WelcomePage.Intro && (upgrade || !languages.hasSelection))
    }
    var introduced by rememberSaveable(audience) { mutableStateOf(!choosing) }
    fun navigate(target: WelcomePage) {
        page = target
        onPageChange(target)
    }
    BackHandler {
        if (choosing) onExit() else {
            TvAudio.effect()
            when (page) {
                WelcomePage.Links -> navigate(WelcomePage.Mac)
                WelcomePage.Mac -> navigate(WelcomePage.Intro)
                WelcomePage.Intro -> choosing = true
            }
        }
    }
    val duration = motion(315)
    AnimatedContent(page, transitionSpec = {
        val direction = if (targetState > initialState) 1 else -1
        (fadeIn(tween(duration)) + slideInHorizontally(tween(duration)) { it / 5 * direction })
            .togetherWith(fadeOut(tween(duration)) + slideOutHorizontally(tween(duration)) { -it / 8 * direction })
    }, label = "setup pages") { visible ->
        fun ifCurrent(action: () -> Unit) {
            if (page == visible) {
                TvAudio.effect()
                action()
            }
        }
        when (visible) {
            WelcomePage.Mac -> MacWelcome(
                onDownload = { ifCurrent { navigate(WelcomePage.Links) } },
                onSkip = { ifCurrent { onDismiss(visible) } }
            )
            WelcomePage.Links -> FitWelcomeType(1.12f) {
                AppLinksScreen(back = { ifCurrent { onDismiss(visible) } },
                    nextLabel = if (nextIsHome) words("進入首頁", "入首頁", "进入首页") else words("繼續"))
            }
            WelcomePage.Intro -> {
                // Keep this branch mounted through selection and the pull into the next page.
                val useMovie = remember { choosing && !introduced && duration > 0 && !TvOptions.constrained }
                var fallback by remember { mutableStateOf(false) }
                val pages: @Composable (Int) -> Unit = { initialMillis ->
                    FirstLaunchPages(choosing, audience, onDismiss = {
                        if (!choosing && page == visible) {
                            TvAudio.effect(R.raw.tv_star)
                            navigate(WelcomePage.Mac)
                        }
                    }, skipIntro = introduced && choosing, initialMillis = initialMillis) { choice ->
                        if (choosing && page == visible) {
                            TvAudio.effect(R.raw.tv_language)
                            if (!upgrade) languages.setLanguage(choice)
                            introduced = true
                            choosing = false
                        }
                    }
                }
                if (useMovie && !fallback) {
                    OpeningMovie(interactive(), onFailure = { fallback = true }) { pages(WordmarkTrace.DURATION) }
                } else pages(0)
            }
        }
    }
}

internal const val DOCK_START = WordmarkTrace.DURATION + 120
private const val WELCOME_START = DOCK_START + 510
private const val CHOICES_START = WELCOME_START + 1160
private const val INTRO_MS = CHOICES_START + 430

@Composable
internal fun FirstLaunchPages(
    choosing: Boolean,
    audience: SupportAudience,
    onDismiss: () -> Unit,
    animate: Boolean = motion() > 0,
    skipIntro: Boolean = false,
    initialMillis: Int = 0,
    onChoose: (TvLanguage) -> Unit
) {
    val intro = animate && !skipIntro
    val clock = sceneClock(choosing && intro && interactive(), CHOICES_START + SetupFilm.Peek.durationMs,
        smoothUntilMs = DOCK_START + DOCK_DURATION, initialMillis = initialMillis)
    val time = remember(choosing, intro) {
        { if (!choosing || !intro) INTRO_MS.toFloat() else clock().coerceAtMost(INTRO_MS.toFloat()) }
    }
    val peek = remember(intro) {
        { if (intro) (clock() - CHOICES_START).coerceAtLeast(0f) else SetupFilm.Peek.durationMs.toFloat() }
    }
    // Only guard the invisible controls during the wordmark. The character never owns focus.
    val ready by remember(time) { derivedStateOf { time() >= CHOICES_START } }
    var pull by remember { mutableStateOf(false) }
    var blockedKey by remember { mutableStateOf<Key?>(null) }
    Box(Modifier.fillMaxSize().background(Ink).onPreviewKeyEvent { event ->
        val navigation = when (event.key) {
            Key.DirectionCenter, Key.Enter, Key.NumPadEnter, Key.DirectionUp, Key.DirectionDown,
            Key.DirectionLeft, Key.DirectionRight, Key.Tab, Key.Spacebar -> true
            else -> false
        }
        if (navigation && choosing && !ready) {
            blockedKey = if (event.type == KeyEventType.KeyDown) event.key else null
            true
        } else if (event.key == blockedKey) {
            if (event.type == KeyEventType.KeyUp || event.nativeKeyEvent.repeatCount == 0) blockedKey = null
            event.type == KeyEventType.KeyUp || event.nativeKeyEvent.repeatCount > 0
        } else false
    }) {
        FitWelcomeType(1.3f) {
            SetupScene(choosing, time, audience, onDismiss, animatePull = animate && pull) {
                FirstLanguageScreen(time, peek, choosing, animate, ready, audience == SupportAudience.Upgrade) {
                    if (ready && choosing) {
                        // Pull starts in the leaning pose. Continue directly if confirmed mid-peek.
                        pull = peek() >= SetupFilm.Peek.durationMs
                        onChoose(it)
                    }
                }
            }
        }
    }
}

@Composable
private fun FirstLanguageScreen(time: () -> Float, peek: () -> Float, choosing: Boolean, animate: Boolean,
                                ready: Boolean, upgrade: Boolean, onChoose: (TvLanguage) -> Unit) {
    val selected = LocalTvLanguage.current
    var preview by remember(selected, choosing) { mutableStateOf(selected) }
    val previewFont = remember(preview) { animeDisplayFontFamily(preview) }
    Box(Modifier.fillMaxSize()) {
        IntroArtwork(time)
        Row(Modifier.fillMaxSize().padding(start = 78.dp, end = 218.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val welcome = if (upgrade) words("歡迎回來", "歡迎返嚟", "欢迎回来") else when (preview) {
                    TvLanguage.Cantonese -> "歡迎嚟到"
                    TvLanguage.Traditional -> "歡迎使用"
                    TvLanguage.Simplified -> "欢迎使用"
                }
                Column(Modifier.clearAndSetSemantics { contentDescription = "$welcome Aulama Anime TV" }) {
                    TypedLine(welcome, 32, WELCOME_START, time,
                        fontFamily = previewFont,
                        from = Color(0xffdefaff), to = Color(0xffa4eaff))
                    FitWelcomeType(1.12f) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TypedLine("Aulama Anime", 44, WELCOME_START + 310, time, step = 34,
                                from = Color(0xff63eaff), to = Color(0xffe6abff))
                            Spacer(Modifier.width(10.dp))
                            Text("TV", Modifier.graphicsLayer {
                                val p = FastOutSlowInEasing.transform(progress(time(), WELCOME_START + 730, 260))
                                alpha = p
                                scaleX = .72f + .28f * p
                                scaleY = scaleX
                            }.background(Brush.horizontalGradient(listOf(Color(0xffe3abff), Color(0xffffa8ce))),
                                RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 1.dp),
                                fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Black, color = Ink)
                        }
                    }
                }
                Spacer(Modifier.height(18.dp))
                val prompt = if (upgrade) words("4.0 更新亮點", "4.0 有咩新嘢？", "4.0 更新亮点") else when (preview) {
                    TvLanguage.Cantonese -> "請揀語言"
                    TvLanguage.Traditional -> "請選擇語言"
                    TvLanguage.Simplified -> "请选择语言"
                }
                TypedLine(prompt, 23, WELCOME_START + 835, time, fontFamily = previewFont,
                    from = Color(0xffc3c5eb), to = Color(0xffc3c5eb))
            }
            val panel = Modifier.width(210.dp).graphicsLayer {
                val shown = FastOutSlowInEasing.transform(progress(time(), CHOICES_START, 430))
                // The focused pill grows past the panel while the highlights fade in.
                if (upgrade) compositingStrategy = CompositingStrategy.ModulateAlpha
                alpha = shown
                translationX = (1f - shown) * 24.dp.toPx()
            }
            if (upgrade) UpgradeHighlights(panel, choosing, time) { onChoose(selected) }
            else LanguageChoices(selected, preview, choosing, panel, onPreview = { preview = it }, onChoose = onChoose)
        }
        if (choosing && ready) {
            if (animate) SetupVoice("wave", 550, peek)
            SceneFilm(SetupFilm.Peek, R.raw.tv_peek_rest, peek,
                moving = animate, idle = SetupFilm.PeekIdle, centre = { 825f })
        }
    }
}

@Composable
private fun UpgradeHighlights(modifier: Modifier, choosing: Boolean, time: () -> Float, next: () -> Unit) {
    val focus = remember { FocusRequester() }
    val items = listOf(
        Triple(Icons.Rounded.Speed, Color(0xffffd080), words("長按 OK 鎖定 2×", "撳實 OK 鎖定 2×", "长按 OK 锁定 2×")),
        Triple(Icons.Rounded.ChatBubbleOutline, Color(0xffff9bc8), words("新增彈幕功能", "加入彈幕功能", "新增弹幕功能")),
        Triple(Icons.Rounded.SwapHoriz, Color(0xff6cecff), words("自動切換線路", "播唔到自動轉線", "自动切换线路")),
        Triple(Icons.Rounded.CastConnected, Color(0xffc8adff), words("投放連線提示", cn = "投屏连接提示"))
    )
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        items.forEachIndexed { index, (image, tint, text) ->
            Row(Modifier.graphicsLayer {
                val p = FastOutSlowInEasing.transform(progress(time(), CHOICES_START + 40 * index, 300))
                alpha = p
                translationY = (1f - p) * 9.dp.toPx()
            }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(image, null, Modifier.size(23.dp), tint = tint)
                Heading(text, 19)
            }
        }
        Spacer(Modifier.height(2.dp))
        Action(words("下一步"), Modifier.width(166.dp).focusRequester(focus).focusProperties { canFocus = choosing },
            Icons.AutoMirrored.Rounded.ArrowForward, onClick = next)
    }
    if (choosing) TakeFocus(focus)
}

private const val DOCK_DURATION = 680
// The final video frame and the first frame on the home screen share this pose.
internal const val DOCK_END = DOCK_START + DOCK_DURATION
internal const val HOME_REVEAL_DURATION = 360
internal const val OPENING_END = DOCK_END + HOME_REVEAL_DURATION

internal fun openingLightAlpha(time: Float) =
    1f - FastOutSlowInEasing.transform(progress(time, DOCK_END, HOME_REVEAL_DURATION))

private fun dock(time: Float) = FastOutSlowInEasing.transform(progress(time, DOCK_START, DOCK_DURATION))

@Composable
internal fun WelcomeAurora(time: () -> Float = { INTRO_MS.toFloat() }, showStars: Boolean, twinCodes: Boolean = false) {
    val light = remember { AuroraLight() }
    val moving = interactive() && motion() > 0
    val cycle = remember { Animatable(0f) }
    LaunchedEffect(moving) {
        if (moving) {
            cycle.snapTo(cycle.value % 1f)
            cycle.animateTo(cycle.value + 1f, infiniteRepeatable(tween(7400, easing = LinearEasing)))
        }
    }
    // Keep the moving light mesh independent of the completed logo trace.
    Box(Modifier.fillMaxSize().graphicsLayer().drawBehind {
        val now = time()
        val travel = dock(now)
        val canvas = drawContext.canvas.nativeCanvas
        // Match the movie's final light field, then narrow it to leave room for the choices.
        if (travel < 1f) light.draw(canvas, size.width, size.height, now / AURORA_PERIOD_MS, 1f - travel)
        if (travel > 0f) light.drawWelcome(canvas, size.width, size.height, cycle.value, travel)
    })
    if (showStars) StarSky(twinCodes) { cycle.value }
}

@Composable
private fun IntroArtwork(time: () -> Float, home: Boolean = false, still: WordmarkTrace? = null) {
    val context = LocalContext.current
    val trace = still ?: remember {
        WordmarkTrace(BitmapFactory.decodeResource(context.resources, R.drawable.aulama_anime_wordmark))
    }
    Box(Modifier.fillMaxSize().drawBehind {
        trace.drawOpening(drawContext.canvas.nativeCanvas, time(), density, size.width, size.height, home)
    })
}

internal fun WordmarkTrace.drawOpening(
    canvas: android.graphics.Canvas, now: Float, density: Float, viewportWidth: Float,
    viewportHeight: Float, home: Boolean
) {
    val travel = dock(now)
    val targetWidth = if (home) HomeLogoWidth.toFloat() else 127f
    val width = (392f + (targetWidth - 392f) * travel) * density
    val destinationX = (if (home) Margin.value else 74f) * density
    val destinationY = (if (home) 34f - targetWidth * 235f / 1080f else 47f) * density
    val left = (viewportWidth - width) / 2f
    val top = (viewportHeight - width * 470 / 1080) / 2f
    canvas.withSave {
        translate(left + (destinationX - left) * travel, top + (destinationY - top) * travel)
        scale(width / 1080f, width / 1080f)
        draw(this, now)
    }
}

@Composable
private fun TypedLine(value: String, size: Int, start: Int, time: () -> Float, step: Int = 81,
                      fontFamily: FontFamily? = null, from: Color, to: Color) {
    Row(Modifier.clearAndSetSemantics { contentDescription = value }) {
        value.forEachIndexed { index, glyph ->
            Text(glyph.toString(), Modifier.graphicsLayer {
                val p = FastOutSlowInEasing.transform(progress(time(), start + index * step, 225))
                alpha = p
                translationY = (1 - p) * 10.dp.toPx()
                scaleX = .94f + .06f * p
                scaleY = scaleX
            }, color = lerp(from, to, index.toFloat() / value.lastIndex.coerceAtLeast(1)),
                fontFamily = fontFamily, fontSize = size.sp, lineHeight = (size * 1.28f).sp,
                fontWeight = FontWeight.Black)
        }
    }
}

@Composable
private fun LanguageChoices(
    initial: TvLanguage, focused: TvLanguage, choosing: Boolean, modifier: Modifier,
    onPreview: (TvLanguage) -> Unit, onChoose: (TvLanguage) -> Unit
) {
    val focus = remember { FocusRequester() }
    val position = animateFloatAsState(focused.ordinal.toFloat(), tween(motion(145)), label = "language focus")
    val rowHeight = 54.dp
    val gap = 8.dp
    Box(modifier) {
        Box(Modifier.fillMaxWidth().height(rowHeight)
            .graphicsLayer { translationY = position.value * (rowHeight + gap).toPx() }
            .background(Color.White, CircleShape), contentAlignment = Alignment.CenterEnd) {
            key(focused) { LanguageArrow() }
        }
        Column(verticalArrangement = Arrangement.spacedBy(gap)) {
            TvLanguage.entries.forEachIndexed { index, language ->
                // Keep names in their native scripts, irrespective of the system locale.
                val name = when (language) {
                    TvLanguage.Cantonese -> "廣東話"
                    TvLanguage.Traditional -> "繁體中文"
                    TvLanguage.Simplified -> "简体中文"
                }
                val tint = lerp(Ink, Color.White, abs(position.value - index).coerceIn(0f, 1f))
                Row(
                    Modifier.fillMaxWidth().height(rowHeight)
                        .then(if (language == initial) Modifier.focusRequester(focus) else Modifier)
                        .focusProperties { canFocus = choosing }
                        .onFocusChanged { if (it.isFocused) onPreview(language) }
                        .clickable(remember { MutableInteractionSource() }, null, role = Role.Button) { onChoose(language) }
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(name, color = tint, fontSize = 21.sp, fontWeight = FontWeight.Black,
                        fontFamily = remember(language) { animeDisplayFontFamily(language) })
                }
            }
        }
    }
    if (choosing) TakeFocus(focus)
}

@Composable
private fun LanguageArrow() {
    val duration = motion(245)
    val stroke = remember { Animatable(if (duration == 0) 1f else 0f) }
    LaunchedEffect(duration) { stroke.animateTo(1f, tween(duration, easing = LinearEasing)) }
    Canvas(Modifier.padding(end = 24.dp).size(22.dp)) {
        val phase = stroke.value
        val stem = (phase / .62f).coerceAtMost(1f)
        val wing = ((phase - .55f) / .45f).coerceIn(0f, 1f)
        val start = Offset(size.width * .15f, center.y)
        val tip = Offset(size.width * .85f, center.y)
        val width = 2.3.dp.toPx()
        drawLine(Ink, start, start + (tip - start) * stem, width, StrokeCap.Round)
        if (wing > 0f) {
            val d = size.width * .28f * wing
            drawLine(Ink, tip, tip + Offset(-d, d), width, StrokeCap.Round)
            drawLine(Ink, tip, tip + Offset(-d, -d), width, StrokeCap.Round)
        }
    }
}
// The TV uses a 960 × 540 design viewport. Allow larger type up to the width
// of each fixed line, without shrinking the controls or the QR code.
@Composable
internal fun FitWelcomeType(limit: Float, content: @Composable () -> Unit) {
    val density = LocalDensity.current
    val fitted = remember(density, limit) {
        if (density.fontScale <= limit) density else Density(density.density, limit)
    }
    CompositionLocalProvider(LocalDensity provides fitted, content = content)
}

/** The home movie hands off at the docked logo. Leave the real home tree drawing
 * underneath it, but never let a stalled cover or catalogue keep input locked. */
@Composable
internal fun homeRevealReady(active: Boolean, drawing: Boolean, ready: Boolean, coldStart: Boolean): Boolean {
    if (!drawing) return false
    val hold = coldStart && motion() > 0
    var settled by remember(hold) { mutableStateOf(!hold) }
    var expired by remember(hold) { mutableStateOf(false) }
    LaunchedEffect(active, hold) {
        if (!active) return@LaunchedEffect
        if (hold) {
            withFrameNanos { }
            delay(2_000L)
            settled = true
        }
        delay(2_000L)
        expired = true
    }
    return active && settled && (ready || expired)
}

@Composable
internal fun ReturnOpening(active: Boolean, ready: Boolean, onPrepare: (draw: Boolean) -> Unit, done: () -> Unit) {
    val animate = motion() > 0
    var fallback by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) {}) {
        if (animate && !fallback && Build.VERSION.SDK_INT >= 26 && !TvOptions.constrained) {
            SurfaceOpening(active, ready, onPrepare, done, onFailure = { fallback = true })
        } else {
            ComposedOpening(active, ready, { onPrepare(true) }, animate, done = done)
        }
    }
}

@Composable
internal fun ComposedOpening(
    active: Boolean, ready: Boolean, onPrepare: () -> Unit, animate: Boolean, initialMillis: Int = 0,
    auroraMillis: Int = initialMillis, still: WordmarkTrace? = null, done: () -> Unit
) {
    val end = if (animate) OPENING_END else 600
    // A slow home request holds the last pose without replaying the move.
    val time = sceneClock(active, if (ready || !animate) end else maxOf(initialMillis, DOCK_START),
        smoothUntilMs = if (animate) DOCK_START + DOCK_DURATION else 0, initialMillis = initialMillis)
    val prepare by rememberUpdatedState(onPrepare)
    LaunchedEffect(animate) {
        if (animate) {
            snapshotFlow { time() >= WordmarkTrace.DURATION }.first { it }
            withFrameNanos { } // Submit the finished logo before mounting the first home row.
        }
        prepare()
    }
    val finish by rememberUpdatedState(done)
    LaunchedEffect(end, ready) {
        if (!ready) return@LaunchedEffect
        snapshotFlow { time() >= end }.first { it }
        finish()
    }
    Box(Modifier.fillMaxSize().graphicsLayer {
        alpha = if (animate) openingLightAlpha(time()) else 1f
    }.background(Ink)) {
        Aurora(auroraMillis)
    }
    if (animate) IntroArtwork(time, home = true, still = still)
    else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { Logo(LoadingLogoWidth) }
}
