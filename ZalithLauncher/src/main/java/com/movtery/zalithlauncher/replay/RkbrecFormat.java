/*
 * RKB Replay - ".rkbrec" container format, version 1. Pure Java, no Android dependencies, so the same
 * sources can run inside the launcher (reading/validating/managing) and inside the game JVM (recording).
 *
 * Layout (all integers big-endian):
 *   MAGIC            8 bytes  "RKBREC\r\n"   (the \r\n detects text-mode corruption)
 *   formatVersion    u16
 *   flags            u16      (0 in v1)
 *   metadataLength   u32      (<= MAX_METADATA_BYTES)
 *   metadata         u16 count, then count x (UTF key, UTF value)   [DataOutput.writeUTF encoding]
 *   metadataCrc32    u32
 *   chunks...        each:  u8 type | u32 payloadLength | payload | u32 crc32(type, length, payload)
 *
 * Chunk types: 1 PLAYER_STATE, 2 DIMENSION, 3 EVENT, 4 MARKER, 0xFE END. Unknown types are CRC-checked and skipped
 * (forward compatibility). A file without an END chunk is "incomplete" (the recording was interrupted) and is
 * recoverable: the valid prefix is kept and an END chunk with recovered=1 is appended.
 */
package com.movtery.zalithlauncher.replay;

import java.util.zip.CRC32;

public final class RkbrecFormat {
    private RkbrecFormat() {}

    public static final byte[] MAGIC = {'R', 'K', 'B', 'R', 'E', 'C', 0x0D, 0x0A};
    public static final int VERSION = 1;
    public static final String EXTENSION = ".rkbrec";
    public static final String PART_EXTENSION = ".rkbrec.part";

    public static final int MAX_METADATA_BYTES = 64 * 1024;
    public static final int MAX_CHUNK_PAYLOAD = 1 << 20;

    public static final int CHUNK_PLAYER_STATE = 0x01;
    public static final int CHUNK_DIMENSION = 0x02;
    public static final int CHUNK_EVENT = 0x03;
    public static final int CHUNK_MARKER = 0x04;
    public static final int CHUNK_END = 0xFE;

    /** u64 durationMs + u32 stateCount + u32 chunkCount + u8 recovered. */
    public static final int END_PAYLOAD_BYTES = 17;
    /** type(1) + length(4) + payload(17) + crc(4). */
    public static final int END_CHUNK_BYTES = 1 + 4 + END_PAYLOAD_BYTES + 4;

    // PLAYER_STATE flags
    public static final int FLAG_ON_GROUND = 1;
    public static final int FLAG_SNEAKING = 1 << 1;
    public static final int FLAG_SPRINTING = 1 << 2;
    public static final int FLAG_SWIMMING = 1 << 3;
    public static final int FLAG_FLYING = 1 << 4;

    // required metadata keys
    public static final String META_MC_VERSION = "mc_version";
    public static final String META_LOADER = "loader";
    public static final String META_ADAPTER = "adapter";
    public static final String META_WORLD_KIND = "world_kind"; // singleplayer | multiplayer
    public static final String META_PLAYER_NAME = "player_name";
    public static final String META_CREATED_MS = "created_epoch_ms";
    public static final String[] REQUIRED_META = {
            META_MC_VERSION, META_LOADER, META_ADAPTER, META_WORLD_KIND, META_PLAYER_NAME, META_CREATED_MS
    };

    static long crc(int type, int length, byte[] payload) {
        CRC32 c = new CRC32();
        c.update(type);
        c.update((length >>> 24) & 0xFF);
        c.update((length >>> 16) & 0xFF);
        c.update((length >>> 8) & 0xFF);
        c.update(length & 0xFF);
        c.update(payload, 0, length);
        return c.getValue();
    }
}
