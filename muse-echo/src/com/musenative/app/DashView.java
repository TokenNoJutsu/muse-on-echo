package com.musenative.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.text.StaticLayout;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import android.widget.OverScroller;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The whole screen, drawn in a 960 x 480 space. A sky, the time, and a black island at the top with the one thing that
 * matters now: something to take, the next event, a problem, or Muse talking. One swipe away: Today, and one more: Spaces.
 */
final class DashView extends View {
    interface Listener {
        void talk();                               // start or end a conversation
        void tapItem(String cardId, Board.Item seen);     // seen: as the screen showed it
        void refresh();
        void cancelTimer(String id);
        void stopRinging();
        void closePanel();
    }
    static final int IDLE = 0, CONNECTING = 1, LISTENING = 2, THINKING = 3, SPEAKING = 4;      // a conversation
    static final int FINE = 0, PROBLEM = 1, MIC_OFF = 2, PAIRING = 3;                          // what a status is about
    private static final int HOME = 0, RINGING = 1, NIGHT = 2, PANEL = 3, CALL = 4;            // what the screen is busy with
    private static final float W = 960, H = 480, SIDE = 56, RIGHT = W - SIDE, TOP = 106, BOTTOM = 446;
    private static final float FACE = 262, FACE_BASE = 338, DATE_BASE = 416, ISLE_TOP = 16, ISLE = 84, ISLE_TEXT = 34, WORD = 40, WORD_LINE = 48;
    private static final int FAST = 380, SLOW = 620;
    private static final Interpolator CURVE = new PathInterpolator(0.32f, 0.72f, 0, 1);
    private static final Pattern MEDS = Pattern.compile("(?i)\\b(meds?|medicines?|medications?|pills?|tablets?|capsules?|vitamins?|supplements?|doses?)\\b");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEEE, MMMM d", Locale.US), WEEKDAY = DateTimeFormatter.ofPattern("EEEE", Locale.US),
        SHORT_DAY = DateTimeFormatter.ofPattern("EEE", Locale.US), DATE = DateTimeFormatter.ofPattern("MMM d", Locale.US);
    private static final long HOUR = 3600 * 1000L, WRITTEN = 1798502400000L;      // December 29, 2026: no clock that says an earlier time is set

    private final Listener on;
    private final ZoneId zone;
    private final Pen pen;
    private final Sky sky;
    private final RectF all = new RectF(0, 0, W, H), heaven = new RectF(0, 0, W, H + 14);
    private final Paint image = new Paint(Paint.FILTER_BITMAP_FLAG), dark = new Paint(), shade = new Paint(), mask = new Paint();
    private Bitmap glow;

    // what to show
    private Board.Snapshot board;
    private Weather.Now weather;
    private List<Timers.Timer> timers = new ArrayList<>();
    private Commands.Panel panel, lastPanel;
    private String status = "", notice = "";
    private int about = FINE;
    private long noticeUntil, volumeUntil;
    private int volume, asking, call = IDLE;
    private boolean darkRoom, clockOnly;
    private AudioIo audio;
    private final StringBuilder words = new StringBuilder();
    private final List<String> wordLines = new ArrayList<>();
    private boolean wordsEnded;
    private long spokeAt;                          // Muse's voice or words were last here
    private long shift;                            // preview only: how far the clock is moved

    // ---- movement: every number that changes goes there in Apple's curve, and the view draws only while one is on its way ----
    private long frame;
    private boolean moving, first = true;
    private final class Ease {
        private float from, to; private long start; private int ms = 1;
        Ease(float at) { from = to = at; }
        float now() { float t = (frame - start) / (float) ms; return t >= 1 ? to : from + (to - from) * CURVE.getInterpolation(Math.max(0, t)); }
        void go(float target, int time) { if (target == to) return; from = first ? target : now(); to = target; start = frame; ms = time; }
        void set(float at) { from = to = at; }
        void shift(float by) { from += by; to += by; }
        float step() { if (frame - start < ms && from != to) moving = true; return now(); }
        boolean busy() { return frame - start < ms && from != to; }
    }
    /** What was shown has left before the next thing arrives, so words never lie on words. */
    private final class Swap<T> {
        T now, old; String key; long at = -10000;
        void set(T value, String k) { if (!k.equals(key)) { if (key != null && !first) { old = now; at = frame; } key = k; } now = value; }
        float in() { float a = Pen.clamp((frame - at - 160) / 220f, 0, 1); if (a < 1) moving = true; return a; }
        float out() { float a = old == null ? 0 : 1 - Pen.clamp((frame - at) / 120f, 0, 1); if (a == 0) old = null; return a; }
    }
    private final Ease pageAt = new Ease(0), night = new Ease(0), voice = new Ease(0), face = new Ease(1), faceSize = new Ease(1), faceY = new Ease(0), faceUp = new Ease(0), lineSeen = new Ease(1),
        panelSeen = new Ease(0), panelY = new Ease(0), ringSeen = new Ease(0), dots = new Ease(1),
        isleW = new Ease(400), isleH = new Ease(ISLE), isleX = new Ease(W / 2), gone = new Ease(1), bubble = new Ease(0), wordsY = new Ease(0), volumeAt = new Ease(0);

    DashView(Context c, Listener l, ZoneId zone) {
        super(c);
        on = l; this.zone = zone; pen = new Pen(c); sky = new Sky(c, this::changed);
        slop = ViewConfiguration.get(c).getScaledTouchSlop() * 5 / 2;       // one slop is 1.3 mm here: a finger that rolls a little is still a tap
        roll = new OverScroller(c);
        dark.setShader(new LinearGradient(0, 0, 0, H, 0xFF010208, 0xFF050817, Shader.TileMode.CLAMP));
        shade.setShader(new LinearGradient(0, 290, 0, H, 0x000B2E63, 0x660B2E63, Shader.TileMode.CLAMP));      // the date and the dots stand on the brightest part of a day sky
        mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        new Thread(() -> { Bitmap b = Sky.picture(c, "glow"); post(() -> { glow = b; invalidate(); }); }, "glow").start();
        setContentDescription("Dashboard");
    }

    // ---- setters, all on the main thread ----
    private void changed() { dirty = true; today.stale = spaces.stale = true; invalidate(); }
    private void later(long ms) { postDelayed(() -> { dirty = true; invalidate(); }, ms); }      // something on the island is over by then
    void audio(AudioIo a) { audio = a; }
    void board(Board.Snapshot s) {
        if (s == board) return;                    // asked for every few seconds, and the same object as long as nothing has changed
        if (board != null) for (Board.Card k : s.cards) for (Board.Item i : k.items) {
            Board.Item was = item(board, k.id, i.id); if (was == null || was.waiting != 1) continue;
            if (i.done && i.waiting == 0) { thanks.put(k.id + "/" + i.id, up() + 4000); later(4050); }      // confirmed just now: say so for a moment
            else if (i.waiting == 2) shiftAt = up();                                                         // "Undo" has become "Try again": not under a finger on its way
        }
        board = s; changed();
    }
    void weather(Weather.Now w) { weather = w; changed(); }
    void timers(List<Timers.Timer> t) { timers = t; changed(); }
    void panel(Commands.Panel p) { panel = p; if (p != null) { lastPanel = p; panelScroll = 0; roll.abortAnimation(); panelLines.clear(); if (!p.text.isEmpty()) panelLines.add(pen.lines(p.text, pen.medium, 34, Pen.WHITE, RIGHT - SIDE, 0, false)); for (String s : p.items) panelLines.add(pen.lines(s, pen.semi, 34, Pen.WHITE, RIGHT - SIDE, 0, false)); } changed(); }
    boolean hasPanel() { return panel != null; }
    void status(String s, int what) { if (!s.equals(status) || what != about) { status = s; about = what; changed(); } }
    void notice(String s, long ms) { notice = s; noticeUntil = up() + ms; changed(); later(ms + 50); }
    void asking(int state) { if (state != asking) { asking = state; changed(); } }
    void dark(boolean isDark, boolean onlyClock) { if (isDark != darkRoom || onlyClock != clockOnly) { darkRoom = isDark; clockOnly = onlyClock; changed(); } }
    boolean clockOnly() { return clockOnly; }
    void volume(int percent) { volume = percent; volumeUntil = up() + 2500; changed(); later(2550); }
    void pretend(long now) { shift = now - System.currentTimeMillis(); changed(); }
    void call(int phase) {
        if (phase == call) return;
        if (call == IDLE) { words.setLength(0); wordLines.clear(); wordsEnded = false; wordsY.set(0); }
        call = phase; changed();
    }
    void words(String t, boolean whole) {
        if (whole) { wordsEnded = true; return; }              // the pieces already hold it
        if (wordsEnded) { words.setLength(0); wordsEnded = false; wordsY.set(0); }
        words.append(words.length() == 0 ? t.replaceFirst("^\\s+", "") : t); spokeAt = up();
        wordLines.clear(); String s = words.toString().replaceFirst("\\s+$", "");
        if (!s.isEmpty()) {
            StaticLayout l = pen.lines(s, pen.strong, WORD, Pen.WHITE, 580, 0, false); int n = l.getLineCount(), gone = n > 14 ? n - 7 : 0;      // what has left the island is forgotten, line by line, so that nothing jumps
            for (int i = gone; i < n; i++) wordLines.add(s.substring(l.getLineStart(i), l.getLineEnd(i)).trim());
            if (gone > 0) { words.delete(0, l.getLineStart(gone)); wordsY.shift(-gone * WORD_LINE); }
        }
        dirty = true; invalidate();
    }
    /** Nobody is here any more: back to the clock. */
    void home() { if (pageTo != 0 || open) { open = false; go(0); } }

