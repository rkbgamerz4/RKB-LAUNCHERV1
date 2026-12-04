package com.movtery.zalithlauncher.replay;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.CRC32;

/**
 * Reads and validates .rkbrec files. Every chunk is CRC-checked. Scanning stops at the first truncated or corrupt
 * chunk: everything before it is trusted ("valid prefix"), which is what crash recovery relies on.
 */
public final class RkbrecReader {
    private RkbrecReader() {}

    /** Thrown when the header is unusable (not a replay, unsupported version, corrupt metadata). */
    public static final class InvalidReplayException extends IOException {
        private static final long serialVersionUID = 1L;
        public InvalidReplayException(String message) { super(message); }
    }

    public interface Visitor {
        default void onDimension(int index, String name) {}
        default void onPlayerState(ReplayModel.PlayerState s) {}
        default void onMarker(ReplayModel.Marker m) {}
        default void onEvent(ReplayModel.Event e) {}
    }

    public static final class ScanResult {
        public RkbrecMetadata metadata;
        public int formatVersion;
        /** An END chunk with matching counts was found. */
        public boolean complete;
        /** END chunk said the file was repaired after an interrupted recording. */
        public boolean recovered;
        /** Reading stopped early at a bad/partial chunk (the file is incomplete or damaged after validBytes). */
        public boolean truncated;
        /** Offset just after the last good chunk (excluding END). */
        public long validBytes;
        public long durationMs;
        public long stateCount;
        public long chunkCount;
        public int skippedUnknownChunks;
        public final List<String> problems = new ArrayList<>();
    }

    /** Whole replay in memory (fine for the prototype; use {@link #scan} to stream large files). */
    public static final class Data {
        public ScanResult info;
        public final List<String> dimensions = new ArrayList<>();
        public final List<ReplayModel.PlayerState> states = new ArrayList<>();
        public final List<ReplayModel.Marker> markers = new ArrayList<>();
        public final List<ReplayModel.Event> events = new ArrayList<>();
    }

    public static Data read(File file) throws IOException {
        final Data d = new Data();
        d.info = scan(file, new Visitor() {
            @Override public void onDimension(int index, String name) { d.dimensions.add(name); }
            @Override public void onPlayerState(ReplayModel.PlayerState s) { d.states.add(s); }
            @Override public void onMarker(ReplayModel.Marker m) { d.markers.add(m); }
            @Override public void onEvent(ReplayModel.Event e) { d.events.add(e); }
        });
        return d;
    }

