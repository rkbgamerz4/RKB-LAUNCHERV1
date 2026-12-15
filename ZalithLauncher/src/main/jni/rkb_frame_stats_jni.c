#include <jni.h>
#include <stddef.h>
#include "rkb_frame_stats.h"

JNIEXPORT jboolean JNICALL
Java_com_movtery_zalithlauncher_game_perf_RkbFrameStatsNative_nativeSnapshot(JNIEnv *env, jclass clazz, jlongArray out) {
    (void) clazz;
    jsize length = out == NULL ? 0 : (*env)->GetArrayLength(env, out);
    if (length < 10) return JNI_FALSE;
    rkb_frame_snapshot s;
    if (!rkb_fs_snapshot(&s)) return JNI_FALSE;
    jlong v[15] = {
        (jlong) s.frames, (jlong) s.avg_fps, (jlong) s.low1_fps, (jlong) s.low01_fps, (jlong) s.p50_us,
        (jlong) s.p99_us, (jlong) s.p999_us, (jlong) s.max_us, (jlong) s.hitches, (jlong) s.stalls,
        (jlong) s.window_us, (jlong) s.below100_us, (jlong) s.below70_us,
        (jlong) s.below90_us, (jlong) s.over33
    };
    (*env)->SetLongArrayRegion(env, out, 0, length >= 15 ? 15 : length >= 13 ? 13 : 10, v);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_movtery_zalithlauncher_game_perf_RkbFrameStatsNative_nativeReset(JNIEnv *env, jclass clazz) {
    (void) env; (void) clazz;
    rkb_fs_reset();
}
