package com.musenative.app;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The commands Muse can call on this Echo: what they are called, how they are described to it, and what they do. */
final class Commands implements CommandRunner {
    static final String VERSION = "1.0.0";
    static final int PANEL_ITEMS = 8, PANEL_ITEM = 120;

    /** A full-screen answer. */
    static final class Panel {
        final String title, text;
        final List<String> items;
        final int seconds;
        Panel(String title, String text, List<String> items, int seconds) {
            this.title = title; this.text = text; this.items = items; this.seconds = seconds;
        }
    }

    /** Called on the thread that runs the command. */
    interface Device { void show(Panel p); void volume(int percent); }

    private final Board board;
    private final Timers timers;
    private final Device device;
    private final Board.Clock clock;
    private final ZoneId zone;
    private final long startedAt = System.nanoTime();     // not the clock: that one jumps when the network sets it

    Commands(Board b, Timers t, Device d, Board.Clock clock, ZoneId zone) {
        board = b; timers = t; device = d; this.clock = clock; this.zone = zone;
    }

    // ---- running

    public JSONObject run(String command, JSONObject params) {
        String error;
        try {
            JSONObject payload = dispatch(command == null ? "" : command, params == null ? new JSONObject() : params);
            return new JSONObject().put("ok", true).put("payload", payload);
        } catch (Board.Bad e) {
            error = e.getMessage();
        } catch (Exception | StackOverflowError e) {
            error = "The Echo could not do this because of an internal error (" + e.getClass().getSimpleName() + ").";
        }
        try { return new JSONObject().put("ok", false).put("error", error); }
        catch (JSONException e) { return new JSONObject(); }
    }

    private JSONObject dispatch(String command, JSONObject p) throws Board.Bad, JSONException {
        switch (command) {
            case "dashboard.calendar": board.calendar(p); return shown();
            case "dashboard.checklist": board.checklist(p); return shown();
            case "dashboard.card": board.card(p); return shown();
            case "dashboard.remove": board.remove(p); return shown();
            case "dashboard.refreshed": board.refreshed(p); return shown();
            case "dashboard.get": return board.describe().put("timers", timerList());
            case "screen.show": return show(p);
            case "timer.set": return setTimer(p);
            case "timer.list": return timerState();
            case "timer.cancel": return cancelTimer(p);
            case "volume.set": {
                int percent = (int) whole(p, "percent", 0, 100, null);
                device.volume(percent);
                return new JSONObject().put("percent", percent);
            }
            case "device.health":
                return new JSONObject().put("uptime_s", (System.nanoTime() - startedAt) / 1_000_000_000L).put("version", VERSION);
            case "device.guide":
                return new JSONObject().put("format", "markdown").put("guide", Guide.TEXT);
            default:
                throw new Board.Bad("This Echo has no such command; it has " + names() + ".");
        }
    }

    private static String names() throws JSONException {
        List<String> all = new ArrayList<String>();
        for (java.util.Iterator<String> i = describeAll().keys(); i.hasNext(); ) all.add(i.next());
        Collections.sort(all);
        StringBuilder b = new StringBuilder();
        for (String s : all) b.append(b.length() == 0 ? "" : ", ").append(s);
        return b.toString();
    }

    /** What is on the dashboard after a change, so that Muse sees at once when that is not what it meant. */
    private JSONObject shown() throws JSONException {
        Board.Snapshot s = board.snapshot();
        JSONArray ids = new JSONArray();
        for (Board.Card c : s.cards) ids.put(c.id);
        return new JSONObject().put("events", s.events.size()).put("cards", ids);
    }

    private JSONObject show(JSONObject p) throws Board.Bad, JSONException {
        String title = Board.cut(Board.need(p, "title", "", Integer.MAX_VALUE), Board.TITLE);
        Object t = Board.get(p, "text");
        if (t != null && !(t instanceof String)) throw new Board.Bad("text must be a string.");
        String text = t == null ? "" : Board.clean((String) t, true);
        if (text.length() > Board.TEXT) throw new Board.Bad("text is longer than " + Board.TEXT + " characters: shorten it, or put parts of it in items.");
        JSONArray a = Board.array(p, "items", PANEL_ITEMS, "show the rest with a second screen.show");
        List<String> items = new ArrayList<String>();
        for (int i = 0; a != null && i < a.length(); i++) {
            if (!(a.opt(i) instanceof String)) throw new Board.Bad("items[" + i + "] must be a string.");
            String s = Board.clean((String) a.opt(i), false);
            if (s.length() > PANEL_ITEM) throw new Board.Bad("items[" + i + "] is longer than " + PANEL_ITEM + " characters.");
            if (!s.isEmpty()) items.add(s);
        }
        int seconds = (int) whole(p, "seconds", 5, 300, 30L);
        device.show(new Panel(title, text, Collections.unmodifiableList(items), seconds));
        return new JSONObject().put("seconds", seconds);
    }

