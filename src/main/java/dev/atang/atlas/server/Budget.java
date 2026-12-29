package dev.atang.atlas.server;

/** Monotonic wall-clock bucket. A stalled server cannot accumulate a long burst. */
public final class Budget {
    private final long perSecond;
    private final double burst;
    private long last;
    private double credit;

    public Budget(int kib, long now) {
        perSecond = kib * 1024L;
        burst = Math.max(1024, perSecond * 0.125);
        last = now;
        credit = 0;
    }
    public int available(long now) {
        long elapsed = now - last;
        if (elapsed > 0) {
            last = now;
            credit = Math.min(burst, credit + elapsed * 1.0e-9 * perSecond);
        }
        return (int)credit;
    }
    public void consume(int bytes) {
        if (bytes < 0 || bytes > credit) throw new IllegalArgumentException("Over budget");
        credit -= bytes;
    }
}
