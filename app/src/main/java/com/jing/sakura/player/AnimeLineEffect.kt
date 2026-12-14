package com.jing.sakura.player

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect

/** One source-sized pass. Let the final presentation matrix do the scale. */
@androidx.annotation.OptIn(UnstableApi::class)
internal object AnimeLineEffect : GlEffect {
    override fun isNoOp(inputWidth: Int, inputHeight: Int) =
        inputWidth > 1920 || inputHeight > 1080

    override fun toGlShaderProgram(context: Context, useHdr: Boolean): BaseGlShaderProgram =
        try { LineProgram(useHdr) }
        catch (error: GlUtil.GlException) { throw VideoFrameProcessingException.from(error) }

    private class LineProgram(private val hdr: Boolean) : BaseGlShaderProgram(hdr, 1) {
        private val program = GlProgram(VERTEX, FRAGMENT).apply {
            setBufferAttribute("vertex", GlUtil.getNormalizedCoordinateBounds(), 4)
        }

        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            // Bypass extended-range content and large frames, even on adaptive changes.
            val strength = if (hdr || isNoOp(inputWidth, inputHeight)) 0f else .34f
            program.setFloatsUniform("stepUV", floatArrayOf(1f / inputWidth, 1f / inputHeight))
            program.setFloatUniform("gain", strength)
            return Size(inputWidth, inputHeight)
        }

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) {
            try {
                program.use()
                program.setSamplerTexIdUniform("frame", inputTexId, 0)
                program.bindAttributesAndUniforms()
                GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                GlUtil.checkGlError()
            } catch (error: GlUtil.GlException) {
                throw VideoFrameProcessingException.from(error, presentationTimeUs)
            }
        }

        override fun release() {
            try { program.delete() }
            catch (error: GlUtil.GlException) { throw VideoFrameProcessingException.from(error) }
            finally { super.release() }
        }
    }

    private const val VERTEX = """
        attribute vec4 vertex;
        varying highp vec2 uv;
        void main() {
            gl_Position = vertex;
            uv = 0.5 * (vertex.xy + 1.0);
        }
    """
    private const val FRAGMENT = """
        precision mediump float;
        varying highp vec2 uv;
        uniform sampler2D frame;
        uniform highp vec2 stepUV;
        uniform float gain;
        float luma(vec3 rgb) { return dot(rgb, vec3(0.2126, 0.7152, 0.0722)); }
        void main() {
            vec4 c = texture2D(frame, uv);
            if (gain == 0.0) { gl_FragColor = c; return; }
            float y = luma(c.rgb);
            vec4 ring = vec4(luma(texture2D(frame, uv - vec2(stepUV.x, 0.0)).rgb),
                             luma(texture2D(frame, uv + vec2(stepUV.x, 0.0)).rgb),
                             luma(texture2D(frame, uv - vec2(0.0, stepUV.y)).rgb),
                             luma(texture2D(frame, uv + vec2(0.0, stepUV.y)).rgb));
            vec2 lo = min(ring.xy, ring.zw);
            vec2 hi = max(ring.xy, ring.zw);
            float low = min(y, min(lo.x, lo.y));
            float high = max(y, max(hi.x, hi.y));
            float detail = (y - dot(ring, vec4(0.25))) * gain * smoothstep(0.025, 0.15, high - low);
            float delta = clamp(detail, max(low - y, -0.045), min(high - y, 0.045));
            gl_FragColor = vec4(clamp(c.rgb + delta, 0.0, 1.0), c.a);
        }
    """
}
