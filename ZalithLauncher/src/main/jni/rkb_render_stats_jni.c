#include <jni.h>
#include <stddef.h>
#include "rkb_render_stats.h"

JNIEXPORT jboolean JNICALL
Java_com_movtery_zalithlauncher_game_perf_RkbRenderStatsNative_nativeSnapshot(JNIEnv *env, jclass clazz, jlongArray out) {
    (void) clazz;
    if (out == NULL || (*env)->GetArrayLength(env, out) < 20) return JNI_FALSE;
    rkb_render_snapshot snapshot;
    if (!rkb_render_stats_snapshot(&snapshot)) return JNI_FALSE;
    jlong values[20] = {(jlong) snapshot.backend, (jlong) snapshot.sampled_frames};
    for (int i = 0; i < RKB_RENDER_STAGE_COUNT; i++) {
        int offset = 2 + i * 3;
        values[offset] = (jlong) snapshot.stages[i].samples;
        values[offset + 1] = snapshot.stages[i].samples == 0 ? 0 :
                (jlong) (snapshot.stages[i].total_ns / snapshot.stages[i].samples);
        values[offset + 2] = (jlong) snapshot.stages[i].max_ns;
    }
    (*env)->SetLongArrayRegion(env, out, 0, 20, values);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_movtery_zalithlauncher_game_perf_RkbRenderStatsNative_nativeReset(JNIEnv *env, jclass clazz) {
    (void) env;
    (void) clazz;
    rkb_render_stats_reset();
}
