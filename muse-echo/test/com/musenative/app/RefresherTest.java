package com.musenative.app;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** The whole schedule on a fake clock. Run with java -ea; org.json must be on the class path before android.jar. */
public final class RefresherTest {
    private static final long S = 1000, MIN = 60 * S, HOUR = 60 * MIN, TICK = 5 * S;
    private static final ZoneId ZONE = ZoneId.of("America/New_York");

    private static final class FakeClock implements Board.Clock {
        volatile long t;
        public long now() { return t; }
    }

    private static final class Phone implements Refresher.Port {
        volatile boolean ready = true;
        volatile int status = 200;
        Runnable during;                                  // what happens while say() blocks
        final List<String> asks = new ArrayList<>(), taps = new ArrayList<>();
        final List<Long> askTimes = new ArrayList<>(), tapTimes = new ArrayList<>();
        public boolean ready() { return ready; }
        public int say(String text) {
            boolean ask = text.contains("dashboard.refreshed");
            (ask ? asks : taps).add(text); (ask ? askTimes : tapTimes).add(clock.t);
            Runnable d = during;
            if (d != null) d.run();
            return status;
        }
    }

    private static File dir;
    private static int files;
    private static FakeClock clock;
    private static File boardFile, state;
    private static Board board;
    private static Phone phone;
    private static Refresher r;

    /** A new Echo with nothing on it, at this local time. */
    private static void fresh(String local) throws Exception {
        clock = new FakeClock(); clock.t = at(local);
        files++;
        boardFile = new File(dir, "board" + files + ".json"); state = new File(dir, "refresher" + files + ".json");
        phone = new Phone();
        restart();
    }
    private static void restart() {
        board = new Board(boardFile, ZONE, clock);
        r = new Refresher(board, phone, clock, ZONE, state);
    }
    private static long at(String local) { return LocalDateTime.parse(local).atZone(ZONE).toInstant().toEpochMilli(); }
    private static String local(long t) { return Instant.ofEpochMilli(t).atZone(ZONE).toLocalDateTime().toString(); }

    /** Ticks every 5 s for this long. */
    private static void run(long ms) { for (long end = clock.t + ms; clock.t < end; ) { clock.t += TICK; r.tick(); } }
    private static void answer() throws Exception { board.refreshed(new JSONObject()); }
    /** The Muse answers after a while: that long later the board is refreshed. */
    private static void runAnswered(long ms, long delay) throws Exception {
        for (long end = clock.t + ms; clock.t < end; ) {
            clock.t += TICK; r.tick();
            if (r.status() == 1 && clock.t - phone.askTimes.get(phone.askTimes.size() - 1) >= delay) answer();
        }
    }
    private static int asked() { return phone.asks.size(); }
    private static void askedAt(int n, long from, long to) {
        assert asked() > n : "ask " + n + " never came, now " + local(clock.t);
        long t = phone.askTimes.get(n);
        assert t >= from && t <= to : "ask " + n + " at " + local(t) + ", expected " + local(from) + " to " + local(to);
    }

    private static void meds(boolean a, boolean b) throws Exception {
        board.checklist(new JSONObject().put("id", "meds").put("title", "Medicine").put("items", new JSONArray()
            .put(new JSONObject().put("id", "a").put("text", "Pill A").put("done", a))
            .put(new JSONObject().put("id", "b").put("text", "Pill B").put("done", b))));
    }
    private static int waiting(String item) {
        for (Board.Item i : board.snapshot().cards.get(0).items) if (i.id.equals(item)) return i.waiting;
        throw new AssertionError("no item " + item);
    }
    /** What the screen does when an item is touched. */
    private static void touch(String item) { if (board.tap("meds", item)) r.sendTap("meds", item); }
    private static void tapsReady(String local) throws Exception { fresh(local); meds(false, false); answer(); r.tick(); assert asked() == 0; }

    private static void passed(String what) { System.out.println("ok  " + what); }

