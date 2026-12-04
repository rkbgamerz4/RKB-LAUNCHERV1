package com.movtery.zalithlauncher.replay;

import java.io.File;
import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * One recording. Capture code (running wherever the game state is available) calls {@link #offerPlayerState}; a single
 * background thread serializes to disk, so the game thread only does a bounded, non-blocking queue insert.
 *
 * Limits (all configurable): minimum interval between stored frames, queue size (the memory limit - frames are
 * dropped and counted, never buffered without bound), maximum duration and maximum file size (auto-stop).
 */
public final class RecordingSession {
    public enum State { RECORDING, PAUSED, STOPPED, FAILED }
    public enum Offer { ACCEPTED, SKIPPED_INTERVAL, SKIPPED_PAUSED, DROPPED_QUEUE_FULL, NOT_RECORDING }

    public interface Clock { long nowMs(); }

    public static final class Settings {
        public long captureIntervalMs = 50;      // ~20 stored frames per second at most
        public int maxQueuedFrames = 2048;       // memory limit (~100 KB)
        public long maxDurationMs = 0;           // 0 = unlimited
        public long maxFileBytes = 256L << 20;   // 256 MB
        public long flushIntervalMs = 1000;
        public Clock clock = new Clock() { @Override public long nowMs() { return System.nanoTime() / 1_000_000L; } };
    }

    public static final class Status {
        public final State state;
        public final long elapsedMs;
        public final long framesWritten;
        public final long framesDropped;
        public final long framesSkipped;
        public final long fileBytes;
        public final String stopReason;
        public final String failure;
        Status(State state, long elapsedMs, long framesWritten, long framesDropped, long framesSkipped, long fileBytes, String stopReason, String failure) {
            this.state = state; this.elapsedMs = elapsedMs; this.framesWritten = framesWritten; this.framesDropped = framesDropped;
            this.framesSkipped = framesSkipped; this.fileBytes = fileBytes; this.stopReason = stopReason; this.failure = failure;
        }
    }

    private static final Object STOP = new Object();

    private final RkbrecWriter writer;
    private final File target;
    private final Settings settings;
    private final BlockingQueue<Object> queue;
    private final Thread thread;
    private final long startedAt;

    private volatile State state = State.RECORDING;
    private volatile String stopReason = "";
    private volatile String failure = null;
    private volatile long framesWritten = 0;
    private volatile long framesDropped = 0;
    private volatile long framesSkipped = 0;
    private volatile long fileBytes = 0;
    private volatile File finished = null;

    private long pausedTotal = 0;
    private long pausedAt = -1;
    private long lastAcceptedMs = Long.MIN_VALUE;
    private volatile boolean flushRequested = false;

    /** Item queued for the writer thread. */
    private static final class Frame {
        final long t; final double x, y, z; final float yaw, pitch; final int flags; final String dimension;
        Frame(long t, double x, double y, double z, float yaw, float pitch, int flags, String dimension) {
            this.t = t; this.x = x; this.y = y; this.z = z; this.yaw = yaw; this.pitch = pitch; this.flags = flags; this.dimension = dimension;
        }
    }

    public RecordingSession(ReplayStorage storage, String baseName, RkbrecMetadata metadata, Settings settings) throws IOException {
        this.settings = settings;
        this.target = storage.newTarget(baseName);
        this.writer = new RkbrecWriter(target, metadata);
        this.queue = new ArrayBlockingQueue<>(Math.max(16, settings.maxQueuedFrames));
        this.startedAt = settings.clock.nowMs();
        this.thread = new Thread(new Runnable() { @Override public void run() { loop(); } }, "rkb-replay-writer");
        this.thread.setDaemon(true);
        this.thread.start();
    }

    /** The finished ".rkbrec" once the writer thread has completed (also after an automatic stop), else null. */
    public File finishedFile() { return finished; }

    /** The ".part" file being written (so storage recovery can skip it). */
    public File partFile() { return writer.partFile(); }

    private synchronized long elapsed() {
        long now = settings.clock.nowMs();
        long paused = pausedTotal + (pausedAt >= 0 ? now - pausedAt : 0);
        return Math.max(0, now - startedAt - paused);
    }

    /** Safe to call from the game thread: never blocks, never throws. */
    public synchronized Offer offerPlayerState(double x, double y, double z, float yaw, float pitch, int flags, String dimension) {
        if (state == State.PAUSED) return Offer.SKIPPED_PAUSED;
        if (state != State.RECORDING) return Offer.NOT_RECORDING;
        long t = elapsed();
        if (settings.maxDurationMs > 0 && t >= settings.maxDurationMs) { requestStop("max duration reached"); return Offer.NOT_RECORDING; }
        if (fileBytes >= settings.maxFileBytes) { requestStop("max file size reached"); return Offer.NOT_RECORDING; }
        if (lastAcceptedMs != Long.MIN_VALUE && t - lastAcceptedMs < settings.captureIntervalMs) {
            framesSkipped++;
            return Offer.SKIPPED_INTERVAL;
        }
        if (!queue.offer(new Frame(t, x, y, z, yaw, pitch, flags, dimension))) {
            framesDropped++;
            return Offer.DROPPED_QUEUE_FULL;
        }
        lastAcceptedMs = t;
        return Offer.ACCEPTED;
    }

    /** Adds a labelled marker at the current time and asks for an immediate flush to disk ("quick save"). */
    public synchronized boolean quickSave(String label) {
        if (state != State.RECORDING && state != State.PAUSED) return false;
        boolean ok = queue.offer(new ReplayModel.Marker(elapsed(), label));
        if (ok) flushRequested = true;
        return ok;
    }

    public synchronized void pause() {
        if (state == State.RECORDING) { state = State.PAUSED; pausedAt = settings.clock.nowMs(); }
    }

    public synchronized void resume() {
        if (state == State.PAUSED) { pausedTotal += settings.clock.nowMs() - pausedAt; pausedAt = -1; state = State.RECORDING; }
    }

    private void requestStop(String reason) {
        if (stopReason.isEmpty()) stopReason = reason;
        state = State.STOPPED;
        queue.offer(STOP); // queue may be full; stop() also enqueues blockingly
    }

    /** Ends the recording and returns the finished ".rkbrec" (null if it failed). Blocks briefly while the writer drains. */
    public File stop() {
        synchronized (this) {
            if (state == State.RECORDING || state == State.PAUSED) { state = State.STOPPED; if (stopReason.isEmpty()) stopReason = "stopped by user"; }
        }
        try {
            queue.offer(STOP, 5, TimeUnit.SECONDS);
            thread.join(15_000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return finished;
    }

    /** Throws the recording away. */
    public void abort() {
        synchronized (this) { state = State.STOPPED; stopReason = "aborted"; }
        thread.interrupt();
        try { thread.join(5_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        writer.abort();
    }

    public synchronized Status status() {
        return new Status(state, elapsed(), framesWritten, framesDropped, framesSkipped, fileBytes, stopReason, failure);
    }

    private void loop() {
        long lastFlush = System.nanoTime();
        try {
            while (true) {
                Object item = queue.poll(200, TimeUnit.MILLISECONDS);
                if (item == STOP) break;
                // auto-stop (limits) may not have been able to enqueue STOP when the queue was full
                if (item == null && state == State.STOPPED && queue.isEmpty()) break;
                if (item instanceof Frame) {
                    Frame f = (Frame) item;
                    int dim = writer.dimensionIndex(f.dimension);
                    writer.writePlayerState(new ReplayModel.PlayerState(f.t, f.x, f.y, f.z, f.yaw, f.pitch, f.flags, dim));
                    framesWritten = writer.stateCount();
                } else if (item instanceof ReplayModel.Marker) {
                    writer.writeMarker((ReplayModel.Marker) item);
                }
                fileBytes = writer.bytesWritten();
                long now = System.nanoTime();
                if (flushRequested || now - lastFlush >= settings.flushIntervalMs * 1_000_000L) {
                    writer.flush();
                    flushRequested = false;
                    lastFlush = now;
                }
            }
            finished = writer.finish();
        } catch (InterruptedException e) {
            // abort(): the caller deletes the part file
        } catch (IOException | RuntimeException e) {
            failure = e.getMessage() == null ? e.toString() : e.getMessage();
            state = State.FAILED;
            try { writer.close(); } catch (IOException ignored) { } // keep the .part so it can be recovered
        }
    }
}
