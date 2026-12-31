@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.jing.sakura.compose.common

import android.util.Base64
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.Button
import androidx.tv.material3.ButtonDefaults
import androidx.tv.material3.ExperimentalTvMaterial3Api
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import coil.compose.SubcomposeAsyncImage
import com.jing.sakura.R
import com.jing.sakura.auth.AulamaAccount
import com.jing.sakura.auth.AvatarTier

object AulamaTvColors {
    val Background = Color(0xFF05070C)
    val BackgroundTeal = Color(0xFF07151A)
    val BackgroundPlum = Color(0xFF160B17)
    val Surface = Color(0xE60A0E16)
    val SurfaceRaised = Color(0xFF141A24)
    val Outline = Color(0xFF303947)
    val FocusBorder = Color(0xFF66E5EE)
    val Cyan = Color(0xFF52DCE7)
    val Pink = Color(0xFFFF4F91)
    val Blue = Color(0xFF7597FF)
    val Amber = Color(0xFFFFC76A)
    val Green = Color(0xFF67D69B)
    val TextPrimary = Color(0xFFF7F8FB)
    val TextSecondary = Color(0xFFADB7C5)
}

val AulamaCardShape = RoundedCornerShape(8.dp)
const val AulamaFocusScale = 1.06f

fun Modifier.aulamaTvBackground(): Modifier = background(
    Brush.linearGradient(
        colorStops = arrayOf(
            0f to AulamaTvColors.BackgroundTeal,
            0.52f to AulamaTvColors.Background,
            1f to AulamaTvColors.BackgroundPlum
        )
    )
)

@Composable
fun AulamaAnimeBrandMark(
    modifier: Modifier = Modifier,
    height: androidx.compose.ui.unit.Dp = 50.dp
) {
    Image(
        painter = painterResource(R.drawable.aulama_anime_wordmark),
        contentDescription = "Aulama Anime",
        modifier = modifier
            .heightIn(min = height, max = height)
            .width(height * AULAMA_WORDMARK_RATIO)
    )
}

private const val AULAMA_WORDMARK_RATIO = 1580f / 651f

@Composable
fun AulamaPageHeader(
    title: String,
    modifier: Modifier = Modifier,
    subtitle: String = "",
    trailing: @Composable RowScope.() -> Unit = {}
) {
    val displayTitle = localizedText(title)
    val displaySubtitle = localizedText(subtitle)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 76.dp)
            .padding(horizontal = 36.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Image(
            painter = painterResource(R.drawable.aulama_anime_icon),
            contentDescription = null,
            modifier = Modifier.size(50.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = displayTitle,
                style = MaterialTheme.typography.headlineMedium.copy(
                    fontSize = 26.sp,
                    lineHeight = 31.sp,
                    fontWeight = FontWeight.Black
                ),
                color = AulamaTvColors.TextPrimary,
                maxLines = 1
            )
            if (displaySubtitle.isNotBlank()) {
                Text(
                    text = displaySubtitle,
                    style = MaterialTheme.typography.bodyMedium.copy(fontSize = 16.sp),
                    color = AulamaTvColors.TextSecondary,
                    maxLines = 1
                )
            }
        }
        trailing()
    }
}

