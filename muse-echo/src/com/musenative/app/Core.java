package com.musenative.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import java.io.File;
import java.time.ZoneId;
import java.util.UUID;

/**
 * Everything there must be only one of: the link to Muse, the microphone, the timers, the board. Android may make
 * the screen again at any time, and even two of them (one as the home screen, one started another way), so none of
 * this can belong to a screen. The latest screen is the one that shows it; an earlier one is closed.
 */
final class Core implements Commands.Device, Refresher.Port, CallEngine.Events {
    static final String TAG = "MuseNative";
    private static Core one;
    static Core get(Context c) {                             // main thread only
        if (one == null) { one = new Core(c.getApplicationContext()); one.begin(); }
        return one;
    }

    private final Context app;
    final Handler ui = new Handler(Looper.getMainLooper());
    final ZoneId zone = ZoneId.systemDefault();
    final AudioManager am;
    final Board board;
    final Timers timers;
    final AudioIo audio = new AudioIo();
    final PairingFlow pairing;
    final MuseEngine engine;
    final Refresher refresher;
    final MetaWake wake;
    private final ChimePlayer chimes = new ChimePlayer();
    private WifiManager.WifiLock wifiLock;
    private MainActivity screen;                             // main thread only

    // main thread only
    Weather.Now weather;
    String pairText = "", problem = "";
    boolean confirmNeeded, wakeReady, micOff, ringing;
    long problemUntil, callAskedAt;
    private long wakeHoldUntil;
    private int quietVolume = -1;                            // while ringing: the volume to go back to
    int phase = DashView.IDLE;

    /** For everything that waits: the wall clock jumps when it is set, an hour back would leave the Echo deaf for that hour. */
    static long up() { return android.os.SystemClock.elapsedRealtime(); }

    private Core(Context c) {
        app = c;
        am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        Board.Clock clock = new Board.Clock() { public long now() { return System.currentTimeMillis(); } };
        board = new Board(new File(c.getFilesDir(), "board.json"), zone, clock);
        timers = new Timers(new File(c.getFilesDir(), "timers.json"), clock);
        try {
            pairing = new PairingFlow(c, new PairingFlow.Ui() {
                public void text(final String main, final String sub) { ui.post(new Runnable() { public void run() { pairText = sub.isEmpty() ? main : main + ". " + sub; } }); }
                public void paired() { ui.post(new Runnable() { public void run() { pairText = ""; confirmNeeded = false; engine.warm(); updateWake(); } }); }
                public void confirmNeeded(final boolean on) { ui.post(new Runnable() { public void run() { confirmNeeded = on; if (on) pairText = "Tap here to confirm pairing"; } }); }
            });
        } catch (java.io.IOException e) { throw new IllegalStateException("the pairing store cannot be opened", e); }
        engine = new MuseEngine(audio, pairing, new Commands(board, timers, this, clock, zone), new Runnable() { public void run() { forget("Removed in the Muse app. Tap the clock to pair again."); } });
        refresher = new Refresher(board, this, clock, zone, new File(c.getFilesDir(), "refresher.json"));
        wake = new MetaWake(new MetaWake.Listener() {
            public boolean onWake() { return Core.this.onWake(); }
            public void onListening(boolean on) { wakeReady = on; }
        });
    }

