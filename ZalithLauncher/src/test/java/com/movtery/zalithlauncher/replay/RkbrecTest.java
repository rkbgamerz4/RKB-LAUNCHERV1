package com.movtery.zalithlauncher.replay;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.file.Files;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Tests of the replay core. The frames below are TEST DATA to exercise the file format; the product never
 * generates replay data by itself - real frames must come from a game-side adapter.
 */
public class RkbrecTest {
    private static File tmp() throws IOException {
        File d = Files.createTempDirectory("rkbrec").toFile();
        d.deleteOnExit();
        return d;
    }

    private static RkbrecMetadata meta() {
        return RkbrecMetadata.builder()
                .put(RkbrecFormat.META_MC_VERSION, "1.21.1")
                .put(RkbrecFormat.META_LOADER, "fabric")
                .put(RkbrecFormat.META_ADAPTER, "test")
                .put(RkbrecFormat.META_WORLD_KIND, "singleplayer")
                .put(RkbrecFormat.META_PLAYER_NAME, "Steve")
                .put(RkbrecFormat.META_CREATED_MS, "1700000000000")
                .put("note", "unicode \u00e9\u4e2d")
                .build();
    }

    private static File writeSample(File dir, int states, boolean finish) throws IOException {
        File target = new File(dir, "a.rkbrec");
        RkbrecWriter w = new RkbrecWriter(target, meta());
        int ow = w.dimensionIndex("minecraft:overworld");
        int nether = w.dimensionIndex("minecraft:the_nether");
        for (int i = 0; i < states; i++) {
            w.writePlayerState(new ReplayModel.PlayerState(i * 50L, 1.5 + i, 64.0, -2.25 * i, i % 360, -10f, i % 2 == 0 ? RkbrecFormat.FLAG_ON_GROUND : 0, i < states / 2 ? ow : nether));
            if (i == 3) w.writeMarker(new ReplayModel.Marker(i * 50L, "mark"));
            if (i == 4) w.writeEvent(new ReplayModel.Event(i * 50L, "chat", "hello"));
        }
        if (finish) return w.finish();
        w.close();
        return w.partFile();
    }

    @Test
    public void roundTripKeepsEveryValue() throws Exception {
        File dir = tmp();
        File f = writeSample(dir, 100, true);
        assertTrue(f.exists());
        assertFalse(new File(dir, "a.rkbrec.part").exists());
        RkbrecReader.Data d = RkbrecReader.read(f);
        assertTrue(d.info.complete);
        assertFalse(d.info.truncated);
        assertFalse(d.info.recovered);
        assertEquals(100, d.states.size());
        assertEquals(99 * 50L, d.info.durationMs);
        assertEquals("Steve", d.info.metadata.get(RkbrecFormat.META_PLAYER_NAME));
        assertEquals("unicode \u00e9\u4e2d", d.info.metadata.get("note"));
        assertEquals(2, d.dimensions.size());
        ReplayModel.PlayerState s = d.states.get(7);
        assertEquals(350L, s.timeMs);
        assertEquals(8.5, s.x, 0.0);
        assertEquals(64.0, s.y, 0.0);
        assertEquals(-15.75, s.z, 0.0);
        assertEquals(7f, s.yaw, 0f);
        assertEquals(-10f, s.pitch, 0f);
        assertEquals("minecraft:overworld", d.dimensions.get(d.states.get(0).dimensionIndex));
        assertEquals("minecraft:the_nether", d.dimensions.get(d.states.get(99).dimensionIndex));
        assertEquals(1, d.markers.size());
        assertEquals("mark", d.markers.get(0).label);
        assertEquals("hello", d.events.get(0).data);
        assertTrue(ReplayStorage.validate(f).isEmpty());
    }

    @Test
    public void dataIsOnlyInPartFileUntilFinished() throws Exception {
        File dir = tmp();
        File target = new File(dir, "b.rkbrec");
        RkbrecWriter w = new RkbrecWriter(target, meta());
        assertFalse(target.exists());
        assertTrue(w.partFile().exists());
        w.abort();
        assertFalse(w.partFile().exists());
    }

