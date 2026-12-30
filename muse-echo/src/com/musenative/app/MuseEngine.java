package com.musenative.app;   // From muse-for-echoshow (Apache License 2.0), changed for muse-echo. See NOTICE.

import android.util.Log;
import com.musenative.pairing.ServerHosts;
import com.musenative.pairing.TokenRefresher;
import com.musenative.voice.AudioSink;
import com.musenative.voice.AudioSource;
import com.musenative.voice.VoiceClient;
import com.musenative.voice.VoiceException;
import com.musenative.voice.VoiceListener;

/** A real Muse voice call over the Gadget SDK protocol. */
final class MuseEngine implements CallEngine {
    static final String TAG = "MuseNative";
    private final AudioIo audio;
    private final PairingFlow pairing;
    private final CommandRunner commands;
    private final Runnable unpaired;
    private volatile GadgetLink link;
    private volatile VoiceClient client;      // the call in progress, if any
    private VoiceClient shared;               // ONE long-lived client: it owns the warm session
    private String sharedToken;
    private volatile boolean keeperOn, linkUp;
    private volatile String linkProblem = "";

    private synchronized VoiceClient shared() {
        String tok = pairing.store.getAccessToken();
        if (shared == null || tok == null || !tok.equals(sharedToken)) {     // new client after a token rotation
            if (shared != null) { try { shared.close(); } catch (Throwable ignored) {} }
            VoiceClient.Options o = new VoiceClient.Options();
            o.userAgent = PairingFlow.USER_AGENT;
            o.call.halfDuplex = false;                 // stream the microphone the whole time, as the phone app does; Muse decides when it is being interrupted
            o.call.idleTimeout = 7;                   // seven quiet seconds (nobody speaking, Muse not speaking or working) end the call
            o.call.overallTimeout = 900;
            o.call.maxPlaybackBytes = 24000 * 2 * 30;   // a stall and then half a minute of the answer at once must not break it off
            o.beforeCall = new VoiceClient.BeforeCall() { public void on(com.musenative.noise.NoiseSession s) {
                VoiceClient c = client;
                if (endAsked) { if (c != null) c.end(); return; }          // hung up while the call was being placed: it ends before a word is sent
                GadgetLink l = link;
                try { if (l != null && !l.join(s, 1500)) Log.w(TAG, "this call starts without the Echo's commands"); }
                catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            } };
            o.wakeWaitSeconds = 2;          // a suspended VM: fail fast and try again, do not sit in one long attempt
            shared = new VoiceClient(pairing.store.snapshot(), o);
            sharedToken = tok;
        }
        return shared;
    }
    boolean linkUp() { return linkUp; }
    /** Muse refused the saved pairing: it was removed while the Echo was offline. Only pairing again helps. */
    boolean refused() { return refused; }
    /** The refused pairing is gone. A new one must not be taken for it. */
    void pairingGone() { refused = false; }
    private volatile boolean refused;
    private volatile long holdRefreshUntil;    // elapsed time

    /** Keeps a live, authenticated connection to the Muse VM at all times, so the VM stays
     *  reachable and a call is a single request on a link that is already open. */
    private void startKeeper() {
        if (keeperOn) return;
        keeperOn = true;
        link = new GadgetLink(new GadgetLink.Source() {
            public VoiceClient client() { return shared(); }
            public String nodeId() { return pairing.store.getNodeId(); }
            public boolean paired() { return pairing.isPaired(); }
            public void unpaired() { unpaired.run(); }
        }, commands);
        link.start();
        new Thread(new Runnable() { public void run() {
            long lastLog = -10000, lastKeep = 0; int fails = 0, lastKeepStatus = -99;
            while (true) {
                try {
                    if (pairing.isPaired() && !on) {
                        refreshIfDue(false);
                        VoiceClient c = shared();
                        if (!c.isPrepared()) {
                            long t = up();
                            try {
                                c.prepare();
                                linkUp = true; linkProblem = ""; fails = 0;
                                long[] tm = c.lastPrepareTimingsMs();
                                Log.i(TAG, "link up in " + (up() - t) + " ms " + java.util.Arrays.toString(tm));
                            } catch (VoiceException e) {
                                linkUp = false; fails = e.status > 0 ? fails + 1 : 0;       // a server that says no is asked less and less; a lost network is tried again at once
                                linkProblem = String.valueOf(e.kind);
                                if (up() - lastLog > 10000) { lastLog = up(); Log.w(TAG, "link down: " + e.kind + " status " + e.status + " (try " + fails + ")"); }
                                if (String.valueOf(e.kind).contains("AUTH")) refreshIfDue(true);
                            }
                        } else {
                            linkUp = true;
                            if (up() - lastKeep > 25000) {       // activity, so the VM does not go idle and suspend
                                lastKeep = up();
                                int st = c.keepAlive();
                                if (st != lastKeepStatus || st < 0) Log.i(TAG, "keep-alive -> " + st);
                                lastKeepStatus = st;
                            }
                        }
                    }
                    Thread.sleep(linkUp ? 2000 : Math.min(30000, 3000L << Math.min(4, Math.max(0, fails - 3))));      // an outage of an hour is not helped by asking every 3 s
                } catch (InterruptedException e) { return; }
                catch (Throwable t) { Log.w(TAG, "keeper: " + t); try { Thread.sleep(3000); } catch (InterruptedException e) { return; } }
            }
        } }, "muse-link").start();
    }
    private volatile boolean on, endAsked, live;       // live: Muse has answered this call
    private volatile Object pending;                   // the next call, while it waits for the last one to close
    private volatile long lastRefreshTry = -60000;

