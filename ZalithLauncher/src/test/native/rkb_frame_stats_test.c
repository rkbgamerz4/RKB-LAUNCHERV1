/* Host tests for the frame-time recorder.  gcc -std=c11 -Wall -Wextra -O2 -pthread -I../../main/jni rkb_frame_stats_test.c ../../main/jni/rkb_frame_stats.c */
#include "rkb_frame_stats.h"

#include <inttypes.h>
#include <pthread.h>
#include <stdio.h>
#include <stdlib.h>
#include <time.h>

static int failures = 0;
#define CHECK(cond, msg) do { if (!(cond)) { printf("FAIL: %s (line %d)\n", msg, __LINE__); failures++; } } while (0)
#define CHECK_EQ(a, b, msg) do { uint64_t _a = (a), _b = (b); if (_a != _b) { printf("FAIL: %s: %" PRIu64 " != %" PRIu64 " (line %d)\n", msg, _a, _b, __LINE__); failures++; } } while (0)

static uint64_t clock_us;
static void frame(uint64_t dt_us) { clock_us += dt_us; rkb_fs_tick_at(clock_us); }
static void start(void) { rkb_fs_reset(); clock_us = 1000000; rkb_fs_tick_at(clock_us); }

static void test_constant_frames(void) {
    start();
    for (int i = 0; i < 1000; i++) frame(10000);
    rkb_frame_snapshot s;
    CHECK(rkb_fs_snapshot(&s), "snapshot available");
    CHECK_EQ(s.frames, 1000, "frame count");
    CHECK_EQ(s.avg_fps, 100, "avg fps");
    CHECK_EQ(s.low1_fps, 100, "1% low equals avg for constant frames");
    CHECK_EQ(s.p50_us, 10000, "median");
    CHECK_EQ(s.hitches, 0, "no hitches");
    CHECK_EQ(s.stalls, 0, "no stalls");
}

static void test_slow_frames_show_in_lows_not_in_average(void) {
    start();
    for (int i = 0; i < 980; i++) frame(5000);   /* 200 fps */
    for (int i = 0; i < 20; i++) frame(40000);   /* 2% slow frames */
    rkb_frame_snapshot s;
    CHECK(rkb_fs_snapshot(&s), "snapshot available");
    CHECK_EQ(s.frames, 1000, "frame count");
    CHECK_EQ(s.p99_us, 40000, "p99 is the slow frame time");
    CHECK_EQ(s.low1_fps, 25, "1% low reflects the stutter");
    CHECK_EQ(s.avg_fps, 175, "average still looks healthy (1000 frames / 5.7 s)");
    CHECK(s.avg_fps > 4 * s.low1_fps, "the 1% low exposes what the average hides");
    CHECK_EQ(s.p50_us, 5000, "median unaffected");
    CHECK_EQ(s.max_us, 40000, "max");
}

static void test_hitches_are_counted(void) {
    start();
    for (int i = 0; i < 500; i++) frame(8000);
    for (int i = 0; i < 3; i++) frame(60000);
    rkb_frame_snapshot s;
    CHECK(rkb_fs_snapshot(&s), "snapshot");
    CHECK_EQ(s.hitches, 3, ">50 ms frames counted");
}

static void test_stalls_are_excluded(void) {
    start();
    for (int i = 0; i < 300; i++) frame(10000);
    frame(3000000);                                   /* a 3 s loading screen */
    for (int i = 0; i < 300; i++) frame(10000);
    rkb_frame_snapshot s;
    CHECK(rkb_fs_snapshot(&s), "snapshot");
    CHECK_EQ(s.stalls, 1, "stall counted");
    CHECK_EQ(s.frames, 600, "stall not part of the distribution");
    CHECK_EQ(s.max_us, 10000, "stall does not become the max frame time");
    CHECK_EQ(s.low1_fps, 100, "1% low not polluted by the stall");
}

static void test_ring_keeps_only_recent_frames(void) {
    start();
    for (int i = 0; i < 40000; i++) frame(20000);                    /* old slow period */
    for (uint32_t i = 0; i < RKB_FS_CAPACITY; i++) frame(5000);      /* newest window */
    rkb_frame_snapshot s;
    CHECK(rkb_fs_snapshot(&s), "snapshot");
    CHECK_EQ(s.frames, RKB_FS_CAPACITY, "window is capped");
    CHECK_EQ(s.avg_fps, 200, "only the newest frames count");
}

static void test_too_few_frames_gives_no_snapshot(void) {
    start();
    for (int i = 0; i < 50; i++) frame(10000);
    rkb_frame_snapshot s;
    CHECK(!rkb_fs_snapshot(&s), "no snapshot below the minimum");
}

static void test_reset(void) {
    start();
    for (int i = 0; i < 500; i++) frame(10000);
    rkb_fs_reset();
    rkb_frame_snapshot s;
    CHECK(!rkb_fs_snapshot(&s), "reset clears");
    clock_us = 5000000; rkb_fs_tick_at(clock_us);      /* first tick after reset only sets the baseline */
    for (int i = 0; i < 200; i++) frame(4000);
    CHECK(rkb_fs_snapshot(&s), "snapshot after reset");
    CHECK_EQ(s.frames, 200, "only post-reset frames");
    CHECK_EQ(s.avg_fps, 250, "post-reset average");
}

static volatile int writer_done;
static void *writer(void *arg) {
    (void) arg;
    uint64_t t = 1000;
    for (int i = 0; i < 3000000; i++) { t += 4000 + (uint64_t)(i % 7) * 100; rkb_fs_tick_at(t); }
    writer_done = 1;
    return NULL;
}

static void test_concurrent_reader_is_safe(void) {
    rkb_fs_reset();
    writer_done = 0;
    pthread_t th;
    pthread_create(&th, NULL, writer, NULL);
    int snaps = 0;
    while (!writer_done) {
        rkb_frame_snapshot s;
        if (rkb_fs_snapshot(&s)) {
            snaps++;
            CHECK(s.frames >= RKB_FS_MIN_FRAMES && s.frames <= RKB_FS_CAPACITY, "frames in range");
            CHECK(s.p50_us <= s.p99_us && s.p99_us <= s.p999_us && s.p999_us <= s.max_us, "percentiles ordered");
        }
    }
    pthread_join(th, NULL);
    CHECK(snaps > 0, "got snapshots while the writer ran");
}

static void bench(void) {
    struct timespec a, b;
    rkb_fs_reset();
    clock_gettime(CLOCK_MONOTONIC, &a);
    for (int i = 0; i < 10000000; i++) rkb_fs_tick();
    clock_gettime(CLOCK_MONOTONIC, &b);
    double ns = ((b.tv_sec - a.tv_sec) * 1e9 + (b.tv_nsec - a.tv_nsec)) / 1e7;
    printf("INFO: rkb_fs_tick() costs about %.1f ns per call on THIS host (not a phone)\n", ns);
}

int main(void) {
    test_constant_frames();
    test_slow_frames_show_in_lows_not_in_average();
    test_hitches_are_counted();
    test_stalls_are_excluded();
    test_ring_keeps_only_recent_frames();
    test_too_few_frames_gives_no_snapshot();
    test_reset();
    test_concurrent_reader_is_safe();
    bench();
    if (failures) { printf("%d check(s) FAILED\n", failures); return 1; }
    printf("all native frame-stats tests passed\n");
    return 0;
}
