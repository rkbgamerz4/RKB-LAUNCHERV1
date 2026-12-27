/* Host tests: compile both files with -DRKB_FS_TEST_HOOKS. */
#if !defined(RKB_FS_TEST_HOOKS)
#error "Compile the recorder tests with -DRKB_FS_TEST_HOOKS"
#endif

#include "rkb_frame_stats.h"

#include <inttypes.h>
#include <pthread.h>
#include <sched.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <time.h>

static int failures = 0;
#define CHECK(cond, msg) do { if (!(cond)) { printf("FAIL: %s (line %d)\n", msg, __LINE__); failures++; } } while (0)
#define CHECK_EQ(a, b, msg) do { uint64_t _a = (a), _b = (b); if (_a != _b) { printf("FAIL: %s: %" PRIu64 " != %" PRIu64 " (line %d)\n", msg, _a, _b, __LINE__); failures++; } } while (0)

static uint64_t clock_us;
static void frame(uint64_t dt_us) { clock_us += dt_us; rkb_fs_tick_at(clock_us); }
static void start(void) { rkb_fs_reset(); clock_us = 1000000; rkb_fs_tick_at(clock_us); }

static atomic_int test_pause_point;
static atomic_int test_checkpoint_reached;
static atomic_int test_checkpoint_release;

void rkb_fs_test_checkpoint(int checkpoint) {
    int expected = checkpoint;
    if (!atomic_compare_exchange_strong(&test_pause_point, &expected, 0)) return;
    atomic_store(&test_checkpoint_reached, 1);
    while (!atomic_load(&test_checkpoint_release)) sched_yield();
}

static void arm_test_checkpoint(int checkpoint) {
    atomic_store(&test_checkpoint_reached, 0);
    atomic_store(&test_checkpoint_release, 0);
    atomic_store(&test_pause_point, checkpoint);
}

static void await_test_checkpoint(void) {
    while (!atomic_load(&test_checkpoint_reached)) sched_yield();
}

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
    CHECK(!rkb_fs_snapshot(NULL), "null snapshot destination is rejected");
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

static void *one_inflight_tick(void *arg) {
    rkb_fs_tick_at(*(uint64_t *) arg);
    return NULL;
}

static void test_reset_rejects_inflight_frame_publication(void) {
    start();
    for (int i = 0; i < 100; i++) frame(10000);
    rkb_frame_snapshot before;
    CHECK(rkb_fs_snapshot(&before), "pre-reset sample is available");

    uint64_t next_time = clock_us + 10000;
    arm_test_checkpoint(RKB_FS_TEST_BEFORE_PUBLISH);
    pthread_t th;
    int create_result = pthread_create(&th, NULL, one_inflight_tick, &next_time);
    CHECK_EQ(create_result, 0, "in-flight frame writer starts");
    if (create_result != 0) return;
    await_test_checkpoint();
    rkb_fs_reset();
    atomic_store(&test_checkpoint_release, 1);
    pthread_join(th, NULL);

    rkb_frame_snapshot after;
    CHECK(!rkb_fs_snapshot(&after), "pre-reset in-flight frame is not published into the new session");
}

struct snapshot_result {
    int available;
    rkb_frame_snapshot value;
};

static void *one_snapshot(void *arg) {
    struct snapshot_result *result = arg;
    result->available = rkb_fs_snapshot(&result->value);
    return NULL;
}

static void test_snapshot_rejects_overlapping_reset(void) {
    start();
    for (int i = 0; i < 100; i++) frame(10000);
    struct snapshot_result result = {0};

    arm_test_checkpoint(RKB_FS_TEST_BEFORE_SNAPSHOT_VALIDATE);
    pthread_t th;
    int create_result = pthread_create(&th, NULL, one_snapshot, &result);
    CHECK_EQ(create_result, 0, "snapshot reader starts");
    if (create_result != 0) return;
    await_test_checkpoint();
    rkb_fs_reset();
    atomic_store(&test_checkpoint_release, 1);
    pthread_join(th, NULL);

    CHECK_EQ(result.available, 0, "snapshot overlapping reset is rejected");
}

