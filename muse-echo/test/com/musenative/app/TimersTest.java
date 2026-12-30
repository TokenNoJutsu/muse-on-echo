package com.musenative.app;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** Run with java -ea; org.json must be on the class path before android.jar. */
public final class TimersTest {
    private static final long S = 1000, MIN = 60 * S, HOUR = 60 * MIN, T0 = 1_798_570_800_000L;

    private static final class FakeClock implements Board.Clock {
        long t = T0;
        public long now() { return t; }
    }

    private static final class Log implements Timers.Listener {
        int changes;
        final List<String> rings = new ArrayList<>();
        public void changed() { changes++; }
        public void ring(Timers.Timer t) { rings.add(t.label); }
    }

    private static File dir;
    private static FakeClock clock;
    private static File file;
    private static Timers timers;
    private static Log log;

    public static void main(String[] args) throws Exception {
        dir = Files.createTempDirectory("timers").toFile();
        try {
            order(); ringAndAutoStop(); twoAtOnce(); manyAtOnce(); cancel(); limits(); labels(); ids();
            persistence(); overdueOnLoad(); restartWhileRinging(); clockNotSetAtStart(); damaged(); unwritable();
            clockBack(); clockBackWhileRinging(); listenerOutsideLock(); threads();
        } finally {
            for (File f : dir.listFiles()) f.delete();
            dir.delete();
        }
        System.out.println("TimersTest: all passed");
    }

    // ---- helpers

    private static int n;
    private static void fresh() { clock = new FakeClock(); file = new File(dir, "timers" + n++ + ".json"); open(); }
    private static void open() { timers = new Timers(file, clock); log = new Log(); timers.listen(log); }
    private static Timers.Timer in(long ms, String label) throws Exception { return timers.set(clock.t + ms, label, false); }
    private static void pass(long ms) { clock.t += ms; timers.tick(); }
    private static String labels(Timers t) {
        StringBuilder b = new StringBuilder();
        for (Timers.Timer x : t.list()) b.append(b.length() == 0 ? "" : ",").append(x.label);
        return b.toString();
    }
    private static void check(boolean ok, String what) {
        if (!ok) throw new AssertionError("FAILED: " + what);
        System.out.println("ok  " + what);
    }
    private static void same(Object got, Object want, String what) {
        if (!want.equals(got)) throw new AssertionError("FAILED: " + what + ": got <" + got + ">, want <" + want + ">");
        System.out.println("ok  " + what);
    }
    private static String refused(long due) {
        try { timers.set(due, "x", false); return ""; } catch (Board.Bad e) { return String.valueOf(e.getMessage()); }
    }
    private static void write(String s) throws Exception { Files.write(file.toPath(), s.getBytes(StandardCharsets.UTF_8)); }
    private static String entry(String id, long due, long created) {
        return "{\"id\":\"" + id + "\",\"label\":\"" + id + "\",\"due\":" + due + ",\"created\":" + created + ",\"clock\":false}";
    }

    // ---- checks

    private static void order() throws Exception {
        fresh();
        in(30 * MIN, "c"); in(10 * MIN, "a"); in(20 * MIN, "b");
        same(labels(timers), "a,b,c", "list is ordered by due time");
        same(log.changes, 3, "each set tells the listener once");
        List<Timers.Timer> copy = timers.list();
        copy.clear();
        same(timers.list().size(), 3, "the list handed out is a copy");
        Timers.Timer a = timers.set(clock.t + HOUR, "wake up", true);
        check(a.clock && !timers.list().get(0).clock, "an alarm is marked as one, a countdown is not");
        check(a.created == clock.t && a.due == clock.t + HOUR && !a.ringing, "a new timer has its times and does not ring");
        for (int i = 0; i < 20; i++) pass(250);
        same(log.changes, 4, "ticks without an event tell nothing");
    }

    private static void ringAndAutoStop() throws Exception {
        fresh();
        in(MIN, "eggs");
        pass(MIN - 1);
        check(log.rings.isEmpty() && timers.ringing() == null, "does not ring one millisecond early");
        pass(1);
        same(log.rings.toString(), "[eggs]", "rings when it is due");
        check(timers.ringing() != null && timers.ringing().ringing && timers.list().get(0).ringing, "the ringing timer is in ringing() and in the list");
        for (int i = 0; i < 1199; i++) pass(250);
        check(timers.ringing() != null && log.rings.size() == 1, "still rings just before 5 minutes, and ring() came only once");
        int before = log.changes;
        pass(250);
        check(timers.ringing() == null && timers.list().isEmpty(), "stops by itself after 5 minutes and is gone");
        same(log.changes, before + 1, "the listener hears about the automatic stop");
        check(!file.exists(), "nothing stays on disk when no timer is left");
    }

