package com.jing.sakura.player

import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.View
import androidx.media3.common.C
import androidx.media3.common.TrackSelectionParameters
import androidx.media3.common.Tracks
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView
import com.jing.sakura.repo.EnglishProvider

/** Pin a single supported rendition up to Full HD, independent of preview size and bandwidth.
 * A lower-only playlist can still play at its best available resolution. */
@UnstableApi
internal fun TrackSelectionParameters.Builder.englishPlayback() = apply {
    clearViewportSizeConstraints()
    setMaxVideoSize(1920, 1080)
    setMaxVideoBitrate(Int.MAX_VALUE)
    setForceHighestSupportedBitrate(true)
    // A system caption preference or a previous player's language must not replace full dialogue.
    clearOverridesOfType(C.TRACK_TYPE_TEXT)
    setPreferredAudioLanguage("ja")
    setPreferredTextLanguage("en")
    setPreferredTextRoleFlags(C.ROLE_FLAG_SUBTITLE)
    setSelectUndeterminedTextLanguage(false)
    setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
}

internal fun Tracks.hasEnglishDialogue(): Boolean = groups.any { group ->
    group.type == C.TRACK_TYPE_TEXT && (0 until group.length).any { index ->
        val format = group.getTrackFormat(index)
        group.isTrackSelected(index) && group.isTrackSupported(index) &&
            EnglishProvider.dialogueTrack(format.language, format.label, format.selectionFlags and C.SELECTION_FLAG_FORCED != 0)
    }
}

@UnstableApi
internal fun SubtitleView.styleEnglishSubtitles() {
    setStyle(CaptionStyleCompat(Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT,
        CaptionStyleCompat.EDGE_TYPE_OUTLINE, 0xE6000000.toInt(), Typeface.create("sans-serif-medium", Typeface.NORMAL)))
    setApplyEmbeddedStyles(false)
    setApplyEmbeddedFontSizes(false)
    setBottomPaddingFraction(0f)
    addOnLayoutChangeListener { v, _, top, _, bottom, _, oldTop, _, oldBottom ->
        if (bottom - top != oldBottom - oldTop && v.height > 0) {
            // Padding changes with the player chrome. Keep the font independent of it.
            setFixedTextSize(TypedValue.COMPLEX_UNIT_PX, v.height * .052f)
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
