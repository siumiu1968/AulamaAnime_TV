#version 300 es
//DEFINES
#ifndef VERTICAL
uniform highp mat4 st;
#endif
uniform highp vec2 srcStep;
out highp vec2 centerUV;
out highp vec4 pairX;
out highp vec4 pairY;
void main() {
    vec2 uv = vec2(float((gl_VertexID << 1) & 2), float(gl_VertexID & 2));
    gl_Position = vec4(uv * 2. - 1., 0., 1.);
#ifdef VERTICAL
    centerUV = uv;
#else
    centerUV = (st * vec4(uv, 0., 1.)).xy;
#endif
    vec2 d = srcStep;
    pairX = centerUV.xyxy + vec4(-d.x, 0., d.x, 0.);
    pairY = centerUV.xyxy + vec4(0., -d.y, 0., d.y);
}