    public static void main(String[] args) throws Exception {
        boolean on = false;
        assert on = true;
        if (!on) { System.out.println("run with java -ea"); System.exit(2); }
        dir = Files.createTempDirectory("refresher").toFile();
        try {
            firstAsk(); request(); recentData(); hourly(); wholeDays(); newDay(); summerTime();
            backOff(); unanswered(); answers(); status();
            askNow(); askNowAway(); afterCall(); callsClose(); callMeetsHourly();
            restarts(); crashWhileAsking(); damagedState(); nightStart(); clockSetBack(); cleared();
            tapSent(); tapCancelled(); tapFails(); tapOnce(); tapUndone(); tapWithoutLink(); tapOvertaken(); tapsInARow(); tapsBeforeAsk(); threads();
        } catch (Throwable t) {
            System.out.println("FAILED"); t.printStackTrace(System.out);
            System.exit(1);
        } finally {
            File[] all = dir.listFiles();
            if (all != null) for (File f : all) { assert !f.getName().endsWith(".tmp") : f; f.delete(); }
            dir.delete();
        }
        System.out.println("RefresherTest: all passed");
        System.exit(0);
    }

    // ---- when to ask -----------------------------------------------------------------------

    private static void firstAsk() throws Exception {
        fresh("2026-12-29T10:00:00");
        phone.ready = false;
        run(10 * MIN);
        assert asked() == 0 && r.status() == 0;
        phone.ready = true;
        r.tick();
        assert asked() == 1;
        run(3 * MIN);
        assert asked() == 1;
        passed("first ask as soon as the link is ready, once");
    }

    private static void request() throws Exception {
        fresh("2026-12-29T10:00:00");
        r.tick();
        String t = phone.asks.get(0);
        for (String s : new String[] { "Automatic message", "Tuesday 2026-12-29 10:00", "America/New_York", "from 2026-12-29 up to and including 2027-01-04", "read-only",
                "dashboard.calendar", "dashboard.checklist", "medicine", "dashboard.card", "up to 3", "dashboard.refreshed", "Never invent", "one short line" }) assert t.contains(s) : s;
        assert !t.contains("{") && !t.contains("}") : "a placeholder is left";
        assert t.length() < 2000 : t.length();
        passed("the request: today's date, the week, the timezone, read-only, the commands (" + t.length() + " characters)");
    }

    private static void recentData() throws Exception {
        fresh("2026-12-29T10:00:00");
        answer();
        clock.t += 30 * MIN;
        restart();
        long t = clock.t;
        run(2 * HOUR);
        askedAt(0, t + 30 * MIN, t + 30 * MIN + TICK);
        passed("a start with data newer than 60 minutes waits until they are over");
    }

    private static void hourly() throws Exception {
        fresh("2026-12-29T10:00:00");
        r.tick();
        clock.t += MIN; answer();
        long t = clock.t;
        run(60 * MIN - TICK);
        assert asked() == 1;
        run(2 * TICK);
        askedAt(1, t + HOUR, t + HOUR + TICK);
        passed("asks again 60 minutes after the last refresh");
    }

    private static void wholeDays() throws Exception {
        fresh("2026-12-29T10:00:00");
        runAnswered(72 * HOUR, 90 * S);
        int mornings = 0, n = asked();
        for (int i = 0; i < n; i++) {
            LocalDateTime d = LocalDateTime.parse(local(phone.askTimes.get(i)));
            int m = d.getHour() * 60 + d.getMinute();
            assert m >= 5 * 60 + 45 && m < 23 * 60 : "asked at " + d;
            if (m == 5 * 60 + 45) { mornings++; assert d.getSecond() < 5 : d; }
            if (i > 0) assert phone.askTimes.get(i) - phone.askTimes.get(i - 1) >= HOUR : d;
        }
        assert mornings == 3 : mornings;
        assert n >= 13 + 17 + 17 + 4 && n <= 13 + 18 + 18 + 5 : n;
        passed("three days: from 05:45 to 23:00 every hour, nothing at night (" + n + " asks)");
    }

