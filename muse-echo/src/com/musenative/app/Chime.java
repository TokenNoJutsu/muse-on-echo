package com.musenative.app;

/**
 * The sounds of the device, made in code: mono PCM16 at 48 kHz. Each is made once and then shared, so do not write
 * into the arrays. The first ring() costs some milliseconds: ask for it once off the main thread.
 */
final class Chime {
    static final int RATE = 48000;

    private static short[] wake, done, ring;

    private Chime() {}

    /** "I'm listening": a soft rise, D5 to A5, 180 ms. */
    static synchronized short[] wake() {
        if (wake == null) wake = pair(0.180, 587.33, 880.00, 0.30);
        return wake;
    }

    /** The conversation is over: the same two notes falling, quieter, 160 ms. */
    static synchronized short[] done() {
        if (done == null) done = pair(0.160, 880.00, 587.33, 0.20);
        return done;
    }

    /** One 2 s cycle of the timer sound, to be looped: a struck metal bar playing C E G, then E G C. */
    static synchronized short[] ring() {
        if (ring == null) {
            double[] mix = new double[2 * RATE];
            double c = 1046.50, e = 1318.51, g = 1567.98;
            strike(mix, 0.00, c); strike(mix, 0.16, e); strike(mix, 0.32, g);
            strike(mix, 0.90, e); strike(mix, 1.06, g); strike(mix, 1.22, 2 * c);
            ring = finish(mix, 0.85, 0.150);
        }
        return ring;
    }

    private static short[] pair(double seconds, double first, double second, double peak) {
        double[] mix = new double[(int) Math.round(seconds * RATE)];
        double at = seconds * 0.42;
        note(mix, 0, first, 0.8);
        note(mix, at, second, 1.0);
        return finish(mix, peak, 0.050);
    }

    private static void note(double[] mix, double at, double freq, double amp) {
        tone(mix, at, freq, amp, 0.070, 0.012);
        tone(mix, at, 2 * freq, amp * 0.12, 0.040, 0.012);    // a little body on a small speaker
    }

    /** A free metal bar: its overtones lie at 2.756 and 5.404 times the note and die away faster. */
    private static void strike(double[] mix, double at, double freq) {
        tone(mix, at, freq, 1.0, 0.260, 0.003);
        tone(mix, at, 2.756 * freq, 0.30, 0.080, 0.002);
        tone(mix, at, 5.404 * freq, 0.08, 0.025, 0.002);
    }

    /** Adds a decaying sine that starts at zero and swells in within the attack time. */
    private static void tone(double[] mix, double at, double freq, double amp, double decay, double attack) {
        int from = (int) Math.round(at * RATE), rise = (int) (attack * RATE);
        double r = Math.exp(-1 / (decay * RATE)), w = 2 * Math.PI * freq / RATE;
        double k = 2 * r * Math.cos(w), r2 = r * r;           // y[n] = k y[n-1] - r2 y[n-2]: no sin() per sample
        double y = 0, before = -amp * Math.sin(w) / r;
        for (int i = from, n = 0; i < mix.length; i++, n++) {
            mix[i] += n < rise ? y * (0.5 - 0.5 * Math.cos(Math.PI * n / rise)) : y;
            double next = k * y - r2 * before;
            before = y;
            y = next;
        }
    }

    /** Fades the end to exactly zero and scales the loudest sample to the peak. */
    private static short[] finish(double[] mix, double peak, double fade) {
        int n = mix.length, f = (int) (fade * RATE);
        for (int i = 0; i < f; i++) mix[n - 1 - i] *= 0.5 - 0.5 * Math.cos(Math.PI * i / f);
        double max = 0;
        for (double v : mix) max = Math.max(max, Math.abs(v));
        short[] pcm = new short[n];
        for (int i = 0; i < n; i++) pcm[i] = (short) Math.round(mix[i] / max * peak * 32767);
        return pcm;
    }
}
