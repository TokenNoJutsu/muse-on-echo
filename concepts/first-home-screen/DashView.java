package com.musenative.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The whole screen, drawn in a 960 x 480 space. Clock on the left, what is left of the day on the right, and the day
 * itself as a strip along the bottom: events and medicine sit on it at their hour. During a conversation the same strip
 * is Muse's voice.
 */
final class DashView extends View {
    interface Listener {
        void talk();                               // start or end a conversation
        void tapItem(String cardId, String itemId);
        void refresh();
        void cancelTimer(String id);
        void stopRinging();
        void closePanel();
    }
    static final int IDLE = 0, CONNECTING = 1, LISTENING = 2, THINKING = 3, SPEAKING = 4;
    private static final float W = 960, H = 480, LEFT = 40, RIGHT = 920, LIST = 424, LIST_TOP = 30, LIST_BOTTOM = 372, STRIP = 418;

    private final Listener on;
    private final ZoneId zone;
    private final Typeface regular, medium, bold;
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF box = new RectF();
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US), WEEKDAY = DateTimeFormatter.ofPattern("EEEE", Locale.US),
        SHORT_DAY = DateTimeFormatter.ofPattern("EEE", Locale.US), DATE = DateTimeFormatter.ofPattern("MMM d", Locale.US);
    private static final long HOUR = 3600 * 1000L, WRITTEN = 1798502400000L;      // December 29, 2026: no clock that says an earlier time is set

    // what to show
    private Board.Snapshot board;
    private Weather.Now weather;
    private List<Timers.Timer> timers = new ArrayList<Timers.Timer>();
    private Commands.Panel panel;
    private String status = "", notice = "";
    private boolean statusMatters;                 // something does not work: more important than a second timer
    private long noticeUntil, volumeUntil;
    private int volume, asking, call = IDLE;
    private boolean darkRoom, clockOnly;
    private AudioIo audio;
    private StringBuilder words = new StringBuilder();
    private boolean wordsEnded;
    private long pretendNow;                       // preview only

    // drawing state
    private Sky sky = Sky.at(720, -1, -1, 0, false);
    private Shader skyShader; private Sky skyShaderFor;
    private float scroll, scrollMax, wave, level;
    private final List<Hit> hits = new ArrayList<Hit>();
    private static final class Hit { RectF at; Runnable run; }

    DashView(Context c, Listener l, ZoneId zone) {
        super(c);
        on = l; this.zone = zone;
        regular = face(c, 400); medium = face(c, 550); bold = face(c, 700);
        line.setStyle(Paint.Style.STROKE); line.setStrokeCap(Paint.Cap.ROUND); line.setStrokeJoin(Paint.Join.ROUND);
        slop = ViewConfiguration.get(c).getScaledTouchSlop() * 5 / 2;       // one slop is 1.3 mm here: a finger that rolls a little is still a tap
        setContentDescription("Dashboard");
    }
    private static Typeface face(Context c, int weight) {
        try {
            Typeface t = new Typeface.Builder(c.getAssets(), "fonts/FamiljenGrotesk.ttf").setFontVariationSettings("'wght' " + weight).setWeight(weight).build();
            if (t != null) return t;
        } catch (RuntimeException e) { android.util.Log.w("MuseNative", "font: " + e); }
        return weight > 450 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT;
    }

    // ---- setters, all on the main thread ----
    void audio(AudioIo a) { audio = a; }
    void board(Board.Snapshot s) { board = s; invalidate(); }
    void weather(Weather.Now w) { weather = w; invalidate(); }
    void timers(List<Timers.Timer> t) { timers = t; invalidate(); }
    void panel(Commands.Panel p) { panel = p; scroll = 0; invalidate(); }
    boolean hasPanel() { return panel != null; }
    void status(String s, boolean matters) { if (!s.equals(status) || matters != statusMatters) { status = s; statusMatters = matters; invalidate(); } }
    void notice(String s, long ms) { notice = s; noticeUntil = up() + ms; invalidate(); }
    void asking(int state) { if (state != asking) { asking = state; invalidate(); } }
    void dark(boolean dark, boolean onlyClock) { if (dark != darkRoom || onlyClock != clockOnly) { darkRoom = dark; clockOnly = onlyClock; invalidate(); } }
    boolean clockOnly() { return clockOnly; }
    void volume(int percent) { volume = percent; volumeUntil = up() + 2500; invalidate(); }
    void pretend(long now) { pretendNow = now; invalidate(); }
    void call(int phase) {
        if (phase == call) return;
        if (call == IDLE) { words.setLength(0); wordsEnded = false; }
        call = phase; invalidate();
    }
    void words(String t, boolean whole) {
        if (whole) { wordsEnded = true; return; }              // the pieces already hold it
        if (wordsEnded) { words.setLength(0); wordsEnded = false; }
        words.append(t);
        if (words.length() > 4000) words.delete(0, words.length() - 3000);
        invalidate();
    }

    private static long up() { return android.os.SystemClock.uptimeMillis(); }      // for everything that waits: the wall clock jumps when it is set
    private long now() { return pretendNow != 0 ? pretendNow : System.currentTimeMillis(); }
    private ZonedDateTime time(long at) { return Instant.ofEpochMilli(at).atZone(zone); }
    static String clock(ZonedDateTime t) { int h = t.getHour() % 12; return (h == 0 ? 12 : h) + (t.getMinute() < 10 ? ":0" : ":") + t.getMinute(); }
    static String ampm(ZonedDateTime t) { return clock(t) + (t.getHour() < 12 ? " am" : " pm"); }
    private String minuteText(int m) { int h = m / 60 % 12; return (h == 0 ? 12 : h) + (m % 60 < 10 ? ":0" : ":") + m % 60 + (m < 720 ? " am" : " pm"); }

    /** A day in as few words as leave no doubt; empty for the next 24 hours. */
    private String dayOf(long at, long now) { return at - now < 24 * HOUR ? "" : (at - now < 6 * 24 * HOUR ? SHORT_DAY : DATE).format(time(at)) + " "; }
    /** "at 7:05 pm", "on Sunday at 7:05 pm", "on Dec 20". */
    private String since(long at, long now) {
        LocalDate d = time(at).toLocalDate(), today = time(now).toLocalDate();
        return d.equals(today) ? "at " + ampm(time(at)) : d.isAfter(today.minusDays(7)) ? "on " + WEEKDAY.format(d) + " at " + ampm(time(at)) : "on " + DATE.format(d);
    }
    /** The Echo has no clock battery. After a power cut it shows an old time until the internet sets it, and nothing that depends on the time can be trusted. */
    private boolean clockUnset(long now) {
        if (now < WRITTEN) return true;
        if (board == null) return false;
        long newest = Math.max(board.calendarAt, board.refreshedAt);
        for (Board.Card k : board.cards) newest = Math.max(newest, k.updatedAt);
        return newest > now + 600000;
    }

    // ---- drawing ----
    private boolean unset;
    @Override protected void onDraw(Canvas c) {
        long now = now(); ZonedDateTime t = time(now);
        unset = clockUnset(now);
        int m = mode(); if (m != mode) { settle = m == 1 ? 400 : mode == 1 ? 2000 : 900; mode = m; modeAt = up(); }
        int minute = t.getHour() * 60 + t.getMinute();
        sky = Sky.at(minute, weather == null ? -1 : weather.sunrise, weather == null ? -1 : weather.sunset, weather == null ? 0 : weather.code, darkRoom);
        c.save();
        c.scale(getWidth() / W, getHeight() / H);
        if (skyShaderFor != sky) { skyShaderFor = sky; skyShader = new LinearGradient(0, 0, 0, H, sky.top, sky.bottom, Shader.TileMode.CLAMP); }
        // a shader is drawn with the paint's own opacity, so reset it first
        fill.setColor(0xFF000000); fill.setShader(skyShader); c.drawRect(0, 0, W, H, fill); fill.setShader(null);
        hits.clear();

        Timers.Timer ringing = null;
        for (Timers.Timer x : timers) if (x.ringing) { ringing = x; break; }
        if (ringing != null) drawRinging(c, ringing);
        else if (clockOnly && call == IDLE && panel == null) drawNight(c, t);
        else {
            if (panel != null && call == IDLE) drawPanel(c, t);
            else {
                drawClock(c, t, now);
                if (panel != null) drawPanel(c, t);
                else if (call != IDLE) drawWords(c);
                else drawDay(c, t, now, minute);
            }
            if (call != IDLE) drawVoice(c);
            else if (up() < volumeUntil) drawVolume(c);
            else drawStrip(c, t, minute);
        }
        c.restore();
        if (call != IDLE) postInvalidateOnAnimation();
    }

    private void say(Canvas c, String s, float x, float y, float size, Typeface f, int colour) { text.setTypeface(f); text.setTextSize(size); text.setColor(colour); c.drawText(s, x, y, text); }
    private void sayRight(Canvas c, String s, float x, float y, float size, Typeface f, int colour) { text.setTypeface(f); text.setTextSize(size); text.setColor(colour); c.drawText(s, x - text.measureText(s), y, text); }
    private float width(String s, float size, Typeface f) { text.setTypeface(f); text.setTextSize(size); return text.measureText(s); }
    private String fit(String s, float size, Typeface f, float room) { text.setTypeface(f); text.setTextSize(size); return TextUtils.ellipsize(s, text, Math.max(0, room), TextUtils.TruncateAt.END).toString(); }
    private void hit(float l, float t, float r, float b, Runnable run) { Hit h = new Hit(); h.at = new RectF(l, t, r, b); h.run = run; hits.add(h); }
    private final Runnable talk = new Runnable() { public void run() { on.talk(); } };

    private void drawClock(Canvas c, ZonedDateTime t, long now) {
        String s = clock(t);
        float size = s.length() > 4 ? 138 : 158;
        text.setLetterSpacing(-0.03f);
        say(c, s, LEFT - 6, 148, size, medium, unset ? sky.faint : sky.ink);
        text.setLetterSpacing(0);
        say(c, unset ? "Setting the clock" : DAY.format(t), LEFT, 200, 29, medium, sky.ink);
        float y = 243;
        if (weather != null && now - weather.at < 3 * 3600 * 1000L) {
            drawWeather(c, LEFT + 17, y - 10, weather.code, sky.phase == Sky.NIGHT || sky.phase == Sky.DARK_ROOM);
            String w = Math.round(weather.temp) + "° " + Weather.words(weather.code).toLowerCase(Locale.US);
            say(c, w, LEFT + 46, y, 26, medium, sky.ink);
            String more = "High " + Math.round(weather.high) + "°, low " + Math.round(weather.low) + "°" + (weather.rain >= 30 ? ", " + weather.rain + "% rain" : "");
            if (weather.rain >= 30 && weather.high <= (weather.fahrenheit ? 34 : 1)) more = more.replace("rain", "snow");
            say(c, more, LEFT + 46, y + 30, 22, regular, sky.soft);
        }
        // running timers take the place of the hint, unless it has something to say
        boolean noticed = up() < noticeUntil, unsaved = unsaved(), matters = noticed || statusMatters || unsaved;
        boolean tight = call == IDLE && matters && timers.size() > 1;                    // two timers and something that must be said
        int shown = 0, room = 2;
        for (final Timers.Timer x : timers) {
            if (shown == room) break;
            float ty = tight ? 305 + shown * 31 : 324 + shown * 34;
            String left = x.clock ? dayOf(x.due, now) + ampm(time(x.due)) : remaining(x.due - System.currentTimeMillis());
            int more = shown == room - 1 ? timers.size() - room : 0;
            String tail = more > 0 ? ", +" + more + " more" : "", key = "timer " + x.id;
            float lw = width(left, 28, bold), tw = width(tail, 24, regular);
            say(c, left, LEFT, ty, 28, bold, sky.due);
            String what = armed(key) ? "Tap again to cancel" : fit(x.label.isEmpty() ? (x.clock ? "Alarm" : "Timer") : x.label, 24, regular, 330 - lw - tw) + tail;
            say(c, what, LEFT + lw + 12, ty, 24, regular, sky.ink);
            hit(LEFT, ty - 28, 400, ty + 8, new Runnable() { public void run() { if (twice(key)) on.cancelTimer(x.id); } });
            shown++;
        }
        if (call == IDLE && (shown < 2 || tight)) {
            StaticLayout l = lines(noticed ? notice : statusMatters || !unsaved ? status : "Muse did not save it. Tap it again", 22, regular, sky.soft, 360, shown == 0 ? 2 : 1);
            c.save(); c.translate(LEFT, (tight ? 370 : 364) - l.getHeight()); l.draw(c); c.restore();
        }
        hit(0, 0, LIST - 20, 290, talk);
        if (shown == 0) hit(0, 290, LIST - 20, 385, talk);
    }
    private boolean unsaved() {
        if (board != null) for (Board.Card k : board.cards) if (k.current) for (Board.Item i : k.items) if (i.waiting == 2) return true;
        return false;
    }
    private static String remaining(long ms) {
        long s = Math.max(0, (ms + 999) / 1000), h = s / 3600, m = s / 60 % 60;
        return h > 0 ? h + (m < 10 ? ":0" : ":") + m + (s % 60 < 10 ? ":0" : ":") + s % 60 : m + (s % 60 < 10 ? ":0" : ":") + s % 60;
    }
    private StaticLayout lines(String s, float size, Typeface f, int colour, float room, int max) {
        text.setTypeface(f); text.setTextSize(size); text.setColor(colour);
        return StaticLayout.Builder.obtain(s, 0, s.length(), new TextPaint(text), (int) room).setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(0, 1.08f).setMaxLines(max).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false).build();
    }

    private void drawWeather(Canvas c, float x, float y, int code, boolean night) {
        line.setStrokeWidth(3); line.setColor(sky.ink); fill.setColor(sky.ink);
        boolean cloud = code >= 2, sun = code <= 2;
        if (sun) {
            float sx = cloud ? x + 6 : x, sy = cloud ? y - 6 : y, r = cloud ? 7 : 9;
            if (night) { path.reset(); path.addCircle(sx, sy, r + 2, Path.Direction.CW); Path bite = new Path(); bite.addCircle(sx + r * 0.7f, sy - r * 0.5f, r + 1, Path.Direction.CW); path.op(bite, Path.Op.DIFFERENCE); c.drawPath(path, fill); }
            else { c.drawCircle(sx, sy, r, fill); if (!cloud) for (int i = 0; i < 8; i++) { double a = i * Math.PI / 4; c.drawLine(sx + 13 * (float) Math.cos(a), sy + 13 * (float) Math.sin(a), sx + 17 * (float) Math.cos(a), sy + 17 * (float) Math.sin(a), line); } }
        }
        if (cloud) {
            float cy = code > 3 ? y - 3 : y + 2;
            path.reset(); path.addCircle(x - 7, cy + 3, 7, Path.Direction.CW);
            Path p = new Path(); p.addCircle(x + 1, cy - 2, 9, Path.Direction.CW); path.op(p, Path.Op.UNION);
            p.reset(); p.addCircle(x + 9, cy + 3, 7, Path.Direction.CW); path.op(p, Path.Op.UNION);
            p.reset(); p.addRect(x - 7, cy + 2, x + 9, cy + 10, Path.Direction.CW); path.op(p, Path.Op.UNION);
            if (code == 2) { fill.setColor(sky.soft); }
            c.drawPath(path, fill);
            if (code == 45 || code == 48) { c.drawLine(x - 11, y + 13, x + 11, y + 13, line); }
            else if (code >= 71 && code <= 77 || code == 85 || code == 86) for (int i = -1; i <= 1; i++) c.drawCircle(x + i * 8, y + 14, 2.2f, fill);
            else if (code >= 95) { path.reset(); path.moveTo(x + 2, y + 8); path.lineTo(x - 3, y + 14); path.lineTo(x + 3, y + 14); path.lineTo(x - 1, y + 20); c.drawPath(path, line); }
            else if (code >= 51) for (int i = -1; i <= 1; i++) c.drawLine(x + i * 8, y + 11, x + i * 8 - 2, y + 17, line);
        }
    }

    // ---- the day, right side ----
    private float y;                      // running position while laying out the list
    private void drawDay(Canvas c, ZonedDateTime t, long now, int minute) {
        c.save(); c.clipRect(LIST - 20, 0, W, LIST_BOTTOM + 8);
        y = LIST_TOP - scroll;
        if (unset) {
            heading(c, "Today", ""); paragraph(c, "After a power cut the Echo gets the time from the internet. Your day is back as soon as it has.", false);
            scrollMax = scroll = 0; c.restore();
            return;
        }
        LocalDate today = t.toLocalDate();
        List<Board.Card> later = new ArrayList<Board.Card>();
        if (board != null) for (Board.Card k : board.cards) if (k.checklist) { if (settled(k)) later.add(k); else checklist(c, k, minute); }
        events(c, today, now);
        for (Board.Card k : later) settledRow(c, k);
        if (board != null) for (Board.Card k : board.cards) if (!k.checklist) card(c, k, today);
        footer(c, now);
        float height = y + scroll - LIST_TOP;
        float max = Math.max(0, height - (LIST_BOTTOM - LIST_TOP));
        if (max != scrollMax || scroll > max) { scrollMax = max; scroll = Math.min(scroll, max); postInvalidate(); }      // what can be tapped depends on it
        c.restore();
        if (scrollMax - scroll > 1) fade(c, LIST - 20);
        if (scrollMax > 1) {              // how far down the list goes
            float all = LIST_BOTTOM - LIST_TOP, bar = Math.max(30, all * all / (all + scrollMax)), top = LIST_TOP + (all - bar) * scroll / scrollMax;
            fill.setColor(Sky.alpha(sky.ink, 0.28f)); box.set(936, top, 941, top + bar); c.drawRoundRect(box, 3, 3, fill);
        }
    }
    /** Text running past the bottom sinks into the sky instead of being cut in half. */
    private void fade(Canvas c, float left) {
        float a = LIST_BOTTOM - 46, b = LIST_BOTTOM + 9; int end = Sky.mix(sky.top, sky.bottom, b / H);
        fill.setColor(0xFF000000); fill.setShader(new LinearGradient(0, a, 0, b - 12, end & 0xFFFFFF, end, Shader.TileMode.CLAMP)); c.drawRect(left, a, W, b, fill); fill.setShader(null);
    }
    private boolean settled(Board.Card k) {
        if (!k.current || k.items.isEmpty()) return false;
        for (Board.Item i : k.items) if (!i.done || i.waiting != 0) return false;
        return true;
    }
    /** The second part says how far the first can be trusted, so it is never what gets cut. */
    private void heading(Canvas c, String s, String so) { y += 24; say(c, fit(s, 23, medium, RIGHT - LIST - width(so, 23, medium)) + so, LIST, y, 23, medium, sky.soft); y += 10; }

    private void checklist(Canvas c, final Board.Card k, int minute) {
        heading(c, k.title, k.current ? "" : ", waiting for today\u2019s list");
        float sides = Math.max(width("12:00 am", 24, medium), width("Not saved", 24, medium));
        for (final Board.Item i : k.items) {
            final String key = k.id + "/" + i.id;
            float top = y, mid = y + 28;
            boolean late = k.current && !i.done && i.waiting == 0 && i.minute >= 0 && minute >= i.minute;
            if (k.current) tick(c, LIST + 17, mid, i, late);
            else { line.setStrokeWidth(3.5f); line.setColor(sky.faint); c.drawLine(LIST + 11, mid, LIST + 23, mid, line); }       // yesterday's: nothing to read off or to tap
            String side = !k.current ? "" : i.waiting == 1 ? !i.wanted ? "Undoing" : key.equals(tapped) && up() - tappedAt < Refresher.TAP_WAIT_MS ? "Undo" : "Saving" : i.waiting == 2 ? "Not saved"
                : i.done ? armed(key) ? "Undo?" : i.doneAt > 0 ? ampm(time(i.doneAt)) : "Done" : i.minute >= 0 ? minuteText(i.minute) : "";       // the hour it was due is not the hour it was taken
            int col = i.waiting == 2 || late ? sky.due : i.done && i.waiting == 0 ? sky.ok : sky.soft, ink = !k.current || i.done ? sky.soft : sky.ink;
            sayRight(c, side, RIGHT, mid + 9, 24, medium, col);
            float room = RIGHT - LIST - 48 - (k.current ? sides + 16 : 0);      // the same for every text there, or a tap would move the rows below
            String name = i.detail.isEmpty() ? i.text : i.text + ", " + i.detail;
            if (width(name, 30, medium) <= room) say(c, name, LIST + 48, mid + 10, 30, medium, ink);
            else {                                                  // a dose must never be cut off
                float ty = y + 10;
                StaticLayout l = lines(i.text, 27, medium, ink, room, 6);
                c.save(); c.translate(LIST + 48, ty); l.draw(c); c.restore(); ty += l.getHeight();
                if (!i.detail.isEmpty()) { l = lines(i.detail, 23, regular, sky.soft, RIGHT - LIST - 48, 4); c.save(); c.translate(LIST + 48, ty + 2); l.draw(c); c.restore(); ty += l.getHeight() + 2; }
                y = Math.max(y, ty + 10 - 56);
            }
            y += 56;
            if (k.current) hitItem(top, y, new Runnable() { public void run() { if (!i.done || i.waiting != 0 || undo(key)) tap(k.id, i.id); } });
        }
        y += 10;
    }
    /** An item can only be ticked while it can be read. A touch on one that is half under the edge brings it into view. */
    private void hitItem(float top, float bottom, Runnable run) {
        final float hidden = scrollMax - scroll > 1 ? Math.min(bottom, top + 300) - (LIST_BOTTOM - 28) : 0, above = Math.min(0, top);
        if (hidden > 0 || above < -14) run = new Runnable() { public void run() { scroll = Math.max(0, Math.min(scrollMax, scroll + (hidden > 0 ? hidden + 10 : above - 10))); invalidate(); } };
        hitInList(LIST - 20, top, W, bottom, run);
    }
    private String tapped = ""; private long tappedAt;
    private void tap(String card, String item) { armed = ""; tapped = card + "/" + item; tappedAt = up(); on.tapItem(card, item); }

    // What takes something away (a check mark, a timer) needs a second touch.
    private String armed = ""; private long armedUntil;
    private boolean armed(String key) { return key.equals(armed) && up() < armedUntil; }
    private boolean undo(String key) { if (twice(key)) { noticeUntil = 0; return true; } notice("Tap again to take the check mark off", 4000); return false; }
    private boolean twice(String key) {
        if (armed(key)) { armed = ""; return true; }
        armed = key; armedUntil = up() + 4000; invalidate(); postInvalidateDelayed(4050);
        return false;
    }
    private void tick(Canvas c, float x, float cy, Board.Item i, boolean late) {
        if (i != null && i.waiting == 1) {                         // on its way: a broken ring, never a check mark
            line.setStrokeWidth(3.5f); line.setColor(sky.due); box.set(x - 15, cy - 15, x + 15, cy + 15);
            for (int k = 0; k < 4; k++) c.drawArc(box, k * 90 + 12, 52, false, line);
        } else if (i != null && i.done) {
            fill.setColor(sky.ok); c.drawCircle(x, cy, 17, fill);
            line.setStrokeWidth(4); line.setColor(sky.phase == Sky.NIGHT || sky.phase == Sky.DUSK || sky.phase == Sky.DARK_ROOM ? 0xFF0B2230 : 0xFFFFFFFF);
            path.reset(); path.moveTo(x - 7, cy + 1); path.lineTo(x - 2, cy + 6); path.lineTo(x + 8, cy - 6); c.drawPath(path, line);
        } else { line.setStrokeWidth(3.5f); line.setColor(late || i != null && i.waiting == 2 ? sky.due : sky.soft); c.drawCircle(x, cy, 15, line); }
    }
    private void settledRow(Canvas c, Board.Card k) {
        float mid = y + 24;
        final Board.Item first = k.items.get(0); final String id = k.id, key = id + "/" + first.id;
        boolean one = k.items.size() == 1;
        tick(c, LIST + 17, mid, first, false);
        String side = !one ? "" : armed(key) ? "Undo?" : first.doneAt > 0 ? ampm(time(first.doneAt)) : "Done";
        if (one) sayRight(c, side, RIGHT, mid + 9, 24, medium, sky.ok);
        String s = one ? first.text : k.title, all = one ? "" : k.items.size() == 2 ? ", both done" : ", all " + k.items.size() + " done";
        say(c, fit(s, 27, medium, RIGHT - LIST - 48 - (one ? width(side, 24, medium) + 16 : width(all, 27, medium))) + all, LIST + 48, mid + 9, 27, medium, sky.soft);
        if (one) hitItem(y, y + 50, new Runnable() { public void run() { if (undo(key)) { tap(id, first.id); toTop(); } } });       // it moves up to the open ones
        y += 54;
    }

    private void events(Canvas c, LocalDate today, long now) {
        if (board == null || board.calendarAt == 0) {
            heading(c, "Today", "");
            paragraph(c, board != null && !board.calendarProblem.isEmpty() ? board.calendarProblem : asking == 1 ? "Asking Muse for your calendar." : asking == 2 ? "Muse didn\u2019t answer. Tap here to ask again." : "Your calendar shows up here once Muse sends it.", asking == 2);
            return;
        }
        LocalDate day = null; int rows = 0, todays = 0;
        for (Board.Event e : board.events) if (e.end > now && !time(e.start).toLocalDate().isAfter(today)) todays++;
        boolean old = now - board.calendarAt > 12 * HOUR;             // by then nobody knows whether anything was added
        String asOf = old ? ", as last seen " + since(board.calendarAt, now) : "";
        if (!board.calendarProblem.isEmpty()) { heading(c, "Calendar", ""); paragraph(c, board.calendarProblem, false); }
        else if (todays == 0) {
            heading(c, "Today", ""); y += 36;
            say(c, old ? "No news from your calendar" : "Nothing left on the calendar", LIST, y, 28, medium, sky.ink); y += 20;
            if (old) { y += 12; say(c, "Last seen " + since(board.calendarAt, now), LIST, y, 22, regular, sky.soft); y += 14; }
        }
        for (Board.Event e : board.events) {
            if (e.end <= now) continue;
            LocalDate d = time(e.start).toLocalDate(); if (d.isBefore(today)) d = today;
            if (!d.equals(day)) {
                if (day != null && rows >= 5 || d.isAfter(today.plusDays(6))) break;
                day = d; if (rows > 0 || todays == 0) y += 8;
                heading(c, d.equals(today) ? "Today" : d.equals(today.plusDays(1)) ? "Tomorrow" : WEEKDAY.format(d), rows == 0 && todays > 0 ? asOf : "");
            }
            event(c, e, now, d.equals(today)); rows++;
        }
        y += 6;
    }
    private String until(long end, long now) {
        LocalDate d = time(end - 1).toLocalDate(), today = time(now).toLocalDate();        // midnight belongs to the day that ends with it
        return d.equals(today) ? ampm(time(end)) : d.isBefore(today.plusDays(7)) ? SHORT_DAY.format(time(end)) + " " + ampm(time(end)) : DATE.format(time(end));
    }
    private void event(Canvas c, Board.Event e, long now, boolean today) {
        boolean live = !e.allDay && e.start <= now, soon = today && !e.allDay && e.start > now && e.start - now < 30 * 60000L;
        String when = e.allDay ? "All day" : live ? "Until " + until(e.end, now) : soon ? "In " + Math.max(1, (e.start - now + 59999) / 60000) + " min" : ampm(time(e.start));
        float base = y + 34, ww = width(when, 25, medium);
        sayRight(c, when, RIGHT, base, 25, medium, live || soon ? sky.due : sky.soft);
        say(c, fit(e.title, 30, medium, RIGHT - LIST - ww - 18), LIST, base, 30, medium, sky.ink);
        y += 46;
        if (!e.place.isEmpty() && (live || soon)) { say(c, fit(e.place, 22, regular, RIGHT - LIST), LIST, y + 16, 22, regular, sky.soft); y += 26; }
    }
    private void card(Canvas c, Board.Card k, LocalDate today) {
        LocalDate from = time(k.updatedAt).toLocalDate();
        heading(c, k.title, from.isBefore(today) ? ", from " + (from.isAfter(today.minusDays(7)) ? WEEKDAY : DATE).format(from) : "");
        StaticLayout l = lines(k.text, 26, regular, sky.ink, RIGHT - LIST, 4);
        c.save(); c.translate(LIST, y + 4); l.draw(c); c.restore();
        y += l.getHeight() + 18;
    }
    private void paragraph(Canvas c, String s, boolean retry) {
        StaticLayout l = lines(s, 26, regular, sky.ink, RIGHT - LIST, 3);
        c.save(); c.translate(LIST, y + 6); l.draw(c); c.restore();
        if (retry) hitInList(LIST - 20, y - 30, W, y + l.getHeight() + 16, new Runnable() { public void run() { on.refresh(); } });
        y += l.getHeight() + 20;
    }
    private void footer(Canvas c, long now) {
        if (board == null || board.refreshedAt == 0 && board.calendarAt == 0) return;
        for (String p : board.problems) { StaticLayout l = lines(p, 21, regular, sky.soft, RIGHT - LIST, 2); c.save(); c.translate(LIST, y + 4); l.draw(c); c.restore(); y += l.getHeight() + 8; }
        long at = board.calendarAt > 0 ? board.calendarAt : board.refreshedAt;                 // as old as the oldest thing on the screen
        for (Board.Card k : board.cards) if (k.checklist && k.current) at = Math.min(at, k.updatedAt);
        String s = asking == 1 ? "Asking Muse for the latest" : (asking == 2 ? "Muse didn\u2019t answer. " : "") + "Updated " + (now - at < 90000 ? "just now" : since(at, now)) + ". Tap to refresh";
        float top = y; y += 30; say(c, s, LIST, y, 21, regular, asking == 2 ? sky.due : sky.soft); y += 16;
        hitInList(LIST - 20, top, W, y + 6, new Runnable() { public void run() { on.refresh(); } });
    }
    private void hitInList(float l, float t, float r, float b, Runnable run) { t = Math.max(t, 0); b = Math.min(b, LIST_BOTTOM + 8); if (b - t > 12) hit(l, t, r, b, run); }

    // ---- the strip: six in the morning to midnight, or earlier when something is earlier ----
    private float at(float minute, int from) { return LEFT + (RIGHT - LEFT) * Math.max(0, Math.min(1, (minute - from) / (1440f - from))); }
    private void drawStrip(Canvas c, ZonedDateTime t, int minute) {
        LocalDate today = t.toLocalDate();
        long midnight = today.atStartOfDay(zone).toInstant().toEpochMilli(), next = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
        int from = Math.min(360, minute / 60 * 60);
        if (board != null) for (Board.Event e : board.events) if (!e.allDay && e.start >= midnight && e.start < next) from = Math.min(from, time(e.start).getHour() * 60);
        line.setStrokeWidth(6); line.setColor(Sky.alpha(sky.faint, 0.65f)); c.drawLine(LEFT, STRIP, RIGHT, STRIP, line);
        if (weather != null && weather.sunrise >= 0 && sky.phase != Sky.DARK_ROOM) {        // daylight
            line.setColor(sky.faint); c.drawLine(at(weather.sunrise, from), STRIP, at(weather.sunset, from), STRIP, line);
        }
        for (int h = (from / 60 + 2) / 3 * 3; h < 24; h += 3) {
            String s = h == 0 ? "12 am" : h < 12 ? h + " am" : h == 12 ? "Noon" : h - 12 + " pm";
            float x = at(h * 60, from), w = width(s, 19, regular);
            say(c, s, Math.max(LEFT, Math.min(RIGHT - w, x - w / 2)), STRIP + 42, 19, regular, sky.soft);
        }
        if (unset) return;
        if (board != null) {
            for (Board.Event e : board.events) {
                if (e.allDay || e.end <= midnight || e.start >= next || e.start <= midnight && e.end >= next) continue;      // one that takes the whole day marks no hour of it
                float a = at(e.start <= midnight ? 0 : time(e.start).getHour() * 60 + time(e.start).getMinute(), from), b = e.end >= next ? RIGHT : at(time(e.end).getHour() * 60 + time(e.end).getMinute(), from);
                boolean over = e.end <= now();
                box.set(a, STRIP - 9, Math.max(a + 12, b - 2), STRIP + 9); fill.setColor(over ? sky.faint : e.start <= now() ? sky.due : sky.ink); c.drawRoundRect(box, 6, 6, fill);
            }
            // two at the same hour lie on top of each other, so the open ones go last: a done one must never hide them
            for (int pass = 0; pass < 2; pass++) for (Board.Card k : board.cards) if (k.checklist && k.current) for (Board.Item i : k.items) if (i.minute >= 0 && (i.done && i.waiting == 0) == (pass == 0)) {
                float x = at(i.minute, from); box.set(x - 7, STRIP - 17, x + 7, STRIP + 17);
                fill.setColor(sky.phase == Sky.DARK_ROOM ? 0xFF000000 : Sky.mix(sky.top, sky.bottom, STRIP / H)); c.drawRoundRect(box, 7, 7, fill);
                box.inset(1.5f, 1.5f);
                if (i.done && i.waiting == 0) { fill.setColor(sky.ok); c.drawRoundRect(box, 6, 6, fill); }
                else { line.setStrokeWidth(3); line.setColor(minute >= i.minute ? sky.due : sky.ink); c.drawRoundRect(box, 6, 6, line); }
            }
        }
        for (Timers.Timer x : timers) if (x.due >= midnight && x.due < next) { ZonedDateTime d = time(x.due); fill.setColor(sky.due); c.drawCircle(at(d.getHour() * 60 + d.getMinute(), from), STRIP - 18, 4, fill); }
        float x = at(minute, from);                                                          // now
        path.reset(); path.moveTo(x, STRIP - 14); path.lineTo(x - 11, STRIP - 30); path.lineTo(x + 11, STRIP - 30); path.close();
        fill.setColor(sky.ink); c.drawPath(path, fill);
    }
    private void drawVolume(Canvas c) {
        line.setStrokeWidth(14); line.setColor(Sky.alpha(sky.faint, 0.6f)); c.drawLine(LEFT + 7, STRIP, RIGHT - 7, STRIP, line);
        if (volume > 0) { line.setColor(sky.ink); c.drawLine(LEFT + 7, STRIP, LEFT + 7 + (RIGHT - LEFT - 14) * volume / 100f, STRIP, line); }
        say(c, "Volume " + volume + "%", LEFT, STRIP + 44, 22, medium, sky.ink);
        postInvalidateDelayed(300);
    }

    // ---- a conversation ----
    private void drawVoice(Canvas c) {
        float target = audio == null || call == CONNECTING ? 0.12f : call == SPEAKING ? 0.12f + 0.88f * audio.voiceLevel : call == THINKING ? 0.16f : 0.08f + 0.92f * audio.micLevel;
        level += (target - level) * 0.25f; wave += call == THINKING ? 0.05f : 0.11f;
        int main = call == SPEAKING ? sky.voice : sky.ink;
        for (int k = 2; k >= 0; k--) {
            path.reset();
            for (int i = 0; i <= 110; i++) {
                float u = i / 110f, edge = (float) Math.sin(Math.PI * u); edge *= edge;
                if (call == THINKING) { float d = u - (0.5f + 0.45f * (float) Math.sin(wave * 0.8f)); edge = (float) Math.exp(-d * d * 60); }
                float v = (float) (Math.sin(u * (9 + k * 3.5) - wave * (1 + k * 0.35) + k) * 0.7 + Math.sin(u * (17 + k * 4) + wave * 0.8 + k * 2) * 0.3);
                float x = LEFT + (RIGHT - LEFT) * u, yy = STRIP + 6 + v * edge * level * (34 - k * 6);
                if (i == 0) path.moveTo(x, yy); else path.lineTo(x, yy);
            }
            line.setStrokeWidth(k == 0 ? 6 : 3); line.setColor(Sky.alpha(main, k == 0 ? 1 : 0.45f)); c.drawPath(path, line);
        }
        hit(0, LIST_BOTTOM, W, H, talk);
    }
    private void drawWords(Canvas c) {
        String s = words.toString().trim();
        if (s.isEmpty()) {
            String lead = call == THINKING ? "One moment" : call == CONNECTING ? "One moment, reaching Muse" : call == SPEAKING ? "" : "I\u2019m listening";
            say(c, lead, LIST, 140, 44, medium, sky.ink);
            if (call == LISTENING) {
                String[] tips = { "What\u2019s next on my calendar?", "I took my meds", "Set a timer for ten minutes" };
                for (int i = 0; i < tips.length; i++) say(c, "\u201c" + tips[i] + "\u201d", LIST, 196 + i * 38, 26, regular, sky.soft);
            }
        } else {
            StaticLayout l = lines(s, s.length() > 150 ? 28 : 34, medium, sky.ink, RIGHT - LIST, 200);
            float room = LIST_BOTTOM - 40, h = l.getHeight();
            c.save(); c.clipRect(LIST - 4, 34, W, 34 + room); c.translate(LIST, h <= room ? 44 : 34 + room - h); l.draw(c); c.restore();
        }
        hit(LIST - 20, 0, W, LIST_BOTTOM, talk);
    }

    // ---- something Muse wants to show ----
    private void drawPanel(Canvas c, ZonedDateTime t) {
        boolean wide = call == IDLE;
        float x = wide ? LEFT : LIST, room = RIGHT - x;
        if (wide) { String s = clock(t); sayRight(c, s, RIGHT, 66, 40, medium, sky.soft); room -= width(s, 40, medium) + 30; }
        say(c, fit(panel.title, 40, bold, room), x, 66, 40, bold, sky.ink);
        c.save(); c.clipRect(0, 84, W, LIST_BOTTOM + 8);
        float py = 100 - scroll;
        if (!panel.text.isEmpty()) { StaticLayout l = lines(panel.text, 30, regular, sky.ink, RIGHT - x, 100); c.save(); c.translate(x, py); l.draw(c); c.restore(); py += l.getHeight() + 16; }
        for (String s : panel.items) {
            StaticLayout l = lines(s, 30, medium, sky.ink, RIGHT - x - 28, 4);
            fill.setColor(sky.due); c.drawCircle(x + 7, py + 19, 5, fill);
            c.save(); c.translate(x + 28, py); l.draw(c); c.restore(); py += l.getHeight() + 14;
        }
        scrollMax = Math.max(0, py + scroll - LIST_BOTTOM); if (scroll > scrollMax) scroll = scrollMax;
        c.restore();
        if (scrollMax - scroll > 1) fade(c, 0);
        hit(0, 0, W, LIST_BOTTOM, new Runnable() { public void run() { if (call != IDLE) on.talk(); else on.closePanel(); } });
    }

    private void drawRinging(Canvas c, Timers.Timer r) {
        boolean beat = System.currentTimeMillis() / 500 % 2 == 0;
        String s = r.label.isEmpty() ? (r.clock ? "Alarm" : "Timer") : r.label;
        StaticLayout l = lines(s, s.length() > 18 ? 74 : 104, medium, sky.ink, RIGHT - LEFT, 2);
        c.save(); c.translate(LEFT, 90); l.draw(c); c.restore();
        say(c, r.clock ? "It\u2019s " + ampm(time(r.due)) : "Time\u2019s up", LEFT, 336, 40, medium, sky.due);
        say(c, "Tap the screen or say \u201cHey Muse\u201d to stop", LEFT, 376, 26, regular, sky.soft);
        line.setStrokeWidth(beat ? 16 : 6); line.setColor(sky.due); c.drawLine(LEFT + 8, STRIP, RIGHT - 8, STRIP, line);
        hit(0, 0, W, H, new Runnable() { public void run() { on.stopRinging(); } });
        postInvalidateDelayed(250);
    }

    private void drawNight(Canvas c, ZonedDateTime t) {
        text.setLetterSpacing(-0.03f);
        String s = clock(t); float w = width(s, 210, regular);
        say(c, s, (W - w) / 2, 300, 210, regular, sky.ink);
        text.setLetterSpacing(0);
        if (unset) { String a = "Setting the clock"; say(c, a, (W - width(a, 28, regular)) / 2, 360, 28, regular, sky.soft); return; }
        Timers.Timer first = timers.isEmpty() ? null : timers.get(0);
        if (first != null) { String a = first.clock ? "Alarm " + (dayOf(first.due, now()).isEmpty() ? "at " : dayOf(first.due, now())) + ampm(time(first.due)) : "Timer " + remaining(first.due - System.currentTimeMillis()); float aw = width(a, 28, regular); say(c, a, (W - aw) / 2, 360, 28, regular, sky.soft); }
    }

    // ---- touch ----
    // A check mark here is a medicine in the owner's record. So only a deliberate tap counts: one finger, short, in place, on what was on the screen for a moment already.
    private final int slop; private float downX, downY, startScroll; private boolean dragging, inList, early, dead;
    private int mode, settle; private long modeAt;
    private int mode() {
        for (Timers.Timer x : timers) if (x.ringing) return 1;
        return clockOnly && call == IDLE && panel == null ? 2 : panel != null ? 3 : call != IDLE ? 4 : 0;
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX() * W / Math.max(1, getWidth()), yy = e.getY() * H / Math.max(1, getHeight());
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = x; downY = yy; startScroll = scroll; dragging = false; inList = (x > LIST - 20 || panel != null) && yy < LIST_BOTTOM + 8;
                dead = false; early = up() - modeAt < settle;       // more slaps at an alarm that has stopped, the second half of a double tap
                if (mode == 1 && mode() == 1 && !early) { early = true; on.stopRinging(); }   // no aiming needed for this one
                return true;
            case MotionEvent.ACTION_CANCEL: early = true; return true;
            case MotionEvent.ACTION_POINTER_DOWN: dead = true; return true;
            case MotionEvent.ACTION_MOVE:
                if (dragging) { scroll = Math.max(0, Math.min(scrollMax, startScroll + downY - yy)); invalidate(); }
                else if (!early && !dead && Math.max(Math.abs(yy - downY), Math.abs(x - downX)) > slop) { if (inList && Math.abs(yy - downY) > Math.abs(x - downX)) { dragging = true; startScroll = scroll; downY = yy; } else dead = true; }
                return true;
            case MotionEvent.ACTION_UP:
                if (early) return true;
                if (mode == 4 && mode() == 4) on.talk();            // a conversation is ended by any touch: nothing on the screen can go wrong
                else if (!dragging && !dead && e.getEventTime() - e.getDownTime() < 1500) for (Hit h : hits) if (h.at.contains(downX, downY) && h.at.contains(x, yy)) { h.run.run(); break; }
                return true;
            default: return true;
        }
    }
    void toTop() { if (scroll != 0) { scroll = 0; invalidate(); } }
}
