package com.jing.sakura.player

import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import androidx.core.content.res.ResourcesCompat
import androidx.media3.common.C
import androidx.media3.common.TrackGroup
import androidx.media3.common.TrackSelectionOverride
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.jing.sakura.R
import com.jing.sakura.TvOptions
import com.jing.sakura.repo.EnglishProvider
import java.util.Locale

data class ExternalSubtitleTrack(
    val url: String,
    val language: String,
    val label: String,
    val isDefault: Boolean = false
)

internal data class PlayerSubtitleOption(
    val groupIndex: Int,
    val trackIndex: Int,
    val language: String,
    val rawLabel: String,
    val displayLabel: String,
    val preferenceKey: String,
    val trackGroup: TrackGroup? = null,
    val isDefault: Boolean = false
)

/** Common subtitle languages offered in English Settings. Player menu dynamically lists all episode tracks. */
internal enum class SubtitleLanguagePreference(val code: String, val label: String) {
    ENGLISH("en", "English"),
    SPANISH("es", "Español"),
    PORTUGUESE("pt", "Português"),
    FRENCH("fr", "Français"),
    GERMAN("de", "Deutsch"),
    ITALIAN("it", "Italiano"),
    RUSSIAN("ru", "Русский"),
    ARABIC("ar", "العربية"),
    INDONESIAN("id", "Bahasa Indonesia"),
    MALAY("ms", "Bahasa Melayu"),
    THAI("th", "ไทย"),
    VIETNAMESE("vi", "Tiếng Việt"),
    POLISH("pl", "Polski"),
    OFF("off", "Off");

    companion object {
        val settingsChoices: List<SubtitleLanguagePreference> = entries.toList()

        fun fromKey(raw: String?): SubtitleLanguagePreference {
            val normalized = SubtitleLanguageCatalog.normalizePreferenceKey(raw)
            if (normalized == SUBTITLE_OFF) return OFF
            val primary = SubtitleLanguageCatalog.primaryCode(normalized)
            return entries.firstOrNull { it.code == normalized || it.code == primary } ?: ENGLISH
        }
    }
}

internal const val SUBTITLE_OFF = "off"

internal object SubtitleLanguageCatalog {
    private val iso3ToIso2 = mapOf(
        "eng" to "en", "spa" to "es", "por" to "pt", "fra" to "fr", "fre" to "fr",
        "deu" to "de", "ger" to "de", "ita" to "it", "rus" to "ru", "ara" to "ar",
        "ind" to "id", "msa" to "ms", "may" to "ms", "tha" to "th", "vie" to "vi",
        "pol" to "pl", "tur" to "tr", "nld" to "nl", "dut" to "nl", "hin" to "hi",
        "ron" to "ro", "rum" to "ro", "swe" to "sv", "ukr" to "uk", "ces" to "cs",
        "cze" to "cs", "hun" to "hu", "ell" to "el", "gre" to "el", "heb" to "he",
        "fil" to "fil", "tgl" to "tl", "kor" to "ko", "jpn" to "ja", "zho" to "zh", "chi" to "zh"
    )

    private val iso2ToIso3 = mapOf(
        "en" to "eng", "es" to "spa", "pt" to "por", "fr" to "fra", "de" to "deu",
        "it" to "ita", "ru" to "rus", "ar" to "ara", "id" to "ind", "ms" to "msa",
        "th" to "tha", "vi" to "vie", "pl" to "pol", "tr" to "tur", "nl" to "nld",
        "hi" to "hin", "ro" to "ron", "sv" to "swe", "uk" to "ukr"
    )