    // ---- timers

    private JSONObject setTimer(JSONObject p) throws Board.Bad, JSONException {
        String at = Board.line(p, "at", ""), label = Board.line(p, "label", "");
        boolean seconds = Board.get(p, "seconds") != null;
        if (seconds == !at.isEmpty()) throw new Board.Bad("Send exactly one of seconds (a countdown) and at (a clock time).");
        long now = clock.now(), due = seconds ? now + 1000 * whole(p, "seconds", 1, 86400, null) : dueAt(p, at, now);
        return timer(timers.set(due, label, !seconds), clock.now());
    }

    private long dueAt(JSONObject p, String at, long now) throws Board.Bad {
        if (Board.HHMM.matcher(at).matches()) return next(Board.clockTime(at, "at"), now);
        Board.When w;
        try { w = Board.when(p, "at", ""); }
        catch (Board.Bad e) { throw new Board.Bad("at \"" + Board.cut(at, 40) + "\" is neither a 24-hour time such as \"07:30\" nor an ISO 8601 date and time such as \"2026-12-30T07:30\"."); }
        if (w.time == null) throw new Board.Bad("at needs a time too, such as \"" + w.date + "T07:30\".");
        long due = w.at(zone);
        if (due <= now) throw new Board.Bad("That time has already passed: on the Echo it is " + Board.iso(now, zone) + ".");
        return due;
    }

    /** The next time the clock shows this. When daylight saving skips it, one hour later; in the hour that comes twice, whichever is still ahead. */
    private long next(LocalTime t, long now) {
        LocalDate today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate();
        for (int day = 0; ; day++) {
            ZonedDateTime z = today.plusDays(day).atTime(t).atZone(zone);
            long first = z.toInstant().toEpochMilli(), second = z.withLaterOffsetAtOverlap().toInstant().toEpochMilli();
            if (first > now) return first;
            if (second > now) return second;
        }
    }

    private JSONObject cancelTimer(JSONObject p) throws Board.Bad, JSONException {
        String id = Board.maybe(p, "id", "", Board.ID).toLowerCase(Locale.ROOT);
        boolean all = Board.flag(p, "all", "");
        if (all && !id.isEmpty()) throw new Board.Bad("Send either id or all, not both.");
        List<Timers.Timer> list = timers.list();
        if (!all && id.isEmpty()) {
            if (list.isEmpty()) throw new Board.Bad("No timer or alarm is set.");
            if (list.size() > 1) throw new Board.Bad("There are " + list.size() + " timers, so send the id of one, or all true: " + summary(list) + ".");
            id = list.get(0).id;
        }
        int n = timers.cancel(all ? null : id);
        if (n == 0 && !all) throw new Board.Bad(list.isEmpty() ? "No timer or alarm is set." : "There is no timer with that id; there is " + summary(list) + ".");
        return timerState().put("cancelled", n);
    }

    private String summary(List<Timers.Timer> list) {
        StringBuilder b = new StringBuilder();
        for (Timers.Timer t : list) {
            String when = Board.iso(t.due, zone);
            b.append(b.length() == 0 ? "" : ", ").append(t.id).append(" (").append(t.label.isEmpty() ? "" : t.label + ", ")
                .append(t.ringing ? "ringing" : "due " + when.substring(0, 16)).append(')');
        }
        return b.toString();
    }

    private JSONObject timerState() throws JSONException {
        return new JSONObject().put("now", Board.iso(clock.now(), zone)).put("timers", timerList());
    }

    private JSONArray timerList() throws JSONException {
        long now = clock.now();
        JSONArray a = new JSONArray();
        for (Timers.Timer t : timers.list()) a.put(timer(t, now));
        return a;
    }

    private JSONObject timer(Timers.Timer t, long now) throws JSONException {
        return new JSONObject().put("id", t.id).put("label", t.label).put("kind", t.clock ? "alarm" : "timer").put("due", Board.iso(t.due, zone))
            .put("seconds_left", Math.max(0, (t.due - now + 500) / 1000)).put("ringing", t.ringing);
    }

    /** A whole number; without a fallback it is required. */
    private static long whole(JSONObject o, String key, long min, long max, Long fallback) throws Board.Bad {
        Object v = Board.get(o, key);
        if (v == null && fallback != null) return fallback;
        double d = v instanceof Number ? ((Number) v).doubleValue() : Double.NaN;
        if (!(d >= min && d <= max) || d != Math.rint(d)) throw new Board.Bad(key + " must be a whole number from " + min + " to " + max + ", without quotes.");
        return (long) d;
    }

    // ---- what Muse is told about them

    public JSONObject specs() throws JSONException { return describeAll(); }