@Composable
fun AulamaSectionHeader(
    title: String,
    modifier: Modifier = Modifier,
    count: Int? = null,
    accent: Color = AulamaTvColors.Cyan,
    contentPadding: PaddingValues = PaddingValues(horizontal = 36.dp, vertical = 8.dp)
) {
    val displayTitle = localizedText(title)
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(contentPadding),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Spacer(
            modifier = Modifier
                .size(width = 4.dp, height = 26.dp)
                .background(accent, RoundedCornerShape(2.dp))
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = displayTitle,
            style = MaterialTheme.typography.headlineSmall.copy(
                fontSize = 22.sp,
                lineHeight = 27.sp,
                fontWeight = FontWeight.Black
            ),
            color = AulamaTvColors.TextPrimary,
            modifier = Modifier.weight(1f),
            maxLines = 1
        )
        count?.let {
            val countLabel = if (LocalTvLanguage.current == TvLanguage.English) {
                if (it == 1) "1 title" else "$it titles"
            } else "$it 套"
            Text(
                text = countLabel,
                style = MaterialTheme.typography.labelLarge.copy(fontSize = 15.sp),
                color = AulamaTvColors.TextSecondary
            )
        }
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun AulamaActionButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    trailingLabel: String? = null,
    enabled: Boolean = true,
    accent: Color = AulamaTvColors.Cyan,
    focusedBorderColor: Color = AulamaTvColors.FocusBorder,
    centerLabel: Boolean = false,
    labelFontSize: TextUnit = 16.sp,
    labelLineHeight: TextUnit = 20.sp,
    iconSize: Dp = 20.dp,
    contentHeight: Dp = 52.dp
) {
    val displayLabel = localizedText(label)
    val displayTrailingLabel = trailingLabel?.let { localizedText(it) }
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
        shape = ButtonDefaults.shape(shape = AulamaCardShape),
        scale = ButtonDefaults.scale(focusedScale = AulamaFocusScale),
        border = ButtonDefaults.border(
            border = Border(
                BorderStroke(1.dp, AulamaTvColors.Outline),
                shape = AulamaCardShape
            ),
            focusedBorder = Border(
                BorderStroke(2.dp, focusedBorderColor),
                shape = AulamaCardShape
            )
        ),
        colors = ButtonDefaults.colors(
            containerColor = AulamaTvColors.SurfaceRaised,
            contentColor = AulamaTvColors.TextPrimary,
            focusedContainerColor = accent,
            focusedContentColor = Color(0xFF061014)
        )
    ) {
        if (centerLabel) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(contentHeight)
                    .offset(y = 1.5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (icon != null) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(iconSize)
                    )
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = displayLabel,
                    maxLines = 1,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = labelFontSize,
                        lineHeight = labelLineHeight,
                        fontWeight = FontWeight.SemiBold
                    )
                )
            }
        } else {
            Row(
                modifier = Modifier
                    .then(if (displayTrailingLabel != null) Modifier.fillMaxWidth() else Modifier)
                    .height(contentHeight),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (icon != null) {
                    Icon(imageVector = icon, contentDescription = null, modifier = Modifier.size(iconSize))
                    Spacer(Modifier.width(8.dp))
                }
                Text(
                    text = displayLabel,
                    maxLines = 1,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = labelFontSize,
                        lineHeight = labelLineHeight,
                        fontWeight = FontWeight.SemiBold
                    )
                )
                if (displayTrailingLabel != null) {
                    Spacer(Modifier.weight(1f))
                    Text(
                        text = displayTrailingLabel,
                        maxLines = 1,
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontSize = labelFontSize,
                            lineHeight = labelLineHeight,
                            fontWeight = FontWeight.SemiBold
                        )
                    )
                }
            }
        }
    }
}

private fun Modifier.avatarRing(tier: AvatarTier?, ringWidth: Dp = 2.dp): Modifier {
    if (tier == null) return this
    return drawWithCache {
        val stroke = Stroke(ringWidth.toPx())
        val radius = (size.minDimension - stroke.width) / 2f
        val brush = when (tier) {
            AvatarTier.PRO -> Brush.linearGradient(
                0f to Color(0xFF16D8CD), .65f to Color(0xFF0899ED), 1f to Color(0xFF3986FF))
            AvatarTier.PRO_X2 -> Brush.linearGradient(
                0f to Color(0xFF43ACFF), .52f to Color(0xFF566BFF), 1f to Color(0xFFA061F6))
            AvatarTier.PRO_X5 -> Brush.linearGradient(
                0f to Color(0xFF824BFF), .52f to Color(0xFFC55BEA), 1f to Color(0xFFFF669E))
            AvatarTier.MAX -> Brush.linearGradient(
                0f to Color(0xFFFFDF74), .53f to Color(0xFFED9F1B), 1f to Color(0xFFFF692D))
            AvatarTier.SUPER_ADMIN -> Brush.sweepGradient(listOf(
                Color(0xFF16D7DC), Color(0xFF5495FF), Color(0xFFAA62FF), Color(0xFFFC4698),
                Color(0xFFFF8C4F), Color(0xFFFFC94E), Color(0xFF16D7DC)))
        }
        onDrawBehind {
            rotate(if (tier == AvatarTier.SUPER_ADMIN) -125f else 0f) {
                drawCircle(brush, radius = radius, style = stroke)
            }
        }
    }.padding(ringWidth + 1.dp)
}

