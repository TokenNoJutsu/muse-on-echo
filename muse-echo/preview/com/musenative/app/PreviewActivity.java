package com.musenative.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.view.WindowManager;
import java.io.File;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * The dashboard with made-up data, for looking at the design and for touch tests. Only in builds made with PREVIEW=1;
 * talks to nothing. Taps work: a pretended Muse confirms them after a few seconds.
 *
 * adb shell am start -n com.musenative.app/.PreviewActivity --es at 08:10 --es what day [--es code 2] [--ei page 1] [--es say "..."]
 * what: day, done, cards, two, many, tap, unsaved, hard, stale, yesterday, unset, empty, timer, timers, alarm, ring, night,
 *       listen, think, wake, talk, long, panel, panelcall, volume, mic, link, pair, refused, notice, lists, dose, undo, lost
 */
public class PreviewActivity extends Activity implements DashView.Listener {
    private final Handler ui = new Handler();
    private DashView v; private Board board; private Timers timers; private AudioIo audio; private long shift, clk; private boolean still; private JSONObject meds; private int run;

    @Override protected void onCreate(Bundle b) { super.onCreate(b); Core.get(this); show(getIntent()); }       // Core: it keeps the Wi-Fi alive
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); show(i); }
    private static JSONObject ev(String t, String s, String e, String p) throws Exception { return new JSONObject().put("title", t).put("start", s).put("end", e).put("place", p); }
    private static JSONObject it(String id, String text, String detail, boolean done, String time) throws Exception { return new JSONObject().put("id", id).put("text", text).put("detail", detail).put("done", done).put("time", time); }
    private long now() { return clk != 0 ? clk : System.currentTimeMillis() + shift; }

    private void show(Intent i) {
        ui.removeCallbacksAndMessages(null); final int mine = ++run;
        ui.postDelayed(new Runnable() { public void run() { finish(); } }, 600000);      // never left standing with made-up data
        try {
            ZoneId zone = ZoneId.systemDefault(); LocalDate day = LocalDate.now(zone); String at = i.getStringExtra("at"); LocalTime lt = LocalTime.parse(at == null ? "10:08" : at);
            shift = day.atTime(lt).atZone(zone).toInstant().toEpochMilli() - System.currentTimeMillis(); clk = 0;
            File f = new File(getCacheDir(), "preview.json"); f.delete(); Board.Clock clock = new Board.Clock() { public long now() { return PreviewActivity.this.now(); } };
            board = new Board(f, zone, clock); timers = new Timers(new File(getCacheDir(), "t.json"), clock); timers.cancel(null); audio = new AudioIo();
            String what = i.getStringExtra("what"); if (what == null) what = "day";
            boolean am = lt.getHour() >= 9 || what.equals("done"), pm = what.equals("done") && lt.getHour() > 20; String d = day + "T", n = day.plusDays(1) + "T";
            meds = new JSONObject().put("id", "meds").put("title", "Meds").put("items", new JSONArray().put(it("am", "Morning meds", "", am, "08:00").put("done_at", am ? d + "08:04" : null)).put(it("pm", "Evening meds", "", pm, "20:00").put("done_at", pm ? d + "20:02" : null)));
            if (what.equals("two") || what.equals("many")) { meds.put("title", "Morning medication").put("items", new JSONArray().put(it("a", "Example tablet A", "", false, "08:00")).put(it("b", "Example tablet with a long name", "a longer note, to see how the row breaks it", false, "08:00")));
                if (what.equals("many")) for (int k = 0; k < 4; k++) meds.getJSONArray("items").put(it("x" + k, "Example capsule " + (k + 1), "1", false, "08:00")); }
            if (Arrays.asList("hard", "stale", "yesterday", "unset").contains(what)) hard(what, day);
            else if (!what.equals("empty")) {
                board.calendar(new JSONObject().put("events", new JSONArray().put(ev("Standup", d + "09:30", d + "09:45", "")).put(ev("Dentist, Dr. Elliott", d + "10:30", d + "11:15", "114 Main Street"))
                    .put(ev("Quarterly planning with the operations and finance teams", d + "14:00", d + "15:30", "Room 4")).put(ev("Dinner with Sam", d + "18:30", d + "20:00", "")).put(ev("Pick up the car", n + "08:15", n + "08:45", "")).put(new JSONObject().put("title", "Trash day").put("start", day.plusDays(1).toString()).put("all_day", true))
                    .put(ev("Haircut", day.plusDays(3) + "T16:00", day.plusDays(3) + "T16:45", ""))));
                board.checklist(meds);
                if (what.equals("cards")) { board.card(new JSONObject().put("id", "shop").put("title", "Groceries").put("text", "Milk, eggs, bread, coffee")); board.card(new JSONObject().put("id", "trip").put("title", "Portland").put("text", "In 12 days. Hotel booked, flights still open.")); }
                if (what.equals("lists")) { meds.put("title", "My meds"); board.checklist(meds); board.checklist(new JSONObject().put("id", "dog").put("title", "Biscuit\u2019s meds").put("items", new JSONArray().put(it("am", "Morning meds", "", false, "08:00")))); }
                if (what.equals("dose")) { meds.getJSONArray("items").put(it("long", "Example tablet with a very long description, only here to see how the screen breaks a text that does not fit on one line, or on two, or even on three: 1 tablet", "", false, "08:00")); board.checklist(meds); board.card(new JSONObject().put("id", "shop").put("title", "Groceries").put("text", "Milk\nEggs\nBread\nCoffee\nApples\nRice\nButter\nOnions\nPasta\nTomatoes\nTea\nPaper towels\nSoap")); }
                board.refreshed(new JSONObject());
                if (what.equals("undo")) { board.tap("meds", "am"); board.tapMessage("meds", "am"); board.tapFailed("meds", "am"); }      // at 10:08 the morning meds are recorded
                if (what.equals("lost")) for (String k : new String[] { "am", "pm" }) { board.tap("meds", k); board.tapMessage("meds", k); board.tapFailed("meds", k); }
                if (what.equals("tap")) board.tap("meds", am ? "pm" : "am");
                if (what.equals("unsaved")) { String k = am ? "pm" : "am"; board.tap("meds", k); board.tapMessage("meds", k); board.tapFailed("meds", k); }
            }
            v = new DashView(this, this, zone); setContentView(v); v.audio(audio);
            v.pretend(now() - (what.equals("unset") ? 298L * 86400000 : 0));
            Weather.Now w = new Weather.Now(); w.code = i.getIntExtra("code", 2); w.fahrenheit = true; w.temp = 38; w.high = 41; w.low = 29; w.rain = i.getIntExtra("rain", 10); w.sunrise = 442; w.sunset = 1005; w.at = now();
            v.weather(w); v.status("", DashView.FINE);
            if (what.equals("timer") || what.equals("timers")) timers.set(now() + 252000, "Pasta", false);
            if (what.equals("timers")) { timers.set(now() + 1252000, "Bread in the oven", false); timers.set(now() + 3 * 86400000L, "", true); }
            if (what.equals("alarm")) timers.set(now() + 8 * 3600000L, "", true);
            if (what.equals("ring")) { timers.set(now() + 60, i.hasExtra("say") ? i.getStringExtra("say") : "Pasta", i.hasExtra("alarm")); Thread.sleep(120); timers.tick(); }
            v.timers(timers.list()); v.board(board.snapshot());
            v.dark(what.equals("night") || what.equals("alarm"), what.equals("night") || what.equals("alarm"));
            if (what.startsWith("mic")) v.status("Mic is off. Press the button on top.", DashView.MIC_OFF);
            if (what.equals("refused")) v.status("Muse no longer knows this Echo. Tap the clock to pair it again.", DashView.PAIRING);
            if (what.equals("wake")) v.call(DashView.CONNECTING);
            if (what.equals("link")) v.status("Reaching Muse", DashView.PROBLEM);
            if (what.equals("pair")) v.status(i.hasExtra("say") ? i.getStringExtra("say") : "Tap here to confirm pairing", DashView.PAIRING);
            if (what.equals("notice")) v.notice("Asking Muse for the latest\u2026", 600000);
            if (what.equals("listen")) v.call(DashView.LISTENING);
            if (what.equals("think")) v.call(DashView.THINKING);
            if (what.equals("panel") || what.equals("panelcall")) v.panel(new Commands.Panel("Pancakes", "Makes about eight.", Arrays.asList("1\u00bd cups flour, 1 tablespoon sugar", "1\u00bc cups milk, 1 egg", "Rest the batter for five minutes, then fry on medium heat"), 60));
            if (what.equals("panelcall")) v.call(DashView.SPEAKING);
            if (what.equals("volume")) v.volume(60);
            if (what.equals("talk") || what.equals("long")) {
                v.call(DashView.LISTENING);
                final String[] t = (i.hasExtra("say") ? i.getStringExtra("say") : what.equals("talk") ? "You have the dentist at 10:30, then quarterly planning at 2. Your evening meds are due at 8."
                    : "Here is your day. You have the dentist at 10:30 on Main Street, so leave by ten past ten. Quarterly planning starts at 2 in room 4 and should be over by half past three. Dinner with Sam is at 6:30. Tomorrow is trash day, and you pick up the car at 8:15 in the morning.").split("(?<= )");
                for (int k = 0; k < t.length; k++) { final String p = t[k]; final int nth = k; ui.postDelayed(new Runnable() { public void run() { if (nth == 0) v.call(DashView.SPEAKING); v.words(p, false); } }, 900 + k * 150); }
            }
            v.asking(what.equals("empty") ? 1 : 0);
            // a voice for the bars, the beat of the real screen, and pages for pictures
            ui.post(new Runnable() { int n; public void run() { if (mine != run) return; n++; float l = 0.5f + 0.5f * (float) Math.sin(n * 0.9) * (float) Math.sin(n * 0.37); audio.voiceLevel = l; audio.micLevel = l * 0.6f; ui.postDelayed(this, 60); } });
            ui.post(new Runnable() { public void run() { if (mine != run) return; timers.tick(); v.invalidate(); ui.postDelayed(this, 1000); } });
            final int page = i.getIntExtra("page", 0); if (page > 0) ui.postDelayed(new Runnable() { public void run() { v.go(page); } }, 300);
        } catch (Exception e) { throw new RuntimeException(e); }
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    /** The awkward cases: long names, two at the same hour, no time of taking, old news, a clock that is not set. */
    private void hard(String what, LocalDate day) throws Exception {
        LocalDate sent = what.equals("stale") ? day.minusDays(3) : what.equals("yesterday") ? day.minusDays(1) : day; long now = now(); clk = now - (day.toEpochDay() - sent.toEpochDay()) * 86400000L;
        String d = sent + "T";
        board.calendar(new JSONObject().put("events", new JSONArray().put(ev("Conference", sent.minusDays(1) + "T09:00", sent.plusDays(what.equals("stale") ? 0 : 2) + "T17:00", "Convention center")).put(ev("Dinner with Sam", d + "18:30", d + "20:00", "")).put(ev("Pick up the car", sent.plusDays(1) + "T08:15", sent.plusDays(1) + "T08:45", ""))));
        if (what.equals("stale")) clk = now;
        meds = new JSONObject().put("id", "meds").put("title", "Daily medication and supplements").put("items", new JSONArray().put(it("a", "Example tablet A", "", false, "08:00")).put(it("b", "Example tablet B", "", true, "08:00"))
            .put(it("c", "Example tablet with a long name", "a longer note, to see how the row breaks it", false, "09:30")).put(it("d", "Example drops", "2", false, "21:30")).put(it("e", "Last one", "", false, "22:00")));
        board.checklist(meds); clk = now;
        if (what.equals("stale")) board.refreshed(new JSONObject().put("problems", new JSONArray().put("Google Calendar couldn\u2019t be reached")));
        clk = 0;
    }

    private static void log(String s) { android.util.Log.i("Preview", s); }
    /** As the real one: a tap starts a conversation, the next one ends it. This Muse listens, thinks, and always says the same. */
    public void talk() { boolean start = !talking; log("talk " + start); talking = start; v.call(start ? DashView.LISTENING : DashView.IDLE); ui.removeCallbacks(think); if (start) ui.postDelayed(think, 1500); }
    private boolean talking;
    private final Runnable think = new Runnable() { public void run() { if (!talking) return; v.call(DashView.THINKING); ui.postDelayed(new Runnable() { public void run() { say(SAID, 0); } }, 1500); } };
    private static final String SAID = "You have the dentist at 10:30, then quarterly planning at 2. Your evening meds are due at 8.";
    private void say(final String all, final int nth) {
        final String[] t = all.split("(?<= )"); if (!talking || nth > t.length) return;
        if (nth == t.length) { ui.postDelayed(new Runnable() { public void run() { if (talking) talk(); } }, 2500); return; }
        v.call(DashView.SPEAKING); v.words(t[nth], false); ui.postDelayed(new Runnable() { public void run() { say(all, nth + 1); } }, 150);
    }
    public void refresh() { log("refresh"); v.notice("Asking Muse for the latest\u2026", 4000); }
    public void cancelTimer(String id) { log("cancel " + id); timers.cancel(id); v.timers(timers.list()); v.notice("Canceled", 3000); }
    public void stopRinging() { log("stop ringing"); timers.cancel(null); v.timers(new ArrayList<Timers.Timer>()); }
    public void closePanel() { log("close"); v.panel(null); }
    /** As the real one: the board first, and three seconds later Muse's answer. */
    public void tapItem(final String card, final Board.Item seen) {
        final String item = seen.id; Board.Item is = DashView.item(board.snapshot(), card, item); if (is == null || is.done != seen.done || is.waiting != seen.waiting || is.wanted != seen.wanted) { log("changed meanwhile"); v.board(board.snapshot()); return; }
        boolean tell = board.tap(card, item); log("tap " + card + "/" + item + " tell " + tell); v.board(board.snapshot());
        ui.removeCallbacks(answer); ui.postDelayed(answer, 3000);
    }
    private final Runnable answer = new Runnable() { public void run() {
        try {
            JSONArray items = meds.getJSONArray("items");
            for (Board.Card k : board.snapshot().cards) if (k.id.equals("meds")) for (Board.Item i : k.items) if (i.waiting != 0) for (int n = 0; n < items.length(); n++) if (items.getJSONObject(n).getString("id").equals(i.id)) {
                board.tapMessage("meds", i.id); items.getJSONObject(n).put("done", i.wanted).put("done_at", i.wanted ? java.time.Instant.ofEpochMilli(now()).toString() : null); log("confirmed " + i.id + " " + i.wanted);
            }
            board.checklist(meds); v.board(board.snapshot());
        } catch (Exception e) { log("answer: " + e); }
    } };
}
