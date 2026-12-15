package com.jing.sakura.player.sr;

import androidx.annotation.Keep;
import java.nio.ByteBuffer;

@Keep
final class SrNative {
    static {
        System.loadLibrary("avutil");
        System.loadLibrary("avcodec");
        System.loadLibrary("aulama_sr");
    }

    static native long openDecoder(byte[] csd);
    static native int send(long decoder, ByteBuffer buffer, int size, long ptsUs);
    static native int receive(long decoder, int slot, long[] ptsUs);
    static native boolean upload(long decoder, int slot);
    static native void flushDecoder(long decoder);
    static native void closeDecoder(long decoder);

    static native long storage();
    static native ByteBuffer lock(long storage);
    static native void unlock(long storage);
    static native void freeBuffer(long storage);
    static native long make(float[] quantization);
    static native int entropy(long tables, ByteBuffer data, ByteBuffer packet);
    static native void drop(long tables);
}