    private val labelToCode = listOf(
        Regex("""^(?:english|ingl[eê]s|anglais)\b""", RegexOption.IGNORE_CASE) to "en",
        Regex("""^(?:spanish|espa[nñ]ol|castellano)\b""", RegexOption.IGNORE_CASE) to "es",
        Regex("""^(?:portuguese|portugu[eê]s)\b""", RegexOption.IGNORE_CASE) to "pt",
        Regex("""^(?:french|fran[cç]ais)\b""", RegexOption.IGNORE_CASE) to "fr",
        Regex("""^(?:german|deutsch)\b""", RegexOption.IGNORE_CASE) to "de",
        Regex("""^(?:italian|italiano)\b""", RegexOption.IGNORE_CASE) to "it",
        Regex("""^(?:russian|русский)\b""", RegexOption.IGNORE_CASE) to "ru",
        Regex("""^(?:arabic|العربية)\b""", RegexOption.IGNORE_CASE) to "ar",
        Regex("""^(?:indonesian|bahasa\s+indonesia)\b""", RegexOption.IGNORE_CASE) to "id",
        Regex("""^(?:malay|bahasa\s+melayu)\b""", RegexOption.IGNORE_CASE) to "ms",
        Regex("""^(?:thai|ไทย)\b""", RegexOption.IGNORE_CASE) to "th",
        Regex("""^(?:vietnamese|tiếng\s+việt)\b""", RegexOption.IGNORE_CASE) to "vi",
        Regex("""^(?:polish|polski)\b""", RegexOption.IGNORE_CASE) to "pl",
        Regex("""^(?:turkish|t[üu]rk[çc]e)\b""", RegexOption.IGNORE_CASE) to "tr",
        Regex("""^(?:dutch|nederlands)\b""", RegexOption.IGNORE_CASE) to "nl",
        Regex("""^(?:hindi|हिन्दी)\b""", RegexOption.IGNORE_CASE) to "hi",
        Regex("""^(?:romanian|rom[âa]n[ăa])\b""", RegexOption.IGNORE_CASE) to "ro",
        Regex("""^(?:swedish|svenska)\b""", RegexOption.IGNORE_CASE) to "sv",
        Regex("""^(?:ukrainian|українська)\b""", RegexOption.IGNORE_CASE) to "uk",
        Regex("""^(?:czech|[čc]e[šs]tina)\b""", RegexOption.IGNORE_CASE) to "cs",
        Regex("""^(?:hungarian|magyar)\b""", RegexOption.IGNORE_CASE) to "hu",
        Regex("""^(?:greek|ελληνικά)\b""", RegexOption.IGNORE_CASE) to "el",
        Regex("""^(?:hebrew|עברית)\b""", RegexOption.IGNORE_CASE) to "he",
        Regex("""^(?:filipino|tagalog)\b""", RegexOption.IGNORE_CASE) to "fil",
    )

    private val nativeNames = mapOf(
        "en" to "English",
        "es" to "Español",
        "es-419" to "Español (Latinoamérica)",
        "es-la" to "Español (Latinoamérica)",
        "es-es" to "Español (España)",
        "pt" to "Português",
        "pt-br" to "Português (Brasil)",
        "pt-pt" to "Português (Portugal)",
        "fr" to "Français",
        "de" to "Deutsch",
        "it" to "Italiano",
        "ru" to "Русский",
        "ar" to "العربية",
        "id" to "Bahasa Indonesia",
        "ms" to "Bahasa Melayu",
        "th" to "ไทย",
        "vi" to "Tiếng Việt",
        "pl" to "Polski",
        "tr" to "Türkçe",
        "nl" to "Nederlands",
        "hi" to "हिन्दी",
        "ro" to "Română",
        "sv" to "Svenska",
        "uk" to "Українська",
        "cs" to "Čeština",
        "hu" to "Magyar",
        "el" to "Ελληνικά",
        "he" to "עברית",
        "fil" to "Filipino",
        "tl" to "Tagalog",
    )

    // Scripts whose glyphs are not in M PLUS Rounded 1c and should use system bold fallback directly.
    private val systemBoldScripts = setOf("ar", "th", "he", "hi")