    private static void newDay() throws Exception {
        fresh("2026-12-30T05:25:00");
        answer();                                                              // fresh, but from before the morning
        run(20 * MIN - TICK);
        assert asked() == 0;
        run(2 * TICK);
        askedAt(0, at("2026-12-30T05:45:00"), at("2026-12-30T05:45:05"));
        answer();
        run(59 * MIN);
        assert asked() == 1 : "once a morning";
        passed("the first tick from 05:45 on asks, even with recent data, once");
        fresh("2026-12-29T22:30:00");
        answer();
        phone.ready = false;
        run(9 * HOUR);
        assert asked() == 0;
        phone.ready = true;
        run(TICK);
        askedAt(0, at("2026-12-30T07:30:00"), at("2026-12-30T07:30:05"));
        fresh("2026-12-30T05:44:58");
        r.tick();                                                              // the first ask of a new Echo, just before the morning
        clock.t += 30 * S; r.tick();
        assert asked() == 1 : "not while one is out";
        clock.t += 30 * S; answer(); r.tick();
        assert asked() == 1 : "its answer is from this morning";
        passed("the morning ask waits for the link, and is not made on top of one under way");
    }

    private static void summerTime() throws Exception {
        fresh("2027-03-13T22:30:00");
        answer();
        runAnswered(10 * HOUR, MIN);
        askedAt(0, at("2027-03-14T05:45:00"), at("2027-03-14T05:45:05"));
        fresh("2027-11-06T22:30:00");
        answer();
        runAnswered(10 * HOUR, MIN);
        askedAt(0, at("2027-11-07T05:45:00"), at("2027-11-07T05:45:05"));
        passed("05:45 by the wall clock on the days the clocks change");
    }

    // ---- failures --------------------------------------------------------------------------

    private static void backOff() throws Exception {
        for (int status : new int[] { 503, -1, -2, 0, 302, 404 }) {
            fresh("2026-12-29T10:00:00");
            phone.status = status;
            r.tick();
            assert r.status() == 2;
            long t = clock.t;
            run(55 * MIN);
            long[] gaps = { 1, 2, 5, 15, 15, 15 };
            for (int i = 0; i < gaps.length; i++) { t += gaps[i] * MIN; askedAt(i + 1, t, t + TICK); t = phone.askTimes.get(i + 1); }
            assert asked() == 7 : asked();
        }
        phone.status = 200;
        run(15 * MIN);
        int n = asked();
        assert n == 8 && r.status() == 1;
        answer();
        assert r.status() == 0;
        phone.status = 500;
        run(HOUR + TICK);
        assert asked() == n + 1 && r.status() == 2;
        run(MIN + TICK);
        assert asked() == n + 2 : "after a success it starts at 1 minute again";
        passed("refused or not sent: again after 1, 2, 5, 15, 15 minutes, from 1 again after a success");
        fresh("2026-12-29T10:00:00");
        phone.during = () -> { throw new IllegalStateException(); };
        r.tick();
        assert r.status() == 2;
        phone.during = null;
        run(MIN + TICK);
        assert asked() == 2 && r.status() == 1;
        passed("a port that throws counts as a failure");
    }

    private static void unanswered() throws Exception {
        fresh("2026-12-29T10:00:00");
        r.tick();
        long t = clock.t;
        run(4 * MIN - TICK);
        assert r.status() == 1 && asked() == 1;
        clock.t = t + 4 * MIN;
        assert r.status() == 2 : "true without a tick too";
        r.tick();
        assert r.status() == 2 && asked() == 1;
        long[] gaps = { 1, 2, 5, 15, 15 };
        run(HOUR + 10 * MIN);
        t = phone.askTimes.get(0);
        for (int i = 0; i < gaps.length; i++) { t += (4 + gaps[i]) * MIN; askedAt(i + 1, t, t + 2 * TICK); t = phone.askTimes.get(i + 1); }
        passed("not answered within 4 minutes: failed, the same back-off counted from then");
    }

