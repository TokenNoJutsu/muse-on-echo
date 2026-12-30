package com.musenative.app;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * Decides when the dashboard asks the Muse for fresh data, and passes the owner's taps on.
 * Pure logic: tick() does everything that takes time, the other methods only leave a note for it.
 */
final class Refresher {
    interface Port {
        boolean ready();          // the link is registered and no call is running
        int say(String text);     // posts to the chat, blocks; HTTP status or negative
    }

    static final long MINUTE = 60000;
    static final long EVERY_MS = 60 * MINUTE;
    static final long ANSWER_MS = 4 * MINUTE;
    static final long OWNER_GAP_MS = 30000;
    static final long CALL_WAIT_MS = 20000;
    static final long CALL_GAP_MS = 10 * MINUTE;
    static final long TAP_WAIT_MS = 4000;
    static final long TAP_KEEP_MS = 60000;        // a tap made while the link is away is still sent if it returns by then
    static final long[] BACK_OFF_MS = { MINUTE, 2 * MINUTE, 5 * MINUTE, 15 * MINUTE };
    static final LocalTime MORNING = LocalTime.of(5, 45), NIGHT = LocalTime.of(23, 0);

    /** {now}, {today}, {last} and {zone} are filled in by request(). */
    static final String REQUEST =
        "Automatic message from the Echo Show dashboard, sent by the device and not typed by the owner: please refresh what its screen shows. "
        + "It is now {now} in the timezone {zone}, so today is {today}.\n"
        + "This is read-only: do not create, change or delete any Space, event, reminder or anything else of the owner's. "
        + "Only look things up and send them with this device's commands:\n"
        + "1. dashboard.calendar with the owner's events from {today} up to and including {last} (today and the next 6 days). "
        + "If no calendar is connected, send no events and say so in its problem.\n"
        + "2. dashboard.checklist for each Space that tracks something done daily, such as medicine, with today's true state. "
        + "An item is done only if the Space's own record says so for {today}.\n"
        + "3. dashboard.card for up to 3 other Spaces that have something useful today. Take every card and checklist that is no longer current off the screen with dashboard.remove.\n"
        + "4. Always finish with dashboard.refreshed, and name in its problems whatever could not be reached.\n"
        + "Use the same id for the same Space as before (dashboard.get lists them). "
        + "Never invent or guess data, and skip what does not exist. "
        + "In the chat, answer with one short line only.";

    private static final int IDLE = 0, WAITING = 1, FAILED = 2;

    private static final class Tap {
        final String card, item; long at;
        Tap(String card, String item, long at) { this.card = card; this.item = item; this.at = at; }
    }

    private final Board board;
    private final Port port;
    private final Board.Clock clock;
    private final ZoneId zone;
    private final File file;

    // Guarded by "this", which is never held while talking to the port or the disk.
    private final List<Tap> taps = new ArrayList<Tap>();
    private int state = IDLE;
    private int fails;                 // in a row
    private long askedAt, retryAt;
    private boolean reached;           // the Muse accepted the last ask
    private boolean begun;             // this run has got its first ask through, or found recent data and needed none
    private long ownerAt;              // when the owner tapped refresh, until that ask is sent
    private long ownerLast;            // the last tap on refresh that counted
    private long callEnd;              // when a call ended, until an ask made late enough after it
    private long callAsk;              // the last ask made because of a call
    private long lastFresh;
    private String saved = "";

    Refresher(Board board, Port port, Board.Clock clock, ZoneId zone, File state) {
        this.board = board; this.port = port; this.clock = clock; this.zone = zone; this.file = state;
        load();
    }

    // ---- Notes from other threads -------------------------------------------------------------

    /** The owner tapped refresh. Not within 30 s of the last ask, unless that one has failed. */
    synchronized void askNow() {
        long now = clock.now();
        if (state != FAILED && (within(now, ownerLast, OWNER_GAP_MS) || within(now, askedAt, OWNER_GAP_MS))) return;
        ownerAt = ownerLast = now;
    }

    /** A voice call ended. A second one within 10 minutes is asked about when those are over. */
    synchronized void afterCall() { callEnd = clock.now(); }

