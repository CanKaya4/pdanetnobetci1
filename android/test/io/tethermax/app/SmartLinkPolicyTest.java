package io.tethermax.app;

public final class SmartLinkPolicyTest {
    private static void check(boolean pass, String message) {
        if (!pass) throw new AssertionError(message);
    }
    private static void near(double actual, double expected) {
        check(Math.abs(actual - expected) < 0.00001, actual + " != " + expected);
    }
    private static SmartLinkPolicy.Decision sample(SmartLinkPolicy p, long at, long sequence,
            double delay, double upload) {
        return p.update(at, "cellular-1", "host-1", sequence, 0,
                true, true, true, delay, upload, 0, false, false);
    }
    private static SmartLinkPolicy armed() {
        SmartLinkPolicy p = new SmartLinkPolicy();
        near(sample(p, 1000, 1, 90, 4).bulkUploadMbps, 0);
        near(sample(p, 2000, 2, 95, 4).bulkUploadMbps, 0);
        near(sample(p, 3000, 3, 100, 4).bulkUploadMbps, 3.4);
        return p;
    }
    public static void main(String[] args) {
        SmartLinkPolicy hostManaged = armed();
        SmartLinkPolicy.Decision hostDecision = hostManaged.managedByHost(4000, true, true, false);
        near(hostDecision.bulkUploadMbps, 0);
        check(hostDecision.leaseRemainingMs == 0 && hostDecision.reduceOptionalWork
                && "host-managed".equals(hostDecision.state), "host authority must release an existing phone limiter");
        near(hostManaged.snapshot(5000).bulkUploadMbps, 0);
        near(SmartLinkPolicy.measuredUploadMbps(0, 2, 1000000, 1, 200), 2);
        near(SmartLinkPolicy.measuredUploadMbps(0, 2, 1000000, 0, 200), 0);
        near(SmartLinkPolicy.measuredUploadMbps(0, 2, 1000000, 1, 99), 0);
        near(SmartLinkPolicy.measuredUploadMbps(0, 2, 65535, 1, 200), 0);
        near(SmartLinkPolicy.measuredUploadMbps(0, Double.NaN, 1000000, 1, 200), 0);
        near(SmartLinkPolicy.measuredUploadMbps(-1, 2, 1000000, 1, 200), -1);
        check(Double.isNaN(SmartLinkPolicy.measuredUploadMbps(Double.NaN, 2, 1000000, 1, 200)), "invalid host metrics stay invalid");
        near(SmartLinkPolicy.measuredUploadMbps(3, 8, 1000000, 1, 200), 3);
        SmartLinkPolicy p = armed();
        check(p.snapshot(3000).leaseRemainingMs == 8000, "new guard has eight second lease");
        check(p.snapshot(7000).leaseRemainingMs == 4000, "snapshot does not extend lease");
        // Repeated congestion under the new ceiling cannot self-throttle to zero.
        for (int n = 4; n < 20; n++)
            near(sample(p, n * 1000L, n, 100, 3.4).bulkUploadMbps, 3.4);
        near(p.snapshot(26999).bulkUploadMbps, 3.4);
        near(p.snapshot(27000).bulkUploadMbps, 0);

        p = armed();
        // Duplicate/out-of-order snapshots do not count or extend the lease.
        near(sample(p, 7000, 3, 100, 4).bulkUploadMbps, 3.4);
        check(p.snapshot(7000).leaseRemainingMs == 4000, "duplicate does not extend lease");
        near(sample(p, 8000, 2, 100, 4).bulkUploadMbps, 3.4);
        check(p.snapshot(10999).leaseRemainingMs == 1, "remaining lease is exact");
        near(p.snapshot(11000).bulkUploadMbps, 0);
        check(p.snapshot(11000).leaseRemainingMs == 0, "expired guard carries no authority");

        p = new SmartLinkPolicy();
        for (int n = 1; n < 8; n++) near(sample(p, n * 1000L, n, 120, 0.4).bulkUploadMbps, 0);
        for (int n = 8; n < 12; n++) near(sample(p, n * 1000L, n, 0, 10).bulkUploadMbps, 0);
        // One high-delay sample or rapid telemetry bursts are insufficient.
        near(sample(p, 12000, 12, 100, 5).bulkUploadMbps, 0);
        near(sample(p, 12001, 13, 100, 5).bulkUploadMbps, 0);
        near(sample(p, 12002, 14, 100, 5).bulkUploadMbps, 0);

        p = armed();
        near(p.update(4000, "cellular-2", "host-1", 4, 0, true, true, true,
                100, 4, 0, false, false).bulkUploadMbps, 0);
        near(p.update(5000, "cellular-2", "host-2", 1, 0, true, true, true,
                100, 4, 0, false, false).bulkUploadMbps, 0);

        p = armed();
        near(p.update(4000, "cellular-1", "host-1", 4, 6000, true, true, true,
                100, 4, 0, false, false).bulkUploadMbps, 0);
        p = armed();
        SmartLinkPolicy.Decision d = p.update(4000, "cellular-1", "host-1", 4, 0,
                true, false, true, 100, 4, 0, true, false);
        near(d.bulkUploadMbps, 0); check(d.reduceOptionalWork, "gaming suppresses optional work");
        p = armed();
        d = p.update(4000, "cellular-1", "host-1", 4, 0,
                false, true, true, 100, 4, 0, false, true);
        near(d.bulkUploadMbps, 0); check(d.reduceOptionalWork, "thermal suppresses optional work");

        for (double invalid : new double[]{Double.NaN, Double.POSITIVE_INFINITY, -1, 10001}) {
            p = armed();
            near(p.update(4000, "cellular-1", "host-1", 4, 0, true, true, true,
                    100, invalid, 0, false, false).bulkUploadMbps, 0);
        }
        p = armed();
        near(p.update(4000, "cellular-1", "host-1", 4, 0, true, true, false,
                100, 4, 0, false, false).bulkUploadMbps, 0);
        p = armed();
        near(p.update(4000, "cellular-1", "host-1", 3, 0, true, true, false,
                100, 4, 0, false, false).bulkUploadMbps, 0);
        check(p.snapshot(4000).leaseRemainingMs == 0, "duplicate trust downgrade clears immediately");
        p = armed();
        near(p.update(4000, "cellular-1", "host-1", 4, 0, true, true, true,
                Double.NaN, 4, 0, false, false).bulkUploadMbps, 0);
        p = armed();
        near(p.update(4000, "cellular-1", "host-1", 4, 0, true, true, true,
                100, 4, Double.NaN, false, false).bulkUploadMbps, 0);
        p = armed();
        near(p.update(4000, "cellular-1", "host-1", 4, -1, true, true, true,
                100, 4, 0, false, false).bulkUploadMbps, 0);
        p = armed();
        near(p.update(4000, "cellular-1", "", 4, 0, true, true, true,
                100, 4, 0, false, false).bulkUploadMbps, 0);

        p = new SmartLinkPolicy();
        for (int n = 1; n <= 3; n++) d = p.update(n * 1000L, "cellular-1", "host-1", n, 0,
                true, true, true, 100, 4, 2, false, false);
        near(p.snapshot(3000).bulkUploadMbps, 0);
        check("host-managed".equals(p.snapshot(3000).state), "host's lower ceiling wins");
        p = armed();
        near(p.update(4000, "cellular-1", "host-1", 4, 0, true, true, true,
                100, 4, 2, false, false).bulkUploadMbps, 0);

        p = armed();
        double previous = 3.4;
        for (int n = 4; n <= 9; n++) {
            double value = sample(p, n * 1000L, n, 15, 3).bulkUploadMbps;
            if (value > 0) check(value >= previous, "recovery never cuts");
            previous = value;
        }
        near(p.snapshot(9000).bulkUploadMbps, 0);
        p = armed();
        for (int n = 4; n <= 6; n++) sample(p, n * 1000L, n, 100, 0.01);
        near(p.snapshot(6000).bulkUploadMbps, 0);
        p = armed();
        for (int n = 4; n <= 33; n++) sample(p, n * 1000L, n, 100, 3.4);
        near(p.snapshot(33000).bulkUploadMbps, 0);
        p = armed();
        for (int n = 4; n <= 32; n++) sample(p, n * 1000L, n, 100, 3.4);
        check(p.snapshot(32000).leaseRemainingMs == 1000, "lease never extends episode maximum");
        near(p.snapshot(33000).bulkUploadMbps, 0);

        p = new SmartLinkPolicy();
        sample(p, 1000, 1, 100, 4); sample(p, 2000, 2, 100, 4);
        near(sample(p, 7000, 3, 100, 4).bulkUploadMbps, 0);
        p = armed(); p.reset(); near(p.snapshot(4000).bulkUploadMbps, 0);
        p = armed();
        check(p.snapshot(2999).leaseRemainingMs == 0, "backward time cannot manufacture a longer lease");
        System.out.println("PASS SmartLink: sustained load, distinct evidence, freshness, network reset, host priority, bounded pacing and recovery");
    }
}