    fun normalizePreferenceKey(raw: String?): String {
        val cleaned = raw.orEmpty().trim().lowercase(Locale.US).replace('_', '-')
        if (cleaned.isEmpty()) return "en"
        if (cleaned == SUBTITLE_OFF) return SUBTITLE_OFF
        val parts = cleaned.split('-').filter { it.isNotEmpty() }
        val primary = iso3ToIso2[parts.first()] ?: parts.first()
        return if (parts.size >= 2) "$primary-${parts[1]}" else primary
    }

    fun primaryCode(raw: String?): String {
        val key = normalizePreferenceKey(raw)
        return if (key == SUBTITLE_OFF) SUBTITLE_OFF else key.substringBefore('-')
    }

    fun inferLanguage(rawLanguage: String?, rawLabel: String?): String {
        val label = rawLabel.orEmpty().trim()
        val lang = rawLanguage.orEmpty().trim().lowercase(Locale.US).replace('_', '-')
        if (lang.isNotEmpty() && lang != "und" && lang != "unknown") {
            val normalized = normalizePreferenceKey(lang)
            // Enrich plain "es" / "pt" with regional hint from label if present.
            if (normalized == "pt" && label.contains("bra", ignoreCase = true)) return "pt-br"
            if (normalized == "es" && (label.contains("lat", ignoreCase = true) || label.contains("419"))) return "es-419"
            if (normalized == "es" && (label.contains("spain", ignoreCase = true) || label.contains("españa", ignoreCase = true) || label.contains("castilian", ignoreCase = true))) return "es-es"
            return normalized
        }
        val matched = labelToCode.firstOrNull { (pattern, _) -> pattern.containsMatchIn(label) }?.second ?: return ""
        if (matched == "pt" && label.contains("bra", ignoreCase = true)) return "pt-br"
        if (matched == "es" && (label.contains("lat", ignoreCase = true) || label.contains("419"))) return "es-419"
        if (matched == "es" && (label.contains("spain", ignoreCase = true) || label.contains("españa", ignoreCase = true) || label.contains("castilian", ignoreCase = true))) return "es-es"
        return matched
    }

    fun baseDisplayName(code: String, fallbackLabel: String = ""): String {
        val key = normalizePreferenceKey(code)
        nativeNames[key]?.let { return it }
        nativeNames[primaryCode(key)]?.let { return it }
        val fallback = fallbackLabel.trim()
        if (fallback.isNotEmpty()) return fallback
        return runCatching {
            val locale = Locale.forLanguageTag(key)
            locale.getDisplayLanguage(locale).replaceFirstChar { it.titlecase(locale) }
                .takeIf { it.isNotBlank() && !it.equals(key, ignoreCase = true) }
        }.getOrNull() ?: key.uppercase(Locale.US)
    }

    fun variantNote(rawLabel: String?): String? {
        val label = rawLabel.orEmpty().trim()
        if (label.isEmpty()) return null
        val lower = label.lowercase(Locale.US)
        return when {
            lower.contains("sdh") || lower.contains("cc") -> "SDH"
            lower.contains("honorific") -> "Honorifics"
            lower.contains("latin") || lower.contains("latam") || lower.contains("419") -> "Latin America"
            lower.contains("spain") || lower.contains("españa") || lower.contains("castilian") -> "Spain"
            lower.contains("brazil") || lower.contains("brasil") -> "Brazil"
            lower.contains("portugal") -> "Portugal"
            else -> Regex("""[\[(]([^)\]]{2,20})[)\]]""").find(label)?.groupValues?.getOrNull(1)?.trim()
                ?.takeUnless { it.equals("full", ignoreCase = true) || it.equals("sub", ignoreCase = true) || it.equals("dialogue", ignoreCase = true) }
        }
    }

