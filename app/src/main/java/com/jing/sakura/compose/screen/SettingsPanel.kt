package com.jing.sakura.compose.screen

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import kotlin.math.pow
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jing.sakura.compose.theme.TvDialog
import com.jing.sakura.BuildConfig
import com.jing.sakura.R
import com.jing.sakura.TvAudio
import com.jing.sakura.TvOptions
import com.jing.sakura.player.PlaybackLinePreference
import com.jing.sakura.player.SubtitleLanguagePreference
import com.jing.sakura.player.PlayerProgressStyleSpec
import com.jing.sakura.TvSession
import com.jing.sakura.auth.AulamaAccount
import com.jing.sakura.compose.common.*
import com.jing.sakura.home.PreviewTimer
import com.jing.sakura.update.TvUpdateChannel
import com.jing.sakura.update.TvUpdateChannelPreferences
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val PanelInset = 18.dp
private val SettingFill = Brush.horizontalGradient(listOf(Color(0xff4ad8ff), Color(0xffa799ff), Color(0xffff8bbb)))
private val SettingHeight = 44.dp

internal data class PillGradient(val start: Color, val end: Color)

private val WhitePill = PillGradient(Color.White, Color.White)

private fun softThemePill(accent: Color, accentEnd: Color): PillGradient = PillGradient(
    start = lerp(Color.White, accent, 0.30f),
    end = lerp(Color.White, accentEnd, 0.20f)
)

internal class SettingsFocusSlot(
    initialGradient: PillGradient = PillGradient(Color.White, Color.White),
    initialRowIndex: Int = 0
) {
    var bounds by mutableStateOf(Rect.Zero)
    var gradient by mutableStateOf(initialGradient)
    var rowIndex by mutableIntStateOf(initialRowIndex)
}

internal class SettingsFocusTrack {
    var active by mutableStateOf<SettingsFocusSlot?>(null)

    fun focus(slot: SettingsFocusSlot, focused: Boolean) {
        if (focused) {
            if (active != null && active !== slot) TvAudio.tick()
            active = slot
        } else if (active === slot) active = null
    }
}

internal val LocalSettingsFocusTrack = staticCompositionLocalOf<SettingsFocusTrack?> { null }

private fun rowAppearProgress(appear: Float, rowIndex: Int, playback: Boolean): Float =
    if (appear >= 1f) 1f
    else LinearOutSlowInEasing.transform(((appear - (if (playback) .052f else .084f) * rowIndex) / .48f).coerceIn(0f, 1f))

@Composable
private fun Modifier.trackSettingsRow(
    track: SettingsFocusTrack,
    rowIndex: Int,
    gradient: PillGradient
): Modifier {
    val slot = remember(track, rowIndex) { SettingsFocusSlot(gradient, rowIndex) }
    SideEffect {
        slot.gradient = gradient
        slot.rowIndex = rowIndex
    }
    DisposableEffect(slot) { onDispose { track.focus(slot, false) } }
    return onGloballyPositioned { slot.bounds = Rect(it.positionInParent(), it.size.toSize()) }
        .onFocusChanged { track.focus(slot, it.isFocused) }
}

private enum class Section(val icon: ImageVector, val accent: Color, val accentEnd: Color) {
    Account(Icons.Rounded.Person, Color(0xff68aeff), Color(0xffa894ff)),
    Interface(Icons.Rounded.Tune, Color(0xffbe8cff), Color(0xff6ad9ff)),
    Playback(Icons.Rounded.PlayCircle, Color(0xffff7497), Color(0xffc49bff)),
    Guide(Icons.Rounded.OndemandVideo, Color(0xff82dbff), Color(0xffbb9aff)),
    Comments(Icons.Rounded.ChatBubbleOutline, Color(0xff51d9ac), Color(0xff62c8ff)),
    System(Icons.Rounded.SystemUpdateAlt, Color(0xffff995e), Color(0xffff86a8)),
    Feedback(Icons.Rounded.BugReport, Color(0xffff8ea4), Color(0xffffc078)),
    Apps(Icons.Rounded.QrCode2, Color(0xff47d8f8), Color(0xff9c96ff)),
    Star(Icons.Rounded.Star, Gold, Color(0xffffe082));

    fun focusedPill(): PillGradient = if (this == Star) {
        PillGradient(Color(0xffffe494), Gold)
    } else {
        softThemePill(accent, accentEnd)
    }

    @Composable fun label() = when (this) {
        Account -> words("帳戶", cn = "账号", en = "Account")
        Star -> "GitHub Star"
        Interface -> words("介面與音效", "介面同音效", "界面与音效", en = "Interface and sound")
        Playback -> words("預覽與播放", "預覽同播放", "预览与播放", en = "Previews & playback")
        Guide -> words("播放教學", cn = "播放教程", en = "Player guide")
        Comments -> words("彈幕", cn = "弹幕", en = "Comments")
        Feedback -> words("回報問題", cn = "反馈问题", en = "Report an issue")
        Apps -> appLinksTitle()
        System -> words("系統與更新", "系統同更新", "系统与更新", en = "System and updates")
    }
}

