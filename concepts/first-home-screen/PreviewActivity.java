package com.musenative.app;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import java.io.File;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import org.json.JSONArray;
import org.json.JSONObject;

/** The dashboard with made-up data, for looking at the design. Only in builds made with PREVIEW=1; talks to nothing. */
public class PreviewActivity extends Activity implements DashView.Listener {
    private DashView v;
    @Override protected void onCreate(Bundle b) { super.onCreate(b); show(getIntent()); }
    @Override protected void onNewIntent(Intent i) { super.onNewIntent(i); show(i); }
    private static JSONObject ev(String t, String s, String e, String p) throws Exception { return new JSONObject().put("title", t).put("start", s).put("end", e).put("place", p); }

    private void show(Intent i) {
        try {
            ZoneId zone = ZoneId.systemDefault(); LocalDate day = LocalDate.now(zone);
            String at = i.getStringExtra("at"); LocalTime lt = LocalTime.parse(at == null ? "10:08" : at);
            final long now = day.atTime(lt).atZone(zone).toInstant().toEpochMilli();
            final long[] clk = { now }; File f = new File(getCacheDir(), "preview.json"); f.delete();
            Board board = new Board(f, zone, new Board.Clock() { public long now() { return clk[0]; } });
            String what = i.getStringExtra("what"); if (what == null) what = "day";
            if (what.equals("hard") || what.equals("stale") || what.equals("yesterday") || what.equals("unset")) hard(board, what, day, clk, now);
            else if (!what.equals("empty")) {
                String d = day + "T", n = day.plusDays(1) + "T";
                board.calendar(new JSONObject().put("events", new JSONArray().put(ev("Standup", d + "09:30", d + "09:45", "")).put(ev("Dentist, Dr. Elliott", d + "10:30", d + "11:15", "114 Main Street"))
                    .put(ev("Quarterly planning with the operations and finance teams", d + "14:00", d + "15:30", "Room 4")).put(ev("Dinner with Sam", d + "18:30", d + "20:00", "")).put(ev("Pick up the car", n + "08:15", n + "08:45", "")).put(new JSONObject().put("title", "Trash day").put("start", day.plusDays(1).toString()).put("all_day", true))));
                board.checklist(new JSONObject().put("id", "meds").put("title", "Meds").put("items", new JSONArray()
                    .put(new JSONObject().put("id", "am").put("text", "Morning meds").put("done", lt.getHour() >= 9).put("time", "08:00").put("done_at", lt.getHour() >= 9 ? d + "08:04" : null))
                    .put(new JSONObject().put("id", "pm").put("text", "Evening meds").put("done", what.equals("done")).put("time", "20:00").put("done_at", what.equals("done") ? d + "20:02" : null))));
                if (what.equals("cards")) board.card(new JSONObject().put("id", "trip").put("title", "Trip planner").put("text", "Portland in 12 days. Hotel booked, flights still open."));
                board.refreshed(new JSONObject());
                if (what.equals("tap")) board.tap("meds", "pm");
                if (what.equals("unsaved")) { board.tap("meds", "pm"); board.tapMessage("meds", "pm"); board.tapFailed("meds", "pm"); board.tap("meds", "am"); }
            }
            v = new DashView(this, this, zone); setContentView(v); v.pretend(what.equals("unset") ? now - 298L * 86400000 : now); v.audio(new AudioIo());
            Weather.Now w = new Weather.Now(); w.code = i.getIntExtra("code", 2); w.fahrenheit = true; w.temp = 38; w.high = 41; w.low = 29; w.rain = i.getIntExtra("rain", 10); w.sunrise = 442; w.sunset = 1005; w.at = now;
            v.weather(w); v.board(board.snapshot()); v.status("Say \u201cHey Muse\u201d or tap the clock", false);
            Timers timers = new Timers(new File(getCacheDir(), "t.json"), new Board.Clock() { public long now() { return System.currentTimeMillis(); } }); timers.cancel(null);
            if (what.equals("timer")) { timers.set(System.currentTimeMillis() + 252000, "Pasta", false); v.timers(timers.list()); }
            if (what.equals("timers")) {
                timers.set(System.currentTimeMillis() + 252000, "Pasta", false); timers.set(System.currentTimeMillis() + 1252000, "Bread in the oven", false); timers.set(System.currentTimeMillis() + 3 * 86400000L, "", true);
                v.pretend(System.currentTimeMillis()); v.timers(timers.list()); if (i.hasExtra("off")) v.status("Mic is off. Press the button on top", true);
            }
            if (what.equals("alarm")) { timers.set(System.currentTimeMillis() + 3 * 86400000L, "", true); v.pretend(System.currentTimeMillis()); v.timers(timers.list()); v.dark(true, true); }
            if (what.equals("ring")) { timers.set(System.currentTimeMillis() + 60, "Pasta", false); Thread.sleep(120); timers.tick(); v.timers(timers.list()); }
            if (what.equals("night")) v.dark(true, true);
            if (!what.equals("night") && !what.equals("alarm")) v.dark(false, false);
            if (what.equals("listen")) v.call(DashView.LISTENING);
            if (what.equals("think")) v.call(DashView.THINKING);
            if (what.equals("talk")) { v.call(DashView.SPEAKING); v.words("You have the dentist at 10:30, then quarterly planning at 2. Your evening meds are due at 8.", false); }
            if (what.equals("panel")) v.panel(new Commands.Panel("Pancakes", "Makes about eight.", java.util.Arrays.asList("1\u00bd cups flour, 1 tablespoon sugar", "1\u00bc cups milk, 1 egg", "Rest the batter for five minutes, then fry on medium heat"), 60));
            if (what.equals("volume")) v.volume(60);
            v.asking(what.equals("empty") ? 1 : 0);
        } catch (Exception e) { throw new RuntimeException(e); }
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }
    /** The awkward cases: long names, two at the same hour, no time of taking, old news, a clock that is not set. */
    private static void hard(Board board, String what, LocalDate day, long[] clk, long now) throws Exception {
        LocalDate sent = what.equals("stale") ? day.minusDays(3) : what.equals("yesterday") ? day.minusDays(1) : day; clk[0] = now - (day.toEpochDay() - sent.toEpochDay()) * 86400000L;
        String d = sent + "T";
        board.calendar(new JSONObject().put("events", new JSONArray().put(ev("Conference", sent.minusDays(1) + "T09:00", sent.plusDays(what.equals("stale") ? 0 : 2) + "T17:00", "Convention center")).put(ev("Dinner with Sam", d + "18:30", d + "20:00", "")).put(ev("Pick up the car", sent.plusDays(1) + "T08:15", sent.plusDays(1) + "T08:45", ""))));
        if (what.equals("stale")) clk[0] = now;
        board.checklist(new JSONObject().put("id", "meds").put("title", "Daily medication and supplements").put("items", new JSONArray()
            .put(new JSONObject().put("id", "a").put("text", "Example tablet A").put("done", false).put("time", "08:00"))
            .put(new JSONObject().put("id", "b").put("text", "Example tablet B").put("done", true).put("time", "08:00"))
            .put(new JSONObject().put("id", "c").put("text", "Example tablet with a long name").put("detail", "a longer note, to see how the row breaks it").put("done", false).put("time", "09:30"))
            .put(new JSONObject().put("id", "d").put("text", "Example drops").put("detail", "2").put("done", false).put("time", "21:30"))
            .put(new JSONObject().put("id", "e").put("text", "Last one").put("done", false).put("time", "22:00"))));
        clk[0] = now;
        if (what.equals("stale")) board.refreshed(new JSONObject().put("problems", new JSONArray().put("Google Calendar couldn\u2019t be reached")));
    }
    private static void log(String s) { android.util.Log.i("Preview", s); }
    public void talk() { log("talk"); } public void tapItem(String a, String b) { log("tap " + a + "/" + b); } public void refresh() { log("refresh"); }
    public void cancelTimer(String id) { log("cancel " + id); } public void stopRinging() { log("stop ringing"); v.timers(new java.util.ArrayList<Timers.Timer>()); } public void closePanel() { log("close"); v.panel(null); }
}
