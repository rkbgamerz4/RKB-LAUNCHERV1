package com.movtery.zalithlauncher.game.perf;

/** JNI entry points of the native per-frame timing recorder (libpojavexec: rkb_frame_stats*.c). */
public final class RkbFrameStatsNative {
    private RkbFrameStatsNative() {}

    /** Fills out[0..9]: frames, avgFps, low1Fps, low01Fps, p50Us, p99Us, p999Us, maxUs, hitches, stalls. */
    public static native boolean nativeSnapshot(long[] out);

    public static native void nativeReset();

    /** Frame intervals recorded since the last reset (cheap atomic load, no sorting). */
    public static native long nativeFrameCount();
}
