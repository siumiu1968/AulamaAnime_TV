// Baseline 8-bit 4:2:0, ITU-T T.81 Annex K. FFmpeg's LGPL tables are part
// of the exact source tree used to build the shared libraries, not a JPEG codec.
#include <libavcodec/jpegtabs.h>

static const uint8_t quant[2][64] = {
    {16, 11,  10,  16, 24, 40, 51, 61, 12,  12,  14,  19,  26, 58, 60, 55,  14,  13,  16,  24, 40, 57,
     69, 56,  14,  17, 22, 29, 51, 87, 80,  62,  18,  22,  37, 58, 68, 109, 103, 77,  24,  35, 55, 64,
     81, 104, 113, 92, 49, 64, 78, 87, 103, 121, 120, 101, 72, 92, 95, 98,  112, 100, 103, 99},
    {17, 18, 24, 47, 99, 99, 99, 99, 18, 21, 26, 66, 99, 99, 99, 99, 24, 26, 56, 99, 99, 99,
     99, 99, 47, 66, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99,
     99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99, 99}};
#define BLOCKS (W * H / 64 * 3 / 2)
#define RECORDS (BLOCKS * (3 + 32) * 4)
static const int zig[64] = {0,  1,  8,  16, 9,  2,  3,  10, 17, 24, 32, 25, 18, 11, 4,  5,
                            12, 19, 26, 33, 40, 48, 41, 34, 27, 20, 13, 6,  7,  14, 21, 28,
                            35, 42, 49, 56, 57, 50, 43, 36, 29, 22, 15, 23, 30, 37, 44, 51,
                            58, 59, 52, 45, 38, 31, 39, 46, 53, 60, 61, 54, 47, 55, 62, 63};
