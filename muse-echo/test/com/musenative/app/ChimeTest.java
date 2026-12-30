package com.musenative.app;

/** Run with java -ea. */
public final class ChimeTest {
    public static void main(String[] args) {
        short[] wake = Chime.wake(), done = Chime.done(), ring = Chime.ring();
        same(Chime.RATE, 48000, "rate");
        same(wake.length, 8640, "wake() is 180 ms");
        same(done.length, 7680, "done() is 160 ms");
        same(ring.length, 96000, "ring() is 2.0 s");

        peak("wake()", wake, 0.30); peak("done()", done, 0.20); peak("ring()", ring, 0.85);
        edges("wake()", wake); edges("done()", done); edges("ring()", ring);

        double w1 = loudestFrequency(wake, 0, 3400), w2 = loudestFrequency(wake, 4600, 4000);
        check(w1 > 500 && w1 < 700 && w2 > 800 && w2 < 1000, "wake() rises (" + (int) w1 + " to " + (int) w2 + " Hz)");
        double d1 = loudestFrequency(done, 0, 3000), d2 = loudestFrequency(done, 4600, 3000);
        check(d1 > 800 && d1 < 1000 && d2 > 500 && d2 < 700, "done() falls (" + (int) d1 + " to " + (int) d2 + " Hz)");
        check(rms(done, 0, done.length) < 0.8 * rms(wake, 0, wake.length), "done() is quieter than wake()");
        double soft = share(wake, 0, 2500);
        check(soft > 0.99, "wake() is soft: " + pct(soft) + " of its energy is below 2500 Hz");

        double f = loudestFrequency(ring, 0, ring.length), band = share(ring, 800, 3000);
        check(f >= 800 && f <= 3000, "the strongest tone of ring() is in 800-3000 Hz (" + (int) f + " Hz)");
        check(band > 0.95, "ring() has " + pct(band) + " of its energy in 800-3000 Hz");
        check(share(ring, 0, 300) < 0.001 && share(ring, 9000, 24000) < 0.002, "no thumps and no clicks in ring()");
        double loud = rms(ring, 0, ring.length);
        check(loud > 0.12, "ring() is loud: " + pct(loud) + " of full scale on average");
        // struck, not buzzing: a stroke starts much louder than it ends
        check(rms(ring, 0, 4800) > 0 && rms(ring, 58560 + 480, 4800) > 4 * rms(ring, 86400, 4800), "the last stroke dies away before the cycle ends");
        double mean = 0;
        for (short s : ring) mean += s;
        check(Math.abs(mean / ring.length) < 5, "ring() has no constant offset");

        // the loop seam: two cycles after each other
        int around = 480, biggest = 0, seam = 0;
        for (int i = 1; i < ring.length; i++) biggest = Math.max(biggest, Math.abs(ring[i] - ring[i - 1]));
        for (int i = -around; i < around; i++) {
            int a = ring[(ring.length + i) % ring.length], b = ring[(ring.length + i + 1) % ring.length];
            if (i < 0) seam = Math.max(seam, Math.abs(b - a));
        }
        check(seam < 40, "loop seam: the last 10 ms run into the start with steps of at most " + seam + " (elsewhere up to " + biggest + ")");
        check(Math.abs(ring[0] - ring[ring.length - 1]) == 0, "loop seam: no step from the last to the first sample");
        check(Chime.ring() == ring && Chime.wake() == wake && Chime.done() == done, "the sounds are made only once");
        System.out.println("ChimeTest: all passed");
    }

    private static void peak(String name, short[] pcm, double want) {
        int max = 0;
        for (short s : pcm) max = Math.max(max, Math.abs(s));
        check(Math.abs(max / 32767.0 - want) < 0.005, name + " peaks at " + pct(max / 32767.0));
    }

    private static void edges(String name, short[] pcm) {
        int n = pcm.length, first = 0, end = 0;
        for (int i = 0; i < 24; i++) { first = Math.max(first, Math.abs(pcm[i])); end = Math.max(end, Math.abs(pcm[n - 1 - i])); }
        check(pcm[0] == 0 && pcm[n - 1] == 0, name + " starts and ends at zero");
        check(first < 1500 && end < 100, name + " swells in and fades out (first and last half millisecond: " + first + ", " + end + ")");
        int step = 0;
        for (int i = 1; i < n; i++) step = Math.max(step, Math.abs(pcm[i] - pcm[i - 1]));
        int max = 0;
        for (short s : pcm) max = Math.max(max, Math.abs(s));
        check(step < max * 0.45, name + " has no jumps (largest step " + pct(step / (double) max) + " of the peak)");
    }

    private static double rms(short[] pcm, int from, int count) {
        double e = 0;
        for (int i = from; i < from + count; i++) e += pcm[i] / 32767.0 * pcm[i] / 32767.0;
        return Math.sqrt(e / count);
    }

    private static final int FFT = 1 << 17;

    private static double[] power(short[] pcm, int from, int count) {
        double[] re = new double[FFT], im = new double[FFT];
        for (int i = 0; i < count; i++) re[i] = pcm[from + i];
        for (int i = 1, j = 0; i < FFT; i++) {
            int bit = FFT >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) { double t = re[i]; re[i] = re[j]; re[j] = t; }
        }
        for (int len = 2; len <= FFT; len <<= 1) {
            for (int k = 0; k < len / 2; k++) {
                double c = Math.cos(-2 * Math.PI * k / len), s = Math.sin(-2 * Math.PI * k / len);
                for (int i = k; i < FFT; i += len) {
                    int j = i + len / 2;
                    double x = re[j] * c - im[j] * s, y = re[j] * s + im[j] * c;
                    re[j] = re[i] - x; im[j] = im[i] - y; re[i] += x; im[i] += y;
                }
            }
        }
        double[] p = new double[FFT / 2];
        for (int i = 0; i < p.length; i++) p[i] = re[i] * re[i] + im[i] * im[i];
        return p;
    }

    private static double loudestFrequency(short[] pcm, int from, int count) {
        double[] p = power(pcm, from, count);
        int best = 0;
        for (int i = 0; i < p.length; i++) if (p[i] > p[best]) best = i;
        return best * (double) Chime.RATE / FFT;
    }

    /** Part of the energy between two frequencies. */
    private static double share(short[] pcm, double low, double high) {
        double[] p = power(pcm, 0, pcm.length);
        double in = 0, all = 0;
        for (int i = 0; i < p.length; i++) {
            double f = i * (double) Chime.RATE / FFT;
            all += p[i];
            if (f >= low && f <= high) in += p[i];
        }
        return in / all;
    }

    private static String pct(double v) { return Math.round(v * 1000) / 10.0 + " %"; }

    private static void same(int got, int want, String what) { check(got == want, what + " (" + got + ")"); }

    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("FAILED: " + what);
        System.out.println("ok  " + what);
    }
}
