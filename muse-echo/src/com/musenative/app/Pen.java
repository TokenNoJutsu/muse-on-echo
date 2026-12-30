package com.musenative.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;

/** Letters, shapes and small pictures. Everything goes through fade, so that a group can come and go as one. */
final class Pen {
    static final int WHITE = 0xFFFFFFFF, SOFT = 0xDFFFFFFF, DIM = 0x99EBEBF5, LINE = 0x3DFFFFFF,
        AMBER = 0xFFFF9F0A, DUE_TEXT = 0xFFFFB340, GREEN = 0xFF30D158;      // amber: something needs the owner. DUE_TEXT is the same for words on glass
    private static final int SUN = 0xFFFFD60A;

    final Typeface medium, semi, strong, bold;
    final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Path path = new Path();
    private final RectF box = new RectF();
    Canvas c;
    float fade = 1;

    Pen(Context context) {
        medium = face(context, 500); semi = face(context, 600); strong = face(context, 650); bold = face(context, 700);
        line.setStyle(Paint.Style.STROKE); line.setStrokeCap(Paint.Cap.ROUND); line.setStrokeJoin(Paint.Join.ROUND);
    }
    private static Typeface face(Context c, int weight) {
        try {
            Typeface t = new Typeface.Builder(c.getAssets(), "fonts/Inter.ttf").setFontVariationSettings("'wght' " + weight).setWeight(weight).build();
            if (t != null) return t;
        } catch (RuntimeException e) { android.util.Log.w("MuseNative", "font: " + e); }
        return weight > 550 ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT;
    }

    static float clamp(float v, float a, float b) { return v < a ? a : v > b ? b : v; }
    static int alpha(int colour, float a) { return (colour & 0xFFFFFF) | Math.round((colour >>> 24) * clamp(a, 0, 1)) << 24; }
    private int ink(int colour) { return fade >= 1 ? colour : alpha(colour, fade); }

    // ---- letters ----
    private TextPaint text(Typeface f, float size, int colour) {
        text.setTypeface(f); text.setTextSize(size); text.setColor(ink(colour)); text.setLetterSpacing(size > 36 ? -0.014f : 0);      // small letters need their room to be read across a kitchen
        return text;
    }
    float width(String s, Typeface f, float size) { return text(f, size, WHITE).measureText(s); }
    float digits(String s, Typeface f, float size) {
        TextPaint p = text(f, size, WHITE); float cell = p.measureText("0"), w = 0;
        for (int i = 0; i < s.length(); i++) w += Character.isDigit(s.charAt(i)) ? cell : p.measureText(s, i, i + 1);
        return w;
    }
    String fit(String s, Typeface f, float size, float room) { return TextUtils.ellipsize(s, text(f, size, WHITE), Math.max(0, room), TextUtils.TruncateAt.END).toString(); }
    void say(String s, float x, float base, Typeface f, float size, int colour) { c.drawText(s, x, base, text(f, size, colour)); }
    /** For numbers that count: every digit equally wide, so nothing around them trembles. */
    void count(String s, float x, float base, Typeface f, float size, int colour) {
        TextPaint p = text(f, size, colour); float cell = p.measureText("0");
        for (int i = 0; i < s.length(); i++) { float w = p.measureText(s, i, i + 1), room = Character.isDigit(s.charAt(i)) ? cell : w; c.drawText(s, i, i + 1, x + (room - w) / 2, base, p); x += room; }
    }
    void right(String s, float x, float base, Typeface f, float size, int colour) { say(s, x - width(s, f, size), base, f, size, colour); }
    void middle(String s, float x, float base, Typeface f, float size, int colour) { say(s, x - width(s, f, size) / 2, base, f, size, colour); }
    /** At most so many lines; 0: all of it, for whatever must not lose its end. */
    StaticLayout lines(String s, Typeface f, float size, int colour, float room, int most, boolean centred) {
        StaticLayout.Builder b = StaticLayout.Builder.obtain(s, 0, s.length(), new TextPaint(text(f, size, colour)), Math.max(1, (int) room))
            .setAlignment(centred ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_NORMAL).setLineSpacing(0, 1.04f).setIncludePad(false);
        return (most > 0 ? b.setMaxLines(most).setEllipsize(TextUtils.TruncateAt.END) : b).build();
    }
    void put(StaticLayout l, float x, float y) { c.save(); c.translate(x, y); l.draw(c); c.restore(); }
    /** The outline of a text, to draw it at any size without setting it again. */
    void outline(String s, Typeface f, float size, float spacing, float x, float base, Path into) {
        TextPaint p = text(f, size, WHITE); float was = p.getLetterSpacing();
        p.setLetterSpacing(spacing); p.getTextPath(s, 0, s.length(), x, base, into); p.setLetterSpacing(was);
    }