    private static void answers() throws Exception {
        fresh("2026-12-29T10:00:00");
        r.tick();
        run(4 * MIN + 30 * S);
        assert r.status() == 2;
        answer();
        assert r.status() == 0;
        long t = clock.t;
        run(59 * MIN);
        assert asked() == 1 : "a late answer still counts";
        run(MIN + TICK);
        askedAt(1, t + HOUR, t + HOUR + TICK);
        meds(true, false);
        r.tick();
        assert r.status() == 1 : "only dashboard.refreshed ends it";
        passed("a late answer counts, a list alone does not");
        fresh("2026-12-29T10:00:00");
        phone.status = -2;                                                     // the answer to the post was lost, but it had arrived
        phone.during = () -> { clock.t += 20 * S; try { answer(); } catch (Exception e) { throw new AssertionError(e); } clock.t += 40 * S; };
        r.tick();
        assert r.status() == 0;
        run(30 * MIN);
        assert asked() == 1;
        passed("answered while the post still blocks, even if the post itself then fails");
    }

    private static void status() throws Exception {
        fresh("2026-12-29T10:00:00");
        assert r.status() == 0;
        int[] seen = { -1 };
        phone.during = () -> seen[0] = r.status();
        r.tick();
        assert seen[0] == 1 && r.status() == 1;
        clock.t += MIN; answer();
        assert r.status() == 0;
        passed("status: 0, 1 from the moment of asking, 0 once answered");
    }

    // ---- the owner -------------------------------------------------------------------------

    private static void askNow() throws Exception {
        fresh("2026-12-29T10:00:00");
        answer();
        run(MIN);
        assert asked() == 0;
        r.askNow(); r.askNow(); r.askNow();
        assert r.status() == 1 : "the tap shows at once";
        r.tick();
        assert asked() == 1;
        r.askNow(); r.tick(); clock.t += 25 * S; r.askNow(); r.tick();
        assert asked() == 1;
        clock.t += TICK; r.askNow(); r.tick();
        assert asked() == 2 : "again after 30 s, even unanswered";
        for (int i = 0; i < 24; i++) { r.askNow(); run(TICK); }
        assert asked() == 5 : asked();
        for (int i = 1; i < 5; i++) assert phone.askTimes.get(i) - phone.askTimes.get(i - 1) >= 30 * S;
        passed("refresh tapped: at once, at most one per 30 seconds");
        fresh("2026-12-29T10:00:00");
        r.tick(); clock.t += 10 * S; r.askNow(); r.tick();
        assert asked() == 1 : "one went out 10 s ago";
        fresh("2026-12-30T02:00:00");
        answer(); clock.t += MIN; r.askNow(); r.tick();
        assert asked() == 1;
        fresh("2026-12-29T10:00:00");
        phone.status = 500;
        run(3 * MIN + 2 * TICK);
        assert asked() == 3;                                                   // the next would be in 5 minutes
        clock.t += 30 * S; r.askNow(); r.tick();
        assert asked() == 4;
        assert r.status() == 2;
        clock.t += 8 * S; r.askNow();
        assert r.status() == 1 : "after a failure the owner need not wait";
        r.tick();
        assert asked() == 5 && r.status() == 2;
        phone.status = 200;
        r.askNow(); r.tick(); clock.t += 8 * S; r.askNow(); r.tick();
        assert asked() == 6 && r.status() == 1 : "one is on its way";
        passed("refresh tapped: not on top of a schedule's ask, but at night and during a back-off");
    }

    private static void askNowAway() throws Exception {
        fresh("2026-12-29T10:00:00");
        answer();
        phone.ready = false;
        clock.t += MIN; r.askNow(); r.tick();
        assert r.status() == 1;
        run(30 * S);
        assert r.status() == 2 : "the link is away";
        run(5 * MIN);
        phone.ready = true;
        run(TICK);
        assert asked() == 1 && r.status() == 1;
        answer();
        run(50 * MIN);
        assert asked() == 1 && r.status() == 0;
        passed("refresh tapped without a link: shown as failed after 30 seconds, sent once when it is back");
    }