    fun preferredLanguageChain(preferred: String): Array<String> {
        val normalized = normalizePreferenceKey(preferred)
        if (normalized == SUBTITLE_OFF) return emptyArray()
        val primary = primaryCode(normalized)
        val out = LinkedHashSet<String>()
        out += normalized
        out += primary
        iso2ToIso3[primary]?.let { out += it }
        if (primary == "es") {
            out += "es-419"
            out += "es-ES"
        } else if (primary == "pt") {
            out += "pt-BR"
            out += "pt-PT"
        }
        out += "en"
        out += "eng"
        return out.toTypedArray()
    }

    fun shortBadge(languageCode: String?): String {
        val key = normalizePreferenceKey(languageCode)
        if (key == SUBTITLE_OFF) return "Off"
        val primary = primaryCode(key)
        return primary.uppercase(Locale.US).take(3)
    }

    fun usesSystemBoldFallback(languageCode: String?): Boolean =
        primaryCode(languageCode) in systemBoldScripts
}

/** Pin a single supported rendition up to Full HD, independent of preview size and bandwidth.
 * A lower-only playlist can still play at its best available resolution. */
@UnstableApi
internal fun TrackSelectionParameters.Builder.englishPlayback(
    preferredLanguage: String = TvOptions.englishSubtitleLanguage
) = apply {
    clearViewportSizeConstraints()
    setMaxVideoSize(1920, 1080)
    setMaxVideoBitrate(Int.MAX_VALUE)
    setForceHighestSupportedBitrate(true)
    // A system caption preference or a previous player's language must not replace full dialogue.
    clearOverridesOfType(C.TRACK_TYPE_TEXT)
    setPreferredAudioLanguage("ja")
    val normalized = SubtitleLanguageCatalog.normalizePreferenceKey(preferredLanguage)
    if (normalized == SUBTITLE_OFF) {
        setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
    } else {
        setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        setPreferredTextLanguages(*SubtitleLanguageCatalog.preferredLanguageChain(normalized))
        setPreferredTextRoleFlags(C.ROLE_FLAG_SUBTITLE)
        setSelectUndeterminedTextLanguage(false)
    }
}

@UnstableApi
internal fun Tracks.extractSubtitleOptions(): List<PlayerSubtitleOption> {
    data class RawEntry(
        val groupIndex: Int,
        val trackIndex: Int,
        val language: String,
        val rawLabel: String,
        val trackGroup: TrackGroup,
        val isDefault: Boolean,
        val variant: String?
    )
    val raw = mutableListOf<RawEntry>()
    val seenTrackKeys = HashSet<String>()
    groups.forEachIndexed { groupIndex, group ->
        if (group.type != C.TRACK_TYPE_TEXT) return@forEachIndexed
        for (index in 0 until group.length) {
            if (!group.isTrackSupported(index)) continue
            val format = group.getTrackFormat(index)
            val forced = format.selectionFlags and C.SELECTION_FLAG_FORCED != 0
            val inferred = SubtitleLanguageCatalog.inferLanguage(format.language, format.label)
            if (inferred.isBlank()) continue
            if (!EnglishProvider.isDialogueSubtitleTrack(inferred, format.label, forced)) continue
            val variant = SubtitleLanguageCatalog.variantNote(format.label)
            val dedupeKey = "$inferred|${variant.orEmpty().lowercase(Locale.US)}|${format.label.orEmpty().trim().lowercase(Locale.US)}"
            if (!seenTrackKeys.add(dedupeKey)) continue
            raw += RawEntry(
                groupIndex = groupIndex,
                trackIndex = index,
                language = inferred,
                rawLabel = format.label.orEmpty().trim(),
                trackGroup = group.mediaTrackGroup,
                isDefault = format.selectionFlags and C.SELECTION_FLAG_DEFAULT != 0,
                variant = variant
            )
        }
    }
    if (raw.isEmpty()) return emptyList()
    val countsByBase = raw.groupingBy { SubtitleLanguageCatalog.baseDisplayName(it.language, it.rawLabel) }.eachCount()
    val usedLabels = mutableMapOf<String, Int>()
    val options = raw.map { entry ->
        val base = SubtitleLanguageCatalog.baseDisplayName(entry.language, entry.rawLabel)
        val candidate = if ((countsByBase[base] ?: 0) > 1 && !entry.variant.isNullOrBlank() && !base.contains(entry.variant, ignoreCase = true)) {
            "$base (${entry.variant})"
        } else base
        val seenCount = (usedLabels[candidate] ?: 0) + 1
        usedLabels[candidate] = seenCount
        val finalLabel = if (seenCount == 1) candidate else "$candidate #$seenCount"
        PlayerSubtitleOption(
            groupIndex = entry.groupIndex,
            trackIndex = entry.trackIndex,
            language = entry.language,
            rawLabel = entry.rawLabel,
            displayLabel = finalLabel,
            preferenceKey = entry.language,
            trackGroup = entry.trackGroup,
            isDefault = entry.isDefault
        )
    }
    return options.sortedWith(
        compareBy<PlayerSubtitleOption>(
            { if (SubtitleLanguageCatalog.primaryCode(it.language) == "en") 0 else 1 },
            { if (it.isDefault) 0 else 1 },
            { it.displayLabel.lowercase(Locale.US) }
        )
    )
}

