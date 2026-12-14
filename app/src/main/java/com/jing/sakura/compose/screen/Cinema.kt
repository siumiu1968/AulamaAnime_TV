@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
package com.jing.sakura.compose.screen

import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import com.jing.sakura.R
import com.jing.sakura.TvOptions
import com.jing.sakura.TvSession
import com.jing.sakura.compose.common.LocalTvLanguage
import com.jing.sakura.compose.common.TvLanguage
import com.jing.sakura.compose.common.localizedText
import com.jing.sakura.compose.common.rememberPosterImageRequest
import com.jing.sakura.compose.common.rememberReducedMotion
import com.jing.sakura.data.*
import com.jing.sakura.detail.DetailActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

import com.jing.sakura.compose.common.HeroPreviewPlayer
import com.jing.sakura.compose.common.TvPreviewPreferences
import com.jing.sakura.home.HeroPreviewState

internal val Ink = Color(0xff09090d)
internal val Fog = Color(0xffc2c2cb)
internal val Rose = Color(0xffff5178)
internal val Tile = Color(0xff24242b)
internal val Margin = 44.dp

@Composable internal fun words(standard: String, hk: String = standard, cn: String? = null): String =
    when (LocalTvLanguage.current) {
        TvLanguage.Cantonese -> hk
        TvLanguage.Simplified -> cn ?: localizedText(standard)
        TvLanguage.Traditional -> standard
    }

@Composable internal fun motion(time: Int = 170) =
    if (TvOptions.simpleMotion || rememberReducedMotion()) 0 else time

@Composable internal fun interactive(): Boolean {
    val awake by TvSession.awake.collectAsState()
    val top by TvSession.foreground.collectAsState()
    return awake && top === LocalContext.current
}

@Composable internal fun Logo(width: Int = 91) {
    val logo = painterResource(R.drawable.aulama_anime_wordmark)
    Image(logo, "Aulama Anime", Modifier.width(width.dp).aspectRatio(logo.intrinsicSize.width / logo.intrinsicSize.height))
}

@Composable internal fun Heading(value: String, size: Int = 26, modifier: Modifier = Modifier, scroll: Boolean = false, color: Color = Color.White) {
    val animate = scroll && motion() > 0 && interactive()
    Text(localizedText(value), modifier.then(if (animate) Modifier.basicMarquee(initialDelayMillis = 1300, velocity = 31.dp) else Modifier),
        color = color, fontSize = size.sp, fontWeight = FontWeight.Black, lineHeight = (size * 1.25).sp,
        maxLines = 1, overflow = if (animate) TextOverflow.Clip else TextOverflow.Ellipsis)
}

@Composable internal fun Caption(value: String, modifier: Modifier = Modifier, lines: Int = 1, size: Int = 14, color: Color = Fog) {
    Text(localizedText(value), modifier, color = color, fontSize = size.sp, lineHeight = (size * 1.5).sp,
        maxLines = lines, overflow = TextOverflow.Ellipsis)
}

@Composable internal fun TakeFocus(target: FocusRequester, token: Any? = Unit) {
    LaunchedEffect(token) {
        withFrameNanos { }
        runCatching { target.requestFocus() }
    }
}

internal val InPanel = staticCompositionLocalOf { false }

