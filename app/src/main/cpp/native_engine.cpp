#include <jni.h>

extern "C"
JNIEXPORT jstring JNICALL
Java_com_kix_cpp_MainActivity_nativeEngineInfo(JNIEnv *env, jobject) {
    constexpr char info[] = "KIX Native Engine 0.1 | C++17 | JNI";
    return env->NewStringUTF(info);
}
