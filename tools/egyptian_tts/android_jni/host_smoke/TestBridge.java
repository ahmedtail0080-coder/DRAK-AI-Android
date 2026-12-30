import com.drak.ai.voice.egyptian.NativeEgyptianEspeak;

/** Fails unless JNI loads pinned Cairene "arz" data and returns expected IPA. */
public final class TestBridge {
    public static void main(String[] args) {
        if (args.length != 1) throw new IllegalArgumentException("Expected eSpeak data parent directory");
        int sampleRate = NativeEgyptianEspeak.nativeInitialize(args[0]);
        if (sampleRate <= 0) throw new IllegalStateException("eSpeak init failed: " + sampleRate);
        try {
            String[][] cases = {
                {"أهلا بيك", "ʔˈahlan bˈiːk"},
                {"عامل إيه النهارده؟", "ʕˈaːmil"},
                {"ماتقلقش، هراجع الموضوع وأقولك اللي وصلت له.", "matiʔlˈaʔʃ"},
            };
            for (String[] test : cases) {
                String ipa = NativeEgyptianEspeak.nativePhonemize(test[0]);
                if (ipa == null || !ipa.contains(test[1])) {
                    throw new IllegalStateException("Unexpected IPA for " + test[0] + ": " + ipa);
                }
                System.out.println(test[0] + "\t" + ipa);
            }
            System.out.println("HOST_ESPEAK_JNI_SMOKE=OK");
        } finally {
            NativeEgyptianEspeak.nativeShutdown();
        }
    }
}
