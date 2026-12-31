@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)
package com.jing.sakura.compose.screen

import android.app.Activity
import android.content.ContextWrapper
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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import com.jing.sakura.compose.theme.TvDialog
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

import com.jing.sakura.compose.common.AutoMarqueeText
import com.jing.sakura.compose.common.PosterRatingBadge
import com.jing.sakura.compose.common.PosterShape
import com.jing.sakura.compose.common.posterCorners
import com.jing.sakura.compose.common.selectionRing
import com.jing.sakura.compose.common.NewEpisodeBadge
import com.jing.sakura.compose.common.PreviewLegibilityScrim
import com.jing.sakura.compose.common.RetainedHeroPreview
import com.jing.sakura.compose.common.rememberPreviewReveal
import com.jing.sakura.compose.common.TvPreviewPreferences
import com.jing.sakura.home.HeroPreviewState
import com.jing.sakura.home.PreviewTimer
import com.jing.sakura.home.loopingMarqueeVelocityDp
import com.jing.sakura.home.resolveArtworkTitleSizeSp
import com.jing.sakura.home.runPreviewFocusDwell
import com.jing.sakura.player.PlaybackActivity
import kotlinx.coroutines.awaitCancellation

internal val Ink = Color(0xff09090d)
internal val Fog = Color(0xffc2c2cb)
internal val Rose = Color(0xffff5178)
internal val Tile = Color(0xff24242b)
private val CompletedGreen = Color(0xff69edaa)
internal val Margin = 44.dp
internal const val LoadingLogoWidth = 246

@Composable internal fun words(standard: String, hk: String = standard, cn: String? = null, en: String): String =
    when (LocalTvLanguage.current) {
        TvLanguage.Cantonese -> hk
        TvLanguage.Simplified -> cn ?: localizedText(standard)
        TvLanguage.Traditional -> standard
        TvLanguage.English -> en
    }

@Composable internal fun motion(time: Int = 170): Int {
    val systemReduced = rememberReducedMotion()
    return if (TvOptions.simpleMotion || systemReduced) 0 else time
}

@Composable internal fun interactive(): Boolean {
    val awake by TvSession.awake.collectAsState()
    val top by TvSession.foreground.collectAsState()
    // Android wraps a dialog's activity in a themed context.
    val window = LocalContext.current
    val owner = remember(window) {
        var context = window
        while (context is ContextWrapper && context !is Activity) context = context.baseContext
        context
    }
    return awake && top === owner
}

@Composable internal fun Logo(width: Int = 91) {
    val logo = painterResource(R.drawable.aulama_anime_wordmark)
    Image(logo, "Aulama Anime", Modifier.width(width.dp).aspectRatio(logo.intrinsicSize.width / logo.intrinsicSize.height))
}

private val PageAurora = Brush.horizontalGradient(
    listOf(Color(0xff67efff), Color(0xff92baff), Color(0xffc7a1ff), Color(0xffff91cd))
)

