package com.movtery.zalithlauncher.replay;

/**
 * What the launcher is allowed to claim. Recording needs code running INSIDE the game (see
 * docs/RKB_REPLAY_ARCHITECTURE.md); until a game-side adapter exists and has been tested against a real Minecraft
 * version, its status here stays NOT_IMPLEMENTED and the UI must say so.
 */
public final class ReplayCompatibility {
    private ReplayCompatibility() {}

    public enum Status { NOT_IMPLEMENTED, EXPERIMENTAL, SUPPORTED }
    public enum Loader { VANILLA, FABRIC, QUILT, FORGE, NEOFORGE }

    public static final class Support {
        public final Status status;
        public final String reason;
        Support(Status status, String reason) { this.status = status; this.reason = reason; }
        public boolean canRecord() { return status == Status.SUPPORTED || status == Status.EXPERIMENTAL; }
    }

    /** Single source of truth. No game-side adapter exists yet, so nothing is claimed to work. */
    public static Support supportFor(Loader loader, String minecraftVersion) {
        return new Support(Status.NOT_IMPLEMENTED,
                "No in-game recorder adapter for " + loader + " " + minecraftVersion + " has been implemented or tested yet.");
    }
}
