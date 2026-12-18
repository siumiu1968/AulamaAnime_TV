package com.jing.sakura.player.sr

import android.content.res.AssetManager
import android.graphics.SurfaceTexture
import android.opengl.EGL14.*
import android.opengl.EGLExt
import android.opengl.GLES11Ext.GL_TEXTURE_EXTERNAL_OES
import android.opengl.GLES30.*
import android.view.Surface
import androidx.annotation.RequiresApi
import com.jing.sakura.player.Tv4kMode
import java.io.Closeable

/** Owned by the GL thread. The Leanback window stays at its original layout size. */
@RequiresApi(34)
internal class StreamerWindow : Closeable {
    private class Filter(val horizontal: Int, val vertical: Int, val matrix: Int, val texture: Int, val width: Int)
    private var display = EGL_NO_DISPLAY
    private var context = EGL_NO_CONTEXT
    private var window = EGL_NO_SURFACE
    private val filters = mutableMapOf<Int, Filter>()
    private val transform = FloatArray(16)
    private val value = IntArray(1)
    private var framebuffer = 0
    private var bound = 0
    private var srcWidth = 1920
    private var srcHeight = 1080
    private var outX = 0
    private var outY = 0
    private var outWidth = 3840
    private var outHeight = 2160

    fun open(
        assets: AssetManager,
        surface: Surface,
        source: SurfaceTexture,
        initial: Tv4kMode,
        sourceWidth: Int = 1920,
        sourceHeight: Int = 1080,
        pixelAspect: Float = 1f
    ) {
        srcWidth = sourceWidth.coerceIn(320, 1920)
        srcHeight = sourceHeight.coerceIn(240, 1080)
        val viewport = SrSupport.streamerOutputViewport(srcWidth, srcHeight, pixelAspect)
        outX = viewport[0]
        outY = viewport[1]
        outWidth = viewport[2]
        outHeight = viewport[3]
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY)
        check(eglInitialize(display, null, 0, null, 0))
        val configs = arrayOfNulls<android.opengl.EGLConfig>(1)
        val attributes = intArrayOf(EGL_RENDERABLE_TYPE, 0x40, EGL_SURFACE_TYPE, EGL_WINDOW_BIT,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_NONE)
        check(eglChooseConfig(display, attributes, 0, configs, 0, 1, value, 0))
        val config = checkNotNull(configs[0])
        context = eglCreateContext(display, config, EGL_NO_CONTEXT,
            intArrayOf(EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE), 0)
        check(context != EGL_NO_CONTEXT)
        window = eglCreateWindowSurface(display, config, surface, intArrayOf(EGL_NONE), 0)
        check(window != EGL_NO_SURFACE && eglMakeCurrent(display, window, window, context))
        check(eglQuerySurface(display, window, EGL_WIDTH, value, 0) && value[0] == 3840)
        check(eglQuerySurface(display, window, EGL_HEIGHT, value, 0) && value[0] == 2160)
        check(eglSwapInterval(display, 1))
        glGetIntegerv(GL_MAX_TEXTURE_SIZE, value, 0)
        check(value[0] >= 3840)
        glActiveTexture(GL_TEXTURE0)
        glGenTextures(1, value, 0)
        source.attachToGLContext(value[0])
        sampling(GL_TEXTURE_EXTERNAL_OES)
        glGenFramebuffers(1, value, 0)
        framebuffer = value[0]
        glClearColor(0f, 0f, 0f, 1f)

