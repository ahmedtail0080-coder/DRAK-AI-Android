/*
 * Minimal Cairene eSpeak-NG JNI bridge for text-to-IPA only.
 * This is not the full arz_frontend pipeline, a waveform generator or playback API.
 */
#include <jni.h>
#include <espeak-ng/speak_lib.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>

#define DEFAULT_OUTPUT_CAPACITY 256u
#define MAX_INPUT_UTF8_BYTES (64u * 1024u)

static pthread_mutex_t g_mutex = PTHREAD_MUTEX_INITIALIZER;
static int g_sample_rate = 0;
static int g_initialized = 0;

static int append_utf8(char **buffer, size_t *length, size_t *capacity, const char *text) {
    if (text == NULL || text[0] == '\0') return 1;
    size_t add = strlen(text);
    if (add > SIZE_MAX - *length - 1u) return 0;
    size_t needed = *length + add + 1u;
    if (needed > *capacity) {
        size_t next = *capacity;
        while (next < needed) {
            if (next > SIZE_MAX / 2u) { next = needed; break; }
            next *= 2u;
        }
        char *grown = (char *)realloc(*buffer, next);
        if (grown == NULL) return 0;
        *buffer = grown;
        *capacity = next;
    }
    memcpy(*buffer + *length, text, add);
    *length += add;
    (*buffer)[*length] = '\0';
    return 1;
}

JNIEXPORT jint JNICALL
Java_com_drak_ai_voice_egyptian_NativeEgyptianEspeak_nativeInitialize(
        JNIEnv *env, jclass clazz, jstring data_parent_directory) {
    (void)clazz;
    if (data_parent_directory == NULL) return -1;
    const char *path = (*env)->GetStringUTFChars(env, data_parent_directory, NULL);
    if (path == NULL) return -1;

    pthread_mutex_lock(&g_mutex);
    if (g_initialized) {
        int result = g_sample_rate;
        pthread_mutex_unlock(&g_mutex);
        (*env)->ReleaseStringUTFChars(env, data_parent_directory, path);
        return result;
    }

    int sample_rate = espeak_Initialize(
            AUDIO_OUTPUT_SYNCHRONOUS, 0, path,
            espeakINITIALIZE_DONT_EXIT | espeakINITIALIZE_PHONEME_IPA);
    int voice_result = sample_rate > 0 ? espeak_SetVoiceByName("arz") : EE_INTERNAL_ERROR;
    if (sample_rate > 0 && voice_result == EE_OK) {
        g_sample_rate = sample_rate;
        g_initialized = 1;
    } else {
        if (sample_rate > 0) (void)espeak_Terminate();
        sample_rate = -1;
    }
    pthread_mutex_unlock(&g_mutex);

    (*env)->ReleaseStringUTFChars(env, data_parent_directory, path);
    return sample_rate;
}

JNIEXPORT jstring JNICALL
Java_com_drak_ai_voice_egyptian_NativeEgyptianEspeak_nativePhonemize(
        JNIEnv *env, jclass clazz, jstring text) {
    (void)clazz;
    if (text == NULL) return NULL;
    const char *input = (*env)->GetStringUTFChars(env, text, NULL);
    if (input == NULL) return NULL;
    size_t input_length = strlen(input);
    if (input_length == 0u || input_length > MAX_INPUT_UTF8_BYTES) {
        (*env)->ReleaseStringUTFChars(env, text, input);
        return NULL;
    }

    pthread_mutex_lock(&g_mutex);
    if (!g_initialized) {
        pthread_mutex_unlock(&g_mutex);
        (*env)->ReleaseStringUTFChars(env, text, input);
        return NULL;
    }

    size_t capacity = DEFAULT_OUTPUT_CAPACITY;
    size_t length = 0u;
    char *output = (char *)calloc(capacity, 1u);
    int ok = output != NULL;
    const void *cursor = (const void *)input;
    while (ok && cursor != NULL) {
        const void *before = cursor;
        const char *phonemes = espeak_TextToPhonemes(
                &cursor, espeakCHARS_UTF8, espeakPHONEMES_IPA);
        ok = append_utf8(&output, &length, &capacity, phonemes);
        if (cursor == before) { ok = 0; break; }
    }
    pthread_mutex_unlock(&g_mutex);
    (*env)->ReleaseStringUTFChars(env, text, input);

    if (!ok || output == NULL || output[0] == '\0') {
        free(output);
        return NULL;
    }
    jstring result = (*env)->NewStringUTF(env, output);
    free(output);
    return result;
}

JNIEXPORT void JNICALL
Java_com_drak_ai_voice_egyptian_NativeEgyptianEspeak_nativeShutdown(
        JNIEnv *env, jclass clazz) {
    (void)env;
    (void)clazz;
    pthread_mutex_lock(&g_mutex);
    if (g_initialized) {
        (void)espeak_Terminate();
        g_initialized = 0;
        g_sample_rate = 0;
    }
    pthread_mutex_unlock(&g_mutex);
}