    MuseEngine(AudioIo audio, PairingFlow pairing, CommandRunner commands, Runnable unpaired) { this.audio = audio; this.pairing = pairing; this.commands = commands; this.unpaired = unpaired; }

    /** The Muse knows this device and can put things on its screen. */
    boolean registered() { GadgetLink l = link; return l != null && l.registered; }
    /** Posts a chat message as this device. HTTP status, or -1. Blocks. */
    int say(String text, String chat) { GadgetLink l = link; return l == null ? -1 : l.say(text, chat); }

    public boolean inCall() { return pending != null || on && !endAsked; }
    private final Object turn = new Object();          // starting and ending a call come from several threads
    private static long up() { return android.os.SystemClock.elapsedRealtime(); }      // the wall clock jumps when it is set
    private volatile Events endedTold, cur;

    public void warm() {
        audio.openSpeaker();
        startKeeper();
        new Thread(new Runnable() { public void run() { refreshIfDue(false); } }, "muse-warm").start();
    }

    private synchronized void refreshIfDue(boolean force) {
        try {
            if (!pairing.isPaired()) return;
            long now = up();
            if (!force && now - lastRefreshTry < 60000) return;
            // A refresh token used twice ends the pairing. Whether an unanswered one was used is not known, so it rests, as in the SDK's service.
            if (now < holdRefreshUntil) return;
            TokenRefresher r = new TokenRefresher(pairing.store, pairing.api, new ServerHosts(false), pairing.sdkToken());
            if (force || r.isDue(System.currentTimeMillis() / 1000)) {
                lastRefreshTry = now;
                TokenRefresher.Outcome o = r.rotate();
                Log.i(TAG, "token refresh -> " + o);
                refused = o == TokenRefresher.Outcome.REFUSED;
                holdRefreshUntil = o == TokenRefresher.Outcome.UNANSWERED || refused ? up() + 300000 : 0;
            }
        } catch (Throwable t) { Log.w(TAG, "token refresh failed: " + t); }
    }

    private static volatile long lastWake = -30000;
    /** POST /vm/wake for the VM we call, at most once per 30 s (the SDK's own floor). */
    private void wakeVm() {
        try {
            long now = up();
            if (now - lastWake < 30000) return;
            lastWake = now;
            com.musenative.voice.Credentials c = pairing.store.snapshot();
            String root = com.musenative.voice.MuseApi.apiRoot(c.getApiUrlV2());
            com.musenative.voice.MuseApi.FetchResult r = com.musenative.voice.MuseApi.fetchVms(c.getAccessToken(), root, PairingFlow.USER_AGENT);
            com.musenative.voice.MuseApi.Vm vm = r.vms == null ? null : com.musenative.voice.MuseApi.selectVm(r.vms, c.getPreferredVmId());
            if (vm == null) { Log.w(TAG, "wake: no VM (lookup status " + r.status + ")"); return; }
            int st = com.musenative.voice.MuseApi.wakeVm(c.getAccessToken(), vm.vmId, root, PairingFlow.USER_AGENT);
            Log.i(TAG, "vm wake -> HTTP " + st);
        } catch (Throwable t) { Log.w(TAG, "wake failed: " + t); }
    }

    public void start(final Events ev) {
        synchronized (turn) {
            if (inCall()) return;
            cur = ev;
            if (on) {        // the previous call is still closing: start as soon as it has
                final Object mine = pending = new Object();
                new Thread(new Runnable() { public void run() {
                    long until = up() + 15000;
                    while (on && pending == mine && up() < until) { try { Thread.sleep(50); } catch (InterruptedException e) { break; } }
                    synchronized (turn) {
                        if (pending != mine) return;             // cancelled meanwhile
                        if (!on) { begin(ev); pending = null; return; }
                        pending = null;
                    }
                    ev.onEnded("Still closing the last call. Try again");
                } }, "muse-next").start();
            } else begin(ev);
        }
        ev.onConnecting();
    }

