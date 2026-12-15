package com.jing.sakura.player.sr

import android.content.res.AssetManager
import android.opengl.EGL14.*
import android.opengl.EGLConfig
import android.opengl.GLES31.*
import androidx.annotation.RequiresApi
import java.io.Closeable
import java.nio.ByteBuffer
import kotlin.math.cos
import kotlin.math.sqrt

/** This context is only used for compute. Video is displayed by the decoder, never by EGL. */
@RequiresApi(31)
internal class SrCompute(private val shared: Boolean) : Closeable {
    private var display = EGL_NO_DISPLAY
    private var context = EGL_NO_CONTEXT
    private var surface = EGL_NO_SURFACE
    private var tables = 0L
    private val slots = mutableListOf<Slot>()

    fun open(assets: AssetManager) {
        display = eglGetDisplay(EGL_DEFAULT_DISPLAY)
        check(eglInitialize(display, null, 0, null, 0))
        val configs = arrayOfNulls<EGLConfig>(1)
        val attrs = intArrayOf(EGL_RENDERABLE_TYPE, 0x40, EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
            EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_NONE)
        check(eglChooseConfig(display, attrs, 0, configs, 0, 1, IntArray(1), 0))
        val config = checkNotNull(configs[0])
        context = eglCreateContext(display, config, EGL_NO_CONTEXT,
            intArrayOf(EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE), 0)
        surface = eglCreatePbufferSurface(display, config,
            intArrayOf(EGL_WIDTH, 1, EGL_HEIGHT, 1, EGL_NONE), 0)
        check(eglMakeCurrent(display, surface, surface, context))
        if (shared) check(glGetString(GL_RENDERER).contains("Mali-G57", ignoreCase = true))
        val shader = glCreateShader(GL_COMPUTE_SHADER)
        glShaderSource(shader, assets.open("sr/hybrid.glsl").bufferedReader().use { it.readText() })
        glCompileShader(shader)
        val ok = IntArray(1)
        glGetShaderiv(shader, GL_COMPILE_STATUS, ok, 0)
        check(ok[0] != 0) { glGetShaderInfoLog(shader) }
        val program = glCreateProgram()
        glAttachShader(program, shader)
        glLinkProgram(program)
        glDeleteShader(shader)
        glGetProgramiv(program, GL_LINK_STATUS, ok, 0)
        check(ok[0] != 0) { glGetProgramInfoLog(program) }
        glUseProgram(program)

        val factors = FloatArray(128)
        tables = SrNative.make(factors)
        check(tables != 0L)
        // Fold the normalization for the Arai–Agui–Nakajima transform into the quantizer.
        val scale = DoubleArray(8) { if (it == 0) 1.0 else sqrt(2.0) * cos(it * Math.PI / 16) }
        for (k in factors.indices) factors[k] /= (8 * scale[k % 8] * scale[k / 8 % 8]).toFloat()
        glUniform1fv(glGetUniformLocation(program, "Q[0]"), factors.size, factors, 0)
        val planes = intArrayOf(0, 0, 0)
        glGenTextures(planes.size, planes, 0)
        listOf("src", "cb", "cr").forEachIndexed { i, name ->
            glActiveTexture(GL_TEXTURE1 + i)
            glUniform1i(glGetUniformLocation(program, name), 1 + i)
            glBindTexture(GL_TEXTURE_2D, planes[i])
            val filter = if (i == 0) GL_NEAREST else GL_LINEAR
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE)
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE)
            glTexStorage2D(GL_TEXTURE_2D, 1, GL_R8, if (i == 0) 1920 else 960, if (i == 0) 1080 else 540)
        }
        glActiveTexture(GL_TEXTURE0)
        checkGl()
    }

    fun allocate(): Slot = Slot().also { slots.add(it); it.allocate() }

    inner class Slot {
        private var name = 0
        private var storage = 0L
        private var fence = 0L
        private var mapped: ByteBuffer? = null

        fun allocate() {
            val names = intArrayOf(0)
            glGenBuffers(1, names, 0)
            name = names[0]
            glBindBuffer(GL_SHADER_STORAGE_BUFFER, name)
            if (shared) {
                storage = SrNative.storage()
                check(storage != 0L) { "No shared GPU buffer" }
            } else {
                glBufferData(GL_SHADER_STORAGE_BUFFER, COEFFICIENT_BYTES, null, GL_STREAM_READ)
            }
            checkGl()
        }

        fun submit(decoder: Long, index: Int) {
            check(mapped == null && fence == 0L)
            check(SrNative.upload(decoder, index))
            glBindBufferBase(GL_SHADER_STORAGE_BUFFER, 0, name)
            glDispatchCompute(120, 135, 1)
            glMemoryBarrier(GL_BUFFER_UPDATE_BARRIER_BIT or GL_SHADER_STORAGE_BARRIER_BIT)
            fence = glFenceSync(GL_SYNC_GPU_COMMANDS_COMPLETE, 0)
            glFlush()
            checkGl()
            check(fence != 0L)
        }

        fun map() {
            val result = glClientWaitSync(fence, 0, 2_000_000_000L)
            check(result == GL_ALREADY_SIGNALED || result == GL_CONDITION_SATISFIED) { "GPU wait: $result" }
            glDeleteSync(fence)
            fence = 0L
            mapped = if (shared) SrNative.lock(storage) else {
                glBindBuffer(GL_SHADER_STORAGE_BUFFER, name)
                glMapBufferRange(GL_SHADER_STORAGE_BUFFER, 0, COEFFICIENT_BYTES, GL_MAP_READ_BIT) as ByteBuffer?
            }
            checkGl()
            check(mapped?.capacity() == COEFFICIENT_BYTES)
        }

        // Called by one entropy worker after map(), before unmap(), with no graphics calls.
        fun encode(packet: ByteBuffer): Int =
            SrNative.entropy(tables, checkNotNull(mapped), packet).also { check(it > 0) { "JPEG size: $it" } }

        fun unmap() {
            if (mapped == null) return
            mapped = null
            if (shared) SrNative.unlock(storage) else {
                glBindBuffer(GL_SHADER_STORAGE_BUFFER, name)
                check(glUnmapBuffer(GL_SHADER_STORAGE_BUFFER))
            }
        }

        fun release() {
            if (fence != 0L) glDeleteSync(fence)
            unmap()
            glDeleteBuffers(1, intArrayOf(name), 0)
            if (storage != 0L) SrNative.freeBuffer(storage)
        }
    }

    override fun close() {
        if (tables != 0L) SrNative.drop(tables)
        slots.forEach { runCatching { it.release() } }
        if (display !== EGL_NO_DISPLAY) {
            eglMakeCurrent(display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT)
            if (surface !== EGL_NO_SURFACE) eglDestroySurface(display, surface)
            if (context !== EGL_NO_CONTEXT) eglDestroyContext(display, context)
            eglTerminate(display)
            eglReleaseThread()
        }
    }

    private fun checkGl() {
        val error = glGetError()
        check(error == GL_NO_ERROR) { "GL error 0x${error.toString(16)}" }
    }

    companion object {
        private const val COEFFICIENT_BYTES = 3840 * 2160 / 64 * 3 / 2 * 35 * 4
    }
}
