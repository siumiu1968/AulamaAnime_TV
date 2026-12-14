package com.jing.sakura.compose.screen

import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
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
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.withSave
import com.jing.sakura.R
import com.jing.sakura.SetupMusic
import com.jing.sakura.TvAudio
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.TvLanguagePreferences
import com.jing.sakura.home.SupportAudience
import kotlin.math.abs
import kotlinx.coroutines.CancellationException

// Keeps a single playing track across the welcome, support and device pairing screens.
@Composable
internal fun SetupSoundtrack(enabled: Boolean, active: Boolean, introduction: Boolean) {
    val context = LocalContext.current
    val music = remember(context) { SetupMusic(context) }
    var arrival by remember { mutableStateOf(introduction) }
    DisposableEffect(music) { onDispose { music.stop() } }
    LaunchedEffect(enabled, active) {
        if (!active) music.stop()
        else if (!enabled) music.fadeOut()
        else {
            if (arrival) {
                TvAudio.effect(R.raw.tv_arrival)
                arrival = false
            }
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
internal fun FirstLaunchSetup(audience: SupportAudience, onExit: () -> Unit, onDismiss: () -> Unit) {
    val languages = TvLanguagePreferences.get(LocalContext.current)
    var choosing by remember(audience) {
        mutableStateOf(audience == SupportAudience.NewInstall && !languages.hasSelection)
    }
    val finish = {
        TvAudio.effect()
        onDismiss()
    }
    BackHandler { if (choosing) onExit() else finish() }
    FirstLaunchPages(choosing, audience, finish) { choice ->
        if (choosing) {
            languages.setLanguage(choice)
            choosing = false
        }
    }
}

private const val DOCK_START = WordmarkTrace.DURATION + 120
private const val WELCOME_START = DOCK_START + 510
private const val CHOICES_START = WELCOME_START + 1160
private const val INTRO_MS = CHOICES_START + 430

@Composable
internal fun FirstLaunchPages(
    choosing: Boolean,
    audience: SupportAudience,
    onDismiss: () -> Unit,
    animate: Boolean = motion() > 0,
    onChoose: (TvLanguage) -> Unit
) {
    val start = CHOICES_START + WALK_MS
    val clock = sceneClock(choosing && animate && interactive(), start)
    val time = remember(choosing, animate) {
        { if (!choosing || !animate) INTRO_MS.toFloat() else clock().coerceAtMost(INTRO_MS.toFloat()) }
    }
    val walk = remember { { (clock() - CHOICES_START).coerceAtLeast(0f) } }
    var ready by remember { mutableStateOf(!animate) }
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
            SetupScene(choosing, time, audience, onDismiss) {
                FirstLanguageScreen(time, walk, choosing, animate, ready, { ready = true }) {
                    if (ready && choosing) onChoose(it)
                }
            }
        }
    }
}

@Composable
private fun FirstLanguageScreen(time: () -> Float, walk: () -> Float, choosing: Boolean, animate: Boolean,
                                ready: Boolean, onReady: () -> Unit, onChoose: (TvLanguage) -> Unit) {
    val brightness by animateFloatAsState(if (ready) 1f else .48f, tween(motion(230)), label = "ready")
    var greeting by remember { mutableStateOf(Rect.Zero) }
    var title by remember { mutableStateOf(Rect.Zero) }
    Box(Modifier.fillMaxSize()) {
        IntroArtwork(time)
        Row(Modifier.fillMaxSize().padding(start = 78.dp, end = 218.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val welcome = words("歡迎使用", "歡迎使用", "欢迎使用")
                Column(Modifier.clearAndSetSemantics { contentDescription = "$welcome Aulama Anime TV" }) {
                    TypedLine(welcome, 32, WELCOME_START, time,
                        modifier = Modifier.onGloballyPositioned { greeting = it.boundsInRoot() },
                        from = Color(0xffdefaff), to = Color(0xffa4eaff))
                    FitWelcomeType(1.12f) {
                        Row(Modifier.onGloballyPositioned { title = it.boundsInRoot() },
                            verticalAlignment = Alignment.CenterVertically) {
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
                TypedLine(words("請選擇語言", "請選擇語言", "请选择语言"), 23, WELCOME_START + 835, time,
                    from = Color(0xffc3c5eb), to = Color(0xffc3c5eb))
            }
            LanguageChoices(LocalTvLanguage.current, Modifier.width(210.dp).graphicsLayer {
                val shown = FastOutSlowInEasing.transform(progress(time(), CHOICES_START, 430))
                alpha = shown * brightness
                translationX = (1f - shown) * 24.dp.toPx()
            }, onChoose)
        }
        if (choosing) WelcomeTraveller(greeting, title, animate, walk, onReady) { progress(time(), CHOICES_START, 430) }
    }
}

private fun dock(time: Float) = FastOutSlowInEasing.transform(progress(time, DOCK_START, 680))

@Composable
internal fun WelcomeAurora(time: () -> Float = { INTRO_MS.toFloat() }, showStars: Boolean) {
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
        light.drawWelcome(drawContext.canvas.nativeCanvas, size.width, size.height, cycle.value, dock(time()))
    })
    if (showStars) StarSky { cycle.value }
}

@Composable
private fun IntroArtwork(time: () -> Float) {
    val context = LocalContext.current
    val trace = remember { WordmarkTrace(BitmapFactory.decodeResource(context.resources, R.drawable.aulama_anime_wordmark)) }
    Box(Modifier.fillMaxSize().drawBehind {
        val now = time()
        val travel = dock(now)
        val canvas = drawContext.canvas.nativeCanvas
        val width = (366f - 239f * travel).dp.toPx()
        val left = (size.width - width) / 2f
        val top = (size.height - width * 470 / 1080) / 2f
        canvas.withSave {
            translate(left + (74.dp.toPx() - left) * travel, top + (47.dp.toPx() - top) * travel)
            scale(width / 1080f, width / 1080f)
            trace.draw(this, now)
        }
    })
}

@Composable
private fun TypedLine(value: String, size: Int, start: Int, time: () -> Float, step: Int = 81,
                      modifier: Modifier = Modifier, from: Color, to: Color) {
    Row(modifier.clearAndSetSemantics { contentDescription = value }) {
        value.forEachIndexed { index, glyph ->
            Text(glyph.toString(), Modifier.graphicsLayer {
                val p = FastOutSlowInEasing.transform(progress(time(), start + index * step, 225))
                alpha = p
                translationY = (1 - p) * 10.dp.toPx()
                scaleX = .94f + .06f * p
                scaleY = scaleX
            }, color = lerp(from, to, index.toFloat() / value.lastIndex.coerceAtLeast(1)),
                fontSize = size.sp, lineHeight = (size * 1.28f).sp,
                fontWeight = FontWeight.Black)
        }
    }
}

@Composable
private fun LanguageChoices(initial: TvLanguage, modifier: Modifier, onChoose: (TvLanguage) -> Unit) {
    val focus = remember { FocusRequester() }
    var focused by remember { mutableIntStateOf(initial.ordinal) }
    val position = animateFloatAsState(focused.toFloat(), tween(motion(145)), label = "language focus")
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
                        .onFocusChanged { if (it.isFocused) focused = index }
                        .clickable(remember { MutableInteractionSource() }, null, role = Role.Button) { onChoose(language) }
                        .padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(name, color = tint, fontSize = 21.sp, fontWeight = FontWeight.Black)
                }
            }
        }
    }
    TakeFocus(focus)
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
