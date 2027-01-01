package com.drak.ai.espeak;

interface IEspeakService {
    /** True once the arz data is extracted and the native engine initialised. */
    boolean ready();
    /** Raw eSpeak-NG arz IPA for one Arabic run (space-separated words), or null on failure. */
    String phonemize(String text);
}