    private static void afterCall() throws Exception {
        fresh("2026-12-29T10:00:00");
        answer();
        clock.t += 5 * MIN;
        long t = clock.t;
        r.afterCall();
        run(15 * S);
        assert asked() == 0;
        run(10 * S);
        askedAt(0, t + 20 * S, t + 25 * S);
        clock.t += 30 * S; answer();
        run(50 * MIN);
        assert asked() == 1;
        fresh("2026-12-30T01:00:00");
        answer(); clock.t += MIN; r.afterCall(); run(MIN);
        assert asked() == 1 : "at night too: the owner is awake";
        passed("after a call: one ask 20 seconds later");
    }

    private static void callsClose() throws Exception {
        fresh("2026-12-29T10:00:00");
        answer();
        clock.t += 5 * MIN;
        for (int i = 0; i < 30; i++) { r.afterCall(); runAnswered(MIN, 10 * S); }
        assert asked() >= 3 && asked() <= 4 : asked();
        for (int i = 1; i < asked(); i++) assert phone.askTimes.get(i) - phone.askTimes.get(i - 1) >= 10 * MIN;
        int n = asked();
        runAnswered(15 * MIN, 10 * S);
        assert asked() == n + 1 : "the last call is not forgotten";
        runAnswered(30 * MIN, 10 * S);
        assert asked() == n + 1;
        passed("calls close together: at most one ask per 10 minutes, the last one still leads to one");
        fresh("2026-12-29T10:00:00");
        r.tick();                                                              // asked, not answered yet
        clock.t += 10 * S; r.afterCall();
        run(MIN);
        assert asked() == 1;
        answer();
        run(TICK);
        assert asked() == 2 : "the first may have been read before the call changed something";
        passed("a call during an open ask: asked once more after its answer");
    }

    private static void callMeetsHourly() throws Exception {
        fresh("2026-12-29T10:00:00");
        answer();
        clock.t += 59 * MIN;
        phone.ready = false;                                                   // a call is on while the hour ends
        run(3 * MIN);
        phone.ready = true; r.afterCall();
        long t = clock.t;
        r.tick(); run(15 * S);
        assert asked() == 0;
        run(10 * S);
        askedAt(0, t + 20 * S, t + 25 * S);
        answer();
        run(20 * MIN);
        assert asked() == 1 : "one ask serves both";
        passed("the hour ends during a call: one ask, 20 seconds after it");
    }

    // ---- restarts, clocks, unpairing ----------------------------------------------------------

    private static void restarts() throws Exception {
        fresh("2026-12-29T10:00:00");
        for (int i = 0; i < 30; i++) { restart(); r.tick(); clock.t += 5 * S; }
        assert asked() == 1 : "an app that keeps restarting asked " + asked() + " times";
        fresh("2026-12-29T10:00:00");
        phone.status = 500;
        for (int i = 0; i < 12 * 60; i++) { restart(); r.tick(); clock.t += 5 * S; }
        assert asked() == 7 : asked();                                          // 0, 1, 3, 8, 23, 38, 53 minutes
        assert r.status() == 2;
        passed("restarts keep the last ask and the back-off");
        fresh("2026-12-29T10:00:00");
        r.tick(); clock.t += MIN; restart();
        assert r.status() == 1;
        answer();
        assert r.status() == 0;
        fresh("2026-12-29T10:00:00");
        answer(); clock.t += MIN; r.afterCall(); run(30 * S); answer();
        restart(); r.afterCall(); run(5 * MIN);
        assert asked() == 1 : "the 10 minutes between calls survive too";
        passed("a restart in between still sees the answer");
    }

    private static void crashWhileAsking() throws Exception {
        fresh("2026-12-29T10:00:00");
        phone.during = () -> { throw new OutOfMemoryError("test"); };
        try { r.tick(); assert false; } catch (OutOfMemoryError e) { }
        phone.during = null;
        restart();
        run(3 * MIN);
        assert asked() == 1;
        run(2 * MIN + 2 * TICK);
        assert asked() == 2;
        passed("the app dies while asking: not asked again before the 4 minutes and the back-off are over");
    }

