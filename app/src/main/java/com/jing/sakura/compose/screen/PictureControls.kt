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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.LaptopMac
import androidx.compose.material.icons.rounded.Brightness6
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.Icon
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
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import com.jing.sakura.TvOptions
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.player.Tv4kMode
import com.jing.sakura.player.mac.Mac4kLevel
import com.jing.sakura.player.mac.MacConnectionIssue
import com.jing.sakura.player.mac.MacControl
import com.jing.sakura.player.mac.MacHdrLevel
import com.jing.sakura.player.mac.MacWarmth
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val Thumb = Color(0xfff6f8fb)
private val LabelFocus = Color(0xffa1dfff)
private val HdrLabelFocus = Color(0xffffd28a)
private val AssistedInk = Color(0xff5ce0b5)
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
    mac: MacControl? = null,
    registerBack: (((() -> Unit)?) -> Unit)? = null,
    onPanelWidth: (Int) -> Unit = {},
    onChange: (Tv4kMode) -> Unit
) {
    var showNotice by remember { mutableStateOf(!TvOptions.hidePictureNotice) }
    val inputMode = androidx.compose.ui.platform.LocalInputModeManager.current
    LaunchedEffect(showNotice) {
        inputMode.requestInputMode(androidx.compose.ui.input.InputMode.Keyboard)
    }
    val connecting = mac as? MacControl.Connecting
    val connected = mac as? MacControl.Connected
    // Reserve the widest label for the entire panel at the supported 1.2× font scale.
    // The track must not move under the thumb as the selected value changes.
    val labelWidth = when {
        LocalTvLanguage.current != TvLanguage.English -> 54.dp
        connected?.hdrSupported == false -> 116.dp
        else -> 92.dp
    }
    // Only the thumb and label follow intermediate steps. Reconfiguring the decoder
    // or its output surface while crossing a level would interrupt the video.
    val input = remember(mac?.javaClass) { PictureInput() }
    var draft by remember(mac?.javaClass) { mutableStateOf<Tv4kMode?>(null) }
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
    PlayerPanel(
        close, { commit(); connecting?.cancel?.invoke(); showControls() },
        onPanelWidth = onPanelWidth,
        width = if (showNotice) 436.dp else 308.dp + (labelWidth - 54.dp),
        inPlayerWindow = !includeSaver, registerBack = registerBack,
        surface = Modifier.background(Color(0xe614141c), RoundedCornerShape(28.dp))
    ) { finish ->
        if (showNotice) {
            PictureNotice { hide ->
                if (hide) TvOptions.hidePictureNotice = true
                showNotice = false
            }
            return@PlayerPanel
        }
        val focus = remember { FocusRequester() }
        val action = remember { FocusRequester() }
        val active = LocalPlayerPanelActive.current
        val issue = (mac as? MacControl.Local)?.issue
        FitWelcomeType(1.2f) {
            Column(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
                ProcessingSource(mac)
                if (connecting != null) {
                    PairingStep(connecting, action)
                } else {
                    if (connected != null) {
                        AssistedSliders(connected, focus, labelWidth) { finish {} }
                        if (connected.unsupported) ConnectionHint(MacConnectionIssue.SOURCE)
                    } else {
                        val levels = if (includeSaver) Tv4kMode.entries else UpscaleLevels
                        val shown = draft ?: mode
                        val display = when (shown) {
                            Tv4kMode.OFF -> words("關閉", cn = "关闭", en = "Off")
                            Tv4kMode.RESOURCE_SAVER -> words("省電", cn = "省电", en = "Eco")
                            Tv4kMode.FAST -> words("快速", en = "Fast")
                            Tv4kMode.BALANCED -> words("平衡", en = "Balanced")
                            Tv4kMode.QUALITY -> words("畫質", cn = "画质", en = "Quality")
                        }
                        PictureRow(display, levels.indexOf(shown).coerceAtLeast(0), levels.lastIndex,
                            focus, dismiss = { finish {} }, change = { draft = levels[it] }, input = input,
                            localUpscaling = !includeSaver, labelWidth = labelWidth)
                    }
                    if (issue != null) ConnectionHint(issue)
                    val button = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 8.dp)
                        .focusRequester(action)
                    when (mac) {
                        is MacControl.Local -> Action(
                            when {
                                issue == MacConnectionIssue.REVOKED -> words("重新配對", cn = "重新配对", en = "Pair again")
                                issue != null -> words("重試連線", "再試一次", "重新连接", en = "Retry")
                                mac.paired -> words("重新連接 Mac", cn = "重新连接 Mac", en = "Reconnect Mac")
                                else -> words("連接 MacBook", cn = "连接 MacBook", en = "Connect Mac")
                            }, button, Icons.Rounded.LaptopMac
                        ) {
                            if (active()) {
                                draft = null
                                mac.connect()
                            }
                        }
                        is MacControl.Connected -> Action(
                            words("斷開 Mac 連線", cn = "断开 Mac 连接", en = "Disconnect Mac"), button, Icons.Rounded.LinkOff
                        ) { if (active()) mac.disconnect() }
                        else -> Unit
                    }
                }
            }
        }
        // Re-enter the slider after a successful connection, cancellation or disconnect.
        // Updating a level, or receiving the PIN during discovery, must not steal focus.
        val target = if (connecting != null || issue != null) action else focus
        TakeFocus(target, mac?.javaClass to issue)
    }
}

