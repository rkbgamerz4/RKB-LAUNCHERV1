#define _POSIX_C_SOURCE 200809L
#include <pthread.h>
#include <stdatomic.h>
#include <stddef.h>
#include <string.h>
#include <time.h>
#include "rkb_render_stats.h"

static pthread_mutex_t g_lock = PTHREAD_MUTEX_INITIALIZER;
static atomic_uint_fast64_t g_epoch = 1;
static _Thread_local int frame_backend;
static rkb_render_snapshot g_snapshot;
static _Thread_local uint64_t frame_epoch;
_Thread_local int rkb_render_stats_sampling_active;
static _Thread_local unsigned frame_count;
static _Thread_local uint64_t frame_start;
static _Thread_local rkb_render_stage_snapshot frame_stages[RKB_RENDER_STAGE_COUNT];

static uint64_t monotonic_ns(void) {
    struct timespec time;
    if (clock_gettime(CLOCK_MONOTONIC, &time) != 0) return 0;
    return (uint64_t) time.tv_sec * 1000000000u + (uint64_t) time.tv_nsec;
}

void rkb_render_stats_reset(void) {
    pthread_mutex_lock(&g_lock);
    atomic_fetch_add_explicit(&g_epoch, 1, memory_order_release);
    memset(&g_snapshot, 0, sizeof(g_snapshot));
    pthread_mutex_unlock(&g_lock);
}

void rkb_render_stats_set_backend(int backend) {
    frame_backend = backend;
}

void rkb_render_stats_frame_begin(void) {
    rkb_render_stats_sampling_active = 0;
    frame_start = 0;
    if (++frame_count < RKB_RENDER_SAMPLE_INTERVAL) return;
    frame_count = 0;
    frame_epoch = atomic_load_explicit(&g_epoch, memory_order_acquire);
    frame_start = monotonic_ns();
    if (frame_start == 0) return;
    memset(frame_stages, 0, sizeof(frame_stages));
    rkb_render_stats_sampling_active = 1;
}

uint64_t rkb_render_stats_stage_begin(void) {
    return frame_start != 0 ? monotonic_ns() : 0;
}

void rkb_render_stats_stage_end(int stage, uint64_t start_ns) {
    if (frame_start == 0 || start_ns == 0 || stage < 0 || stage >= RKB_RENDER_STAGE_COUNT) return;
    uint64_t end_ns = monotonic_ns();
    if (end_ns < start_ns) return;
    uint64_t elapsed = end_ns - start_ns;
    rkb_render_stage_snapshot *sample = &frame_stages[stage];
    sample->samples++;
    sample->total_ns += elapsed;
    if (elapsed > sample->max_ns) sample->max_ns = elapsed;
}

void rkb_render_stats_frame_end(void) {
    if (frame_start == 0) return;
    rkb_render_stats_stage_end(RKB_RENDER_STAGE_SWAP_TOTAL, frame_start);
    frame_start = 0;
    rkb_render_stats_sampling_active = 0;
    if (pthread_mutex_trylock(&g_lock) != 0) return;
    if (frame_epoch == atomic_load_explicit(&g_epoch, memory_order_acquire)) {
        g_snapshot.backend = frame_backend;
        g_snapshot.sampled_frames++;
        for (int index = 0; index < RKB_RENDER_STAGE_COUNT; index++) {
            rkb_render_stage_snapshot *target = &g_snapshot.stages[index];
            const rkb_render_stage_snapshot *sample = &frame_stages[index];
            target->samples += sample->samples;
            target->total_ns += sample->total_ns;
            if (sample->max_ns > target->max_ns) target->max_ns = sample->max_ns;
        }
    }
    pthread_mutex_unlock(&g_lock);
}

int rkb_render_stats_snapshot(rkb_render_snapshot *out) {
    if (out == NULL) return 0;
    pthread_mutex_lock(&g_lock);
    *out = g_snapshot;
    pthread_mutex_unlock(&g_lock);
    return out->sampled_frames > 0;
}
