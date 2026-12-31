package com.jing.sakura.player

import android.content.Context
import android.graphics.*
import android.os.SystemClock
import android.util.AttributeSet
import android.util.LruCache
import android.view.View
import com.jing.sakura.TvOptions
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong

internal const val DANMAKU_SCROLL_MS = 6800

/**
 * Monotonic vsync-interpolated clock anchored to the player's position.
 * Eliminates micro-judder caused by discrete ExoPlayer audio-clock updates while staying
 * tightly locked to seeks, pauses, stalls, and playback rate changes.
 */
internal class DanmakuSmoothClock {
    private var initialized = false
    private var smoothMs = 0.0
    private var lastPlayerMs = 0L
    private var lastFrameNanos = 0L

    fun reset() {
        initialized = false
        smoothMs = 0.0
        lastPlayerMs = 0L
        lastFrameNanos = 0L
    }

    fun sample(playerPosMs: Long, nowNanos: Long, running: Boolean, speed: Float = 1f): Long {
        val clampedPos = playerPosMs.coerceAtLeast(0L)
        if (!initialized || !running) {
            initialized = true
            smoothMs = clampedPos.toDouble()
            lastPlayerMs = clampedPos
            lastFrameNanos = nowNanos
            return clampedPos
        }
        val jumpedBack = clampedPos < lastPlayerMs - 40L
        val bigJump = abs(clampedPos - smoothMs) > 220.0
        if (jumpedBack || bigJump) {
            smoothMs = clampedPos.toDouble()
            lastPlayerMs = clampedPos
            lastFrameNanos = nowNanos
            return clampedPos
        }
        val dtMs = ((nowNanos - lastFrameNanos) / 1_000_000.0).coerceIn(0.0, 64.0)
        val rate = speed.takeIf { it.isFinite() && it > 0f }?.coerceIn(0.25f, 4f) ?: 1f
        val prev = smoothMs
        var next = prev + dtMs * rate
        if (clampedPos != lastPlayerMs) {
            val drift = clampedPos.toDouble() - next
            if (abs(drift) > 8.0) next += drift * 0.25
        }
        // Stay monotonic during steady playback, and never drift far ahead if playback stalls.
        smoothMs = next.coerceIn(prev, clampedPos.toDouble() + 320.0)
        lastPlayerMs = clampedPos
        lastFrameNanos = nowNanos
        return smoothMs.roundToLong()
    }
}

/**
 * Shared danmaku text renderer.
 *
 * Rasterizes each cue ONCE at 100% full opacity (rounded black outline followed by opaque solid
 * fill) into an offscreen ARGB_8888 sprite, then composites the flattened sprite with the user's
 * opacity setting. This eliminates semi-transparent inner-stroke bleed, bright CJK contour
 * intersections, and hollow/shattered-glass cores on bright scenes while making 60fps scrolling
 * a single bilinear-filtered GPU texture blit per message.
 */
internal class DanmakuPainter {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        strokeMiter = 2f
        color = Color.BLACK
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val blitPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    private data class SpriteKey(val text: String, val rgb: Int)
    private data class Sprite(val bitmap: Bitmap, val padX: Float, val baselineY: Float)

    private val cache = object : LruCache<SpriteKey, Sprite>(SPRITE_CACHE_LIMIT) {
        override fun entryRemoved(evicted: Boolean, key: SpriteKey, oldValue: Sprite, newValue: Sprite?) {
            // Keep GC lifecycle safe even if a display list still references the previous frame.
        }
    }

    private var alpha = 255
    private var height = 0f
    private var cachedTextSize = 0f
    private var cachedStrokeWidth = 0f
    private var cachedTypeface: Typeface? = null

    fun configure(width: Float, height: Float) {
        this.height = height
        alpha = (TvOptions.opacity * 255 / 100).coerceIn(0, 255)
        val textSize = (TvOptions.size * width / 960f).coerceAtLeast(1f)
        // Outer halo is half of strokeWidth because the 100% opaque fill cleanly overwrites the
        // inner half. 3.2px total gives a crisp ~1.6px rounded outline with zero inner bleed.
        val strokeWidth = (3.2f * width / 960f).coerceAtLeast(1f)
        paint.textSize = textSize
        paint.strokeWidth = strokeWidth
        strokePaint.textSize = textSize
        strokePaint.strokeWidth = strokeWidth
        fillPaint.textSize = textSize
        val tf = paint.typeface
        if (strokePaint.typeface !== tf) {
            strokePaint.typeface = tf
            fillPaint.typeface = tf
        }
        if (textSize != cachedTextSize || strokeWidth != cachedStrokeWidth || tf !== cachedTypeface) {
            cache.evictAll()
            cachedTextSize = textSize
            cachedStrokeWidth = strokeWidth
            cachedTypeface = tf
        }
    }

    fun clearCache() {
        cache.evictAll()
    }

