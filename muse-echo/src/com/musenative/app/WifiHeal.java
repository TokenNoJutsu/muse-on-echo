package com.musenative.app;   // From muse-for-echoshow (Apache License 2.0), changed for muse-echo. See NOTICE.

import android.content.Context;
import android.net.wifi.SupplicantState;
import android.net.wifi.WifiInfo;
import android.net.wifi.WifiManager;
import android.os.SystemClock;
import android.util.Log;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileWriter;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/**
 * The Echo's Wi-Fi radio sometimes comes out of a hop between access points in a slow
 * state: every packet then takes 100-300 ms instead of 2-5 ms, and it stays that way for
 * hours, until the next hop. Calls placed in that state connect and then hear nothing.
 * Sometimes nothing gets through at all although the network counts as joined. Joining
 * again clears both, so this measures the delay to the router twice a minute and re-joins
 * when it is slow or silent and no call is in progress.
 */
final class WifiHeal {
    interface Busy { boolean busy(); }
    private static final String TAG = "MuseNative";
    private static final int SLOW_MS = 60;
    private static boolean started, first;
    static volatile boolean test;

    static synchronized void start(Context c, final Busy busy) {
        if (started) return;
        started = true;
        final Context app = c.getApplicationContext();
        Thread t = new Thread(new Runnable() { public void run() { loop(app, busy); } }, "muse-wifi-heal");
        t.setDaemon(true);
        t.start();
    }

    private static void loop(Context app, Busy busy) {
        WifiManager wm = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
        File log = new File(app.getFilesDir(), "wifi-heal.log");
        int slow = 0, tries = 0, answered = 0; long lastJoin = 0, goneAt = 0, goneWait = 40000; boolean told = false;      // answered: the router that has answered a ping
        while (true) {
            try {
                Thread.sleep(slow > 0 ? 5000 : 30000);         // look again soon when the last reading was slow
                WifiInfo wi = wm.getConnectionInfo();
                int gw = wm.getDhcpInfo() == null ? 0 : wm.getDhcpInfo().gateway;
                if (wi == null || wi.getSupplicantState() != SupplicantState.COMPLETED || gw == 0) {
                    slow = 0;
                    long now = SystemClock.elapsedRealtime();
                    if (goneAt == 0) goneAt = now;
                    else if (now - goneAt >= goneWait) {
                        goneAt = now; goneWait = Math.min(goneWait * 2, 600000);
                        note(log, "not on the Wi-Fi: asking for it -> " + (choose(wm) ? "asked" : "REFUSED by the system"));
                    }
                    continue;
                }
                goneAt = 0; goneWait = 40000;
                if (wi.getNetworkId() >= 0) network = wi.getNetworkId();
                String ip = (gw & 255) + "." + ((gw >> 8) & 255) + "." + ((gw >> 16) & 255) + "." + ((gw >> 24) & 255);
                int ms = ping(ip);
                if (!first) { first = true; Log.i(TAG, "wifi check: " + ms + " ms to the router"); }
                if (test) { test = false; ms = 999; slow = 1; lastJoin = 0; }      // --es wifiheal test: run the re-join once
                if (clockBehind(app) && !busy.busy() && (lastJoin == 0 || SystemClock.elapsedRealtime() - lastJoin > 600000) && internet()) {
                    // Android asks for the time when it joins a network, a few times more, and then not for a day. After an outage the internet can come back later than that.
                    lastJoin = SystemClock.elapsedRealtime();
                    note(log, "the clock is not set: joining again, so that Android asks for the time -> " + (join(wm) ? "asked" : "REFUSED by the system"));
                    continue;
                }
                if (ms < 0) {                                  // some routers never answer pings: then the internet tells whether anything gets through
                    if ((answered != gw || tries >= 3) && internet()) { answered = 0; slow = 0; tries = 0; told = false; continue; }
                    ms = 999;
                } else answered = gw;
                if (ms <= SLOW_MS) {
                    if (told) note(log, "wifi fine again: " + ms + " ms to the router");
                    slow = 0; tries = 0; told = false;
                    continue;
                }
                slow++;
                if (slow < 2 || busy.busy()) continue;         // two slow readings in a row, and never during a call
                long now = SystemClock.elapsedRealtime();
                if (lastJoin != 0 && now - lastJoin < (tries < 3 ? 60000 : 600000L << Math.min(tries - 3, 5))) continue;   // after three tries it is something else: ten minutes, twenty, up to five hours
                lastJoin = now; tries++; told = true;
                note(log, (ms == 999 ? "no answer from the router" : "wifi slow (" + ms + " ms to the router)") + ": joining again, try " + tries + " -> " + (join(wm) ? "asked" : "REFUSED by the system"));
            } catch (InterruptedException e) { return; }
            catch (Throwable t) { Log.w(TAG, "wifi heal: " + t); }
        }
    }

    private static boolean join(WifiManager wm) throws InterruptedException {
        boolean d = wm.disconnect();
        Thread.sleep(1500);
        return choose(wm) && d;
    }

    private static int network = -1;       // the one it was on last
    /** By name, as a person would in the settings: after an outage Android calls a network useless and by itself does not go back to it for minutes. */
    @SuppressWarnings("deprecation")
    private static boolean choose(WifiManager wm) {
        int id = network;
        if (id < 0) {
            java.util.List<android.net.wifi.WifiConfiguration> known = wm.getConfiguredNetworks();
            if (known != null && known.size() == 1) id = known.get(0).networkId;
        }
        return id >= 0 && wm.enableNetwork(id, true) || wm.reconnect();
    }

    /** The Echo has no clock battery. Files of its own from the future prove that the time is not set. */
    static boolean clockBehind(Context app) {
        long newest = 0;
        File[] all = app.getFilesDir().listFiles();
        if (all != null) for (File f : all) newest = Math.max(newest, f.lastModified());
        return newest > System.currentTimeMillis() + 600000;
    }
    private static boolean internet() {
        java.net.Socket s = new java.net.Socket();
        try { s.connect(new java.net.InetSocketAddress("api.open-meteo.com", 443), 4000); return true; }
        catch (Exception e) { return false; }
        finally { try { s.close(); } catch (java.io.IOException ignored) { } }
    }

    /** Average round trip of five pings in ms, or -1 when there was no answer. */
    private static int ping(String ip) {
        Process p = null;
        try {
            p = Runtime.getRuntime().exec(new String[] { "/system/bin/ping", "-c", "5", "-i", "0.2", "-W", "1", ip });
            BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream()));
            String line, stats = null;
            while ((line = in.readLine()) != null) if (line.contains("min/avg")) stats = line;
            if (!p.waitFor(8, TimeUnit.SECONDS) || stats == null) return -1;
            String[] v = stats.substring(stats.indexOf('=') + 1).trim().split("/");
            return Math.round(Float.parseFloat(v[1]));
        } catch (Throwable t) { return -1; }
        finally { if (p != null) p.destroy(); }
    }

    private static void note(File log, String s) {
        Log.i(TAG, s);
        try {
            if (log.length() > 200000) log.delete();
            FileWriter w = new FileWriter(log, true);
            w.write(new java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.US).format(new java.util.Date()) + " " + s + "\n");
            w.close();
        } catch (Throwable ignored) {}
    }
}
