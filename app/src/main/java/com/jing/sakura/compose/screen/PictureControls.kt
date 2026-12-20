@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)
package com.jing.sakura.compose.screen

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jing.sakura.player.Tv4kMode
import com.jing.sakura.player.mac.Mac4kLevel
import com.jing.sakura.player.mac.MacHdrLevel
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val Thumb = Color(0xfff6f8fb)
private val LabelFocus = Color(0xffa1dfff)
private val HdrLabelFocus = Color(0xffffd28a)
private val MacConnectedDot = Color(0xff5ce0b5)
private val Glide = CubicBezierEasing(.22f, 1f, .36f, 1f)
private val Badge = Brush.linearGradient(listOf(Color(0xff7fe1ff), Color(0xff8fa6ff), Color(0xffb48cff)))
private val HdrBadgeBrush = Brush.linearGradient(listOf(Color(0xffffe29a), Color(0xffffaa5c), Color(0xffff7282)))
private val Hues = intArrayOf(0, 30, 60, 120, 180, 240, 280)

// The Streamer scales in Fast, Balanced and Quality only. Its old saver entry
// used the same decoder output as Off. Keep the 1440p option on other TVs.
private val UpscaleLevels = Tv4kMode.entries.filterNot { it == Tv4kMode.RESOURCE_SAVER }

private const val LOCAL_SETTLE_MS = 1_000L

private class PictureInput {
    var held by mutableIntStateOf(0)
    var dragging by mutableStateOf(false)
}