@Composable internal fun Action(
    label: String, modifier: Modifier = Modifier, icon: ImageVector? = null,
    selected: Boolean = false, compact: Boolean = false, onFocus: () -> Unit = {}, onClick: () -> Unit
) {
    var focus by remember { mutableStateOf(false) }
    val progress by animateFloatAsState(if (focus) 1f else 0f, tween(motion(105)), label = "focus")
    val shape = RoundedCornerShape(50)
    val fg = if (focus) Ink else if (selected) Rose else Color.White
    Row(modifier.onFocusChanged { focus = it.isFocused; if (focus) onFocus() }
        .graphicsLayer { scaleX = 1f + .035f * progress; scaleY = scaleX }
        .clip(shape).background(if (focus) Color.White else if (compact && icon in listOf(Icons.Rounded.Search, Icons.Rounded.Settings)) Color.Black.copy(.29f) else if (compact) Color.Transparent else if (InPanel.current) Color.White.copy(.09f) else Color(0xe62c2c32))
        .clickable(remember { MutableInteractionSource() }, null, role = Role.Button, onClick = onClick)
        .height(if (compact) 34.dp else 40.dp).padding(horizontal = if (compact) 12.dp else 17.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (icon != null) Icon(icon, null, Modifier.size(19.dp).padding(end = 2.dp), tint = fg)
        if (icon != null) Spacer(Modifier.width(5.dp))
        Text(localizedText(label), color = fg, fontSize = if (compact) 14.sp else 15.sp,
            fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable internal fun Frame(
    modifier: Modifier = Modifier, onFocus: () -> Unit, onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null, corner: Int = 50, content: @Composable BoxScope.(Boolean) -> Unit
) {
    var focus by remember { mutableStateOf(false) }
    val pop by animateFloatAsState(if (focus) 1f else 0f, tween(motion(125)), label = "poster")
    val shape = RoundedCornerShape(corner)
    Box(modifier.onFocusChanged { focus = it.isFocused; if (focus) onFocus() }
        .graphicsLayer { scaleX = 1 + pop * .045f; scaleY = scaleX }
        .clip(shape).background(Tile)
        .border(if (focus) 2.5.dp else 0.dp, if (focus) Color.White else Color.Transparent, shape)
        .combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
            onLongClick = onLongClick, onClick = onClick)) { content(focus) }
}

@Composable internal fun Poster(
    anime: AnimeData, modifier: Modifier = Modifier, badge: String = anime.newEpisodeBadge,
    onFocus: () -> Unit = {}, onLongClick: (() -> Unit)? = null, onClick: () -> Unit
) {
    Frame(modifier, onFocus, onClick, onLongClick, corner = 11) { focused ->
        AsyncImage(rememberPosterImageRequest(anime.imageUrl, 320, 468), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.48f to Color.Transparent, 1f to Color.Black.copy(.92f))))
        if (badge.isNotBlank()) Text(localizedText(badge), Modifier.padding(11.dp).background(Color(0xffbf1646), RoundedCornerShape(50))
            .padding(horizontal = 6.dp, vertical = 2.dp), fontSize = 10.sp, color = Color.White, maxLines = 1)
        Heading(anime.title, 13, Modifier.align(Alignment.BottomStart).padding(horizontal = 9.dp, vertical = 10.dp).fillMaxWidth(), focused)
    }
}

@Composable internal fun CinematicArt(
    url: String, modifier: Modifier = Modifier, preview: HeroPreviewState? = null, titleId: String = "",
    onPreviewVisible: (Boolean) -> Unit = {}
) {
    val reduced = motion(285)
    Box(modifier.background(Ink)) {
        Crossfade(url, Modifier.fillMaxSize(), animationSpec = tween(reduced), label = "hero") { image ->
            var viewport by remember { mutableStateOf(IntSize.Zero) }
            Box(Modifier.fillMaxSize().onSizeChanged { viewport = it }, contentAlignment = Alignment.CenterEnd) {
                if (image.isNotBlank()) {
                    val density = LocalDensity.current
                    val request = rememberPosterImageRequest(image, if (TvOptions.constrained) 720 else 1100, 1580)
                    val model = remember(request) { request.newBuilder().allowHardware(false).build() }
                    var source by remember(image) { mutableStateOf<android.graphics.Bitmap?>(null) }
                    val width = with(density) {
                        ((source?.width ?: 1100) * 1.45f).toDp().coerceIn(320.dp, 532.dp)
                    }
                    AsyncImage(model, null, Modifier.width(width).fillMaxHeight(), alignment = Alignment.TopCenter,
                        contentScale = ContentScale.Crop, onSuccess = {
                            source = (it.result.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                        })
                    var blend by remember(image, viewport) { mutableStateOf<ImageBitmap?>(null) }
                    val pixels = with(density) { width.roundToPx() }
                    LaunchedEffect(source, viewport, pixels) {
                        val bitmap = source ?: return@LaunchedEffect
                        if (viewport.width > 0 && viewport.height > 0) {
                            blend = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                                runCatching { coverBlend(bitmap, viewport, pixels) }.getOrNull()
                            }
                        }
                    }
                    val layer = blend
                    if (layer != null) Image(layer, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                    else Box(Modifier.width(width).fillMaxHeight().background(Brush.horizontalGradient(
                        0f to Ink, .10f to Ink.copy(.58f), .19f to Ink.copy(.19f), .29f to Color.Transparent)))
                }
            }
        }
        val spec = (preview as? HeroPreviewState.Ready)?.spec
        if (spec != null && spec.navigateToPlayerArg.animeId == titleId && interactive()) {
            var ready by remember(spec.key) { mutableStateOf(false) }
            val notify by rememberUpdatedState(onPreviewVisible)
            DisposableEffect(spec.key, ready) {
                val shown = ready
                if (shown) notify(true)
                onDispose { if (shown) notify(false) }
            }
            val alpha by animateFloatAsState(if (ready) 1f else 0f, tween(reduced), label = "preview")
            Box(Modifier.fillMaxSize().graphicsLayer { this.alpha = alpha }) {
                HeroPreviewPlayer(spec = spec, modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight().fillMaxWidth(.68f),
                    volume = { if (TvOptions.muted) 0f else alpha }, onReady = { ready = true },
                    onError = { ready = false }, onEnded = { ready = false })
                Box(Modifier.fillMaxSize().background(Brush.horizontalGradient(
                    .32f to Ink, .43f to Ink.copy(.79f), .57f to Ink.copy(.13f), .66f to Color.Transparent)))
            }
        }
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Ink.copy(.15f), .18f to Color.Transparent, .70f to Color.Transparent, 1f to Ink)))
    }
}