    // ---- shapes ----
    void rect(float l, float t, float r, float b, float radius, int colour) { fill.setColor(ink(colour)); box.set(l, t, r, b); c.drawRoundRect(box, radius, radius, fill); }
    void circle(float x, float y, float r, int colour) { fill.setColor(ink(colour)); c.drawCircle(x, y, r, fill); }
    void shape(Path p, int colour) { fill.setColor(ink(colour)); c.drawPath(p, fill); }
    void rule(float l, float r, float y) { fill.setColor(ink(LINE)); c.drawRect(l, y - 0.75f, r, y + 0.75f, fill); }
    private Paint stroke(float w, int colour) { line.setStrokeWidth(w); line.setColor(ink(colour)); return line; }

    /** Glass: a pane with Apple's soft corners and a thin bright edge. */
    void glass(float l, float t, float r, float b, float radius, boolean night) {
        corners(path, l, t, r, b, radius);
        shape(path, night ? 0x1AFFFFFF : 0x57102448);
        corners(path, l + 0.5f, t + 0.5f, r - 0.5f, b - 0.5f, radius); c.drawPath(path, stroke(1, 0x29FFFFFF));
    }
    /** A rectangle whose edges run into the corners without a break, as iOS draws them. */
    private static void corners(Path p, float l, float t, float r, float b, float k) {
        k = Math.min(k, Math.min(r - l, b - t) / 2 / 1.528665f);
        float a = 1.52866483f * k, e = 1.08849323f * k, f = 0.86840689f * k, g = 0.66993427f * k, h = 0.065496f * k, i = 0.63149399f * k, j = 0.07491100f * k,
            m = 0.37282392f * k, n = 0.16905899f * k, o = 0.16906013f * k, q = 0.37282401f * k, s = 0.07491176f * k, u = 0.63149399f * k;
        p.reset(); p.moveTo(l + a, t); p.lineTo(r - a, t);
        p.cubicTo(r - e, t, r - f, t, r - g, t + h); p.lineTo(r - i, t + j); p.cubicTo(r - m, t + n, r - o, t + q, r - s, t + u); p.cubicTo(r, t + f, r, t + e, r, t + a);
        p.lineTo(r, b - a); p.cubicTo(r, b - e, r, b - f, r - h, b - g); p.lineTo(r - j, b - i); p.cubicTo(r - n, b - m, r - q, b - o, r - u, b - s); p.cubicTo(r - f, b, r - e, b, r - a, b);
        p.lineTo(l + a, b); p.cubicTo(l + e, b, l + f, b, l + g, b - h); p.lineTo(l + i, b - j); p.cubicTo(l + m, b - n, l + o, b - q, l + s, b - u); p.cubicTo(l, b - f, l, b - e, l, b - a);
        p.lineTo(l, t + a); p.cubicTo(l, t + e, l, t + f, l + h, t + g); p.lineTo(l + j, t + i); p.cubicTo(l + n, t + m, l + q, t + o, l + u, t + s); p.cubicTo(l + f, t, l + e, t, l + a, t); p.close();
    }

    // ---- the round button of a checklist ----
    static final int OPEN = 0, LATE = 1, WAITING = 2, DONE = 3, NONE = 4;
    /** Half the width is r. A check mark only for DONE: Muse has confirmed it. */
    void ring(float x, float y, float r, int state) {
        float w = r * 0.15f, k = r - w / 2;
        if (state == DONE) {
            circle(x, y, r, GREEN);
            float s = r / 26; path.reset(); path.moveTo(x - 10.5f * s, y + 1.2f * s); path.lineTo(x - 3.2f * s, y + 8.5f * s); path.lineTo(x + 10.8f * s, y - 7.5f * s); c.drawPath(path, stroke(5.4f * s, WHITE));
        } else if (state == WAITING) { stroke(w, WHITE); box.set(x - k, y - k, x + k, y + k); for (int i = 0; i < 4; i++) c.drawArc(box, i * 90 + 14, 48, false, line); }
        else if (state == NONE) c.drawLine(x - r * 0.4f, y, x + r * 0.4f, y, stroke(w, 0x80FFFFFF));
        else c.drawCircle(x, y, k, stroke(w, state == LATE ? AMBER : 0x8CFFFFFF));
    }

