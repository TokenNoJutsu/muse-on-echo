package com.musenative.app;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** The timers and alarms of this device. Only logic: the caller of tick() makes the sound. */
final class Timers {
    static final int MAX = 12, LABEL_CHARS = 60;
    static final long RING_MS = 5 * 60_000L;          // ringing stops by itself after this
    static final long LATE_MS = 10 * 60_000L;         // after a restart, a timer overdue by this much no longer rings
    static final long AHEAD_MS = 366 * 86_400_000L;
    private static final int FILE_BYTES = 64 * 1024;
    private static final Pattern ID = Pattern.compile("t[1-9][0-9]{0,5}");

    /** Called outside the lock. The sound follows ringing(): when changed() comes and ringing() is null, silence it. */
    interface Listener { void changed(); void ring(Timer t); }

    static final class Timer {
        final String id, label;
        final long due, created;
        final boolean clock;                          // set with a clock time: an alarm
        final boolean ringing;
        private final boolean loaded;                 // from the file, not set since the start

        private Timer(String id, String label, long due, long created, boolean clock, boolean ringing, boolean loaded) {
            this.id = id; this.label = label; this.due = due; this.created = created;
            this.clock = clock; this.ringing = ringing; this.loaded = loaded;
        }
    }

    private final File file;
    private final Board.Clock clock;
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    private final List<Timer> timers = new ArrayList<>();     // by due time
    private int nextId = 1;
    private long last;                                // the clock when it was last read
    private long ringSince;
    private long clockSetAt;                          // not 0: the clock was behind this at the start, so it is not set yet
    private boolean untold;                           // the list changed and the listeners have not heard

    Timers(File file, Board.Clock clock) {
        this.file = file;
        this.clock = clock;
        last = clock.now();
        load();
        for (Timer t : timers) if (t.created > last) clockSetAt = Math.max(clockSetAt, t.created);
        dropLate(last);
    }

    void listen(Listener l) { if (l != null) listeners.add(l); }

    Timer set(long due, String label, boolean clock) throws Board.Bad {
        Timer t;
        synchronized (this) {
            long now = now();
            if (due <= now) throw new Board.Bad("That time has already passed.");
            if (due - now > AHEAD_MS) throw new Board.Bad("A timer can be at most one year ahead.");
            if (timers.size() >= MAX) throw new Board.Bad("There are already " + MAX + " timers; cancel one first.");
            if (timers.isEmpty()) nextId = 1;         // while any timer is left no id is used twice, so an old id never hits a new timer
            t = new Timer("t" + nextId++, clean(label), due, now, clock, false, false);
            timers.add(t);
            sort();
            save();
            untold = false;
        }
        tellChanged();
        return t;
    }

    /** By due time. */
    synchronized List<Timer> list() { return new ArrayList<>(timers); }

    /** null = all. Also stops a ringing one. Returns how many are gone. */
    int cancel(String id) {
        int n = 0;
        synchronized (this) {
            for (Iterator<Timer> it = timers.iterator(); it.hasNext(); ) {
                Timer t = it.next();
                if (id == null || t.id.equalsIgnoreCase(id.trim())) { it.remove(); n++; }
            }
            if (n > 0) save();
        }
        if (n > 0) tellChanged();
        return n;
    }

    synchronized Timer ringing() {
        for (Timer t : timers) if (t.ringing) return t;
        return null;
    }

    /** Ends the one that rings. Another one that is due starts at the next tick. */
    void stopRinging() {
        synchronized (this) {
            Timer r = ringing();
            if (r == null) return;
            timers.remove(r);
            save();
        }
        tellChanged();
    }

    /** Call about 4 times a second. */
    void tick() {
        Timer start = null;
        boolean changed;
        synchronized (this) {
            long now = now();
            if (clockSetAt != 0 && now >= clockSetAt) { clockSetAt = 0; dropLate(now); }
            Timer r = ringing();
            if (r != null && now - ringSince >= RING_MS) {
                timers.remove(r);
                r = null;
                save();
                untold = true;
            }
            if (r == null && !timers.isEmpty() && timers.get(0).due <= now) {
                Timer t = timers.get(0);
                start = new Timer(t.id, t.label, t.due, t.created, t.clock, true, t.loaded);
                timers.set(0, start);                 // not saved: a restart in the middle of ringing then rings again
                ringSince = now;
                untold = true;
            }
            changed = untold;
            untold = false;
        }
        if (changed) tellChanged();
        if (start != null) for (Listener l : listeners) l.ring(start);
    }

