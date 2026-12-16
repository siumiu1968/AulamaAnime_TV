package com.jing.sakura.player

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import com.jing.sakura.TvOptions

internal const val DANMAKU_SCROLL_MS = 6800

/** Shared drawing only. The settings samples never enter the episode's cue list. */
internal class DanmakuPainter {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var alpha = 0
    private var height = 0f

    fun configure(width: Float, height: Float) {
        this.height = height
        alpha = TvOptions.opacity * 255 / 100
        paint.textSize = TvOptions.size * width / 960f
        paint.strokeWidth = 2.6f * width / 960f
    }

    fun draw(canvas: Canvas, text: String, x: Float, lane: Int, rgb: Int, bottom: Boolean = false) {
        val offset = lane * paint.textSize * 1.36f
        val y = if (bottom) height * .73f - offset else height * .095f + offset
        paint.style = Paint.Style.STROKE
        paint.color = Color.BLACK
        paint.alpha = alpha
        canvas.drawText(text, x, y, paint)
        paint.style = Paint.Style.FILL
        paint.color = (alpha shl 24) or rgb
        canvas.drawText(text, x, y, paint)
    }
}

/** One draw pass, on the playback clock. No per-message Views or wall-clock animations. */
internal class DanmakuView(context: Context, attrs: AttributeSet?) : View(context, attrs) {
    var position: () -> Long = { 0L }
    private val painter = DanmakuPainter()
    private val paint = painter.paint
    private data class Line(val cue: Cue, val lane: Int, val width: Float, val fixed: Boolean)
    private val live = ArrayList<Line>()
    private var cues = emptyList<Cue>()
    private var cursor = 0
    private var last = -1L
    private var running = false
    private var lanes = 0
    private val wake = Runnable { invalidate() }

    fun bind(font: Typeface?) { paint.typeface = font }
    fun setPlaying(playing: Boolean) {
        running = playing
        removeCallbacks(wake)
        if (cues.isNotEmpty()) invalidate()
    }
    fun submit(data: List<Cue>) {
        cues = data
        removeCallbacks(wake)
        reset()
        visibility = if (data.isEmpty()) GONE else VISIBLE
        invalidate()
    }
    private fun reset() {
        last = -1L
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
    override fun onDetachedFromWindow() { removeCallbacks(wake); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        if (cues.isEmpty() || width <= 0) return
        val now = position()
        val unit = width / 960f
        val speed = width.toFloat() / DANMAKU_SCROLL_MS
        if (last < 0 || now < last || now-last > 650) {
            live.clear()
            cursor = firstCue(cues, now-480)
        }
        last = now
        // All scrolling lines have the same speed, so a free entry edge stays collision free.
        for (i in live.lastIndex downTo 0) {
            val line = live[i]
            val age = now-line.cue.ms
            if (if (line.fixed) age >= 3650 else age*speed >= width+line.width) live.removeAt(i)
        }
        while (cursor < cues.size && cues[cursor].ms <= now) {
            val cue = cues[cursor++]
            val fixed = cue.type == "top" || cue.type == "bottom"
            val slot = (0 until lanes).firstOrNull { lane ->
                live.none { it.lane == lane && (fixed || it.fixed || (cue.ms-it.cue.ms)*speed < it.width+24*unit) }
            } ?: continue
            val text = if (fixed && paint.measureText(cue.text) > width*.91f)
                cue.copy(text = cue.text.take(paint.breakText(cue.text, true, width*.88f, null)) + "…") else cue
            live.add(Line(text, slot, paint.measureText(text.text), fixed))
        }
        for (i in live.indices) {
            val line = live[i]
            val x = if (line.fixed) (width-line.width)/2 else width-(now-line.cue.ms)*speed
            painter.draw(canvas, line.cue.text, x, line.lane, line.cue.rgb, line.cue.type == "bottom")
        }
        if (!running) return
        removeCallbacks(wake)
        if (live.isNotEmpty()) { if (TvOptions.constrained) postInvalidateDelayed(30L) else postInvalidateOnAnimation() }
        else if (cursor < cues.size) postDelayed(wake, ((cues[cursor].ms-now)/2).coerceIn(16,1000))
    }
}
