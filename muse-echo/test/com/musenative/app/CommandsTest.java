package com.musenative.app;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/** Run with java -ea. Prints one line per passed check; the first failure ends it with a non-zero exit. */
public final class CommandsTest {
    static final ZoneId NY = ZoneId.of("America/New_York");
    static final String[] ALL = { "dashboard.calendar", "dashboard.card", "dashboard.checklist", "dashboard.get", "dashboard.refreshed", "dashboard.remove",
        "device.guide", "device.health", "screen.show", "timer.cancel", "timer.list", "timer.set", "volume.set" };

    static long now;
    static final Board.Clock clock = new Board.Clock() { public long now() { return now; } };
    static final List<Commands.Panel> panels = new ArrayList<Commands.Panel>();
    static final List<Integer> volumes = new ArrayList<Integer>();
    static boolean broken;
    static File dir;
    static int files, passed;
    static Board board;
    static Timers timers;
    static Commands c;

    static void ok(String name, boolean yes) {
        if (!yes) throw new AssertionError(name);
        passed++;
        System.out.println("ok " + name);
    }

    static long at(String iso) { return OffsetDateTime.parse(iso).toInstant().toEpochMilli(); }
    static long local(String t) { return LocalDateTime.parse(t).atZone(NY).toInstant().toEpochMilli(); }
    static JSONObject json(String s) throws Exception { return new JSONObject(s.replace('\'', '"')); }

    static void fresh() {
        board = new Board(new File(dir, "b" + files++), NY, clock);
        timers = new Timers(new File(dir, "t" + files++), clock);
        c = new Commands(board, timers, new Commands.Device() {
            public void show(Commands.Panel p) { if (broken) throw new IllegalStateException("secret"); panels.add(p); }
            public void volume(int percent) { volumes.add(percent); }
        }, clock, NY);
        panels.clear(); volumes.clear();
    }

    static JSONObject good(String command, String params) throws Exception {
        JSONObject r = c.run(command, json(params));
        if (!Boolean.TRUE.equals(r.opt("ok"))) throw new AssertionError(command + " " + params + " -> " + r);
        return r.getJSONObject("payload");
    }
    static String bad(String name, String command, String params, String... words) throws Exception {
        JSONObject r = c.run(command, json(params));
        if (!Boolean.FALSE.equals(r.opt("ok")) || r.has("payload")) throw new AssertionError(name + ": was accepted: " + r);
        String e = r.getString("error");
        for (String w : words) if (!e.contains(w)) throw new AssertionError(name + ": \"" + e + "\" lacks \"" + w + "\"");
        ok(name, e.endsWith("."));
        return e;
    }
    static String times(String s, int n) { StringBuilder b = new StringBuilder(); while (n-- > 0) b.append(s); return b.toString(); }

    public static void main(String[] a) throws Exception {
        boolean on = false;
        assert on = true;
        if (!on) { System.err.println("run with java -ea"); System.exit(2); }
        dir = Files.createTempDirectory("commands-test").toFile();
        int exit = 0;
        try {
            now = local("2026-12-29T10:00");
            fresh();
            specs(); examples(); guide(); dashboard(); screen(); timerSet(); timerDaylightSaving(); timerCancel(); device(); sizes(); hostile();
            System.out.println("CommandsTest: " + passed + " checks passed");
        } catch (Throwable t) {
            t.printStackTrace();
            System.out.println("CommandsTest FAILED after " + passed + " checks: " + t);
            exit = 1;
        }
        File[] left = dir.listFiles();
        if (left != null) for (File f : left) f.delete();
        dir.delete();
        System.exit(exit);
    }

    static List<String> keys(JSONObject o) {
        List<String> l = new ArrayList<String>();
        for (Iterator<String> i = o.keys(); i.hasNext(); ) l.add(i.next());
        Collections.sort(l);
        return l;
    }