@Composable internal fun PreviewRequest(item: AnimeData?, prepare: (AnimeData) -> Unit, cancel: () -> Unit,
                                        waitMs: Long = if (TvOptions.constrained) 1800L else 1050L) {
    val pref = TvPreviewPreferences.get(LocalContext.current)
    val enabled by pref.previewEnabled.collectAsState()
    val active = interactive() && enabled && item != null
    LaunchedEffect(item?.id, item?.sourceId, active) {
        if (!active || item == null) return@LaunchedEffect
        delay(waitMs)
        try {
            prepare(item)
            delay(60_000)
        } finally { cancel() }
    }
}

@Composable internal fun HeroText(anime: AnimeData, description: String, modifier: Modifier, footer: @Composable () -> Unit = {}) {
    Column(modifier, verticalArrangement = Arrangement.Center) {
        val title = anime.title
        val accent = artworkColor(anime.imageUrl)
        val meta = remember(anime) { buildHeroMetadata(anime.year, anime.currentEpisode, anime.tags) }
        if (meta.isNotEmpty()) Caption(meta.joinToString("    "), size = 14, color = Fog)
        Spacer(Modifier.height(8.dp))
        Heading(title, if (title.length > 14) 29 else 36, Modifier.fillMaxWidth(), true, accent)
        Spacer(Modifier.height(9.dp))
        Caption(description.ifBlank { anime.tags }.replace('\n',' '), Modifier.fillMaxWidth(.89f), lines = 3)
        footer()
    }
}

@Composable internal fun artworkColor(url: String): Color {
    val base = com.jing.sakura.compose.common.rememberArtworkAccent(url, interactive())
    return if (base.luminance() < .29f) androidx.compose.ui.graphics.lerp(base,Color.White,.30f) else base
}

@Composable private fun Aurora() {
    val moving = interactive() && motion() > 0
    val phase = remember { Animatable(0f) }
    LaunchedEffect(moving) {
        if (moving) {
            phase.snapTo(0f)
            phase.animateTo(1f, infiniteRepeatable(tween(3200, easing = LinearEasing)))
        }
    }
    val bands = remember {
        listOf(Color(0xff00d5d9),Color(0xff6465ff),Color(0xffe645aa)).map {
            Brush.radialGradient(listOf(it.copy(.50f),it.copy(.22f),Color.Transparent),
                center = androidx.compose.ui.geometry.Offset.Zero,radius = 1f)
        }
    }
    Box(Modifier.fillMaxSize().drawBehind {
        // Two successive, overlapping sweeps. A band wraps off-screen, never reversing.
        val time = if (moving) phase.value else .27f
        for (pass in -1..1) for (i in bands.indices) {
            val t = (time + pass - .27f) * .77f
            val x = size.width * (.50f + 1.46f*t + (i-1)*.22f)
            val y = size.height * (.50f + 1.46f*t - (i-1)*.12f)
            val strength = (1f - kotlin.math.abs(t)*1.6f).coerceIn(0f,1f)
            if (strength <= 0f) continue
            drawContext.canvas.save()
            drawContext.canvas.translate(x, y)
            drawContext.canvas.rotate(-22f)
            drawContext.canvas.scale(size.width*.55f, size.height*(.32f+.06f*strength))
            drawCircle(bands[i], 1f, androidx.compose.ui.geometry.Offset.Zero, alpha = strength)
            drawContext.canvas.restore()
        }
    })
}

