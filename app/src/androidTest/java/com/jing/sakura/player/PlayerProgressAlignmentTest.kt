package com.jing.sakura.player

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.drawable.GradientDrawable
import android.graphics.Rect
import android.graphics.RectF
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.Gravity
import com.jing.sakura.R
import kotlin.math.roundToInt
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.leanback.media.PlaybackGlueHost
import androidx.leanback.media.PlayerAdapter
import androidx.leanback.widget.ItemAlignmentFacet
import androidx.leanback.widget.PlaybackRowPresenter
import androidx.leanback.widget.PlaybackControlsRow
import androidx.leanback.widget.PlaybackTransportRowPresenter
import androidx.leanback.widget.SeekBar
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PlayerProgressAlignmentTest {
    @Test fun promptsTrackTheTimerWhenTransportIsHiddenOrTranslated() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, androidx.leanback.R.style.Theme_Leanback)
            val density = context.resources.displayMetrics.density
            for (width in listOf(1280, 1920, 3840)) {
                val height = width * 9 / 16
                val host = FrameLayout(context).apply { id = R.id.playback_root }
                val prompts = View(context).apply {
                    id = R.id.player_skip_actions
                    setPadding(8, 8, 8, 8)
                }
                host.addView(prompts, FrameLayout.LayoutParams(300, 86, Gravity.BOTTOM))
                val row = LayoutInflater.from(context).inflate(
                    androidx.leanback.R.layout.lb_playback_transport_controls_row, host, false)
                row.findViewById<View>(R.id.controls_dock).minimumHeight = (58 * density).roundToInt()
                val chip = View(context)
                row.findViewById<FrameLayout>(R.id.secondary_controls_dock)
                    .addView(chip, FrameLayout.LayoutParams(132, 58))
                host.addView(row, FrameLayout.LayoutParams(width, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
                val time = row.findViewById<TextView>(R.id.total_time).apply { text = "23:42" }
                host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                host.layout(0, 0, width, height)
                val bounds = Rect(0, 0, time.width, time.height)
                host.offsetDescendantRectToMyCoords(time, bounds)
                val chipBounds = Rect(0, 0, chip.width, chip.height)
                host.offsetDescendantRectToMyCoords(chip, chipBounds)
                chipBounds.offset(0, row.findViewById<View>(R.id.transport_row).translationY.roundToInt())
                chip.scaleX = 1.09f
                chip.translationY = -1.5f * density
                for (offset in listOf(0f, 30f, 180f)) {
                    row.translationY = offset
                    assertEquals("chip width=$width offset=$offset",
                        chipBounds, PlayerProgressStyler.restingTransportBounds(chip))
                    PlayerProgressStyler.positionPrompts(time)
                    val margin = (prompts.layoutParams as FrameLayout.LayoutParams).bottomMargin
                    val gap = bounds.top + row.findViewById<View>(R.id.transport_row).translationY.roundToInt() -
                        (height - margin - prompts.paddingBottom)
                    assertEquals("width=$width, offset=$offset", (9 * density).roundToInt(), gap)
                }
            }
        }
    }

    // Leanback 1.0 caches distances in pixels per process. Each simulated TV needs its own density.
    private fun forEachDisplay(check: (Int, Int) -> Unit) {
        val presenter = Class.forName("androidx.leanback.widget.ControlBarPresenter")
        val cached = listOf("sChildMarginDefault", "sControlIconWidth").map {
            presenter.getDeclaredField(it).apply { isAccessible = true }
        }.associateWith { it.getInt(null) }
        try {
            for ((width, dpi) in listOf(1280 to 213, 1920 to 320, 3840 to 640)) {
                cached.keys.forEach { it.setInt(null, 0) }
                check(width, dpi)
            }
        } finally {
            cached.forEach { (field, value) -> field.setInt(null, value) }
        }
    }

    @Test fun outerButtonsStayOnTrackEndsThroughoutFocusScaling() {
        // ControlChip configures the primary transport sizes when attached to a window.
        androidx.test.core.app.ActivityScenario.launch(androidx.activity.ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                forEachDisplay { width, dpi ->
                    val config = Configuration().apply { densityDpi = dpi }
                    val context = ContextThemeWrapper(activity.createConfigurationContext(config),
                        androidx.leanback.R.style.Theme_Leanback)
                    val host = FrameLayout(context)
                    activity.setContentView(host)
                    val adapter = object : PlayerAdapter() {
                        override fun play() = Unit
                        override fun pause() = Unit
                    }
                    val glue = ProgressTransportControlGlue(context, activity, adapter,
                        updateProgress = {}, openComments = {}, chooseEpisode = {},
                        hasPreviousEpisode = { true }, hasNextEpisode = { true },
                        playPreviousEpisode = {}, playNextEpisode = {}, open4kModePicker = {}, openSpeedPicker = {})
                    lateinit var presenter: PlaybackTransportRowPresenter
                    glue.host = object : PlaybackGlueHost() {
                        override fun setPlaybackRowPresenter(row: PlaybackRowPresenter) {
                            presenter = row as PlaybackTransportRowPresenter
                        }
                    }
                    val anchor = presenter.getFacet(ItemAlignmentFacet::class.java) as ItemAlignmentFacet
                    assertEquals(100f, anchor.alignmentDefs.single().itemAlignmentOffsetPercent, 0f)
                    val holder = presenter.onCreateViewHolder(host)
                    host.addView(holder.view)
                    val primary = glue.controlsRow.primaryActionsAdapter
                    assertEquals(4, primary.size())
                    assertTrue(primary[0] is PlaybackControlsRow.SkipPreviousAction)
                    assertTrue(primary[1] is PlaybackControlsRow.PlayPauseAction)
                    assertTrue(primary[2] is PlaybackControlsRow.SkipNextAction)
                    presenter.onBindViewHolder(holder, glue.controlsRow)
                    PlayerProgressStyler.apply(host)
                    val height = width * 9 / 16
                    host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                    host.layout(0, 0, width, height)
                    fun bar(dockId: Int) = host.findViewById<ViewGroup>(dockId).findViewById<ViewGroup>(R.id.control_bar)
                    val buttons = bar(R.id.controls_dock)
                    val first = buttons.getChildAt(0) as ControlChip
                    assertEquals(4, buttons.childCount)
                    for (i in 1 until buttons.childCount) {
                        val button = buttons.getChildAt(i)
                        val gap = button.left - buttons.getChildAt(i - 1).right
                        assertEquals("width=$width button=$i", 8f * context.resources.displayMetrics.density, gap.toFloat(), 2f)
                        assertEquals(first.top, button.top)
                        assertEquals(first.bottom, button.bottom)
                        assertTrue(button.requestFocus())
                    }
                    val last = bar(R.id.secondary_controls_dock).getChildAt(2) as ControlChip
                    for (index in 0..2) {
                        val chip = bar(R.id.secondary_controls_dock).getChildAt(index) as ControlChip
                        val caption = chip.findViewById<TextView>(R.id.transport_caption)
                        assertTrue(chip.requestFocus())
                        assertEquals(0f, caption.shadowRadius, 0f)
                        assertEquals(0xff11121a.toInt(), caption.currentTextColor)
                        assertTrue(first.requestFocus())
                        assertTrue(caption.shadowRadius > 0f)
                        assertEquals(android.graphics.Color.WHITE, caption.currentTextColor)
                    }
                    val seek = host.findViewById<SeekBar>(R.id.playback_progress)
                    val track = SeekBar::class.java.getDeclaredField("mBackgroundRect")
                        .apply { isAccessible = true }.get(seek) as RectF
                    val seekLeft = requireNotNull(PlayerProgressStyler.restingTransportBounds(seek, host)).left
                    for (scale in listOf(1f, 1.045f, 1.09f, 1.02f, 1f)) {
                        fun bounds(button: View): RectF {
                            button.scaleX = scale
                            val rect = RectF(0f, 0f, button.width.toFloat(), button.height.toFloat())
                            button.matrix.mapRect(rect)
                            rect.offset(requireNotNull(PlayerProgressStyler.restingTransportBounds(button, host)).left.toFloat(), 0f)
                            return rect
                        }
                        assertEquals(seekLeft + track.left, bounds(first).left, 0.01f)
                        assertEquals(seekLeft + track.right, bounds(last).right, 0.01f)
                    }
                    val label = last.findViewById<TextView>(R.id.transport_caption)
                    val neutral = last.background as GradientDrawable
                    val secondary = bar(R.id.secondary_controls_dock)
                    val speed = buttons.getChildAt(3) as ControlChip
                    val density = context.resources.displayMetrics.density
                    val allChips = listOf(buttons, secondary).flatMap { row ->
                        (0 until row.childCount).map { row.getChildAt(it) as ControlChip }
                    }
                    for (quality in listOf("畫質・關閉", "Mac 4K HDR", "Mac 4K", "4K・畫質")) {
                        last.contentDescription = quality
                        var qualityWidth = 0
                        for (rate in listOf("1", "1.75", "2", "0.75", "1.5", "1.25", "0.5")) {
                            speed.contentDescription = "播放速度 · ${rate}×"
                            host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                                View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                            host.layout(0, 0, width, height)
                            if (qualityWidth == 0) qualityWidth = last.width
                            assertEquals(qualityWidth, last.width)
                            assertEquals("${rate}×", speed.findViewById<TextView>(R.id.transport_caption).text.toString())
                            val content = speed.getChildAt(0)
                            assertTrue(content.left >= 9 * density && speed.width - content.right >= 9 * density)
                            assertEquals(View.VISIBLE, speed.findViewById<TextView>(R.id.transport_caption).visibility)
                            assertEquals(8f * density, (speed.left - buttons.getChildAt(2).right).toFloat(), 2f)
                            for (chip in allChips) {
                                val bounds = requireNotNull(PlayerProgressStyler.restingTransportBounds(chip, host))
                                assertEquals((40 * density).roundToInt(), bounds.height())
                                assertEquals(requireNotNull(PlayerProgressStyler.restingTransportBounds(first, host)).top,
                                    bounds.top)
                                if (android.os.Build.VERSION.SDK_INT >= 24) {
                                    val fill = chip.background as GradientDrawable
                                    if (chip === last && !chip.isFocused && quality.contains("4K")) {
                                        assertEquals(2, fill.colors!!.size)
                                        val cool = fill.colors!!.first()
                                        val warm = fill.colors!!.last()
                                        assertTrue(Color.blue(cool) > Color.red(cool))
                                        assertTrue(Color.alpha(cool) < Color.alpha(warm))
                                        assertTrue(Color.alpha(warm) <= 96)
                                        assertTrue(Color.blue(cool) - Color.red(cool) <= 60)
                                        assertTrue(Color.red(warm) - Color.blue(warm) <= 60)
                                        assertTrue(Color.red(warm) > Color.green(warm) && Color.green(warm) > Color.blue(warm))
                                    } else assertEquals(if (chip.isFocused) Color.WHITE else 0x44232630,
                                        fill.color?.defaultColor)
                                    assertEquals(1f, chip.scaleY, 0f)
                                }
                            }
                            for (i in 1 until secondary.childCount) {
                                val gap = secondary.getChildAt(i).left - secondary.getChildAt(i - 1).right
                                assertEquals(8f * density, gap.toFloat(), 1f)
                            }
                            assertTrue(requireNotNull(PlayerProgressStyler.restingTransportBounds(speed, host)).right <
                                requireNotNull(PlayerProgressStyler.restingTransportBounds(secondary, host)).left)
                            assertEquals(seekLeft + track.right,
                                requireNotNull(PlayerProgressStyler.restingTransportBounds(last, host)).right.toFloat(), 1f)
                        }
                    }
                    for ((mode, enhanced) in listOf(
                        "4K・畫質" to true, "畫質・省資源" to true,
                        "Mac 4K" to true, "Mac HDR" to true, "Mac 4K HDR" to true,
                        "Mac 已連接" to false, "畫質・關閉" to false,
                        "Mac 4K" to true, "選擇集數" to false,
                    )) {
                        last.contentDescription = mode
                        fun checkCaption() {
                            assertEquals(mode, Color.WHITE, label.currentTextColor)
                            if (enhanced) assertTrue(mode, label.paint.shader is LinearGradient)
                            else assertTrue(mode, label.paint.shader == null)
                        }
                        checkCaption()
                        val idle = last.background as GradientDrawable
                        val surface = Bitmap.createBitmap(last.width, last.height, Bitmap.Config.ARGB_8888)
                        last.draw(android.graphics.Canvas(surface))
                        assertTrue(last.requestFocus())
                        assertEquals(0xff11121a.toInt(), label.currentTextColor)
                        assertTrue(mode, label.paint.shader == null)
                        assertEquals(0f, label.shadowRadius, 0f)
                        assertSame(neutral, last.background)
                        surface.eraseColor(Color.TRANSPARENT)
                        last.draw(android.graphics.Canvas(surface))
                        assertEquals(mode, Color.WHITE, surface.getPixel(last.height / 5, last.height / 2))
                        if (android.os.Build.VERSION.SDK_INT >= 24) assertEquals(Color.WHITE, neutral.color?.defaultColor)
                        assertTrue(first.requestFocus())
                        checkCaption()
                        if (android.os.Build.VERSION.SDK_INT >= 24) {
                            assertSame(idle, last.background)
                            if (mode.contains("4K")) assertTrue(idle.colors!!.size > 1)
                            else assertEquals(0x44232630, neutral.color?.defaultColor)
                        }
                    }
                    presenter.onUnbindViewHolder(holder)
                    glue.host = null
                }
            }
        }
    }

    @Test fun unavailableEpisodesStayVisibleAndCannotReceiveFocusOrActions() {
        androidx.test.core.app.ActivityScenario.launch(androidx.activity.ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val context = ContextThemeWrapper(activity, androidx.leanback.R.style.Theme_Leanback)
                val host = FrameLayout(context)
                activity.setContentView(host)
                var index = 0
                var size = 3
                var calls = 0
                val glue = ProgressTransportControlGlue(context, activity, object : PlayerAdapter() {
                    override fun play() = Unit
                    override fun pause() = Unit
                }, updateProgress = {}, openComments = {}, chooseEpisode = {},
                    playPreviousEpisode = { calls++ }, playNextEpisode = { calls++ },
                    hasPreviousEpisode = { EpisodePlaybackSequencePolicy.previousIndex(index, size) != null },
                    hasNextEpisode = { EpisodePlaybackSequencePolicy.nextIndex(index, size) != null },
                    open4kModePicker = {}, openSpeedPicker = {})
                glue.host = object : PlaybackGlueHost() {}
                val presenter = glue.playbackRowPresenter as PlaybackTransportRowPresenter
                val holder = presenter.onCreateViewHolder(host)
                host.addView(holder.view)
                presenter.onBindViewHolder(holder, glue.controlsRow)
                host.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
                host.layout(0, 0, 1920, 1080)
                val dock = host.findViewById<PrimaryControlsDock>(R.id.controls_dock)
                val row = dock.findViewById<ViewGroup>(R.id.control_bar)
                val previous = row.getChildAt(0) as ControlChip
                val play = row.getChildAt(1) as ControlChip
                val next = row.getChildAt(2) as ControlChip
                val speed = row.getChildAt(3) as ControlChip
                val actions = glue.controlsRow.primaryActionsAdapter
                fun disabled(chip: ControlChip) {
                    assertEquals(View.VISIBLE, chip.visibility)
                    assertFalse(chip.isEnabled)
                    assertTrue(chip.alpha in 0.3f..0.5f)
                    assertFalse(chip.isClickable)
                    assertFalse(chip.isFocusable)
                    assertFalse(chip.requestFocus())
                    assertFalse(chip.performClick())
                }
                disabled(previous)
                glue.onActionClicked(actions[0] as PlaybackControlsRow.SkipPreviousAction)
                assertEquals(0, calls)
                assertTrue(play.requestFocus())
                assertSame(next, play.focusSearch(View.FOCUS_RIGHT))
                assertTrue(next.requestFocus())
                glue.onActionClicked(actions[2] as PlaybackControlsRow.SkipNextAction)
                assertEquals(1, calls)
                index = 1
                glue.refreshEpisodeActions()
                assertTrue(previous.isEnabled && previous.isClickable && previous.isFocusable)
                assertEquals(1f, previous.alpha, 0f)
                assertTrue(next.hasFocus())
                size = 2 // Same index, shorter replacement line. Guard even a pending click.
                glue.onActionClicked(actions[2] as PlaybackControlsRow.SkipNextAction)
                assertEquals(1, calls)
                glue.refreshEpisodeActions()
                disabled(next)
                assertTrue(play.isFocused)
                assertSame(speed, play.focusSearch(View.FOCUS_RIGHT))
                assertTrue(speed.requestFocus())
                assertSame(play, speed.focusSearch(View.FOCUS_LEFT))
                assertTrue(previous.requestFocus())
                assertTrue(host.findViewById<SeekBar>(R.id.playback_progress).requestFocus())
                index = 0
                size = 1
                glue.refreshEpisodeActions()
                disabled(previous)
                disabled(next)
                val candidates = arrayListOf<View>()
                dock.addFocusables(candidates, View.FOCUS_DOWN, View.FOCUSABLES_ALL)
                assertEquals(listOf<View>(play), candidates)
                assertTrue(play.requestFocus())
                assertSame(speed, play.focusSearch(View.FOCUS_RIGHT))
                val tab = arrayListOf<View>()
                dock.addFocusables(tab, View.FOCUS_FORWARD, View.FOCUSABLES_ALL)
                assertEquals(listOf<View>(play, speed), tab)
                size = 2
                glue.refreshEpisodeActions()
                assertSame(next, play.focusSearch(View.FOCUS_RIGHT))
                assertTrue(next.isEnabled && next.isClickable && next.requestFocus())
                presenter.onUnbindViewHolder(holder)
                glue.host = null
            }
        }
    }

    @Test fun thinAndFocusedTracksShowTheVideoBehindAllThreeSections() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, androidx.leanback.R.style.Theme_Leanback)
            val host = FrameLayout(context).apply { isFocusable = true }
            val row = LayoutInflater.from(context).inflate(
                androidx.leanback.R.layout.lb_playback_transport_controls_row, host, true)
            val bar = row.findViewById<SeekBar>(androidx.leanback.R.id.playback_progress)
            PlayerProgressStyler.apply(row)
            host.measure(View.MeasureSpec.makeMeasureSpec(1280, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
            host.layout(0, 0, 1280, 720)
            bar.max = 100
            bar.progress = 40
            bar.setSecondaryProgress(70)
            val heights = listOf(host, bar).map { focus ->
                assertTrue(focus.requestFocus())
                assertEquals(focus == bar, bar.hasFocus())
                val bitmap = Bitmap.createBitmap(bar.width, bar.height, Bitmap.Config.ARGB_8888)
                bar.draw(Canvas(bitmap))
                val blue = bitmap.getPixel(bar.width / 5, bar.height / 2)
                val loaded = bitmap.getPixel(bar.width / 2, bar.height / 2)
                val rest = bitmap.getPixel(bar.width * 9 / 10, bar.height / 2)
                assertTrue(Color.blue(blue) > Color.red(blue) + 90)
                assertTrue(Color.alpha(blue) in 140..235)
                assertTrue(Color.alpha(loaded) in (Color.alpha(rest) + 1) until Color.alpha(blue))
                assertTrue(Color.alpha(rest) in 25..90)
                (0 until bar.height).count { Color.alpha(bitmap.getPixel(bar.width / 5, it)) > 0 }
            }
            assertTrue(heights.last() > heights.first())
        }
    }

    @Test fun durationStaysAlignedWithVisibleTrackAfterFocusAndRepeatedStyling() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            val context = ContextThemeWrapper(instrumentation.targetContext, androidx.leanback.R.style.Theme_Leanback)
            for (width in listOf(1280, 1920)) {
                val host = FrameLayout(context)
                val row = LayoutInflater.from(context).inflate(
                    androidx.leanback.R.layout.lb_playback_transport_controls_row, host, false)
                host.addView(row)
                val seek = row.findViewById<SeekBar>(androidx.leanback.R.id.playback_progress)
                val time = row.findViewById<TextView>(androidx.leanback.R.id.total_time)
                time.text = "1:23:45"
                repeat(2) {
                    PlayerProgressStyler.apply(row)
                    host.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY))
                    host.layout(0, 0, width, 720)
                    seek.requestFocus()
                    val seekBounds = Rect(0, 0, seek.width, seek.height)
                    val timeBounds = Rect(0, 0, time.width, time.height)
                    host.offsetDescendantRectToMyCoords(seek, seekBounds)
                    host.offsetDescendantRectToMyCoords(time, timeBounds)
                    val field = SeekBar::class.java.getDeclaredField("mBackgroundRect").apply { isAccessible = true }
                    val track = field.get(seek) as RectF
                    assertEquals((seekBounds.left + track.right).toDouble(), timeBounds.right.toDouble(), 1.0)
                }
            }
        }
    }
}