    /** The owner tapped an item and the board now waits for the Muse. A newer tap on the same item replaces the older. */
    synchronized void sendTap(String cardId, String itemId) {
        remove(cardId, itemId);
        taps.add(new Tap(cardId, itemId, clock.now()));
    }

    /** 0 idle, 1 asked and waiting for the Muse, 2 the last ask failed or was not answered within 4 minutes. */
    int status() {
        long fresh = board.snapshot().refreshedAt, now = clock.now();
        synchronized (this) {
            if (ownerAt != 0) return within(now, ownerAt, OWNER_GAP_MS) ? 1 : 2;   // the link is away
            if (state == IDLE || answered(fresh, now)) return 0;
            return state == WAITING && within(now, askedAt, ANSWER_MS) ? 1 : 2;
        }
    }

    // ---- The background thread ----------------------------------------------------------------

    void tick() {
        sendTaps();
        long fresh = board.snapshot().refreshedAt, now = clock.now();
        boolean ready = port.ready(), ask;
        synchronized (this) {
            settle(fresh, now);
            if (ready && fresh <= now && now - fresh < EVERY_MS) begun = true;
            ask = ready && due(fresh > now ? 0 : fresh, now);
            if (ask) {
                state = WAITING; askedAt = now; reached = false; ownerAt = 0;
                if (callEnd != 0 && now >= callEnd + CALL_WAIT_MS) { callEnd = 0; callAsk = now; }
            }
        }
        save();                                    // before asking: a crash on the way must not ask again at once
        if (!ask) return;
        boolean ok = say(request(now));
        fresh = board.snapshot().refreshedAt; now = clock.now();
        synchronized (this) {
            reached = ok;
            if (ok) begun = true;
            else if (state == WAITING) failed(now);
            settle(fresh, now);
        }
        save();
    }

    /** Brings the state up to date with what arrived, with the time, and with a clock that was set back. */
    private void settle(long fresh, long now) {
        if (fresh == 0 && lastFresh != 0) {        // the board was cleared: a new pairing starts from nothing
            state = IDLE; fails = 0; askedAt = retryAt = 0; begun = false; callEnd = callAsk = 0;
        }
        lastFresh = fresh;
        askedAt = Math.min(askedAt, now);
        retryAt = Math.min(retryAt, now + BACK_OFF_MS[BACK_OFF_MS.length - 1]);
        callEnd = Math.min(callEnd, now); callAsk = Math.min(callAsk, now);
        ownerAt = Math.min(ownerAt, now); ownerLast = Math.min(ownerLast, now);
        if (state != IDLE && answered(fresh, now)) { state = IDLE; fails = 0; }
        if (state == WAITING && now - askedAt >= ANSWER_MS) failed(now);
    }

    private void failed(long now) {
        state = FAILED;
        retryAt = now + BACK_OFF_MS[Math.min(fails, BACK_OFF_MS.length - 1)];
        fails++;
    }

    /** An answer that comes after the four minutes still counts. */
    private boolean answered(long fresh, long now) { return fresh != 0 && fresh >= askedAt && fresh <= now; }

    private boolean due(long fresh, long now) {
        if (ownerAt != 0) return true;
        if (state == WAITING) return false;
        if (callEnd != 0) {
            if (now < callEnd + CALL_WAIT_MS) return false;        // let the Muse finish what the owner told it
            if (callAsk == 0 || now >= callAsk + CALL_GAP_MS) return true;
        }
        if (state == FAILED && now < retryAt) return false;
        LocalDate today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        long morning = ZonedDateTime.of(today, MORNING, zone).toInstant().toEpochMilli();
        long night = ZonedDateTime.of(today, NIGHT, zone).toInstant().toEpochMilli();
        if (now >= morning && now < night)
            return state == FAILED || now - fresh >= EVERY_MS || fresh < morning;
        // At night only for a fresh start or an empty screen, and not over and over once the Muse has the message.
        return (fresh == 0 || !begun) && now - Math.max(fresh, reached ? askedAt : 0) >= EVERY_MS;
    }

