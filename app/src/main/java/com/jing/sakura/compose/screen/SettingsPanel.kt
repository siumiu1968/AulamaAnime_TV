package com.jing.sakura.compose.screen

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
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
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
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
import com.jing.sakura.TvSession
import com.jing.sakura.auth.AulamaAccount
import com.jing.sakura.compose.common.*
import com.jing.sakura.home.PreviewTimer
import com.jing.sakura.update.TvUpdateChannel
import com.jing.sakura.update.TvUpdateChannelPreferences
import kotlin.math.roundToInt

private val PanelInset = 18.dp
private val SettingHeight = 44.dp

private enum class Section(val icon: ImageVector, val accent: Color) {
    Account(Icons.Rounded.Person, Color(0xff68aeff)),
    Interface(Icons.Rounded.Tune, Color(0xffbe8cff)),
    Playback(Icons.Rounded.PlayCircle, Color(0xffff7497)),
    Comments(Icons.Rounded.ChatBubbleOutline, Color(0xff51d9ac)),
    System(Icons.Rounded.SystemUpdateAlt, Color(0xffff995e)),
    Feedback(Icons.Rounded.BugReport, Color(0xffff8ea4)),
    Apps(Icons.Rounded.QrCode2, Color(0xff47d8f8)),
    Star(Icons.Rounded.Star, Gold);

    @Composable fun label() = when (this) {
        Account -> words("帳戶", cn = "账号")
        Star -> "GitHub Star"
        Interface -> words("介面與音效", "介面同音效", "界面与音效")
        Playback -> words("預覽與播放", "預覽同播放", "预览与播放")
        Comments -> words("彈幕", cn = "弹幕")
        Feedback -> words("回報問題", cn = "反馈问题")
        Apps -> words("網頁版與 Android App", "網頁版同 Android App", "网页版和 Android 应用")
        System -> words("系統與更新", "系統同更新", "系统与更新")
    }
}