    private fun spriteFor(text: String, rgb: Int): Sprite? {
        if (text.isEmpty() || paint.textSize <= 1f) return null
        val tf = paint.typeface
        if (tf !== cachedTypeface) {
            strokePaint.typeface = tf
            fillPaint.typeface = tf
            cache.evictAll()
            cachedTypeface = tf
        }
        val colorRgb = rgb and 0xFFFFFF
        val key = SpriteKey(text, colorRgb)
        cache.get(key)?.let { return it }

        val textWidth = paint.measureText(text)
        if (!textWidth.isFinite() || textWidth <= 0f) return null
        val fm = fillPaint.fontMetrics
        val pad = ceil(strokePaint.strokeWidth * 0.85f + 2f)
        val bmpW = ceil(textWidth + pad * 2f).toInt().coerceIn(1, MAX_SPRITE_WIDTH)
        val bmpH = ceil((fm.descent - fm.ascent) + pad * 2f).toInt().coerceIn(1, MAX_SPRITE_HEIGHT)
        val baseline = pad - fm.ascent

        val bitmap = runCatching { Bitmap.createBitmap(bmpW, bmpH, Bitmap.Config.ARGB_8888) }.getOrNull()
            ?: return null
        val offscreen = Canvas(bitmap)
        // Render BOTH stroke and fill at 100% full opacity (alpha=255) so fill completely
        // overwrites the inner stroke and eliminates CJK self-overlap brightening.
        strokePaint.color = Color.BLACK
        strokePaint.alpha = 255
        offscreen.drawText(text, pad, baseline, strokePaint)
        fillPaint.color = (0xFF shl 24) or colorRgb
        fillPaint.alpha = 255
        offscreen.drawText(text, pad, baseline, fillPaint)

        return Sprite(bitmap, pad, baseline).also { cache.put(key, it) }
    }

    fun draw(canvas: Canvas, text: String, x: Float, lane: Int, rgb: Int, bottom: Boolean = false) {
        if (alpha <= 0 || text.isEmpty()) return
        val offset = lane * paint.textSize * 1.36f
        val y = if (bottom) height * .73f - offset else height * .095f + offset
        val sprite = spriteFor(text, rgb)
        if (sprite != null) {
            blitPaint.alpha = alpha
            canvas.drawBitmap(sprite.bitmap, x - sprite.padX, y - sprite.baselineY, blitPaint)
            return
        }
        // Fallback if bitmap allocation fails on extreme memory pressure: isolate via saveLayerAlpha
        // so stroke and fill still composite at full opacity before applying transparency.
        val textW = paint.measureText(text)
        val fm = fillPaint.fontMetrics
        val pad = strokePaint.strokeWidth + 4f
        val saved = canvas.saveLayerAlpha(x - pad, y + fm.ascent - pad, x + textW + pad, y + fm.descent + pad, alpha)
        strokePaint.color = Color.BLACK
        strokePaint.alpha = 255
        canvas.drawText(text, x, y, strokePaint)
        fillPaint.color = (0xFF shl 24) or (rgb and 0xFFFFFF)
        fillPaint.alpha = 255
        canvas.drawText(text, x, y, fillPaint)
        canvas.restoreToCount(saved)
    }

    private companion object {
        const val SPRITE_CACHE_LIMIT = 96
        const val MAX_SPRITE_WIDTH = 3840
        const val MAX_SPRITE_HEIGHT = 256
    }
}

