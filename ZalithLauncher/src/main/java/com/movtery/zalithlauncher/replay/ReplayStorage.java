package com.movtery.zalithlauncher.replay;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** Replay folder management: unique names, listing, rename, delete and recovery of interrupted recordings. */
public final class ReplayStorage {
    private final File dir;

    public ReplayStorage(File dir) throws IOException {
        this.dir = dir;
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) throw new IOException("cannot create " + dir);
    }

    public File dir() { return dir; }

    public static final class Entry {
        public final File file;
        public final RkbrecMetadata metadata;
        /** true when the END chunk is present and intact (checked cheaply from the last bytes). */
        public final boolean complete;
        public final long durationMs; // only known for complete files
        public final long sizeBytes;
        Entry(File file, RkbrecMetadata metadata, boolean complete, long durationMs, long sizeBytes) {
            this.file = file; this.metadata = metadata; this.complete = complete; this.durationMs = durationMs; this.sizeBytes = sizeBytes;
        }
    }

    /** Keeps letters, digits, space, '-', '_' and '.'; never allows path separators or a leading dot. */
    public static String sanitizeName(String name) {
        StringBuilder sb = new StringBuilder();
        for (char c : name.toCharArray()) {
            if (Character.isLetterOrDigit(c) || c == ' ' || c == '-' || c == '_' || c == '.') sb.append(c);
            else sb.append('_');
        }
        String s = sb.toString().trim();
        while (s.startsWith(".")) s = s.substring(1);
        if (s.endsWith(RkbrecFormat.EXTENSION)) s = s.substring(0, s.length() - RkbrecFormat.EXTENSION.length());
        if (s.length() > 80) s = s.substring(0, 80);
        return s.isEmpty() ? "replay" : s;
    }

    /** A target file that does not exist yet (adds " (2)", " (3)"... when needed). */
    public File newTarget(String baseName) {
        String base = sanitizeName(baseName);
        File f = new File(dir, base + RkbrecFormat.EXTENSION);
        for (int i = 2; f.exists() || new File(dir, f.getName() + ".part").exists(); i++) {
            f = new File(dir, base + " (" + i + ")" + RkbrecFormat.EXTENSION);
        }
        return f;
    }

    /** Like newTarget, but ignores the ".part" of the file being recovered. */
    private File uniqueFinal(String base) {
        File f = new File(dir, base + RkbrecFormat.EXTENSION);
        for (int i = 2; f.exists(); i++) f = new File(dir, base + " (" + i + ")" + RkbrecFormat.EXTENSION);
        return f;
    }

    public List<Entry> list() {
        List<Entry> out = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files == null) return out;
        for (File f : files) {
            if (!f.isFile() || !f.getName().endsWith(RkbrecFormat.EXTENSION)) continue;
            try {
                RkbrecMetadata meta = RkbrecReader.readMetadata(f);
                long[] end = readEnd(f);
                out.add(new Entry(f, meta, end != null, end == null ? 0 : end[0], f.length()));
            } catch (IOException ignored) {
                // unreadable files are simply not listed (validate() reports why)
            }
        }
        Collections.sort(out, new Comparator<Entry>() {
            @Override public int compare(Entry a, Entry b) { return Long.compare(b.file.lastModified(), a.file.lastModified()); }
        });
        return out;
    }

    /** Returns {durationMs} if the last bytes of the file are a valid END chunk, else null. */
    static long[] readEnd(File f) throws IOException {
        if (f.length() < RkbrecFormat.END_CHUNK_BYTES) return null;
        try (RandomAccessFile raf = new RandomAccessFile(f, "r")) {
            raf.seek(f.length() - RkbrecFormat.END_CHUNK_BYTES);
            byte[] buf = new byte[RkbrecFormat.END_CHUNK_BYTES];
            raf.readFully(buf);
            java.io.DataInputStream in = new java.io.DataInputStream(new java.io.ByteArrayInputStream(buf));
            int type = in.readUnsignedByte();
            long len = in.readInt() & 0xFFFFFFFFL;
            if (type != RkbrecFormat.CHUNK_END || len != RkbrecFormat.END_PAYLOAD_BYTES) return null;
            byte[] payload = new byte[RkbrecFormat.END_PAYLOAD_BYTES];
            in.readFully(payload);
            long crc = in.readInt() & 0xFFFFFFFFL;
            if (crc != RkbrecFormat.crc(type, payload.length, payload)) return null;
            long dur = new java.io.DataInputStream(new java.io.ByteArrayInputStream(payload)).readLong();
            return new long[]{dur};
        }
    }

    /** Full validation (every chunk). Never throws; problems are returned as text. */
    public static List<String> validate(File f) {
        List<String> problems = new ArrayList<>();
        try {
            RkbrecReader.ScanResult r = RkbrecReader.scan(f, new RkbrecReader.Visitor() {});
            problems.addAll(r.problems);
            if (!r.complete && problems.isEmpty()) problems.add("incomplete recording");
        } catch (IOException e) {
            problems.add(e.getMessage() == null ? e.toString() : e.getMessage());
        }
        return problems;
    }

    public File rename(File file, String newBaseName) throws IOException {
        if (!file.getParentFile().equals(dir)) throw new IOException("file is not inside the replay folder");
        File target = new File(dir, sanitizeName(newBaseName) + RkbrecFormat.EXTENSION);
        if (target.equals(file)) return file;
        if (target.exists()) throw new IOException("a replay with that name already exists");
        if (!file.renameTo(target)) throw new IOException("rename failed");
        return target;
    }

    public boolean delete(File file) {
        return file.getParentFile().equals(dir) && file.getName().endsWith(RkbrecFormat.EXTENSION) && file.delete();
    }

    /**
     * Repairs interrupted recordings: every "*.rkbrec.part" that is not in [active] keeps its valid prefix, gets an END
     * chunk with recovered=1 and becomes a normal ".rkbrec". Files whose header is unusable are renamed to ".corrupt"
     * (never deleted automatically). Returns the recovered files.
     */
    public List<File> recoverIncomplete(Set<File> active) {
        return recoverIncomplete(active, 30_000L);
    }

    /** [minIdleMs]: parts modified more recently than this are skipped (they may still be written by a running game). */
    public List<File> recoverIncomplete(Set<File> active, long minIdleMs) {
        List<File> recovered = new ArrayList<>();
        long now = System.currentTimeMillis();
        File[] parts = dir.listFiles();
        if (parts == null) return recovered;
        for (File part : parts) {
            if (!part.isFile() || !part.getName().endsWith(RkbrecFormat.PART_EXTENSION)) continue;
            if (active != null && active.contains(part)) continue;
            if (now - part.lastModified() < minIdleMs) continue;
            try {
                RkbrecReader.ScanResult r = RkbrecReader.scan(part, new RkbrecReader.Visitor() {});
                File target = uniqueFinal(part.getName().substring(0, part.getName().length() - RkbrecFormat.PART_EXTENSION.length()));
                if (r.complete) { // crashed after writing END but before the rename: nothing to repair
                    if (part.renameTo(target)) recovered.add(target);
                    continue;
                }
                try (RandomAccessFile raf = new RandomAccessFile(part, "rw")) {
                    raf.setLength(r.validBytes); // drop any partial/corrupt tail
                    raf.seek(r.validBytes);
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    DataOutputStream d = new DataOutputStream(bos);
                    d.writeLong(r.durationMs);
                    d.writeInt((int) r.stateCount);
                    d.writeInt((int) r.chunkCount);
                    d.writeByte(1);
                    byte[] payload = bos.toByteArray();
                    ByteArrayOutputStream chunk = new ByteArrayOutputStream();
                    DataOutputStream cd = new DataOutputStream(chunk);
                    cd.writeByte(RkbrecFormat.CHUNK_END);
                    cd.writeInt(payload.length);
                    cd.write(payload);
                    cd.writeInt((int) RkbrecFormat.crc(RkbrecFormat.CHUNK_END, payload.length, payload));
                    raf.write(chunk.toByteArray());
                    raf.getFD().sync();
                }
                if (part.renameTo(target)) recovered.add(target);
            } catch (IOException invalid) {
                File bad = new File(dir, part.getName() + ".corrupt");
                //noinspection ResultOfMethodCallIgnored
                part.renameTo(bad);
            }
        }
        return recovered;
    }
}
