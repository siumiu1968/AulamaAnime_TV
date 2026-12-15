#version 310 es
precision mediump float;
precision highp int;
layout(local_size_x=4,local_size_y=8) in;
layout(std430,binding=0) writeonly buffer OutPlanes {uint planes[];};
uniform sampler2D src;
// Tiny student trained using synthetic contours and Anime4K x2 S. See notices/Anime4K.txt.
vec4 predict(vec4 a,vec4 b,float span){
    vec4 diff = -vec4(-0.4417781,-0.4414142,-0.4806128,-0.3373041) * span;
    vec4 z0 = max(vec4(0.), mat4(-0.1146850,0.1862726,-0.2042685,-0.1320564,0.2598931,0.2561422,-0.0986439,-0.1752181,-0.1683041,0.2926684,-0.6290464,-0.2737865,-1.1415675,0.3475822,-0.3747208,0.6297421) * a + mat4(0.8508076,0.2728184,-0.5857683,-0.7665053,-0.1499284,0.1302832,-0.2372694,0.0392037,-0.3401009,0.3451200,-0.2668227,-0.1313446,-0.0308257,0.2559615,-1.1465939,-0.8746343) * b + vec4(-0.3953128,1.6215996,-0.5047459,-0.4189228) * span);
    diff += mat4(-0.2494909,0.3937328,-0.4520590,0.2132871,-0.4377274,-0.3503792,-0.1387378,-0.0872796,-0.6306142,0.1915620,-0.0820402,0.5099921,0.3401005,-0.2575825,0.3893022,-0.2096348) * z0;
    vec4 z4 = max(vec4(0.), mat4(-0.2886327,0.1442135,-0.0960592,-0.2187108,0.2240168,0.3432559,0.3217061,0.0608567,-0.4757937,0.9201653,0.8672777,-0.5037917,-1.0372617,0.3775958,0.2569167,-0.1658125) * a + mat4(0.2423174,0.3716661,0.3142920,-0.3676608,-0.3580782,0.2706130,0.2001688,-0.0963217,-0.3691663,0.0402161,-0.0881223,-0.1533704,-0.4619029,0.6281522,0.4240845,-0.7460656) * b + vec4(-0.4319722,0.4349886,-0.3430557,0.3123970) * span);
    diff += mat4(0.2839245,-0.4172494,0.4554958,-0.1869946,0.3928072,0.2287283,-0.2979231,-0.2099330,-0.3046484,-0.3009225,0.4243397,0.1101655,0.3110585,0.0872810,-0.4034688,-0.3343603) * z4;
    return diff;
}