static void test_snapshot_rejects_overwrite_during_copy(void) {
    start();
    for (uint32_t i = 0; i < RKB_FS_CAPACITY; i++) frame(10000);

    struct snapshot_result result = {0};
    arm_test_checkpoint(RKB_FS_TEST_BEFORE_SNAPSHOT_COPY);
    pthread_t th;
    int create_result = pthread_create(&th, NULL, one_snapshot, &result);
    CHECK_EQ(create_result, 0, "snapshot reader starts for overwrite test");
    if (create_result != 0) return;
    await_test_checkpoint();

    /* The next tick wraps to and overwrites the oldest slot in the full ring. */
    frame(20000);
    atomic_store(&test_checkpoint_release, 1);
    pthread_join(th, NULL);

    CHECK_EQ(result.available, 0, "snapshot overlapping a ring overwrite is rejected");
}

static void test_snapshot_keeps_captured_window_during_safe_append(void) {
    start();
    for (int i = 0; i < 100; i++) frame(10000);

    struct snapshot_result result = {0};
    arm_test_checkpoint(RKB_FS_TEST_BEFORE_SNAPSHOT_COPY);
    pthread_t th;
    int create_result = pthread_create(&th, NULL, one_snapshot, &result);
    CHECK_EQ(create_result, 0, "snapshot reader starts for safe append test");
    if (create_result != 0) return;
    await_test_checkpoint();
    frame(30000);
    atomic_store(&test_checkpoint_release, 1);
    pthread_join(th, NULL);

    CHECK_EQ(result.available, 1, "append outside captured window does not invalidate snapshot");
    CHECK_EQ(result.value.frames, 100, "snapshot retains its captured frame count");
    CHECK_EQ(result.value.avg_fps, 100, "snapshot retains its captured frame values");
}

static atomic_int writer_done;
static void *writer(void *arg) {
    (void) arg;
    uint64_t t = 1000;
    for (int i = 0; i < 3000000; i++) { t += 4000 + (uint64_t)(i % 7) * 100; rkb_fs_tick_at(t); }
    atomic_store(&writer_done, 1);
    return NULL;
}