        // Prepare the cheaper programs and both buffer sizes before displaying frame one.
        val vertex = assets.open("sr/streamer.vert").bufferedReader().use { it.readText() }
        val fragment = assets.open("sr/streamer.frag").bufferedReader().use { it.readText() }
        val full = if (initial != Tv4kMode.FAST) intermediate(outWidth, srcHeight) else 0
        val light = intermediate(srcWidth, srcHeight)
        var mode = initial
        while (mode.streamerFilter != 0) {
            val id = mode.streamerFilter
            val define = "#define FILTER $id\n"
            val first = program(vertex, fragment, define, "video")
            val second = program(vertex, fragment, define + "#define VERTICAL\n", "enlarged")
            val matrix = glGetUniformLocation(first, "st")
            check(matrix >= 0)
            filters[id] = if (id == 11) Filter(first, second, matrix, light, srcWidth)
                else Filter(first, second, matrix, full, outWidth)
            mode = mode.fallback()
        }
        check(glGetError() == GL_NO_ERROR)
    }

    private fun sampling(type: Int) {
        glTexParameteri(type, GL_TEXTURE_MIN_FILTER, GL_LINEAR)
        glTexParameteri(type, GL_TEXTURE_MAG_FILTER, GL_LINEAR)
        glTexParameteri(type, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
        glTexParameteri(type, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
    }

    private fun intermediate(width: Int, height: Int): Int {
        glGenTextures(1, value, 0)
        glBindTexture(GL_TEXTURE_2D, value[0])
        glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, width, height)
        sampling(GL_TEXTURE_2D)
        return value[0]
    }

    private fun program(vertex: String, fragment: String, defines: String, sampler: String): Int {
        val id = glCreateProgram()
        fun add(type: Int, source: String) {
            val shader = glCreateShader(type)
            glShaderSource(shader, source.replace("//DEFINES", defines))
            glCompileShader(shader)
            glGetShaderiv(shader, GL_COMPILE_STATUS, value, 0)
            check(value[0] != 0) { glGetShaderInfoLog(shader) }
            glAttachShader(id, shader)
            glDeleteShader(shader)
        }
        add(GL_VERTEX_SHADER, vertex)
        add(GL_FRAGMENT_SHADER, fragment)
        glLinkProgram(id)
        glGetProgramiv(id, GL_LINK_STATUS, value, 0)
        check(value[0] != 0) { glGetProgramInfoLog(id) }
        glUseProgram(id)
        glUniform1i(glGetUniformLocation(id, sampler), 0)
        val stepLoc = glGetUniformLocation(id, "srcStep")
        if (stepLoc >= 0) glUniform2f(stepLoc, 1.25f / srcWidth.toFloat(), 1.25f / srcHeight.toFloat())
        return id
    }

    fun draw(source: SurfaceTexture, mode: Tv4kMode) {
        val filter = checkNotNull(filters[mode.streamerFilter])
        glBindFramebuffer(GL_FRAMEBUFFER, framebuffer)
        if (bound != filter.texture) {
            bound = filter.texture
            glBindTexture(GL_TEXTURE_2D, bound)
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, bound, 0)
            check(glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE)
        }
        source.getTransformMatrix(transform)
        glViewport(0, 0, filter.width, srcHeight)
        glUseProgram(filter.horizontal)
        glUniformMatrix4fv(filter.matrix, 1, false, transform, 0)
        glClear(GL_COLOR_BUFFER_BIT)
        glDrawArrays(GL_TRIANGLES, 0, 3)
        glBindFramebuffer(GL_FRAMEBUFFER, 0)
        if (outX != 0 || outY != 0) {
            glViewport(0, 0, 3840, 2160)
            glClear(GL_COLOR_BUFFER_BIT)
        }
        glViewport(outX, outY, outWidth, outHeight)
        glUseProgram(filter.vertical)
        if (outX == 0 && outY == 0) glClear(GL_COLOR_BUFFER_BIT)
        glDrawArrays(GL_TRIANGLES, 0, 3)
        check(glGetError() == GL_NO_ERROR)
    }

    fun present(dueNs: Long) {
        check(EGLExt.eglPresentationTimeANDROID(display, window, dueNs))
        check(eglSwapBuffers(display, window))
    }

    override fun close() {
        if (display == EGL_NO_DISPLAY) return
        eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)
        if (window != EGL_NO_SURFACE) eglDestroySurface(display, window)
        if (context != EGL_NO_CONTEXT) eglDestroyContext(display, context)
        eglReleaseThread()
        eglTerminate(display)
        display = EGL_NO_DISPLAY
    }
}