    static void specs() throws Exception {
        JSONObject s = c.specs();
        ok("the commands of the contract", keys(s).equals(Arrays.asList(ALL)));
        List<String> types = Arrays.asList("string", "integer", "number", "boolean", "object", "array");
        for (String name : keys(s)) {
            JSONObject x = s.getJSONObject(name);
            assert keys(x).equals(Arrays.asList("description", "optional", "required")) : name;
            assert x.getString("description").length() > 40 : name;
            for (String part : new String[] { "required", "optional" }) for (String p : keys(x.getJSONObject(part))) {
                JSONObject d = x.getJSONObject(part).getJSONObject(p);
                assert keys(d).equals(Arrays.asList("description", "type")) && types.contains(d.getString("type")) && d.getString("description").length() > 10 : name + " " + p;
            }
        }
        ok("each has a description, required and optional", true);
        String[] want = { "dashboard.calendar events | problem", "dashboard.card id text title | ", "dashboard.checklist id items title | day", "dashboard.get  | ", "dashboard.refreshed  | problems",
            "dashboard.remove id | ", "device.guide  | ", "device.health  | ", "screen.show title | items seconds text", "timer.cancel  | all id", "timer.list  | ", "timer.set  | at label seconds", "volume.set percent | " };
        List<String> have = new ArrayList<String>();
        for (String name : keys(s)) have.add(name + " " + join(keys(s.getJSONObject(name).getJSONObject("required"))) + " | " + join(keys(s.getJSONObject(name).getJSONObject("optional"))));
        ok("the parameters of the contract", have.equals(Arrays.asList(want)));
        int size = s.toString().getBytes(StandardCharsets.UTF_8).length, android = s.toString().replace("/", "\\/").getBytes(StandardCharsets.UTF_8).length;     // Android escapes slashes
        ok("under 12 KB: " + size + " bytes, " + android + " on Android", android < 12 * 1024);
        ok("plain ASCII", s.toString().matches("[ -~]*"));
        s.remove("timer.set");
        ok("each caller gets its own copy", c.specs().has("timer.set"));
    }
    static String join(List<String> l) { StringBuilder b = new StringBuilder(); for (String s : l) b.append(b.length() == 0 ? "" : " ").append(s); return b.toString(); }

    /** The examples in the descriptions have to work as they stand. */
    static void examples() throws Exception {
        JSONArray events = example("dashboard.calendar", "required", "events");
        ok("the example calendar is accepted", c.run("dashboard.calendar", new JSONObject().put("events", events)).getBoolean("ok"));
        Board.Event trip = board.snapshot().events.get(1);
        ok("the ski trip ends as described, on January 1", trip.allDay && trip.end == local("2027-01-02T00:00") && board.snapshot().events.get(0).place.equals("12 Main St"));
        JSONArray items = example("dashboard.checklist", "required", "items");
        ok("the example checklist is accepted", c.run("dashboard.checklist", new JSONObject().put("id", "medicine").put("title", "Medicine").put("day", "2026-12-29").put("items", items)).getBoolean("ok"));
        Board.Item i = board.snapshot().cards.get(0).items.get(0);
        ok("and shows as described", i.id.equals("vitamin-d") && i.done && i.minute == 480 && i.doneAt == local("2026-12-29T08:05"));
        ok("the example problems are accepted", c.run("dashboard.refreshed", new JSONObject().put("problems", example("dashboard.refreshed", "optional", "problems"))).getBoolean("ok"));
        ok("the example items are accepted", c.run("screen.show", new JSONObject().put("title", "Pancakes").put("items", example("screen.show", "optional", "items"))).getBoolean("ok"));
        fresh();
    }
    static JSONArray example(String command, String part, String name) throws Exception {
        String d = c.specs().getJSONObject(command).getJSONObject(part).getJSONObject(name).getString("description");
        return new JSONArray(d.substring(d.indexOf('[')));       // the parser stops after the first array
    }

