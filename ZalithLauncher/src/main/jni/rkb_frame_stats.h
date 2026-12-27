/*
 * RKB LAUNCHER - per-frame timing (frame pacing / 1% lows).
 *
 * The game thread calls rkb_fs_tick() once per buffer swap; a reader thread calls rkb_fs_snapshot().
 * Keeps the last RKB_FS_CAPACITY frame intervals in a lock-free ring (atomics, no allocation and no
 * mutex on the render thread; one clock_gettime per frame). Intervals longer than 1 s (loading screens, the app in
 * the background) are counted as "stalls" and left out of the distribution so they cannot hide or fake the numbers.
 *
 * Pure C (no Android headers) so it is unit-tested on the host (see src/test/native).
 */
#ifndef RKB_FRAME_STATS_H
#define RKB_FRAME_STATS_H

#include <stdint.h>

#define RKB_FS_CAPACITY 32768u          /* frames kept; power of two */
#define RKB_FS_STALL_US 1000000u        /* >1 s between swaps = stall, not a frame time */
#define RKB_FS_HITCH_US 50000u          /* >50 ms frame = hitch */
#define RKB_FS_MIN_FRAMES 100u          /* below this a snapshot is not meaningful */

#if defined(RKB_FS_TEST_HOOKS)
enum {
    RKB_FS_TEST_BEFORE_PUBLISH = 1,
    RKB_FS_TEST_BEFORE_SNAPSHOT_VALIDATE = 2,
    RKB_FS_TEST_BEFORE_SNAPSHOT_COPY = 3
};
void rkb_fs_test_checkpoint(int checkpoint);
#endif

typedef struct {
    uint64_t frames;     /* frame intervals in the window (<= RKB_FS_CAPACITY) */
    uint64_t avg_fps;    /* frames / total time of those frames */
    uint64_t low1_fps;   /* 1% low: FPS at the 99th-percentile frame time */
    uint64_t low01_fps;  /* 0.1% low: FPS at the 99.9th-percentile frame time */
    uint64_t p50_us;     /* median frame time */
    uint64_t p99_us;
    uint64_t p999_us;
    uint64_t max_us;
    uint64_t hitches;    /* frames slower than RKB_FS_HITCH_US in the window */
    uint64_t stalls;     /* intervals longer than RKB_FS_STALL_US since the last reset */
    uint64_t window_us, below100_us, below70_us;
    uint64_t below90_us, over33;
} rkb_frame_snapshot;

void rkb_fs_reset(void);
/* now_us: monotonic microseconds (exposed for tests). */
void rkb_fs_tick_at(uint64_t now_us);
/* Records a frame and returns its monotonic timestamp in microseconds. */
uint64_t rkb_fs_tick(void);
/*
 * Returns 1 only when the copied intervals form a coherent view of one captured
 * ring window from one session. For a partially filled ring, appends are allowed
 * while they cannot wrap around and overwrite a captured slot. A full-ring
 * snapshot is rejected if a publication overlaps its copy/validation window.
 * Reset or possible overwrite during copying returns 0. Requires one tick writer.
 * Returns 0 below RKB_FS_MIN_FRAMES or when a coherent snapshot cannot be made.
 */
int rkb_fs_snapshot(rkb_frame_snapshot *out);

#endif