    private static long up() { return android.os.SystemClock.uptimeMillis(); }      // for everything that waits: the wall clock jumps when it is set
    private long now() { return System.currentTimeMillis() + shift; }
    private ZonedDateTime time(long at) { return Instant.ofEpochMilli(at).atZone(zone); }
    static String clock(ZonedDateTime t) { int h = t.getHour() % 12; return (h == 0 ? 12 : h) + (t.getMinute() < 10 ? ":0" : ":") + t.getMinute(); }
    static String ampm(ZonedDateTime t) { return clock(t) + (t.getHour() < 12 ? " am" : " pm"); }
    private static String hour(int m) { int h = m / 60 % 12; return (h == 0 ? 12 : h) + (m % 60 < 10 ? ":0" : ":") + m % 60 + (m < 720 ? " am" : " pm"); }
    private static String remaining(long ms) {
        long s = Math.max(0, (ms + 999) / 1000), h = s / 3600, m = s / 60 % 60;
        return h > 0 ? h + (m < 10 ? ":0" : ":") + m + (s % 60 < 10 ? ":0" : ":") + s % 60 : m + (s % 60 < 10 ? ":0" : ":") + s % 60;
    }
    /** A day in as few words as leave no doubt; empty for the next 24 hours. */
    private String dayOf(long at, long now) { return at - now < 24 * HOUR ? "" : (at - now < 6 * 24 * HOUR ? SHORT_DAY : DATE).format(time(at)) + " "; }
    /** "at 7:05 pm", "on Sunday at 7:05 pm", "on Dec 20". */
    private String since(long at, long now) {
        LocalDate d = time(at).toLocalDate(), today = time(now).toLocalDate();
        return d.equals(today) ? "at " + ampm(time(at)) : d.isAfter(today.minusDays(7)) ? "on " + WEEKDAY.format(d) + " at " + ampm(time(at)) : "on " + DATE.format(d);
    }
    private String until(long end, long now) {
        LocalDate d = time(end - 1).toLocalDate(), today = time(now).toLocalDate();        // midnight belongs to the day that ends with it
        return d.equals(today) ? ampm(time(end)) : d.isBefore(today.plusDays(7)) ? SHORT_DAY.format(time(end)) + " " + ampm(time(end)) : DATE.format(time(end));
    }
    /** The Echo has no clock battery. After a power cut it shows an old time until the internet sets it, and nothing that depends on the time can be trusted. */
    private boolean clockUnset(long now) {
        if (now < WRITTEN) return true;
        if (board == null) return false;
        long newest = Math.max(board.calendarAt, board.refreshedAt);
        for (Board.Card k : board.cards) newest = Math.max(newest, k.updatedAt);
        return newest > now + 600000;
    }
    static Board.Item item(Board.Snapshot s, String card, String item) {
        for (Board.Card k : s.cards) if (k.id.equals(card)) for (Board.Item i : k.items) if (i.id.equals(item)) return i;
        return null;
    }

    // ---- drawing ----
    private boolean unset, dirty = true;           // dirty: what the island says has to be worked out again
    private long isleFrom; private float level, wave;

    @Override protected void onDraw(Canvas canvas) {
        frame = up(); moving = false;
        long now = now(); ZonedDateTime t = time(now); int minute = t.getHour() * 60 + t.getMinute();
        boolean was = unset; unset = clockUnset(now); if (was != unset) { dirty = true; today.stale = spaces.stale = true; }
        int m = mode();
        if (m != mode) {
            settle = m == RINGING ? 400 : mode == RINGING ? 2000 : 900; modeAt = frame; mode = m;
            if (drag != NOT) { drag = NOT; dead = true; }                    // what the finger was moving is no longer there
            if (m != HOME) { open = false; go(0); }
        }
        if (open && frame > openUntil) { open = false; dirty = true; }
        Timers.Timer ringing = null; for (Timers.Timer x : timers) if (x.ringing) { ringing = x; break; }
        if (ringing != null) lastRing = ringing;
        if (call == SPEAKING) spokeAt = frame;

        if (dirty || frame - isleFrom >= 200) {
            dirty = false; isleFrom = frame; side = 0;
            Isle next = pick(now, minute, m); wanted = next != null && (pageTo == 0 || next.passing) ? next : null;
            if (wanted != null) {
                if (gone.now() >= 1) { isle.key = null; isle.old = null; isle.at = -10000; isleW.set(wanted.w); isleH.set(wanted.h); }      // it comes in as what it is
                isle.set(wanted, wanted.key); isleW.go(wanted.w, SLOW); isleH.go(wanted.h, SLOW);
            }
            String buttons = wanted == null || wanted.act == null ? "" : wanted.act; if (!buttons.equals(acts)) { acts = buttons; shiftAt = frame; }
            line.set(underClock(now, t, m), lineKey);
        }
        if (side != 0) sideWas = side; gone.go(wanted == null ? 1 : 0, SLOW); bubble.go(wanted != null && side != 0 ? 1 : 0, FAST); isleX.go(wanted != null && side != 0 ? W / 2 - 48 : W / 2, SLOW);
        boolean talking = m == CALL || m == PANEL && call != IDLE, tall = wanted != null && wanted.h > 230, big = wanted != null && wanted.h > 130, told = wanted != null && wanted.kind == Isle.SAY;
        voice.go(talking ? 1 : 0, SLOW); night.go(m == NIGHT ? 1 : 0, 1000);
        face.go(m == PANEL || m == RINGING ? 0 : 1, FAST); panelSeen.go(m == PANEL ? 1 : 0, FAST); panelY.go(m == PANEL && call != IDLE ? 84 : 0, SLOW); ringSeen.go(m == RINGING ? 1 : 0, FAST);
        boolean words = wanted != null && wanted.kind == Isle.WORDS;
        faceSize.go(words || tall ? 0.4f : big ? 0.6f : wanted != null && wanted.h > ISLE ? 0.9f : 1, SLOW); faceY.go(words || tall ? 8 : m == NIGHT ? -6 : wanted == null && pageTo == 0 ? -34 : 0, SLOW); faceUp.go(big && told ? -36 : 0, SLOW); lineSeen.go(words || tall || big && !told ? 0 : 1, FAST);
        dots.go(m == HOME ? 1 : 0, FAST);

        canvas.save(); canvas.scale(getWidth() / W, getHeight() / H);
        pen.c = canvas; pen.fade = 1; hits.clear();
        float at = pageAt.step(), away = Pen.clamp(at, 0, 1), v = voice.step(), n = night.step(), p = panelSeen.step(), r = ringSeen.step();
        if (at <= 0 || at >= 2) today.scroll = 0; if (at <= 1) spaces.scroll = 0;                  // out of sight: the next look starts at the top

        // the sky, and what makes it darker
        boolean known = weather != null && now - weather.at < 3 * HOUR;
        sky.show(Sky.name(minute, weather == null ? -1 : weather.sunrise, weather == null ? -1 : weather.sunset, known ? weather.code : 0));
        if (n < 1) { moving |= sky.draw(canvas, heaven, frame); shade.setAlpha(Math.round(255 * sky.day(frame))); canvas.drawRect(all, shade); }
        if (n > 0) { dark.setAlpha(Math.round(255 * n)); canvas.drawRect(all, dark); }
        sky.stars(canvas, frame, (1 - away) * (1 - 0.6f * v) * (1 - Math.max(p, r)) * (1 - n));
        float veil = Math.max(0.62f * Math.max(v, Math.max(p, r)), sky.night() ? 0 : 0.31f * away);
        if (veil > 0) canvas.drawColor(Pen.alpha(0xFF030A1C, veil));
        if (v > 0) drawGlow(canvas, v);

        if (at < 1 && face.step() > 0) drawHome(t, -W * at, n);
        else { faceSize.step(); faceY.step(); faceUp.step(); lineSeen.step(); }
        if (at > 0 && at < 2) drawPage(today, W * (1 - at), t, now, minute);
        if (at > 1) drawPage(spaces, W * (2 - at), t, now, minute);
        float d = dots.step(); if (d > 0) for (int i = 0; i < 3; i++) pen.circle(W / 2 + (i - 1) * 18, 460, 4, Pen.alpha(Pen.WHITE, d * (0.42f + 0.5f * Math.max(0, 1 - Math.abs(at - i)))));
        if (m == HOME) { hit("back", 380, 436, 480, H, () -> go(Math.max(0, pageTo - 1))); hit("on", 480, 436, 580, H, () -> go(Math.min(2, pageTo + 1))); }
        if (p > 0 && lastPanel != null) drawPanel(lastPanel, t, p, panelY.step(), v);
        if (r > 0 && lastRing != null) drawRinging(lastRing, r);
        drawIsle(m);

        canvas.restore(); pen.c = null; first = false;
        if (roll.computeScrollOffset()) { scrollTo(roll.getCurrY()); moving = true; }
        if (moving || call != IDLE || ringing != null) postInvalidateOnAnimation();
    }
    private void hit(String key, float l, float t, float r, float b, Runnable run) { hits.add(new Hit(key, l, t, r, b, false, run)); }

