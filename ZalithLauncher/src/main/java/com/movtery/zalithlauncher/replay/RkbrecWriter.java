package com.movtery.zalithlauncher.replay;

import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * Writes a .rkbrec file. Data goes to "&lt;name&gt;.rkbrec.part"; only {@link #finish()} writes the END chunk, syncs the
 * file and renames it to ".rkbrec", so a finished file is never half-written. Not thread-safe (one writer thread).
 */
public final class RkbrecWriter implements Closeable {
    private final File target;
    private final File part;
    private final FileOutputStream fos;
    private final DataOutputStream out;
    private final Map<String, Integer> dimensions = new LinkedHashMap<>();
    private long lastTimeMs = 0;
    private long stateCount = 0;
    private long chunkCount = 0;
    private long bytesWritten = 0;
    private boolean closed = false;

    /** @param target final file; it must end with ".rkbrec" and must not exist yet. */
    public RkbrecWriter(File target, RkbrecMetadata metadata) throws IOException {
        if (!target.getName().endsWith(RkbrecFormat.EXTENSION)) throw new IllegalArgumentException("target must end with .rkbrec");
        if (target.exists()) throw new IOException("target already exists: " + target.getName());
        java.util.List<String> missing = metadata.missingRequired();
        if (!missing.isEmpty()) throw new IllegalArgumentException("missing required metadata: " + missing);
        this.target = target;
        this.part = new File(target.getParentFile(), target.getName() + ".part");
        if (part.exists() && !part.delete()) throw new IOException("cannot replace stale part file");
        this.fos = new FileOutputStream(part);
        this.out = new DataOutputStream(new BufferedOutputStream(fos, 32 * 1024));
        try {
            writeHeader(metadata);
        } catch (IOException | RuntimeException e) {
            abort();
            throw e;
        }
    }

    private void writeHeader(RkbrecMetadata metadata) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream mo = new DataOutputStream(bos);
        Map<String, String> m = metadata.asMap();
        mo.writeShort(m.size());
        for (Map.Entry<String, String> e : m.entrySet()) {
            mo.writeUTF(e.getKey());
            mo.writeUTF(e.getValue());
        }
        byte[] meta = bos.toByteArray();
        if (meta.length > RkbrecFormat.MAX_METADATA_BYTES) throw new IllegalArgumentException("metadata too large");
        CRC32 crc = new CRC32();
        crc.update(meta, 0, meta.length);
        out.write(RkbrecFormat.MAGIC);
        out.writeShort(RkbrecFormat.VERSION);
        out.writeShort(0);
        out.writeInt(meta.length);
        out.write(meta);
        out.writeInt((int) crc.getValue());
        bytesWritten += RkbrecFormat.MAGIC.length + 2 + 2 + 4 + meta.length + 4;
    }

    private void writeChunk(int type, byte[] payload) throws IOException {
        ensureOpen();
        if (payload.length > RkbrecFormat.MAX_CHUNK_PAYLOAD) throw new IllegalArgumentException("chunk too large");
        out.writeByte(type);
        out.writeInt(payload.length);
        out.write(payload);
        out.writeInt((int) RkbrecFormat.crc(type, payload.length, payload));
        bytesWritten += 1 + 4 + payload.length + 4;
        chunkCount++;
    }

    /** Registers a dimension name and returns its table index (writes a DIMENSION chunk on first use). */
    public int dimensionIndex(String name) throws IOException {
        Integer idx = dimensions.get(name);
        if (idx != null) return idx;
        if (dimensions.size() >= 0xFFFF) throw new IOException("too many dimensions");
        int n = dimensions.size();
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(bos);
        d.writeShort(n);
        d.writeUTF(name);
        writeChunk(RkbrecFormat.CHUNK_DIMENSION, bos.toByteArray());
        dimensions.put(name, n);
        return n;
    }

    public void writePlayerState(ReplayModel.PlayerState s) throws IOException {
        if (s.timeMs < lastTimeMs) throw new IllegalArgumentException("time went backwards: " + s.timeMs + " < " + lastTimeMs);
        if (!finite(s.x) || !finite(s.y) || !finite(s.z) || !finite(s.yaw) || !finite(s.pitch))
            throw new IllegalArgumentException("non-finite value in player state");
        if (s.dimensionIndex < 0 || s.dimensionIndex >= dimensions.size())
            throw new IllegalArgumentException("unknown dimension index " + s.dimensionIndex);
        ByteArrayOutputStream bos = new ByteArrayOutputStream(39);
        DataOutputStream d = new DataOutputStream(bos);
        d.writeInt((int) s.timeMs);
        d.writeDouble(s.x); d.writeDouble(s.y); d.writeDouble(s.z);
        d.writeFloat(s.yaw); d.writeFloat(s.pitch);
        d.writeByte(s.flags);
        d.writeShort(s.dimensionIndex);
        writeChunk(RkbrecFormat.CHUNK_PLAYER_STATE, bos.toByteArray());
        lastTimeMs = s.timeMs;
        stateCount++;
    }

    public void writeMarker(ReplayModel.Marker m) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(bos);
        d.writeInt((int) m.timeMs);
        d.writeUTF(m.label);
        writeChunk(RkbrecFormat.CHUNK_MARKER, bos.toByteArray());
        lastTimeMs = Math.max(lastTimeMs, m.timeMs);
    }

    public void writeEvent(ReplayModel.Event e) throws IOException {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream d = new DataOutputStream(bos);
        d.writeInt((int) e.timeMs);
        d.writeUTF(e.kind);
        d.writeUTF(e.data);
        writeChunk(RkbrecFormat.CHUNK_EVENT, bos.toByteArray());
        lastTimeMs = Math.max(lastTimeMs, e.timeMs);
    }

    public void flush() throws IOException { ensureOpen(); out.flush(); }

    public long bytesWritten() { return bytesWritten; }
    public long stateCount() { return stateCount; }
    public long lastTimeMs() { return lastTimeMs; }
    public File partFile() { return part; }

    /** Writes the END chunk, syncs to disk and atomically renames to the final name. Returns the final file. */
    public File finish() throws IOException {
        ensureOpen();
        out.flush();
        long chunksBeforeEnd = chunkCount;
        ByteArrayOutputStream bos = new ByteArrayOutputStream(RkbrecFormat.END_PAYLOAD_BYTES);
        DataOutputStream d = new DataOutputStream(bos);
        d.writeLong(lastTimeMs);
        d.writeInt((int) stateCount);
        d.writeInt((int) chunksBeforeEnd);
        d.writeByte(0);
        writeChunk(RkbrecFormat.CHUNK_END, bos.toByteArray());
        out.flush();
        fos.getFD().sync();
        out.close();
        closed = true;
        if (!part.renameTo(target)) throw new IOException("could not rename " + part.getName() + " to " + target.getName());
        return target;
    }

    /** Discards the recording (deletes the part file). */
    public void abort() {
        if (!closed) {
            closed = true;
            try { out.close(); } catch (IOException ignored) { }
        }
        //noinspection ResultOfMethodCallIgnored
        part.delete();
    }

    /** Closing without {@link #finish()} keeps the .part file so it can be recovered later. */
    @Override
    public void close() throws IOException {
        if (!closed) {
            closed = true;
            out.flush();
            out.close();
        }
    }

    private void ensureOpen() throws IOException { if (closed) throw new IOException("writer closed"); }

    private static boolean finite(double v) { return !Double.isNaN(v) && !Double.isInfinite(v); }
}
