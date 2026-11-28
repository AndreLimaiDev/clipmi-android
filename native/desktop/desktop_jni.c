// JNI ClipMI desktop (Windows/Mac) untuk kelas Kotlin id.clipmi.ios.DesktopNative: libass (ass_core.c) menggambar ke
// byte array RGBA premultiplied, dan lebar teks FreeType (text_measure_core.c). Kode C yang sama dengan Android dan iOS.
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

#include "ass_core.h"
#include "text_measure_core.h"

JNIEXPORT jlong JNICALL
Java_id_clipmi_ios_DesktopNative_assCreate(JNIEnv *env, jclass cls, jint width, jint height, jstring fontsDir) {
    (void) cls;
    const char *dir = (*env)->GetStringUTFChars(env, fontsDir, NULL);
    ClipAss *ctx = clipmi_ass_create(width, height, dir, NULL);
    (*env)->ReleaseStringUTFChars(env, fontsDir, dir);
    return (jlong) (intptr_t) ctx;
}

JNIEXPORT jboolean JNICALL
Java_id_clipmi_ios_DesktopNative_assLoad(JNIEnv *env, jclass cls, jlong handle, jbyteArray data) {
    (void) cls;
    jsize size = (*env)->GetArrayLength(env, data);
    char *buffer = malloc((size_t) size + 1);
    if (!buffer) return JNI_FALSE;
    (*env)->GetByteArrayRegion(env, data, 0, size, (jbyte *) buffer);
    int ok = clipmi_ass_load((ClipAss *) (intptr_t) handle, buffer, (size_t) size);
    free(buffer);
    return ok ? JNI_TRUE : JNI_FALSE;
}

// Menggambar frame pada timeMs ke pixels (RGBA, width*4 per baris). Hasil: -1 gagal, 0 tidak berubah, 1/2 berubah.
JNIEXPORT jint JNICALL
Java_id_clipmi_ios_DesktopNative_assRender(JNIEnv *env, jclass cls, jlong handle, jlong timeMs, jbyteArray pixels,
                                           jint width, jint height, jboolean clear) {
    (void) cls;
    jbyte *data = (*env)->GetPrimitiveArrayCritical(env, pixels, NULL);
    if (!data) return -1;
    int result = clipmi_ass_render((ClipAss *) (intptr_t) handle, (long long) timeMs, (uint8_t *) data,
                                   (uint32_t) width * 4, width, height, clear, 0);
    (*env)->ReleasePrimitiveArrayCritical(env, pixels, data, 0);
    return result;
}

JNIEXPORT void JNICALL
Java_id_clipmi_ios_DesktopNative_assDestroy(JNIEnv *env, jclass cls, jlong handle) {
    (void) env;
    (void) cls;
    clipmi_ass_destroy((ClipAss *) (intptr_t) handle);
}

JNIEXPORT jdouble JNICALL
Java_id_clipmi_ios_DesktopNative_textWidth(JNIEnv *env, jclass cls, jstring jpath, jdouble ptsize, jbyteArray jtext) {
    (void) cls;
    const char *path = (*env)->GetStringUTFChars(env, jpath, NULL);
    jsize len = (*env)->GetArrayLength(env, jtext);
    unsigned char *text = malloc((size_t) len + 1);
    (*env)->GetByteArrayRegion(env, jtext, 0, len, (jbyte *) text);
    text[len] = 0;
    double width = clipmi_text_width(path, ptsize, text, (size_t) len);
    free(text);
    (*env)->ReleaseStringUTFChars(env, jpath, path);
    return width;
}