    // ---- the clock ----
    private final Path clockFace = new Path(), digits = new Path(); private String faceOf = ""; private final RectF ink = new RectF();
    /** The time as one shape, in the middle by what is seen of it, with the colon at half the height of the digits. */
    private void setFace(String s) {
        faceOf = s; int cut = s.indexOf(':'); String h = s.substring(0, cut), min = s.substring(cut + 1); float gap = FACE * 0.052f;
        clockFace.reset(); pen.outline(h, pen.semi, FACE, -0.02f, 0, FACE_BASE, digits); digits.computeBounds(ink, true); float mid = ink.centerY(), x = ink.right + gap; clockFace.addPath(digits);
        digits.reset(); pen.outline(":", pen.semi, FACE, 0, 0, FACE_BASE, digits); digits.computeBounds(ink, true); clockFace.addPath(digits, x - ink.left, mid - ink.centerY()); x += ink.width() + gap;
        digits.reset(); pen.outline(min, pen.semi, FACE, -0.02f, 0, FACE_BASE, digits); digits.computeBounds(ink, true); clockFace.addPath(digits, x - ink.left, 0);
        clockFace.computeBounds(ink, true); clockFace.offset(W / 2 - ink.centerX(), 0); clockFace.computeBounds(ink, true); digits.reset();
    }
    private void drawHome(ZonedDateTime t, float x, float n) {
        Canvas c = pen.c; String s = unset ? "--:--" : clock(t); if (!s.equals(faceOf)) setFace(s);      // a wrong time in digits this large would be believed
        float k = faceSize.step(), y = faceY.step(), up = faceUp.step(), f = face.now(), lit = f * (1 - 0.5f * n) * (unset ? 0.6f : 1);
        float l = lineSeen.step() * f * Pen.clamp((386 - (H - (H - FACE_BASE) * k + up)) / 18, 0, 1);      // not while the clock is still in its place
        c.save(); c.translate(x, y + up); c.scale(k, k, W / 2, H); pen.fade = 1; pen.shape(clockFace, Pen.alpha(Pen.WHITE, lit)); c.restore();
        c.save(); c.translate(x, y);
        float out = line.out(), in = line.in(), quiet = l * (1 - 0.38f * n);
        if (out > 0) { pen.fade = out * quiet; drawLine(line.old); }
        pen.fade = in * quiet; if (pen.fade > 0) drawLine(line.now);
        pen.fade = 1; c.restore();
        if (mode == HOME && !open) {
            hit("talk", Math.min(ink.left, 280) - 30, ink.top - 20, Math.max(ink.right, 680) + 30, 434, on::talk);
            if (line.now != null && line.now.kind == Line.TIMER) hit("timers", 260, DATE_BASE - 52, 700, 436, () -> go(1));
        }
    }
    /** What stands under the clock: the date, or a countdown that runs. */
    private static final class Line { static final int TEXT = 0, TIMER = 1, ALARM = 2; int kind; String text = "", count = ""; float left; }
    private final Swap<Line> line = new Swap<>(); private String lineKey = "";
    private Line underClock(long now, ZonedDateTime t, int m) {
        Line l = new Line(); Timers.Timer x = null; int more = -1;
        for (Timers.Timer y : timers) if (!y.clock) { if (x == null) x = y; more++; }
        if (unset) { lineKey = "unset"; l.text = "Setting the clock\u2026"; }
        else if (m == NIGHT && !timers.isEmpty() && timers.get(0).clock) { x = timers.get(0); lineKey = "alarm"; l.kind = Line.ALARM; l.text = dayOf(x.due, now) + ampm(time(x.due)); }
        else if (x != null) { lineKey = "timer " + x.id; l.kind = Line.TIMER; l.text = pen.fit(x.label.isEmpty() ? "Timer" : x.label, pen.semi, 33, 420) + (more > 0 ? " +" + more : ""); l.count = remaining(x.due - now); l.left = (x.due - now) / (float) Math.max(1, x.due - x.created); }
        else { lineKey = m == NIGHT ? "" : "date"; l.text = m == NIGHT ? "" : DAY.format(t); }
        return l;
    }
    private void drawLine(Line l) {
        if (l == null || l.text.isEmpty()) return;
        float icon = l.kind == Line.TEXT ? 0 : 46, w = pen.width(l.text, pen.semi, 33), cw = l.count.isEmpty() ? 0 : pen.digits(l.count, pen.semi, 33) + 14, x = (W - icon - w - cw) / 2;
        if (l.kind == Line.TIMER) pen.timer(x + 16, DATE_BASE - 12, 36, l.left, Pen.WHITE);
        if (l.kind == Line.ALARM) pen.bell(x + 16, DATE_BASE - 12, 32, Pen.WHITE);
        pen.say(l.text, x + icon, DATE_BASE, pen.semi, 33, Pen.WHITE);
        if (cw > 0) pen.count(l.count, x + icon + w + 14, DATE_BASE, pen.semi, 33, Pen.WHITE);
    }

    // ---- the island ----
    /** What the island says. Two with the same key are the same thing with newer words. */
    private static final class Isle {
        static final int THING = 0, SAY = 1, VOLUME = 2, VOICE = 3, WORDS = 4, OPEN = 5;
        static final int NO_ICON = 0, PILL = 1, TODO = 2, EVENT = 3, MIC = 4, WARNING = 5;
        final int kind; final String key; int icon, day, colour = Pen.DIM; String title = "", tail = ""; float w, h = ISLE; StaticLayout body; List<Row> rows; Runnable run;
        boolean passing;                           // also on the other pages: it answers a touch, or it is Muse
        String act;                                // where its buttons are: when that changes, a finger on its way was meant for something else
        Isle(int kind, String key) { this.kind = kind; this.key = key; }
    }
    private static final class Due { Board.Card card; Board.Item item; String key; boolean meds; }
    private static final class Row { Due due; StaticLayout name, detail; String state, button; int colour; boolean main; float h, button_w; }

    private final Swap<Isle> isle = new Swap<>();
    private Isle wanted; private int side, sideWas;         // side: the status that moved into the small round one beside it
    private String acts = ""; private long shiftAt, openUntil; private boolean open;
    private final Map<String, Long> thanks = new HashMap<>();

    private Isle pick(long now, int minute, int m) {
        if (m == RINGING || m == NIGHT) return null;
        if (call != IDLE) return voiceIsle();
        if (frame < volumeUntil) { Isle i = new Isle(Isle.VOLUME, "volume"); i.w = 460; i.passing = true; volumeAt.go(volume / 100f, FAST); return i; }
        if (frame < noticeUntil) { Isle i = say("notice " + notice, notice, FINE, null); i.passing = true; return i; }
        if (m == PANEL) return null;
        if (!unset) {
            List<Due> list = dues(minute); side = about;                // what does not work moves aside for what there is to do
            if (list.isEmpty()) open = false;
            else {
                if (open) { Isle i = opened(list, minute); if (i != null) return i; open = false; }
                return closed(list, minute);
            }
            for (Board.Card k : board == null ? new ArrayList<Board.Card>() : board.cards) if (k.checklist && !k.current) for (Board.Item i : k.items) if (i.minute >= 0 && minute >= i.minute)      // by yesterday's list something would be due by now
                return thing("wait " + k.id, due(k, i).meds ? Isle.PILL : Isle.TODO, k.title, "No list for today yet", Pen.AMBER, () -> go(2));
            if (about != PAIRING) { Isle i = event(now); if (i != null) return i; }
            side = 0;
        }
        return about == FINE ? null : say("status " + status, status, about, on::talk);
    }
    private Isle thing(String key, int icon, String title, String tail, int colour, Runnable run) {
        Isle i = new Isle(Isle.THING, key); i.icon = icon; i.tail = tail; i.colour = colour; i.run = run;
        float rest = 82 + (tail.isEmpty() ? 0 : 15 + pen.width(tail, pen.semi, ISLE_TEXT)) + 34;
        i.title = pen.fit(title, pen.semi, ISLE_TEXT, (side == 0 ? 780 : 740) - rest); i.w = rest + pen.width(i.title, pen.semi, ISLE_TEXT);
        return i;
    }
    private Isle say(String key, String s, int what, Runnable run) {
        Isle i = new Isle(Isle.SAY, key); i.icon = what == MIC_OFF ? Isle.MIC : what == PROBLEM ? Isle.WARNING : Isle.NO_ICON; i.run = run;
        float side = i.icon == Isle.NO_ICON ? 38 : 82; boolean one = pen.width(s, pen.semi, ISLE_TEXT) <= 680;
        i.body = pen.lines(s, pen.semi, one ? ISLE_TEXT : 30, Pen.WHITE, one ? 700 : 640, 4, false); float w = 0; for (int k = 0; k < i.body.getLineCount(); k++) w = Math.max(w, i.body.getLineWidth(k));
        i.w = side + w + 38; i.h = one ? ISLE : i.body.getHeight() + 48;
        return i;
    }
    private Isle event(long now) {
        if (board == null || board.calendarAt == 0 || now - board.calendarAt > 12 * HOUR) return null;
        LocalDate day = time(now).toLocalDate(); Board.Event next = null, live = null, whole = null, morrow = null;
        for (Board.Event e : board.events) {
            if (e.end <= now) continue;
            LocalDate d = time(e.start).toLocalDate();
            if (e.allDay) { if (whole == null && !d.isAfter(day)) whole = e; }
            else if (e.start <= now) { if (live == null) live = e; }
            else if (d.equals(day)) { if (next == null) next = e; }
            else if (morrow == null && d.equals(day.plusDays(1))) morrow = e;
        }
        boolean evening = time(now).getHour() >= 17; Runnable show = () -> go(1);
        Board.Event e = next != null ? next : live != null ? live : evening && morrow != null ? morrow : whole; if (e == null) return null;
        long wait = e.start - now; boolean soon = e == next && wait < 30 * 60000L;
        Isle i = thing("event " + e.start + e.title, Isle.EVENT, e.title, e == live ? "Until " + until(e.end, now) : e == whole ? "Today" : soon ? "In " + Math.max(1, (wait + 59999) / 60000) + " min" : (e == morrow ? "Tomorrow " : "") + ampm(time(e.start)), soon ? Pen.AMBER : Pen.DIM, show);
        i.day = (e == morrow ? day.plusDays(1) : day).getDayOfMonth();
        return i;
    }