@Composable
internal fun PictureNotice(proceed: (Boolean) -> Unit) {
    val focus = remember { FocusRequester() }
    val active = LocalPlayerPanelActive.current
    var remaining by remember { mutableIntStateOf(3) }
    LaunchedEffect(Unit) {
        while (remaining > 0) {
            delay(1_000)
            remaining--
        }
    }
    Column(Modifier.fillMaxWidth().padding(22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(words("4K 超解像與 HDR 增強", "4K 超解像與 HDR 增強", "4K 超分辨率与 HDR 增强", en = "4K upscaling and HDR"),
            color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Black)
        PictureNote(Icons.Rounded.Tv, words("電視本機", cn = "电视本机", en = "On this TV"), LabelFocus,
            words("不連接 Mac，", "唔連接 Mac，", "不连接 Mac，", en = "No Mac needed. "),
            words("也能在支援的電視上使用 4K 升頻。效果取決於電視晶片的算力。",
                "都可以喺支援嘅電視用 4K 升頻。效果視乎電視晶片嘅算力。",
                "也能在支持的电视上使用 4K 超分。效果取决于电视芯片的算力。", en = "Compatible TVs can upscale to 4K. Results depend on your TV's processor."))
        PictureNote(Icons.Rounded.LaptopMac, words("電腦輔助運算", cn = "电脑辅助运算", en = "Mac assistance"), AssistedInk,
            words("Mac 配對步驟", cn = "Mac 配对步骤", en = "To pair a Mac, "),
            words("請見「設定」的「系統與更新」→「播放教學」。",
                "可以去「設定」入面嘅「系統同更新」→「播放教學」重溫。",
                "请在「设置」的「系统与更新」→「播放教程」中查看。", en = "see Settings → System and updates → Player guide."))
        PictureNote(Icons.Rounded.Brightness6, words("HDR 增強", cn = "HDR 增强", en = "HDR boost"), HdrLabelFocus,
            words("色溫與亮度因電視而異", "色溫同亮度因電視而異", "色温和亮度因电视而异", en = "Colors and brightness vary by TV. "),
            words("，視乎面板及色調映射。若偏冷或偏暗，可調整色溫、降低 HDR 強度，或只開 4K。",
                "，視乎面板同色調映射。偏冷或偏暗時，可以調色溫、降低 HDR 強度，或者只開 4K。",
                "，取决于面板和色调映射。若偏冷或偏暗，可调整色温、降低 HDR 强度，或只开 4K。", en = "If the picture looks too cool or dark, adjust the color temperature, lower HDR, or use 4K only."))
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Action(words("繼續", "繼續", "继续", en = "Continue"), Modifier.weight(1f).focusRequester(focus)) {
                if (active()) proceed(false)
            }
            val hide = words("不再顯示", "唔再顯示", "不再显示", en = "Don't show again")
            val button = Modifier.weight(1.3f)
            if (remaining > 0) {
                Box(button.height(40.dp).background(Color(0x18ffffff), RoundedCornerShape(50))
                    .semantics { disabled() }, contentAlignment = Alignment.Center) {
                    Text("$hide (${remaining}s)", fontWeight = FontWeight.Bold, fontSize = 15.sp,
                        color = Color(0xffb3b3c2))
                }
            } else {
                Action(hide, button) { if (active()) proceed(true) }
            }
        }
    }
    TakeFocus(focus)
}

