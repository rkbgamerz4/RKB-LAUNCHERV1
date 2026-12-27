#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include "rkb_render_stats.h"

static int failures;
static atomic_int reader_done;

#define CHECK(condition, message) do { if (!(condition)) { fprintf(stderr, "FAIL: %s\n", message); failures++; } } while (0)

static void test_backend_and_sampled_stages(void) {
    rkb_render_stats_reset();
    rkb_render_stats_set_backend(RKB_RENDER_BACKEND_OSMESA);
    for (unsigned index = 0; index < RKB_RENDER_SAMPLE_INTERVAL * 3; index++) {
        rkb_render_stats_frame_begin();
        CHECK(rkb_render_stats_sampling_active == ((index + 1) % RKB_RENDER_SAMPLE_INTERVAL == 0),
              "sampling instrumentation is active only at the configured interval");
        uint64_t start = rkb_render_stats_stage_begin();
        rkb_render_stats_stage_end(RKB_RENDER_STAGE_GL_FINISH, start);
        rkb_render_stats_frame_end();
    }

    rkb_render_snapshot snapshot;
    CHECK(rkb_render_stats_snapshot(&snapshot), "sampled snapshot is available");
    CHECK(snapshot.backend == RKB_RENDER_BACKEND_OSMESA, "backend is preserved");
    CHECK(snapshot.sampled_frames == 3, "one of every 32 frames is sampled");
    CHECK(snapshot.stages[RKB_RENDER_STAGE_SWAP_TOTAL].samples == 3, "swap samples are counted");
    CHECK(snapshot.stages[RKB_RENDER_STAGE_GL_FINISH].samples == 3, "finish samples are counted");
    CHECK(snapshot.stages[RKB_RENDER_STAGE_EGL_SWAP].samples == 0, "unused stage stays empty");
    CHECK(snapshot.stages[RKB_RENDER_STAGE_GL_FINISH].max_ns <= snapshot.stages[RKB_RENDER_STAGE_GL_FINISH].total_ns,
          "maximum stage time is bounded by accumulated time");
}

static void test_empty_snapshot_and_reset(void) {
    rkb_render_stats_reset();
    rkb_render_snapshot snapshot;
    CHECK(!rkb_render_stats_snapshot(&snapshot), "no snapshot exists before a sample");
    CHECK(!rkb_render_stats_snapshot(NULL), "null snapshot output is rejected");
    rkb_render_stats_set_backend(RKB_RENDER_BACKEND_VIRGL);
    CHECK(!rkb_render_stats_snapshot(&snapshot), "backend identity alone is not a frame sample");
}

static void test_reset_during_frame(void) {
    rkb_render_stats_reset();
    for (unsigned index = 0; index < RKB_RENDER_SAMPLE_INTERVAL; index++) {
        rkb_render_stats_frame_begin();
        if (index + 1 < RKB_RENDER_SAMPLE_INTERVAL) rkb_render_stats_frame_end();
    }
    uint64_t start = rkb_render_stats_stage_begin();
    rkb_render_stats_reset();
    rkb_render_stats_stage_end(RKB_RENDER_STAGE_GL_FINISH, start);
    rkb_render_stats_frame_end();
    rkb_render_snapshot snapshot;
    CHECK(!rkb_render_stats_snapshot(&snapshot), "reset discards an in-flight frame");
}

static void *resetter(void *unused) {
    (void) unused;
    for (unsigned index = 0; index < 10000; index++) rkb_render_stats_reset();
    return NULL;
}

static void test_concurrent_reset(void) {
    pthread_t reset_thread;
    int result = pthread_create(&reset_thread, NULL, resetter, NULL);
    CHECK(result == 0, "reset thread starts");
    if (result != 0) return;
    for (unsigned index = 0; index < 100000; index++) {
        rkb_render_stats_frame_begin();
        uint64_t start = rkb_render_stats_stage_begin();
        rkb_render_stats_stage_end(RKB_RENDER_STAGE_GL_FINISH, start);
        rkb_render_stats_frame_end();
        rkb_render_snapshot snapshot;
        if (rkb_render_stats_snapshot(&snapshot)) {
            CHECK(snapshot.sampled_frames == snapshot.stages[RKB_RENDER_STAGE_SWAP_TOTAL].samples,
                  "reset cannot publish partial frames");
            for (int stage = 0; stage < RKB_RENDER_STAGE_COUNT; stage++) {
                CHECK(snapshot.stages[stage].max_ns <= snapshot.stages[stage].total_ns,
                      "reset snapshots remain coherent");
            }
        }
    }
    pthread_join(reset_thread, NULL);
}

static void *snapshot_reader(void *unused) {
    (void) unused;
    while (!atomic_load_explicit(&reader_done, memory_order_relaxed)) {
        rkb_render_snapshot snapshot;
        (void) rkb_render_stats_snapshot(&snapshot);
    }
    return NULL;
}

static void test_concurrent_snapshot(void) {
    rkb_render_stats_reset();
    atomic_store_explicit(&reader_done, 0, memory_order_relaxed);
    pthread_t reader;
    int result = pthread_create(&reader, NULL, snapshot_reader, NULL);
    CHECK(result == 0, "snapshot reader thread starts");
    if (result != 0) return;
    for (unsigned index = 0; index < RKB_RENDER_SAMPLE_INTERVAL * 100; index++) {
        rkb_render_stats_frame_begin();
        rkb_render_stats_frame_end();
    }
    atomic_store_explicit(&reader_done, 1, memory_order_relaxed);
    pthread_join(reader, NULL);
    for (unsigned index = 0; index < RKB_RENDER_SAMPLE_INTERVAL; index++) {
        rkb_render_stats_frame_begin();
        rkb_render_stats_frame_end();
    }

    rkb_render_snapshot snapshot;
    CHECK(rkb_render_stats_snapshot(&snapshot), "concurrent snapshot is available");
    CHECK(snapshot.sampled_frames <= 101, "contended samples may be dropped");
    CHECK(snapshot.sampled_frames == snapshot.stages[RKB_RENDER_STAGE_SWAP_TOTAL].samples, "only complete samples publish");
}

int main(void) {
    test_backend_and_sampled_stages();
    test_empty_snapshot_and_reset();
    test_concurrent_snapshot();
    test_reset_during_frame();
    test_concurrent_reset();
    if (failures != 0) return 1;
    puts("All render stats tests passed.");
    return 0;
}