    // what is due, and what became of it
    private List<Due> dues(int minute) {
        List<Due> list = new ArrayList<>(); if (board == null) return list;
        for (Board.Card k : board.cards) if (k.checklist && k.current) for (Board.Item i : k.items) {
            String key = k.id + "/" + i.id; Long until = thanks.get(key); if (until != null && (frame > until && !open || !i.done)) { thanks.remove(key); until = null; }
            if (late(k, i, minute) || i.waiting != 0 || until != null) list.add(due(k, i));      // no row leaves the open island: the next touch would meet another medicine
        }
        return list;
    }
    private static Due due(Board.Card k, Board.Item i) { Due d = new Due(); d.card = k; d.item = i; d.key = k.id + "/" + i.id; d.meds = MEDS.matcher(k.title + " " + i.text + " " + i.detail).find(); return d; }
    private static boolean late(Board.Card k, Board.Item i, int minute) { return k.current && !i.done && i.waiting == 0 && i.minute >= 0 && minute >= i.minute; }
    private static boolean todo(Due d) { return d.item.waiting == 2 || d.item.waiting == 0 && !d.item.done; }
    /** What is known about an item, in the words of the owner's record: "Taken" only after Muse has confirmed it. */
    private String state(Due d) {
        Board.Item i = d.item;
        if (!d.card.current) return "";
        if (armed(ask(d))) return removes(i) ? "Tap to undo" : d.meds ? "Tap if taken" : "Tap if done";
        if (i.waiting != 0) return i.waiting == 2 ? i.wanted ? "Not saved" : "Undo not saved" : i.wanted ? "Saving\u2026" : "Undoing\u2026";
        if (i.done) return (d.meds ? "Taken" : "Done") + (i.doneAt > 0 ? " " + ampm(time(i.doneAt)) : "");
        return i.minute < 0 ? "" : hour(i.minute);
    }
    /** Whether a tap now takes a check mark away: Muse would hear "not done". */
    private static boolean removes(Board.Item i) { return i.waiting == 0 ? i.done : i.waiting == 1 ? i.wanted : !i.wanted; }
    /** What a touch on it asks for now. When that changes between two touches, the second one was meant for something else. */
    private static String ask(Due d) { return d.key + (removes(d.item) ? " off" : " on"); }
    /** Another list of today has an item with the same words: then the name of the list has to be there too. */
    private boolean twin(Due d) {
        for (Board.Card k : board.cards) if (k != d.card && k.checklist && k.current) for (Board.Item i : k.items) if (i.text.equalsIgnoreCase(d.item.text)) return true;
        return false;
    }
    private boolean manyLists() { int n = 0; for (Board.Card k : board.cards) if (k.checklist && k.current) n++; return n > 1; }

    private Isle closed(final List<Due> list, final int minute) {
        Due one = null; int left = 0, lost = 0; boolean saving = false, sameList = true, meds = true;
        for (Due d : list) { if (todo(d)) { left++; one = d; if (d.item.waiting == 2) lost++; } saving |= d.item.waiting == 1; sameList &= d.card == list.get(0).card; meds &= d.meds; }
        if (left != 1 && list.size() == 1) one = list.get(0);
        boolean single = left == 1 || list.size() == 1;
        String title = single ? twin(one) ? one.card.title : one.item.text : sameList ? list.get(0).card.title : "To do", tail; int colour = Pen.AMBER;
        if (left == 0) { tail = saving ? single && !one.item.wanted ? "Undoing\u2026" : "Saving\u2026" : single ? meds ? "Taken" : "Done" : list.size() + (meds ? " taken" : " done"); colour = saving ? Pen.DIM : Pen.GREEN; }      // a number: the list may hold more than these
        else if (single) tail = lost > 0 ? one.item.wanted ? "Not saved" : "Undo not saved" : "Due " + hour(one.item.minute);
        else tail = (left > lost ? left - lost + " due" : "") + (left > lost && lost > 0 ? ", " : "") + (lost > 0 ? lost + " not saved" : "");
        return thing("due " + title, (single ? one.meds : meds) ? Isle.PILL : Isle.TODO, title, tail, colour, () -> {
            if (opened(list, minute) == null) { go(2); return; }            // too much for the island: Spaces shows all of it
            open = true; openUntil = up() + 30000; dirty = true; invalidate();
        });
    }
    /** The island with a button for each item. Null when it does not fit; a dose is never cut off. */
    private Isle opened(List<Due> list, int minute) {
        boolean single = list.size() == 1; Isle o = new Isle(Isle.OPEN, single ? "open " + list.get(0).key : "open"); o.w = single ? 720 : 780; o.h = single ? 0 : 28; o.rows = new ArrayList<>();
        StringBuilder where = new StringBuilder(); boolean lists = manyLists();
        for (Due d : list) {
            Row r = new Row(); r.due = d; Board.Item i = d.item;
            r.state = state(d); if (late(d.card, i, minute) && !armed(ask(d))) r.state = "Due " + r.state;
            r.main = !removes(i); r.colour = todo(d) || armed(ask(d)) ? Pen.AMBER : i.done && i.waiting == 0 ? Pen.GREEN : Pen.DIM;
            r.button = i.waiting == 2 ? i.wanted ? "Try again" : "Undo again" : r.main ? d.meds ? "Mark taken" : "Mark done" : "Undo";
            r.button_w = pen.width("Mark taken", pen.strong, single ? 32 : 28) + (single ? 72 : 56);          // the same for all, so nothing moves when it changes
            float room = o.w - (single ? 142 : 44) - r.button_w - (single ? 66 : 54);
            r.name = pen.lines(i.text, pen.strong, single && pen.width(i.text, pen.strong, 42) <= room ? 42 : 34, Pen.WHITE, room, 0, false);
            if (!i.detail.isEmpty()) r.detail = pen.lines(i.detail, pen.medium, 27, Pen.DIM, room, 0, false);
            if (lists) r.state = pen.fit(r.state + ", " + d.card.title, pen.medium, single ? 29 : 27, room);
            r.h = Math.max(single ? 196 : 88, r.name.getHeight() + (r.detail == null ? 0 : r.detail.getHeight() + 4) + 40 + (single ? 64 : 24));
            o.h += r.h; o.rows.add(r); where.append(d.key).append(Math.round(r.h)).append(' ');
        }
        o.act = where.toString();
        return o.h <= 310 ? o : null;
    }
    private void press(Due d) {
        Board.Item i = d.item;
        if (d.key.equals(tapped) && up() - tappedAt < 800) return;           // the second half of a double tap would take it back
        if (armed(d.key + (removes(i) ? " on" : " off"))) { armed = ""; changed(); return; }      // this touch was the answer to words that have changed since
        if ((removes(i) || i.waiting == 1) && !twice(ask(d))) return;         // while it is being saved, a touch to make sure must not turn it around
        armed = ""; tapped = d.key; tappedAt = up();
        if (open) openUntil = up() + 10000;
        on.tapItem(d.card.id, i);
    }
    private String tapped = "", armed = ""; private long tappedAt, armedAt;
    // What takes something away (a check mark, a timer) needs a second touch, and not the second half of the first.
    private boolean armed(String key) { return key.equals(armed) && up() - armedAt < 4000; }
    private boolean twice(String key) {
        if (armed(key)) { if (up() - armedAt < 400) return false; armed = ""; return true; }
        armed = key; armedAt = up(); if (open) openUntil = Math.max(openUntil, up() + 6000);
        changed(); postDelayed(this::changed, 4050);
        return false;
    }

