package io.tethermax.app;

/**
 * Conservative, passive upload guard for the automatic profile. It acts only on
 * sustained, authenticated dual-path delay while upload is actually loaded.
 * The returned ceiling is for bulk TCP writes, never UDP or radio configuration.
 * No bandwidth estimate is inferred from signal bars, dBm or idle throughput.
 */
public final class SmartLinkPolicy {
    public static final long LEASE_MS = 8000;
    private static final long MAX_HOST_AGE_MS = 5000;
    private static final long MIN_SAMPLE_GAP_MS = 750;
    private static final long MAX_SAMPLE_GAP_MS = 4000;
    private static final long MAX_EPISODE_MS = 30000;
    private String network, session;
    private long sequence = -1, acceptedAt = -1, evidenceAt = -1;
    private long leaseUntil, episodeAt = -1, adjustedAt = -1;
    private int delayed, healthy, idle;
    private double ceiling, anchor;
    private boolean available, automatic, optionalReduced;
    private String state = "waiting", reason = "Güncel Windows ölçümü bekleniyor";

    public static final class Decision {
        /** Zero means no additional phone-side ceiling. */
        public final double bulkUploadMbps;
        /** Remaining authority for this decision; reapplying it cannot renew the guard. */
        public final long leaseRemainingMs;
        public final boolean reduceOptionalWork;
        public final String state, reason;
        private Decision(double ceiling, long leaseRemainingMs, boolean reduced, String state, String reason) {
            this.bulkUploadMbps = ceiling;
            this.leaseRemainingMs = leaseRemainingMs;
            this.reduceOptionalWork = reduced;
            this.state = state;
            this.reason = reason;
        }
    }

    /** Clear evidence after cellular Network replacement; no persistent learned cap. */
    public synchronized void reset() {
        network = null; session = null; sequence = -1; acceptedAt = -1;
        clearGuard();
        available = false; automatic = true; optionalReduced = false;
        state = "waiting"; reason = "Yeni bağlantı için güncel ölçüm bekleniyor";
    }

    /**
     * hostSession identifies the authenticated host session. sampleSequence must
     * identify distinct measurement evidence; the caller separately rejects old
     * host byte counters before combining them with newer path measurements.
     * trustedDualPath must mean two valid independent baselines, not a timeout
     * lower bound, a single reflector, DNS timing or a cached signal reading.
     * now and hostAge use elapsed/monotonic time in milliseconds.
     */
    public synchronized Decision update(long now, String networkKey, String hostSession,
            long sampleSequence, long hostAge, boolean networkAvailable, boolean autoMode,
            boolean trustedDualPath, double pathDelayMs, double uploadMbps,
            double hostCeilingMbps, boolean gaming, boolean reduced) {
        available = networkAvailable; automatic = autoMode;
        optionalReduced = gaming || reduced;
        if (now < 0 || !networkAvailable || networkKey == null || networkKey.length() == 0) {
            clearIdentity(); clearGuard();
            state = "offline"; reason = "Hücresel bağlantı bekleniyor";
            return snapshot(now);
        }
        if (!networkKey.equals(network) || !same(hostSession, session)) {
            clearIdentity(); clearGuard(); network = networkKey; session = hostSession;
        }
        if (!autoMode) {
            clearGuard();
            state = "manual"; reason = "Seçilen profil korunuyor";
            return snapshot(now);
        }
        if (hostSession == null || hostSession.length() == 0 || sampleSequence < 0
                || hostAge < 0 || hostAge > MAX_HOST_AGE_MS) {
            clearGuard(); state = "waiting"; reason = "Güncel Windows ölçümü bekleniyor";
            return snapshot(now);
        }
        long observedAt = now - hostAge;
        if (observedAt < 0 || (acceptedAt >= 0 && observedAt < acceptedAt)) {
            clearGuard(); state = "waiting"; reason = "Ölçüm zamanı doğrulanamadı";
            return snapshot(now);
        }
        if (!trustedDualPath || !finite(pathDelayMs, 0, 1000)
                || !finite(uploadMbps, 0, 10000) || !finite(hostCeilingMbps, 0, 10000)) {
            clearGuard(); state = "monitoring";
            reason = "İki yolun güncel gecikme kanıtı bekleniyor";
            return snapshot(now);
        }
        // Loss of trust above clears immediately even if the sequence repeats.
        // Repainting a still-valid snapshot cannot renew or build evidence.
        if (sampleSequence <= sequence) return snapshot(now);
        sequence = sampleSequence;
        if (acceptedAt >= 0 && observedAt - acceptedAt < MIN_SAMPLE_GAP_MS)
            return snapshot(now);
        if (acceptedAt >= 0 && observedAt - acceptedAt > MAX_SAMPLE_GAP_MS) clearGuard();
        acceptedAt = observedAt;
        if (ceiling > 0 && observedAt >= leaseUntil) clearGuard();
        if (ceiling > 0 && observedAt - episodeAt >= MAX_EPISODE_MS) {
            clearGuard(); state = "monitoring";
            reason = "Geçici koruma sona erdi; bağlantı yeniden izleniyor";
            return snapshot(now);
        }
        boolean loaded = uploadMbps >= 0.5;
        boolean congested = pathDelayMs > 60;
        if (ceiling == 0) {
            healthy = idle = 0;
            if (loaded && congested) {
                if (delayed == 0) evidenceAt = observedAt;
                delayed++;
                if (delayed >= 3 && observedAt - evidenceAt >= 1500) {
                    double proposed = uploadMbps * 0.85;
                    if (hostCeilingMbps > 0 && hostCeilingMbps <= proposed) {
                        delayed = 0; evidenceAt = -1;
                        state = "host-managed";
                        reason = "Windows daha düşük bir yükleme tavanını zaten uyguluyor";
                        return snapshot(now);
                    }
                    ceiling = anchor = proposed;
                    episodeAt = adjustedAt = observedAt;
                    leaseUntil = observedAt + LEASE_MS;
                    state = "protecting";
                    reason = "Yükleme altında süren gecikme: büyük TCP yüklemeleri geçici dengeleniyor";
                } else {
                    state = "observing";
                    reason = "Yükleme altındaki gecikmenin sürekliliği doğrulanıyor";
                }
            } else {
                delayed = 0; evidenceAt = -1;
                state = "monitoring";
                reason = "Otomatik izleme açık; ek hız tavanı gerekmiyor";
            }
        } else {
            leaseUntil = observedAt + LEASE_MS;
            // A lower host limit supersedes this optional second control loop.
            if (hostCeilingMbps > 0 && hostCeilingMbps <= ceiling) {
                clearGuard(); state = "host-managed";
                reason = "Yükleme tavanını Windows yönetiyor";
                return snapshot(now);
            }
            // Never repeatedly cut from our own shaped throughput. The initial
            // proven-load ceiling is the floor for the whole bounded episode.
            idle = uploadMbps < Math.min(0.125, ceiling * 0.25) ? idle + 1 : 0;
            healthy = pathDelayMs <= 30 ? healthy + 1 : 0;
            if (idle >= 3) {
                clearGuard(); state = "monitoring";
                reason = "Yükleme boşta; geçici hız tavanı kaldırıldı";
            } else if (healthy >= 3 && observedAt - adjustedAt >= 2000) {
                ceiling = Math.min(anchor / 0.85, ceiling * 1.10);
                adjustedAt = observedAt; healthy = 0;
                if (ceiling >= anchor / 0.85 - 0.000001) {
                    clearGuard(); state = "monitoring";
                    reason = "Gecikme düzeldi; geçici hız tavanı kaldırıldı";
                } else {
                    state = "recovering";
                    reason = "Gecikme düzeldi; yükleme tavanı kademeli gevşetiliyor";
                }
            } else {
                state = "protecting";
                reason = "Büyük TCP yüklemelerinde geçici akıcılık koruması etkin";
            }
        }
        return snapshot(now);
    }