    private void begin(final Events ev) {
        on = true; endAsked = false; endedTold = null; live = false;
        new Thread(new Runnable() { public void run() {
            String problem = null;
            final long t0 = up();
            try {
                boolean refreshed = false;
                long wakeDeadline = 0;
                while (on && !endAsked) {
                    try { runCall(ev, t0); problem = null; break; }
                    catch (VoiceException e) {
                        Log.w(TAG, "call failed: " + e.kind + " status " + e.status + " " + e.getMessage());
                        if (endAsked) { problem = null; break; }     // the user hung up: not a failure
                        problem = live ? "The connection to Muse was lost" : "Muse can\u2019t be reached right now";
                        String kind = String.valueOf(e.kind);
                        if (kind.contains("AUTH") && !refreshed) { refreshed = true; refreshIfDue(true); continue; }
                        if (kind.contains("VM_UNREACHABLE") || e.status == 502 || e.status == 503 || e.status == 504) {
                            // The VM is asleep: ask Muse to wake it (as the SDK's service does), then keep trying.
                            long now = up();
                            if (wakeDeadline == 0) wakeDeadline = now + 90000;
                            if (now < wakeDeadline) {
                                ev.onStatus("Waking Muse\u2026");       // the microphone stays on: the question is not asked twice
                                try { Thread.sleep(800); } catch (InterruptedException ie) { break; }
                                continue;
                            }
                            problem = "Muse didn\u2019t wake up. Try again";
                        }
                        break;
                    }
                }
            } catch (Throwable t) {
                Log.e(TAG, "call crashed", t);
                problem = "The conversation broke off. Try again";
            } finally {
                audio.stop();
                client = null;
                on = false;
                if (endedTold != ev) ev.onEnded(problem);
            }
        } }, "muse-call").start();
    }

    private void runCall(final Events ev, final long t0) throws VoiceException {
        final VoiceClient c = shared();
        client = c;
        audio.halfDuplex = false;     // the call does its own echo gating
        audio.start();
        final boolean[] firstAudio = { false };
        String how = c.call(
            new AudioSource() { public byte[] nextFrame() {
                byte[] f = audio.nextFrame(200);
                return f != null ? f : new byte[AudioIo.FRAME_BYTES];
            } },
            new AudioSink() {
                public void write(byte[] pcm, String responseId) {
                    if (!firstAudio[0]) { firstAudio[0] = true; Log.i(TAG, "first reply audio " + (up() - t0) + " ms after start"); }
                    audio.write(pcm);
                }
                public void flush() { audio.flush(); }
            },
            new VoiceListener() {
                @Override public void onReady(String sessionId, String threadId) {
                    Log.i(TAG, "voice session ready " + (up() - t0) + " ms after start, stages " + java.util.Arrays.toString(c.lastTimingsMs()));
                    live = true;
                    ev.onLive();
                }
                private String answer;           // an answer that was interrupted never says that it is done: the next one must not go on in its half sentence
                @Override public void onTranscriptDelta(String responseId, String text) {
                    if (text == null) return;
                    if (answer != null && !answer.equals(responseId)) ev.onWords("", true);
                    answer = responseId; ev.onWords(text, false);
                }
                @Override public void onWorking(boolean working) { ev.onWorking(working); }
                @Override public void onTranscriptDone(String responseId, String text) { Log.i(TAG, "muse said " + (text == null ? 0 : text.length()) + " chars"); if (text != null) ev.onWords(text, true); }
            });
        Log.i(TAG, "call finished: " + how + " after " + (up() - t0) + " ms");
    }

    public void end() {
        synchronized (turn) { endAsked = true; pending = null; endedTold = cur; }
        audio.flush();
        if (cur != null) cur.onEnded(null);
        // Asked again until it is over: a call that is still being placed forgets the first request, and would go on unseen.
        new Thread(new Runnable() { public void run() {
            while (on && endAsked) {
                VoiceClient now = client;
                if (now != null) try { now.end(); } catch (Throwable t) { Log.w(TAG, "end: " + t); }
                try { Thread.sleep(100); } catch (InterruptedException e) { return; }
            }
        } }, "muse-hangup").start();
    }

    public void interrupt() {
        final VoiceClient c = client;
        if (c != null) new Thread(new Runnable() { public void run() { try { c.bargeIn(); } catch (Throwable t) { Log.w(TAG, "bargeIn: " + t); } } }).start();
    }
}