internal fun selectBestSubtitleOption(
    options: List<PlayerSubtitleOption>,
    preferredLanguage: String
): PlayerSubtitleOption? {
    val normalized = SubtitleLanguageCatalog.normalizePreferenceKey(preferredLanguage)
    if (normalized == SUBTITLE_OFF || options.isEmpty()) return null
    val primary = SubtitleLanguageCatalog.primaryCode(normalized)
    // 1. Exact regional/language match (prefer clean non-SDH default first)
    val exact = options.filter { it.language == normalized }
    if (exact.isNotEmpty()) {
        return exact.firstOrNull { !it.displayLabel.contains("SDH", ignoreCase = true) && it.isDefault }
            ?: exact.firstOrNull { !it.displayLabel.contains("SDH", ignoreCase = true) }
            ?: exact.first()
    }
    // 2. Primary language match (e.g. "pt" matches "pt-br")
    val samePrimary = options.filter { SubtitleLanguageCatalog.primaryCode(it.language) == primary }
    if (samePrimary.isNotEmpty()) {
        return samePrimary.firstOrNull { !it.displayLabel.contains("SDH", ignoreCase = true) && it.isDefault }
            ?: samePrimary.firstOrNull { !it.displayLabel.contains("SDH", ignoreCase = true) }
            ?: samePrimary.first()
    }
    // 3. Fallback to English if preferred language isn't available on this episode
    val english = options.filter { SubtitleLanguageCatalog.primaryCode(it.language) == "en" }
    if (english.isNotEmpty()) {
        return english.firstOrNull { !it.displayLabel.contains("SDH", ignoreCase = true) && it.isDefault }
            ?: english.firstOrNull { !it.displayLabel.contains("SDH", ignoreCase = true) }
            ?: english.first()
    }
    return options.first()
}

@UnstableApi
internal fun TrackSelectionParameters.Builder.applySubtitleChoice(
    option: PlayerSubtitleOption?,
    fallbackLanguage: String = TvOptions.englishSubtitleLanguage
): TrackSelectionParameters.Builder = apply {
    englishPlayback(option?.language ?: fallbackLanguage)
    if (option == null && SubtitleLanguageCatalog.normalizePreferenceKey(fallbackLanguage) == SUBTITLE_OFF) {
        setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
    } else if (option != null && option.trackGroup != null) {
        setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
        setOverrideForType(TrackSelectionOverride(option.trackGroup, listOf(option.trackIndex)))
    }
}

/**
 * True when the stream carries at least one supported dialogue subtitle track.
 * Does not require English to be the active selection so viewers can switch to
 * another language or temporarily turn subtitles off without triggering fallback errors.
 */
