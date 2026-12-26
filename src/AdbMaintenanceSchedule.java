package com.e02.rootconsole;

/** Limits checks using elapsed time, which includes sleep and is independent of wall-clock changes. */
final class AdbMaintenanceSchedule {
    private static final long INTERVAL_MILLIS = 10_000L;
    private long last = -1L;

    /** Caller serializes access. Disabled work must not consume the next check. */
    boolean acquire(boolean enabled, long elapsedMillis) {
        if (!enabled) return false;
        if (last >= 0 && elapsedMillis >= last && elapsedMillis - last < INTERVAL_MILLIS)
            return false;
        last = elapsedMillis;
        return true;
    }
}