internal val GuideEmphasis = SpanStyle(color = Color(0xffff8585), fontWeight = FontWeight.Bold)

@Composable
private fun PictureNote(
    icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, tint: Color,
    keyPoint: String, body: String
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Icon(icon, null, Modifier.size(18.dp), tint = tint)
            Text(title, color = tint, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
        val copyStyle = androidx.compose.material3.LocalTextStyle.current.copy(
            fontSize = 14.sp, lineHeight = 20.sp, color = Color(0xffe0e0ea),
            lineBreak = androidx.compose.ui.text.style.LineBreak.Heading
        )
        Text(buildAnnotatedString {
            withStyle(GuideEmphasis) {
                append(keyPoint)
            }
            append(body)
        }, style = copyStyle)
    }
}

@Composable
private fun ProcessingSource(mac: MacControl?) {
    val assisted = mac is MacControl.Connected && mac.processing
    val tint = if (assisted) AssistedInk else LabelFocus
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(if (assisted) Icons.Rounded.LaptopMac else Icons.Rounded.Tv, null,
            Modifier.size(20.dp), tint = tint)
        Text(if (assisted) words("電腦輔助運算", cn = "电脑辅助运算", en = "Mac assistance") else words("電視本機", cn = "电视本机", en = "On this TV"),
            Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
            color = tint, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        val status = when {
            mac is MacControl.Connected && !assisted -> words("Mac 已連接", cn = "Mac 已连接", en = "Mac connected")
            mac is MacControl.Local && mac.paired -> words("Mac 已配對", cn = "Mac 已配对", en = "Mac paired")
            else -> null
        }
        if (status != null) Text(status, color = Thumb.copy(.78f), fontSize = 13.sp)
    }
}