    private Isle voiceIsle() {
        boolean show = !wordLines.isEmpty() && panel == null && frame - spokeAt < (call == THINKING ? 900 : 5000);
        if (!show) {
            if (!wordLines.isEmpty() && frame - spokeAt >= 5000) wordsEnded = true;      // they have left the screen: what comes next starts anew
            boolean deaf = call == LISTENING && about == MIC_OFF; Isle i = new Isle(Isle.VOICE, deaf ? "voice off" : "voice " + call); i.title = deaf ? "Mic is off" : call == LISTENING ? "Listening" : call == SPEAKING ? "" : call == CONNECTING ? "Reaching Muse" : "One moment"; i.passing = true;
            i.w = 30 + 58 + (i.title.isEmpty() ? 0 : 18 + pen.width(i.title, pen.semi, ISLE_TEXT) + 6) + 30;
            return i;
        }
        Isle i = new Isle(Isle.WORDS, "words"); int n = wordLines.size(); i.passing = true;
        i.w = 800; i.h = n < 5 ? Math.max(130, n * WORD_LINE + 76) : 5 * WORD_LINE + 64; wordsY.go(Math.max(0, n - 5) * WORD_LINE, SLOW);
        return i;
    }

    private void drawIsle(int m) {
        float g = gone.step(), w = isleW.step(), h = isleH.step(), x = isleX.step() - w / 2, y = ISLE_TOP - 118 * g; Canvas c = pen.c;
        if (g >= 1 || isle.now == null) return;
        float radius = Math.min(h / 2, ISLE / 2 + 18 * Pen.clamp((h - ISLE) / 120, 0, 1.2f)), b = bubble.step();
        pen.fade = Math.min(1, 2 * (1 - g));
        if (b > 0) { float bx = x + w + 12 + ISLE / 2 * b, by = y + ISLE / 2; pen.circle(bx, by, ISLE / 2 * b, 0xFF000000); float f = pen.fade; pen.fade = f * b; if (sideWas == MIC_OFF) pen.microphone(bx, by, 42, true, Pen.AMBER); else pen.warning(bx, by, 44, Pen.AMBER); pen.fade = f; }
        pen.rect(x - 1, y - 1, x + w + 1, y + h + 1, radius + 1, 0x24FFFFFF); pen.rect(x, y, x + w, y + h, radius, 0xFF000000);
        c.save(); if (isleW.busy() || isleH.busy()) c.clipRect(x, y, x + w, y + h);
        float shown = pen.fade, out = isle.out(), in = isle.in();
        if (out > 0) { pen.fade = shown * out; drawInside(isle.old, x, y, w, h); }
        pen.fade = shown * in; if (pen.fade > 0) drawInside(isle.now, x, y, w, h);
        boolean voice = isle.now.kind == Isle.VOICE || isle.now.kind == Isle.WORDS; if (voice != waving) { waving = voice; waveAt = isle.at < 0 ? -10000 : frame; }
        pen.fade = shown * (voice ? Pen.clamp((frame - waveAt - 160) / 220f, 0, 1) : 1 - Pen.clamp((frame - waveAt) / 120f, 0, 1)); if (pen.fade > 0) drawWave(x, y, h);      // comes and goes with the words, never over an icon
        c.restore(); pen.fade = 1;
        if (wanted == null || g > 0.05f) return;
        final Isle now = isle.now;
        if (now.kind == Isle.OPEN) {
            hit("close", 0, 0, W, H, () -> { open = false; dirty = true; invalidate(); });
            hit("inside", x, y, x + w, y + h, () -> { });
            float top = y + (now.rows.size() == 1 ? 0 : 14);
            for (final Row r : now.rows) { hit("take " + r.due.key, x + w - r.button_w - 64, top, x + w, top + r.h, () -> press(r.due)); top += r.h; }
        } else if (now.run != null) hit("isle " + now.key, x - 20, 0, x + w + 20, y + h + 14, now.run);
        if (b > 0.9f && side != 0) { final String s = status; hit("side", x + w + 6, 0, x + w + 118, 112, () -> notice(s, 6000)); }
    }
    private void icon(Isle i, float x, float y, float s) {
        if (i.icon == Isle.PILL) pen.pill(x, y, s * 1.3f); else if (i.icon == Isle.TODO) pen.todo(x, y, s); else if (i.icon == Isle.EVENT) pen.calendar(x, y, s * 0.95f, i.day);
        else if (i.icon == Isle.MIC) pen.microphone(x, y, s, true, Pen.AMBER); else if (i.icon == Isle.WARNING) pen.warning(x, y, s, Pen.AMBER);
    }
    private void drawInside(Isle i, float x, float y, float w, float h) {
        if (i == null) return;
        switch (i.kind) {
            case Isle.THING:
                icon(i, x + 47, y + ISLE / 2, 42); pen.say(i.title, x + 82, y + 54, pen.semi, ISLE_TEXT, Pen.WHITE);
                if (!i.tail.isEmpty()) pen.say(i.tail, x + 97 + pen.width(i.title, pen.semi, ISLE_TEXT), y + 54, pen.semi, ISLE_TEXT, i.colour);
                break;
            case Isle.SAY: icon(i, x + 47, y + h / 2, 42); i.body.getPaint().setAlpha(Math.round(255 * pen.fade)); pen.put(i.body, x + (i.icon == Isle.NO_ICON ? 38 : 82), y + (h - i.body.getHeight()) / 2); break;
            case Isle.VOLUME: {
                float at = volumeAt.step(); pen.speaker(x + 48, y + 42, 40, volume == 0 ? 0 : volume < 50 ? 1 : 2, Pen.WHITE);
                pen.rect(x + 86, y + 37, x + 338, y + 47, 5, 0x40FFFFFF); if (at > 0.01f) pen.rect(x + 86, y + 37, x + 86 + Math.max(10, 252 * at), y + 47, 5, Pen.WHITE);
                pen.count(volume + "%", x + 358, y + 53, pen.semi, 31, Pen.WHITE); break;
            }
            case Isle.VOICE: pen.say(i.title, x + 106, y + 54, pen.semi, ISLE_TEXT, Pen.WHITE); break;
            case Isle.WORDS: {
                float off = wordsY.step(), top = y + (wordLines.size() < 5 ? (h - wordLines.size() * WORD_LINE) / 2 : 32), f = pen.fade;
                for (int k = Math.max(0, (int) (off / WORD_LINE) - 1); k < wordLines.size(); k++) {
                    float at = top + k * WORD_LINE - off; pen.fade = f * Pen.clamp((at - y + 16) / 40, 0, 1) * Pen.clamp((y + h - at - 46) / 30, 0, 1);      // comes and goes at the edges
                    if (pen.fade > 0) pen.say(wordLines.get(k), x + 178, at + 38, pen.strong, WORD, Pen.WHITE);
                }
                pen.fade = f; break;
            }
            default: {
                boolean single = i.rows.size() == 1; float top = y + (single ? 0 : 14), size = single ? 32 : 28;
                for (Row r : i.rows) {
                    float tx = x + (single ? 142 : 44), high = r.name.getHeight() + (r.detail == null ? 0 : r.detail.getHeight() + 4) + 40, ty = top + (r.h - high) / 2, half = single ? 42 : 32, mid = top + r.h / 2, end = x + w - (single ? 40 : 28);
                    if (single) { if (r.due.meds) pen.pill(x + 78, mid, 76); else pen.todo(x + 78, mid, 84); } else if (r != i.rows.get(0)) pen.rule(tx, end, top);
                    r.name.getPaint().setAlpha(Math.round(255 * pen.fade)); pen.put(r.name, tx, ty); ty += r.name.getHeight();
                    if (r.detail != null) { r.detail.getPaint().setAlpha(Math.round(153 * pen.fade)); pen.put(r.detail, tx, ty + 4); ty += r.detail.getHeight() + 4; }
                    pen.say(r.state, tx, ty + 34, pen.medium, single ? 29 : 27, r.colour);
                    pen.rect(end - r.button_w, mid - half, end, mid + half, half, r.main ? Pen.GREEN : 0xFF2C2C2E);
                    pen.middle(r.button, end - r.button_w / 2, mid + size * 0.36f, pen.strong, size, r.main ? 0xFF002B0C : Pen.WHITE);
                    top += r.h;
                }
            }
        }
    }

