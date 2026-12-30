package com.drak.ai.voice.egyptian;

/** Host/NDK smoke-test declaration only; not wired into the Android app yet. */
public final class NativeEgyptianEspeak {
    static { System.loadLibrary("drak_egyptian_espeak"); }
    private NativeEgyptianEspeak() {}
    /** Pass a directory whose child is named "espeak-ng-data". */
    public static native int nativeInitialize(String dataParentDirectory);
    public static native String nativePhonemize(String text);
    public static native void nativeShutdown();
}
