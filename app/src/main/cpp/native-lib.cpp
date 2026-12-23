
#include <jni.h>
#include <string>
#include "AudioEngine.h"

static AudioEngine audioEngine;

extern "C"
JNIEXPORT jstring JNICALL
Java_com_wavesync_app_MainActivity_stringFromJNI(
        JNIEnv* env,
        jobject /* this */) {

    std::string message = "WaveSync Native Engine Ready!";
    return env->NewStringUTF(message.c_str());
}

extern "C"
JNIEXPORT jboolean JNICALL
Java_com_wavesync_app_MainActivity_startAudioEngine(
        JNIEnv* env,
        jobject /* this */) {

    return audioEngine.start() ? JNI_TRUE : JNI_FALSE;
}

extern "C"
JNIEXPORT void JNICALL
Java_com_wavesync_app_MainActivity_stopAudioEngine(
        JNIEnv* env,
        jobject /* this */) {

    audioEngine.stop();
}
