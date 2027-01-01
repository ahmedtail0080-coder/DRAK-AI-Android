package com.drak.ai.voice.egyptian;

/**
 * JNI bridge to the pinned eSpeak-NG Cairene fork (GPL-3.0), loaded only inside the companion APK.
 * Declarations mirror tools/egyptian_tts/android_jni/src/drak_espeak_jni.c.
 */
public final class NativeEgyptianEspeak {
    static { System.loadLibrary("drak_egyptian_espeak"); }
    private NativeEgyptianEspeak() {}
    /** Pass the directory that contains a child folder named espeak-ng-data. */
    public static native int nativeInitialize(String dataParentDirectory);
    public static native String nativePhonemize(String text);
    public static native void nativeShutdown();
}