    private static void damagedState() throws Exception {
        for (String s : new String[] { "", "{", "[]", "nonsense", "{\"state\":\"x\",\"fails\":-5,\"asked\":\"y\",\"retry\":null,\"reached\":1}", "{\"state\":99,\"fails\":1e30,\"asked\":-1}",
                "{\"state\":2,\"fails\":2147483647,\"asked\":9223372036854775807,\"retry\":9223372036854775807,\"call\":9223372036854775807}", new String(new char[9000]).replace('\0', '[') }) {
            fresh("2026-12-29T10:00:00");
            Files.write(state.toPath(), s.getBytes(StandardCharsets.UTF_8));
            restart();
            run(20 * MIN);
            assert asked() >= 1 && asked() <= 5 : s + " -> " + asked();
            answer();
            r.afterCall(); run(11 * MIN);
            assert asked() >= 2 && r.status() == 1 | r.status() == 2 : s;
        }
        fresh("2026-12-29T10:00:00");
        state = new File(new File(dir, "missing"), "x.json");
        restart(); r.tick();
        assert asked() == 1;
        passed("a damaged state file or a full disk does not stop the schedule");
    }

    private static void nightStart() throws Exception {
        fresh("2026-12-30T01:00:00");
        phone.status = -1;
        run(9 * MIN);
        assert asked() == 4 : asked();                                          // nothing reached the Muse, so trying is free
        phone.status = 200;
        run(20 * MIN);
        assert asked() == 5;
        answer();
        run(4 * HOUR);
        assert asked() == 5 : "then quiet until the morning";
        passed("a start at night: asks until it gets through, then quiet");
        fresh("2026-12-29T22:00:00");
        answer();
        clock.t = at("2026-12-30T01:00:00");
        restart();
        run(4 * HOUR + 30 * MIN);
        assert asked() == 1 : asked() + " asks at night for a Muse that does not answer";
        run(30 * MIN);
        assert asked() > 1;
        fresh("2026-12-30T01:00:00");
        run(4 * HOUR + 30 * MIN);
        assert asked() == 5 : asked();                                          // an empty screen: once an hour
        passed("not answered at night: no more until the morning, hourly while the screen is empty");
    }

    private static void clockSetBack() throws Exception {
        fresh("2026-12-29T18:00:00");
        r.tick(); answer(); clock.t += MIN; r.tick();
        clock.t -= 6 * HOUR;                                                    // the network corrects the clock
        run(MIN);
        assert asked() == 2 && r.status() == 1 : "what is shown is from a time that has not come yet";
        answer();
        assert r.status() == 0;
        run(59 * MIN);
        assert asked() == 2;
        run(2 * MIN);
        assert asked() == 3;
        fresh("2026-12-29T18:00:00");
        r.tick(); clock.t -= 6 * HOUR; run(MIN);
        assert r.status() == 1 && asked() == 1;
        answer();
        assert r.status() == 0 : "an answer that seems older than the ask";
        fresh("2026-12-29T18:00:00");
        r.tick(); clock.t -= 6 * HOUR; run(5 * MIN + 2 * TICK);
        assert asked() == 2 : "the 4 minutes end all the same";
        fresh("2026-12-29T18:00:00");
        phone.during = () -> clock.t -= 2 * S;
        r.tick(); phone.during = null; run(MIN);
        assert asked() == 1 && r.status() == 1 : "a small correction right after asking";
        passed("a clock that is set back neither stops the schedule nor starts a storm");
    }

    private static void cleared() throws Exception {
        fresh("2026-12-29T23:30:00");
        r.tick(); clock.t += MIN; answer(); run(MIN);
        assert asked() == 1;
        board.clear(); phone.ready = false;                                    // unpaired
        run(2 * MIN);
        assert asked() == 1 && r.status() == 0;
        phone.ready = true;                                                    // paired with another Muse
        run(TICK);
        assert asked() == 2;
        passed("unpaired and paired again: asks at once, at night too");
    }

    // ---- taps --------------------------------------------------------------------------------