typedef struct {
    uint32_t dc[2][12], ac[2][256];
    uint32_t fast[2][16 * 64];
    uint8_t header[1536];
    float scale[128];
    int size;
} Tables;
static uint8_t *put_dht(uint8_t *d, const uint8_t *bits, const uint8_t *values, int type,
                        uint32_t *lut) {
    int n = 0;
    for (int i = 1; i <= 16; i++)
        n += bits[i];
    *d++ = 0xff;
    *d++ = 0xc4;
    *d++ = 0;
    *d++ = n + 19;
    *d++ = type;
    memcpy(d, bits + 1, 16);
    d += 16;
    int code = 0, j = 0;
    for (int len = 1; len <= 16; len++) {
        for (int k = 0; k < bits[len]; k++) {
            int sym = values[j++];
            *d++ = sym;
            lut[sym] = (code++ << 8) | len;
        }
        code <<= 1;
    }
    return d;
}
JNIEXPORT jlong JNICALL METHOD(make)(JNIEnv *e, jclass k, jfloatArray dst) {
    if ((*e)->GetArrayLength(e, dst) < 128)
        return 0;
    Tables *a = calloc(1, sizeof(Tables));
    if (!a)
        return 0;
    static const uint8_t app[] = {255, 216, 255, 224, 0, 16, 'J', 'F', 'I', 'F',
                                  0,   1,   1,   0,   0, 1,  0,   1,   0,   0};
    static const uint8_t sof[] = {255, 192, 0, 17, 8,  H >> 8, H & 255, W >> 8, W & 255, 3,
                                  1,   34,  0, 2,  17, 1,      3,       17,     1};
    static const uint8_t sos[] = {255, 218, 0, 12, 3, 1, 0, 2, 17, 3, 17, 0, 63, 0};
    uint8_t *d = a->header;
    memcpy(d, app, sizeof(app));
    d += sizeof(app);
    for (int t = 0; t < 2; t++) {
        *d++ = 255;
        *d++ = 219;
        *d++ = 0;
        *d++ = 67;
        *d++ = t;
        for (int i = 0; i < 64; i++) {
            int v = (quant[t][zig[i]] * 20 + 50) / 100;
            *d++ = v;
            a->scale[64 * t + zig[i]] = 1.f / v;
        }
    }
    memcpy(d, sof, sizeof(sof));
    d += sizeof(sof);
    for (int t = 0; t < 2; t++) {
        d = put_dht(d, t ? ff_mjpeg_bits_dc_chrominance : ff_mjpeg_bits_dc_luminance, ff_mjpeg_val_dc,
                    t, a->dc[t]);
        d = put_dht(d, t ? ff_mjpeg_bits_ac_chrominance : ff_mjpeg_bits_ac_luminance,
                    t ? ff_mjpeg_val_ac_chrominance : ff_mjpeg_val_ac_luminance, 16 + t, a->ac[t]);
    }
    for (int t = 0; t < 2; t++)
        for (int r = 0; r < 16; r++)
            for (int x = -32; x <= 31; x++) {
                if (!x)
                    continue;
                int n = 32 - __builtin_clz((unsigned)abs(x));
                uint32_t h = a->ac[t][16 * r + n];
                uint32_t pieces = ((h >> 8) << n) | ((x + (x >> 31)) & ((1u << n) - 1));
                a->fast[t][r * 64 + (x + 32)] = (pieces << 5) | ((h & 255) + n);
            }
    memcpy(d, sos, sizeof(sos));
    d += sizeof(sos);
    a->size = (int)(d - a->header);
    (*e)->SetFloatArrayRegion(e, dst, 0, 128, a->scale);
    return (jlong)(uintptr_t)a;
}
JNIEXPORT void JNICALL METHOD(drop)(JNIEnv *e, jclass k, jlong handle) {
    free((void *)(uintptr_t)handle);
}
typedef struct {
    uint8_t *out;
    uint32_t hold;
    int filled;
} Writer;
static inline __attribute__((always_inline)) void flush(Writer *w, uint32_t v) {
    if (__builtin_expect(((v & 0x80808080u) & ((~v) - 0x01010101u)) == 0, 1)) {
        v = __builtin_bswap32(v);
        memcpy(w->out, &v, 4);
        w->out += 4;
    } else {
        for (int i = 24; i >= 0; i -= 8) {
            uint8_t x = (uint8_t)(v >> i);
            *w->out++ = x;
            if (x == 255)
                *w->out++ = 0;
        }
    }
}
static inline __attribute__((always_inline)) void pack(Writer *w, uint32_t bits, int n) {
    unsigned rem = 32 - w->filled;
    if (rem > n) {
        w->hold = (w->hold << n) | bits;
        w->filled += n;
    } else {
        unsigned left = n - rem;
        uint32_t o = (w->hold << rem) | (bits >> left);
        flush(w, o);
        w->hold = bits;
        w->filled = left;
    }
}
static inline __attribute__((always_inline)) void symbol(Writer *w, const uint32_t *table, int run,
                                                         int v) {
    int sign = v >> 31;
    unsigned a = (v ^ sign) - sign;
    int n = a ? 32 - __builtin_clz(a) : 0;
    uint32_t h = table[run + n];
    pack(w, ((h >> 8) << n) | ((v + sign) & ((1u << n) - 1)), (h & 255) + n);
}
static inline __attribute__((always_inline)) int encblock(Writer *w, const uint32_t *hdr,
                                                          const int16_t *coefs, int prev,
                                                          const uint32_t *dc, const uint32_t *ac,
                                                          const uint32_t *fast) {
    int now = (int32_t)hdr[0];
    if (__builtin_expect((unsigned)(now + 1023u) > 2046u || (hdr[1] & 1u), 0))
        return INT32_MAX;
    symbol(w, dc, 0, now - prev);
    int last = 0;
    for (int k = 0; k < 2; k++) {
        uint32_t bits = hdr[k + 1];
        while (bits) {
            int i = k * 32 + __builtin_ctz(bits);
            int run = i - last - 1;
            while (run >= 16) {
                uint32_t z = ac[240];
                pack(w, z >> 8, z & 255);
                run -= 16;
            }
            int v = coefs[i];
            if (__builtin_expect(!v || (unsigned)(v + 1023) > 2046u, 0))
                return INT32_MAX;
            if (__builtin_expect((unsigned)(v + 32) < 64u, 1)) {
                uint32_t entry = fast[run * 64 + v + 32];
                pack(w, entry >> 5, entry & 31);
            } else
                symbol(w, ac, run << 4, v);
            last = i;
            bits &= bits - 1;
        }
    }
    if (last < 63) {
        uint32_t z = ac[0];
        pack(w, z >> 8, z & 255);
    }
    return now;
}
JNIEXPORT jint JNICALL METHOD(entropy)(JNIEnv *e, jclass k, jlong handle, jobject data, jobject out) {
    Tables *t = (void *)(uintptr_t)handle;
    uint32_t *hdr = (*e)->GetDirectBufferAddress(e, data);
    uint8_t *dest = (*e)->GetDirectBufferAddress(e, out);
    if (!t || !hdr || !dest || (*e)->GetDirectBufferCapacity(e, data) < RECORDS ||
        (*e)->GetDirectBufferCapacity(e, out) < 4096)
        return -1;
    uint8_t *end = dest + (*e)->GetDirectBufferCapacity(e, out) - 3072;
    const int16_t *blocks = (const int16_t *)(hdr + BLOCKS * 3);
    memcpy(dest, t->header, t->size);
    Writer bw = {dest + t->size, 0, 0};
    int cy = 0, cu = 0, cv = 0;
    for (int i = 0; i < BLOCKS; i += 6) {
        if (i + 18 < BLOCKS) {
            __builtin_prefetch(hdr + 36, 0, 0);
            __builtin_prefetch(blocks + 768, 0, 0);
            __builtin_prefetch(blocks + 896, 0, 0);
        }
        if (bw.out >= end)
            return -2;
        for (int k = 0; k < 4; k++) {
            cy = encblock(&bw, hdr + 3 * k, blocks + 64 * k, cy, t->dc[0], t->ac[0], t->fast[0]);
            if (cy == INT32_MAX)
                return -3;
        }
        cu = encblock(&bw, hdr + 12, blocks + 256, cu, t->dc[1], t->ac[1], t->fast[1]);
        cv = encblock(&bw, hdr + 15, blocks + 320, cv, t->dc[1], t->ac[1], t->fast[1]);
        if (cu == INT32_MAX || cv == INT32_MAX)
            return -3;
        hdr += 18;
        blocks += 384;
    }
    if (bw.filled % 8) {
        int n = 8 - (bw.filled % 8);
        pack(&bw, (1u << n) - 1, n);
    }
    for (int i = bw.filled - 8; i >= 0; i -= 8) {
        uint8_t x = (bw.hold >> i) & 255;
        *bw.out++ = x;
        if (x == 255)
            *bw.out++ = 0;
    }
    *bw.out++ = 255;
    *bw.out++ = 217;
    return bw.out - dest;
}