    public static ScanResult scan(File file, Visitor visitor) throws IOException {
        if (file.length() < RkbrecFormat.MAGIC.length + 2 + 2 + 4 + 4) throw new InvalidReplayException("file too short");
        ScanResult r = new ScanResult();
        try (CountingInput cin = new CountingInput(new BufferedInputStream(new FileInputStream(file), 64 * 1024))) {
            DataInputStream in = new DataInputStream(cin);
            byte[] magic = new byte[RkbrecFormat.MAGIC.length];
            in.readFully(magic);
            if (!java.util.Arrays.equals(magic, RkbrecFormat.MAGIC)) throw new InvalidReplayException("not a .rkbrec file (bad magic)");
            r.formatVersion = in.readUnsignedShort();
            if (r.formatVersion < 1 || r.formatVersion > RkbrecFormat.VERSION)
                throw new InvalidReplayException("unsupported format version " + r.formatVersion);
            in.readUnsignedShort(); // flags
            long metaLen = in.readInt() & 0xFFFFFFFFL;
            if (metaLen > RkbrecFormat.MAX_METADATA_BYTES) throw new InvalidReplayException("metadata too large");
            byte[] meta = new byte[(int) metaLen];
            in.readFully(meta);
            long metaCrc = in.readInt() & 0xFFFFFFFFL;
            CRC32 c = new CRC32();
            c.update(meta, 0, meta.length);
            if (c.getValue() != metaCrc) throw new InvalidReplayException("metadata checksum mismatch");
            r.metadata = parseMetadata(meta);
            List<String> missing = r.metadata.missingRequired();
            if (!missing.isEmpty()) throw new InvalidReplayException("missing required metadata: " + missing);
            r.validBytes = cin.count;

            int dimCount = 0;
            long lastTime = 0;
            while (true) {
                int type;
                try {
                    type = in.readUnsignedByte();
                } catch (EOFException eof) {
                    r.truncated = true; // clean EOF without END: interrupted recording
                    r.problems.add("no END chunk (recording was interrupted)");
                    break;
                }
                long lenL;
                byte[] payload;
                try {
                    lenL = in.readInt() & 0xFFFFFFFFL;
                    if (lenL > RkbrecFormat.MAX_CHUNK_PAYLOAD) { r.truncated = true; r.problems.add("chunk length out of range"); break; }
                    payload = new byte[(int) lenL];
                    in.readFully(payload);
                    long crc = in.readInt() & 0xFFFFFFFFL;
                    if (crc != RkbrecFormat.crc(type, payload.length, payload)) {
                        r.truncated = true; r.problems.add("chunk checksum mismatch at byte " + r.validBytes); break;
                    }
                } catch (EOFException eof) {
                    r.truncated = true; r.problems.add("partial chunk at end of file"); break;
                }

                if (type == RkbrecFormat.CHUNK_END) {
                    DataInputStream e = new DataInputStream(new ByteArrayInputStream(payload));
                    if (payload.length != RkbrecFormat.END_PAYLOAD_BYTES) { r.problems.add("bad END chunk"); r.truncated = true; break; }
                    long dur = e.readLong();
                    long states = e.readInt() & 0xFFFFFFFFL;
                    long chunks = e.readInt() & 0xFFFFFFFFL;
                    r.recovered = e.readUnsignedByte() != 0;
                    if (states != r.stateCount || chunks != r.chunkCount) {
                        r.problems.add("END counts do not match the data (states " + states + "/" + r.stateCount
                                + ", chunks " + chunks + "/" + r.chunkCount + ")");
                        r.truncated = true;
                        break;
                    }
                    r.durationMs = dur;
                    r.complete = true;
                    break;
                }

                DataInputStream p = new DataInputStream(new ByteArrayInputStream(payload));
                try {
                    switch (type) {
                        case RkbrecFormat.CHUNK_DIMENSION: {
                            int idx = p.readUnsignedShort();
                            String name = p.readUTF();
                            if (idx != dimCount) throw new IOException("dimension index out of order");
                            dimCount++;
                            visitor.onDimension(idx, name);
                            break;
                        }
                        case RkbrecFormat.CHUNK_PLAYER_STATE: {
                            long t = p.readInt() & 0xFFFFFFFFL;
                            double x = p.readDouble(), y = p.readDouble(), z = p.readDouble();
                            float yaw = p.readFloat(), pitch = p.readFloat();
                            int flags = p.readUnsignedByte();
                            int dim = p.readUnsignedShort();
                            if (dim >= dimCount) throw new IOException("state refers to unknown dimension " + dim);
                            if (t < lastTime) throw new IOException("time went backwards");
                            lastTime = t;
                            r.stateCount++;
                            visitor.onPlayerState(new ReplayModel.PlayerState(t, x, y, z, yaw, pitch, flags, dim));
                            break;
                        }
                        case RkbrecFormat.CHUNK_MARKER: {
                            long t = p.readInt() & 0xFFFFFFFFL;
                            lastTime = Math.max(lastTime, t);
                            visitor.onMarker(new ReplayModel.Marker(t, p.readUTF()));
                            break;
                        }
                        case RkbrecFormat.CHUNK_EVENT: {
                            long t = p.readInt() & 0xFFFFFFFFL;
                            lastTime = Math.max(lastTime, t);
                            visitor.onEvent(new ReplayModel.Event(t, p.readUTF(), p.readUTF()));
                            break;
                        }
                        default:
                            r.skippedUnknownChunks++;
                    }
                } catch (IOException bad) {
                    r.truncated = true;
                    r.problems.add("invalid chunk content: " + bad.getMessage());
                    break;
                }
                r.chunkCount++;
                r.validBytes = cin.count;
                r.durationMs = Math.max(r.durationMs, lastTime);
            }
        }
        return r;
    }

    /** Reads only the header (cheap); used for listing replays. */
    public static RkbrecMetadata readMetadata(File file) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(file)))) {
            byte[] magic = new byte[RkbrecFormat.MAGIC.length];
            in.readFully(magic);
            if (!java.util.Arrays.equals(magic, RkbrecFormat.MAGIC)) throw new InvalidReplayException("not a .rkbrec file (bad magic)");
            int ver = in.readUnsignedShort();
            if (ver < 1 || ver > RkbrecFormat.VERSION) throw new InvalidReplayException("unsupported format version " + ver);
            in.readUnsignedShort();
            long metaLen = in.readInt() & 0xFFFFFFFFL;
            if (metaLen > RkbrecFormat.MAX_METADATA_BYTES) throw new InvalidReplayException("metadata too large");
            byte[] meta = new byte[(int) metaLen];
            in.readFully(meta);
            long crc = in.readInt() & 0xFFFFFFFFL;
            CRC32 c = new CRC32();
            c.update(meta, 0, meta.length);
            if (c.getValue() != crc) throw new InvalidReplayException("metadata checksum mismatch");
            return parseMetadata(meta);
        } catch (EOFException e) {
            throw new InvalidReplayException("file too short");
        }
    }

    private static RkbrecMetadata parseMetadata(byte[] meta) throws IOException {
        try {
            DataInputStream d = new DataInputStream(new ByteArrayInputStream(meta));
            int n = d.readUnsignedShort();
            Map<String, String> m = new LinkedHashMap<>();
            for (int i = 0; i < n; i++) m.put(d.readUTF(), d.readUTF());
            return RkbrecMetadata.of(m);
        } catch (EOFException e) {
            throw new InvalidReplayException("corrupt metadata");
        }
    }

    /** Counts bytes consumed so the scanner knows where the valid prefix ends. */
    private static final class CountingInput extends java.io.FilterInputStream {
        long count = 0;
        CountingInput(java.io.InputStream in) { super(in); }
        @Override public int read() throws IOException { int b = super.read(); if (b >= 0) count++; return b; }
        @Override public int read(byte[] b, int off, int len) throws IOException { int n = super.read(b, off, len); if (n > 0) count += n; return n; }
    }
}