    private static void tapSent() throws Exception {
        tapsReady("2026-12-29T10:00:00");
        long t = clock.t;
        touch("a");
        assert waiting("a") == 1;
        r.tick(); clock.t = t + 3999; r.tick();
        assert phone.taps.isEmpty();
        clock.t = t + 4000; r.tick();
        assert phone.taps.size() == 1 && phone.taps.get(0).contains("Pill A") && waiting("a") == 1;
        run(MIN);
        meds(true, false);
        run(10 * MIN);
        assert phone.taps.size() == 1 && waiting("a") == 0;
        passed("a tap is sent 4 seconds later, once");
        tapsReady("2026-12-29T10:00:00");
        touch("b"); clock.t += S; touch("a");
        run(10 * S);
        assert phone.taps.size() == 2 && phone.taps.get(0).contains("Pill B") && phone.taps.get(1).contains("Pill A");
        passed("two taps: two messages, in order");
    }

    private static void tapCancelled() throws Exception {
        tapsReady("2026-12-29T10:00:00");
        touch("a"); clock.t += 3 * S; touch("a");
        assert waiting("a") == 0;
        run(10 * MIN);
        assert phone.taps.isEmpty();
        passed("taken back within 4 seconds: nothing is sent");
        touch("a"); clock.t += S; touch("a"); clock.t += S; touch("a");
        long t = clock.t;
        clock.t = t + 3 * S; r.tick();
        assert phone.taps.isEmpty() : "4 seconds from the last tap";
        clock.t = t + 4 * S; r.tick();
        run(10 * MIN);
        assert phone.taps.size() == 1;
        passed("tapped, taken back, tapped again: sent once");
        tapsReady("2026-12-29T10:00:00");
        touch("a"); clock.t += 2 * S; meds(true, false);
        run(MIN);
        assert phone.taps.isEmpty();
        passed("the Muse sends a new list within the 4 seconds: nothing is sent");
    }

    private static void tapFails() throws Exception {
        for (int status : new int[] { 500, -1, -2 }) {
            tapsReady("2026-12-29T10:00:00");
            phone.status = status;
            touch("a");
            run(5 * S);
            assert phone.taps.size() == 1 && waiting("a") == 2;
            phone.status = 200;
            run(10 * MIN);
            assert phone.taps.size() == 1 : "not tried again by itself";
            touch("a");
            assert waiting("a") == 1;
            run(5 * S);
            assert phone.taps.size() == 2 && waiting("a") == 1 : "but when the owner taps again";
        }
        tapsReady("2026-12-29T10:00:00");
        phone.during = () -> { throw new IllegalStateException(); };
        touch("a"); touch("b"); run(5 * S);
        assert phone.taps.size() == 2 && waiting("a") == 2 && waiting("b") == 2;
        passed("a failed tap is marked as failed and not repeated by itself");
    }

    private static void tapOnce() throws Exception {
        tapsReady("2026-12-29T10:00:00");
        phone.during = () -> { throw new OutOfMemoryError("test"); };
        touch("a"); clock.t += 5 * S;
        try { r.tick(); assert false; } catch (OutOfMemoryError e) { }
        phone.during = null;
        run(5 * MIN);
        assert phone.taps.size() == 1;
        tapsReady("2026-12-29T10:00:00");
        touch("a"); r.sendTap("meds", "a"); r.sendTap("meds", "a");
        run(5 * MIN);
        assert phone.taps.size() == 1;
        assert waiting("a") == 2 : "never confirmed";
        r.sendTap("meds", "a"); r.sendTap("nothing", "here"); r.sendTap("meds", "zzz");
        run(MIN);
        assert phone.taps.size() == 1;
        passed("no tap goes twice: not after a crash in the middle, not when queued twice, not when expired or unknown");
    }

    private static void tapUndone() throws Exception {
        tapsReady("2026-12-29T10:00:00");
        touch("a"); run(5 * S);
        assert phone.taps.size() == 1;
        touch("a"); run(5 * S);
        assert phone.taps.size() == 2 && phone.taps.get(0).contains(" DONE for") && phone.taps.get(1).contains("NOT DONE for") : "the Muse has to hear the opposite";
        passed("taken back after it was sent: the opposite is sent");
    }

