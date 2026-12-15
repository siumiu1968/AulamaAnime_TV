package com.jing.sakura.player

internal object AniLumaShaders {
    const val vertex = """#version 300 es
        out highp vec2 uv;
        void main() {
            uv = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
            gl_Position = vec4(uv * 2.0 - 1.0, 0., 1.);
        }
    """
    private const val head = """
        precision mediump float;
        in highp vec2 uv;
        layout(location = 0) out vec4 pixel;
    """
    const val decode = """#version 300 es
        #extension GL_OES_EGL_image_external_essl3 : require
    """ + head + """
        uniform samplerExternalOES video;
        uniform highp mat4 st;
        void main() {
            vec3 rgb = texture(video, (st * vec4(uv,0.,1.)).xy).rgb;
            pixel = vec4(rgb, dot(rgb, vec3(0.2126,0.7152,0.0722)));
        }
    """
    fun residual(units: Int, fused: Boolean, triple: Boolean): String {
        val model = if (triple) when (units) {
            32 -> AniLumaKernel.triple32
            16 -> AniLumaKernel.triple16
            8 -> AniLumaKernel.triple8
            else -> error("Invalid kernel")
        } else when (units) {
            32 -> AniLumaKernel.double32
            16 -> AniLumaKernel.double16
            8 -> AniLumaKernel.double8
            else -> error("Invalid kernel")
        }
        val flags = if (triple) "#define TRIPLE\n" else if (fused) "#define FUSED\n" else ""
        return "#version 300 es\n" + flags + head + model + residualPass
    }

    private const val residualPass = """
        #ifdef TRIPLE
        layout(location = 1) out vec4 axialPixel;
        #endif
        uniform sampler2D source;
        uniform highp vec2 stepUV;
        uniform float gain;
        void main() {
            highp vec2 x = vec2(stepUV.x,0.), y = vec2(0.,stepUV.y);
            vec4 center = texture(source, uv);
            float c = center.a;
            vec4 a = vec4(texture(source, uv-x-y).a, texture(source, uv-y).a,
                          texture(source, uv+x-y).a, texture(source, uv-x).a) - c;
            vec4 b = vec4(texture(source, uv+x).a, texture(source, uv-x+y).a,
                          texture(source, uv+y).a, texture(source, uv+x+y).a) - c;
            vec4 lo = min(a,b), hi = max(a,b);
            vec2 low = min(lo.xy,lo.zw), high = max(hi.xy,hi.zw);
            float l = min(min(low.x,low.y),0.), h = max(max(high.x,high.y),0.);
            float range = h-l;
            vec4 sides = vec4(a.y, a.w, b.x, b.z);
            float lap = -dot(sides, vec4(0.25));
            float edge = smoothstep(0.025, 0.13, range);
            vec4 hv = vec4(a.yy, b.zz) + vec4(a.w, b.x, a.w, b.x);
            vec4 diagonal = vec4(a.x, a.z, b.y, b.w);
            #ifdef TRIPLE
                vec4 axes;
                vec4 diff = predict(a, b, range + 0.075, axes);
                vec4 base = (hv * 2.0 + diagonal) / 9.0;
                vec4 crossBase = sides / 3.0;
                vec4 crossDiff = crossBase + edge * (axes + clamp(lap * gain, -0.065, 0.065));
                axialPixel = (clamp(crossDiff, vec4(l), vec4(h)) - crossBase) * 1.4 + 0.501960784;
            #else
                vec4 diff = predict(a, b, range + 0.075);
                vec4 base = hv * 0.1875 + diagonal * 0.0625;
            #endif
            #ifdef FUSED
                float recover = dot(diff, vec4(gain * 0.25));
                float local = edge * (recover + 0.10 * lap);
                pixel = vec4(center.rgb + clamp(local, max(-0.08, l), min(0.08, h)), 1.);
            #else
                vec4 target = base + edge * (diff + clamp(lap * gain, -0.065, 0.065));
                vec4 detail = clamp(target, vec4(l), vec4(h)) - base;
                pixel = detail * 1.6 + 0.501960784;
            #endif
        }
    """

    // 3x uses two source-size RGBA targets. Corners and axial values share the hidden layer.
    const val present3x = "#version 300 es\n" + head + """
        uniform sampler2D source;
        uniform sampler2D detail;
        uniform sampler2D axial;
        uniform highp vec2 dimensions;
        void main() {
            highp vec2 pos = uv * dimensions;
            vec4 corners = (texelFetch(detail, ivec2(pos), 0) - 0.501960784) * 0.625;
            vec4 sides = (texelFetch(axial, ivec2(pos), 0) - 0.501960784) / 1.4;
            vec2 f = clamp(3.0 * fract(pos) - 1.5, -1.0, 1.0);
            vec2 side = step(vec2(0.0), f);
            vec2 row = mix(corners.xy, corners.zw, side.y);
            float corner = mix(row.x, row.y, side.x);
            float x = mix(sides.y, sides.z, side.x);
            float y = mix(sides.x, sides.w, side.y);
            float c = dot(sides, vec4(0.21));
            float d = mix(mix(c, x, abs(f.x)), mix(y, corner, abs(f.x)), abs(f.y));
            pixel = vec4(texture(source, uv).rgb + d, 1.);
        }
    """

    // One draw straight from the decoder for high-rate video. Keep the sampling
    // offsets in the same cropped/rotated texture space as the centre texel.
    const val economical = """#version 300 es
        #extension GL_OES_EGL_image_external_essl3 : require
    """ + head + """
        uniform samplerExternalOES video;
        uniform highp mat4 st;
        uniform highp vec2 stepUV;
        float luma(vec3 c) { return dot(c, vec3(0.2126,0.7152,0.0722)); }
        void main() {
            highp vec2 p = (st * vec4(uv,0.,1.)).xy;
            highp vec2 x = st[0].xy * stepUV.x, y = st[1].xy * stepUV.y;
            vec3 rgb = texture(video,p).rgb;
            float c = luma(rgb);
            vec4 ring = vec4(luma(texture(video,p-x).rgb),luma(texture(video,p+x).rgb),
                             luma(texture(video,p-y).rgb),luma(texture(video,p+y).rgb));
            vec2 a = min(ring.xy,ring.zw), b = max(ring.xy,ring.zw);
            float lo = min(min(a.x,a.y),c), hi = max(max(b.x,b.y),c);
            float d = (c - dot(ring,vec4(0.25))) * smoothstep(0.025,0.12,hi-lo) * 0.58;
            pixel = vec4(rgb + clamp(d,max(-0.06,lo-c),min(0.06,hi-c)),1.);
        }
    """

    const val present = "#version 300 es\n" + head + """
        uniform sampler2D source;
        uniform sampler2D detail;
        uniform highp vec2 dimensions;
        void main() {
            highp vec2 pos = uv*dimensions;
            vec4 residual = texelFetch(detail, ivec2(pos), 0);
            vec2 f = clamp(2.0 * fract(pos) - 0.5, 0.0, 1.0);
            vec2 row = mix(residual.xy, residual.zw, f.y);
            float d = (mix(row.x,row.y,f.x)-0.501960784)*0.625;
            pixel = vec4(texture(source, uv).rgb + d, 1.);
        }
    """
}
