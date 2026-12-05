package io.tethermax.app;

import android.os.SystemClock;
import io.tethermax.engine.PathHealth;
import io.tethermax.engine.Relay;
import io.tethermax.engine.UploadHealth;
import org.json.JSONObject;

/** Combines authenticated traffic load with fresh phone-measured path evidence. */
final class SmartLinkController {
    private final SmartLinkPolicy policy = new SmartLinkPolicy();
    private String hostSession;
    private long hostSequence = -1;

    synchronized void reset(Relay relay) {
        hostSession = null; hostSequence = -1; policy.reset();
        if (relay != null) relay.updateAdaptiveUpload(0);
    }

    synchronized void accept(Relay relay, JSONObject telemetry, boolean online,
            String network, boolean reduced) {
        long now = SystemClock.elapsedRealtime();
        String session = telemetry.optString("sessionId", "");
        long sequence = telemetry.optLong("sequence", -1);
        PathHealth.Snapshot path = relay.pathHealth();
        JSONObject settings = telemetry.optJSONObject("settings");
        boolean automatic = "auto".equals(relay.requestedMode())
                && settings != null && settings.optBoolean("adaptive", false);
        boolean gaming = telemetry.optBoolean("gameFocusActive", false)
                || "gaming".equals(telemetry.optString("active"));
        // A downgrade releases protection even if its host record is repeated.
        // A new probe alone cannot make old host byte counters current.
        if (session.equals(hostSession) && sequence <= hostSequence) {
            if (!online || !automatic || !path.valid) {
                policy.reset(); relay.updateAdaptiveUpload(0);
            }
            return;
        }
        hostSession = session; hostSequence = sequence;
        // One adaptive controller owns this link. A newer Windows controller
        // explicitly advertises bounded leases; never learn a second ceiling
        // from throughput that the host has already shaped.
        if (automatic && "host-bounded-v1".equals(telemetry.optString("adaptiveController"))) {
            SmartLinkPolicy.Decision decision = policy.managedByHost(now, online, gaming, reduced);
            relay.updateAdaptiveUpload(decision.bulkUploadMbps, decision.leaseRemainingMs);
            return;
        }
        UploadHealth.Snapshot upload = relay.uploadHealth();
        double uploadMbps = telemetry.optDouble("UploadMbps", Double.NaN);
        // Windows can finish a burst into USB buffers before the cellular socket
        // drains it. Only a currently blocked write plus recently accepted bytes
        // permits using the phone's measured socket rate as evidence of load.
        // This is kernel acceptance, not an estimate of radio/server capacity.
        uploadMbps = SmartLinkPolicy.measuredUploadMbps(uploadMbps, upload.socketMbps,
                upload.recentAcceptedBytes, upload.activeWrites, upload.oldestWriteMs);
        SmartLinkPolicy.Decision decision = policy.update(now, network, session,
                path.sequence, 0, online, automatic, path.valid,
                path.delayMs, uploadMbps,
                telemetry.optDouble("UploadCeilingMbps", Double.NaN), gaming, reduced);
        relay.updateAdaptiveUpload(decision.bulkUploadMbps, decision.leaseRemainingMs);
    }

    synchronized String status(Relay relay, boolean online) {
        if (!online) return "SmartLink · Hücresel bağlantı bekleniyor";
        if (relay == null || relay.hostTelemetryNanos == 0
                || System.nanoTime() - relay.hostTelemetryNanos >= 5000000000L)
            return "SmartLink · Güncel Windows bağlantısı bekleniyor";
        if (!"auto".equals(relay.requestedMode())) return "SmartLink · Seçtiğiniz profil uygulanıyor";
        SmartLinkPolicy.Decision decision = policy.snapshot(SystemClock.elapsedRealtime());
        return "SmartLink · " + decision.reason;
    }
}