static void test_concurrent_reader_is_safe(void) {
    rkb_fs_reset();
    atomic_store(&writer_done, 0);
    pthread_t th;
    pthread_create(&th, NULL, writer, NULL);
    int snaps = 0;
    while (!atomic_load(&writer_done)) {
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

static atomic_int reset_writer_started;
static atomic_int reset_writer_done;

static void *reset_writer(void *arg) {
    (void) arg;
    uint64_t t = 1000;
    atomic_store(&reset_writer_started, 1);
    for (int i = 0; i < 2000000; i++) {
        t += 10000;
        rkb_fs_tick_at(t);
    }
    atomic_store(&reset_writer_done, 1);
    return NULL;
}

static void test_reset_during_recording_is_safe(void) {
    atomic_store(&reset_writer_started, 0);
    atomic_store(&reset_writer_done, 0);
    rkb_fs_reset();
    pthread_t th;
    int create_result = pthread_create(&th, NULL, reset_writer, NULL);
    CHECK_EQ(create_result, 0, "reset writer starts");
    if (create_result != 0) return;
    while (!atomic_load(&reset_writer_started)) { }

    while (!atomic_load(&reset_writer_done)) {
        rkb_fs_reset();
        rkb_frame_snapshot s;
        if (rkb_fs_snapshot(&s)) {
            CHECK(s.frames >= RKB_FS_MIN_FRAMES && s.frames <= RKB_FS_CAPACITY, "concurrent reset snapshot frame count in range");
            CHECK(s.p50_us <= s.p99_us && s.p99_us <= s.p999_us && s.p999_us <= s.max_us, "concurrent reset percentiles ordered");
        }
    }
    pthread_join(th, NULL);

    /* A fresh post-reset sample must contain only intervals written after the reset. */
    start();
    for (int i = 0; i < 100; i++) frame(10000);
    rkb_frame_snapshot s;
    CHECK(rkb_fs_snapshot(&s), "post-concurrency session snapshot available");
    CHECK_EQ(s.frames, 100, "post-concurrency sample excludes previous intervals");
    CHECK_EQ(s.avg_fps, 100, "post-concurrency sample has the expected rate");
}

static void bench(void) {
#if defined(RKB_FS_TEST_HOOKS)
    puts("INFO: benchmark skipped in deterministic test-hook build");
#else
    struct timespec a, b;
    rkb_fs_reset();
    clock_gettime(CLOCK_MONOTONIC, &a);
    for (int i = 0; i < 10000000; i++) rkb_fs_tick();
    clock_gettime(CLOCK_MONOTONIC, &b);
    double ns = ((b.tv_sec - a.tv_sec) * 1e9 + (b.tv_nsec - a.tv_nsec)) / 1e7;
    printf("INFO: rkb_fs_tick() costs about %.1f ns per call on THIS host (not a phone)\n", ns);
#endif
}

static void test_tick_returns_monotonic_timestamp(void) {
    rkb_fs_reset();
    uint64_t first = rkb_fs_tick();
    uint64_t second = rkb_fs_tick();
    CHECK(first > 0, "tick returns a monotonic timestamp");
    CHECK(second >= first, "tick timestamps do not go backwards");
}

static void test_bucket_edges(void) {
    start();
    frame(RKB_FS_STALL_US);
    for (int index = 0; index < 9; index++) frame(102400);
    for (int index = 0; index < 490; index++) frame(102399);
    for (int index = 0; index < 499; index++) frame(1024);
    frame(0);
    rkb_frame_snapshot snapshot = {0};
    CHECK(rkb_fs_snapshot(&snapshot), "bucket edges snapshot");
    CHECK_EQ(snapshot.p50_us, 1024, "median at bucket start");
    CHECK_EQ(snapshot.p99_us, 102399, "p99 at bucket end");
    CHECK_EQ(snapshot.p999_us, 102400, "p999 at next bucket");
    CHECK_EQ(snapshot.max_us, RKB_FS_STALL_US, "inclusive maximum");
    start();
    for (int index = 0; index < 1000; index++) frame(10240 + index);
    CHECK(rkb_fs_snapshot(&snapshot), "shared bucket snapshot");
    CHECK_EQ(snapshot.p50_us, 10739, "shared bucket median");
    CHECK_EQ(snapshot.p99_us, 11229, "shared bucket p99");
    CHECK_EQ(snapshot.p999_us, 11238, "shared bucket p999");
}

static void test_frame_budgets(void) {
    start();
    for (int index = 0; index < 100; index++) {
        frame(10000);
        frame(10001);
        frame(14285);
        frame(14286);
    }
    frame(RKB_FS_STALL_US + 1);
    rkb_frame_snapshot snapshot = {0};
    CHECK(rkb_fs_snapshot(&snapshot), "frame budget snapshot");
    CHECK_EQ(snapshot.window_us, 4857200, "recorded time without stalls");
    CHECK_EQ(snapshot.below100_us, 3857200, "strict 100 FPS threshold");
    CHECK_EQ(snapshot.below70_us, 1428600, "strict 70 FPS threshold");
    CHECK_EQ(snapshot.below90_us, 2857100, "90 FPS time between adjacent budgets");
    start();
    for (int index = 0; index < 100; index++) frame(11111);
    frame(11112);
    frame(33000);
    frame(33001);
    frame(50000);
    frame(50001);
    frame(RKB_FS_STALL_US + 1);
    CHECK(rkb_fs_snapshot(&snapshot), "90 FPS and hitch boundaries");
    CHECK_EQ(snapshot.below90_us, 177114, "strict 90 FPS time excluding stalls");
    CHECK_EQ(snapshot.over33, 3, "strict 33 ms count");
    CHECK_EQ(snapshot.hitches, 1, "strict 50 ms count");
}

int main(void) {
    test_frame_budgets();
    test_bucket_edges();
    test_tick_returns_monotonic_timestamp();
    test_constant_frames();
    test_slow_frames_show_in_lows_not_in_average();
    test_hitches_are_counted();
    test_stalls_are_excluded();
    test_ring_keeps_only_recent_frames();
    test_too_few_frames_gives_no_snapshot();
    test_reset();
    test_reset_rejects_inflight_frame_publication();
    test_snapshot_rejects_overlapping_reset();
    test_snapshot_rejects_overwrite_during_copy();
    test_snapshot_keeps_captured_window_during_safe_append();
    test_concurrent_reader_is_safe();
    test_reset_during_recording_is_safe();
    bench();
    if (failures) { printf("%d check(s) FAILED\n", failures); return 1; }
    printf("all native frame-stats tests passed\n");
    return 0;
}
