package com.movtery.zalithlauncher.replay;

/** Plain data carried by a recording. Everything here must be information the game client legitimately has. */
public final class ReplayModel {
    private ReplayModel() {}

    public static final class PlayerState {
        public final long timeMs;
        public final double x, y, z;
        public final float yaw, pitch;
        public final int flags;
        /** Index into the dimension table (see RkbrecWriter.dimensionIndex). */
        public final int dimensionIndex;

        public PlayerState(long timeMs, double x, double y, double z, float yaw, float pitch, int flags, int dimensionIndex) {
            this.timeMs = timeMs; this.x = x; this.y = y; this.z = z;
            this.yaw = yaw; this.pitch = pitch; this.flags = flags; this.dimensionIndex = dimensionIndex;
        }
    }

    public static final class Marker {
        public final long timeMs;
        public final String label;
        public Marker(long timeMs, String label) { this.timeMs = timeMs; this.label = label; }
    }

    public static final class Event {
        public final long timeMs;
        public final String kind;
        public final String data;
        public Event(long timeMs, String kind, String data) { this.timeMs = timeMs; this.kind = kind; this.data = data; }
    }
}
