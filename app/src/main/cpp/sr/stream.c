// H.264 access units are demuxed and timestamped by Media3. This code never opens a URL.
#include <jni.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <android/hardware_buffer.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl31.h>
#include <GLES2/gl2ext.h>
#include <libavcodec/avcodec.h>
#include <libavutil/mem.h>
#include <libavutil/cpu.h>

#define METHOD(n) Java_com_jing_sakura_player_sr_SrNative_##n
#define W 3840
#define H 2160
#define SLOTS 3
#include "jpeg.h"

typedef struct {
    AVCodecContext *codec;
    AVFrame *frame[SLOTS];
    AVPacket *packet;
} Decoder;

static void destroy(Decoder *d) {
    if (!d)
        return;
    for (int i = 0; i < SLOTS; i++)
        av_frame_free(&d->frame[i]);
    av_packet_free(&d->packet);
    avcodec_free_context(&d->codec);
    free(d);
}

JNIEXPORT void JNICALL METHOD(closeDecoder)(JNIEnv *env, jclass cls, jlong h) {
    destroy((Decoder *)(intptr_t)h);
}

JNIEXPORT jlong JNICALL METHOD(openDecoder)(JNIEnv *env, jclass cls, jbyteArray csd) {
    int size = (*env)->GetArrayLength(env, csd);
    const AVCodec *codec = avcodec_find_decoder(AV_CODEC_ID_H264);
    if (!codec || !(av_get_cpu_flags() & AV_CPU_FLAG_NEON) || size <= 0 || size > 65536)
        return 0;
    Decoder *d = calloc(1, sizeof(*d));
    if (!d)
        return 0;
    AVCodecContext *ctx = d->codec = avcodec_alloc_context3(codec);
    d->packet = av_packet_alloc();
    if (!ctx || !d->packet)
        goto fail;
    for (int i = 0; i < SLOTS; i++) {
        d->frame[i] = av_frame_alloc();
        if (!d->frame[i])
            goto fail;
    }
    ctx->thread_count = 2;
    ctx->thread_type = FF_THREAD_FRAME | FF_THREAD_SLICE;
    ctx->max_pixels = 1920 * 1200;
    ctx->pkt_timebase = (AVRational){1, 1000000};
    ctx->extradata_size = size;
    ctx->extradata = av_mallocz(size + AV_INPUT_BUFFER_PADDING_SIZE);
    if (!ctx->extradata)
        goto fail;
    (*env)->GetByteArrayRegion(env, csd, 0, size, (jbyte *)ctx->extradata);
    if ((*env)->ExceptionCheck(env) || avcodec_open2(ctx, codec, NULL) < 0)
        goto fail;
    return (jlong)(intptr_t)d;
fail:
    destroy(d);
    return 0;
}

JNIEXPORT void JNICALL METHOD(flushDecoder)(JNIEnv *env, jclass cls, jlong h) {
    Decoder *d = (Decoder *)(intptr_t)h;
    // The graphics thread may still own some frame references from the previous seek.
    avcodec_flush_buffers(d->codec);
}

JNIEXPORT jint JNICALL METHOD(send)(JNIEnv *env, jclass cls, jlong h, jobject data, jint size,
                                    jlong pts) {
    Decoder *d = (Decoder *)(intptr_t)h;
    if (!d)
        return -1;
    int rc;
    if (size == 0) {
        rc = avcodec_send_packet(d->codec, NULL);
    } else {
        if (size < 4 || size > (*env)->GetDirectBufferCapacity(env, data))
            return -1;
        uint8_t *bytes = (*env)->GetDirectBufferAddress(env, data);
        // The Media3 AVC extractors emit Annex B, including MP4 length-prefix conversion.
        if (!bytes || bytes[0] || bytes[1] || !(bytes[2] == 1 || (!bytes[2] && bytes[3] == 1)))
            return -1;
        rc = av_new_packet(d->packet, size);
        if (rc < 0)
            return rc;
        memcpy(d->packet->data, bytes, size);
        d->packet->pts = pts;
        rc = avcodec_send_packet(d->codec, d->packet);
        av_packet_unref(d->packet);
    }
    return rc == AVERROR(EAGAIN) ? 1 : rc;
}