@Composable
private fun PairingStep(mac: MacControl.Connecting, action: FocusRequester) {
    val active = LocalPlayerPanelActive.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        if (mac.code == null) {
            Text(words("正在連接 Mac…", "連接緊 Mac…", "正在连接 Mac…", en = "Connecting…"),
                Modifier.padding(top = 6.dp), fontSize = 17.sp, color = Thumb)
            Text(words("在 Mac 帳戶選單開啟\n「電視 4K 協作」",
                "喺 Mac 帳戶選單開啟\n「電視 4K 協作」",
                "在 Mac 账户菜单开启\n「电视 4K 协作」", en = "Open TV 4K in the account\nmenu on your Mac"),
                Modifier.padding(vertical = 12.dp), color = Thumb.copy(.82f), fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
        } else {
            Text(words("在 Mac 的「電視 4K 協作」\n輸入以下配對碼",
                "喺 Mac 嘅「電視 4K 協作」\n輸入以下配對碼",
                "在 Mac 的「电视 4K 协作」\n输入以下配对码", en = "Enter this code in TV 4K\non your Mac"),
                Modifier.padding(top = 6.dp), color = Thumb, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
            Text(mac.code, Modifier.padding(vertical = 12.dp), color = Color.White,
                fontSize = 34.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 4.sp)
        }
        Action(words("取消連線", cn = "取消连接", en = "Cancel"), Modifier.fillMaxWidth().focusRequester(action)) {
            if (active()) mac.cancel()
        }
    }
}

@Composable
private fun ConnectionHint(issue: MacConnectionIssue) {
    val hint = when (issue) {
        MacConnectionIssue.SIGN_IN -> words("請先登入 Aulama ID", cn = "请先登录 Aulama ID", en = "Sign in with Aulama ID first")
        MacConnectionIssue.NOT_FOUND -> words("找不到 Mac。請連上同一網路，並開啟「電視 4K 協作」。",
            "搵唔到 Mac。請連上同一個網絡，再開啟「電視 4K 協作」。",
            "找不到 Mac。请连接同一网络，并开启「电视 4K 协作」。", en = "Mac not found. Use the same network and enable TV 4K.")
        MacConnectionIssue.ACCOUNT -> words("請確認電視與 Mac 已登入相同的 Aulama ID",
            "請確認電視同 Mac 用緊同一個 Aulama ID", "请确认电视和 Mac 已登录同一 Aulama ID", en = "Use the same Aulama ID on your TV and Mac.")
        MacConnectionIssue.REVOKED -> words("Mac 已解除配對", "Mac 已經解除配對", "Mac 已解除配对", en = "Mac unpaired")
        MacConnectionIssue.PAIRING -> words("配對未完成，請重新連線", "未配對成功，請再試一次", "配对未完成，请重新连接", en = "Pairing failed. Try again.")
        MacConnectionIssue.SOURCE -> words("目前無法使用 Mac 協作，請以正常速度播放支援的影片。",
            "暫時用唔到 Mac 協作，請用正常速度播放支援嘅影片。",
            "目前无法使用 Mac 协作，请以正常速度播放支持的视频。", en = "Mac assistance unavailable. Play a supported video at normal speed.")
        MacConnectionIssue.PAIR_LIMIT -> words("Mac 配對已滿，請先移除一部電視", cn = "Mac 配对已满，请先移除一台电视", en = "Remove a TV on your Mac before pairing another.")
        MacConnectionIssue.CONNECTION_LIMIT -> words("Mac 連線已滿，稍後自動重試", cn = "Mac 连接已满，稍后自动重试", en = "Mac connection limit reached. Retrying soon.")
        MacConnectionIssue.PAUSED -> words("請在 Mac 恢復這部電視的連線", "請喺 Mac 恢復呢部電視嘅連線", "请在 Mac 恢复这台电视的连接", en = "Resume this TV on your Mac.")
        MacConnectionIssue.STANDBY -> words("請在 Mac 允許這部電視使用算力", "請喺 Mac 允許呢部電視運算", "请在 Mac 允许这台电视使用算力", en = "Allow this TV to use your Mac's processing power.")
        MacConnectionIssue.HANDED_OFF -> words("Mac 正為其他電視運算，有空位會自動接回", cn = "Mac 正为其他电视运算，有空位会自动接回", en = "Mac is helping another TV. Reconnecting when available.")
        MacConnectionIssue.BUSY -> words("Mac 運算名額已滿，稍後自動重試", cn = "Mac 运算名额已满，稍后自动重试", en = "Mac is busy. Retrying soon.")
        MacConnectionIssue.INTERRUPTED -> words("Mac 連線中斷，已切回電視", "Mac 斷咗線，已經切返電視", "Mac 连接中断，已切回电视", en = "Mac disconnected. Switched to TV playback.")
    }
    Text(hint, Modifier.padding(horizontal = 18.dp, vertical = 6.dp).semantics { liveRegion = LiveRegionMode.Polite },
        color = HdrLabelFocus, fontSize = 14.sp, lineHeight = 20.sp)
}

@Composable
private fun AssistedSliders(mac: MacControl.Connected, focus: FocusRequester, labelWidth: Dp, dismiss: () -> Unit) {
    val config = mac.config
    val upscale = when (config.upscale) {
        Mac4kLevel.OFF -> words("關閉", cn = "关闭", en = "Off")
        Mac4kLevel.FAST -> words("快速", en = "Fast")
        Mac4kLevel.BALANCED -> words("平衡", en = "Balanced")
        Mac4kLevel.QUALITY -> words("畫質", cn = "画质", en = "Quality")
    }
    val hdr = if (!mac.hdrSupported) words("不支援", cn = "不支持", en = "Unavailable") else when (config.hdr) {
        MacHdrLevel.OFF -> words("關閉", cn = "关闭", en = "Off")
        MacHdrLevel.LOW -> words("低", en = "Low")
        MacHdrLevel.MEDIUM -> words("中", en = "Medium")
        MacHdrLevel.HIGH -> words("高", en = "High")
    }
    PictureRow(upscale, config.upscale.code, Mac4kLevel.entries.lastIndex, focus, dismiss,
        change = { mac.onConfigChange(config.copy(upscale = Mac4kLevel.fromCode(it))) }, labelWidth = labelWidth)
    PictureRow(hdr, if (mac.hdrSupported) config.hdr.code else 0, MacHdrLevel.entries.lastIndex,
        remember { FocusRequester() }, dismiss,
        change = { if (mac.hdrSupported) mac.onConfigChange(config.copy(hdr = MacHdrLevel.fromCode(it))) },
        semanticLabel = words("HDR 增強", cn = "HDR 增强", en = "HDR boost"), hdrStyle = true,
        enabled = mac.hdrSupported, labelWidth = labelWidth)
    if (mac.hdrSupported && config.hdr.isEnabled) {
        val warmth = when (config.warmth) {
            MacWarmth.ORIGINAL -> words("原色", en = "Neutral")
            MacWarmth.MILD -> words("微暖", en = "Warm")
            MacWarmth.WARM -> words("暖色", en = "Warmer")
        }
        PictureRow(warmth, config.warmth.code, MacWarmth.entries.lastIndex,
            remember { FocusRequester() }, dismiss,
            change = { mac.onConfigChange(config.copy(warmth = MacWarmth.fromCode(it))) },
            semanticLabel = words("色溫", cn = "色温", en = "Color temperature"), hdrStyle = true,
            warmthControl = true, labelWidth = labelWidth)
    }
}

@Composable
private fun PictureRow(
    display: String, value: Int, max: Int, focus: FocusRequester,
    dismiss: () -> Unit, change: (Int) -> Unit,
    labelWidth: Dp,
    semanticLabel: String = "4K",
    hdrStyle: Boolean = false,
    warmthControl: Boolean = false,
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
    val rowBg = if (focused) Color.White.copy(alpha = 0.08f) else Color.Transparent
    val activeLabelColor = if (hdrStyle) HdrLabelFocus else LabelFocus
    Row(Modifier.fillMaxWidth()
        .padding(horizontal = 8.dp, vertical = 2.dp)
        .clip(RoundedCornerShape(14.dp))
        .background(rowBg)
        .padding(horizontal = 10.dp, vertical = 2.dp)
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
            if (!enabled) disabled()
            stateDescription = display
            progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), 0f..max.toFloat(), max - 1)
            setProgress { set(it) }
        }
        .focusable(enabled)
        .pointerInput(focus, enabled) { if (enabled) detectTapGestures { focus.requestFocus() } },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (warmthControl && LocalTvLanguage.current == TvLanguage.English) {
            Icon(Icons.Rounded.Thermostat, null, Modifier.size(36.dp, 24.dp), tint = if (focused) HdrLabelFocus else Thumb)
        } else if (warmthControl) {
            Text(semanticLabel, Modifier.width(36.dp), color = if (focused) HdrLabelFocus else Thumb,
                fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, maxLines = 1)
        } else if (hdrStyle) HdrBadge() else PictureBadge()
        PictureTrack(value.toFloat() / max, max, focused && enabled, hdrStyle, localUpscaling, Modifier.weight(1f).fillMaxHeight()
            .pointerInput(focus, enabled) {
                if (!enabled) return@pointerInput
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
        Text(display, Modifier.width(labelWidth),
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
internal fun PictureBadge() {
    val mark = remember { Path().apply {
        moveTo(12.4f, 15.2f); lineTo(12.4f, 4.8f); lineTo(6.4f, 12.1f); lineTo(14.1f, 12.1f)
        moveTo(17.4f, 4.8f); lineTo(17.4f, 15.2f)
        moveTo(24f, 4.8f); lineTo(17.7f, 10.3f); lineTo(24.3f, 15.2f)
    } }
    Box(
        Modifier.size(36.dp, 20.dp).background(Badge, RoundedCornerShape(5.dp)),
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
internal fun HdrBadge() {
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
        Modifier.size(36.dp, 20.dp).background(HdrBadgeBrush, RoundedCornerShape(5.dp)),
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
