#include <jni.h>
#include "rnnoise.h"

#define FRAME 480

JNIEXPORT jlong JNICALL Java_com_dantedml_grabadora_Denoiser_create(JNIEnv *env, jclass c) {
    return (jlong) rnnoise_create(NULL);
}

JNIEXPORT void JNICALL Java_com_dantedml_grabadora_Denoiser_process(JNIEnv *env, jclass c, jlong state, jfloatArray frame) {
    float data[FRAME];
    (*env)->GetFloatArrayRegion(env, frame, 0, FRAME, data);
    rnnoise_process_frame((DenoiseState *) state, data, data);
    (*env)->SetFloatArrayRegion(env, frame, 0, FRAME, data);
}

JNIEXPORT void JNICALL Java_com_dantedml_grabadora_Denoiser_destroy(JNIEnv *env, jclass c, jlong state) {
    rnnoise_destroy((DenoiseState *) state);
}
