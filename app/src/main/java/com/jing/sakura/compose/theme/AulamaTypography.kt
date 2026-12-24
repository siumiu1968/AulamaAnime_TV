@file:OptIn(androidx.tv.material3.ExperimentalTvMaterial3Api::class)

package com.jing.sakura.compose.theme

import androidx.compose.material3.Typography as MaterialTypography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Typography as TvTypography
import com.jing.sakura.R
import com.jing.sakura.compose.common.TvLanguage

private fun TextStyle.withAnimeDisplayStyle(fontFamily: FontFamily): TextStyle = copy(
    fontFamily = fontFamily,
    fontWeight = FontWeight.Black,
    letterSpacing = 0.sp
)

internal fun animeDisplayFontFamily(language: TvLanguage): FontFamily = FontFamily(
    Font(
        resId = when (language) {
            TvLanguage.Cantonese, TvLanguage.Traditional, TvLanguage.English -> R.font.resource_han_rounded_hk_heavy
            TvLanguage.Simplified -> R.font.resource_han_rounded_cn_heavy
        },
        weight = FontWeight.Black
    )
)

private val defaultTvTypography = TvTypography()

internal fun createAulamaTvTypography(language: TvLanguage): TvTypography {
    val displayFont = animeDisplayFontFamily(language)
    return defaultTvTypography.copy(
        displayLarge = defaultTvTypography.displayLarge.withAnimeDisplayStyle(displayFont),
        displayMedium = defaultTvTypography.displayMedium.withAnimeDisplayStyle(displayFont),
        displaySmall = defaultTvTypography.displaySmall.withAnimeDisplayStyle(displayFont),
        headlineLarge = defaultTvTypography.headlineLarge.withAnimeDisplayStyle(displayFont),
        headlineMedium = defaultTvTypography.headlineMedium.withAnimeDisplayStyle(displayFont),
        headlineSmall = defaultTvTypography.headlineSmall.withAnimeDisplayStyle(displayFont),
        titleLarge = defaultTvTypography.titleLarge.withAnimeDisplayStyle(displayFont),
        titleMedium = defaultTvTypography.titleMedium.withAnimeDisplayStyle(displayFont),
        titleSmall = defaultTvTypography.titleSmall.withAnimeDisplayStyle(displayFont),
        bodyLarge = defaultTvTypography.bodyLarge.withAnimeDisplayStyle(displayFont),
        bodyMedium = defaultTvTypography.bodyMedium.withAnimeDisplayStyle(displayFont),
        bodySmall = defaultTvTypography.bodySmall.withAnimeDisplayStyle(displayFont),
        labelLarge = defaultTvTypography.labelLarge.withAnimeDisplayStyle(displayFont),
        labelMedium = defaultTvTypography.labelMedium.withAnimeDisplayStyle(displayFont),
        labelSmall = defaultTvTypography.labelSmall.withAnimeDisplayStyle(displayFont)
    )
}

private val defaultMaterialTypography = MaterialTypography()

internal fun createAulamaMaterialTypography(language: TvLanguage): MaterialTypography {
    val displayFont = animeDisplayFontFamily(language)
    return defaultMaterialTypography.copy(
        displayLarge = defaultMaterialTypography.displayLarge.withAnimeDisplayStyle(displayFont),
        displayMedium = defaultMaterialTypography.displayMedium.withAnimeDisplayStyle(displayFont),
        displaySmall = defaultMaterialTypography.displaySmall.withAnimeDisplayStyle(displayFont),
        headlineLarge = defaultMaterialTypography.headlineLarge.withAnimeDisplayStyle(displayFont),
        headlineMedium = defaultMaterialTypography.headlineMedium.withAnimeDisplayStyle(displayFont),
        headlineSmall = defaultMaterialTypography.headlineSmall.withAnimeDisplayStyle(displayFont),
        titleLarge = defaultMaterialTypography.titleLarge.withAnimeDisplayStyle(displayFont),
        titleMedium = defaultMaterialTypography.titleMedium.withAnimeDisplayStyle(displayFont),
        titleSmall = defaultMaterialTypography.titleSmall.withAnimeDisplayStyle(displayFont),
        bodyLarge = defaultMaterialTypography.bodyLarge.withAnimeDisplayStyle(displayFont),
        bodyMedium = defaultMaterialTypography.bodyMedium.withAnimeDisplayStyle(displayFont),
        bodySmall = defaultMaterialTypography.bodySmall.withAnimeDisplayStyle(displayFont),
        labelLarge = defaultMaterialTypography.labelLarge.withAnimeDisplayStyle(displayFont),
        labelMedium = defaultMaterialTypography.labelMedium.withAnimeDisplayStyle(displayFont),
        labelSmall = defaultMaterialTypography.labelSmall.withAnimeDisplayStyle(displayFont)
    )
}
