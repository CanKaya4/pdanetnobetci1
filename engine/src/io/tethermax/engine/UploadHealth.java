package io.tethermax.engine;

import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Passive TCP upload accounting at the Java socket boundary. Pending bytes are
 * exact only for data already read into this relay; ADB/USB and kernel send
 * buffers are outside this measurement. A completed write means kernel socket
 * acceptance, never TCP acknowledgement or delivery to the remote application.
 */
public final class UploadHealth {
    public static final long WINDOW_MS = 4000;
    private static final long WINDOW = TimeUnit.MILLISECONDS.toNanos(WINDOW_MS);
    private static final long BUCKET = TimeUnit.MILLISECONDS.toNanos(250);
    private static final int BUCKETS = 16, WRITE_SAMPLES = 128;

    static final class Transfer {
        final long epoch;
        long pending, writingAt;
        int writing;
        Transfer(long epoch){this.epoch=epoch;}
    }

    public static final class Snapshot {
        public final long pendingBytes, socketPendingBytes, recentAcceptedBytes, acceptedBytes;
        public final int activeWrites;
        public final double oldestWriteMs, socketMbps, writeP95Ms;
        private Snapshot(long pending, long socketPending, int active, double oldest,
                long recent, long accepted, double p95) {
            pendingBytes = pending; socketPendingBytes = socketPending;
            activeWrites = active; oldestWriteMs = oldest;
            recentAcceptedBytes = recent; acceptedBytes = accepted;
            socketMbps = recent * 8.0 / (WINDOW_MS * 1000.0);
            writeP95Ms = p95;
        }
    }

    private final Set<Transfer> transfers = Collections.newSetFromMap(new IdentityHashMap<Transfer, Boolean>());
    private final long[] bucketNumber = new long[BUCKETS], bucketBytes = new long[BUCKETS];
    private final boolean[] bucketUsed = new boolean[BUCKETS];
    private final long[] writeAt = new long[WRITE_SAMPLES], writeNanos = new long[WRITE_SAMPLES];
    private int writeNext, writeCount;
    private long pending, accepted, epoch;

    synchronized long epoch(){return epoch;}
    /** Existing sockets retain their original epoch and cannot populate a new Network's pressure. */
    synchronized void clearWindow(){
        epoch++;pending=0;writeNext=writeCount=0;Arrays.fill(bucketUsed,false);
    }
    synchronized Transfer open(){return open(epoch);}
    synchronized Transfer open(long socketEpoch) {
        Transfer transfer = new Transfer(socketEpoch); transfers.add(transfer); return transfer;
    }
    synchronized void queued(Transfer transfer, int bytes) {
        if (!transfers.contains(transfer) || bytes < 0 || transfer.pending != 0)
            throw new IllegalArgumentException("invalid upload batch");
        transfer.pending = bytes;if(transfer.epoch==epoch)pending += bytes;
    }
    synchronized void writing(Transfer transfer, long now, int bytes) {
        if (!transfers.contains(transfer) || bytes <= 0 || bytes > transfer.pending || transfer.writing != 0)
            throw new IllegalArgumentException("invalid socket write");
        transfer.writingAt = now; transfer.writing = bytes;
    }
    synchronized void written(Transfer transfer, long now, boolean success) {
        if (!transfers.contains(transfer) || transfer.writing == 0)
            throw new IllegalArgumentException("socket write not active");
        // A reordered/faulty timestamp cannot invent throughput or wait time.
        if (transfer.epoch==epoch && now >= transfer.writingAt) {
            writeAt[writeNext] = now; writeNanos[writeNext] = now - transfer.writingAt;
            writeNext = (writeNext + 1) % WRITE_SAMPLES;
            writeCount = Math.min(WRITE_SAMPLES, writeCount + 1);
            if (success) {
                long number = Math.floorDiv(now, BUCKET);
                int slot = (int)Math.floorMod(number, (long)BUCKETS);
                if (!bucketUsed[slot] || bucketNumber[slot] != number) {
                    bucketNumber[slot] = number; bucketBytes[slot] = 0; bucketUsed[slot] = true;
                }
                bucketBytes[slot] += transfer.writing;
            }
        }
        if (success) {
            accepted += transfer.writing;
            transfer.pending -= transfer.writing;if(transfer.epoch==epoch)pending -= transfer.writing;
        }
        transfer.writing = 0;
    }
    synchronized void close(Transfer transfer) {
        if (transfers.remove(transfer)) { if(transfer.epoch==epoch)pending -= transfer.pending;transfer.pending = 0; transfer.writing = 0; }
    }
    public synchronized Snapshot snapshot(long now) {
        long socketPending = 0, oldest = 0, recent = 0;
        int active = 0;
        for (Transfer transfer : transfers) {
            if (transfer.epoch==epoch && transfer.writing > 0) {
                socketPending += transfer.writing; active++;
                if (now >= transfer.writingAt) oldest = Math.max(oldest, now - transfer.writingAt);
            }
        }
        long number = Math.floorDiv(now, BUCKET);
        for (int slot = 0; slot < BUCKETS; slot++)
            if (bucketUsed[slot] && number >= bucketNumber[slot] && number - bucketNumber[slot] < BUCKETS)
                recent += bucketBytes[slot];
        long[] durations = new long[writeCount]; int count = 0;
        for (int i = 0; i < writeCount; i++)
            if (now >= writeAt[i] && now - writeAt[i] < WINDOW) durations[count++] = writeNanos[i];
        double p95 = 0;
        if (count > 0) { Arrays.sort(durations, 0, count); p95 = durations[(count - 1) * 95 / 100] / 1e6; }
        return new Snapshot(pending, socketPending, active, oldest / 1e6, recent, accepted, p95);
    }
}
