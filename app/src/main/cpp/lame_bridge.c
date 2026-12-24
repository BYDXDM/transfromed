#include <jni.h>
#include <android/log.h>
#include <lame.h>

#define LOG_TAG "LameBridge"

JNIEXPORT jlong JNICALL
Java_com_example_transfer_NativeLameBridge_nativeInit(
        JNIEnv *env, jclass clazz,
        jint sampleRate, jint channels, jint bitrateKbps, jint quality) {
    (void) env;
    (void) clazz;
    lame_t gfp = lame_init();
    if (gfp == NULL) return 0L;

    lame_set_in_samplerate(gfp, sampleRate);
    lame_set_num_channels(gfp, channels);
    lame_set_mode(gfp, channels == 1 ? MONO : JOINT_STEREO);
    lame_set_VBR(gfp, vbr_off);
    lame_set_brate(gfp, bitrateKbps);
    lame_set_quality(gfp, quality);
    lame_set_write_id3tag_automatic(gfp, 0);

    if (lame_init_params(gfp) < 0) {
        lame_close(gfp);
        return 0L;
    }
    return (jlong) gfp;
}

JNIEXPORT jint JNICALL
Java_com_example_transfer_NativeLameBridge_nativeEncodeInterleaved(
        JNIEnv *env, jclass clazz,
        jlong handle, jshortArray pcm, jint samplesPerChannel,
        jbyteArray out) {
    (void) clazz;
    if (handle == 0L || pcm == NULL || out == NULL || samplesPerChannel < 0) return -1;
    lame_t gfp = (lame_t) handle;
    jsize pcmLen = (*env)->GetArrayLength(env, pcm);
    jsize outLen = (*env)->GetArrayLength(env, out);
    if (samplesPerChannel == 0) return 0;

    jshort *pcmPtr = (*env)->GetPrimitiveArrayCritical(env, pcm, NULL);
    jbyte *outPtr = (*env)->GetPrimitiveArrayCritical(env, out, NULL);
    if (pcmPtr == NULL || outPtr == NULL) {
        if (pcmPtr != NULL) (*env)->ReleasePrimitiveArrayCritical(env, pcm, pcmPtr, JNI_ABORT);
        if (outPtr != NULL) (*env)->ReleasePrimitiveArrayCritical(env, out, outPtr, 0);
        return -2;
    }
    int written = lame_encode_buffer_interleaved(
            gfp, (short *) pcmPtr, samplesPerChannel,
            (unsigned char *) outPtr, (int) outLen);
    (*env)->ReleasePrimitiveArrayCritical(env, pcm, pcmPtr, JNI_ABORT);
    (*env)->ReleasePrimitiveArrayCritical(env, out, outPtr, 0);
    (void) pcmLen;
    return written;
}

JNIEXPORT jint JNICALL
Java_com_example_transfer_NativeLameBridge_nativeFlush(
        JNIEnv *env, jclass clazz, jlong handle, jbyteArray out) {
    (void) clazz;
    if (handle == 0L || out == NULL) return -1;
    jsize outLen = (*env)->GetArrayLength(env, out);
    jbyte *outPtr = (*env)->GetPrimitiveArrayCritical(env, out, NULL);
    if (outPtr == NULL) return -2;
    int written = lame_encode_flush((lame_t) handle, (unsigned char *) outPtr, (int) outLen);
    (*env)->ReleasePrimitiveArrayCritical(env, out, outPtr, 0);
    return written;
}

JNIEXPORT void JNICALL
Java_com_example_transfer_NativeLameBridge_nativeClose(
        JNIEnv *env, jclass clazz, jlong handle) {
    (void) env;
    (void) clazz;
    if (handle != 0L) {
        lame_close((lame_t) handle);
    }
}
