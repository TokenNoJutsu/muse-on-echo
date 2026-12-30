package com.musenative.app;   // From muse-for-echoshow (Apache License 2.0), changed for muse-echo. See NOTICE.

import android.util.Log;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Weather where the Echo stands. It has no GPS, so the approximate place comes from its internet address (ipapi.co),
 * asked at most once a week and kept on the device; Open-Meteo gets that place to about a kilometre. No account or key.
 */
final class Weather {
    interface Sink { void weather(Now now); }
    static final class Now {
        int code; boolean fahrenheit; float temp, high, low;
        int rain = -1;                      // chance of rain or snow today in percent, -1 unknown
        int sunrise = -1, sunset = -1;      // minutes of the day
        long at;
    }
    private static final long WEEK = 7L * 24 * 3600 * 1000;

    private static String get(String url) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(8000); c.setReadTimeout(8000); c.setRequestProperty("User-Agent", "echo-dashboard");
        try { return new String(all(c.getInputStream()), "UTF-8"); } finally { c.disconnect(); }
    }
    private static byte[] all(InputStream in) throws Exception {
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream(); byte[] b = new byte[4096]; int n;
            while ((n = in.read(b)) > 0) { o.write(b, 0, n); if (o.size() > 200000) throw new java.io.IOException("too large"); }
            return o.toByteArray();
        } finally { in.close(); }
    }

    private static JSONObject place(File kept) throws Exception {
        JSONObject j = null;
        try { if (kept.exists()) j = new JSONObject(new String(all(new FileInputStream(kept)), "UTF-8")); } catch (Exception damaged) { }
        if (j != null && Math.abs(System.currentTimeMillis() - j.optLong("at")) < WEEK) return j;
        try {
            JSONObject a = new JSONObject(get("https://ipapi.co/json/"));
            JSONObject n = new JSONObject().put("lat", Math.round(a.getDouble("latitude") * 100) / 100.0).put("lon", Math.round(a.getDouble("longitude") * 100) / 100.0)
                .put("us", "US".equals(a.optString("country_code"))).put("at", System.currentTimeMillis());
            FileOutputStream o = new FileOutputStream(kept);
            try { o.write(n.toString().getBytes("UTF-8")); } finally { o.close(); }
            return n;
        } catch (Exception e) { if (j != null) return j; throw e; }     // an old place beats none
    }

    private static int minute(String iso) {                             // "2026-12-29T07:12"
        try { return Integer.parseInt(iso.substring(11, 13)) * 60 + Integer.parseInt(iso.substring(14, 16)); } catch (RuntimeException e) { return -1; }
    }

    /** Blocks. True when it reached the sink. */
    static boolean refresh(File kept, Sink sink) {
        try {
            JSONObject p = place(kept);
            Now n = new Now();
            n.fahrenheit = p.optBoolean("us");
            JSONObject all = new JSONObject(get("https://api.open-meteo.com/v1/forecast?latitude=" + p.getDouble("lat") + "&longitude=" + p.getDouble("lon")
                + "&current=weather_code,temperature_2m&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max,sunrise,sunset&forecast_days=1&timezone=auto"
                + (n.fahrenheit ? "&temperature_unit=fahrenheit" : "")));
            JSONObject cur = all.getJSONObject("current"), d = all.getJSONObject("daily");
            n.code = cur.getInt("weather_code"); n.temp = (float) cur.getDouble("temperature_2m");
            n.high = (float) d.getJSONArray("temperature_2m_max").getDouble(0); n.low = (float) d.getJSONArray("temperature_2m_min").getDouble(0);
            JSONArray r = d.optJSONArray("precipitation_probability_max"); if (r != null && !r.isNull(0)) n.rain = r.optInt(0, -1);
            n.sunrise = minute(d.getJSONArray("sunrise").getString(0)); n.sunset = minute(d.getJSONArray("sunset").getString(0));
            n.at = System.currentTimeMillis();
            sink.weather(n);
            return true;
        } catch (Throwable t) { Log.w("MuseNative", "weather unavailable: " + t.getClass().getSimpleName()); return false; }
    }

    static String words(int code) {
        if (code == 0) return "Clear";
        if (code == 1) return "Mostly clear";
        if (code == 2) return "Partly cloudy";
        if (code == 3) return "Cloudy";
        if (code == 45 || code == 48) return "Fog";
        if (code >= 51 && code <= 57) return "Drizzle";
        if (code >= 61 && code <= 67) return "Rain";
        if (code >= 71 && code <= 77 || code == 85 || code == 86) return "Snow";
        if (code >= 80 && code <= 82) return "Showers";
        if (code >= 95) return "Thunderstorm";
        return "";
    }
}