@Composable
internal fun Preferences(
    account: AulamaAccount?, checking: Boolean, check: () -> Unit, close: () -> Unit,
    login: () -> Unit, logout: () -> Unit, refresh: () -> Unit,
    source: String?, nextSource: () -> Unit, exit: () -> Unit = {}
) {
    var page by remember { mutableStateOf<Section?>(null) }
    var feature by remember { mutableStateOf<Section?>(null) }
    var pivot by remember { mutableStateOf(TransformOrigin.Center) }
    var accountRect by remember { mutableStateOf<Rect?>(null) }
    val accountPill = remember(account?.avatarTier, account == null) {
        if (account != null) accountTierStyle(account.avatarTier).entryFocusedPill() else Section.Account.focusedPill()
    }
    var selected by remember { mutableStateOf(Section.Account) }
    var returnToGuide by remember { mutableStateOf(false) }
    var closing by remember { mutableStateOf(false) }
    val panel = remember { Animatable(0f) }
    val openMs = motion(380)
    val closeMs = motion(190)
    val back: () -> Unit = {
        if (!closing) {
            TvAudio.effect(if (feature == Section.Star) R.raw.tv_star else R.raw.tv_turn)
            when {
                feature != null -> feature = null
                page != null -> {
                    returnToGuide = false
                    page = null
                }
                else -> closing = true
            }
        }
    }
    TvDialog(back) {
        ClearVideoDim()
        LaunchedEffect(closing) {
            if (closing) {
                panel.animateTo(0f, tween(closeMs))
                close()
            } else {
                TvAudio.effect()
                panel.animateTo(1f, tween(openMs))
            }
        }
        SettingsTransition(feature, pivot, accountRect, accountPill, closing, account, back, onLogin = {
            close()
            login()
        }, onLogout = {
            close()
            logout()
        }, hideStar = {
            TvOptions.hideStarEntry = true
            selected = Section.Account
            back()
        }) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) {
                val width = if (LocalTvLanguage.current == TvLanguage.English && LocalDensity.current.fontScale > 1.1f)
                    360.dp else 326.dp
                val end = 24.dp
                if (page == Section.Comments && !closing) DanmakuPreview(width + end, dimBackground = true)
                Box(Modifier.fillMaxSize().focusProperties { canFocus = false }
                    .clickable(remember { MutableInteractionSource() }, null, onClick = back))
                FitWelcomeType(1.24f) {
                    Column(Modifier.padding(top = 14.dp, end = end, bottom = 16.dp).width(width)
                        .fromAvatar(panel).animateContentSize(tween(motion(190)))
                        .padding(PanelInset).verticalScroll(rememberScrollState())) {
                        key(page) {
                            val first = remember { FocusRequester() }
                            val appear = remember { Animatable(0f) }
                            val start = remember { if (panel.value == 0f) 190 else 0 }
                            val delay = motion(start)
                            val duration = motion(410)
                            val accountPill = remember(account?.avatarTier) {
                                accountTierStyle(account?.avatarTier).entryFocusedPill()
                            }
                            fun sectionPill(section: Section) =
                                if (section == Section.Account) accountPill else section.focusedPill()
                            val initialGradient = remember(page, selected, accountPill) {
                                if (page == null) sectionPill(selected) else WhitePill
                            }
                            val focusTrack = remember { SettingsFocusTrack() }
                            val reduced = motion() == 0
                            val targetBounds = focusTrack.active?.bounds?.takeUnless { it.isEmpty }
                            val targetGradient = focusTrack.active?.gradient ?: initialGradient
                            val pillColorMs = motion(200)
                            val pillColorSpec = if (reduced) snap<Color>() else tween(pillColorMs, easing = FastOutSlowInEasing)
                            val pillStart by animateColorAsState(targetGradient.start, pillColorSpec, label = "settings pill start")
                            val pillEnd by animateColorAsState(targetGradient.end, pillColorSpec, label = "settings pill end")
                            val pillRect = remember { Animatable(Rect.Zero, Rect.VectorConverter) }
                            var hasPlaced by remember { mutableStateOf(false) }
                            LaunchedEffect(targetBounds, reduced) {
                                if (targetBounds == null) return@LaunchedEffect
                                if (!hasPlaced || reduced) {
                                    pillRect.snapTo(targetBounds)
                                    hasPlaced = true
                                } else {
                                    pillRect.animateTo(
                                        targetBounds,
                                        spring(dampingRatio = 0.84f, stiffness = 480f)
                                    )
                                }
                            }
                            LaunchedEffect(Unit) {
                                appear.animateTo(1f, tween(duration, delay, easing = LinearEasing))
                            }
                            fun appearRow(i: Int) = Modifier.fillMaxWidth().graphicsLayer {
                                val p = rowAppearProgress(appear.value, i, page == Section.Playback)
                                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                                alpha = p
                                translationY = (1f - p) * 9.dp.toPx()
                            }
                            // Only the top-level Settings menu uses soft themed pill gradients; sub-pages stay crisp white.
                            val defaultRowGradient = WhitePill
                            // Measure layout bounds before graphicsLayer so translationY never offsets the focus pill.
                            @Composable fun row(i: Int, gradient: PillGradient = defaultRowGradient) = Modifier
                                .trackSettingsRow(focusTrack, i, gradient)
                                .then(appearRow(i))
                            val heading = appearRow(0).padding(start = 11.dp, bottom = 6.dp)
                            val full = if (page != null) row(1).then(
                                if (returnToGuide) Modifier else Modifier.focusRequester(first)
                            ) else Modifier
                            CompositionLocalProvider(
                                InPanel provides true,
                                LocalSettingsFocusTrack provides focusTrack
                            ) {
                                Column(
                                    Modifier.fillMaxWidth().drawBehind {
                                        val active = focusTrack.active
                                        if (hasPlaced && active != null) {
                                            val r = pillRect.value
                                            if (!r.isEmpty) {
                                                val p = rowAppearProgress(appear.value, active.rowIndex, page == Section.Playback)
                                                val dy = (1f - p) * 9.dp.toPx()
                                                val topLeft = Offset(r.left, r.top + dy)
                                                val corner = CornerRadius(r.height / 2f)
                                                if (pillStart == pillEnd) {
                                                    drawRoundRect(
                                                        color = pillStart,
                                                        topLeft = topLeft,
                                                        size = r.size,
                                                        cornerRadius = corner,
                                                        alpha = p
                                                    )
                                                } else {
                                                    val brush = Brush.horizontalGradient(
                                                        colors = listOf(pillStart, pillEnd),
                                                        startX = r.left,
                                                        endX = r.right
                                                    )
                                                    drawRoundRect(
                                                        brush = brush,
                                                        topLeft = topLeft,
                                                        size = r.size,
                                                        cornerRadius = corner,
                                                        alpha = p
                                                    )
                                                    drawRoundRect(
                                                        color = Color.White.copy(alpha = 0.45f * p),
                                                        topLeft = topLeft,
                                                        size = r.size,
                                                        cornerRadius = corner,
                                                        style = Stroke(0.75.dp.toPx())
                                                    )
                                                }
                                            }
                                        }
                                    },
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    Heading(page?.label() ?: words("設定", cn = "设置", en = "Settings"), 23, heading)
                                    when (page) {
                                        null -> Section.entries.filterNot {
                                            it == Section.Guide || (it == Section.Star && TvOptions.hideStarEntry)
                                        }
                                            .forEachIndexed { index, section ->
                                                GroupButton(section, account, row(index + 1, sectionPill(section))
                                                    .then(if (selected == section) Modifier.focusRequester(first) else Modifier)) { origin, bounds ->
                                                    TvAudio.effect()
                                                    selected = section
                                                    if (section == Section.Account || section == Section.Star || section == Section.Apps || section == Section.Feedback) {
                                                        pivot = origin
                                                        if (section == Section.Account) accountRect = bounds
                                                        feature = section
                                                    } else page = section
                                                }
                                            }
                                        Section.Account -> Unit
                                        Section.Interface -> {
                                            val languages = TvLanguagePreferences.get(LocalContext.current)
                                            LanguageSetting(full, languages::setLanguage) {
                                                refresh()
                                                close()
                                            }
                                            SettingSwitch(words("介面音效", cn = "界面音效", en = "Sound effects"), TvOptions.effects, row(2), playSound = false) {
                                                TvOptions.effects = it
                                                if (it) TvAudio.effect()
                                            }
                                            SettingSwitch(words("精簡動畫", en = "Reduce motion"), TvOptions.simpleMotion, row(3)) {
                                                TvOptions.simpleMotion = it
                                            }
                                        }
                                        Section.Playback -> {
                                            val preview = TvPreviewPreferences.get(LocalContext.current)
                                            val enabled by preview.previewEnabled.collectAsState()
                                            val autoEnter by preview.autoEnterPlayer.collectAsState()
                                            SettingSwitch(words("自動播放預覽", en = "Autoplay previews"), enabled, full, change = preview::setPreviewEnabled)
                                            if (enabled) {
                                                TimingSetting(words("封面停留時間", en = "Preview delay"), PreviewTimer.Focus, preview, row(2))
                                                SettingSwitch(words("預覽靜音", en = "Mute previews"), TvOptions.muted, row(3),
                                                    icon = if (TvOptions.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                                    description = if (TvOptions.muted) words("已靜音", "已靜音", "已静音", en = "Muted")
                                                        else words("有聲音", "有聲", "有声音", en = "Sound on")) { TvOptions.muted = it }
                                                SettingSwitch(words("自動進入播放器", cn = "自动进入播放器", en = "Auto-open player"), autoEnter, row(4),
                                                    change = preview::setAutoEnterPlayer)
                                                if (autoEnter) TimingSetting(words("預覽播放時間", en = "Preview length"), PreviewTimer.AutoEnter, preview, row(5))
                                            }
                                            Spacer(appearRow(6).padding(horizontal = 14.dp, vertical = 3.dp)
                                                .height(1.dp).background(Color.White.copy(alpha = .18f)))
                                            val english = LocalTvLanguage.current == TvLanguage.English
                                            val rowOffset = if (english) 1 else 0
                                            fun selectedLine() = if (english) TvOptions.englishPlaybackLine else TvOptions.playbackLine
                                            ChoiceSetting(
                                                words("預設線路", cn = "默认线路", en = "Default source"),
                                                if (english) PlaybackLinePreference.englishChoices else PlaybackLinePreference.chineseChoices,
                                                selectedLine(), row(6),
                                                optionLabel = { localizedText(it.shortLabel) }, selection = ::selectedLine
                                            ) {
                                                TvAudio.effect()
                                                if (english) TvOptions.englishPlaybackLine = it else TvOptions.playbackLine = it
                                            }
                                            if (english) {
                                                fun selectedSubtitle() = SubtitleLanguagePreference.fromKey(TvOptions.englishSubtitleLanguage)
                                                ChoiceSetting(
                                                    "Default subtitles",
                                                    SubtitleLanguagePreference.settingsChoices,
                                                    selectedSubtitle(), row(7),
                                                    optionLabel = { it.label }, selection = ::selectedSubtitle
                                                ) {
                                                    TvAudio.effect()
                                                    TvOptions.englishSubtitleLanguage = it.code
                                                }
                                            }
                                            SettingSwitch(words("跳過片頭提示", cn = "跳过片头提示", en = "Show \"Skip intro\""),
                                                TvOptions.introPrompt, row(7 + rowOffset)) { TvOptions.introPrompt = it }
                                            SettingSwitch(words("跳過片尾提示", cn = "跳过片尾提示", en = "Show \"Skip ending\""),
                                                TvOptions.outroPrompt, row(8 + rowOffset)) { TvOptions.outroPrompt = it }
                                            if (source != null) Action(words("片源", en = "Source") + "    " + source, row(9 + rowOffset)) { nextSource(); close() }
                                        }
                                        Section.Comments -> CommentChoices(first, row = { row(it) })
                                        Section.System -> {
                                            val updates = TvUpdateChannelPreferences.get(LocalContext.current)
                                            val channel by updates.channel.collectAsState()
                                            NumberSetting(words("閒置休眠", cn = "闲置休眠", en = "Idle timeout"), full, 5..60, { TvOptions.idleMinutes },
                                                suffix = words(" 分鐘", cn = " 分钟", en = " min"), presets = listOf(5, 10, 20, 30)) { TvOptions.idleMinutes = it }
                                            Action(words("重新載入", "重新載入", "重新加载", en = "Reload"), row(2)) { refresh(); close() }
                                            Action(words("完全關閉", cn = "完全关闭", en = "Quit app"), row(3)) { close(); exit() }
                                            Action(words("更新頻道", en = "Update channel") + "    " + if (channel == TvUpdateChannel.Stable)
                                                words("正式版", en = "Stable") else words("搶先版", en = "Preview"), row(4)) { updates.setChannel(channel.toggled()) }
                                            Action((if (checking) words("正在檢查…", en = "Checking…") else words("檢查更新", en = "Check for updates")) +
                                                "    " + BuildConfig.VERSION_NAME, row(5)) { if (!checking) check() }
                                            GroupButton(Section.Guide, account, row(6).then(
                                                if (returnToGuide) Modifier.focusRequester(first) else Modifier
                                            )) { origin, _ ->
                                                TvAudio.effect()
                                                pivot = origin
                                                returnToGuide = true
                                                feature = Section.Guide
                                            }
                                        }
                                        Section.Star, Section.Apps, Section.Guide, Section.Feedback -> Unit
                                    }
                                    if (page != null) Action(words("返回設定", cn = "返回设置", en = "Back to settings"), row(when (page) {
                                        Section.Playback -> (if (source != null) 10 else 9) + if (LocalTvLanguage.current == TvLanguage.English) 1 else 0
                                        Section.System -> 7
                                        Section.Comments -> if (offersCommentTranslation()) 6 else 5
                                        else -> 5
                                    }).height(SettingHeight), Icons.AutoMirrored.Rounded.ArrowBack,
                                        compact = true, onClick = back)
                                }
                            }
                            TakeFocus(first)
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalAnimationApi::class)
@Composable
private fun SettingsTransition(
    feature: Section?, pivot: TransformOrigin, accountRect: Rect?, accountPill: PillGradient,
    closing: Boolean, account: AulamaAccount?,
    back: () -> Unit, onLogin: () -> Unit, onLogout: () -> Unit,
    hideStar: () -> Unit, groups: @Composable () -> Unit
) {
    val enterMs = motion(330)
    val exitMs = motion(235)
    val accountOpenMs = motion(360)
    val accountCloseMs = motion(320)
    val cardsInMs = motion(460)
    val cardsOutMs = motion(130)
    AnimatedContent(targetState = feature, label = "settings page", modifier = Modifier.fillMaxSize()
        .onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown) TvSession.interact()
            closing
        }.onKeyEvent {
            // Number settings consume Left before the panel handles it as Back.
            if ((it.key == Key.DirectionLeft && feature == null) || it.key == Key.Escape) {
                if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) back()
                true
            } else false
        }, transitionSpec = {
            // Account morphs out of / back into its own pill; its progress is driven inside the content.
            when {
                // Settings stays put underneath; the opaque morph covers it, so no costly alpha layers.
                targetState == Section.Account ->
                    (EnterTransition.None togetherWith fadeOut(tween(1, delayMillis = accountOpenMs + 120)))
                        .apply { targetContentZIndex = 1f }
                initialState == Section.Account ->
                    (EnterTransition.None togetherWith fadeOut(tween(1, delayMillis = cardsOutMs + accountCloseMs + 120)))
                        .apply { targetContentZIndex = -1f }
                else -> {
            val expand = scaleIn(tween(enterMs, easing = FastOutSlowInEasing), .55f, pivot)
            val shrink = scaleOut(tween(exitMs), .65f, pivot)
            if (targetState != null) (expand + fadeIn(tween(exitMs))) togetherWith fadeOut(tween(exitMs))
            else fadeIn(tween(exitMs)) togetherWith (shrink + fadeOut(tween(exitMs)))
                }
            }
        }) { visible ->
        when (visible) {
            Section.Account -> {
                val shown = transition.targetState == EnterExitState.Visible
                val shell = remember { Animatable(0f) }
                val cards = remember { Animatable(0f) }
                LaunchedEffect(shown) {
                    if (shown) {
                        // Let the first composition settle before the clock starts, so no frames are skipped.
                        withFrameNanos { }
                        shell.animateTo(1f, tween(accountOpenMs, easing = AccountExpandEasing))
                        cards.animateTo(1f, tween(cardsInMs, easing = LinearEasing))
                    } else {
                        cards.animateTo(0f, tween(cardsOutMs, easing = FastOutLinearInEasing))
                        shell.animateTo(0f, tween(accountCloseMs, easing = AccountCollapseEasing))
                    }
                }
                val shellProgress = remember(shell) { { shell.value } }
                val cardProgress = remember(cards) { { cards.value } }
                AccountMorph(shellProgress, accountRect, accountPill) {
                    FitWelcomeType(1.12f) { AccountScreen(account, onLogin, onLogout, back, cardProgress) }
                }
            }
            Section.Star -> StarFromSettings(back, hideStar)
            Section.Guide -> PlayerGuide(active = transition.targetState == EnterExitState.Visible, replay = true, onFinish = back)
            Section.Apps -> FitWelcomeType(1.12f) { AppLinksScreen(back) }
            Section.Feedback -> FitWelcomeType(1.24f) { FeedbackScreen(back) }
            else -> groups()
        }
    }
}

private val AccountExpandEasing = CubicBezierEasing(0.2f, 0f, 0f, 1f)
private val AccountCollapseEasing = CubicBezierEasing(0.3f, 0f, 0.12f, 1f)
private val AccountPage = Color(0xFF070912)

private fun accountMorphBounds(size: Size, origin: Rect?, t: Float): Pair<Rect, Float> {
    val start = origin ?: Rect(Offset(size.width * 0.66f, size.height * 0.16f), Size(size.width * 0.3f, size.height * 0.1f))
    val bounds = lerp(start, Rect(Offset.Zero, size), t)
    val radius = minOf(bounds.width, bounds.height) / 2f * (1f - t).pow(0.85f)
    return bounds to radius
}

/** Grows a plain rounded surface out of the focused Settings pill; page content only draws once it is full screen. */
@Composable
private fun AccountMorph(progress: () -> Float, origin: Rect?, pill: PillGradient, content: @Composable () -> Unit) {
    var offset by remember { mutableStateOf(Offset.Zero) }
    val local = remember(origin, offset) { origin?.takeUnless { it.isEmpty }?.translate(-offset) }
    val pillMid = remember(pill) { lerp(pill.start, pill.end, 0.5f) }
    Box(
        Modifier.fillMaxSize()
            .onGloballyPositioned { offset = it.boundsInRoot().topLeft }
            .drawWithCache {
                val rim = Stroke(1.dp.toPx())
                onDrawWithContent {
                    val t = progress().coerceIn(0f, 1f)
                    if (t >= 0.999f) {
                        drawRect(AccountPage)
                        drawContent()
                    } else {
                        drawRect(Color.Black.copy(alpha = 0.45f * t))
                        val (bounds, radius) = accountMorphBounds(size, local, t)
                        val dark = (t / 0.42f).coerceIn(0f, 1f)
                        // Fade in/out at the very ends so it hands over cleanly to the real Settings row.
                        val fill = (t / 0.08f).coerceIn(0f, 1f)
                        if (fill > 0.004f) {
                            val corner = CornerRadius(radius)
                            drawRoundRect(
                                color = lerp(pillMid, AccountPage, dark).copy(alpha = fill),
                                topLeft = bounds.topLeft,
                                size = bounds.size,
                                cornerRadius = corner
                            )
                            val rimAlpha = (kotlin.math.sin(t * Math.PI).toFloat() * 0.22f).coerceIn(0f, 0.22f) * fill
                            if (rimAlpha > 0.004f) drawRoundRect(
                                Color.White.copy(alpha = rimAlpha), bounds.topLeft, bounds.size, corner, style = rim
                            )
                        }
                    }
                }
            }
    ) { content() }
}

@Composable private fun GroupButton(section: Section, account: AulamaAccount?, modifier: Modifier, enter: (TransformOrigin, Rect) -> Unit) {
    var origin by remember { mutableStateOf(TransformOrigin.Center) }
    var bounds by remember { mutableStateOf(Rect.Zero) }
    var focused by remember { mutableStateOf(false) }
    val tracked = LocalSettingsFocusTrack.current != null
    val highlight by animateFloatAsState(if (focused) 1f else 0f, tween(motion(150), easing = FastOutSlowInEasing), label = "setting focus")
    val star = section == Section.Star
    val profile = section == Section.Account && account != null
    val tierStyle = if (profile) remember(account?.avatarTier) { accountTierStyle(account?.avatarTier) } else null
    val text = lerp(if (star) Gold else Color.White, Ink, highlight)
    val icon = if (star) text else lerp(section.accent, lerp(Ink, section.accent, .48f), highlight)
    val focusedPill = remember(section, tierStyle) { tierStyle?.entryFocusedPill() ?: section.focusedPill() }
    val bgModifier = when {
        tracked && star -> Modifier.background(Color(0x80482e07).copy(alpha = 0.5f * (1f - highlight)))
        tracked -> Modifier
        star -> Modifier.background(Brush.horizontalGradient(listOf(
            lerp(Color(0x80482e07), focusedPill.start, highlight),
            lerp(Color(0x80482e07), focusedPill.end, highlight)
        )))
        else -> Modifier.background(Brush.horizontalGradient(listOf(
            focusedPill.start.copy(alpha = highlight),
            focusedPill.end.copy(alpha = highlight)
        )))
    }
    Row(modifier.height(if (profile) 56.dp else SettingHeight).onGloballyPositioned {
        bounds = it.boundsInRoot()
        val center = bounds.center
        val root = it.findRootCoordinates().size
        if (root.width > 0 && root.height > 0) origin = TransformOrigin(center.x / root.width, center.y / root.height)
    }.onFocusChanged { focused = it.isFocused }
        .clip(CircleShape).then(bgModifier)
        .clickable(remember { MutableInteractionSource() }, null, role = Role.Button) { enter(origin, bounds) }
        .padding(start = if (profile) 10.dp else 14.dp, end = 14.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        if (profile && account != null && tierStyle != null) {
            AulamaAccountAvatar(
                account = account,
                modifier = Modifier.size(if (account.avatarTier != null) 38.dp else 34.dp),
                ringWidth = 1.9.dp,
                initialSize = 14.sp
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(account.displayName(), color = text, fontSize = 15.5.sp, fontWeight = FontWeight.Black,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                val tierColor = lerp(
                    if (account.avatarTier != null) tierStyle.badgeText.copy(alpha = 0.90f) else Fog.copy(alpha = 0.85f),
                    lerp(Ink, tierStyle.accent, 0.42f),
                    highlight
                )
                Text(tierStyle.label, color = tierColor, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Icon(section.icon, null, Modifier.size(20.dp), tint = icon)
            Text(section.label(), Modifier.weight(1f), color = text, fontSize = 16.sp, fontWeight = FontWeight.Black,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (section == Section.Account) Text(words("訪客", cn = "访客", en = "Guest"), Modifier.widthIn(max = 114.dp),
                color = text.copy(.75f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Rounded.ChevronRight, null, Modifier.size(18.dp), tint = text.copy(.78f))
    }
}

private fun Modifier.fromAvatar(open: Animatable<Float, AnimationVector1D>) = drawWithCache {
    val avatarRadius = HomeToolSize / 2
    val origin = Offset(size.width - (Margin + avatarRadius - 24.dp).toPx(), (34.dp - 14.dp).toPx())
    val path = Path()
    val brush = Brush.linearGradient(listOf(Color(0xbb1d1c2c), Color(0xd7090b15)))
    val edge = Stroke(1.dp.toPx())
    // Keep the bottom pill and panel corners concentric, including after hiding Star.
    val outerRadius = (PanelInset + SettingHeight / 2).toPx()
    onDrawWithContent {
        val t = open.value
        if (t >= 0.999f) {
            val corner = CornerRadius(outerRadius)
            drawRoundRect(brush, cornerRadius = corner)
            drawRoundRect(Color.White.copy(.15f), cornerRadius = corner, style = edge)
            this@onDrawWithContent.drawContent()
        } else {
            val bounds = androidx.compose.ui.geometry.lerp(Rect(origin, avatarRadius.toPx()), Rect(Offset.Zero, size), t)
            val radius = androidx.compose.ui.util.lerp(avatarRadius.toPx(), outerRadius, t)
            path.reset()
            path.addRoundRect(RoundRect(bounds, CornerRadius(radius)))
            drawPath(path, brush, alpha = (t * 4f).coerceAtMost(1f))
            drawPath(path, Color.White.copy(.15f * t), style = edge)
            clipPath(path) { this@onDrawWithContent.drawContent() }
        }
    }
}

@Composable
private fun SettingSwitch(
    label: String, checked: Boolean, modifier: Modifier,
    icon: ImageVector? = null, description: String? = null,
    playSound: Boolean = true,
    change: (Boolean) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val tracked = LocalSettingsFocusTrack.current != null
    val highlight by animateFloatAsState(if (focused) 1f else 0f, tween(motion(150), easing = FastOutSlowInEasing), label = "switch focus")
    val slide = animateFloatAsState(if (checked) 1f else 0f, tween(motion(155)), label = "switch")
    val textColor = lerp(Color.White, Ink, highlight)
    val bg = if (tracked) Color.White.copy(alpha = .09f * (1f - highlight))
        else lerp(Color.White.copy(.09f), Color.White, highlight)
    Row(modifier.height(40.dp).onFocusChanged { focused = it.isFocused }
        .clip(CircleShape).background(bg)
        .toggleable(value = checked, interactionSource = remember { MutableInteractionSource() },
            indication = null, role = Role.Switch, onValueChange = { next ->
                if (playSound) TvAudio.effect()
                change(next)
            })
        .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(localizedText(label), Modifier.weight(1f, fill = false), color = textColor,
                fontSize = 15.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (icon != null) Icon(icon, description, Modifier.size(19.dp), tint = textColor)
        }
        Canvas(Modifier.size(36.dp, 20.dp)) {
            val p = slide.value
            val radius = size.height / 2f
            drawRoundRect(lerp(Color(0xffe4445c), Color(0xff0aa56d), p), cornerRadius = CornerRadius(radius))
            drawCircle(Color.White, radius - 2.5.dp.toPx(), Offset(radius + (size.width - size.height) * p, radius))
        }
    }
}

private const val LANGUAGE_DWELL_MS = 500L
private const val LANGUAGE_CHARGE_MS = 2_000L

// A catalogue switch replaces the activity. Keep the selection local until the viewer
// stops browsing. Leaving this settings page cancels the effect without saving a choice.
@Composable
internal fun LanguageSetting(modifier: Modifier, save: (TvLanguage) -> Unit, reload: () -> Unit) {
    val language = LocalTvLanguage.current
    var choice by remember(language) { mutableStateOf(language) }
    val window = LocalWindowInfo.current
    val onSave by rememberUpdatedState(save)
    val onReload by rememberUpdatedState(reload)
    var held by remember { mutableStateOf(false) }
    val reduced = motion() == 0
    val charge = remember(language, choice, held, window.isWindowFocused, reduced) { mutableFloatStateOf(0f) }
    LaunchedEffect(charge) {
        if (!window.isWindowFocused) {
            choice = language
            held = false
            return@LaunchedEffect
        }
        val target = choice
        if (held || (language == TvLanguage.English) == (target == TvLanguage.English)) return@LaunchedEffect
        delay(LANGUAGE_DWELL_MS)
        // Use elapsed frame time so the system animation scale cannot shorten the confirmation.
        if (reduced) {
            delay(LANGUAGE_CHARGE_MS)
        } else {
            val start = withFrameNanos { it }
            do {
                val elapsed = withFrameNanos { it - start }
                charge.floatValue = (elapsed / (LANGUAGE_CHARGE_MS * 1_000_000f)).coerceIn(0f, 1f)
            } while (charge.floatValue < 1f)
            withFrameNanos { }
        }
        if (choice == target && window.isWindowFocused && !held) {
            onSave(target)
            onReload()
        }
    }
    ChoiceSetting(
        label = words("介面語言", cn = "界面语言", en = "Language"),
        options = TvLanguage.entries,
        selected = choice,
        modifier = modifier.onFocusChanged {
            if (!it.isFocused) {
                choice = language
                held = false
            }
        }.onPreviewKeyEvent {
            if (it.key == Key.DirectionLeft || it.key == Key.DirectionRight || it.key == Key.DirectionCenter ||
                it.key == Key.Enter || it.key == Key.NumPadEnter) held = it.type == KeyEventType.KeyDown
            false
        },
        optionLabel = { it.nativeName },
        fill = Modifier.drawWithCache {
            val brush = Brush.horizontalGradient(PlayerProgressStyleSpec.gradientColors.map { Color(it) },
                startX = 0f, endX = size.width)
            val diameter = size.height
            onDrawBehind {
                val fraction = charge.floatValue
                if (fraction > 0f) {
                    // The outer pill clips the left cap. Keep the advancing edge round from frame one.
                    drawRoundRect(brush, topLeft = Offset(-diameter, 0f),
                        size = Size(diameter + size.width * fraction, diameter),
                        cornerRadius = CornerRadius(diameter / 2), alpha = .72f)
                }
            }
        },
        selection = { choice }
    ) { next ->
        TvAudio.effect()
        choice = next
        if (next != TvLanguage.English && language != TvLanguage.English) onSave(next)
    }
}

@Composable
private fun <T> ChoiceSetting(
    label: String,
    options: List<T>,
    selected: T,
    modifier: Modifier,
    optionLabel: @Composable (T) -> String,
    fill: Modifier = Modifier,
    selection: () -> T = { selected },
    onSelect: (T) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    var direction by remember { mutableIntStateOf(1) }
    var nudgeToken by remember { mutableIntStateOf(0) }
    var nudgeDir by remember { mutableIntStateOf(0) }
    val tracked = LocalSettingsFocusTrack.current != null
    val reduced = motion() == 0
    val highlight by animateFloatAsState(if (focused) 1f else 0f, tween(motion(150), easing = FastOutSlowInEasing), label = "choice focus")
    val leftNudge = remember { Animatable(0f) }
    val rightNudge = remember { Animatable(0f) }
    LaunchedEffect(nudgeToken) {
        if (nudgeToken == 0 || reduced) return@LaunchedEffect
        val target = if (nudgeDir < 0) leftNudge else rightNudge
        target.snapTo(if (nudgeDir < 0) -1f else 1f)
        target.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = 700f))
    }
    val textColor = lerp(Color.White, Ink, highlight)
    val bg = if (tracked) Color.White.copy(alpha = .09f * (1f - highlight))
        else lerp(Color.White.copy(.09f), Color.White, highlight)
    val step by rememberUpdatedState { delta: Int ->
        if (options.size <= 1) return@rememberUpdatedState
        val idx = options.indexOf(selection()).coerceAtLeast(0)
        val next = options[(idx + delta + options.size) % options.size]
        direction = if (delta >= 0) 1 else -1
        nudgeDir = direction
        nudgeToken++
        onSelect(next)
    }
    val currentText = optionLabel(selected)
    val slideMs = motion(200)
    Row(
        modifier
            .height(40.dp)
            .onFocusChanged { focused = it.isFocused }
            .clip(CircleShape)
            .background(bg)
            .then(fill)
            .onPreviewKeyEvent { event ->
                val delta = when (event.key) {
                    Key.DirectionLeft -> -1
                    Key.DirectionRight -> 1
                    else -> return@onPreviewKeyEvent false
                }
                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) step(delta)
                true
            }
            .semantics(mergeDescendants = true) { stateDescription = currentText }
            .clickable(remember { MutableInteractionSource() }, null, role = Role.Button) { step(1) }
            .padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            localizedText(label),
            Modifier.weight(.44f),
            color = textColor,
            fontSize = 15.sp,
            fontWeight = FontWeight.Black,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        @Composable fun chevron(icon: ImageVector, delta: Int, nudge: Float, desc: String) {
            Box(
                Modifier
                    .weight(.11f)
                    .height(40.dp)
                    .focusProperties { canFocus = false }
                    .clickable(remember { MutableInteractionSource() }, null, onClickLabel = desc) { step(delta) },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    icon,
                    desc,
                    Modifier.size(20.dp).graphicsLayer { translationX = nudge * 3.dp.toPx() },
                    tint = textColor
                )
            }
        }
        chevron(Icons.Rounded.ChevronLeft, -1, leftNudge.value, words("上一個", cn = "上一个", en = "Previous"))
        Box(Modifier.weight(.34f).fillMaxHeight().clipToBounds(), contentAlignment = Alignment.Center) {
            AnimatedContent(
                targetState = currentText,
                contentAlignment = Alignment.Center,
                transitionSpec = {
                    val enter = slideInHorizontally(tween(slideMs, easing = FastOutSlowInEasing)) { (it * 0.55f * direction).roundToInt() } +
                        fadeIn(tween(slideMs, easing = FastOutSlowInEasing))
                    val exit = slideOutHorizontally(tween(slideMs, easing = FastOutSlowInEasing)) { (-it * 0.55f * direction).roundToInt() } +
                        fadeOut(tween((slideMs * 0.7f).roundToInt(), easing = FastOutLinearInEasing))
                    (enter togetherWith exit).using(SizeTransform(clip = true))
                },
                label = "choice value"
            ) { text ->
                FitWelcomeType(1.24f) {
                    Text(
                        text,
                        color = textColor,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }
        }
        chevron(Icons.Rounded.ChevronRight, 1, rightNudge.value, words("下一個", cn = "下一个", en = "Next"))
    }
}

@Composable
private fun TimingSetting(label: String, timer: PreviewTimer, prefs: TvPreviewPreferences, modifier: Modifier) {
    val setting = prefs.timing(timer)
    val ms by setting.collectAsState()
    val seconds = with(timer.values) { (first / 1000).toInt()..(last / 1000).toInt() step (step / 1000).toInt() }
    NumberSetting(label, modifier, seconds, { (setting.value / 1000).toInt() }, suffix = words(" 秒", en = " s"),
        value = (ms / 1000).toInt()) { prefs.setTiming(timer, it * 1000L) }
}

@Composable
private fun NumberSetting(
    label: String, modifier: Modifier, values: IntProgression, read: () -> Int,
    suffix: String = "", presets: List<Int> = emptyList(), value: Int = read(), change: (Int) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    var held by remember { mutableIntStateOf(0) }
    val tracked = LocalSettingsFocusTrack.current != null
    val highlight by animateFloatAsState(if (focused) 1f else 0f, tween(motion(150), easing = FastOutSlowInEasing), label = "number focus")
    val active = LocalPlayerPanelActive.current
    val text = lerp(Color.White, Ink, highlight)
    val display = "$value$suffix"
    val steps = (values.last - values.first) / values.step
    val position = (value - values.first) / values.step + 1
    val fill = animateFloatAsState(position.toFloat() / (steps + 1), tween(motion(145), easing = LinearOutSlowInEasing),
        visibilityThreshold = .001f, label = "setting fill")
    fun set(target: Int): Boolean {
        val next = target.coerceIn(values.first, values.last)
        if (!active() || next == read()) return false
        TvAudio.tick()
        change(next)
        return true
    }
    // Read the preference synchronously. Several presses can arrive before the next frame.
    val step by rememberUpdatedState { direction: Int -> set(read() + direction * values.step) }
    val advance by rememberUpdatedState {
        if (presets.isEmpty()) step(1) else set(presets.firstOrNull { it > read() } ?: presets.first())
    }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(held, windowFocused) {
        if (!windowFocused) held = 0
        val direction = held
        if (direction == 0) return@LaunchedEffect
        delay(340)
        val interval = (2600L / steps).coerceIn(35L, 155L)
        while (held == direction && focused && step(direction)) delay(interval)
    }
    Row(modifier.height(40.dp).onFocusChanged {
            focused = it.isFocused
            if (!focused) held = 0
        }.pillFill(SettingFill, focused, focusProgress = highlight, drawFocusedBase = !tracked) { fill.value }
        .onPreviewKeyEvent {
            val direction = when (it.key) {
                Key.DirectionLeft -> -1
                Key.DirectionRight -> 1
                else -> {
                    if (it.type == KeyEventType.KeyDown) held = 0
                    return@onPreviewKeyEvent false
                }
            }
            // Let our clock handle a hold once, independently of the remote's repeat rate.
            if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0 && held != direction) {
                held = direction
                step(direction)
            } else if (it.type == KeyEventType.KeyUp && held == direction) held = 0
            true
        }
        .semantics(mergeDescendants = true) {
            stateDescription = display
            progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), values.first.toFloat()..values.last.toFloat(), steps - 1)
            setProgress { target -> set(values.first + ((target - values.first) / values.step).roundToInt() * values.step) }
        }
        .clickable(remember { MutableInteractionSource() }, null) { advance() }
        .padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        // The narrow player's centre belongs to the label, even inside an arrow's expanded touch target.
        Text(label, Modifier.weight(.50f).fillMaxHeight().pointerInput(Unit) {
            detectTapGestures { advance() }
        }.wrapContentHeight(), color = text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        @Composable fun arrow(icon: ImageVector, direction: Int, enabled: Boolean) {
            val name = if (direction == 1) words("增加", en = "Increase") else words("減少", cn = "减少", en = "Decrease")
            Box(Modifier.weight(.11f).height(40.dp).focusProperties { canFocus = false }
                .clickable(remember { MutableInteractionSource() }, null, enabled = enabled, onClickLabel = name) { step(direction) },
                contentAlignment = Alignment.Center) {
                Icon(icon, name, Modifier.size(20.dp), tint = text.copy(alpha = if (enabled) 1f else .35f))
            }
        }
        arrow(Icons.Rounded.ChevronLeft, -1, value > values.first)
        Box(Modifier.weight(.28f), contentAlignment = Alignment.Center) {
            FitWelcomeType(1.24f) {
                Text(display, color = text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        arrow(Icons.Rounded.ChevronRight, 1, value < values.last)
    }
}

@Composable private fun offersCommentTranslation() =
    LocalTvLanguage.current == TvLanguage.English && android.os.Build.VERSION.SDK_INT >= 23

@Composable internal fun CommentChoices(
    first: FocusRequester, changed: () -> Unit = {}, translationNotice: String? = null,
    row: @Composable (Int) -> Modifier = { Modifier.fillMaxWidth() }
) {
    val english = LocalTvLanguage.current == TvLanguage.English
    val enabled = TvOptions.commentsFor(english)
    val translation = offersCommentTranslation()
    SettingSwitch(words("顯示彈幕", cn = "显示弹幕", en = "Show comments"), enabled, row(1).focusRequester(first)) {
        TvOptions.setCommentsFor(english, it)
        changed()
    }
    if (translation && (!enabled || translationNotice != null)) {
        Caption(if (enabled) translationNotice.orEmpty() else "Translate with Google on this TV. Chinese comments may need a 30 MB model download.",
            Modifier.padding(horizontal = 7.dp), lines = 4, size = 12)
    }
    NumberSetting(words("彈幕字體", cn = "弹幕字体", en = "Text size"), row(2), 14..22, { TvOptions.size }, presets = listOf(14, 18, 22)) {
        TvOptions.size = it
        changed()
    }
    NumberSetting(words("不透明度", en = "Opacity"), row(3), 1..100, { TvOptions.opacity }, suffix = "%", presets = listOf(60, 85, 100)) {
        TvOptions.opacity = it
        changed()
    }
    NumberSetting(words("彈幕行數", cn = "弹幕行数", en = "Rows"), row(4), 1..8, { TvOptions.lanes }, presets = listOf(3, 5, 8)) {
        TvOptions.lanes = it
        changed()
    }
    if (translation) {
        var notice by remember { mutableStateOf(false) }
        Action("About translation", row(5)) { notice = true }
        if (notice) {
            val back = remember { FocusRequester() }
            Panel("About translation", close = { notice = false }, width = 390.dp) {
                Caption("Google Translate runs on this TV. Comments stay on your device during translation.",
                    lines = 4)
                Caption(androidx.compose.ui.res.stringResource(R.string.translation_notice), lines = 16, size = 12)
                CompositionLocalProvider(LocalSettingsFocusTrack provides null) {
                    Action("Back", Modifier.fillMaxWidth().focusRequester(back)) { notice = false }
                    TakeFocus(back)
                }
            }
        }
    }
}
