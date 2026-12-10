#include <jni.h>
#include <stddef.h>
#include "rkb_frame_stats.h"

/* long[10]: frames, avgFps, low1Fps, low01Fps, p50Us, p99Us, p999Us, maxUs, hitches, stalls. Returns false when too few frames. */
JNIEXPORT jboolean JNICALL
Java_com_movtery_zalithlauncher_game_perf_RkbFrameStatsNative_nativeSnapshot(JNIEnv *env, jclass clazz, jlongArray out) {
    (void) clazz;
    if (out == NULL || (*env)->GetArrayLength(env, out) < 10) return JNI_FALSE;
    rkb_frame_snapshot s;
    if (!rkb_fs_snapshot(&s)) return JNI_FALSE;
    jlong v[10] = {
        (jlong) s.frames, (jlong) s.avg_fps, (jlong) s.low1_fps, (jlong) s.low01_fps, (jlong) s.p50_us,
        (jlong) s.p99_us, (jlong) s.p999_us, (jlong) s.max_us, (jlong) s.hitches, (jlong) s.stalls
    };
    (*env)->SetLongArrayRegion(env, out, 0, 10, v);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_movtery_zalithlauncher_game_perf_RkbFrameStatsNative_nativeReset(JNIEnv *env, jclass clazz) {
    (void) env; (void) clazz;
    rkb_fs_reset();
}

/* One atomic load: lets the startup timer see the first rendered frame without sorting the window. */
JNIEXPORT jlong JNICALL
Java_com_movtery_zalithlauncher_game_perf_RkbFrameStatsNative_nativeFrameCount(JNIEnv *env, jclass clazz) {
    (void) env; (void) clazz;
    return (jlong) rkb_fs_frame_count();
}
