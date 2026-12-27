#ifndef RKB_RENDER_STATS_H
#define RKB_RENDER_STATS_H

#include <stdint.h>

enum {
    RKB_RENDER_BACKEND_UNKNOWN = 0,
    RKB_RENDER_BACKEND_EGL_GL = 1,
    RKB_RENDER_BACKEND_OSMESA = 2,
    RKB_RENDER_BACKEND_VIRGL = 3,
    RKB_RENDER_BACKEND_VULKAN = 4,
    RKB_RENDER_BACKEND_SDL_EGL = 5
};

enum {
    RKB_RENDER_STAGE_SWAP_TOTAL = 0,
    RKB_RENDER_STAGE_EGL_SWAP = 1,
    RKB_RENDER_STAGE_WINDOW_LOCK = 2,
    RKB_RENDER_STAGE_GL_FINISH = 3,
    RKB_RENDER_STAGE_WINDOW_POST = 4,
    RKB_RENDER_STAGE_VIRGL_SUBMIT = 5,
    RKB_RENDER_STAGE_COUNT = 6
};

#define RKB_RENDER_SAMPLE_INTERVAL 32u

typedef struct {
    uint64_t samples;
    uint64_t total_ns;
    uint64_t max_ns;
} rkb_render_stage_snapshot;

typedef struct {
    int backend;
    uint64_t sampled_frames;
    rkb_render_stage_snapshot stages[RKB_RENDER_STAGE_COUNT];
} rkb_render_snapshot;

/* Reset/snapshot are concurrent-safe. Contended publications are dropped, never waited for.
 * Stage timings are sampled CPU wall time, not GPU execution time. Each presenting
 * thread must pair begin/end; stages are local until the complete frame publishes. */
void rkb_render_stats_reset(void);
void rkb_render_stats_set_backend(int backend);
void rkb_render_stats_frame_begin(void);
void rkb_render_stats_frame_end(void);
uint64_t rkb_render_stats_stage_begin(void);
void rkb_render_stats_stage_end(int stage, uint64_t start_ns);
extern _Thread_local int rkb_render_stats_sampling_active;
#define RKB_RENDER_STATS_FRAME_END() \
    do { if (rkb_render_stats_sampling_active) rkb_render_stats_frame_end(); } while (0)
#define RKB_RENDER_STATS_STAGE_BEGIN() \
    (rkb_render_stats_sampling_active ? rkb_render_stats_stage_begin() : 0)
#define RKB_RENDER_STATS_STAGE_END(stage, start_ns) \
    do { uint64_t rkb_start_ns = (start_ns); \
         if (rkb_start_ns != 0) rkb_render_stats_stage_end((stage), rkb_start_ns); } while (0)
int rkb_render_stats_snapshot(rkb_render_snapshot *out);

#endif