@UnstableApi
internal fun Tracks.hasEnglishDialogue(): Boolean = groups.any { group ->
    group.type == C.TRACK_TYPE_TEXT && (0 until group.length).any { index ->
        val format = group.getTrackFormat(index)
        val forced = format.selectionFlags and C.SELECTION_FLAG_FORCED != 0
        group.isTrackSupported(index) && (
            EnglishProvider.dialogueTrack(format.language, format.label, forced) ||
                (group.isTrackSelected(index) && EnglishProvider.isDialogueSubtitleTrack(
                    SubtitleLanguageCatalog.inferLanguage(format.language, format.label),
                    format.label,
                    forced
                ))
            )
    }
}

private const val SUBTITLE_LAYOUT_TAG = 0x53554254

@UnstableApi
internal fun SubtitleView.applyEnglishSubtitleStyle(languageCode: String = TvOptions.englishSubtitleLanguage) {
    val typeface = if (SubtitleLanguageCatalog.usesSystemBoldFallback(languageCode)) {
        Typeface.DEFAULT_BOLD
    } else {
        ResourcesCompat.getFont(context, R.font.mplus_rounded_extrabold)
            ?: ResourcesCompat.getFont(context, R.font.resource_han_rounded_hk_heavy)
            ?: Typeface.create("sans-serif-medium", Typeface.BOLD)
    }
    setViewType(SubtitleView.VIEW_TYPE_CANVAS)
    setStyle(
        CaptionStyleCompat(
            Color.WHITE,
            Color.TRANSPARENT,
            Color.TRANSPARENT,
            CaptionStyleCompat.EDGE_TYPE_OUTLINE,
            0xE6000000.toInt(),
            typeface
        )
    )
}

@UnstableApi
internal fun SubtitleView.styleEnglishSubtitles(languageCode: String = TvOptions.englishSubtitleLanguage) {
    applyEnglishSubtitleStyle(languageCode)
    setApplyEmbeddedStyles(false)
    setApplyEmbeddedFontSizes(false)
    setBottomPaddingFraction(0f)
    if (getTag(SUBTITLE_LAYOUT_TAG) != true) {
        setTag(SUBTITLE_LAYOUT_TAG, true)
        addOnLayoutChangeListener { v, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop && v.height > 0) {
                // Padding changes with the player chrome. Keep the font independent of it.
                setFixedTextSize(TypedValue.COMPLEX_UNIT_PX, v.height * .050f)
            }
        }
    }
}

internal fun captionBottomInset(height: Int, obstructionTop: Int?): Int {
    val safe = (height * .075f).toInt()
    if (obstructionTop == null || obstructionTop !in height / 2 until height) return safe
    return maxOf(safe, height - obstructionTop + (height * .02f).toInt())
}

/** Layout in a safe viewport so even explicitly positioned WebVTT cues clear the controls. */
@UnstableApi
internal fun SubtitleView.placeEnglishSubtitles(obstructionTop: Int?, panelWidth: Int = 0, panelOnLeft: Boolean = false) {
    if (visibility != View.VISIBLE || height == 0) return
    val bottom = captionBottomInset(height, obstructionTop)
    val side = width / 20
    val inset = if (panelWidth > 0) panelWidth + width / 50 else side
    val left = if (panelOnLeft) inset else side
    val right = if (panelOnLeft) side else inset
    if (paddingBottom != bottom || paddingLeft != left || paddingRight != right || paddingTop != height / 20)
        setPadding(left, height / 20, right, bottom)
}

@UnstableApi
internal fun SubtitleView.showEnglishCues(cues: List<Cue>) {
    // Some tracks repeat the same cue with different styling. Preserve distinct speakers.
    setCues(if (cues.size < 2) cues else cues.distinctBy { it.text?.toString()?.trim() ?: it.bitmap })
}