    private static void tapWithoutLink() throws Exception {
        tapsReady("2026-12-29T10:00:00");
        phone.ready = false;
        touch("a"); run(30 * S);
        assert phone.taps.isEmpty() && waiting("a") == 1;
        phone.ready = true; run(5 * S);
        assert phone.taps.size() == 1 && waiting("a") == 1;
        phone.ready = false;
        touch("b"); run(55 * S);
        assert waiting("b") == 1;
        run(5 * S);
        assert waiting("b") == 2;
        phone.ready = true; run(5 * MIN);
        assert phone.taps.size() == 1;
        passed("a tap without a link: sent when it returns within a minute, else marked as failed and not sent later");
    }

    private static void tapOvertaken() throws Exception {
        tapsReady("2026-12-29T10:00:00");
        phone.status = -2;
        phone.during = () -> { phone.during = null; clock.t += S; touch("a"); };  // taken back while the first message is on its way
        touch("a"); clock.t += 4 * S; r.tick();
        assert phone.taps.size() == 1 && waiting("a") == 1 : "the newer tap still has its turn";
        phone.status = 200;
        run(5 * S);
        assert phone.taps.size() == 2 && phone.taps.get(1).contains("NOT DONE for") && waiting("a") == 1;
        passed("a failure does not spoil a newer tap on the same item");
    }

    /** Two pills a few seconds apart, and the Muse answers each message with the whole list as its record then stands. */
    private static void tapsInARow() throws Exception {
        for (int gap = 1; gap <= 20; gap++) for (int delay = 1; delay <= 20; delay++) {
            tapsReady("2026-12-29T10:00:00");
            boolean a = false, b = false;
            for (int s = 0; s < 60; s++) {
                if (s == 0) touch("a");
                if (s == gap) touch("b");
                clock.t += S;
                if (s % 5 == 4) r.tick();
                for (int i = 0; i < phone.taps.size(); i++) if (clock.t == phone.tapTimes.get(i) + delay * S) {
                    assert phone.taps.get(i).contains(" DONE for") : phone.taps.get(i);
                    if (phone.taps.get(i).contains("Pill A")) a = true; else b = true;
                    meds(a, b);
                }
            }
            assert phone.taps.size() == 2 && a && b : "a tap got lost: gap " + gap + ", delay " + delay + ", sent " + phone.taps.size();
        }
        passed("two pills tapped one after the other are both told, whenever the answer to the first comes");
    }

    private static void tapsBeforeAsk() throws Exception {
        tapsReady("2026-12-29T10:00:00");
        clock.t += HOUR - 4 * S;
        touch("a"); clock.t += 4 * S;
        List<String> order = new ArrayList<>();
        phone.during = () -> order.add(phone.asks.size() + "/" + phone.taps.size());
        r.tick();
        assert order.toString().equals("[0/1, 1/1]") : order;
        passed("a tap goes before a refresh that is due at the same time");
    }

    private static void threads() throws Exception {
        tapsReady("2026-12-29T10:00:00");
        clock.t += HOUR;
        CountDownLatch in = new CountDownLatch(1), go = new CountDownLatch(1);
        phone.during = () -> { in.countDown(); try { go.await(10, TimeUnit.SECONDS); } catch (InterruptedException e) { throw new AssertionError(e); } };
        Thread t = new Thread(() -> r.tick());
        t.start();
        assert in.await(5, TimeUnit.SECONDS);
        long n = System.nanoTime();
        assert r.status() == 1;
        touch("a"); r.askNow(); r.afterCall();
        assert System.nanoTime() - n < 2_000_000_000L : "the screen had to wait for the network";
        phone.during = null; go.countDown(); t.join(5000);
        assert asked() == 1 && phone.taps.isEmpty();
        run(5 * S);
        assert phone.taps.size() == 1;
        passed("nothing the screen calls waits while a message is being sent");
    }
}
