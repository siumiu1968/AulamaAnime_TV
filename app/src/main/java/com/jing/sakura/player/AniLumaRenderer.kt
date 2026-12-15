package com.jing.sakura.player

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLExt
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES30.*
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.Process
import android.util.Log
import android.view.Surface
import androidx.media3.common.C
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.UnstableApi

/**
 * The video decoder writes to OES. All intermediate work stays on the source grid.
 * Only the final draw writes to the output surface. No CPU readback or render timer.
 */
@androidx.annotation.OptIn(UnstableApi::class)
internal class AniLumaRenderer(
    private val plan: Tv4kEffectPlan,
    private val realtek: Boolean,
    private val onReady: (Surface) -> Unit,
    private val onFailure: () -> Unit,
    private val onOverload: () -> Unit
) {
    @Volatile var frameRate = 0f
    @Volatile private var stopped = false
    private val main = Handler(Looper.getMainLooper())
    private val thread = HandlerThread("AniLuma-TV", Process.THREAD_PRIORITY_DISPLAY).apply { start() }
    private val worker = Handler(thread.looper)
    private val budget = TvGpuBudget()
    private var warned = false
    private var failed = false

    private val width = plan.sourceWidth
    private val height = plan.sourceHeight
    private var units = plan.units
    private val fused = plan.fused
    private val triple = plan.triple
    private val transform = FloatArray(16)
    private var display = EGL14.EGL_NO_DISPLAY
    private var context = EGL14.EGL_NO_CONTEXT
    private var window = EGL14.EGL_NO_SURFACE
    private var input: SurfaceTexture? = null
    private var decoder: Surface? = null
    private var oes = 0
    private var source = 0
    private var sourceFbo = 0
    private var detail = 0
    private var axial = 0
    private var detailFbo = 0
    private lateinit var decode: GlProgram
    private lateinit var residual: GlProgram
    private lateinit var present: GlProgram
    private var st = 0
    private var frames = 0
    private var timestamp = 0L

    fun start(surface: Surface) {
        worker.post {
            guard {
                display = GlUtil.getDefaultEglDisplay()
                context = GlUtil.createEglContext(
                    EGL14.EGL_NO_CONTEXT, display, 3, GlUtil.EGL_CONFIG_ATTRIBUTES_RGBA_8888
                )
                window = GlUtil.createEglSurface(display, surface, C.COLOR_TRANSFER_SDR, false)
                GlUtil.focusEglSurface(display, context, window, plan.targetWidth, plan.targetHeight)
                setupPrograms()
                GlUtil.checkGlError()
                val stream = SurfaceTexture(oes)
                input = stream
                stream.setDefaultBufferSize(width, height)
                stream.setOnFrameAvailableListener({ guard { render(it) } }, worker)
                val sink = Surface(stream)
                decoder = sink
                main.post { if (!stopped) onReady(sink) }
            }
        }
    }

    private fun setupPrograms() {
        oes = GlUtil.createExternalTexture()
        val direct = units == 0
        decode = GlProgram(
            AniLumaShaders.vertex,
            if (direct) AniLumaShaders.economical else AniLumaShaders.decode
        )
        st = decode.getUniformLocation("st")
        glUniform1i(decode.getUniformLocation("video"), 0)
        if (direct) {
            glUniform2f(decode.getUniformLocation("stepUV"), 1f / width, 1f / height)
            return
        }
        source = GlUtil.createTexture(width, height, false)
        sourceFbo = GlUtil.createFboForTexture(source)
        configureKernel()
        if (fused) return
        detail = GlUtil.createTexture(width, height, false)
        detailFbo = GlUtil.createFboForTexture(detail)
        if (triple) {
            axial = GlUtil.createTexture(width, height, false)
            glBindFramebuffer(GL_FRAMEBUFFER, detailFbo)
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT1, GL_TEXTURE_2D, axial, 0)
            glDrawBuffers(2, intArrayOf(GL_COLOR_ATTACHMENT0, GL_COLOR_ATTACHMENT1), 0)
            check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE)
        }
        present = GlProgram(
            AniLumaShaders.vertex,
            if (triple) AniLumaShaders.present3x else AniLumaShaders.present
        )
        glUniform1i(present.getUniformLocation("detail"), 1)
        if (triple) glUniform1i(present.getUniformLocation("axial"), 2)
        glUniform2f(present.getUniformLocation("dimensions"), width.toFloat(), height.toFloat())
        glUniform1i(present.getUniformLocation("source"), 0)
    }

    private fun configureKernel() {
        residual = GlProgram(AniLumaShaders.vertex, AniLumaShaders.residual(units, fused, triple))
        glUniform1i(residual.getUniformLocation("source"), 0)
        glUniform2f(residual.getUniformLocation("stepUV"), 1f / width, 1f / height)
        val gain = when {
            fused -> 1.0f
            triple -> 0.07f
            // Compensate for the extra filtering of the RTD2885P's 1080p graphics plane.
            realtek && height == 1080 -> 0.32f
            else -> 0.18f
        }
        glUniform1f(residual.getUniformLocation("gain"), gain)
    }

    fun setModel(channels: Int) {
        worker.post {
            guard {
                if (channels == units) return@guard
                units = channels
                residual.delete()
                configureKernel()
                budget.reset()
                warned = false
                // Also refresh the held frame when changing quality during pause.
                if (frames > 0) draw()
            }
        }
    }

    private fun render(stream: SurfaceTexture) {
        val begin = System.nanoTime()
        glActiveTexture(GL_TEXTURE0)
        stream.updateTexImage()
        val next = stream.timestamp
        if (next != 0L && next == timestamp && frames > 0) return
        timestamp = next
        stream.getTransformMatrix(transform)
        TvTextureCrop.align(transform, width, height)
        glViewport(0, 0, width, height)
        glBindFramebuffer(GL_FRAMEBUFFER, sourceFbo)
        glBindTexture(GL_TEXTURE_EXTERNAL_OES, oes)
        decode.use()
        glUniformMatrix4fv(st, 1, false, transform, 0)
        glDrawArrays(GL_TRIANGLES, 0, 3)
        if (units == 0) swap() else draw()
        frames++
        if (!warned && frames > 24) {
            val end = System.nanoTime()
            if (budget.record(end, end - begin, frameRate)) {
                warned = true
                main.post { if (!stopped) onOverload() }
            }
        }
    }

    private fun draw() {
        glActiveTexture(GL_TEXTURE0)
        glBindTexture(GL_TEXTURE_2D, source)
        if (!fused) {
            glBindFramebuffer(GL_FRAMEBUFFER, detailFbo)
            glViewport(0, 0, width, height)
            residual.use()
            glDrawArrays(GL_TRIANGLES, 0, 3)
            glActiveTexture(GL_TEXTURE1)
            glBindTexture(GL_TEXTURE_2D, detail)
            if (triple) {
                glActiveTexture(GL_TEXTURE2)
                glBindTexture(GL_TEXTURE_2D, axial)
            }
        }
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        glViewport(0, 0, plan.targetWidth, plan.targetHeight)
        if (fused) residual.use() else present.use()
        glDrawArrays(GL_TRIANGLES, 0, 3)
        swap()
    }

    private fun swap() {
        GlUtil.checkGlError()
        // The Realtek decoder queues ahead. A one-refresh delay evens out 24p cadence,
        // but at 60p it fills the swap chain. Never use media-relative PTS as a clock.
        val now = System.nanoTime()
        if (realtek && timestamp in (now - 50_000_000L)..(now + 90_000_000L)) {
            EGLExt.eglPresentationTimeANDROID(display, window, timestamp + if (units == 0) 0L else 16_000_000L)
        }
        check(EGL14.eglSwapBuffers(display, window))
    }

    private inline fun guard(block: () -> Unit) {
        if (stopped || failed) return
        try {
            block()
        } catch (error: Exception) {
            failed = true
            Log.w("AniLuma", "Frame processing failed", error)
            main.post { if (!stopped) onFailure() }
        }
    }

    fun close() {
        if (stopped) return
        stopped = true
        worker.post {
            input?.setOnFrameAvailableListener(null)
            decoder?.release()
            input?.release()
            if (window != EGL14.EGL_NO_SURFACE) runCatching { GlUtil.destroyEglSurface(display, window) }
            if (display != EGL14.EGL_NO_DISPLAY) {
                runCatching {
                    GlUtil.destroyEglContext(display, context.takeUnless { it == EGL14.EGL_NO_CONTEXT })
                }
            }
            thread.quitSafely()
        }
    }
}
