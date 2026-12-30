package com.musenative.app;   // From muse-for-echoshow (Apache License 2.0), changed for muse-echo. See NOTICE.

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import com.musenative.wake.HeyMuse;

/** Always-listening "Hey Muse", using Meta's own wake-word model from the Muse Gadget SDK. */
final class MetaWake {
    static final String TAG = "MuseWake";
    static final int RATE = 16000, CHUNK = 480;          // 30 ms, the model's step
    static final float THRESHOLD = 0.15f;                // the port's own tuning
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile int generation;
    private volatile boolean running;
    private long retryAfter;
    private static volatile Tail tail;    // what is being said right after "Hey Muse", for the call that is starting

    MetaWake(Listener l) { listener = l; }

    interface Listener { /** True when a call is starting. */ boolean onWake(); void onListening(boolean on); }

    /**
     * "Hey Muse, what's next" is said in one breath, and opening the call's microphone takes a quarter of a second.
     * So the wake microphone listens on until the call hears for itself, and the call sends these words first.
     */
    static final class Tail {
        private static final int MAX = RATE * 3;
        private final short[] kept = new short[MAX];
        private final long since = System.currentTimeMillis();
        private int n;
        private volatile boolean closed;
        synchronized void add(short[] b, int count) { int k = Math.min(count, MAX - n); System.arraycopy(b, 0, kept, n, k); n += k; if (n == MAX) closed = true; }
        synchronized short[] close() { closed = true; short[] o = java.util.Arrays.copyOf(kept, n); n = 0; return o; }
    }
    /** The words since the wake word, 16 kHz; empty when the call was started by touch, or by a wake word whose call failed. Closes the wake microphone. */
    static short[] takeTail() { Tail t = tail; tail = null; return t == null || System.currentTimeMillis() - t.since > 5000 ? new short[0] : t.close(); }

    void start() {
        if (running || System.currentTimeMillis() < retryAfter) return;
        running = true;
        final int gen = ++generation;
        new Thread(new Runnable() { public void run() { loop(gen); } }, "hey-muse").start();
    }
    void stop() { if (!running) return; running = false; generation++; post(false); }

    private void post(final boolean on) { ui.post(new Runnable() { public void run() { listener.onListening(on); } }); }

    private void loop(int gen) {
        long h = 0; AudioRecord rec = null;
        try {
            h = HeyMuse.create(HeyMuse.SENS_HIGH);
            if (h == 0) throw new IllegalStateException("wake engine did not start");
            HeyMuse.setThreshold(h, THRESHOLD);
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            rec = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, Math.max(min, CHUNK * 2 * 8));
            rec.startRecording();
            post(true);
            Log.i(TAG, "hey-muse listening (Meta model, threshold " + THRESHOLD + ")");
            short[] buf = new short[CHUNK];
            long lastLog = System.currentTimeMillis(); float peak = 0;
            while (gen == generation) {
                int n = 0;
                while (n < CHUNK) { int k = rec.read(buf, n, CHUNK - n); if (k <= 0) throw new IllegalStateException("microphone read " + k); n += k; }
                if (gen != generation) break;
                int hit = HeyMuse.feed(h, buf, CHUNK);
                float sc = HeyMuse.lastScore(h); if (sc > peak) peak = sc;
                if (hit == 1) {
                    Log.i(TAG, "heard HEY_MUSE score " + sc);
                    final Tail t = new Tail(); tail = t;
                    ui.post(new Runnable() { public void run() { if (!listener.onWake()) t.close(); } });
                    while (!t.closed) { int k = rec.read(buf, 0, CHUNK); if (k <= 0) break; t.add(buf, k); }
                    break;
                }
                long now = System.currentTimeMillis();
                if (now - lastLog > 30000) { Log.i(TAG, "listening: peak score " + peak + " in the last 30 s"); lastLog = now; peak = 0; }
            }
        } catch (Throwable t) {
            Log.w(TAG, "wake word stopped: " + t);
            retryAfter = System.currentTimeMillis() + 15000;
        } finally {
            try { if (rec != null) { rec.stop(); rec.release(); } } catch (Throwable ignored) {}
            if (h != 0) { try { HeyMuse.destroy(h); } catch (Throwable ignored) {} }
            if (gen == generation) { running = false; post(false); }     // an older loop must not speak for the one that replaced it
        }
    }
}