    static void guide() throws Exception {
        JSONObject g = good("device.guide", "{}");
        String t = g.getString("guide");
        ok("the guide is Markdown", g.getString("format").equals("markdown") && t.equals(Guide.TEXT));
        int size = t.getBytes(StandardCharsets.UTF_8).length;
        ok("of at most 4096 bytes: " + size, size > 0 && size <= 4096);
        int top = 0;
        for (String line : t.split("\n")) if (line.startsWith("# ")) top++;
        ok("one top-level heading, on the first line", t.startsWith("# ") && top == 1);
        ok("no control characters, links, HTML or code blocks", t.matches("[\\n -~]*") && !t.contains("http") && !t.contains("](") && !t.contains("```") && t.indexOf('<') < 0);
        Matcher m = Pattern.compile("`([a-z]+\\.[a-z]+)`").matcher(t);
        HashSet<String> named = new HashSet<String>();
        while (m.find()) named.add(m.group(1));
        ok("it names only commands that exist", named.size() >= 7 && Arrays.asList(ALL).containsAll(named));
    }

    static void dashboard() throws Exception {
        JSONObject p = good("dashboard.calendar", "{'events':[{'title':'Old','start':'2026-12-27'},{'title':'Dentist','start':'2026-12-29T14:30:00-05:00'}]}");
        ok("calendar answers with what is shown", p.getInt("events") == 1 && p.getJSONArray("cards").length() == 0);
        p = good("dashboard.card", "{'id':'groceries','title':'Groceries','text':'Milk'}");
        p = good("dashboard.checklist", "{'id':'meds','title':'Medicine','day':'2026-12-29','items':[{'id':'a','text':'A','done':false}]}");
        ok("so does a checklist", p.getInt("events") == 1 && p.getJSONArray("cards").toString().equals("[\"meds\",\"groceries\"]"));
        board.tap("meds", "a");
        good("timer.set", "{'seconds':600,'label':'Pasta'}");
        p = good("dashboard.get", "{}");
        ok("get", keys(p).equals(Arrays.asList("calendar", "cards", "now", "timers", "timezone")) && p.getString("now").equals("2026-12-29T10:00:00-05:00")
            && p.getJSONArray("cards").getJSONObject(0).getJSONArray("items").getJSONObject(0).getBoolean("waiting") && !p.getJSONArray("cards").getJSONObject(0).getJSONArray("items").getJSONObject(0).getBoolean("done")
            && p.getJSONArray("timers").getJSONObject(0).getString("label").equals("Pasta"));
        ok("remove", good("dashboard.remove", "{'id':'groceries'}").getJSONArray("cards").toString().equals("[\"meds\"]"));
        bad("remove again", "dashboard.remove", "{'id':'groceries'}", "meds");
        good("dashboard.refreshed", "{}");
        ok("refreshed", board.snapshot().refreshedAt == now);
        bad("a mistake comes back as an error", "dashboard.checklist", "{'id':'meds','title':'x','items':[{'text':'A','done':'yes'}]}", "items[0].done");
        ok("and changed nothing", board.snapshot().cards.get(0).title.equals("Medicine"));
        bad("an unknown command", "dashboard.calender", "{}", "dashboard.calendar", "timer.set");
        JSONObject r = c.run(null, null);
        ok("no command at all", !r.getBoolean("ok") && r.getString("error").contains("no such command"));
        ok("no parameters at all", !c.run("dashboard.calendar", null).getBoolean("ok") && c.run("dashboard.get", null).getBoolean("ok"));
        fresh();
    }

    static void screen() throws Exception {
        ok("show", good("screen.show", "{'title':'Pancakes','text':'For two\\nEasy','items':['2 eggs','','200 g flour'],'seconds':120}").getInt("seconds") == 120);
        Commands.Panel p = panels.get(0);
        ok("reaches the screen", p.title.equals("Pancakes") && p.text.equals("For two\nEasy") && p.items.equals(Arrays.asList("2 eggs", "200 g flour")) && p.seconds == 120);
        good("screen.show", "{'title':'" + times("x", 100) + "'}");
        p = panels.get(1);
        ok("only a title, 30 seconds", p.title.length() == 80 && p.text.isEmpty() && p.items.isEmpty() && p.seconds == 30);
        bad("no title", "screen.show", "{'text':'x'}", "title is missing");
        bad("4 seconds", "screen.show", "{'title':'x','seconds':4}", "seconds", "5", "300");
        bad("301 seconds", "screen.show", "{'title':'x','seconds':301}", "300");
        bad("seconds as a string", "screen.show", "{'title':'x','seconds':'30'}", "without quotes");
        bad("9 items", "screen.show", "{'title':'x','items':['1','2','3','4','5','6','7','8','9']}", "9", "8", "second screen.show");
        bad("items of another type", "screen.show", "{'title':'x','items':[{'text':'1'}]}", "items[0] must be a string");
        bad("a long item", "screen.show", "{'title':'x','items':['" + times("x", 121) + "']}", "items[0]", "120");
        bad("a long text", "screen.show", "{'title':'x','text':'" + times("x", 401) + "'}", "400");
        ok("refused ones are not shown", panels.size() == 2);
        broken = true;
        String e = bad("a failure inside", "screen.show", "{'title':'x'}", "internal error");
        broken = false;
        ok("says nothing of its cause", !e.contains("secret"));
    }

