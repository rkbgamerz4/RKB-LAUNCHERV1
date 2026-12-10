#define _POSIX_C_SOURCE 200809L
#include "rkb_frame_stats.h"

#include <stdatomic.h>
#include <stdlib.h>
#include <time.h>

static atomic_uint_least32_t g_deltas[RKB_FS_CAPACITY];
static atomic_uint_fast64_t g_count;   /* intervals pushed since reset */
static atomic_uint_fast64_t g_stalls;
static atomic_uint_fast64_t g_epoch;   /* bumped by reset so a tick in flight can be told to restart */
static uint64_t g_last_us;             /* render thread only */
static uint64_t g_seen_epoch;          /* render thread only */

void rkb_fs_reset(void) {
    atomic_store_explicit(&g_count, 0, memory_order_relaxed);
    atomic_store_explicit(&g_stalls, 0, memory_order_relaxed);
    atomic_fetch_add_explicit(&g_epoch, 1, memory_order_release);
}

void rkb_fs_tick_at(uint64_t now_us) {
    uint64_t epoch = atomic_load_explicit(&g_epoch, memory_order_acquire);
    if (epoch != g_seen_epoch) { g_seen_epoch = epoch; g_last_us = 0; }
    if (g_last_us == 0) { g_last_us = now_us; return; }
    uint64_t delta = now_us - g_last_us;
    g_last_us = now_us;
    if (delta > RKB_FS_STALL_US) {
        atomic_fetch_add_explicit(&g_stalls, 1, memory_order_relaxed);
        return;
    }
    uint64_t n = atomic_load_explicit(&g_count, memory_order_relaxed);
    atomic_store_explicit(&g_deltas[n & (RKB_FS_CAPACITY - 1)], (uint32_t) delta, memory_order_relaxed);
    atomic_store_explicit(&g_count, n + 1, memory_order_release);
}

void rkb_fs_tick(void) {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    rkb_fs_tick_at((uint64_t) ts.tv_sec * 1000000u + (uint64_t) ts.tv_nsec / 1000u);
}

uint64_t rkb_fs_frame_count(void) {
    return atomic_load_explicit(&g_count, memory_order_relaxed);
}

static int cmp_u32(const void *a, const void *b) {
    uint32_t x = *(const uint32_t *) a, y = *(const uint32_t *) b;
    return (x > y) - (x < y);
}

static uint64_t fps_of(uint64_t us) { return us == 0 ? 0 : 1000000u / us; }

int rkb_fs_snapshot(rkb_frame_snapshot *out) {
    uint64_t total = atomic_load_explicit(&g_count, memory_order_acquire);
    uint64_t n = total < RKB_FS_CAPACITY ? total : RKB_FS_CAPACITY;
    if (n < RKB_FS_MIN_FRAMES) return 0;
    uint32_t *copy = (uint32_t *) malloc((size_t) n * sizeof(uint32_t));
    if (!copy) return 0;
    for (uint64_t i = 0; i < n; i++) {
        /* newest n entries: indices total-n .. total-1 */
        copy[i] = (uint32_t) atomic_load_explicit(&g_deltas[(total - n + i) & (RKB_FS_CAPACITY - 1)], memory_order_relaxed);
    }
    qsort(copy, (size_t) n, sizeof(uint32_t), cmp_u32);

    uint64_t sum = 0, hitches = 0;
    for (uint64_t i = 0; i < n; i++) {
        sum += copy[i];
        if (copy[i] > RKB_FS_HITCH_US) hitches++;
    }
    /* nearest-rank percentile: index = ceil(p * n) - 1 */
    uint64_t i99 = (n * 99u + 99u) / 100u;          /* ceil(0.99 n) */
    uint64_t i999 = (n * 999u + 999u) / 1000u;      /* ceil(0.999 n) */
    out->frames = n;
    out->avg_fps = sum == 0 ? 0 : (n * 1000000u) / sum;
    out->p50_us = copy[(n + 1) / 2 - 1];
    out->p99_us = copy[i99 - 1];
    out->p999_us = copy[i999 - 1];
    out->max_us = copy[n - 1];
    out->low1_fps = fps_of(out->p99_us);
    out->low01_fps = fps_of(out->p999_us);
    out->hitches = hitches;
    out->stalls = atomic_load_explicit(&g_stalls, memory_order_relaxed);
    free(copy);
    return 1;
}
