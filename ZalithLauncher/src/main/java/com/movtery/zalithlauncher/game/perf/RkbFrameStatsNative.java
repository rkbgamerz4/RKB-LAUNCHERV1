package com.movtery.zalithlauncher.game.perf;

/** JNI entry points of the native per-frame timing recorder (libpojavexec: rkb_frame_stats*.c). */
public final class RkbFrameStatsNative {
    private RkbFrameStatsNative() {}

    /** Frames, avg/low1/low01 FPS, p50/p99/p999/max us, hitches, stalls, window/below100/below70/below90 us, over33 count. */
    public static native boolean nativeSnapshot(long[] out);

    public static native void nativeReset();
}