@Composable
internal fun PictureControls(
    mode: Tv4kMode,
    close: () -> Unit,
    showControls: () -> Unit,
    includeSaver: Boolean,
    mac: com.jing.sakura.player.mac.MacControl? = null,
    onChange: (Tv4kMode) -> Unit
) {
    val dualSlider = mac != null && mac.active && mac.code == null && mac.onConfigChange != null
    // Only the thumb and label follow intermediate steps. Reconfiguring the decoder
    // or its output surface while crossing a level would interrupt the video.
    val input = remember { PictureInput() }
    var draft by remember(mac?.active, mac?.code) { mutableStateOf<Tv4kMode?>(null) }
    val applyLevel by rememberUpdatedState(onChange)
    fun commit() {
        val target = draft ?: return
        draft = null
        applyLevel(target)
    }
    val editing = input.held != 0 || input.dragging
    LaunchedEffect(draft, editing) {
        if (draft == null || editing) return@LaunchedEffect
        delay(LOCAL_SETTLE_MS)
        if (input.held == 0 && !input.dragging) commit()
    }
    val shown = draft ?: mode
    PlayerPanel(close, { commit(); showControls() }, width = if (dualSlider) 308.dp else 280.dp,
        inPlayerWindow = !includeSaver && mac?.active != true && mac?.code == null,
        surface = Modifier.background(Color(0xb80e0e10), RoundedCornerShape(28.dp))) { finish ->
        val focus = remember { FocusRequester() }
        val hdrFocus = remember { FocusRequester() }
        val levels = if (includeSaver) Tv4kMode.entries else UpscaleLevels
        val display = when (shown) {
            Tv4kMode.OFF -> words("關閉", cn = "关闭")
            Tv4kMode.RESOURCE_SAVER -> words("省電", cn = "省电")
            Tv4kMode.FAST -> words("快速")
            Tv4kMode.BALANCED -> words("平衡")
            Tv4kMode.QUALITY -> words("畫質", cn = "画质")
        }
        if (mac != null && mac.code != null) {
            val active = LocalPlayerPanelActive.current
            Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(words("在 Mac 帳戶選單輸入配對碼", "喺 Mac 帳戶選單輸入配對碼", "在 Mac 账户菜单输入配对码"),
                    color = Thumb, fontSize = 14.5.sp)
                Text(mac.code, Modifier.padding(vertical = 10.dp), color = Color.White,
                    fontSize = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = 4.sp)
                Action(words(mac.label), Modifier.fillMaxWidth().focusRequester(focus)) {
                    if (active()) { draft = null; mac.activate() }
                }
            }
            TakeFocus(focus)
            return@PlayerPanel
        }
        if (dualSlider) {
            val config = mac!!.config
            val onConfigChange = mac.onConfigChange!!
            val upscaleDisplay = when (config.upscale) {
                Mac4kLevel.OFF -> words("關閉", cn = "关闭")
                Mac4kLevel.FAST -> words("快速")
                Mac4kLevel.BALANCED -> words("平衡")
                Mac4kLevel.QUALITY -> words("畫質", cn = "画质")
            }
            val hdrDisplay = if (!mac.hdrSupported) {
                words("不支援", cn = "不支持")
            } else {
                when (config.hdr) {
                    MacHdrLevel.OFF -> words("關閉", cn = "关闭")
                    MacHdrLevel.LOW -> words("低")
                    MacHdrLevel.MEDIUM -> words("中")
                    MacHdrLevel.HIGH -> words("高")
                }
            }
            Column(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 8.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(Modifier.size(7.dp).clip(CircleShape).background(MacConnectedDot))
                    Text(
                        words("已連接 MacBook", cn = "已连接 MacBook"),
                        color = Color.White.copy(alpha = 0.9f),
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                FitWelcomeType(1.2f) {
                    PictureRow(
                        display = upscaleDisplay,
                        value = config.upscale.code,
                        max = Mac4kLevel.entries.lastIndex,
                        focus = focus,
                        dismiss = { finish {} },
                        change = { onConfigChange(config.copy(upscale = Mac4kLevel.fromCode(it))) },
                        semanticLabel = "4K",
                        highlightRow = true,
                        hdrStyle = false,
                    )
                    PictureRow(
                        display = hdrDisplay,
                        value = if (mac.hdrSupported) config.hdr.code else 0,
                        max = MacHdrLevel.entries.lastIndex,
                        focus = hdrFocus,
                        dismiss = { finish {} },
                        change = {
                            if (mac.hdrSupported) {
                                onConfigChange(config.copy(hdr = MacHdrLevel.fromCode(it)))
                            }
                        },
                        semanticLabel = "HDR",
                        highlightRow = true,
                        hdrStyle = true,
                        enabled = mac.hdrSupported,
                    )
                }
            }
            TakeFocus(focus)
            return@PlayerPanel
        }
        if (mac != null && mac.active) {
            val active = LocalPlayerPanelActive.current
            Column(Modifier.fillMaxWidth().padding(14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Action(words(mac.label), Modifier.fillMaxWidth().focusRequester(focus)) {
                    if (active()) { draft = null; mac.activate() }
                }
            }
            TakeFocus(focus)
            return@PlayerPanel
        }
        Column {
            FitWelcomeType(1.2f) {
                PictureRow(display, levels.indexOf(shown).coerceAtLeast(0), levels.lastIndex,
                    focus, dismiss = { finish {} }, change = { draft = levels[it] }, input = input,
                    localUpscaling = !includeSaver)
            }
            if (mac != null) {
                val active = LocalPlayerPanelActive.current
                Action(words(mac.label), Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp)) { if (active()) { draft = null; mac.activate() } }
                mac.forget?.let { forget ->
                    Action(words("解除 Mac 配對",cn = "解除 Mac 配对"),
                        Modifier.fillMaxWidth().padding(start = 14.dp,end = 14.dp,bottom = 14.dp)) {
                        if (active()) { draft = null; finish { forget() } }
                    }
                }
            }
        }
        TakeFocus(focus)
    }
}