    static void timerSet() throws Exception {
        fresh();
        JSONObject t = good("timer.set", "{'seconds':600,'label':'Pasta'}");
        ok("a countdown", t.getString("id").equals("t1") && t.getString("label").equals("Pasta") && t.getString("kind").equals("timer") && t.getString("due").equals("2026-12-29T10:10:00-05:00")
            && t.getInt("seconds_left") == 600 && !t.getBoolean("ringing") && timers.list().get(0).due == now + 600000 && !timers.list().get(0).clock);
        t = good("timer.set", "{'at':'07:30'}");
        ok("an alarm at a time that is over today is for tomorrow", t.getString("due").equals("2026-12-30T07:30:00-05:00") && t.getString("kind").equals("alarm") && t.getString("label").isEmpty());
        ok("one still ahead is for today", good("timer.set", "{'at':'10:01'}").getString("due").equals("2026-12-29T10:01:00-05:00"));
        ok("this very minute is tomorrow", good("timer.set", "{'at':'10:00'}").getString("due").equals("2026-12-30T10:00:00-05:00"));
        ok("midnight", good("timer.set", "{'at':'00:00'}").getString("due").equals("2026-12-30T00:00:00-05:00"));
        ok("a local date and time", good("timer.set", "{'at':'2026-12-31T07:30'}").getString("due").equals("2026-12-31T07:30:00-05:00"));
        ok("one with an offset", good("timer.set", "{'at':'2026-12-31T07:30:00Z'}").getString("due").equals("2026-12-31T02:30:00-05:00"));
        ok("null counts as not sent", good("timer.set", "{'seconds':1,'at':null,'label':null}").getInt("seconds_left") == 1);
        ok("so does an empty string", good("timer.set", "{'seconds':86400,'at':''}").getInt("seconds_left") == 86400);
        bad("both", "timer.set", "{'seconds':60,'at':'07:30'}", "exactly one");
        bad("neither", "timer.set", "{'label':'x'}", "exactly one");
        bad("0 seconds", "timer.set", "{'seconds':0}", "1", "86400");
        bad("more than a day", "timer.set", "{'seconds':86401}", "86400");
        bad("half a second", "timer.set", "{'seconds':1.5}", "whole number");
        bad("seconds in words", "timer.set", "{'seconds':'10 minutes'}", "whole number");
        bad("a time that is over", "timer.set", "{'at':'2026-12-29T09:00'}", "already passed", "2026-12-29T10:00:00-05:00");
        bad("a date only", "timer.set", "{'at':'2026-12-31'}", "needs a time");
        bad("7 pm", "timer.set", "{'at':'7 pm'}", "24-hour", "ISO 8601");
        bad("24:00", "timer.set", "{'at':'24:00'}", "24-hour");
        bad("in ten years", "timer.set", "{'at':'2036-12-31T07:30'}", "year");
        bad("at as a number", "timer.set", "{'at':730}", "at must be a string");
        for (int i = timers.list().size(); i < 12; i++) good("timer.set", "{'seconds':60}");
        bad("a 13th", "timer.set", "{'seconds':60}", "12");
        ok("list, the next one first", good("timer.list", "{}").getJSONArray("timers").length() == 12 && good("timer.list", "{}").getJSONArray("timers").getJSONObject(0).getInt("seconds_left") == 1
            && good("timer.list", "{}").getString("now").equals("2026-12-29T10:00:00-05:00"));
    }

