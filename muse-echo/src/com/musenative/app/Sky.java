package com.musenative.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import java.io.InputStream;

/** The picture behind everything: the sky outside, by where the sun is and what the weather does. Sixteen pictures, all dark enough for white text. */
final class Sky {
    private static final long BLEND = 1100;
    private static final float[] STARS = { 86, 66, 190, 168, 150, 120, 70, 176, 884, 40, 792, 120, 836, 74, 900, 196, 60, 268, 874, 322, 210, 316, 820, 262 };

    private final Context context;
    private final Runnable loaded;
    private final Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG), dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private Bitmap now, before;
    private String name = "", shown = "", last = "";  // the picture that is wanted, the one on the screen, and the one it follows
    private long since;

    /** Loaded runs on the main thread, when there is something new to draw. */
    Sky(Context c, Runnable loaded) { context = c; this.loaded = loaded; }

    /** Minutes of the day for now, sunrise and sunset (-1 when unknown: then six and six); an Open-Meteo weather code. */
    static String name(int minute, int sunrise, int sunset, int code) {
        int up = sunrise < 0 ? 360 : sunrise, down = sunset < 0 ? 1080 : sunset;
        String phase = minute < up - 35 || minute >= down + 40 ? "night" : minute < up + 45 ? "dawn" : minute >= down - 30 ? "dusk" : "day";
        return phase + (code <= 1 ? "-clear" : code == 2 ? "-partly" : code <= 48 ? "-cloudy" : "-wet");
    }
    boolean night() { return shown.startsWith("night"); }
    private float blend(long frame) { return Math.max(0, Math.min(1, (frame - since) / (float) BLEND)); }
    /** How much of what is to be seen is a day sky, 0 to 1. */
    float day(long frame) { float in = blend(frame); return (night() ? 0 : in) + (last.startsWith("night") ? 0 : 1 - in); }

    void show(final String wanted) {
        if (wanted.equals(name)) return;
        name = wanted;
        final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());
        new Thread(() -> {                            // about 30 ms on the Echo: too long for a frame
            final Bitmap b = picture(context, wanted);
            ui.post(() -> { if (b != null && wanted.equals(name)) { before = now; now = b; last = shown.isEmpty() ? wanted : shown; shown = wanted; since = android.os.SystemClock.uptimeMillis(); loaded.run(); } });
        }, "sky").start();
    }
    static Bitmap picture(Context c, String name) {
        try (InputStream in = c.getAssets().open("sky/" + name + ".webp")) {
            BitmapFactory.Options o = new BitmapFactory.Options(); o.inScaled = false; o.inPreferredConfig = Bitmap.Config.HARDWARE;
            return BitmapFactory.decodeStream(in, null, o);
        } catch (java.io.IOException | RuntimeException e) { android.util.Log.w("MuseNative", "sky: " + e); return null; }
    }

    /** True while one sky fades into the next. */
    boolean draw(Canvas c, RectF all, long frame) {
        float in = before == null ? 1 : blend(frame);
        if (in >= 1) before = null;
        if (now == null) c.drawColor(0xFF0A1230);
        else {
            if (before != null) { paint.setAlpha(255); c.drawBitmap(before, null, all, paint); }
            paint.setAlpha(Math.round(255 * in)); c.drawBitmap(now, null, all, paint);
        }
        return frame - since < BLEND;                 // also while only the stars come in
    }
    /** Clouds hide the stars. */
    private static boolean starry(String name) { return name.equals("night-clear") || name.equals("night-partly"); }
    void stars(Canvas c, long frame, float bright) {
        float in = blend(frame); int a = Math.round(230 * bright * ((starry(shown) ? in : 0) + (starry(last) ? 1 - in : 0))); if (a <= 2) return;
        dot.setColor(0xFFFFFFFF); dot.setAlpha(a);
        for (int i = 0; i < STARS.length; i += 2) c.drawCircle(STARS[i], STARS[i + 1], i % 6 == 0 ? 2 : 1.3f, dot);
    }
}