/** One draw pass, on the interpolated playback clock. No per-message Views or wall-clock drift. */
internal class DanmakuView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    var position: () -> Long = { 0L }
    var playbackSpeed: () -> Float = { 1f }
    var elapsedNanos: () -> Long = SystemClock::elapsedRealtimeNanos
    private val painter = DanmakuPainter()
    private val paint = painter.paint
    private val smoothClock = DanmakuSmoothClock()
    private data class Line(val cue: Cue, val lane: Int, val width: Float, val fixed: Boolean)
    private val live = ArrayList<Line>()
    private val cues = ArrayList<Cue>()
    private val attribution by lazy {
        BitmapFactory.decodeResource(resources, com.jing.sakura.R.drawable.google_translate_attribution)
    }
    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val badgeRect = RectF()
    private var badgeEpisode: EnglishEpisode? = null
    private var badgeStartedMs = -1L
    private var cursor = 0
    private var last = -1L
    private var running = false
    private var lanes = 0
    private val wake = Runnable { invalidate() }

    fun bind(font: Typeface?) {
        paint.typeface = font
        painter.clearCache()
    }
    fun setPlaying(playing: Boolean) {
        running = playing
        if (!playing) smoothClock.reset()
        removeCallbacks(wake)
        if (cues.isNotEmpty()) invalidate()
    }
    fun submit(data: List<Cue>) {
        cues.clear()
        cues.addAll(data)
        removeCallbacks(wake)
        reset()
        visibility = if (data.isEmpty()) GONE else VISIBLE
        invalidate()
    }
    // A newly translated batch must not restart comments that are already moving.
    fun append(data: List<Cue>) {
        if (data.isEmpty()) return
        val first = cues.isEmpty()
        for (cue in data) {
            var index = firstCue(cues, cue.ms)
            while (index < cues.size && cues[index].ms == cue.ms && !cues[index].text.equals(cue.text, true)) index++
            if (index == cues.size || cues[index].ms != cue.ms) cues.add(index, cue)
            else if (!cue.translated) cues[index] = cue
        }
        if (first) reset() else cursor = firstCue(cues, last + 1)
        removeCallbacks(wake)
        visibility = VISIBLE
        invalidate()
    }

    fun beginCommentEpisode(episode: EnglishEpisode) {
        // The backup line can number the same episode differently after a prologue.
        val key = episode.subtitleOn(1) ?: episode
        if (key == badgeEpisode) return
        badgeEpisode = key
        badgeStartedMs = -1L
    }

    private fun drawAttribution(canvas: Canvas, unit: Float, elapsedMs: Long) {
        if (badgeStartedMs < 0L) {
            if (live.none { it.cue.translated }) return
            badgeStartedMs = elapsedMs
        }
        // Playback time can freeze, jump or run at 2×. The notice uses real elapsed time.
        val fadeMs = elapsedMs - badgeStartedMs - 3_000L
        if (fadeMs >= 400L) return
        if (!running || live.isEmpty()) {
            if (fadeMs < 0L) postInvalidateDelayed(-fadeMs) else postInvalidateOnAnimation()
        }
        val opacity = 1f - fadeMs.coerceAtLeast(0L) / 400f
        val h = 12f * unit
        val right = width - 18f * unit
        val top = 9f * unit
        val pad = 3f * unit
        badgeRect.set(right - h * attribution.width / attribution.height, top, right, top + h)
        badgePaint.color = Color.BLACK
        badgePaint.alpha = (179 * opacity).roundToInt()
        canvas.drawRoundRect(badgeRect.left - pad * 2, top - pad, right + pad * 2, top + h + pad,
            pad, pad, badgePaint)
        badgePaint.alpha = (255 * opacity).roundToInt()
        canvas.drawBitmap(attribution, null, badgeRect, badgePaint)
    }

    private fun reset() {
        last = -1L
        smoothClock.reset()
        live.clear()
        applySettings()
    }
    // Adjust the text already on screen without replaying cues or restarting the clock.
    fun applySettings() {
        lanes = TvOptions.lanes
        for (i in live.lastIndex downTo 0) if (live[i].lane >= lanes) live.removeAt(i)
        val oldSize = paint.textSize
        painter.configure(width.toFloat(), height.toFloat())
        if (paint.textSize != oldSize) {
            for (i in live.indices) live[i] = live[i].copy(width = paint.measureText(live[i].cue.text))
        }
        if (cues.isNotEmpty()) invalidate()
    }
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = reset()
    override fun onDetachedFromWindow() {
        removeCallbacks(wake)
        painter.clearCache()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (cues.isEmpty() || width <= 0) return
        val elapsed = elapsedNanos()
        val now = smoothClock.sample(position(), elapsed, running, playbackSpeed())
        val unit = width / 960f
        val speed = width.toFloat() / DANMAKU_SCROLL_MS
        if (last < 0 || now < last || now - last > 650) {
            live.clear()
            cursor = firstCue(cues, now - 480)
        }
        last = now
        // All scrolling lines have the same speed, so a free entry edge stays collision free.
        for (i in live.lastIndex downTo 0) {
            val line = live[i]
            val age = now - line.cue.ms
            if (if (line.fixed) age >= 3650 else age * speed >= width + line.width) live.removeAt(i)
        }
        while (cursor < cues.size && cues[cursor].ms <= now) {
            val cue = cues[cursor++]
            val fixed = cue.type == "top" || cue.type == "bottom"
            val slot = (0 until lanes).firstOrNull { lane ->
                live.none { it.lane == lane && (fixed || it.fixed || (cue.ms - it.cue.ms) * speed < it.width + 24 * unit) }
            } ?: continue
            val text = if (fixed && paint.measureText(cue.text) > width * .91f)
                cue.copy(text = cue.text.take(paint.breakText(cue.text, true, width * .88f, null)) + "…") else cue
            live.add(Line(text, slot, paint.measureText(text.text), fixed))
        }
        for (i in live.indices) {
            val line = live[i]
            val x = if (line.fixed) (width - line.width) / 2 else width - (now - line.cue.ms) * speed
            painter.draw(canvas, line.cue.text, x, line.lane, line.cue.rgb, line.cue.type == "bottom")
        }
        drawAttribution(canvas, unit, elapsed / 1_000_000L)
        if (!running) return
        removeCallbacks(wake)
        if (live.isNotEmpty()) {
            // Blitting cached sprites is GPU-cheap: always follow display vsync for silky 60fps scroll.
            postInvalidateOnAnimation()
        } else if (cursor < cues.size) {
            postDelayed(wake, ((cues[cursor].ms - now) / 2).coerceIn(16, 1000))
        }
    }
}