@Composable internal fun ProgressScreen(error: Boolean = false, retry: () -> Unit = {}) {
    Box(Modifier.fillMaxSize().background(Ink), contentAlignment = Alignment.Center) {
        if (error) {
            val focus = remember { FocusRequester() }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Heading(words("無法載入", "載入唔到"), 22)
                Spacer(Modifier.height(16.dp))
                Action(words("重新嘗試","再試一次"), Modifier.focusRequester(focus), Icons.Rounded.Refresh, onClick = retry)
            }
            TakeFocus(focus)
        } else {
            Aurora()
            Logo(221)
        }
    }
}

@Composable internal fun Panel(title: String, close: () -> Unit, overVideo: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        ClearVideoDim()
        val reveal = remember { Animatable(0f) }
        val duration = motion(190)
        LaunchedEffect(Unit) { reveal.animateTo(1f, tween(duration, easing = LinearOutSlowInEasing)) }
        Box(Modifier.fillMaxSize().background(if (overVideo) Color.Transparent else Color.Black.copy(.12f)).focusProperties { canFocus = false }.clickable(remember { MutableInteractionSource() }, null, onClick = close))
        Box(Modifier.fillMaxSize().onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown) TvSession.interact()
            false
        }, contentAlignment = Alignment.CenterEnd) {
            Column(Modifier.padding(end = 24.dp, top = 18.dp, bottom = 18.dp)
                .width(if (overVideo) 250.dp else 310.dp).graphicsLayer {
                alpha = reveal.value
                translationX = size.width * .2f * (1f - reveal.value)
            }.floatingPanel().padding(horizontal = 19.dp, vertical = 20.dp)
                .verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Heading(title, 21, Modifier.padding(start = 7.dp))
                Spacer(Modifier.height(2.dp))
                CompositionLocalProvider(InPanel provides true, content = { content() })
            }
        }
    }
}
internal fun buildHeroMetadata(
    year: String,
    currentEpisode: String,
    tags: String
): List<String> = buildList {
    normalizeHeroYear(year)?.let(::add)
    normalizeHeroFormat(tags)?.let(::add)
    normalizeHeroEpisode(currentEpisode)?.let(::add)
}

private fun AnimeData.withHeroFormat(format: String): AnimeData {
    if (normalizeHeroFormat(tags) != null) return this
    val enrichedTags = listOf(tags.trim(), format)
        .filter(String::isNotBlank)
        .joinToString("、")
    return copy(tags = enrichedTags)
}

private fun normalizeHeroYear(value: String): String? = value
    .trim()
    .takeIf { HERO_YEAR_PATTERN.matches(it) }

private fun normalizeHeroFormat(value: String): String? {
    val tokens = value
        .split('、', ',', '，', '/', '|', '·', '•', ' ')
        .map(String::trim)
        .filter(String::isNotBlank)
    return tokens.firstNotNullOfOrNull { token ->
        when (token.uppercase()) {
            "TV", "TV動畫", "電視動畫" -> "TV"
            "OVA" -> "OVA"
            "ONA" -> "ONA"
            "OAD" -> "OAD"
            "SP", "特別篇", "特别篇" -> "特別篇"
            "MOVIE", "電影", "电影", "劇場版", "剧场版" -> "劇場版"
            else -> null
        }
    }
}

private fun normalizeHeroEpisode(value: String): String? {
    val normalized = value.trim()
    if (normalized.isBlank()) return null
    if (normalized.contains("完結") || normalized.contains("完结")) return "已完結"
    if (normalized == "連載中" || normalized == "连载中") return "連載中"

    val compact = normalized.substringBefore('|').substringBefore('｜').trim()
    HERO_TOTAL_EPISODE_PATTERN.matchEntire(compact)?.groupValues?.getOrNull(1)?.let { number ->
        return "全${number}集"
    }
    HERO_EPISODE_PATTERN.find(compact)?.groupValues?.getOrNull(1)?.let { number ->
        return "第${number}集"
    }
    return null
}

private val HERO_YEAR_PATTERN = Regex("^(?:19|20)\\d{2}$")
private val HERO_TOTAL_EPISODE_PATTERN = Regex("^全\\s*(\\d{1,4})\\s*(?:集|話|话)$")
private val HERO_EPISODE_PATTERN = Regex(
    "^(?:更新至\\s*)?(?:第\\s*)?(\\d{1,4})(?:\\s*(?:集|話|话))?$"
)

internal fun Modifier.floatingPanel(): Modifier {
    val shape = RoundedCornerShape(26.dp)
    return clip(shape).background(Brush.linearGradient(listOf(Color(0xb21a1c29), Color(0xc00a0a12))))
        .border(1.dp, Color.White.copy(.16f), shape)
}