    private static void twoAtOnce() throws Exception {
        fresh();
        in(MIN, "first"); in(MIN, "second");
        pass(MIN);
        same(log.rings.toString(), "[first]", "of two due at once only the first rings");
        for (int i = 0; i < 8; i++) pass(250);
        same(log.rings.size(), 1, "the second waits while the first rings");
        timers.stopRinging();
        check(timers.ringing() == null, "stopRinging silences at once");
        same(labels(timers), "second", "the stopped one is gone, the other is kept");
        pass(250);
        same(log.rings.toString(), "[first, second]", "the second rings after the first is stopped");
        timers.stopRinging();
        check(timers.list().isEmpty(), "both are done");
        int before = log.changes;
        timers.stopRinging();
        same(log.changes, before, "stopRinging without a ringing timer does nothing");
    }

    private static void manyAtOnce() throws Exception {
        fresh();
        for (int i = 1; i <= 4; i++) in(MIN, "n" + i);
        pass(MIN);
        for (int i = 0; i < 4 * 5 * 60 * 4; i++) pass(250);
        same(log.rings.toString(), "[n1, n2, n3, n4]", "unattended, each waiting timer still gets its turn, even over 10 minutes late");
        pass(250);
        check(timers.list().isEmpty(), "and then all are gone");
    }

    private static void cancel() throws Exception {
        fresh();
        in(MIN, "a"); String b = in(2 * MIN, "b").id; in(3 * MIN, "c");
        same(timers.cancel("t99"), 0, "cancelling an unknown id cancels nothing");
        same(log.changes, 3, "and tells nothing");
        same(timers.cancel(b), 1, "cancel by id");
        same(labels(timers), "a,c", "only that one is gone");
        same(timers.cancel(" T3 "), 1, "an id in capitals or with spaces still counts");
        pass(MIN);
        check(timers.ringing() != null, "the other one rings");
        same(timers.cancel(timers.ringing().id), 1, "cancel a ringing timer by id");
        check(timers.ringing() == null, "that stops the ringing");
        in(MIN, "d"); in(MIN, "e"); in(HOUR, "f");
        pass(MIN);
        same(timers.cancel(null), 3, "cancel all, a ringing one and a waiting one included");
        int rings = log.rings.size();
        pass(HOUR);
        check(timers.ringing() == null && log.rings.size() == rings, "nothing rings after cancel all");
        same(timers.cancel(null), 0, "cancel all with none left");
    }

    private static void limits() throws Exception {
        fresh();
        for (int i = 0; i < 12; i++) in(HOUR + i, "x" + i);
        check(refused(clock.t + MIN).contains("12"), "a 13th timer is refused with the limit in the message");
        same(timers.list().size(), 12, "12 timers are kept");
        timers.cancel("t1");
        in(MIN, "again");
        same(timers.list().size(), 12, "there is room again after a cancel");
        timers.cancel(null);
        check(!refused(clock.t).isEmpty() && !refused(clock.t - 1).isEmpty() && !refused(Long.MIN_VALUE).isEmpty(), "a time that is not in the future is refused");
        check(!refused(clock.t + 367 * 24 * HOUR).isEmpty() && !refused(Long.MAX_VALUE).isEmpty(), "a time over a year ahead is refused");
        check(timers.list().isEmpty(), "a refused timer is not kept");
    }