    // ---- a conversation ----
    private static final float[] BARS = { 30, 62, 92, 52, 24 };
    private boolean waving; private long waveAt = -10000;
    private void drawWave(float x, float y, float h) {
        float k = Pen.clamp((h - ISLE) / 60, 0, 1), s = 0.56f + 0.44f * k, left = x + 30 + 22 * k;
        for (int i = 0; i < 5; i++) {
            float part = call == THINKING || call == CONNECTING ? 0.22f + 0.4f * Math.max(0, (float) Math.sin(wave * 0.7f - i * 0.8f)) : 0.24f + 0.95f * level * (0.72f + 0.28f * (float) Math.sin(wave * (1 + i * 0.13f) + i * 1.9f));
            float bar = Math.max(9, BARS[i] * part) * s, bw = 8 * (0.8f + 0.2f * k), bx = left + i * (bw + 6 + 4 * k); pen.rect(bx, y + h / 2 - bar / 2, bx + bw, y + h / 2 + bar / 2, bw / 2, Pen.WHITE);
        }
    }
    private void drawGlow(Canvas c, float v) {
        float target = audio == null ? 0 : call == SPEAKING ? audio.voiceLevel : call == LISTENING ? audio.micLevel : 0;
        level += (target - level) * 0.25f; wave += 0.16f;
        float bright = call == THINKING || call == CONNECTING ? 0.72f + 0.14f * (float) Math.sin(wave * 0.45f) : 0.78f + 0.22f * level;
        if (glow != null) { image.setAlpha(Math.round(255 * v * bright)); c.drawBitmap(glow, null, all, image); }
    }

    // ---- Today and Spaces: drawn once, then only moved ----
    private final class Page { final RenderNode node = new RenderNode("page"); boolean stale = true; long stamp = -1; float scroll, max, foot; String title = ""; final List<Hit> hits = new ArrayList<>(); }
    private final Page today = new Page(), spaces = new Page();
    private float y;                               // running position while laying out a page
    private final Shader[] fades = new Shader[25]; private final Matrix place = new Matrix();

    private void drawPage(Page p, float x, ZonedDateTime t, long now, int minute) {
        Canvas c = pen.c; long stamp = minute + (p == today && !timers.isEmpty() ? now / 1000 * 1440 : 0);
        if (p.stale || p.stamp != stamp || !p.node.hasDisplayList()) {        // Android throws a recording away as soon as one frame goes by without it
            p.stale = false; p.stamp = stamp; p.hits.clear(); p.node.setPosition(0, 0, (int) W, 1 << 20); pen.c = p.node.beginRecording(); y = TOP;
            try { if (p == today) layToday(t.toLocalDate(), now); else laySpaces(t.toLocalDate(), now, minute); } finally { p.node.endRecording(); pen.c = c; }
            p.max = Math.max(0, y - BOTTOM); if (p.scroll > p.max) { p.scroll = p.max; shiftAt = frame; }      // everything has moved
        }
        c.save(); c.translate(x, 0);
        pen.say(p.title, SIDE, 84, pen.bold, 46, Pen.WHITE); if (p == today) drawWeather(now);
        int fade = window(c, TOP - 8, BOTTOM, p.scroll, p.scroll > 1 ? p.max - p.scroll : p.foot - BOTTOM);
        c.translate(0, -p.scroll); if (c.isHardwareAccelerated()) c.drawRenderNode(p.node); c.translate(0, p.scroll);
        close(c, TOP - 8, BOTTOM, fade); c.restore();
    }
    /** A part of the screen that scrolls. Text sinks into the sky at its edges instead of being cut in half, the more the further there is to go. */
    private static int window(Canvas c, float top, float bottom, float above, float below) {
        int fade = 5 * (int) Math.ceil(Pen.clamp(above / 40, 0, 1) * 4) + (int) Math.ceil(Pen.clamp(below / 40, 0, 1) * 4);
        if (fade == 0) c.save(); else c.saveLayer(0, top, W, bottom, null);
        c.clipRect(0, top, W, bottom); return fade;
    }
    private void close(Canvas c, float top, float bottom, int fade) {
        if (fade != 0) {
            if (fades[fade] == null) fades[fade] = new LinearGradient(0, 0, 0, 1, new int[] { Pen.alpha(0xFF000000, 1 - fade / 5 / 4f), 0xFF000000, 0xFF000000, Pen.alpha(0xFF000000, 1 - fade % 5 / 4f) }, new float[] { 0, 0.16f, 0.84f, 1 }, Shader.TileMode.CLAMP);
            place.setScale(1, bottom - top); place.postTranslate(0, top); fades[fade].setLocalMatrix(place);
            mask.setShader(fades[fade]); c.drawRect(0, top, W, bottom, mask);
        }
        c.restore();
    }
    private void pageHit(String key, float l, float t, float r, float b, boolean whole, Runnable run) { (recording == 1 ? today : spaces).hits.add(new Hit(key, l, t, r, b, whole, run)); }
    private int recording;

    private void drawWeather(long now) {
        if (weather == null || now - weather.at >= 3 * HOUR) return;
        String more = weather.rain >= 30 ? weather.rain + "% " + (weather.high <= (weather.fahrenheit ? 34 : 1) ? "snow" : "rain") : "H " + Math.round(weather.high) + "\u00b0  L " + Math.round(weather.low) + "\u00b0", temp = Math.round(weather.temp) + "\u00b0";
        float x = RIGHT - pen.width(more, pen.medium, 30); pen.say(more, x, 84, pen.medium, 30, Pen.SOFT);
        x -= 20 + pen.width(temp, pen.semi, 40); pen.say(temp, x, 84, pen.semi, 40, Pen.WHITE);
        pen.weather(x - 38, 70, 46, weather.code, sky.night());
    }

    private void paragraph(String s, int colour, String key, Runnable run) {
        StaticLayout l = pen.lines(s, pen.medium, 30, colour, RIGHT - SIDE, 5, false); pen.put(l, SIDE, y + 8);
        if (run != null) pageHit(key, 0, y - 10, W, y + l.getHeight() + 26, false, run);
        y += l.getHeight() + 28;
    }
    private void button(String s, String key, Runnable run) {
        float w = pen.width(s, pen.semi, 30) + 60; pen.rect(SIDE, y + 2, SIDE + w, y + 66, 32, 0x33FFFFFF); pen.say(s, SIDE + 30, y + 45, pen.semi, 30, Pen.WHITE);
        if (run != null) pageHit(key, 0, y - 10, SIDE + w + 60, y + 78, false, run); y += 82;
    }
    private void heading(String s) { y += 18; pen.say(s, SIDE, y + 28, pen.strong, 28, Pen.SOFT); y += 44; }
    /** A line of a list: when, what and where, what about it. The left side always is a time of day or a word; what counts down stands on the right. */
    private void row(boolean first, String left, String title, String place, String right, boolean counts, int colour, String key, Runnable run) {
        float x = SIDE + 182, size = counts ? 36 : 30, rw = right.isEmpty() ? 0 : counts ? pen.digits(right, pen.semi, size) : pen.width(right, pen.semi, size);
        if (run != null) rw = Math.max(rw, pen.width(CANCEL, pen.semi, 30));                    // so that nothing moves when it asks
        StaticLayout l = pen.lines(title, pen.semi, 36, Pen.WHITE, RIGHT - x - (rw > 0 ? rw + 24 : 0), 3, false); float top = y + 18, base = top + l.getLineBaseline(0);
        if (!first) pen.rule(SIDE, RIGHT, y);
        pen.say(left, SIDE, base, pen.medium, 36, Pen.SOFT); pen.put(l, x, top);
        if (counts) pen.count(right, RIGHT - pen.digits(right, pen.semi, size), base, pen.semi, size, colour); else pen.right(right, RIGHT, base, pen.semi, size, colour);
        y = top + l.getHeight();
        if (!place.isEmpty()) { StaticLayout at = pen.lines(place, pen.medium, 27, Pen.SOFT, RIGHT - x, 2, false); pen.put(at, x, y + 1); y += at.getHeight() + 1; }
        y += 17;
        if (run != null) pageHit(key, 0, top - 18, W, y, true, run);
    }
    private static final String CANCEL = "Tap to cancel";
    private void timer(boolean first, final Timers.Timer x, long now) {
        final String key = "timer " + x.id; boolean sure = armed(key), named = !x.label.isEmpty();
        row(first, x.clock ? ampm(time(x.due)) : "Timer", named ? x.label : x.clock ? "Alarm" : "Rings at " + ampm(time(x.due)), "", sure ? CANCEL : !x.clock ? remaining(x.due - now) : named ? "Alarm" : "",
            !x.clock && !sure, sure ? Pen.DUE_TEXT : x.clock ? Pen.SOFT : Pen.WHITE, key, () -> { if (twice(key)) on.cancelTimer(x.id); });
    }