    // ---- small pictures, s wide, x and y are the middle ----
    void pill(float x, float y, float s) {
        c.save(); c.translate(x, y); c.rotate(-45); c.scale(s / 24, s / 24);
        path.reset(); path.moveTo(0, -4.6f); path.lineTo(-5.4f, -4.6f); box.set(-10, -4.6f, -0.8f, 4.6f); path.arcTo(box, 270, -180); path.lineTo(0, 4.6f); path.close(); shape(path, AMBER);
        path.reset(); path.moveTo(0, -4.6f); path.lineTo(5.4f, -4.6f); box.set(0.8f, -4.6f, 10, 4.6f); path.arcTo(box, 270, 180); path.lineTo(0, 4.6f); path.close(); shape(path, 0xFFFFD9A0);
        c.restore();
    }
    void todo(float x, float y, float s) {
        c.drawCircle(x, y, s * 0.38f, stroke(s * 0.1f, AMBER));
        path.reset(); path.moveTo(x - s * 0.15f, y + s * 0.01f); path.lineTo(x - s * 0.04f, y + s * 0.12f); path.lineTo(x + s * 0.16f, y - s * 0.12f); c.drawPath(path, stroke(s * 0.1f, 0xFFFFD9A0));
    }
    void calendar(float x, float y, float s, int day) {
        float l = x - s / 2, t = y - s / 2, q = s * 0.26f;
        rect(l, t, l + s, t + s, q, WHITE);
        path.reset(); path.moveTo(l, t + s * 0.3f); path.lineTo(l, t + q); box.set(l, t, l + 2 * q, t + 2 * q); path.arcTo(box, 180, 90); path.lineTo(l + s - q, t); box.set(l + s - 2 * q, t, l + s, t + 2 * q); path.arcTo(box, 270, 90); path.lineTo(l + s, t + s * 0.3f); path.close();
        shape(path, 0xFFFF453A);
        middle(Integer.toString(day), x, t + s * 0.83f, semi, s * 0.52f, 0xFF1D1D1F);
    }
    /** A stopwatch with what is left of a countdown. The hand and the crown tell it from the round button of a checklist. */
    void timer(float x, float y, float s, float left, int colour) {
        float r = s * 0.38f, w = s * 0.1f; double hand = Math.PI * 2 * (clamp(left, 0, 1) - 0.25); y += s * 0.07f;
        c.drawCircle(x, y, r, stroke(w, alpha(colour, 0.36f))); box.set(x - r, y - r, x + r, y + r); if (left > 0.005f) c.drawArc(box, -90, 360 * clamp(left, 0, 1), false, stroke(w, colour));
        c.drawLine(x - s * 0.1f, y - r - s * 0.17f, x + s * 0.1f, y - r - s * 0.17f, stroke(w, colour)); c.drawLine(x, y, x + r * 0.5f * (float) Math.cos(hand), y + r * 0.5f * (float) Math.sin(hand), line);
    }
    void bell(float x, float y, float s, int colour) {
        c.save(); c.translate(x, y); c.scale(s / 24, s / 24);
        path.reset(); path.moveTo(-8, 6); path.cubicTo(-5.6f, 3.6f, -6.2f, 0.5f, -6, -2.5f); path.cubicTo(-5.8f, -6.2f, -3.4f, -8.6f, 0, -8.6f); path.cubicTo(3.4f, -8.6f, 5.8f, -6.2f, 6, -2.5f); path.cubicTo(6.2f, 0.5f, 5.6f, 3.6f, 8, 6); path.close(); shape(path, colour);
        box.set(-2.6f, 5.4f, 2.6f, 10.4f); fill.setColor(ink(colour)); c.drawArc(box, 0, 180, true, fill); circle(0, -9, 1.6f, colour);
        c.restore();
    }
    void microphone(float x, float y, float s, boolean off, int colour) {
        c.save(); c.translate(x, y); c.scale(s / 24, s / 24);
        rect(-3.4f, -10, 3.4f, 2.6f, 3.4f, colour); stroke(1.9f, colour); path.reset(); path.moveTo(-6.6f, -1); path.cubicTo(-6.4f, 7.6f, 6.4f, 7.6f, 6.6f, -1); path.moveTo(0, 5.8f); path.lineTo(0, 9.6f); c.drawPath(path, line);
        if (off) { c.drawLine(-8.5f, -8.5f, 8.5f, 8.5f, stroke(4.6f, 0xFF000000)); c.drawLine(-8.5f, -8.5f, 8.5f, 8.5f, stroke(1.9f, colour)); }
        c.restore();
    }
    void warning(float x, float y, float s, int colour) { circle(x, y, s * 0.42f, colour); c.drawLine(x, y - s * 0.19f, x, y + s * 0.03f, stroke(s * 0.1f, 0xFF000000)); circle(x, y + s * 0.2f, s * 0.06f, 0xFF000000); }
    void speaker(float x, float y, float s, int waves, int colour) {
        c.save(); c.translate(x, y); c.scale(s / 24, s / 24);
        path.reset(); path.moveTo(-10, -3.2f); path.lineTo(-6, -3.2f); path.lineTo(-0.6f, -7.8f); path.lineTo(-0.6f, 7.8f); path.lineTo(-6, 3.2f); path.lineTo(-10, 3.2f); path.close(); shape(path, colour); c.drawPath(path, stroke(1.4f, colour));
        for (int i = 0; i < waves; i++) { float r = 4.2f + i * 3.8f; box.set(-r + 1, -r, r + 1, r); c.drawArc(box, -45, 90, false, stroke(1.9f, colour)); }
        c.restore();
    }
    /** An Open-Meteo weather code. */
    void weather(float x, float y, float s, int code, boolean night) {
        c.save(); c.translate(x, y); c.scale(s / 30, s / 30);
        if (code <= 1) { if (night) moon(0, 0, 1); else sun(0, 0, 6.2f, true); }
        else {
            boolean below = code >= 45; float cy = below ? -4 : 0;
            if (code == 2) { if (night) moon(6, -6, 0.72f); else sun(4.5f, -4.5f, 6, false); }
            path.reset(); path.moveTo(-7, cy + 9.5f); path.cubicTo(-15, cy + 9, -14.6f, cy - 1.6f, -7.5f, cy - 2.1f); path.cubicTo(-5.6f, cy - 10.4f, 5.6f, cy - 9.4f, 6.6f, cy - 1);
            path.cubicTo(13.4f, cy - 1.4f, 13.4f, cy + 9.5f, 6, cy + 9.5f); path.close(); shape(path, WHITE);
            if (code == 45 || code == 48) { stroke(2, WHITE); c.drawLine(-9, 9.5f, 9, 9.5f, line); c.drawLine(-5, 13.4f, 5, 13.4f, line); }
            else if (code >= 71 && code <= 77 || code == 85 || code == 86) for (int i = -1; i <= 1; i++) circle(i * 6.4f, 11 + (i & 1) * 1.6f, 1.6f, WHITE);
            else if (code >= 95) { path.reset(); path.moveTo(1.6f, 6.4f); path.lineTo(-3.4f, 11.6f); path.lineTo(1.6f, 11.6f); path.lineTo(-1.6f, 16); c.drawPath(path, stroke(2.2f, SUN)); }
            else if (code >= 51) { stroke(2, 0xFF7FD4FF); for (int i = -1; i <= 1; i++) c.drawLine(i * 6 + 0.8f, 9, i * 6 - 0.9f, 13.6f, line); }
        }
        c.restore();
    }
    private void sun(float x, float y, float r, boolean rays) { circle(x, y, r, SUN); if (rays) { stroke(2, SUN); for (int i = 0; i < 8; i++) { double a = i * Math.PI / 4; float cos = (float) Math.cos(a), sin = (float) Math.sin(a); c.drawLine(x + 9.4f * cos, y + 9.4f * sin, x + 12 * cos, y + 12 * sin, line); } } }
    private void moon(float x, float y, float k) {
        path.reset(); path.moveTo(x + 9 * k, y + 3 * k); path.cubicTo(x + 2 * k, y + 6 * k, x - 6 * k, y - k, x - 2.6f * k, y - 9.6f * k); path.cubicTo(x - 14 * k, y - 6 * k, x - 11.4f * k, y + 10.4f * k, x, y + 10.2f * k); path.cubicTo(x + 4.6f * k, y + 10 * k, x + 7.8f * k, y + 7 * k, x + 9 * k, y + 3 * k); path.close();
        shape(path, WHITE);
    }
}