vec4 fine(vec3 lhs,vec3 m,vec3 rhs){
   float c=m.y;
   vec4 a=vec4(lhs.x,m.x,rhs.x,lhs.y)-c;
   vec4 b=vec4(rhs.y,lhs.z,m.z,rhs.z)-c;
   vec4 lo=min(a,b),hi=max(a,b);
   vec2 ll=min(lo.xy,lo.zw), hh=max(hi.xy,hi.zw);
   float l=min(min(ll.x,ll.y),0.),h=max(max(hh.x,hh.y),0.);
   vec4 hv=vec4(a.yy,b.zz)+vec4(a.w,b.x,a.w,b.x);
   vec4 base=hv*0.1875+vec4(a.x,a.z,b.y,b.w)*0.0625;
   float range=h-l;
   vec4 diff=predict(a,b,range+.075);
   // Quarter-phase kernel, fitted to band-limited spatial frequencies. Use it
   // on textures; reserve the learned contour residual for coherent edges.
   vec4 d=vec4(a.x,a.z,b.y,b.w);
   vec4 band=hv*.215928-hv.wzyx*.119466+d*.001512+d.wzyx*.052192-(d.yxwz+d.zwxy)*.035779;
   vec2 g=abs(vec2(b.x-a.w,b.z-a.y)*2.+vec2(d.y+d.w-d.x-d.z,d.z+d.w-d.x-d.y));
   float w=smoothstep(.14,.48,range)*mix(.27,1.,smoothstep(.7*range+.001,3.25*range+.004,max(g.x,g.y)));
   return c+clamp(mix(band,base+diff,w),vec4(l),vec4(h));
}
vec3 column(int x,ivec3 y){
    vec3 result=vec3(texelFetch(src,ivec2(x,y.x),0).r,texelFetch(src,ivec2(x,y.y),0).r,texelFetch(src,ivec2(x,y.z),0).r);
   return (result*255.-16.)/219.;
}
uniform highp float Q[128];
const int zz[64]=int[64](
0,1,8,16,9,2,3,10,17,24,32,25,18,11,4,5,12,19,26,33,40,48,41,34,
27,20,13,6,7,14,21,28,35,42,49,56,57,50,43,36,29,22,15,23,30,37,
44,51,58,59,52,45,38,31,39,46,53,60,61,54,47,55,62,63);
shared vec3 tmp[256];
shared uvec3 maps[32];
void dct(inout vec3 a,inout vec3 b,inout vec3 c,inout vec3 d,inout vec3 e,inout vec3 f,inout vec3 g,inout vec3 h) {
    vec3 ab=a+h,ah=a-h,bc=b+g,bg=b-g,cd=c+f,cf=c-f,de=d+e,dx=d-e;
    vec3 t0=ab+de,t1=bc+cd,t2=bc-cd,t3=ab-de;
    a=t0+t1;e=t0-t1;
    vec3 z=(t2+t3)*0.70710678;
    c=t3+z;g=t3-z;
    vec3 u=dx+cf,v=cf+bg,w=bg+ah;
    vec3 z5=(u-w)*0.38268343;
    vec3 z2=u*0.5411961+z5,z4=w*1.30656296+z5,z3=v*.70710678;
    vec3 zp=ah+z3,zm=ah-z3;
    f=zm+z2;d=zm-z2;b=zp+z4;h=zp-z4;
}
uniform sampler2D cb;
uniform sampler2D cr;
shared vec2 chroma[128];
float splitColor(int x,int y,int at){
    highp vec2 st=(vec2(x,y)+.5)/vec2(1920.,1080.);
    vec2 t=(vec2(textureLod(cb,st,0.).r,textureLod(cr,st,0.).r)*255.-128.)/224.;
    float adjust=dot(t,vec2(.101581,.196076));
    chroma[at]=(vec2(1.8556,1.5748)*t-adjust)*vec2(.564334,.713267)+.50196078;
    return adjust;
}
void main(){
    int x=int(gl_LocalInvocationID.x),y=int(gl_LocalInvocationID.y);
    int i=int(gl_GlobalInvocationID.x)*4,j=int(gl_GlobalInvocationID.y);
    int base=(j/8*240+i/8)*6+(x&1);
    int r=x*64+8*y;
    ivec3 rows=ivec3(max(j-1,0),j,min(j+1,1079));
    vec3 u0=column(max(i-1,0),rows),u1=column(i,rows),u2=column(i+1,rows);
    vec3 u3=column(i+2,rows),u4=column(i+3,rows),u5=column(min(i+4,1919),rows);
    vec4 s0=fine(u0,u1,u2),s1=fine(u1,u2,u3),s2=fine(u2,u3,u4),s3=fine(u3,u4,u5);
    int ci=(y*4+x)*4;
    s0=clamp(s0+splitColor(i,j,ci),0.,1.);
    s1=clamp(s1+splitColor(i+1,j,ci+1),0.,1.);
    s2=clamp(s2+splitColor(i+2,j,ci+2),0.,1.);
    s3=clamp(s3+splitColor(i+3,j,ci+3),0.,1.);
    barrier();
    int ch=x&1,c0=ci&(~7);
    vec3 a=vec3(s0.xz,chroma[c0+0][ch])*255.-128.;
    vec3 b=vec3(s0.yw,chroma[c0+1][ch])*255.-128.;
    vec3 c=vec3(s1.xz,chroma[c0+2][ch])*255.-128.;
    vec3 d=vec3(s1.yw,chroma[c0+3][ch])*255.-128.;
    vec3 e=vec3(s2.xz,chroma[c0+4][ch])*255.-128.;
    vec3 f=vec3(s2.yw,chroma[c0+5][ch])*255.-128.;
    vec3 g=vec3(s3.xz,chroma[c0+6][ch])*255.-128.;
    vec3 h=vec3(s3.yw,chroma[c0+7][ch])*255.-128.;
    dct(a,b,c,d,e,f,g,h);
    tmp[r]=a;tmp[r+1]=b;tmp[r+2]=c;tmp[r+3]=d;tmp[r+4]=e;tmp[r+5]=f;tmp[r+6]=g;tmp[r+7]=h;
    barrier();
    int l=x*64+y;
    vec3 r0=tmp[l],r1=tmp[l+8],r2=tmp[l+16],r3=tmp[l+24];
    vec3 r4=tmp[l+32],r5=tmp[l+40],r6=tmp[l+48],r7=tmp[l+56];
    a=vec3(r0.x,r4.x,r0.z);b=vec3(r0.y,r4.y,r1.z);
    c=vec3(r1.x,r5.x,r2.z);d=vec3(r1.y,r5.y,r3.z);
    e=vec3(r2.x,r6.x,r4.z);f=vec3(r2.y,r6.y,r5.z);
    g=vec3(r3.x,r7.x,r6.z);h=vec3(r3.y,r7.y,r7.z);
    dct(a,b,c,d,e,f,g,h);
    barrier();
    #define STORE(k,val) tmp[l+k*8]=round(clamp(val*vec3(Q[y+k*8],Q[y+k*8],Q[64+y+k*8]),-1023.,1023.))
    STORE(0,a);STORE(1,b);STORE(2,c);STORE(3,d);
    STORE(4,e);STORE(5,f);STORE(6,g);STORE(7,h);
    barrier();
    int off=583200+base*32+y*4;
    uvec3 mask=uvec3(0u);
    for(int k=0;k<4;k++){
        int s=y*8+k*2;
        ivec3 v=ivec3(tmp[x*64+zz[s]]);
        ivec3 w=ivec3(tmp[x*64+zz[s+1]]);
        if(s==0){
           planes[base*3]=uint(v.x);planes[base*3+6]=uint(v.y);planes[base*3+12]=uint(v.z);
           v=ivec3(0);
        }
        uvec3 pairs=(uvec3(v)&65535u)|(uvec3(w)<<16);
        if(pairs.x!=0u)planes[off+k]=pairs.x;
        if(pairs.y!=0u)planes[off+k+64]=pairs.y;
        if(pairs.z!=0u)planes[off+k+128]=pairs.z;
        uvec3 bits=uvec3(notEqual(v,ivec3(0))) | (uvec3(notEqual(w,ivec3(0)))<<1);
        mask|=bits<<(k*2);
    }
    maps[x*8+y]=mask;
    barrier();
    if(y<2){
       int v=x*8+y*4;
       uvec3 bits=maps[v]|(maps[v+1]<<8)|(maps[v+2]<<16)|(maps[v+3]<<24);
       planes[base*3+1+y]=bits.x;planes[base*3+7+y]=bits.y;planes[base*3+13+y]=bits.z;
    }
}