    /** Release the independent phone guard when a bounded host controller owns pacing. */
    public synchronized Decision managedByHost(long now, boolean online, boolean gaming, boolean reduced) {
        clearGuard();
        available = online; automatic = true; optionalReduced = gaming || reduced;
        state = "host-managed";
        reason = "Windows geçici yoğunluk korumasını yönetiyor; telefonda ek hız sınırı yok";
        return snapshot(now);
    }

    /** Maintenance may call this without new telemetry; it never renews evidence. */
    public synchronized Decision snapshot(long now) {
        if (ceiling > 0 && now >= episodeAt && now - episodeAt >= MAX_EPISODE_MS) {
            clearGuard(); state = "monitoring";
            reason = "Geçici koruma sona erdi; bağlantı yeniden izleniyor";
        } else if (ceiling > 0 && (now < acceptedAt || now >= leaseUntil)) {
            clearGuard(); state = "waiting";
            reason = "Koruma ölçümü eskidi; ek hız tavanı kaldırıldı";
        }
        double effectiveCeiling = available && automatic ? ceiling : 0;
        long remaining = effectiveCeiling > 0
                ? Math.max(0, Math.min(leaseUntil, episodeAt + MAX_EPISODE_MS) - now) : 0;
        return new Decision(effectiveCeiling, remaining, optionalReduced, state, reason);
    }

    private void clearIdentity() {
        network = session = null; sequence = -1; acceptedAt = -1;
    }
    private void clearGuard() {
        ceiling = anchor = 0; leaseUntil = 0; episodeAt = adjustedAt = -1;
        delayed = healthy = idle = 0; evidenceAt = -1;
    }
    private static boolean same(String a, String b) { return a == null ? b == null : a.equals(b); }
    /**
     * A burst already buffered by USB can leave Windows idle while a TCP socket
     * remains busy. Substitute measured phone acceptance only with current write
     * pressure and recent real progress; a stalled socket alone is no rate proof.
     */
    public static double measuredUploadMbps(double hostMbps, double socketMbps,
            long recentAcceptedBytes, int activeWrites, double oldestWriteMs) {
        if (finite(hostMbps, 0, 10000) && hostMbps < 0.5
                && finite(socketMbps, 0, 10000) && activeWrites > 0
                && finite(oldestWriteMs, 100, Double.MAX_VALUE) && recentAcceptedBytes >= 65536)
            return Math.max(hostMbps, socketMbps);
        return hostMbps;
    }
    private static boolean finite(double value, double min, double max) {
        return Double.isFinite(value) && value >= min && value <= max;
    }
}