    private static void labels() throws Exception {
        fresh();
        same(in(MIN, null).label, "", "no label is an empty label");
        same(in(MIN, "  tea\n\u0000\tand\u001b  cake\u202e ").label, "tea and cake", "control and direction characters are removed");
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 5000; i++) s.append(i == 59 ? "\ud83c\udf5d" : "a");
        String l = in(MIN, s.toString()).label;
        check(l.length() <= Timers.LABEL_CHARS && l.length() >= 59 && !Character.isHighSurrogate(l.charAt(l.length() - 1)), "a long label is cut, never through a character");
    }

    private static void ids() throws Exception {
        fresh();
        same(in(MIN, "").id + in(HOUR, "").id, "t1t2", "ids are t1, t2");
        timers.cancel("t2");
        same(in(HOUR, "").id, "t3", "an id is not used again while a timer is left");
        timers.cancel(null);
        same(in(HOUR, "").id, "t1", "ids start over when none is left");
    }

    private static void persistence() throws Exception {
        fresh();
        in(20 * MIN, "bread \"fresh\" \u00e9"); timers.set(clock.t + 9 * HOUR, "wake up", true);
        Timers.Timer a = timers.list().get(0);
        check(file.exists() && !new File(file.getPath() + ".tmp").exists(), "saved, no temporary file left");
        clock.t += 5 * MIN;
        open();
        same(timers.list().size(), 2, "timers survive a restart");
        Timers.Timer b = timers.list().get(0);
        check(a.id.equals(b.id) && a.label.equals(b.label) && a.due == b.due && a.created == b.created && !b.clock && timers.list().get(1).clock, "with every field unchanged");
        same(in(HOUR, "new").id, "t3", "new ids go on after the loaded ones");
        timers.cancel("t1");
        open();
        same(labels(timers), "new,wake up", "a cancel survives a restart");
        pass(15 * MIN);
        check(log.rings.isEmpty(), "a cancelled timer does not ring after a restart");
    }

    private static void overdueOnLoad() throws Exception {
        fresh();
        in(MIN, "old"); in(5 * MIN, "edge"); in(5 * MIN + 1, "late"); in(HOUR, "later");
        clock.t += 15 * MIN;
        open();
        same(labels(timers), "late,later", "after a restart, timers 10 minutes or more overdue are dropped");
        check(log.rings.isEmpty() && timers.ringing() == null, "nothing rings before the first tick");
        timers.tick();
        same(log.rings.toString(), "[late]", "one overdue by less rings at the first tick");
        clock.t -= 14 * MIN;
        open();
        check(!labels(timers).contains("old"), "a dropped timer does not come back from the file");
    }

    private static void restartWhileRinging() throws Exception {
        fresh();
        in(MIN, "soup");
        pass(MIN);
        clock.t += 30 * S;
        open();
        timers.tick();
        same(log.rings.toString(), "[soup]", "a restart in the middle of ringing rings again");
        timers.stopRinging();
        open();
        timers.tick();
        check(log.rings.isEmpty(), "a stopped timer does not ring after a restart");
    }

    private static void clockNotSetAtStart() throws Exception {
        fresh();
        in(MIN, "stale"); in(2 * HOUR, "soon");
        long real = clock.t + 100 * MIN;
        clock.t = 1_230_768_000_000L;                 // 2009: power cut, no battery
        open();
        pass(250); pass(250);
        check(log.rings.isEmpty() && timers.list().size() == 2, "with the clock not set yet nothing rings and nothing is lost");
        clock.t = real;
        timers.tick();
        check(log.rings.isEmpty() && labels(timers).equals("soon"), "once the clock is set, a timer that is hours late is dropped, not rung");
        pass(20 * MIN);
        same(log.rings.toString(), "[soon]", "and the other one rings at its time");
    }

    private static void damaged() throws Exception {
        StringBuilder deep = new StringBuilder("{\"timers\":");
        for (int i = 0; i < 60000; i++) deep.append('[');
        String[] bad = {"", "{", "null", "[]", "{}", "{\"timers\":5}", "{\"timers\":[1,null,\"x\",[],{}]}", "\u0000\u0001\ufffd", deep.toString()};
        for (String s : bad) {
            fresh();
            write(s);
            open();
            timers.tick();
            if (!timers.list().isEmpty()) throw new AssertionError("FAILED: damaged file " + s.substring(0, Math.min(20, s.length())));
            in(MIN, "works");
            open();
            if (!labels(timers).equals("works")) throw new AssertionError("FAILED: saving over a damaged file");
        }
        check(true, bad.length + " kinds of damaged file all start empty and can be saved over");
        fresh();
        long c = clock.t, d = c + HOUR;
        write("{\"timers\":[" + entry("t2", d, c) + "," + entry("t2", d, c) + "," + entry("x", d, c) + "," + entry("t0", d, c)
                + ",{\"id\":7,\"due\":1,\"created\":0},{\"id\":\"t4\",\"due\":\"soon\",\"created\":0}," + entry("t5", c, d) + "," + entry("t6", Long.MAX_VALUE, c)
                + ",{\"id\":\"t7\",\"label\":[1],\"clock\":\"true\",\"due\":" + (d + 1) + ",\"created\":" + c + "}]}");
        open();
        same(labels(timers), "t2,", "good entries are kept, wrong and double ones are skipped");
        check(!timers.list().get(1).clock && timers.list().get(1).id.equals("t7"), "wrong types of label and clock are read as none");
        StringBuilder many = new StringBuilder("{\"timers\":[");
        for (int i = 1; i <= 50; i++) many.append(i > 1 ? "," : "").append(entry("t" + i, d, c));
        write(many + "]}");
        open();
        same(timers.list().size(), 12, "a file with 50 timers gives 12");
        write(new String(new char[70000]).replace('\0', ' ') + "{\"timers\":[" + entry("t1", d, c) + "]}");
        open();
        check(timers.list().isEmpty(), "a file that is far too large is not read");
    }

    private static void unwritable() throws Exception {
        clock = new FakeClock();
        file = new File(new File(dir, "no such folder"), "timers.json");
        open();
        in(MIN, "x");
        pass(MIN);
        same(log.rings.toString(), "[x]", "timers work when nothing can be saved");
    }

    private static void clockBack() throws Exception {
        fresh();
        in(10 * MIN, "pasta"); timers.set(clock.t + 30 * MIN, "alarm", true);
        long alarm = timers.list().get(1).due;
        pass(4 * MIN);
        int before = log.changes;
        clock.t -= HOUR;
        timers.tick();
        Timers.Timer p = timers.list().get(0);
        same(p.due - clock.t, 6 * MIN, "clock set back an hour: the countdown keeps its remaining time");
        same(p.due - p.created, 10 * MIN, "and its total length");
        same(timers.list().get(1).due, alarm, "an alarm keeps its clock time");
        same(log.changes, before + 1, "the listener hears about the move");
        open();
        same(timers.list().get(0).due - clock.t, 6 * MIN, "the move is saved");
        pass(6 * MIN - 1);
        check(log.rings.isEmpty(), "not early");
        pass(1);
        same(log.rings.toString(), "[pasta]", "the countdown rings after its real time");
        timers.stopRinging();
        pass(alarm - clock.t);
        same(log.rings.toString(), "[pasta, alarm]", "the alarm rings at its clock time");

        fresh();
        timers.set(clock.t + 5 * MIN, "alarm", true); in(10 * MIN, "tea");
        clock.t -= HOUR;
        in(20 * MIN, "new");                          // set() before any tick has seen the jump
        same(labels(timers), "tea,new,alarm", "the order follows the move, a timer set right after the jump is not moved");
        pass(0);
        same(timers.list().get(1).due - clock.t, 20 * MIN, "nor is it moved by the next tick");
    }

    private static void clockBackWhileRinging() throws Exception {
        fresh();
        timers.set(clock.t + MIN, "alarm", true); in(10 * MIN, "tea");
        pass(MIN);
        pass(MIN);
        clock.t -= 3 * HOUR;
        timers.tick();
        check(timers.ringing() != null && log.rings.size() == 1, "clock set back while ringing: goes on ringing");
        pass(4 * MIN - 1);
        check(timers.ringing() != null, "for the rest of the 5 minutes");
        pass(1);
        check(timers.ringing() == null && labels(timers).equals("tea"), "then stops by itself, not hours later");
        pass(4 * MIN);
        same(log.rings.toString(), "[alarm, tea]", "the next one still rings on time");
    }

    private static void listenerOutsideLock() throws Exception {
        fresh();
        final boolean[] free = {true};
        final Timers t = timers;
        t.listen(new Timers.Listener() {
            public void changed() { probe(); }
            public void ring(Timers.Timer x) { probe(); t.stopRinging(); }
            private void probe() {
                if (Thread.holdsLock(t)) free[0] = false;
            }
        });
        in(MIN, "x");
        pass(MIN);
        check(free[0], "listeners are called outside the lock");
        check(t.list().isEmpty(), "a listener may call back, for example stop the ringing");
    }

    private static void threads() throws Exception {
        fresh();
        final Timers t = timers;
        final Throwable[] failed = {null};
        Thread[] all = new Thread[4];
        for (int i = 0; i < all.length; i++) {
            final int me = i;
            all[i] = new Thread(new Runnable() { public void run() {
                try {
                    for (int k = 0; k < 150; k++) {
                        if (me == 0) { t.tick(); t.list(); t.ringing(); }
                        else { Timers.Timer x = t.set(T0 + HOUR + k, "w" + me, false); t.list(); if (t.cancel(x.id) != 1) throw new IllegalStateException("lost " + x.id); }
                    }
                } catch (Throwable e) { failed[0] = e; }
            } });
        }
        for (Thread x : all) x.start();
        for (Thread x : all) x.join();
        if (failed[0] != null) throw new AssertionError("FAILED: threads", failed[0]);
        check(t.list().isEmpty(), "four threads at once: nothing lost, nothing left");
    }
}
