#version 300 es
//DEFINES
#ifndef VERTICAL
#extension GL_OES_EGL_image_external_essl3 : require
uniform highp samplerExternalOES video;
#else
uniform mediump sampler2D enlarged;
#endif
precision mediump float;
precision highp int;
in highp vec2 centerUV;
in highp vec4 pairX;
in highp vec4 pairY;
layout(location=0) out vec4 pixel;

// AniLuma4K android-tv/assets/window.glsl, SDR filters only. See notices/AniLuma4K.txt.
void main() {
#if FILTER == 11
#ifdef VERTICAL
    pixel = texture(enlarged, centerUV);
#else
    vec3 c = texture(video, centerUV).rgb;
    vec3 east = texture(video, pairX.xy).rgb;
    vec3 west = texture(video, pairX.zw).rgb;
    vec3 north = texture(video, pairY.xy).rgb;
    vec3 south = texture(video, pairY.zw).rgb;
    vec3 d = (4.*c - east - west - north - south) * .1278898;
    pixel = vec4(clamp(c + clamp(d, -.077, .077), 0., 1.), 1.);
#endif
#else
#ifdef VERTICAL
    vec4 cc = texture(enlarged, centerUV);
    vec4 aa = texture(enlarged, pairY.xy);
    vec4 bb = texture(enlarged, pairY.zw);
    vec3 c = cc.rgb, a = aa.rgb, b = bb.rgb;
#else
    vec3 c = texture(video, centerUV).rgb;
    vec3 a = texture(video, pairX.xy).rgb;
    vec3 b = texture(video, pairX.zw).rgb;
#endif
#if FILTER == 29
    // Carry BT.709 luma through the horizontal pass in the spare alpha channel.
#ifdef VERTICAL
    float yc = cc.a, ya = aa.a, yb = bb.a;
    highp float phase = fract(gl_FragCoord.y * .5) * 4. - 2.;
#define LUMA_DIFF dFdy
#else
    const vec3 y = vec3(.2126, .7152, .0722);
    float yc = dot(c, y), ya = dot(a, y), yb = dot(b, y);
    highp float phase = fract(gl_FragCoord.x * .5) * 4. - 2.;
#define LUMA_DIFF dFdx
#endif
    float d = (yc + yc) - (ya + yb);
    float room = max(0., abs(yb - ya) - abs(d));
    float k = clamp(d, -room, room);
    mediump float direction = phase;
    float correction = .04214*d + .05459*direction*LUMA_DIFF(d) + .25146*k;
    float adjust = clamp(correction, -.092, .092);
#ifdef VERTICAL
    pixel = vec4(c + adjust, 1.);
#else
    pixel = vec4(c, yc) + adjust;
#endif
#elif FILTER == 12
    vec3 d = (2.*c - a - b) * .1175429;
    pixel = vec4(c + clamp(d, -.049, .049), 1.);
#else
#error Unsupported filter
#endif
#endif
}