@Composable
internal fun Preferences(
    account: AulamaAccount?, checking: Boolean, check: () -> Unit, close: () -> Unit,
    login: () -> Unit, logout: () -> Unit, refresh: () -> Unit, source: String?, nextSource: () -> Unit
) {
    var page by remember { mutableStateOf<Section?>(null) }
    var feature by remember { mutableStateOf<Section?>(null) }
    var pivot by remember { mutableStateOf(TransformOrigin.Center) }
    var selected by remember { mutableStateOf(Section.Account) }
    var closing by remember { mutableStateOf(false) }
    val panel = remember { Animatable(0f) }
    val openMs = motion(380)
    val closeMs = motion(190)
    val back: () -> Unit = {
        if (!closing) {
            TvAudio.effect(if (feature == Section.Star) R.raw.tv_star else R.raw.tv_turn)
            when {
                feature != null -> feature = null
                page != null -> page = null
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
        SettingsTransition(feature, pivot, closing, back, hideStar = {
            TvOptions.hideStarEntry = true
            selected = Section.Account
            back()
        }) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopEnd) {
                Box(Modifier.fillMaxSize().focusProperties { canFocus = false }
                    .clickable(remember { MutableInteractionSource() }, null, onClick = back))
                FitWelcomeType(1.24f) {
                    Column(Modifier.padding(top = 14.dp, end = 24.dp, bottom = 16.dp).width(326.dp)
                        .fromAvatar(panel).animateContentSize(tween(motion(190)))
                        .padding(PanelInset).verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        key(page) {
                            val first = remember { FocusRequester() }
                            val appear = remember { Animatable(0f) }
                            val start = remember { if (panel.value == 0f) 190 else 0 }
                            val delay = motion(start)
                            val duration = motion(410)
                            LaunchedEffect(Unit) {
                                appear.animateTo(1f, tween(duration, delay, easing = LinearEasing))
                            }
                            fun row(i: Int) = Modifier.fillMaxWidth().graphicsLayer {
                                val p = LinearOutSlowInEasing.transform(((appear.value - .084f * i) / .48f).coerceIn(0f, 1f))
                                compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.ModulateAlpha
                                alpha = p
                                translationY = (1 - p) * 9.dp.toPx()
                            }
                            val heading = row(0).padding(start = 11.dp, bottom = 6.dp)
                            Heading(page?.label() ?: words("設定", cn = "设置"), 23, heading)
                            val full = row(1).focusRequester(first)
                            CompositionLocalProvider(InPanel provides true) {
                                when (page) {
                                    null -> Section.entries.filterNot { it == Section.Star && TvOptions.hideStarEntry }
                                        .forEachIndexed { index, section ->
                                            GroupButton(section, account, row(index + 1)
                                                .then(if (selected == section) Modifier.focusRequester(first) else Modifier)) {
                                                TvAudio.effect()
                                                selected = section
                                                if (section == Section.Star || section == Section.Apps || section == Section.Feedback) {
                                                    pivot = it
                                                    feature = section
                                                } else page = section
                                            }
                                        }
                                    Section.Account -> {
                                        var confirm by remember { mutableStateOf(false) }
                                        Caption(account?.name ?: words("訪客模式"), row(0).padding(start = 11.dp, bottom = 6.dp))
                                        Action(if (account == null) words("登入 Aulama ID", cn = "登录 Aulama ID")
                                            else if (confirm) words("確認登出", cn = "确认退出登录") else words("登出", cn = "退出登录"),
                                            full, if (account == null) Icons.Rounded.Login else Icons.Rounded.Logout) {
                                            if (account == null) {
                                                TvAudio.effect(R.raw.tv_login)
                                                close()
                                                login()
                                            } else if (!confirm) confirm = true else { close(); logout() }
                                        }
                                    }
                                    Section.Interface -> {
                                        val languages = TvLanguagePreferences.get(LocalContext.current)
                                        val lang = LocalTvLanguage.current
                                        val label = when (lang) {
                                            TvLanguage.Cantonese -> "廣東話"
                                            TvLanguage.Traditional -> "繁體中文"
                                            TvLanguage.Simplified -> "简体中文"
                                        }
                                        Action(words("介面語言", cn = "界面语言") + "    " + label, full) {
                                            languages.setLanguage(TvLanguage.entries[(lang.ordinal + 1) % TvLanguage.entries.size])
                                        }
                                        SettingSwitch(words("介面音效", cn = "界面音效"), TvOptions.effects, row(2)) {
                                            TvOptions.effects = it
                                            if (it) TvAudio.effect()
                                        }
                                        SettingSwitch(words("精簡動畫"), TvOptions.simpleMotion, row(3)) {
                                            TvOptions.simpleMotion = it
                                        }
                                    }
                                    Section.Playback -> {
                                        val preview = TvPreviewPreferences.get(LocalContext.current)
                                        val enabled by preview.previewEnabled.collectAsState()
                                        val autoEnter by preview.autoEnterPlayer.collectAsState()
                                        SettingSwitch(words("自動播放預覽"), enabled, full, change = preview::setPreviewEnabled)
                                        if (enabled) {
                                            TimingSetting(words("封面停留時間"), PreviewTimer.Focus, preview, row(2))
                                            SettingSwitch(words("預覽靜音"), TvOptions.muted, row(3),
                                                icon = if (TvOptions.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                                                description = if (TvOptions.muted) words("已靜音", "已靜音", "已静音")
                                                    else words("有聲音", "有聲", "有声音")) { TvOptions.muted = it }
                                            SettingSwitch(words("自動進入播放器", cn = "自动进入播放器"), autoEnter, row(4),
                                                change = preview::setAutoEnterPlayer)
                                            if (autoEnter) TimingSetting(words("預覽播放時間"), PreviewTimer.AutoEnter, preview, row(5))
                                        }
                                        if (source != null) Action(words("片源") + "    " + source, row(6)) { nextSource(); close() }
                                    }
                                    Section.Comments -> CommentChoices(first, row = ::row)
                                    Section.System -> {
                                        val updates = TvUpdateChannelPreferences.get(LocalContext.current)
                                        val channel by updates.channel.collectAsState()
                                        Action(words("閒置休眠") + "    ${TvOptions.idleMinutes} " + words("分鐘"), full) {
                                            TvOptions.idleMinutes = when (TvOptions.idleMinutes) { 5 -> 10; 10 -> 20; 20 -> 30; else -> 5 }
                                        }
                                        Action(words("重新載入", "重新載入", "重新加载"), row(2)) { refresh(); close() }
                                        Action(words("更新頻道") + "    " + if (channel == TvUpdateChannel.Stable)
                                            words("正式版") else words("搶先版"), row(3)) { updates.setChannel(channel.toggled()) }
                                        Action((if (checking) words("正在檢查…") else words("檢查更新")) +
                                            "    " + BuildConfig.VERSION_NAME, row(4)) { if (!checking) check() }
                                    }
                                    Section.Star, Section.Apps, Section.Feedback -> Unit
                                }
                                if (page != null) Action(words("返回設定", cn = "返回设置"), row(if (page == Section.Playback) 7 else 5).height(SettingHeight), Icons.AutoMirrored.Rounded.ArrowBack,
                                    compact = true, onClick = back)
                            }
                            TakeFocus(first)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsTransition(
    feature: Section?, pivot: TransformOrigin, closing: Boolean, back: () -> Unit,
    hideStar: () -> Unit, groups: @Composable () -> Unit
) {
    val enterMs = motion(330)
    val exitMs = motion(235)
    AnimatedContent(targetState = feature, label = "settings page", modifier = Modifier.fillMaxSize()
        .onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown) TvSession.interact()
            closing
        }.onKeyEvent {
            // A time selector consumes Left before the panel handles it as Back.
            if ((it.key == Key.DirectionLeft && feature == null) || it.key == Key.Escape) {
                if (it.type == KeyEventType.KeyDown && it.nativeKeyEvent.repeatCount == 0) back()
                true
            } else false
        }, transitionSpec = {
            val expand = scaleIn(tween(enterMs, easing = FastOutSlowInEasing), .55f, pivot)
            val shrink = scaleOut(tween(exitMs), .65f, pivot)
            if (targetState != null) (expand + fadeIn(tween(exitMs))) togetherWith fadeOut(tween(exitMs))
            else fadeIn(tween(exitMs)) togetherWith (shrink + fadeOut(tween(exitMs)))
        }) { visible ->
        when (visible) {
            Section.Star -> StarFromSettings(back, hideStar)
            Section.Apps -> FitWelcomeType(1.12f) { AppLinksScreen(back) }
            Section.Feedback -> FitWelcomeType(1.24f) { FeedbackScreen(back) }
            else -> groups()
        }
    }
}

@Composable private fun GroupButton(section: Section, account: AulamaAccount?, modifier: Modifier, enter: (TransformOrigin) -> Unit) {
    var origin by remember { mutableStateOf(TransformOrigin.Center) }
    var focused by remember { mutableStateOf(false) }
    val highlight by animateFloatAsState(if (focused) 1f else 0f, tween(motion(125)), label = "setting focus")
    val star = section == Section.Star
    val text = lerp(if (star) Gold else Color.White, Ink, highlight)
    val icon = if (star) text else lerp(section.accent, lerp(Ink, section.accent, .41f), highlight)
    val bg = if (star) lerp(Color(0x80482e07), Gold, highlight) else Color.White.copy(alpha = highlight)
    Row(modifier.height(SettingHeight).onGloballyPositioned {
        val center = it.boundsInRoot().center
        val root = it.findRootCoordinates().size
        if (root.width > 0 && root.height > 0) origin = TransformOrigin(center.x / root.width, center.y / root.height)
    }.clip(CircleShape).background(bg).onFocusChanged { focused = it.isFocused }
        .clickable(remember { MutableInteractionSource() }, null, role = Role.Button) { enter(origin) }
        .padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(section.icon, null, Modifier.size(20.dp), tint = icon)
        Text(section.label(), Modifier.weight(1f), color = text, fontSize = 16.sp, fontWeight = FontWeight.Black,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (section == Section.Account) Text(account?.name ?: words("訪客", cn = "访客"), Modifier.widthIn(max = 114.dp),
            color = text.copy(.75f), fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
        val bounds = androidx.compose.ui.geometry.lerp(Rect(origin, avatarRadius.toPx()), Rect(Offset.Zero, size), t)
        val radius = androidx.compose.ui.util.lerp(avatarRadius.toPx(), outerRadius, t)
        path.reset()
        path.addRoundRect(RoundRect(bounds, CornerRadius(radius)))
        drawPath(path, brush, alpha = (t * 4f).coerceAtMost(1f))
        drawPath(path, Color.White.copy(.15f * t), style = edge)
        clipPath(path) { this@onDrawWithContent.drawContent() }
    }
}

@Composable
private fun SettingSwitch(
    label: String, checked: Boolean, modifier: Modifier,
    icon: ImageVector? = null, description: String? = null, change: (Boolean) -> Unit
) {
    var focused by remember { mutableStateOf(false) }
    val slide = animateFloatAsState(if (checked) 1f else 0f, tween(motion(155)), label = "switch")
    Row(modifier.height(40.dp).clip(CircleShape)
        .background(if (focused) Color.White else Color.White.copy(.09f))
        .onFocusChanged { focused = it.isFocused }
        .toggleable(value = checked, interactionSource = remember { MutableInteractionSource() },
            indication = null, role = Role.Switch, onValueChange = change)
        .padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            Text(localizedText(label), Modifier.weight(1f, fill = false), color = if (focused) Ink else Color.White,
                fontSize = 15.sp, fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (icon != null) Icon(icon, description, Modifier.size(19.dp), tint = if (focused) Ink else Color.White)
        }
        Canvas(Modifier.size(36.dp, 20.dp)) {
            val p = slide.value
            val radius = size.height / 2f
            drawRoundRect(lerp(Color(0xffe4445c), Color(0xff0aa56d), p), cornerRadius = CornerRadius(radius))
            drawCircle(Color.White, radius - 2.5.dp.toPx(), Offset(radius + (size.width - size.height) * p, radius))
        }
    }
}

@Composable
private fun TimingSetting(label: String, timer: PreviewTimer, prefs: TvPreviewPreferences, modifier: Modifier) {
    val setting = prefs.timing(timer)
    val ms by setting.collectAsState()
    var focused by remember { mutableStateOf(false) }
    val highlight by animateFloatAsState(if (focused) 1f else 0f, tween(motion(125)), label = "time focus")
    val text = lerp(Color.White, Ink, highlight)
    val accent = lerp(Color(0xffff9bb4), Color(0xffa52250), highlight)
    val seconds = "${ms / 1000} 秒"
    fun step(count: Int) {
        // Read the latest value even when the remote repeats faster than the next frame.
        prefs.setTiming(timer, timer.adjust(setting.value, count))
    }
    Row(modifier.height(40.dp).clip(CircleShape)
        .background(lerp(Color.White.copy(.09f), Color.White, highlight))
        .onFocusChanged { focused = it.isFocused }
        .onPreviewKeyEvent {
            val direction = when (it.key) {
                Key.DirectionLeft -> -1
                Key.DirectionRight -> 1
                else -> return@onPreviewKeyEvent false
            }
            if (it.type == KeyEventType.KeyDown) {
                step(direction * if (it.nativeKeyEvent.repeatCount >= 8) 2 else 1)
            }
            true
        }
        .semantics(mergeDescendants = true) {
            val values = timer.values
            stateDescription = seconds
            progressBarRangeInfo = ProgressBarRangeInfo(ms / 1000f, values.first / 1000f..values.last / 1000f,
                ((values.last - values.first) / values.step).toInt() - 1)
            setProgress { target ->
                val next = timer.adjust(values.first, ((target * 1000 - values.first) / values.step).roundToInt())
                val changed = next != setting.value
                prefs.setTiming(timer, next)
                changed
            }
        }
        .clickable(remember { MutableInteractionSource() }, null) { step(1) }
        .padding(start = 16.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = text, fontSize = 15.sp, fontWeight = FontWeight.Black, maxLines = 1)
        @Composable fun arrow(icon: ImageVector, direction: Int, enabled: Boolean) {
            Box(Modifier.size(36.dp, 40.dp).focusProperties { canFocus = false }
                .clickable(remember { MutableInteractionSource() }, null) { step(direction) },
                contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(20.dp), tint = accent.copy(alpha = if (enabled) 1f else .22f))
            }
        }
        arrow(Icons.Rounded.ChevronLeft, -1, ms > timer.values.first)
        Box(Modifier.width(64.dp), contentAlignment = Alignment.Center) {
            Text(seconds, color = text, fontSize = 15.sp, fontWeight = FontWeight.Black, maxLines = 1)
        }
        arrow(Icons.Rounded.ChevronRight, 1, ms < timer.values.last)
    }
}

@Composable internal fun CommentChoices(
    first: FocusRequester, changed: () -> Unit = {}, row: (Int) -> Modifier = { Modifier.fillMaxWidth() }
) {
    SettingSwitch(words("顯示彈幕", cn = "显示弹幕"), TvOptions.comments, row(1).focusRequester(first)) {
        TvOptions.comments = it; changed()
    }
    Action(words("彈幕字體") + "    ${TvOptions.size}", row(2)) {
        TvOptions.size = when (TvOptions.size) { 14 -> 18; 18 -> 22; else -> 14 }; changed()
    }
    Action(words("不透明度") + "    ${TvOptions.opacity}%", row(3)) {
        TvOptions.opacity = when (TvOptions.opacity) { 60 -> 85; 85 -> 100; else -> 60 }; changed()
    }
    Action(words("彈幕行數") + "    ${TvOptions.lanes}", row(4)) {
        TvOptions.lanes = when (TvOptions.lanes) { 3 -> 5; 5 -> 8; else -> 3 }; changed()
    }
}