    @Test
    public void writerRejectsBadInput() throws Exception {
        File dir = tmp();
        RkbrecWriter w = new RkbrecWriter(new File(dir, "c.rkbrec"), meta());
        int d = w.dimensionIndex("minecraft:overworld");
        w.writePlayerState(new ReplayModel.PlayerState(100, 0, 0, 0, 0, 0, 0, d));
        try { w.writePlayerState(new ReplayModel.PlayerState(50, 0, 0, 0, 0, 0, 0, d)); fail("time backwards"); } catch (IllegalArgumentException expected) { }
        try { w.writePlayerState(new ReplayModel.PlayerState(200, Double.NaN, 0, 0, 0, 0, 0, d)); fail("NaN"); } catch (IllegalArgumentException expected) { }
        try { w.writePlayerState(new ReplayModel.PlayerState(200, 0, 0, 0, 0, 0, 0, 5)); fail("dimension"); } catch (IllegalArgumentException expected) { }
        w.abort();
        try {
            new RkbrecWriter(new File(dir, "d.rkbrec"), RkbrecMetadata.builder().put("x", "y").build());
            fail("missing metadata");
        } catch (IllegalArgumentException expected) { }
        try { new RkbrecWriter(new File(dir, "e.txt"), meta()); fail("extension"); } catch (IllegalArgumentException expected) { }
    }

    @Test
    public void notAReplayAndFutureVersionAreRejected() throws Exception {
        File dir = tmp();
        File junk = new File(dir, "junk.rkbrec");
        Files.write(junk.toPath(), new byte[64]);
        try { RkbrecReader.read(junk); fail(); } catch (RkbrecReader.InvalidReplayException expected) { }
        File tiny = new File(dir, "tiny.rkbrec");
        Files.write(tiny.toPath(), new byte[3]);
        try { RkbrecReader.read(tiny); fail(); } catch (RkbrecReader.InvalidReplayException expected) { }
        File f = writeSample(dir, 5, true);
        try (RandomAccessFile raf = new RandomAccessFile(f, "rw")) { raf.seek(8); raf.writeShort(99); }
        try { RkbrecReader.read(f); fail("future version"); } catch (RkbrecReader.InvalidReplayException expected) { }
        assertFalse(ReplayStorage.validate(f).isEmpty());
    }

    @Test
    public void corruptionIsDetectedAndEarlierDataIsKept() throws Exception {
        File dir = tmp();
        File f = writeSample(dir, 200, true);
        long mid = f.length() / 2;
        try (RandomAccessFile raf = new RandomAccessFile(f, "rw")) {
            raf.seek(mid);
            int b = raf.read();
            raf.seek(mid);
            raf.write(b ^ 0xFF);
        }
        RkbrecReader.Data d = RkbrecReader.read(f);
        assertFalse(d.info.complete);
        assertTrue(d.info.truncated);
        assertFalse(d.info.problems.isEmpty());
        assertTrue(d.states.size() > 0 && d.states.size() < 200);
        assertFalse(ReplayStorage.validate(f).isEmpty());
    }

    @Test
    public void metadataCorruptionIsRejected() throws Exception {
        File dir = tmp();
        File f = writeSample(dir, 5, true);
        try (RandomAccessFile raf = new RandomAccessFile(f, "rw")) { raf.seek(20); int b = raf.read(); raf.seek(20); raf.write(b ^ 0x55); }
        try { RkbrecReader.read(f); fail(); } catch (RkbrecReader.InvalidReplayException expected) { }
    }

    @Test
    public void interruptedRecordingIsRecoveredWithItsValidPrefix() throws Exception {
        File dir = tmp();
        File part = writeSample(dir, 120, false); // closed without finish(): like a crash after the last flush
        // simulate a torn final write
        try (RandomAccessFile raf = new RandomAccessFile(part, "rw")) { raf.seek(raf.length()); raf.write(new byte[]{1, 0, 0, 0, 39, 1, 2, 3}); }
        RkbrecReader.ScanResult before = RkbrecReader.scan(part, new RkbrecReader.Visitor() {});
        assertFalse(before.complete);
        assertTrue(before.truncated);

        ReplayStorage storage = new ReplayStorage(dir);
        List<File> recovered = storage.recoverIncomplete(Collections.<File>emptySet(), 0);
        assertEquals(1, recovered.size());
        assertEquals("a.rkbrec", recovered.get(0).getName());
        assertFalse(part.exists());

        RkbrecReader.Data d = RkbrecReader.read(recovered.get(0));
        assertTrue(d.info.complete);
        assertTrue(d.info.recovered);
        assertEquals(120, d.states.size());
        assertEquals(119 * 50L, d.info.durationMs);
        assertTrue(ReplayStorage.validate(recovered.get(0)).isEmpty());
    }