    private void begin() {
        audio.onBarge = new Runnable() { public void run() {                     // "Hey Muse" during a call, on the microphone's thread
            if (timers.ringing() != null) ui.post(new Runnable() { public void run() { stopRinging(); } });
            else if (audio.speaking()) engine.interrupt();
        } };
        board.listen(new Board.Listener() { public void changed() { ui.post(new Runnable() { public void run() { if (screen != null) screen.showBoard(); } }); } });
        timers.listen(new Timers.Listener() {
            public void changed() { ui.post(new Runnable() { public void run() { syncRinging(); if (screen != null) screen.showTimers(); } }); }
            public void ring(Timers.Timer t) { if (screen != null) screen.stayAwake(60000); }
        });
        if (!pairing.isPaired()) { pairText = "Starting pairing"; pairing.start(false); }
        try {                                                // the Wi-Fi radio's power save adds seconds of delay on this device
            wifiLock = ((WifiManager) app.getSystemService(Context.WIFI_SERVICE)).createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "muse-native");
            wifiLock.setReferenceCounted(false); wifiLock.acquire();
        } catch (RuntimeException e) { Log.w(TAG, "wifi lock: " + e); }
        WifiHeal.start(app, new WifiHeal.Busy() { public boolean busy() { return engine.inCall(); } });
        ui.post(new Runnable() { int n; public void run() {
            timers.tick(); syncRinging();
            if (n++ % 20 == 0) updateWake();                 // also brings the wake word back after a microphone error
            ui.postDelayed(this, 250);
        } });
        worker("dashboard", 5000, new Runnable() { public void run() { refresher.tick(); } });
        worker("weather", 60000, new Runnable() { long nextAt; public void run() {
            if (up() < nextAt) return;
            boolean ok = Weather.refresh(new File(app.getFilesDir(), "place.json"), new Weather.Sink() { public void weather(final Weather.Now w) { ui.post(new Runnable() { public void run() { weather = w; if (screen != null) screen.showWeather(); } }); } });
            nextAt = up() + (ok ? 15 * 60000 : 60000);
        } });
        // Board, commands and requests all count days in the zone the app started in. Android starts the home screen again at once.
        app.registerReceiver(new android.content.BroadcastReceiver() { @Override public void onReceive(Context c, android.content.Intent i) {
            String now = i.getStringExtra("time-zone");
            if (now != null && !now.equals(zone.getId())) { Log.i(TAG, "new time zone: starting again"); android.os.Process.killProcess(android.os.Process.myPid()); }
        } }, new android.content.IntentFilter(android.content.Intent.ACTION_TIMEZONE_CHANGED));
        engine.warm();
    }

    private void worker(String name, final long every, final Runnable job) {
        Thread t = new Thread(new Runnable() { public void run() {
            while (true) {
                try { job.run(); } catch (Throwable e) { Log.w(TAG, Thread.currentThread().getName() + ": " + e.getClass().getSimpleName()); }
                try { Thread.sleep(every); } catch (InterruptedException e) { return; }
            }
        } }, name);
        t.setDaemon(true); t.start();
    }

    // ---- screens ----
    void attach(MainActivity a) {
        MainActivity old = screen;
        screen = a;
        if (old != null && old != a) { Log.i(TAG, "a newer screen took over"); old.finishAndRemoveTask(); }
    }
    void detach(MainActivity a) { if (screen == a) { screen = null; if (engine.inCall()) engine.end(); updateWake(); } }

    // ---- voice ----
    void updateWake() {
        boolean want = screen != null && screen.inFront() && pairing.isPaired() && !engine.inCall() && !micOff && up() >= wakeHoldUntil
            && app.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED;
        try { if (want) wake.start(); else wake.stop(); } catch (RuntimeException e) { Log.w(TAG, "wake", e); }
    }
    /** An answer that has begun may finish; a call that only listens has nothing left to do. */
    void syncMic() { micOff = am.isMicrophoneMute(); if (micOff && engine.inCall() && phase != DashView.THINKING && !audio.speaking()) engine.end(); updateWake(); }

    private boolean onWake() {
        Log.i(TAG, "wake word");
        if (timers.ringing() != null) {
            stopRinging();
            wakeHoldUntil = up() + 500;
            ui.postDelayed(new Runnable() { public void run() { updateWake(); } }, 550);
            return false;
        }
        startCall(true);
        return engine.inCall();
    }
    /** By voice, the chime waits to see whether the question follows at once, or it would sound over its first words. */
    void startCall(boolean byVoice) {
        if (screen == null || !pairing.isPaired() || engine.inCall()) return;
        callAskedAt = up();
        problemUntil = 0;
        screen.stayAwake(20000);
        try { wake.stop(); } catch (RuntimeException ignored) { }
        phase = DashView.LISTENING;                          // the microphone is already kept while the call connects
        engine.start(this);
        if (!byVoice) chimes.play(Chime.wake());
        else ui.postDelayed(new Runnable() { final long asked = callAskedAt; public void run() {
            if (asked == callAskedAt && engine.inCall() && audio.loudAt == 0 && !audio.speaking()) chimes.play(Chime.wake());
        } }, 650);
        screen.showCall();
    }

    private void phase(final int p) { ui.post(new Runnable() { public void run() { if (engine.inCall()) { phase = p; if (screen != null) screen.showCall(); } } }); }
    @Override public void onConnecting() { }
    @Override public void onStatus(String t) { phase(DashView.CONNECTING); }
    @Override public void onLive() { Log.i(TAG, "LIVE after " + (up() - callAskedAt) + " ms"); phase(DashView.LISTENING); }
    @Override public void onWorking(boolean w) { phase(w ? DashView.THINKING : DashView.LISTENING); }
    @Override public void onWords(final String t, final boolean whole) { ui.post(new Runnable() { public void run() { if (engine.inCall() && screen != null) screen.words(t, whole); } }); }
    @Override public void onEnded(final String what) {
        Log.i(TAG, "call ended" + (what == null ? "" : " with a problem"));
        ui.post(new Runnable() { public void run() {
            if (phase != DashView.IDLE) chimes.play(Chime.done());
            phase = DashView.IDLE;
            wakeHoldUntil = up() + 700;
            if (what != null) { problem = what; problemUntil = up() + 8000; }
            if (screen != null) screen.callOver();
            ui.postDelayed(new Runnable() { public void run() { updateWake(); } }, 750);
        } });
        refresher.afterCall();
    }

    // ---- timers ----
    void stopRinging() { timers.stopRinging(); syncRinging(); }
    private void syncRinging() {
        boolean now = timers.ringing() != null;
        if (now == ringing) return;
        ringing = now;
        // an alarm is heard also when Muse was turned down; the volume goes back afterwards unless it was changed meanwhile
        int least = (int) Math.ceil(am.getStreamMaxVolume(AudioManager.STREAM_MUSIC) * 0.4), volume = am.getStreamVolume(AudioManager.STREAM_MUSIC);
        if (now) { quietVolume = volume < least ? volume : -1; if (quietVolume >= 0) am.setStreamVolume(AudioManager.STREAM_MUSIC, least, 0); chimes.loop(Chime.ring()); }
        else { chimes.stop(); if (quietVolume >= 0 && volume == least) am.setStreamVolume(AudioManager.STREAM_MUSIC, quietVolume, 0); quietVolume = -1; }
        if (screen != null) screen.showTimers();
    }

    // ---- what Muse asks the device to do (on the link's thread) ----
    @Override public void show(final Commands.Panel p) { ui.post(new Runnable() { public void run() { if (screen != null) screen.showPanel(p); } }); }
    @Override public void volume(final int percent) { ui.post(new Runnable() { public void run() { AudioIo.setVolumePercent(am, percent); if (screen != null) screen.showVolume(); } }); }

    // ---- what the dashboard asks Muse ----
    /** Not while the clock is unset after a power cut: Muse would be asked about the wrong day. */
    @Override public boolean ready() { return pairing.isPaired() && engine.registered() && !engine.inCall() && !WifiHeal.clockBehind(app); }
    @Override public int say(String text) { return engine.say(text, chat()); }

    /** Dashboard requests go to a side chat of their own, so they do not fill the owner's main chat. Muse wants a UUID; a new one starts the chat. */
    private synchronized String chat() {
        SharedPreferences p = app.getSharedPreferences("dashboard", Context.MODE_PRIVATE);
        String id = p.getString("chat", null);
        if (id == null) { id = UUID.randomUUID().toString(); p.edit().putString("chat", id).commit(); }
        return id;
    }
    /** The owner's own touch, after the screen said that the saved pairing is refused. */
    void pairAgain() { forget(null); }
    /** This Echo is no longer paired: nothing of its owner stays behind, and it can be paired again. Text: for the screen, unless pairing starts at once. */
    private synchronized void forget(final String text) {
        try { pairing.store.clear(); } catch (java.io.IOException e) { Log.w(TAG, "the pairing could not be removed: " + e.getClass().getSimpleName()); }
        engine.pairingGone(); board.clear();
        app.getSharedPreferences("dashboard", Context.MODE_PRIVATE).edit().clear().commit();
        ui.post(new Runnable() { public void run() { timers.cancel(null); if (text != null && !pairing.open()) pairText = text; updateWake(); if (screen != null) screen.showBoard(); } });
    }
}
