package com.musenative.app;   // From muse-for-echoshow (Apache License 2.0), changed for muse-echo. See NOTICE.

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.hardware.Sensor;
import android.hardware.SensorEvent;
import android.hardware.SensorEventListener;
import android.hardware.SensorManager;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import java.util.Calendar;

/** The Echo's home screen: the dashboard, its light, touch and buttons. What it shows lives in Core. */
public class MainActivity extends Activity implements DashView.Listener, SensorEventListener {
    private static final float DARK_LUX = 1.5f, BRIGHT_LUX = 2.5f;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Core core;
    private DashView view;
    private boolean resumed, dark;
    private long awakeUntil, darkSince, panelUntil, touchedAt, linkSince, deafSince;
    private float lux = -1, brightness = -2;

    private final BroadcastReceiver micSwitch = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) { core.syncMic(); showStatus(); }
    };
    private final Runnable hideBars = new Runnable() { public void run() { hideBars(); } };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        core = Core.get(this);
        view = new DashView(this, this, core.zone);
        view.audio(core.audio);
        setContentView(view);
        // Android can leave the navigation bar up when the Home button brings this screen back.
        getWindow().getDecorView().setOnSystemUiVisibilityChangeListener(new View.OnSystemUiVisibilityChangeListener() { public void onSystemUiVisibilityChange(int shown) {
            ui.removeCallbacks(hideBars);
            if ((shown & View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) == 0) ui.postDelayed(hideBars, 1500);
        } });
        core.attach(this);
        showBoard(); showTimers(); showWeather(); showCall(); showStatus();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[] { Manifest.permission.RECORD_AUDIO, Manifest.permission.ACCESS_FINE_LOCATION }, 1);   // location: Bluetooth pairing and the network's name
        registerReceiver(micSwitch, new IntentFilter(AudioManager.ACTION_MICROPHONE_MUTE_CHANGED));
        SensorManager sm = (SensorManager) getSystemService(SENSOR_SERVICE);
        Sensor light = sm.getDefaultSensor(Sensor.TYPE_LIGHT);
        lux = getSharedPreferences("light", MODE_PRIVATE).getFloat("lux", -1);
        if (light != null) sm.registerListener(this, light, SensorManager.SENSOR_DELAY_NORMAL);
        ui.post(new Runnable() { int n; public void run() { beat(n++); ui.postDelayed(this, 250); } });
    }

    // ---- what Core shows here (main thread) ----
    boolean inFront() { return resumed; }
    void stayAwake(long ms) { awakeUntil = Math.max(awakeUntil, Core.up() + ms); }
    void showBoard() { view.board(core.board.snapshot()); }
    void showTimers() { view.timers(core.timers.list()); }
    void showWeather() { if (core.weather != null) view.weather(core.weather); }
    void showVolume() { stayAwake(5000); view.volume(AudioIo.volumePercent(core.am)); }
    void showCall() { view.call(core.phase != DashView.IDLE && core.engine.inCall() && core.audio.speaking() ? DashView.SPEAKING : core.phase); }
    void words(String t, boolean whole) { view.words(t, whole); }
    void showPanel(Commands.Panel p) { panelUntil = Core.up() + p.seconds * 1000L; view.panel(p); }
    void callOver() { showCall(); if (Core.up() < core.problemUntil) { stayAwake(core.problemUntil - Core.up()); view.notice(core.problem, core.problemUntil - Core.up()); } if (view.hasPanel()) panelUntil = Math.max(panelUntil, Core.up() + 15000); showStatus(); }

    /** Four times a second. */
    private void beat(int n) {
        long now = Core.up();
        showCall();
        if (view.hasPanel() && now > panelUntil && !core.engine.inCall()) closePanel();
        if (n % 4 != 0) return;
        syncLight(now);
        showStatus();
        view.asking(core.refresher.status());
        if (now - touchedAt > 30000 && !view.hasPanel()) view.home();
        if (n % 20 == 0) showBoard();                       // rolls the day over, lets unconfirmed taps expire
        view.invalidate();                                  // the clock, countdowns
    }

    /** What does not work, for the island. Nothing when all is well: the screen is for the time. */
    private void showStatus() {
        long now = Core.up();
        boolean up = core.engine.linkUp(); if (up) linkSince = 0; else if (linkSince == 0) linkSince = now;
        if (core.wakeReady || core.engine.inCall() || core.ringing || core.micOff) deafSince = 0; else if (deafSince == 0) deafSince = now;
        if (!core.pairing.isPaired()) view.status(core.pairText, DashView.PAIRING);
        else if (now < core.problemUntil) view.status(core.problem, DashView.PROBLEM);
        else if (core.micOff) view.status("Mic is off. Press the button on top.", DashView.MIC_OFF);
        else if (!up && core.engine.refused()) view.status("Muse no longer knows this Echo. Tap the clock to pair it again.", DashView.PAIRING);
        else if (!up && now - linkSince > 8000) view.status("Reaching Muse", DashView.PROBLEM);      // a short gap is none of the owner's business
        else if (up && deafSince != 0 && now - deafSince > 15000) view.status("Can\u2019t hear \u201cHey Muse\u201d. Tap the clock to talk.", DashView.PROBLEM);
        else view.status("", DashView.FINE);
    }

    // ---- light ----
    /** The sensor only speaks up when the light changes, so the last value is kept for the next start. */
    @Override public void onSensorChanged(SensorEvent e) {
        float was = lux; lux = e.values[0];
        if (was < 0 || (was < DARK_LUX) != (lux < DARK_LUX) || Math.abs(lux - was) > was / 2) getSharedPreferences("light", MODE_PRIVATE).edit().putFloat("lux", lux).apply();
    }
    @Override public void onAccuracyChanged(Sensor s, int a) { }

    private void syncLight(long now) {
        if (lux >= 0) {
            if (lux < DARK_LUX) { if (darkSince == 0) darkSince = now; if (now - darkSince > 30000) dark = true; }
            else { darkSince = 0; if (lux >= BRIGHT_LUX) dark = false; }
        }
        boolean busy = core.engine.inCall() || now < awakeUntil || core.ringing || view.hasPanel();
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        boolean dim = dark && !busy, bedtime = hour >= 22 || hour < 6;
        view.dark(dim && bedtime, dim && bedtime);
        float want = dim ? (bedtime ? 0.01f : 0.12f) : lux < 0 ? 0.6f : lux < 5 ? 0.3f : lux < 40 ? 0.5f : lux < 200 ? 0.75f : 1f;
        if (Math.abs(want - brightness) > 0.001f) {
            brightness = want;
            WindowManager.LayoutParams p = getWindow().getAttributes(); p.screenBrightness = want; getWindow().setAttributes(p);
            android.util.Log.i(Core.TAG, "light " + lux + " lux, screen at " + Math.round(want * 100) + "%");
        }
    }

    // ---- touch and buttons ----
    @Override public void talk() {
        if (core.engine.refused() && !core.engine.linkUp()) core.pairAgain();
        if (!core.pairing.isPaired()) {
            if (core.confirmNeeded) core.pairing.confirm();
            else if (!core.pairing.open()) { core.pairText = "Starting pairing"; core.pairing.start(false); showStatus(); }
        } else if (core.engine.inCall()) core.engine.end();
        else if (core.micOff) view.notice("Mic is off. Press the button on top.", 5000);
        else core.startCall(false);
    }
    /** Only if the item still is what the owner saw: a tap on "Undo" that comes when the wait is over would otherwise say "taken" once more. */
    @Override public void tapItem(String cardId, Board.Item seen) {
        Board.Item is = DashView.item(core.board.snapshot(), cardId, seen.id);
        if (is == null || is.done != seen.done || is.waiting != seen.waiting || is.wanted != seen.wanted) showBoard();
        else if (core.board.tap(cardId, seen.id)) core.refresher.sendTap(cardId, seen.id);
    }
    @Override public void refresh() { core.refresher.askNow(); view.notice(core.refresher.status() == 1 ? "Asking Muse for the latest\u2026" : "Updated a moment ago.", 4000); }
    @Override public void cancelTimer(String id) { core.timers.cancel(id); view.notice("Canceled", 3000); }
    @Override public void closePanel() { panelUntil = 0; view.panel(null); }
    @Override public void stopRinging() { core.stopRinging(); }

    @Override public boolean dispatchTouchEvent(MotionEvent e) {
        boolean asleep = view.clockOnly() && !core.ringing;
        touchedAt = Core.up();
        if (asleep) { if (e.getActionMasked() == MotionEvent.ACTION_UP) { stayAwake(30000); syncLight(touchedAt); } return true; }   // the first touch in the dark only wakes the screen
        stayAwake(30000);
        return super.dispatchTouchEvent(e);
    }
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_VOLUME_DOWN || k == KeyEvent.KEYCODE_VOLUME_UP) {
            if (e.getAction() == KeyEvent.ACTION_DOWN) {
                core.am.adjustStreamVolume(AudioManager.STREAM_MUSIC, k == KeyEvent.KEYCODE_VOLUME_UP ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, 0);
                showVolume();
            }
            return true;
        }
        if (k == KeyEvent.KEYCODE_F12) {                    // the microphone switch also sends a key
            if (e.getAction() == KeyEvent.ACTION_UP) ui.postDelayed(new Runnable() { public void run() { core.syncMic(); showStatus(); } }, 300);
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    // ---- life cycle ----
    @Override protected void onResume() { super.onResume(); resumed = true; core.engine.warm(); core.syncMic(); ui.postDelayed(hideBars, 1000); }
    @Override protected void onPause() { super.onPause(); resumed = false; core.updateWake(); }
    @Override protected void onDestroy() {
        ui.removeCallbacksAndMessages(null);
        unregisterReceiver(micSwitch);
        ((SensorManager) getSystemService(SENSOR_SERVICE)).unregisterListener(this);
        core.detach(this);
        super.onDestroy();
    }
    @Override public void onBackPressed() { if (view.hasPanel()) closePanel(); }
    @Override public void onRequestPermissionsResult(int c, String[] p, int[] r) { core.updateWake(); }
    @Override public void onWindowFocusChanged(boolean f) { super.onWindowFocusChanged(f); if (f) hideBars(); }
    private void hideBars() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
}