// Never overload PTS with status codes. Zero and negative timestamps are valid.
JNIEXPORT jint JNICALL METHOD(receive)(JNIEnv *env, jclass cls, jlong h, jint slot, jlongArray pts) {
    Decoder *d = (Decoder *)(intptr_t)h;
    if (!d || slot < 0 || slot >= SLOTS || (*env)->GetArrayLength(env, pts) < 1)
        return -1;
    AVFrame *f = d->frame[slot];
    int rc = avcodec_receive_frame(d->codec, f);
    if (rc == AVERROR(EAGAIN))
        return 0;
    if (rc == AVERROR_EOF)
        return 2;
    if (rc < 0)
        return rc;
    if (f->width != 1920 || f->height != 1080 || f->format != AV_PIX_FMT_YUV420P ||
        f->pts == AV_NOPTS_VALUE || f->decode_error_flags ||
        (f->flags & (AV_FRAME_FLAG_CORRUPT | AV_FRAME_FLAG_INTERLACED)) ||
        f->color_range == AVCOL_RANGE_JPEG ||
        (f->color_primaries != AVCOL_PRI_BT709 && f->color_primaries != AVCOL_PRI_UNSPECIFIED) ||
        (f->colorspace != AVCOL_SPC_BT709 && f->colorspace != AVCOL_SPC_UNSPECIFIED) ||
        (f->color_trc != AVCOL_TRC_BT709 && f->color_trc != AVCOL_TRC_UNSPECIFIED))
        return -1;
    jlong time = f->pts;
    (*env)->SetLongArrayRegion(env, pts, 0, 1, &time);
    return 1;
}

JNIEXPORT jboolean JNICALL METHOD(upload)(JNIEnv *env, jclass cls, jlong h, jint slot) {
    Decoder *d = (Decoder *)(intptr_t)h;
    if (!d || slot < 0 || slot >= SLOTS)
        return JNI_FALSE;
    AVFrame *f = d->frame[slot];
    int ok = 1;
    for (int k = 0; k < 3; k++) {
        int width = k ? 960 : 1920, rows = k ? 540 : 1080;
        if (!f->data[k] || f->linesize[k] < width) {
            ok = 0;
            break;
        }
        glActiveTexture(GL_TEXTURE1 + k);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, f->linesize[k]);
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, width, rows, GL_RED, GL_UNSIGNED_BYTE, f->data[k]);
    }
    glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
    glActiveTexture(GL_TEXTURE0);
    av_frame_unref(f);
    return ok ? JNI_TRUE : JNI_FALSE;
}

// One 4K coefficient buffer per in-flight job. No GPU-to-CPU copies on supported Mali drivers.
JNIEXPORT jlong JNICALL METHOD(storage)(JNIEnv *env, jclass cls) {
    PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC client =
        (PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC)eglGetProcAddress("eglGetNativeClientBufferANDROID");
    PFNGLBUFFERSTORAGEEXTERNALEXTPROC bind =
        (PFNGLBUFFERSTORAGEEXTERNALEXTPROC)eglGetProcAddress("glBufferStorageExternalEXT");
    if (!bind || !client)
        return 0;
    AHardwareBuffer_Desc desc = {.width = RECORDS,
                                 .height = 1,
                                 .layers = 1,
                                 .format = AHARDWAREBUFFER_FORMAT_BLOB,
                                 .usage = AHARDWAREBUFFER_USAGE_GPU_DATA_BUFFER |
                                          AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN};
    AHardwareBuffer *b = NULL;
    if (AHardwareBuffer_allocate(&desc, &b) || !b)
        return 0;
    EGLClientBuffer cb = client(b);
    if (!cb) {
        AHardwareBuffer_release(b);
        return 0;
    }
    bind(GL_SHADER_STORAGE_BUFFER, 0, RECORDS, cb, GL_MAP_READ_BIT);
    return (jlong)(uintptr_t)b;
}

JNIEXPORT jobject JNICALL METHOD(lock)(JNIEnv *env, jclass cls, jlong handle) {
    AHardwareBuffer *b = (AHardwareBuffer *)(uintptr_t)handle;
    void *ptr = NULL;
    if (!b || AHardwareBuffer_lock(b, AHARDWAREBUFFER_USAGE_CPU_READ_OFTEN, -1, NULL, &ptr) || !ptr)
        return NULL;
    jobject buffer = (*env)->NewDirectByteBuffer(env, ptr, RECORDS);
    if (!buffer)
        AHardwareBuffer_unlock(b, NULL);
    return buffer;
}

JNIEXPORT void JNICALL METHOD(unlock)(JNIEnv *env, jclass cls, jlong handle) {
    AHardwareBuffer_unlock((AHardwareBuffer *)(uintptr_t)handle, NULL);
}

JNIEXPORT void JNICALL METHOD(freeBuffer)(JNIEnv *env, jclass cls, jlong handle) {
    AHardwareBuffer_release((AHardwareBuffer *)(uintptr_t)handle);
}
