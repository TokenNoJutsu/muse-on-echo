package com.musenative.app;

/** The screen's colours, taken from the real sky outside: where the sun is, and whether it is overcast. */
final class Sky {
    static final int NIGHT = 0, DAWN = 1, DAY = 2, DUSK = 3, DARK_ROOM = 4;

    final int phase;
    final int top, bottom;      // the sky
    final int ink, soft, faint; // text, secondary text, lines
    final int due, ok;          // needs doing now, done
    final int voice;            // the strip while Muse talks

    private Sky(int phase, int top, int bottom, int ink, int soft, int faint, int due, int ok, int voice) {
        this.phase = phase; this.top = top; this.bottom = bottom; this.ink = ink; this.soft = soft; this.faint = faint;
        this.due = due; this.ok = ok; this.voice = voice;
    }

    private static final Sky
        AT_NIGHT = new Sky(NIGHT, 0xFF0A1A38, 0xFF1A3059, 0xFFF4F0E4, 0xFFA3B5D8, 0xFF3B5385, 0xFFFFBE3D, 0xFF63C99A, 0xFFFFBE3D),
        AT_DAWN = new Sky(DAWN, 0xFF9DBFE2, 0xFFFAD9BC, 0xFF17213F, 0xFF46527A, 0xFF8E9CBD, 0xFFA83C00, 0xFF12684A, 0xFFA83C00),
        BY_DAY = new Sky(DAY, 0xFF86BDEB, 0xFFD2E8F6, 0xFF0D2140, 0xFF34506F, 0xFF6F9AC0, 0xFF9C3A00, 0xFF0F6245, 0xFF9C3A00),
        OVERCAST = new Sky(DAY, 0xFFB3C1CE, 0xFFDFE6EB, 0xFF15243A, 0xFF43546A, 0xFF8898A8, 0xFF9C3A00, 0xFF0F6245, 0xFF9C3A00),
        AT_DUSK = new Sky(DUSK, 0xFF242E66, 0xFF7E4470, 0xFFFFF2E0, 0xFFD9C6DE, 0xFF7A6499, 0xFFFFC457, 0xFF8ADBB2, 0xFFFFC457),
        DARK = new Sky(DARK_ROOM, 0xFF000000, 0xFF000000, 0xFFB59B74, 0xFF7C6A50, 0xFF332B20, 0xFFD98A2B, 0xFF5E8F6E, 0xFFD98A2B);

    /** Minutes of the day for now, sunrise and sunset (-1 when unknown: then six and six). */
    static Sky at(int minute, int sunrise, int sunset, int weatherCode, boolean darkRoom) {
        if (darkRoom) return DARK;
        int up = sunrise < 0 ? 360 : sunrise, down = sunset < 0 ? 1080 : sunset;
        if (minute < up - 35 || minute >= down + 40) return AT_NIGHT;
        if (minute < up + 45) return AT_DAWN;
        if (minute >= down - 30) return AT_DUSK;
        return weatherCode >= 3 ? OVERCAST : BY_DAY;
    }

    static int mix(int a, int b, float t) {
        t = Math.max(0, Math.min(1, t));
        int r = 0;
        for (int s = 0; s <= 24; s += 8) {
            int x = (a >>> s) & 255, y = (b >>> s) & 255;
            r |= (Math.round(x + (y - x) * t) & 255) << s;
        }
        return r;
    }

    static int alpha(int c, float a) { return (c & 0xFFFFFF) | Math.round(((c >>> 24) & 255) * Math.max(0, Math.min(1, a))) << 24; }
}