    private static JSONObject describeAll() throws JSONException {
        return new JSONObject()
            .put("dashboard.calendar", spec(
                "Shows the owner's calendar on this Echo's always-on dashboard. Each call replaces all events on the screen, so always send the full set: every event of today "
                + "(also the ones already over) and of the next 6 days. Call it when the Echo asks for a refresh, and whenever an event in that range is added, moved or cancelled. "
                + "Returns {\"events\":n,\"cards\":[ids]}: the number of events now shown (those that ended before today are left out) and the cards on the screen. "
                + "On an error nothing has changed: correct it and send everything again.",
                "events", "array",
                "At most 60 objects {title, start, end?, all_day?, place?}. Example: [{\"title\":\"Dentist\",\"start\":\"2026-12-29T14:30:00-05:00\",\"end\":\"2026-12-29T15:15:00-05:00\",\"place\":\"12 Main St\"},"
                + "{\"title\":\"Ski trip\",\"start\":\"2026-12-30\",\"end\":\"2027-01-02\"}]. start and end are ISO 8601 strings with a UTC offset; without an offset they are the Echo's local time. "
                + "A date without a time makes an all-day event whose end is the day AFTER its last day, as in Google Calendar (the ski trip ends on January 1); leave end out for a single day. "
                + "An event with a time but no end lasts 1 hour. all_day is a boolean, needed only when an all-day event has times in start. Titles and places are cut at 80 characters. "
                + "[] means nothing is planned.",
                "?problem", "string",
                "Only if a calendar could not be read: what is wrong, for the owner to read, at most 80 characters, such as \"Google Calendar isn't connected\". "
                + "Never send [] for a calendar you could not read without this."))
            .put("dashboard.checklist", spec(
                "Shows a checklist for one day, such as medicine or habits, with a round check mark for each item. The owner may decide by it whether to take a medicine, so it must be true: "
                + "take done from the record in the owner's Space for exactly that day, never guess it and never carry it over from the day before. If you cannot read the record, do not call this; "
                + "name the list in dashboard.refreshed instead. Call it when the Echo asks for a refresh, right after the owner says something on the list was taken or done (update the Space first), "
                + "and after a chat message from this Echo that the owner tapped an item. Each call replaces the whole list with the same id, so always send every item. "
                + "After midnight the screen shows nothing on it as done until you send the new day's list. At most 8 checklists and cards together. "
                + "Returns {\"events\":n,\"cards\":[ids]}, what is now on the screen. On an error nothing has changed.",
                "id", "string", "Your fixed name for this list, at most 64 characters, such as \"medicine\". Use the same one every time and for each Space its own.",
                "title", "string", "Heading, such as \"Medicine\". At most 80 characters.",
                "items", "array",
                "1 to 20 objects {text, done, time?, detail?, done_at?, id?} in the order to show. Example: [{\"text\":\"Vitamin D\",\"detail\":\"1 tablet with food\",\"time\":\"08:00\",\"done\":true,\"done_at\":\"2026-12-29T08:05:00-05:00\"},"
                + "{\"text\":\"Magnesium\",\"time\":\"21:30\",\"done\":false}]. done is required and must be the boolean true or false, not a string: true only if the record says it was done on that day. "
                + "time: when it is due, 24-hour HH:MM local time. done_at: ISO 8601, when it was done; it may not be before the list's day. text: at most 400 characters, best under 40. "
                + "detail: a short addition such as the dose, at most 80. id: optional, made from the text if missing; messages about taps name it.",
                "?day", "string", "YYYY-MM-DD, the day this record is for in the owner's time zone. Always send it; if missing, the Echo takes today. A day that has not begun is refused."))
            .put("dashboard.card", spec(
                "Shows a small card with a short plain text from one of the owner's Spaces, for things useful at a glance today: a shopping list, a package on its way, tonight's dinner. "
                + "It stays until you replace it (same id) or remove it, so update it when its Space changes and remove it when it is no longer true. "
                + "For things that get ticked off daily use dashboard.checklist. An id that belongs to a checklist replaces that checklist. At most 8 checklists and cards together. "
                + "Returns {\"events\":n,\"cards\":[ids]}, what is now on the screen.",
                "id", "string", "Your fixed name for this card, at most 64 characters, such as \"groceries\".",
                "title", "string", "Heading. At most 80 characters.",
                "text", "string", "Plain text without Markdown, at most 400 characters; line breaks are kept. Two or three short lines read best."))
            .put("dashboard.remove", spec(
                "Takes one checklist or card off the dashboard. It changes nothing in the owner's Spaces. Returns {\"events\":n,\"cards\":[ids]}, what is still on the screen. An unknown id is an error that lists the ids there are.",
                "id", "string", "The id it was sent with."))
            .put("dashboard.refreshed", spec(
                "Ends a refresh. Call it once, as the last command, after the Echo asked for a refresh in the chat and you have sent the calendar, checklists and cards, also when some of them failed. "
                + "The screen then shows the time as last updated; without this call the Echo takes the refresh as failed and asks again.",
                "?problems", "array", "What could not be read or sent, for the owner to see: at most 3 strings of at most 80 characters, such as [\"Google Calendar isn't connected\"]. Leave it out if all went well."))
            .put("dashboard.get", spec(
                "Returns what the dashboard shows now: {\"now\",\"timezone\",\"calendar\":{\"updated\",\"events\":n,\"problem\"?},\"cards\":[{\"id\",\"title\",\"checklist\":true,\"day\",\"is_today\",\"updated\","
                + "\"items\":[{\"id\",\"text\",\"done\",\"waiting\"}]}, or {\"id\",\"title\",\"checklist\":false,\"text\",\"updated\"}],\"timers\":[as in timer.list]}. "
                + "Use it to find the ids in use and the Echo's time zone. It is only a copy: never fill in a Space from it. waiting true means the owner tapped the item and the screen still waits for you "
                + "to record it and send the list again; owner_wants_done then says what the owner tapped. A checklist with is_today false is from an earlier day and has no done: send today's."))
            .put("screen.show", spec(
                "Shows an answer in large type over the whole screen for a while; then the dashboard returns by itself. For what is better seen than heard while you talk with the owner: recipe steps, a list, "
                + "a comparison, an address. A new call replaces the one before, and nothing is kept: use dashboard.card for what should stay. Returns {\"seconds\":n}.",
                "title", "string", "Heading. At most 80 characters.",
                "?text", "string", "Plain text without Markdown, at most 400 characters; line breaks are kept.",
                "?items", "array", "Up to 8 strings of at most 120 characters, shown as a list under the text: [\"2 eggs\",\"200 g flour\"].",
                "?seconds", "integer", "How long it stays, 5 to 300, default 30. Allow time to read; 120 or more for a recipe."))
            .put("timer.set", spec(
                "Sets a timer or alarm that rings on this Echo, for \"set a timer for 10 minutes\" or \"wake me at 7\". Send exactly one of seconds and at. It rings until the owner touches the screen or says \"Hey Muse\", for 5 minutes at most. "
                + "It rings once: set it again for another day. At most 12 at a time. Returns {\"id\",\"label\",\"kind\",\"due\",\"seconds_left\",\"ringing\"}; tell the owner the time in due.",
                "?seconds", "integer", "Countdown from now, 1 to 86400 (600 = 10 minutes).",
                "?at", "string", "Clock time: \"07:30\", 24-hour local time, for the next time the clock shows it (today or tomorrow), or an ISO 8601 date and time such as \"2026-12-31T07:30\", at most a year ahead.",
                "?label", "string", "What it is for, shown while it runs and rings, such as \"Pasta\". At most 60 characters."))
            .put("timer.list", spec(
                "Returns the timers and alarms on this Echo, the next one first: {\"now\",\"timers\":[{\"id\":\"t1\",\"label\":\"Pasta\",\"kind\":\"timer\" or \"alarm\",\"due\":ISO 8601,\"seconds_left\":n,\"ringing\":boolean}]}."))
            .put("timer.cancel", spec(
                "Cancels a timer or alarm, or stops it when it is ringing. With neither id nor all it cancels the only one there is; if there are several, the error lists them. "
                + "Returns {\"cancelled\":n,\"now\",\"timers\":[the ones left]}.",
                "?id", "string", "Which one, such as \"t2\", from timer.set or timer.list.",
                "?all", "boolean", "true cancels every timer and alarm."))
            .put("volume.set", spec(
                "Sets the loudness of this Echo's speaker. Only when the owner asks for it. Timers and alarms always ring at 40 percent or more. Returns {\"percent\":n}.",
                "percent", "integer", "0 (silent, except for timers and alarms) to 100."))
            .put("device.health", spec("Returns {\"uptime_s\",\"version\"}: for how many seconds the app on this Echo has been running, and its version."))
            .put("device.guide", spec("How to use this Echo's dashboard well, as Markdown: what is on the screen, when to send what, how taps and refreshes work, and the limits. Read it before the first use."));
    }

    /** Then name, type and description of each parameter; "?" marks an optional one. */
    private static JSONObject spec(String description, String... params) throws JSONException {
        JSONObject required = new JSONObject(), optional = new JSONObject();
        for (int i = 0; i < params.length; i += 3) {
            boolean opt = params[i].startsWith("?");
            (opt ? optional : required).put(opt ? params[i].substring(1) : params[i],
                new JSONObject().put("type", params[i + 1]).put("description", params[i + 2]));
        }
        return new JSONObject().put("description", description).put("required", required).put("optional", optional);
    }
}
