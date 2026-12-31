#include <jni.h>
#include <fcntl.h>
#include <unistd.h>
#include <sys/stat.h>
#include <android/log.h>
#include <string>

#define LOG_TAG "AioNativeBridge"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

extern "C" {

JNIEXPORT jboolean JNICALL
Java_com_example_vm_NativeRuntimeProbe_nativeIsKvmAccessible(JNIEnv* /*env*/, jobject /*thiz*/) {
    int fd = open("/dev/kvm", O_RDWR | O_CLOEXEC);
    if (fd >= 0) {
        close(fd);
        LOGI("/dev/kvm is accessible (read/write).");
        return JNI_TRUE;
    }
    return JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_example_vm_NativeRuntimeProbe_nativeIsExecutablePresent(
        JNIEnv* env, jobject /*thiz*/, jstring jPath) {
    if (jPath == nullptr) return JNI_FALSE;
    const char* path = env->GetStringUTFChars(jPath, nullptr);
    struct stat st {};
    bool ok = (stat(path, &st) == 0) && S_ISREG(st.st_mode) && (access(path, X_OK) == 0);
    env->ReleaseStringUTFChars(jPath, path);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_example_vm_NativeRuntimeProbe_nativeGetPageSize(JNIEnv* /*env*/, jobject /*thiz*/) {
    return static_cast<jint>(sysconf(_SC_PAGESIZE));
}

} // extern "C"
