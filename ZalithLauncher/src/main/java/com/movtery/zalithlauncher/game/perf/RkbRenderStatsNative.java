package com.movtery.zalithlauncher.game.perf;

public final class RkbRenderStatsNative {
    private RkbRenderStatsNative() {}

    /** Fills out[0..19]: backend, sampled frames, then count/mean-ns/max-ns for each stage. */
    public static native boolean nativeSnapshot(long[] out);

    public static native void nativeReset();
}