    /**
     * Reads the clock. When it was set back, countdowns move along so that their remaining time stays the same;
     * alarms keep their time of day. (A jump forward looks just like a late tick, so nothing is done about it.)
     */
    private long now() {
        long now = clock.now(), back = last - now;
        last = now;
        if (back > 0 && !timers.isEmpty()) {
            for (int i = 0; i < timers.size(); i++) {
                Timer t = timers.get(i);
                if (!t.clock) timers.set(i, new Timer(t.id, t.label, t.due - back, t.created - back, false, t.ringing, t.loaded));
            }
            ringSince -= back;
            sort();
            save();
            untold = true;
        }
        return now;
    }

    /**
     * The Echo has no battery: after a power cut its clock is far behind until the network sets it, and only then
     * can a timer from the file be seen to be hours late. So this runs at the start and once more at that moment.
     */
    private void dropLate(long now) {
        boolean any = false;
        for (Iterator<Timer> it = timers.iterator(); it.hasNext(); ) {
            Timer t = it.next();
            if (t.loaded && t.due <= now - LATE_MS) { it.remove(); any = true; }
        }
        if (any) { save(); untold = true; }
    }

    private void sort() {
        Collections.sort(timers, new Comparator<Timer>() {
            public int compare(Timer a, Timer b) { return Long.compare(a.due, b.due); }
        });
    }

    private void tellChanged() { for (Listener l : listeners) l.changed(); }

    /** One line without control or text-direction characters, cut to size. */
    private static String clean(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length() && b.length() < LABEL_CHARS; ) {
            int c = s.codePointAt(i);
            i += Character.charCount(c);
            if (Character.isWhitespace(c) || Character.isSpaceChar(c) || Character.isISOControl(c)) {
                if (b.length() > 0 && b.charAt(b.length() - 1) != ' ') b.append(' ');
            } else if (!(c >= 0x202A && c <= 0x202E) && !(c >= 0x2066 && c <= 0x2069)
                    && b.length() + Character.charCount(c) <= LABEL_CHARS) b.appendCodePoint(c);
        }
        return b.toString().trim();
    }

    private void load() {
        try {
            if (!file.exists() || file.length() > FILE_BYTES) return;
            JSONArray a = new JSONObject(new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8)).getJSONArray("timers");
            for (int i = 0; i < a.length() && timers.size() < MAX; i++) {
                if (!(a.opt(i) instanceof JSONObject)) continue;
                JSONObject o = (JSONObject) a.opt(i);
                Object id = o.opt("id"), label = o.opt("label"), due = o.opt("due"), created = o.opt("created");
                if (!(id instanceof String) || !ID.matcher((String) id).matches() || known((String) id)) continue;
                if (!(due instanceof Number) || !(created instanceof Number)) continue;
                long d = ((Number) due).longValue(), c = ((Number) created).longValue();
                if (c < 0 || d <= c || d - c > AHEAD_MS) continue;
                timers.add(new Timer((String) id, clean(label instanceof String ? (String) label : ""), d, c,
                        Boolean.TRUE.equals(o.opt("clock")), false, true));
                nextId = Math.max(nextId, Integer.parseInt(((String) id).substring(1)) + 1);
            }
        } catch (Exception | StackOverflowError damaged) { /* start without timers */ }
        sort();
    }

    private boolean known(String id) {
        for (Timer t : timers) if (t.id.equals(id)) return true;
        return false;
    }

    /** When the disk is full the timers still work, they just do not survive a restart. */
    private void save() {
        if (timers.isEmpty()) { file.delete(); return; }
        File tmp = new File(file.getPath() + ".tmp");
        try {
            JSONArray a = new JSONArray();
            for (Timer t : timers) {
                a.put(new JSONObject().put("id", t.id).put("label", t.label).put("due", t.due)
                        .put("created", t.created).put("clock", t.clock));
            }
            try (FileOutputStream out = new FileOutputStream(tmp)) {
                out.write(new JSONObject().put("timers", a).toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            }
            if (!tmp.renameTo(file)) tmp.delete();
        } catch (Exception e) { tmp.delete(); }
    }
}
