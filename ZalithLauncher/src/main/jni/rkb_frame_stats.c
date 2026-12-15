#define _POSIX_C_SOURCE 200809L
#include "rkb_frame_stats.h"

#include <stdbool.h>
#include <stdatomic.h>
#include <sched.h>
#include <stdlib.h>
#include <time.h>

static atomic_uint_least32_t g_deltas[RKB_FS_CAPACITY];
static atomic_uint_fast64_t g_count;   /* intervals pushed since reset */
static atomic_uint_fast64_t g_stalls;
static atomic_uint_fast64_t g_epoch;   /* odd while reset is in progress */
static atomic_uint g_publishing;
static atomic_flag g_reset_lock = ATOMIC_FLAG_INIT;
static uint64_t g_last_us;             /* single writer only */
static uint64_t g_seen_epoch;          /* single writer only */
static uint64_t g_writer_count;         /* single writer only; mirrors g_count */

void rkb_fs_reset(void) {
    /* Reset is rare; serialize reset callers without adding work to the frame path. */
    while (atomic_flag_test_and_set_explicit(&g_reset_lock, memory_order_acquire)) { }
    /* Mark the reset in progress before clearing so an in-flight tick can detect it. */
    atomic_fetch_add_explicit(&g_epoch, 1, memory_order_seq_cst);
    while (atomic_load_explicit(&g_publishing, memory_order_seq_cst) != 0) sched_yield();
    atomic_store_explicit(&g_count, 0, memory_order_relaxed);
    atomic_store_explicit(&g_stalls, 0, memory_order_relaxed);
    atomic_fetch_add_explicit(&g_epoch, 1, memory_order_seq_cst);
    atomic_flag_clear_explicit(&g_reset_lock, memory_order_release);
}

static bool begin_publish(uint64_t epoch) {
    atomic_fetch_add_explicit(&g_publishing, 1, memory_order_seq_cst);
    uint64_t publish_epoch = atomic_load_explicit(&g_epoch, memory_order_seq_cst);
    if (publish_epoch == epoch && !(publish_epoch & 1u)) return true;

    atomic_fetch_sub_explicit(&g_publishing, 1, memory_order_seq_cst);
    g_seen_epoch = publish_epoch;
    g_last_us = 0;
    g_writer_count = 0;
    return false;
}

static void end_publish(void) {
    atomic_fetch_sub_explicit(&g_publishing, 1, memory_order_seq_cst);
}

void rkb_fs_tick_at(uint64_t now_us) {
    uint64_t epoch = atomic_load_explicit(&g_epoch, memory_order_acquire);
    /* A session reset is in progress. Make the next tick establish a fresh baseline. */
    if (epoch & 1u) {
        g_seen_epoch = epoch;
        g_last_us = 0;
        g_writer_count = 0;
        return;
    }
    if (epoch != g_seen_epoch) {
        g_seen_epoch = epoch;
        g_last_us = 0;
        g_writer_count = 0;
    }
    if (g_last_us == 0) { g_last_us = now_us; return; }
    uint64_t delta = now_us - g_last_us;
    g_last_us = now_us;

    if (delta > RKB_FS_STALL_US) {
        if (!begin_publish(epoch)) return;
        atomic_fetch_add_explicit(&g_stalls, 1, memory_order_relaxed);
        end_publish();
        return;
    }
    uint64_t n = g_writer_count;

#if defined(RKB_FS_TEST_HOOKS)
    rkb_fs_test_checkpoint(RKB_FS_TEST_BEFORE_PUBLISH);
#endif

    /* Join the reset handshake before changing counters or ring contents. */
    if (!begin_publish(epoch)) return;
    atomic_store_explicit(&g_deltas[n & (RKB_FS_CAPACITY - 1)], (uint32_t) delta, memory_order_release);
    atomic_store_explicit(&g_count, n + 1, memory_order_release);
    g_writer_count = n + 1;
    end_publish();
}

uint64_t rkb_fs_tick(void) {
    struct timespec ts;
    if (clock_gettime(CLOCK_MONOTONIC, &ts) != 0) return 0;
    uint64_t now_us = (uint64_t) ts.tv_sec * 1000000u + (uint64_t) ts.tv_nsec / 1000u;
    rkb_fs_tick_at(now_us);
    return now_us;
}

enum { BUCKET_WIDTH = 1024, BUCKET_COUNT = RKB_FS_STALL_US / BUCKET_WIDTH + 1 };

typedef struct {
    uint32_t base;
    uint32_t fine[BUCKET_WIDTH];
} percentile_cache;