    @Test
    public void recoverySkipsActiveAndRecentFilesAndQuarantinesGarbage() throws Exception {
        File dir = tmp();
        File part = writeSample(dir, 10, false);
        ReplayStorage storage = new ReplayStorage(dir);
        assertTrue(storage.recoverIncomplete(Collections.singleton(part), 0).isEmpty());
        assertTrue(part.exists());
        assertTrue("recently modified parts may still be written", storage.recoverIncomplete(null, 60_000).isEmpty());
        File garbage = new File(dir, "g.rkbrec.part");
        Files.write(garbage.toPath(), new byte[100]);
        storage.recoverIncomplete(Collections.singleton(part), 0);
        assertFalse(garbage.exists());
        assertTrue(new File(dir, "g.rkbrec.part.corrupt").exists());
    }

    @Test
    public void unknownChunkTypesAreSkippedForForwardCompatibility() throws Exception {
        File dir = tmp();
        File f = writeSample(dir, 10, true);
        byte[] all = Files.readAllBytes(f.toPath());
        byte[] body = java.util.Arrays.copyOf(all, all.length - RkbrecFormat.END_CHUNK_BYTES);
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bos);
        out.write(body);
        byte[] payload = {1, 2, 3};
        out.writeByte(0x7F); out.writeInt(payload.length); out.write(payload);
        out.writeInt((int) RkbrecFormat.crc(0x7F, payload.length, payload));
        RkbrecReader.ScanResult sr = RkbrecReader.scan(f, new RkbrecReader.Visitor() {});
        byte[] endPayload;
        ByteArrayOutputStream ep = new ByteArrayOutputStream();
        DataOutputStream epd = new DataOutputStream(ep);
        epd.writeLong(sr.durationMs); epd.writeInt((int) sr.stateCount); epd.writeInt((int) sr.chunkCount + 1); epd.writeByte(0);
        endPayload = ep.toByteArray();
        out.writeByte(RkbrecFormat.CHUNK_END); out.writeInt(endPayload.length); out.write(endPayload);
        out.writeInt((int) RkbrecFormat.crc(RkbrecFormat.CHUNK_END, endPayload.length, endPayload));
        File g = new File(dir, "future.rkbrec");
        Files.write(g.toPath(), bos.toByteArray());
        RkbrecReader.Data d = RkbrecReader.read(g);
        assertTrue(d.info.complete);
        assertEquals(1, d.info.skippedUnknownChunks);
        assertEquals(10, d.states.size());
    }

    @Test
    public void endCountMismatchMeansNotComplete() throws Exception {
        File dir = tmp();
        File f = writeSample(dir, 10, true);
        // drop one data chunk's worth of bytes is complex; instead flip a count inside END and fix its CRC
        byte[] all = Files.readAllBytes(f.toPath());
        int endStart = all.length - RkbrecFormat.END_CHUNK_BYTES;
        byte[] payload = java.util.Arrays.copyOfRange(all, endStart + 5, endStart + 5 + RkbrecFormat.END_PAYLOAD_BYTES);
        payload[11] ^= 1; // stateCount low byte
        long crc = RkbrecFormat.crc(RkbrecFormat.CHUNK_END, payload.length, payload);
        System.arraycopy(payload, 0, all, endStart + 5, payload.length);
        int p = all.length - 4;
        all[p] = (byte) (crc >>> 24); all[p + 1] = (byte) (crc >>> 16); all[p + 2] = (byte) (crc >>> 8); all[p + 3] = (byte) crc;
        File g = new File(dir, "bad.rkbrec");
        Files.write(g.toPath(), all);
        RkbrecReader.ScanResult r = RkbrecReader.scan(g, new RkbrecReader.Visitor() {});
        assertFalse(r.complete);
        assertFalse(r.problems.isEmpty());
    }

    // ---------------------------------------------------------------- session

    private static final class FakeClock implements RecordingSession.Clock {
        final AtomicLong now = new AtomicLong(1000);
        @Override public long nowMs() { return now.get(); }
    }

    @Test
    public void sessionHonoursCaptureIntervalAndWritesARealFile() throws Exception {
        File dir = tmp();
        ReplayStorage storage = new ReplayStorage(dir);
        FakeClock clock = new FakeClock();
        RecordingSession.Settings st = new RecordingSession.Settings();
        st.clock = clock;
        st.captureIntervalMs = 50;
        RecordingSession s = new RecordingSession(storage, "My Replay", meta(), st);
        int accepted = 0;
        for (int i = 0; i < 100; i++) {
            RecordingSession.Offer o = s.offerPlayerState(i, 64, i * 2, 90f, 0f, 0, "minecraft:overworld");
            if (o == RecordingSession.Offer.ACCEPTED) accepted++;
            clock.now.addAndGet(10);
        }
        assertEquals(20, accepted);
        assertTrue(s.quickSave("big moment"));
        File f = s.stop();
        assertNotNull(f);
        assertEquals("My Replay.rkbrec", f.getName());
        RkbrecReader.Data d = RkbrecReader.read(f);
        assertTrue(d.info.complete);
        assertEquals(20, d.states.size());
        assertEquals(1, d.markers.size());
        assertEquals("big moment", d.markers.get(0).label);
        assertEquals(0L, d.states.get(0).timeMs);
        assertEquals(RecordingSession.State.STOPPED, s.status().state);
        assertEquals(RecordingSession.Offer.NOT_RECORDING, s.offerPlayerState(0, 0, 0, 0, 0, 0, "minecraft:overworld"));
    }

    @Test
    public void pauseFreezesTheTimeline() throws Exception {
        File dir = tmp();
        FakeClock clock = new FakeClock();
        RecordingSession.Settings st = new RecordingSession.Settings();
        st.clock = clock; st.captureIntervalMs = 0;
        RecordingSession s = new RecordingSession(new ReplayStorage(dir), "p", meta(), st);
        s.offerPlayerState(0, 0, 0, 0, 0, 0, "minecraft:overworld");
        clock.now.addAndGet(100);
        s.offerPlayerState(1, 0, 0, 0, 0, 0, "minecraft:overworld");
        s.pause();
        clock.now.addAndGet(60_000);
        assertEquals(RecordingSession.Offer.SKIPPED_PAUSED, s.offerPlayerState(9, 9, 9, 0, 0, 0, "minecraft:overworld"));
        s.resume();
        clock.now.addAndGet(100);
        s.offerPlayerState(2, 0, 0, 0, 0, 0, "minecraft:overworld");
        RkbrecReader.Data d = RkbrecReader.read(s.stop());
        assertEquals(3, d.states.size());
        assertEquals(200L, d.states.get(2).timeMs); // the minute spent paused is not in the recording
    }

    @Test
    public void queueIsBoundedAndEveryOfferIsAccountedFor() throws Exception {
        File dir = tmp();
        RecordingSession.Settings st = new RecordingSession.Settings();
        st.captureIntervalMs = 0; st.maxQueuedFrames = 16;
        RecordingSession s = new RecordingSession(new ReplayStorage(dir), "q", meta(), st);
        long accepted = 0, dropped = 0;
        for (int i = 0; i < 20000; i++) {
            RecordingSession.Offer o = s.offerPlayerState(i, 0, 0, 0, 0, 0, "minecraft:overworld");
            if (o == RecordingSession.Offer.ACCEPTED) accepted++; else if (o == RecordingSession.Offer.DROPPED_QUEUE_FULL) dropped++;
        }
        File f = s.stop();
        RkbrecReader.Data d = RkbrecReader.read(f);
        assertEquals(20000, accepted + dropped);
        assertEquals(accepted, d.states.size());
        assertEquals(dropped, s.status().framesDropped);
    }

    @Test
    public void durationLimitStopsTheRecordingAndFinishesTheFile() throws Exception {
        File dir = tmp();
        FakeClock clock = new FakeClock();
        RecordingSession.Settings st = new RecordingSession.Settings();
        st.clock = clock; st.captureIntervalMs = 0; st.maxDurationMs = 100;
        RecordingSession s = new RecordingSession(new ReplayStorage(dir), "limit", meta(), st);
        s.offerPlayerState(0, 0, 0, 0, 0, 0, "minecraft:overworld");
        clock.now.addAndGet(500);
        assertEquals(RecordingSession.Offer.NOT_RECORDING, s.offerPlayerState(1, 0, 0, 0, 0, 0, "minecraft:overworld"));
        long deadline = System.currentTimeMillis() + 5000;
        while (s.finishedFile() == null && System.currentTimeMillis() < deadline) Thread.sleep(20);
        assertNotNull(s.finishedFile());
        assertEquals("max duration reached", s.status().stopReason);
        assertTrue(RkbrecReader.read(s.finishedFile()).info.complete);
    }

    @Test
    public void abortDeletesEverything() throws Exception {
        File dir = tmp();
        RecordingSession s = new RecordingSession(new ReplayStorage(dir), "gone", meta(), new RecordingSession.Settings());
        s.offerPlayerState(0, 0, 0, 0, 0, 0, "minecraft:overworld");
        s.abort();
        String[] left = dir.list();
        assertEquals(0, left == null ? 0 : left.length);
    }

    // ---------------------------------------------------------------- storage + compatibility

    @Test
    public void storageNamesAreSafeAndUnique() throws Exception {
        File dir = tmp();
        ReplayStorage storage = new ReplayStorage(dir);
        String evil = ReplayStorage.sanitizeName("../../etc/passwd");
        assertFalse(evil.contains("/"));
        assertFalse(evil.startsWith("."));
        assertEquals("replay", ReplayStorage.sanitizeName("..."));
        File a = writeSample(dir, 5, true);
        File next = storage.newTarget("a");
        assertEquals("a (2).rkbrec", next.getName());
        File renamed = storage.rename(a, "../Better Name");
        assertEquals(dir, renamed.getParentFile());
        assertEquals("_Better Name.rkbrec", renamed.getName());
        assertTrue(renamed.exists());
        File other = new File(dir, "x.rkbrec");
        Files.copy(renamed.toPath(), other.toPath());
        try { storage.rename(other, "../Better Name"); fail("duplicate"); } catch (IOException expected) { }
        assertTrue(storage.delete(other));
        File outside = File.createTempFile("outside", ".rkbrec");
        outside.deleteOnExit();
        assertFalse(storage.delete(outside));
        assertTrue(outside.exists());
    }

    @Test
    public void listingShowsCompletenessAndDurationFromTheFooter() throws Exception {
        File dir = tmp();
        File good = writeSample(dir, 60, true);
        File part = new File(dir, "inc.rkbrec");
        Files.copy(good.toPath(), part.toPath());
        // cut the footer off to mimic an incomplete file that still has the right extension
        try (RandomAccessFile raf = new RandomAccessFile(part, "rw")) { raf.setLength(raf.length() - RkbrecFormat.END_CHUNK_BYTES); }
        List<ReplayStorage.Entry> list = new ReplayStorage(dir).list();
        assertEquals(2, list.size());
        for (ReplayStorage.Entry e : list) {
            if (e.file.getName().equals("a.rkbrec")) { assertTrue(e.complete); assertEquals(59 * 50L, e.durationMs); }
            else { assertFalse(e.complete); }
            assertEquals("fabric", e.metadata.get(RkbrecFormat.META_LOADER));
        }
    }

    @Test
    public void compatibilityNeverClaimsSupportWithoutAnAdapter() {
        for (ReplayCompatibility.Loader l : ReplayCompatibility.Loader.values()) {
            ReplayCompatibility.Support s = ReplayCompatibility.supportFor(l, "1.21.1");
            assertEquals(ReplayCompatibility.Status.NOT_IMPLEMENTED, s.status);
            assertFalse(s.canRecord());
            assertNotNull(s.reason);
        }
        assertNull(null);
    }
}
