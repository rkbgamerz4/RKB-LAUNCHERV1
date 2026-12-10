/*
 * RKB LAUNCHER - per-frame timing (frame pacing / 1% lows).
 *
 * The game thread calls rkb_fs_tick() once per buffer swap; a reader thread calls rkb_fs_snapshot().
 * Keeps the last RKB_FS_CAPACITY frame intervals in a lock-free ring (relaxed atomics, no allocation and no
 * locking on the render thread; one clock_gettime per frame). Intervals longer than 1 s (loading screens, the app in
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
} rkb_frame_snapshot;

void rkb_fs_reset(void);
/* now_us: monotonic microseconds (exposed for tests). */
void rkb_fs_tick_at(uint64_t now_us);
void rkb_fs_tick(void);
/* Returns 1 and fills [out] when at least RKB_FS_MIN_FRAMES intervals exist, else 0. */
int rkb_fs_snapshot(rkb_frame_snapshot *out);
/* Number of frame intervals recorded since the last reset. One atomic load, no sorting: used to detect the
 * first actually rendered frame (startup boundary) without touching the frame-pacing window. */
uint64_t rkb_fs_frame_count(void);

#endif
