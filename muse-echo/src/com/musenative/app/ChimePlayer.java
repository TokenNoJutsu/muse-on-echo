package com.musenative.app;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * Plays the sounds from Chime, one at a time: a new one replaces the one that is playing. Only a looping one, the
 * timer, is not cut off by a short one, or a call that ends would silence it for good.
 * Opening a track can take tens of milliseconds, so all of it happens in order on one thread of its own.
 */
final class ChimePlayer {
    private final ScheduledExecutorService worker = new ScheduledThreadPoolExecutor(1, new ThreadFactory() {
        public Thread newThread(Runnable r) {
            Thread t = new Thread(r, "muse-chime");
            t.setDaemon(true);
            return t;
        }
    });
    private AudioTrack current;                       // worker thread only
    private boolean looping;                          // worker thread only: current is a loop

    void play(short[] pcm) { start(pcm, false); }
    void loop(short[] pcm) { start(pcm, true); }

    void stop() {
        worker.execute(new Runnable() { public void run() { silence(); } });
    }

    private void start(final short[] pcm, final boolean loop) {
        if (pcm == null || pcm.length == 0) return;
        worker.execute(new Runnable() { public void run() { if (looping && !loop) return; silence(); open(pcm, loop); } });
    }

    private void open(short[] pcm, boolean loop) {
        AudioTrack t = null;
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO);
            t = new AudioTrack.Builder()
                    .setAudioAttributes(new AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(Chime.RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                    .setBufferSizeInBytes(pcm.length * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC).build();
            if (t.write(pcm, 0, pcm.length) != pcm.length) throw new IllegalStateException("short write");
            if (loop) t.setLoopPoints(0, pcm.length, -1);
            t.play();
            current = t; looping = loop;
            if (!loop) releaseIn(t, pcm.length * 1000L / Chime.RATE + 500);      // the speaker runs a little behind
        } catch (Throwable e) {
            android.util.Log.w("MuseNative", "sound could not be played: " + e);
            release(t);
        }
    }

    /** Cutting a note off clicks, so it is turned down first (Android ramps the volume) and released just after. */
    private void silence() {
        AudioTrack t = current;
        if (t == null) return;
        current = null; looping = false;
        try { t.setVolume(0f); } catch (Throwable ignored) {}
        releaseIn(t, 80);
    }

    private void releaseIn(final AudioTrack t, long ms) {
        worker.schedule(new Runnable() { public void run() { release(t); } }, ms, TimeUnit.MILLISECONDS);
    }

    private void release(AudioTrack t) {
        if (t == null) return;
        if (t == current) current = null;
        try { t.release(); } catch (Throwable ignored) {}                       // harmless when it is already released
    }
}