    private void layToday(LocalDate day, final long now) {
        recording = 1; today.title = "Today"; today.foot = 0;
        if (unset) { paragraph("After a power cut the Echo gets the time from the internet. Your day is back as soon as it has.", Pen.WHITE, "", null); return; }
        boolean first = true, known = board != null && board.calendarAt > 0, old = known && now - board.calendarAt > 12 * HOUR; int todays = 0, e = 0, a = 0; LocalDate at = day;      // old: by then nobody knows whether anything was added
        if (known && (old || !board.calendarProblem.isEmpty())) {
            String why = board.calendarProblem;
            paragraph((asking == 2 ? "Muse didn\u2019t answer. " : "") + (old ? "No news from your calendar since " + since(board.calendarAt, now).replaceFirst("^(at|on) ", "") + ". " : "") + (why.isEmpty() || why.matches("(?s).*[.!?]") ? why : why + "."), Pen.DUE_TEXT, "", null);
            button(asking == 1 ? "Asking Muse\u2026" : "Ask again", "ask", asking == 1 ? null : on::refresh);
        }
        List<Timers.Timer> alarms = new ArrayList<>(); for (Timers.Timer x : timers) if (x.clock) alarms.add(x); else { timer(first, x, now); first = false; todays++; }
        List<Board.Event> events = new ArrayList<>(); if (known) for (Board.Event x : board.events) if (x.end > now && !time(x.start).toLocalDate().isAfter(day.plusDays(6))) events.add(x);
        while (e < events.size() || a < alarms.size()) {                 // both are in order of time
            Timers.Timer alarm = a < alarms.size() && (e == events.size() || alarms.get(a).due < events.get(e).start) ? alarms.get(a++) : null; Board.Event x = alarm == null ? events.get(e++) : null;
            LocalDate d = time(alarm != null ? alarm.due : x.start).toLocalDate(); boolean before = d.isBefore(day); if (before) d = day;
            if (!d.equals(at)) { heading(d.equals(day.plusDays(1)) ? "Tomorrow" : (d.isAfter(day.plusDays(6)) ? DAY : WEEKDAY).format(d)); at = d; first = true; }
            boolean is = d.equals(day); if (is) todays++;
            if (alarm != null) timer(first, alarm, now);
            else {
                boolean live = !x.allDay && x.start <= now, soon = is && !x.allDay && x.start > now && x.start - now < 30 * 60000L;
                row(first, x.allDay ? "All day" : live && before ? "Now" : ampm(time(x.start)), x.title, is ? x.place : "", live ? "Until " + until(x.end, now) : soon ? "In " + Math.max(1, (x.start - now + 59999) / 60000) + " min" : "", false, soon ? Pen.DUE_TEXT : Pen.SOFT, "", null);
            }
            first = false;
        }
        if (todays == 0 && e + a > 0) today.title = "Coming up";
        if (!known) paragraph(asking == 1 ? "Asking Muse for your calendar\u2026" : asking == 2 ? "Muse didn\u2019t answer. Tap here to ask again." : "Your calendar shows up here once Muse sends it.", Pen.WHITE, "ask", asking == 2 ? on::refresh : null);
        else if (e == 0 && !old && board.calendarProblem.isEmpty()) paragraph("Nothing left on the calendar.", Pen.WHITE, "", null);
        today.foot = y; footer(now, known && !old && board.calendarProblem.isEmpty());
    }
    private void footer(long now, boolean refresh) {
        y += 10;
        if (board == null || board.refreshedAt == 0 && board.calendarAt == 0) return;
        for (String p : board.problems) if (!p.equalsIgnoreCase(board.calendarProblem)) { StaticLayout l = pen.lines(p, pen.medium, 27, Pen.SOFT, RIGHT - SIDE, 0, false); pen.put(l, SIDE, y + 6); y += l.getHeight() + 10; }
        if (!refresh) return;
        long at = board.calendarAt > 0 ? board.calendarAt : board.refreshedAt;                 // as old as the oldest thing shown
        for (Board.Card k : board.cards) if (k.checklist && k.current) at = Math.min(at, k.updatedAt);
        String s = asking == 1 ? "Asking Muse for the latest\u2026" : (asking == 2 ? "Muse didn\u2019t answer. " : "") + "Updated " + (now - at < 90000 ? "just now" : since(at, now)) + ". Tap to refresh.";
        pen.say(s, SIDE, y + 34, pen.medium, 27, asking == 2 ? Pen.DUE_TEXT : Pen.SOFT); pageHit("refresh", 0, y, W, y + 56, false, on::refresh); y += 60;
    }

    /** Two columns of cards, each card under the shorter one; a single card gets the whole width. */
    private void laySpaces(LocalDate day, long now, int minute) {
        recording = 2; spaces.title = "Spaces"; spaces.foot = 0; places.setLength(0);
        if (unset) paragraph("Your lists are back as soon as the clock is set.", Pen.WHITE, "", null);
        else if (board == null || board.cards.isEmpty()) paragraph("Lists and notes from your Spaces show up here once Muse sends them.", Pen.WHITE, "", null);
        else {
            int n = board.cards.size(); boolean wide = n == 1; float w = wide ? RIGHT - SIDE : (RIGHT - SIDE - 20) / 2; float[] end = { TOP + 4, TOP + 4 }, top = new float[n], high = new float[n]; int[] col = new int[n], last = new int[2];
            for (int i = 0; i < n; i++) { int c = col[i] = wide || end[0] <= end[1] ? 0 : 1; top[i] = end[c]; high[i] = card(board.cards.get(i), 0, 0, w, day, minute, false); end[c] += high[i] + 20; last[c] = i; }
            if (!wide && Math.abs(end[0] - end[1]) <= 90) { int c = end[0] < end[1] ? 0 : 1; high[last[c]] += end[1 - c] - end[c]; }       // nearly the same: both end on one line
            for (int i = 0; i < n; i++) { float x = SIDE + col[i] * (w + 20); pen.glass(x, top[i], x + w, top[i] + high[i], 44, sky.night()); card(board.cards.get(i), x, top[i], w, day, minute, true); }
            y = Math.max(end[0], end[1]) - 6;
        }
        if (!placed.contentEquals(places)) { placed = places.toString(); shiftAt = frame; }
        spaces.foot = y - 14; if (!unset) footer(now, true);
    }
    /** Lays a card out, and draws it on the second go. Returns its height. Nothing in it is ever cut off: the end may be the dose, and the page scrolls. */
    private float card(Board.Card k, float x, float top, float w, LocalDate day, int minute, boolean draw) {
        float in = 32, at = top + 26, room = w - 2 * in;
        StaticLayout l = pen.lines(k.title, pen.strong, 28, Pen.SOFT, room, 0, false); if (draw) pen.put(l, x + in, at); at += l.getHeight() + 8;
        if (!k.checklist) {
            l = pen.lines(k.text, pen.medium, 28, Pen.WHITE, room, 0, false); if (draw) pen.put(l, x + in, at); at += l.getHeight();
            LocalDate from = time(k.updatedAt).toLocalDate();
            if (from.isBefore(day)) { if (draw) pen.say("From " + (from.isAfter(day.minusDays(7)) ? WEEKDAY : DATE).format(from), x + in, at + 36, pen.medium, 27, Pen.SOFT); at += 44; }
            return at + 28 - top;
        }
        if (!k.current) { l = pen.lines("Waiting for today\u2019s list", pen.medium, 27, Pen.DUE_TEXT, room, 2, false); if (draw) pen.put(l, x + in, at - 4); at += l.getHeight() + 4; }
        boolean wide = w > 600, first = true;
        for (final Board.Item i : k.items) {
            final Due d = due(k, i); boolean late = late(k, i, minute); boolean sure = armed(ask(d)); String s = (late && !sure ? "Due " : "") + state(d); float tx = x + in + 74, tr = room - 74 - (wide ? 230 : 0), start = at;
            if (!first && draw) pen.rule(tx, x + w - in, at); first = false;
            StaticLayout name = pen.lines(i.text, pen.strong, 34, k.current ? Pen.WHITE : Pen.SOFT, tr, 0, false), detail = i.detail.isEmpty() ? null : pen.lines(i.detail, pen.medium, 27, Pen.SOFT, tr, 0, false);
            int colour = i.waiting == 2 || late || sure ? Pen.DUE_TEXT : i.done && i.waiting == 0 ? 0xFFA6F0B8 : Pen.SOFT;
            float high = name.getHeight() + (detail == null ? 0 : detail.getHeight() + 2) + (wide || s.isEmpty() ? 0 : 36), row = Math.max(84, high + (!wide && k.current && s.isEmpty() ? 66 : 30)), ty = at + (row - high) / 2, mid = high > 90 ? ty + name.getLineBottom(0) / 2f : at + row / 2;      // beside the first line when there are many. Room for "Saving" is there before it is needed, so that a tap moves nothing
            if (draw) {
                pen.ring(x + in + 26, Math.max(mid, at + 34), 26, !k.current ? Pen.NONE : i.waiting == 1 ? Pen.WAITING : i.done && i.waiting == 0 ? Pen.DONE : late || i.waiting == 2 ? Pen.LATE : Pen.OPEN);
                pen.put(name, tx, ty); ty += name.getHeight(); if (detail != null) { pen.put(detail, tx, ty + 2); ty += detail.getHeight() + 2; }
                if (wide) pen.right(s, x + w - in, mid + 10, pen.medium, 28, colour); else pen.say(s, tx, ty + 28, pen.medium, 27, colour);
                if (k.current) { pageHit("item " + d.key, x, start, x + w, start + row, true, () -> press(d)); places.append(d.key).append(Math.round(start)).append(' '); }
            }
            at += row;
        }
        return at + 12 - top;
    }
    private final StringBuilder places = new StringBuilder(); private String placed = "";      // where the items are on Spaces