// Localize the placeholder only. A viewer's own name may also be a Chinese word.
@Composable
internal fun AulamaAccount.displayName(): String =
    if (name == "Aulama 帳戶") localizedText(name) else name

@Composable
fun AulamaAccountAvatar(
    account: AulamaAccount,
    modifier: Modifier = Modifier,
    ringWidth: Dp = 2.dp,
    initialSize: androidx.compose.ui.unit.TextUnit = 16.sp
) {
    val photoModel = remember(account.photoUrl) { accountPhotoModel(account.photoUrl) }
    val initial = remember(account.name) {
        val name = account.name.trim().ifEmpty { "A" }
        name.substring(0, name.offsetByCodePoints(0, 1)).uppercase()
    }
    val placeholder: @Composable () -> Unit = {
        Text(initial, Modifier.wrapContentSize(), color = AulamaTvColors.TextPrimary,
            fontSize = initialSize, fontWeight = FontWeight.Bold, maxLines = 1)
    }
    Box(
        modifier = modifier
            .avatarRing(account.avatarTier, ringWidth)
            .clip(CircleShape)
            .background(AulamaTvColors.BackgroundTeal),
        contentAlignment = Alignment.Center
    ) {
        if (photoModel == null) {
            placeholder()
        } else {
            SubcomposeAsyncImage(
                model = photoModel,
                contentDescription = account.displayName(),
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize(),
                loading = { placeholder() },
                error = { placeholder() }
            )
        }
    }
}

private fun accountPhotoModel(value: String): Any? {
    val normalized = value.trim()
    return when {
        normalized.isBlank() -> null
        normalized.startsWith("data:image/", ignoreCase = true) && normalized.contains(";base64,") -> {
            runCatching {
                Base64.decode(normalized.substringAfter(";base64,"), Base64.DEFAULT)
            }.getOrNull()
        }
        normalized.startsWith("//") -> "https:$normalized"
        normalized.startsWith("/") -> "https://aulama.org$normalized"
        else -> normalized
    }
}

@OptIn(ExperimentalTvMaterial3Api::class)
@Composable
fun AulamaIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    accent: Color = AulamaTvColors.Cyan
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(52.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(13.dp),
        shape = ButtonDefaults.shape(shape = AulamaCardShape),
        scale = ButtonDefaults.scale(focusedScale = AulamaFocusScale),
        border = ButtonDefaults.border(
            border = Border(
                BorderStroke(1.dp, AulamaTvColors.Outline),
                shape = AulamaCardShape
            ),
            focusedBorder = Border(
                BorderStroke(2.dp, AulamaTvColors.FocusBorder),
                shape = AulamaCardShape
            )
        ),
        colors = ButtonDefaults.colors(
            containerColor = AulamaTvColors.SurfaceRaised,
            contentColor = AulamaTvColors.TextPrimary,
            focusedContainerColor = accent,
            focusedContentColor = Color(0xFF061014)
        )
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            modifier = Modifier.size(24.dp)
        )
    }
}

fun String.toDisplayLineName(): String {
    val value = trim()
    return if (
        value.equals("CYC", ignoreCase = true) ||
        value.startsWith("CYC_", ignoreCase = true) ||
        value.startsWith("CYC-", ignoreCase = true)
    ) {
        "cyc線路"
    } else {
        value
    }
}