@Composable internal fun PageTitle(value: String, size: Int = 30, modifier: Modifier = Modifier) {
    Text(localizedText(value), modifier.semantics { heading() },
        style = LocalTextStyle.current.copy(brush = PageAurora, fontSize = size.sp,
            fontWeight = FontWeight.Black, lineHeight = (size * 1.25).sp),
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable internal fun Heading(value: String, size: Int = 26, modifier: Modifier = Modifier, scroll: Boolean = false, color: Color = Color.White, velocity: Dp = 24.dp) {
    val motionMs = motion()
    val isInteractive = interactive()
    val animate = scroll && motionMs > 0 && isInteractive
    val style = LocalTextStyle.current.copy(fontSize = size.sp, fontWeight = FontWeight.Black, lineHeight = (size * 1.25).sp)
    if (animate) AutoMarqueeText(localizedText(value), modifier, color, style, velocity = velocity)
    else Text(localizedText(value), modifier, color = color, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable internal fun Caption(value: String, modifier: Modifier = Modifier, lines: Int = 1, size: Int = 14, color: Color = Fog) {
    Text(localizedText(value), modifier, color = color, fontSize = size.sp, lineHeight = (size * 1.5).sp,
        maxLines = lines, overflow = TextOverflow.Ellipsis)
}

@Composable internal fun EpisodeCaption(value: String, modifier: Modifier = Modifier, size: Int = 14, color: Color = Fog) {
    val language = LocalTvLanguage.current
    val text = if (language == TvLanguage.English && value.trim() == "劇場版") "Movie" else localizedText(value)
    val completed = localizedText("已完結")
    val label = remember(text, completed) {
        buildAnnotatedString {
            append(text)
            text.findAnyOf(listOf(completed, "已完結", "已完结"))?.let { (start, match) ->
                addStyle(SpanStyle(color = CompletedGreen), start, start + match.length)
            }
        }
    }
    Text(label, modifier, color = color, fontSize = size.sp, lineHeight = (size * 1.5).sp,
        maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    selected: Boolean = false, compact: Boolean = false, onFocus: () -> Unit = {},
    opacity: Float = 1f, labelModifier: Modifier = Modifier, idleColor: Color? = null,
    showCheck: Boolean = false, iconModifier: Modifier = Modifier, destructive: Boolean = false,
    selectedColor: Color = Rose,
    styleLabel: ((text: String, onLightBackground: Boolean) -> AnnotatedString)? = null,
    onClick: () -> Unit
) {
    var focus by remember { mutableStateOf(false) }
    val track = if (compact) LocalPillTrack.current else null
    val settingsTrack = if (track == null) LocalSettingsFocusTrack.current else null
    val large = track?.large == true
    val progress by animateFloatAsState(if (focus && track == null) 1f else 0f,
        tween(motion(145), easing = FastOutSlowInEasing), label = "focus")
    val shape = RoundedCornerShape(50)
    val coral = Color(0xffff8585)
    val idleFg = when {
        destructive -> coral
        selected -> selectedColor
        else -> Color.White
    }
    val fg = if (settingsTrack != null) lerp(idleFg, Ink, progress) else when {
        progress > .46f -> Ink
        destructive -> coral
        selected -> selectedColor
        else -> Color.White
    }
    val idle = idleColor ?: when {
        destructive -> coral.copy(alpha = .13f)
        compact -> Color.Transparent
        InPanel.current -> Color.White.copy(.09f)
        else -> Color(0xe62c2c32)
    }
    val scaleOnFocus = track == null && settingsTrack == null && (!compact || !InPanel.current)
    val origin = LocalCardOrigin.current
    val button = remember { CardOrigin() }
    val trackedModifier = if (settingsTrack != null) {
        modifier.onGloballyPositioned { button.bounds = it.boundsInWindow() }
            .onFocusChanged {
                focus = it.isFocused
                if (focus) {
                    if (destructive) {
                        settingsTrack.active?.gradient = PillGradient(coral, coral)
                    }
                    onFocus()
                }
            }
    } else {
        modifier.onGloballyPositioned { button.bounds = it.boundsInWindow() }.trackPill(track) {
            focus = it
            if (focus) onFocus()
        }
    }
    val bgColor = if (settingsTrack != null) {
        idle.copy(alpha = idle.alpha * (1f - progress))
    } else {
        lerp(idle, if (destructive) coral else Color.White, progress)
    }
    Row(trackedModifier
        .graphicsLayer {
            // Fade the whole pill in its scaled layer so the ends stay inside the fade bounds.
            alpha = opacity
            scaleX = if (scaleOnFocus) 1f + .035f * progress else 1f
            scaleY = scaleX
        }
        .background(bgColor, shape)
        .clickable(remember { MutableInteractionSource() }, null, role = Role.Button) { origin?.activate(button.bounds); onClick() }
        .height(if (compact && !large) 34.dp else 40.dp)
        .padding(horizontal = if (large) 15.dp else if (compact) 12.dp else 17.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
        if (icon != null) Icon(icon, null, iconModifier.size(if (large) 22.dp else 19.dp).padding(end = 2.dp), tint = fg)
        if (icon != null) Spacer(Modifier.width(5.dp))
        val translated = localizedText(label)
        val text = remember(translated, styleLabel, styleLabel != null && fg == Ink) {
            styleLabel?.invoke(translated, fg == Ink) ?: AnnotatedString(translated)
        }
        if (showCheck) {
            Box(Modifier.fillMaxWidth().semantics { this.selected = selected }, contentAlignment = Alignment.Center) {
                if (selected) Icon(Icons.Rounded.Check, null, Modifier.align(Alignment.CenterStart).size(19.dp), tint = fg)
                Text(text, labelModifier.padding(horizontal = 22.dp), color = fg, fontSize = 15.sp,
                    fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        } else {
            Text(text, labelModifier, color = fg, fontSize = if (large) 17.sp else if (compact) 14.sp else 15.sp,
                fontWeight = FontWeight.Black, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable internal fun Frame(
    modifier: Modifier = Modifier, onFocus: () -> Unit, onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null, shape: RoundedCornerShape = RoundedCornerShape(50),
    accentUrl: String? = null, content: @Composable BoxScope.(Boolean) -> Unit
) {
    var focus by remember { mutableStateOf(false) }
    val pop by animateFloatAsState(if (focus) 1f else 0f, tween(motion(125)), label = "poster")
    val origin = LocalCardOrigin.current
    val button = remember { CardOrigin() }
    val target = if (onLongClick != null) modifier.onGloballyPositioned { button.bounds = it.boundsInWindow() } else modifier
    val border = when {
        !focus -> Modifier
        accentUrl != null -> Modifier.selectionRing(artworkColorState(accentUrl), shape)
        else -> Modifier.border(2.5.dp, Color.White, shape)
    }
    Box(target.onFocusChanged { focus = it.isFocused; if (focus) onFocus() }
        // Keep focus geometry independent of the animated image bounds.
        .combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
            onLongClick = onLongClick?.let { run -> { origin?.activate(button.bounds); run() } }, onClick = onClick)
        .graphicsLayer { scaleX = 1 + pop * .045f; scaleY = scaleX }
        .then(border)
        .then(if (shape == PosterShape) Modifier.posterCorners() else Modifier.clip(shape))
        .background(Tile)) { content(focus) }
}

@Composable internal fun Poster(
    anime: AnimeData, modifier: Modifier = Modifier, badge: String = anime.newEpisodeBadge,
    onFocus: () -> Unit = {}, onLongClick: (() -> Unit)? = null, marquee: Boolean = false,
    showYear: Boolean = false, fadeOnLoad: Boolean = false, onClick: () -> Unit
) {
    Frame(modifier, onFocus, onClick, onLongClick, shape = PosterShape, accentUrl = anime.imageUrl) { focused ->
        val request = rememberPosterImageRequest(anime.imageUrl, 320, 468,
            fadeMs = if (fadeOnLoad) 0 else motion(180), posterAlternates = anime.posterAlternates)
        var waiting by remember(request) { mutableStateOf(anime.imageUrl.isNotBlank()) }
        // Coil skips its crossfade for memory hits. Reveal just the artwork, keeping
        // the title and focus ring usable while a slower image is still loading.
        val image = if (fadeOnLoad) key(request) {
            val opacity = animateFloatAsState(if (waiting) 0f else 1f,
                tween(motion(280), easing = LinearOutSlowInEasing), label = "poster artwork")
            Modifier.graphicsLayer { alpha = opacity.value }
        } else Modifier
        AsyncImage(request, null, Modifier.fillMaxSize().then(image), contentScale = ContentScale.Crop,
            onSuccess = { waiting = false }, onError = { waiting = false })
        if (waiting && !fadeOnLoad) LoadingArtwork(Modifier.align(Alignment.Center).size(78.dp, 38.dp))
        val posterLabel = anime.scheduledLabel ?: anime.currentEpisode
        val status = remember(posterLabel, anime.year, showYear) {
            val episode = posterStatus(posterLabel)
            if (showYear) listOfNotNull(normalizeHeroYear(anime.year), episode.takeIf(String::isNotBlank))
                .joinToString(" · ") else episode
        }
        val hasSubtitle = badge.isNotBlank() || status.isNotBlank()
        val shade = remember(hasSubtitle) {
            Brush.verticalGradient((if (hasSubtitle) .41f else .55f) to Color.Transparent,
                .88f to Color.Black.copy(.77f), 1f to Color.Black.copy(.94f))
        }
        Box(Modifier.fillMaxSize().background(shade))
        PosterRatingBadge(anime.rating, Modifier.align(Alignment.TopStart).padding(8.dp))
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(horizontal = 9.dp, vertical = 9.dp)) {
            val cardVelocity = if (LocalTvLanguage.current == TvLanguage.English) 38.dp else 24.dp
            Heading(anime.englishEntry()?.title ?: anime.title, 13, Modifier.fillMaxWidth(), focused || marquee, velocity = cardVelocity)
            if (badge.isNotBlank()) {
                NewEpisodeBadge(badge, Modifier.padding(top = 3.dp))
            } else if (status.isNotEmpty()) {
                EpisodeCaption(status, Modifier.padding(top = 1.dp), size = 11, color = Color.White.copy(.86f))
            }
        }
    }
}

// Avoid flashing the loading indicator for images already on disk.
@Composable
private fun LoadingArtwork(modifier: Modifier) {
    var visible by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { delay(160); visible = true }
    if (visible) LoadingLight(modifier)
}

@Composable internal fun CinematicArt(
    url: String, modifier: Modifier = Modifier, preview: HeroPreviewState? = null, titleId: String = "", armed: Boolean = false,
    hasHeader: Boolean = false, nearby: List<String> = emptyList(), coverModifier: Modifier = Modifier,
    posterAlternates: List<String>? = null,
    onCopyWidth: ((Dp) -> Unit)? = null
): State<Float> {
    val reduced = motion(285)
    val resumed = interactive()
    val context = LocalContext.current
    val spec = (preview as? HeroPreviewState.Ready)?.spec?.takeIf {
        resumed && it.navigateToPlayerArg.animeId == titleId
    }
    var ready by remember(spec?.key) { mutableStateOf(false) }
    val reveal = rememberPreviewReveal(armed && spec != null && ready, reduced == 0)
    Box(modifier.background(Ink)) {
        var viewport by remember { mutableStateOf(IntSize.Zero) }
        val density = LocalDensity.current
        val cover by rememberCoverFrame(url, nearby, viewport, resumed, posterAlternates)
        val shown = cover
        if (onCopyWidth != null && shown != null && shown.url == url) {
            val available = with(density) { viewport.width.toDp() }
            SideEffect { onCopyWidth(artworkCopyWidth(available, shown.width)) }
        }
        // The glow and its poster always enter the crossfade in the same frame.
        Crossfade(shown, Modifier.fillMaxSize().onSizeChanged { viewport = it },
            animationSpec = tween(reduced), label = "hero") { frame ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterEnd) {
                if (frame != null) {
                    Image(frame.image, null, Modifier.width(frame.width).fillMaxHeight().then(coverModifier),
                        alignment = Alignment.TopCenter, contentScale = ContentScale.Crop)
                    Image(frame.blend, null, Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                }
            }
        }
        // The poster vignette stays behind the full-screen clip. Fade the audio with the first frame.
        Box(Modifier.fillMaxSize().background(Brush.verticalGradient(
            0f to Ink.copy(if (hasHeader) .50f else .15f), .075f to Ink.copy(if (hasHeader) .38f else .09f),
            .18f to Color.Transparent, .70f to Color.Transparent, 1f to Ink)))
        RetainedHeroPreview(spec, reveal, retainWhileFading = resumed, modifier = Modifier.fillMaxSize(),
            playbackEnabled = armed,
            onReady = { ready = true }, onError = { ready = false }, onEnded = { ready = false },
            onContinuePlayback = { arg ->
                if (armed && spec?.navigateToPlayerArg?.animeId == arg.animeId &&
                    spec.navigateToPlayerArg.sourceId == arg.sourceId && TvSession.awake.value &&
                    TvSession.foreground.value === context) {
                    PlaybackActivity.startActivity(context, arg)
                } else PlaybackActivity.discardPreviewContinuation(arg)
            })
        PreviewLegibilityScrim(reveal = { reveal.value })
    }
    return reveal
}

@Composable internal fun PreviewRequest(item: AnimeData?, prepare: (AnimeData) -> Unit, cancel: () -> Unit): Boolean {
    val prefs = TvPreviewPreferences.get(LocalContext.current)
    val enabled by prefs.previewEnabled.collectAsState()
    val dwell by prefs.timing(PreviewTimer.Focus).collectAsState()
    val active = interactive() && enabled && item != null
    var armed by remember(item?.id, item?.sourceId, active, dwell) { mutableStateOf(false) }
    LaunchedEffect(item?.id, item?.sourceId, active, dwell) {
        if (!active || item == null) return@LaunchedEffect
        try {
            com.jing.sakura.player.mac.MacStandby.preparePreview()
            runPreviewFocusDwell(prepare = { prepare(item) }, dim = {}, arm = { armed = true }, dwellMs = dwell)
            awaitCancellation()
        } finally { cancel() }
    }
    return armed
}

// Use the visible edge of the actual art. Never enlarge the poster to fill spare text space.
internal fun artworkCopyWidth(viewport: Dp, cover: Dp): Dp =
    (viewport - cover - Margin - 22.dp).coerceIn(0.dp, 516.dp)

internal fun artworkBrush(accent: Color, length: Float = Float.POSITIVE_INFINITY) = Brush.horizontalGradient(
    0f to lerp(accent, Color.Black, .15f),
    .5f to accent,
    1f to lerp(accent, Color.White, .375f), endX = length.coerceAtLeast(1f)
)

internal const val HomeTitleMinSp = 29
internal const val EnglishHomeTitleMinSp = 21

internal fun homeTitleMinSp(language: TvLanguage): Int =
    if (language == TvLanguage.English) EnglishHomeTitleMinSp else HomeTitleMinSp

internal fun artworkTitleLetterSpacing(language: TvLanguage): TextUnit =
    if (language == TvLanguage.English) (-0.25).sp else TextUnit.Unspecified

@Composable
internal fun HomeArtworkSynopsis(value: String, modifier: Modifier = Modifier) {
    // Android rounds the line height per line, so three 22.5 sp lines can exceed 68 dp.
    Caption(value, modifier.heightIn(min = 68.dp), lines = 3, size = 15)
}

// Fit against the same span throughout the home → loading → detail transition.
@Composable
internal fun HomeArtworkTitle(
    title: String, fitWidth: Dp, accent: Color, featured: Boolean,
    modifier: Modifier = Modifier, moving: Boolean = true, featuredReading: MutableState<Boolean>? = null
) {
    val language = LocalTvLanguage.current
    val isEnglish = language == TvLanguage.English
    // Keep the usual 44 dp slot. Let the marquee measure the full face (1.160 em ascent
    // and 0.288 em descent) with its extra space above the capitals, clear of the Q tail.
    val slotHeight = with(LocalDensity.current) { 44.sp.toDp() }
    Box(modifier.height(slotHeight), contentAlignment = Alignment.CenterStart) {
        ArtworkTitle(title, fitWidth, accent, Modifier.wrapContentHeight(Alignment.Bottom, unbounded = true),
            large = if (featured) 35 else 31,
            small = homeTitleMinSp(language),
            scrollSize = if (isEnglish) (if (featured) 27 else 26) else HomeTitleMinSp,
            lineHeightMultiplier = 1.5f,
            moving = moving,
            velocity = when {
                isEnglish && featured -> 46.dp
                isEnglish -> 40.dp
                featured -> 30.dp
                else -> 24.dp
            },
            featuredReading = featuredReading)
    }
}

@Composable
internal fun ArtworkTitle(
    value: String, width: Dp, accent: Color, modifier: Modifier = Modifier,
    large: Int = 35, small: Int = 29, scrollSize: Int = small, moving: Boolean = true, velocity: Dp = 24.dp,
    lineHeightMultiplier: Float = 1.25f, featuredReading: MutableState<Boolean>? = null
) {
    val language = LocalTvLanguage.current
    val text = localizedText(value)
    val layout = rememberTextMeasurer(cacheSize = 4)
    val density = LocalDensity.current
    val tracking = artworkTitleLetterSpacing(language)
    val style = LocalTextStyle.current.copy(
        fontSize = large.sp, fontWeight = FontWeight.Black,
        letterSpacing = if (tracking != TextUnit.Unspecified) tracking else LocalTextStyle.current.letterSpacing
    )
    val widthPx = with(density) { width.toPx() }
    val (size, renderedWidthPx) = remember(text, style, widthPx, large, small, scrollSize, layout) {
        fun measureAt(sp: Int) = layout.measure(text, style.copy(fontSize = sp.sp), softWrap = false, maxLines = 1).size.width
        val measuredLarge = measureAt(large)
        var chosen = resolveArtworkTitleSizeSp(measuredLarge, widthPx, large, small, scrollSize)
        var rendered = if (chosen == large) measuredLarge else measureAt(chosen)
        // Guard against 1-2px non-linear font hinting overflow so borderline titles stay static.
        if (rendered > widthPx && chosen > small && chosen != scrollSize) {
            while (rendered > widthPx && chosen > small) {
                chosen -= 1
                rendered = measureAt(chosen)
            }
        }
        // If even minFitSp still overflows, step up to the more readable scrollSize for marquee.
        if (rendered > widthPx && scrollSize > chosen && small < scrollSize) {
            chosen = scrollSize
            rendered = measureAt(chosen)
        }
        chosen to rendered
    }
    val ink = remember(accent, renderedWidthPx) { artworkBrush(accent, renderedWidthPx.toFloat()) }
    // Android applies the title shader to the inherited drop shadow as well.
    val titleStyle = style.copy(brush = ink, shadow = Shadow.None, fontSize = size.sp,
        lineHeight = (size * lineHeightMultiplier).sp)
    val overflowDp = ((renderedWidthPx - widthPx) / density.density).coerceAtLeast(0f)
    val effectiveVelocity = loopingMarqueeVelocityDp(velocity.value, overflowDp).dp
    val motionMs = motion()
    val isInteractive = interactive()
    if (moving && motionMs > 0 && isInteractive) {
        AutoMarqueeText(text, modifier.fillMaxWidth(), Color.Unspecified, titleStyle, velocity = effectiveVelocity,
            featuredReading = featuredReading)
    } else Text(text, modifier.fillMaxWidth(), style = titleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable internal fun HeroText(anime: AnimeData, description: String, modifier: Modifier, airing: String = "") {
    Column(modifier, verticalArrangement = Arrangement.Center) {
        val english = anime.englishEntry()
        val title = english?.title ?: anime.title
        val accent = artworkColor(anime.imageUrl)
        val meta = remember(anime, airing) {
            (buildHeroMetadata(anime.year, anime.currentEpisode, anime.tags) + airing)
                .filter(String::isNotBlank).distinct()
        }
        if (meta.isNotEmpty()) EpisodeCaption(meta.joinToString("    "))
        Spacer(Modifier.height(8.dp))
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            ArtworkTitle(title, maxWidth, accent)
        }
        Spacer(Modifier.height(9.dp))
        val scale = LocalDensity.current.fontScale
        val lines = when {
            airing.isBlank() -> 3
            scale <= 1.1f -> 4
            scale <= 1.3f -> 3
            scale <= 1.5f -> 2
            else -> 1
        }
        Caption((english?.summary ?: description).ifBlank { anime.tags }.replace('\n',' '), Modifier.fillMaxWidth(), lines = lines)
    }
}

@Composable internal fun artworkColor(url: String, animate: Boolean = true): Color =
    artworkColorState(url, animate).value

@Composable internal fun artworkColorState(url: String, animate: Boolean = true): State<Color> {
    val base = com.jing.sakura.compose.common.rememberArtworkAccentState(url, interactive(), animate)
    return remember(base) { derivedStateOf { readableArtworkAccent(base.value) } }
}

internal fun readableArtworkAccent(base: Color) =
    if (base.luminance() < .29f) androidx.compose.ui.graphics.lerp(base, Color.White, .30f) else base

internal const val AURORA_PERIOD_MS = 13_800

@Composable internal fun Aurora(initialMillis: Int = 0) {
    val isInteractive = interactive()
    val motionMs = motion()
    val moving = isInteractive && motionMs > 0
    val phase = remember { Animatable(0f) }
    LaunchedEffect(moving) {
        if (moving) {
            phase.snapTo(0f)
            phase.animateTo(1f, infiniteRepeatable(tween(AURORA_PERIOD_MS, easing = LinearEasing)))
        }
    }
    val light = remember { AuroraLight() }
    Box(Modifier.fillMaxSize().drawBehind {
        light.draw(drawContext.canvas.nativeCanvas, size.width, size.height,
            if (moving) (phase.value + initialMillis.toFloat() / AURORA_PERIOD_MS) % 1f else .27f)
    })
}

@Composable internal fun ProgressScreen(
    error: Boolean = false, retryModifier: Modifier = Modifier, retry: () -> Unit = {}
) {
    Box(Modifier.fillMaxSize().background(Ink), contentAlignment = Alignment.Center) {
        if (error) {
            val focus = remember { FocusRequester() }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Heading(words("無法載入", "載入唔到", en = "Unable to load"), 22)
                Spacer(Modifier.height(16.dp))
                Action(words("重新嘗試","再試一次", en = "Try again"), retryModifier.focusRequester(focus), Icons.Rounded.Refresh, onClick = retry)
            }
            TakeFocus(focus)
        } else {
            Aurora()
            Logo(LoadingLogoWidth)
        }
    }
}

@Composable internal fun Panel(title: String, close: () -> Unit, width: Dp = 310.dp, content: @Composable ColumnScope.() -> Unit) {
    TvDialog(close) {
        ClearVideoDim()
        Box(Modifier.fillMaxSize().background(Color.Black.copy(.12f)).focusProperties { canFocus = false }.clickable(remember { MutableInteractionSource() }, null, onClick = close))
        Box(Modifier.fillMaxSize().onPreviewKeyEvent {
            if (it.type == KeyEventType.KeyDown) TvSession.interact()
            false
        }, contentAlignment = Alignment.CenterEnd) {
            Column(Modifier.padding(end = 24.dp, top = 18.dp, bottom = 18.dp)
                .width(width).cardOpening().floatingPanel().padding(horizontal = 19.dp, vertical = 20.dp)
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
    if (currentEpisode.trim() != "Movie") normalizeHeroFormat(tags)?.let(::add)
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
    if (HERO_ENGLISH_EPISODE_PATTERN.matches(normalized)) return normalized
    if (normalized.equals("Completed", true) || normalized.equals("Finished", true) ||
        (!normalized.contains("未完") && (normalized.contains("完結") || normalized.contains("完结")))) return "已完結"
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

private val HERO_ENGLISH_EPISODE_PATTERN = Regex("""Movie|Ep \d{1,4}|\d{1,4} eps""")
private val HERO_YEAR_PATTERN = Regex("^(?:19|20)\\d{2}$")
private val HERO_TOTAL_EPISODE_PATTERN = Regex("^全\\s*(\\d{1,4})\\s*(?:集|話|话)$")
private val HERO_EPISODE_PATTERN = Regex(
    "^(?:更新至\\s*)?(?:第\\s*)?(\\d{1,4})(?:\\s*(?:集|話|话))?$"
)

internal fun Modifier.floatingPanel(outline: Boolean = true): Modifier {
    val shape = RoundedCornerShape(26.dp)
    return clip(shape).background(Brush.linearGradient(listOf(Color(0xb21a1c29), Color(0xc00a0a12))))
        .then(if (outline) Modifier.border(1.dp, Color.White.copy(.16f), shape) else Modifier)
}