    private void sendTaps() {
        while (true) {
            boolean ready = port.ready();
            long now = clock.now();
            Tap t = null; boolean late = false;
            synchronized (this) {
                for (Iterator<Tap> i = taps.iterator(); i.hasNext() && t == null; ) {
                    Tap c = i.next();
                    if (c.at > now) c.at = now;                    // the clock was set back
                    late = now - c.at >= TAP_KEEP_MS;
                    if (now - c.at < TAP_WAIT_MS || !(ready || late)) continue;
                    t = c; i.remove();                             // before it is sent: whatever happens, it goes once
                }
            }
            if (t == null) return;
            if (ready) {                                           // tapMessage() counts as told, so only right before telling
                String text = board.tapMessage(t.card, t.item);
                if (text == null || say(text)) continue;           // null: taken back, or the Muse sent a newer list
            }
            boolean again;
            synchronized (this) { again = holds(t.card, t.item); }
            if (!again) board.tapFailed(t.card, t.item);           // a newer tap on it has its own turn
        }
    }

    private boolean say(String text) {
        try { int st = port.say(text); return st >= 200 && st < 300; }
        catch (RuntimeException e) { return false; }
    }

    private boolean holds(String card, String item) {
        for (Tap t : taps) if (t.card.equals(card) && t.item.equals(item)) return true;
        return false;
    }

    private void remove(String card, String item) {
        for (Iterator<Tap> i = taps.iterator(); i.hasNext(); ) { Tap t = i.next(); if (t.card.equals(card) && t.item.equals(item)) i.remove(); }
    }

    /** Whether less than ms have passed since then (0 = never; a time in the future is a clock set back). */
    private static boolean within(long now, long then, long ms) { return then != 0 && then <= now && now - then < ms; }

    String request(long now) {
        ZonedDateTime t = Instant.ofEpochMilli(now).atZone(zone);
        return REQUEST.replace("{now}", t.format(DateTimeFormatter.ofPattern("EEEE yyyy-MM-dd HH:mm", Locale.US)))
            .replace("{today}", t.toLocalDate().toString())
            .replace("{last}", t.toLocalDate().plusDays(6).toString())
            .replace("{zone}", zone.getId());
    }

    // ---- What survives a restart: so that an app that keeps restarting does not keep asking --------

    private void load() {
        try {
            byte[] b = new byte[4096]; int n = 0;
            FileInputStream in = new FileInputStream(file);
            try { for (int k; n < b.length && (k = in.read(b, n, b.length - n)) > 0; ) n += k; } finally { in.close(); }
            JSONObject o = new JSONObject(new String(b, 0, n, StandardCharsets.UTF_8));
            long st = number(o, "state");
            state = st == WAITING || st == FAILED ? (int) st : IDLE;
            fails = (int) Math.min(1000, number(o, "fails"));
            askedAt = number(o, "asked"); retryAt = number(o, "retry"); callAsk = number(o, "call");
            reached = Boolean.TRUE.equals(o.opt("reached"));
        } catch (IOException e) {
            // no file yet
        } catch (JSONException e) {
            // damaged: start afresh
        }
    }

    private static long number(JSONObject o, String key) {
        Object v = o.opt(key);
        return v instanceof Number ? Math.max(0, ((Number) v).longValue()) : 0;
    }

    private void save() {
        String s;
        synchronized (this) {
            try {
                s = new JSONObject().put("state", state).put("fails", fails).put("asked", askedAt).put("retry", retryAt)
                    .put("call", callAsk).put("reached", reached).toString();
            } catch (JSONException e) { return; }
            if (s.equals(saved)) return;
            saved = s;
        }
        File tmp = new File(file.getPath() + ".tmp");
        try {
            FileOutputStream out = new FileOutputStream(tmp);
            try { out.write(s.getBytes(StandardCharsets.UTF_8)); out.getFD().sync(); } finally { out.close(); }
            if (!tmp.renameTo(file)) tmp.delete();
        } catch (IOException e) {
            tmp.delete();                                          // the schedule still runs from memory
        }
    }
}
