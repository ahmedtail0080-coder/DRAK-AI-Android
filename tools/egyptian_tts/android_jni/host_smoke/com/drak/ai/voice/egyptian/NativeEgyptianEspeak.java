package com.drak.ai.voice.egyptian;

/** Host/NDK smoke-test declaration only; not wired into the Android app yet. */
public final class NativeEgyptianEspeak {
    static { System.loadLibrary("drak_egyptian_espeak"); }
    private NativeEgyptianEspeak() {}
    /** Pass the exact directory containing eSpeak data files such as phontab and phondata. */
    public static native int nativeInitialize(String dataParentDirectory);
    public static native String nativePhonemize(String text);
    public static native void nativeShutdown();
}