@Composable
private fun PictureRow(
    display: String, value: Int, max: Int, focus: FocusRequester,
    dismiss: () -> Unit, change: (Int) -> Unit,
    semanticLabel: String = "4K",
    highlightRow: Boolean = false,
    hdrStyle: Boolean = false,
    enabled: Boolean = true,
    input: PictureInput = remember { PictureInput() },
    localUpscaling: Boolean = false,
) {
    // Several key events may arrive before Compose has drawn the previous step.
    var index by remember(value) { mutableIntStateOf(value) }
    var focused by remember { mutableStateOf(false) }
    var held by input::held
    val active = LocalPlayerPanelActive.current
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val set by rememberUpdatedState { target: Float ->
        if (!enabled) return@rememberUpdatedState false
        val next = if (target.isFinite()) target.coerceIn(0f, max.toFloat()).roundToInt() else index
        if (!active() || next == index) false else {
            index = next
            change(next)
            true
        }
    }
    val move by rememberUpdatedState { direction: Int -> set((index + direction).toFloat()) }
    LaunchedEffect(held, windowFocused, active()) {
        if (!windowFocused || !active()) held = 0
        val direction = held
        if (direction == 0) return@LaunchedEffect
        delay(260)
        while (held == direction && focused && active() && move(direction)) delay(150)
    }
    val rowBg = if (highlightRow && focused) Color.White.copy(alpha = 0.08f) else Color.Transparent
    val activeLabelColor = if (hdrStyle) HdrLabelFocus else LabelFocus
    Row(Modifier.fillMaxWidth()
        .padding(horizontal = if (highlightRow) 8.dp else 16.dp, vertical = 2.dp)
        .clip(RoundedCornerShape(14.dp))
        .background(rowBg)
        .padding(horizontal = if (highlightRow) 10.dp else 0.dp, vertical = 2.dp)
        .height(50.dp)
        .focusRequester(focus)
        .onFocusChanged {
            focused = it.isFocused
            if (!focused) held = 0
        }
        .onPreviewKeyEvent { key ->
            val direction = when (key.key) {
                Key.DirectionLeft -> -1
                Key.DirectionRight -> 1
                else -> 0
            }
            if (direction != 0) {
                if (key.type == KeyEventType.KeyDown && key.nativeKeyEvent.repeatCount == 0 && held != direction) {
                    held = direction
                    move(direction)
                } else if (key.type == KeyEventType.KeyUp && held == direction) held = 0
                true
            } else {
                if (key.type == KeyEventType.KeyDown) held = 0
                when (key.key) {
                    Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar, Key.Escape -> {
                        if (key.type == KeyEventType.KeyUp) dismiss()
                        true
                    }
                    else -> false
                }
            }
        }
        .semantics(mergeDescendants = true) {
            contentDescription = semanticLabel
            stateDescription = display
            progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), 0f..max.toFloat(), max - 1)
            setProgress { set(it) }
        }
        .focusable()
        .pointerInput(focus) { detectTapGestures { focus.requestFocus() } },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (hdrStyle) HdrBadge(wide = highlightRow) else PictureBadge(wide = highlightRow)
        PictureTrack(value.toFloat() / max, max, focused && enabled, hdrStyle, localUpscaling, Modifier.weight(1f).fillMaxHeight()
            .pointerInput(focus) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    focus.requestFocus()
                    held = 0
                    val radius = size.height * 13f / 56f
                    fun dragTo(x: Float) = set((x - radius) / (size.width - radius * 2f) * max)
                    input.dragging = true
                    try {
                        dragTo(down.position.x)
                        drag(down.id) { it.consume(); dragTo(it.position.x) }
                    } finally {
                        input.dragging = false
                    }
                }
            })
        Text(display, Modifier.width(54.dp),
            color = when {
                !enabled -> Thumb.copy(alpha = 0.45f)
                focused -> activeLabelColor
                else -> Thumb
            },
            fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold,
            letterSpacing = 0.sp, textAlign = TextAlign.Center, maxLines = 1, softWrap = false)
    }
}