static uint32_t percentile_us(const uint32_t *values, size_t count, const uint32_t *buckets, size_t rank, percentile_cache *cache) {
    size_t bucket = 0;
    while (rank > buckets[bucket]) rank -= buckets[bucket++];
    uint32_t base = bucket * BUCKET_WIDTH;
    if (cache->base != base) {
        cache->base = base;
        for (size_t index = 0; index < BUCKET_WIDTH; index++) cache->fine[index] = 0;
        for (size_t index = 0; index < count; index++) {
            uint32_t offset = values[index] - base;
            if (offset < BUCKET_WIDTH) cache->fine[offset]++;
        }
    }
    uint32_t offset = 0;
    while (rank > cache->fine[offset]) rank -= cache->fine[offset++];
    return base + offset;
}

static uint64_t fps_of(uint64_t us) { return us == 0 ? 0 : 1000000u / us; }

int rkb_fs_snapshot(rkb_frame_snapshot *out) {
    if (out == NULL) return 0;
    uint64_t epoch = atomic_load_explicit(&g_epoch, memory_order_seq_cst);
    if (epoch & 1u) return 0;
    uint64_t total = atomic_load_explicit(&g_count, memory_order_acquire);
    uint64_t n = total < RKB_FS_CAPACITY ? total : RKB_FS_CAPACITY;
    if (n < RKB_FS_MIN_FRAMES) return 0;
#if defined(RKB_FS_TEST_HOOKS)
    rkb_fs_test_checkpoint(RKB_FS_TEST_BEFORE_SNAPSHOT_COPY);
#endif
    uint32_t *copy = (uint32_t *) malloc((size_t) n * sizeof(uint32_t));
    if (!copy) return 0;
    uint32_t buckets[BUCKET_COUNT] = {0};
    uint32_t maximum = 0;
    uint64_t sum = 0, hitches = 0, below100 = 0, below90 = 0, below70 = 0, over33 = 0;
    for (uint64_t i = 0; i < n; i++) {
        copy[i] = (uint32_t) atomic_load_explicit(&g_deltas[(total - n + i) & (RKB_FS_CAPACITY - 1)], memory_order_acquire);
        buckets[copy[i] / BUCKET_WIDTH]++;
        if (copy[i] > maximum) maximum = copy[i];
        sum += copy[i];
        if (copy[i] > 10000u) below100 += copy[i];
        if (copy[i] > 1000000u / 90u) below90 += copy[i];
        if (copy[i] > 1000000u / 70u) below70 += copy[i];
        if (copy[i] > 33000u) over33++;
        if (copy[i] > RKB_FS_HITCH_US) hitches++;
    }
    /* nearest-rank percentile: index = ceil(p * n) - 1 */
    uint64_t i99 = (n * 99u + 99u) / 100u;          /* ceil(0.99 n) */
    uint64_t i999 = (n * 999u + 999u) / 1000u;      /* ceil(0.999 n) */
    percentile_cache cache;
    cache.base = UINT32_MAX;
    uint32_t median = percentile_us(copy, n, buckets, (n + 1) / 2, &cache);
    uint32_t p99 = percentile_us(copy, n, buckets, i99, &cache);
    uint32_t p999 = percentile_us(copy, n, buckets, i999, &cache);
    rkb_frame_snapshot snapshot = {
        .frames = n,
        .avg_fps = sum == 0 ? 0 : (n * 1000000u) / sum,
        .low1_fps = fps_of(p99),
        .low01_fps = fps_of(p999),
        .p50_us = median,
        .p99_us = p99,
        .p999_us = p999,
        .max_us = maximum,
        .hitches = hitches,
        .window_us = sum,
        .below100_us = below100,
        .below70_us = below70,
        .below90_us = below90,
        .over33 = over33,
        .stalls = atomic_load_explicit(&g_stalls, memory_order_relaxed)
    };
#if defined(RKB_FS_TEST_HOOKS)
    rkb_fs_test_checkpoint(RKB_FS_TEST_BEFORE_SNAPSHOT_VALIDATE);
#endif
    uint64_t current_epoch = atomic_load_explicit(&g_epoch, memory_order_seq_cst);
    /*
     * Check the in-flight writer before the count. If it completed during the
     * copy, the SC acquire observes its completion and the following count load
     * must include its publication. A writer starting after this check cannot
     * alter the already-copied values.
     */
    bool writer_active = atomic_load_explicit(&g_publishing, memory_order_seq_cst) != 0;
    uint64_t current_count = atomic_load_explicit(&g_count, memory_order_acquire);
    uint64_t published_during_copy = current_count - total;
    bool overwritten = n == RKB_FS_CAPACITY
        ? writer_active || published_during_copy != 0
        : published_during_copy >= RKB_FS_CAPACITY - n;
    free(copy);
    if (current_epoch != epoch || overwritten) return 0;
    *out = snapshot;
    return 1;
}