    static void timerDaylightSaving() throws Exception {
        long was = now;
        now = local("2026-03-07T22:00");
        fresh();
        ok("02:30 in the night that skips it rings at 03:30", good("timer.set", "{'at':'02:30'}").getString("due").equals("2026-03-08T03:30:00-04:00"));
        JSONObject t = good("timer.set", "{'at':'07:00'}");
        ok("07:00 is 07:00, eight hours away", t.getString("due").equals("2026-03-08T07:00:00-04:00") && t.getInt("seconds_left") == 8 * 3600);
        ok("a countdown is not moved", good("timer.set", "{'seconds':28800}").getString("due").equals("2026-03-08T07:00:00-04:00"));
        now = at("2026-11-01T00:30:00-04:00");
        fresh();
        ok("01:30 in the night that has it twice is the first one", good("timer.set", "{'at':'01:30'}").getString("due").equals("2026-11-01T01:30:00-04:00"));
        now = at("2026-11-01T01:40:00-04:00");
        ok("after that the second one", good("timer.set", "{'at':'01:30'}").getString("due").equals("2026-11-01T01:30:00-05:00"));
        now = at("2026-11-01T01:40:00-05:00");
        ok("and after both the next day's", good("timer.set", "{'at':'01:30'}").getString("due").equals("2026-11-02T01:30:00-05:00"));
        now = was;
    }

    static void timerCancel() throws Exception {
        fresh();
        bad("cancel with none set", "timer.cancel", "{}", "No timer");
        bad("cancel an id with none set", "timer.cancel", "{'id':'t1'}", "No timer");
        ok("cancel all of none", good("timer.cancel", "{'all':true}").getInt("cancelled") == 0);
        good("timer.set", "{'seconds':60}");
        ok("cancel the only one", good("timer.cancel", "{}").getInt("cancelled") == 1 && timers.list().isEmpty());
        good("timer.set", "{'seconds':60,'label':'Eggs'}"); good("timer.set", "{'at':'07:30'}"); good("timer.set", "{'seconds':90}");
        bad("which of three", "timer.cancel", "{}", "3 timers", "t1 (Eggs, due 2026-12-29T10:01)", "t2 (due 2026-12-30T07:30)", "t3");
        bad("all false is not all", "timer.cancel", "{'all':false}", "3 timers");
        bad("an unknown id", "timer.cancel", "{'id':'t9'}", "t1", "t2", "t3");
        bad("id and all", "timer.cancel", "{'id':'t1','all':true}", "not both");
        bad("all as a string", "timer.cancel", "{'all':'true'}", "without quotes");
        bad("id as a number", "timer.cancel", "{'id':1}", "id must be a string");
        ok("none of these cancelled any", timers.list().size() == 3);
        JSONObject p = good("timer.cancel", "{'id':' T2 '}");
        ok("one by id", p.getInt("cancelled") == 1 && p.getJSONArray("timers").length() == 2 && timers.list().size() == 2);
        now += 61000;
        timers.tick();
        bad("a ringing one is named", "timer.cancel", "{}", "t1 (Eggs, ringing)");
        ok("cancel stops the ringing", good("timer.cancel", "{'id':'t1'}").getInt("cancelled") == 1 && timers.ringing() == null);
        good("timer.set", "{'seconds':60}");
        ok("all", good("timer.cancel", "{'all':true}").getInt("cancelled") == 2 && timers.list().isEmpty());
        now -= 61000;
    }

    static void device() throws Exception {
        good("volume.set", "{'percent':0}"); good("volume.set", "{'percent':100}");
        ok("volume, also as 40.0", good("volume.set", "{'percent':40.0}").getInt("percent") == 40 && volumes.equals(Arrays.asList(0, 100, 40)));
        bad("volume 101", "volume.set", "{'percent':101}", "0", "100");
        bad("volume -1", "volume.set", "{'percent':-1}", "100");
        bad("volume 1e300", "volume.set", "{'percent':1e300}", "100");
        bad("volume missing", "volume.set", "{}", "percent must be");
        bad("volume in words", "volume.set", "{'percent':'loud'}", "percent must be");
        ok("only the good ones were set", volumes.size() == 3);
        JSONObject h = good("device.health", "{}");
        ok("health", keys(h).equals(Arrays.asList("uptime_s", "version")) && h.getString("version").equals("1.0.0") && h.getLong("uptime_s") >= 0 && h.getLong("uptime_s") < 600);
    }