@Composable
private fun PictureBadge(wide: Boolean = false) {
    val mark = remember { Path().apply {
        moveTo(12.4f, 15.2f); lineTo(12.4f, 4.8f); lineTo(6.4f, 12.1f); lineTo(14.1f, 12.1f)
        moveTo(17.4f, 4.8f); lineTo(17.4f, 15.2f)
        moveTo(24f, 4.8f); lineTo(17.7f, 10.3f); lineTo(24.3f, 15.2f)
    } }
    Box(
        Modifier.size(if (wide) 36.dp else 30.dp, 20.dp).background(Badge, RoundedCornerShape(5.dp)),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(30.dp, 20.dp)) {
            scale(size.width / 30f, size.height / 20f, Offset.Zero) {
                drawPath(mark, Ink, style = Stroke(2.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

@Composable
private fun HdrBadge(wide: Boolean = true) {
    val mark = remember { Path().apply {
        // H
        moveTo(5.6f, 5.2f); lineTo(5.6f, 14.8f)
        moveTo(11.4f, 5.2f); lineTo(11.4f, 14.8f)
        moveTo(5.6f, 10.0f); lineTo(11.4f, 10.0f)
        // D
        moveTo(15.0f, 5.2f); lineTo(15.0f, 14.8f)
        moveTo(15.0f, 5.2f); lineTo(17.8f, 5.2f)
        cubicTo(20.7f, 5.2f, 21.4f, 7.2f, 21.4f, 10.0f)
        cubicTo(21.4f, 12.8f, 20.7f, 14.8f, 17.8f, 14.8f)
        lineTo(15.0f, 14.8f)
        // R
        moveTo(24.8f, 14.8f); lineTo(24.8f, 5.2f); lineTo(28.0f, 5.2f)
        cubicTo(29.8f, 5.2f, 30.5f, 6.2f, 30.5f, 7.7f)
        cubicTo(30.5f, 9.2f, 29.8f, 10.2f, 28.0f, 10.2f)
        lineTo(24.8f, 10.2f)
        moveTo(27.8f, 10.2f); lineTo(30.7f, 14.8f)
    } }
    Box(
        Modifier.size(if (wide) 36.dp else 30.dp, 20.dp).background(HdrBadgeBrush, RoundedCornerShape(5.dp)),
        contentAlignment = Alignment.Center
    ) {
        Canvas(Modifier.size(36.dp, 20.dp)) {
            scale(size.width / 36f, size.height / 20f, Offset.Zero) {
                drawPath(mark, Ink, style = Stroke(2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

// Match playerPreferenceSlider.js, including its non-uniform red-to-violet hue scale.
private fun levelBrush(fraction: Float, end: Float, hdrStyle: Boolean = false): Brush {
    if (hdrStyle) {
        val warm = Color.hsl(44f - 28f * fraction, .92f, .64f)
        fun mix(weight: Float, base: Float) = Color(
            warm.red * weight + base * (1f - weight), warm.green * weight + base * (1f - weight),
            warm.blue * weight + base * (1f - weight)
        )
        return Brush.horizontalGradient(0f to mix(.45f, 1f), .58f to warm, 1f to mix(.74f, 0f), endX = end)
    }
    val p = fraction * Hues.lastIndex
    val i = p.toInt().coerceAtMost(Hues.lastIndex - 1)
    val color = Color.hsl(Hues[i] + (Hues[i + 1] - Hues[i]) * (p - i), .85f, .65f)
    fun mix(weight: Float, base: Float) = Color(
        color.red * weight + base * (1f - weight), color.green * weight + base * (1f - weight),
        color.blue * weight + base * (1f - weight)
    )
    return Brush.horizontalGradient(0f to mix(.45f, 1f), .62f to color, 1f to mix(.72f, 0f), endX = end)
}

@Composable
private fun PictureTrack(fraction: Float, steps: Int, focused: Boolean, hdrStyle: Boolean, localUpscaling: Boolean, modifier: Modifier) {
    val duration = motion(140)
    val position = animateFloatAsState(fraction, tween(duration, easing = Glide),
        visibilityThreshold = .001f, label = "Picture level")
    val focus = animateFloatAsState(if (focused) 1f else 0f, tween(duration), label = "Picture knob")
    val phase = remember { mutableFloatStateOf(0f) }
    val moving = duration > 0 && fraction > 0f && LocalWindowInfo.current.isWindowFocused && LocalPlayerPanelActive.current()
    LaunchedEffect(moving, if (localUpscaling) fraction else null) {
        if (!moving) return@LaunchedEffect
        // Keep the phase across steps. On the TV, settle the decoration before the
        // new filter starts so a stationary slider doesn't redraw the video overlay.
        val start = withInfiniteAnimationFrameNanos { it }
        var last = start
        while (true) {
            val now = withInfiniteAnimationFrameNanos { it }
            if (localUpscaling && now - start >= 750_000_000L) break
            if (localUpscaling && now - last < 30_000_000L) continue
            val elapsed = (now - last).coerceAtMost(80_000_000L) / 1_200_000_000f
            phase.floatValue = (phase.floatValue + elapsed * (1f + 2f * position.value)) % 1f
            last = now
        }
    }
    Box(modifier.drawWithCache {
        val u = size.height / 56f
        val knob = 13f * u
        val track = 8f * u
        val length = size.width - knob * 2f
        val y = size.height / 2f
        val top = y - track
        val x = knob + position.value * length
        val fill = levelBrush(position.value, x + track, hdrStyle = hdrStyle)
        val shadow = Brush.radialGradient(
            0f to Color.Black.copy(.35f), .58f to Color.Black.copy(.25f), 1f to Color.Transparent,
            center = Offset.Zero, radius = knob + u * 7f
        )
        val sweep = Brush.linearGradient(listOf(Color.Transparent, Color.White.copy(.14f), Color.Transparent),
            start = Offset.Zero, end = Offset(44f * u, 8f * u))
        val glow = Brush.radialGradient(0f to Color.White.copy(.65f), .38f to Color.White.copy(.65f),
            .62f to Color.White.copy(.18f), 1f to Color.Transparent, center = Offset.Zero, radius = 2.4f * u)
        onDrawBehind {
            drawRoundRect(Color.White.copy(.13f), Offset(0f, top), Size(size.width, track * 2f), CornerRadius(track))
            for (i in 1..steps) {
                val at = knob + i * length / steps
                if (at > x + knob) drawCircle(Color.White.copy(.34f), 1.9f * u, Offset(at, y))
            }
            if (position.value > 0f) {
                drawRoundRect(fill, Offset(0f, top), Size(x + track, track * 2f), CornerRadius(track))
                clipRect(track, top, x, y + track) {
                    val time = phase.floatValue
                    var dot = ((.34f - 2f * time) % 1f) * 37f * u
                    while (dot < x) {
                        drawCircle(Color.White.copy(.85f), 1.1f * u, Offset(dot, top + .72f * track))
                        dot += 37f * u
                    }
                    dot = (.62f - time) * 61f * u
                    while (dot < x) {
                        translate(dot, top + 1.36f * track) { drawCircle(glow, 2.4f * u, Offset.Zero) }
                        dot += 61f * u
                    }
                    dot = (.2f - time) * 89f * u
                    while (dot < x) {
                        drawCircle(Color.White.copy(.5f), .8f * u, Offset(dot, top + .48f * track))
                        dot += 89f * u
                    }
                    translate((408f - 540f * time) * u, top) {
                        drawRect(sweep, size = Size(46f * u, 2f * track))
                    }
                }
            }
            translate(x, y + 2f * u) { drawCircle(shadow, knob + 7f * u, Offset.Zero) }
            drawCircle(Thumb, knob + focus.value * 1.4f * u, Offset(x, y))
        }
    })
}