    // ---- something Muse wants to show ----
    private float panelScroll, panelMax; private final List<StaticLayout> panelLines = new ArrayList<>();
    private void drawPanel(Commands.Panel p, ZonedDateTime t, float seen, float down, float glow) {
        Canvas c = pen.c; pen.fade = seen; String s = clock(t); float top = TOP + down, bottom = H - 36 * glow;            // the text ends above the light of a conversation
        pen.right(s, RIGHT, 84 + down, pen.semi, 40, Pen.SOFT); pen.say(pen.fit(p.title, pen.bold, 46, RIGHT - SIDE - 40 - pen.width(s, pen.semi, 40)), SIDE, 84 + down, pen.bold, 46, Pen.WHITE);
        int fade = window(c, top - 4, bottom, panelScroll, panelMax - panelScroll); float at = top + 10 - panelScroll; boolean first = true;
        for (StaticLayout l : panelLines) {
            boolean text = first && !p.text.isEmpty(); l.getPaint().setAlpha(Math.round(255 * seen));
            if (!text) { if (!first) pen.rule(SIDE, RIGHT, at); at += 16; }
            pen.put(l, SIDE, at); at += l.getHeight() + (text ? 20 : 16); first = false;
        }
        close(c, top - 4, bottom, fade); pen.fade = 1; panelMax = Math.max(0, at + panelScroll - (bottom - 20)); panelScroll = Math.min(panelScroll, panelMax);
        if (mode == PANEL) hit("panel", 0, 0, W, H, () -> { if (call != IDLE) on.talk(); else on.closePanel(); });
    }

    private Timers.Timer lastRing;
    private void drawRinging(Timers.Timer r, float seen) {
        pen.fade = seen; String s = r.label.isEmpty() ? r.clock ? "Alarm" : "Timer" : r.label;
        StaticLayout l = pen.lines(s, pen.semi, pen.width(s, pen.semi, 104) > RIGHT - SIDE ? 64 : 104, Pen.WHITE, RIGHT - SIDE, 0, true); if (l.getLineCount() > 2) l = pen.lines(s, pen.semi, 48, Pen.WHITE, RIGHT - SIDE, 0, true);
        float beat = 0.5f + 0.5f * (float) Math.sin(frame / 190.0), grow = 5 * beat, y = 196 - l.getHeight() / 2f;
        String what = r.clock ? ampm(time(r.due)) : "Time\u2019s up"; float w = pen.width(what, pen.semi, 38);
        pen.bell(W / 2 - w / 2 - 4, 62, 38, Pen.DUE_TEXT);
        pen.say(what, W / 2 - w / 2 + 28, 76, pen.semi, 38, Pen.DUE_TEXT); pen.put(l, SIDE, y);
        pen.rect(W / 2 - 170 - grow, 318 - grow, W / 2 + 170 + grow, 410 + grow, 46 + grow, Pen.AMBER); pen.middle("Stop", W / 2, 377, pen.strong, 40, 0xFF2B1600);
        pen.middle("or say \u201cHey Muse\u201d", W / 2, 452, pen.medium, 27, Pen.SOFT); pen.fade = 1;
        if (mode == RINGING) hit("stop", 0, 0, W, H, on::stopRinging);
    }

    // ---- touch ----
    // A check mark here is a medicine in the owner's record. So only a deliberate tap counts: one finger, short, in place, on what was on the screen for a moment already.
    private static final class Hit {
        final String key; final RectF at; final boolean whole; final Runnable run;                      // whole: only while all of it can be read
        Hit(String key, float l, float t, float r, float b, boolean whole, Runnable run) { this.key = key; at = new RectF(l, t, r, b); this.whole = whole; this.run = run; }
    }
    private final List<Hit> hits = new ArrayList<>();
    private static final int NOT = 0, LIST = 1, PAGES = 2;
    private final int slop; private final OverScroller roll; private VelocityTracker speed;
    private float downX, downY, grabbed; private int drag, pageTo, mode, settle; private boolean early, dead, still; private long modeAt; private String downKey;

    private int mode() {
        for (Timers.Timer x : timers) if (x.ringing) return RINGING;
        return clockOnly && call == IDLE && panel == null ? NIGHT : panel != null ? PANEL : call != IDLE ? CALL : HOME;
    }
    void go(int page) {
        if (page != pageTo) { dirty = true; roll.abortAnimation(); }
        pageTo = page; frame = up(); pageAt.go(page, SLOW); invalidate();
    }
    private Page page() { return mode != HOME ? null : pageTo == 1 ? today : pageTo == 2 ? spaces : null; }
    private void scrollTo(float v) { Page p = page(); if (p != null) p.scroll = Pen.clamp(v, 0, p.max); else if (mode == PANEL) panelScroll = Pen.clamp(v, 0, panelMax); }
    private float scrolled() { Page p = page(); return p != null ? p.scroll : mode == PANEL ? panelScroll : 0; }
    private float furthest() { Page p = page(); return p != null ? p.max : mode == PANEL ? panelMax : 0; }
    /** What lies under the finger: the last thing drawn is on top, and a page lies under everything else. */
    private Hit find(float x, float y) {
        for (int i = hits.size() - 1; i >= 0; i--) if (hits.get(i).at.contains(x, y)) return hits.get(i);
        Page p = page(); if (p != null && y > TOP - 8 && y < BOTTOM) for (Hit h : p.hits) if (h.at.contains(x, y + p.scroll)) return h;
        return null;
    }
    private void press(Hit h) {
        Page p = page();
        if (h.whole && p != null) {                                          // half under the edge: bring it into view first
            float over = Math.min(h.at.bottom, h.at.top + 300) - p.scroll - (BOTTOM - 20), under = TOP - 8 - (h.at.top - p.scroll), by = over > 14 ? over + 10 : under > 14 ? -under - 10 : 0;
            by = Pen.clamp(p.scroll + by, 0, p.max) - p.scroll;
            if (Math.abs(by) > 6) { roll.startScroll(0, Math.round(p.scroll), 0, Math.round(by), FAST); shiftAt = up(); invalidate(); return; }
        }
        h.run.run();
    }
    @Override public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX() * W / Math.max(1, getWidth()), y = e.getY() * H / Math.max(1, getHeight()); long now = up(); frame = now;
        if (speed == null) speed = VelocityTracker.obtain();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                speed.clear(); speed.addMovement(e); downX = x; downY = y; drag = NOT; dead = false;
                early = now - modeAt < settle;                              // more slaps at an alarm that has stopped, the second half of a double tap
                still = roll.isFinished() && !pageAt.busy() && now - shiftAt >= 700;      // nothing moved under the finger
                roll.abortAnimation(); Hit h = find(x, y); downKey = h == null ? null : h.key;
                if (mode == RINGING && mode() == RINGING && !early) { early = true; on.stopRinging(); }   // no aiming needed for this one
                return true;
            }
            case MotionEvent.ACTION_POINTER_DOWN: dead = true; if (drag == PAGES) letGo(0); return true;
            case MotionEvent.ACTION_CANCEL: if (drag == PAGES) letGo(0); early = true; drag = NOT; return true;
            case MotionEvent.ACTION_MOVE:
                speed.addMovement(e); if (early || dead) return true;
                if (drag == NOT && Math.max(Math.abs(y - downY), Math.abs(x - downX)) > slop) {
                    boolean across = Math.abs(x - downX) > Math.abs(y - downY);
                    if (across && mode == HOME) { drag = PAGES; grabbed = pageAt.now(); downX = x; if (open) { open = false; dirty = true; } }
                    else if (!across && furthest() > 0) { drag = LIST; grabbed = scrolled(); downY = y; }
                    else dead = true;
                }
                if (drag == LIST) scrollTo(grabbed + downY - y);
                if (drag == PAGES) { float at = grabbed + (downX - x) / W; pageAt.set(at < 0 ? at * 0.28f : at > 2 ? 2 + (at - 2) * 0.28f : at); }
                if (drag != NOT) invalidate();
                return true;
            case MotionEvent.ACTION_UP: {
                speed.addMovement(e); speed.computeCurrentVelocity(1000);
                if (early || dead) return true;
                if (drag == PAGES) letGo(speed.getXVelocity() * W / Math.max(1, getWidth()));
                else if (drag == LIST) { roll.fling(0, Math.round(scrolled()), 0, Math.round(-speed.getYVelocity() * H / Math.max(1, getHeight())), 0, 0, 0, Math.round(furthest())); invalidate(); }
                else if (mode == CALL && mode() == CALL) on.talk();          // a conversation is ended by any touch: nothing on the screen can go wrong
                else if (still && now - shiftAt >= 700 && e.getEventTime() - e.getDownTime() < 1500) { Hit h = find(x, y); if (h != null && h.key.equals(downKey)) press(h); }
                drag = NOT; return true;
            }
            default: return true;
        }
    }
    /** To the page the finger was heading for. */
    private void letGo(float speed) {
        float at = pageAt.now(); int to = pageTo; drag = NOT;
        if (speed < -500 || at - pageTo > 0.2f && speed < 500) to = pageTo + 1; else if (speed > 500 || pageTo - at > 0.2f && speed > -500) to = pageTo - 1;
        go(Math.max(0, Math.min(2, to)));
    }
}