    /** The link sends at most 256 KB at once, and this character is sent as six. */
    static void sizes() throws Exception {
        fresh();
        String wide = times("\u2019", 400);
        JSONArray items = new JSONArray(), events = new JSONArray();
        for (int i = 0; i < 20; i++) items.put(new JSONObject().put("id", times("\u2019", 62) + (10 + i)).put("text", wide).put("detail", wide.substring(0, 80)).put("done", false));
        for (int i = 0; i < 60; i++) events.put(new JSONObject().put("title", wide).put("place", wide).put("start", "2026-12-30"));
        for (int i = 0; i < 8; i++) assert c.run("dashboard.checklist", new JSONObject().put("id", times("\u2019", 63) + i).put("title", wide).put("items", items)).getBoolean("ok");
        assert c.run("dashboard.calendar", new JSONObject().put("events", events).put("problem", wide)).getBoolean("ok");
        for (int i = 0; i < 12; i++) assert c.run("timer.set", new JSONObject().put("seconds", 60).put("label", wide)).getBoolean("ok");
        for (Board.Card k : board.snapshot().cards) for (Board.Item i : k.items) board.tap(k.id, i.id);
        JSONObject r = c.run("dashboard.get", null);
        int size = sent(r);
        ok("the largest dashboard.get is " + size / 1024 + " KB", r.getBoolean("ok") && size < 250 * 1024);
        ok("the largest error is small", sent(c.run("dashboard.remove", new JSONObject().put("id", "x"))) < 8 * 1024);
        Board again = new Board(new File(dir, "b" + (files - 2)), NY, clock);
        ok("the largest board survives a restart", again.snapshot().cards.size() == 8 && again.snapshot().events.size() == 60 && again.snapshot().cards.get(7).items.get(19).text.equals(wide));
    }

    static int sent(JSONObject o) { int n = 0; for (char x : o.toString().toCharArray()) n += x < 128 ? 1 : 6; return n; }

    static void hostile() throws Exception {
        fresh();
        Random r = new Random(5);
        String[] keys = { "seconds", "at", "label", "id", "all", "percent", "title", "text", "items", "events", "problem", "problems", "day" };
        int yes = 0, no = 0;
        for (int n = 0; n < 40000; n++) {
            JSONObject p = new JSONObject();
            for (String k : keys) if (r.nextInt(3) == 0) p.put(k, any(r));
            JSONObject x = c.run(ALL[r.nextInt(ALL.length)], p);
            if (x.getBoolean("ok")) { yes++; assert x.get("payload") instanceof JSONObject; }
            else { no++; assert !x.getString("error").contains("internal error") : x + " " + p; }
        }
        for (Commands.Panel p : panels) assert p.title.length() <= 80 && p.text.length() <= 400 && p.items.size() <= 8 && p.seconds >= 5 && p.seconds <= 300;
        for (int v : volumes) assert v >= 0 && v <= 100;
        ok("40000 random commands: " + yes + " accepted, " + no + " refused, no internal error", yes > 1000 && no > 1000 && !panels.isEmpty() && !volumes.isEmpty());
    }
    static Object any(Random r) throws Exception {
        switch (r.nextInt(12)) {
            case 0: return JSONObject.NULL;
            case 1: return r.nextInt(200);
            case 2: return r.nextLong();
            case 3: return r.nextDouble() * 1e20;
            case 4: return r.nextBoolean();
            case 5: return new JSONArray().put("x").put(r.nextInt(3));
            case 6: return new JSONArray().put("x");
            case 7: return new JSONObject().put("a", 1);
            case 8: return "";
            case 9: return "0" + r.nextInt(10) + ":30";
            case 10: return times("\u0001\uD83D\u202E", r.nextInt(300)) + "t1";
            default: return times("ab ", r.nextInt(300));
        }
    }
}
