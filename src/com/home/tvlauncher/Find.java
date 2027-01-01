package com.home.tvlauncher;

import android.net.Uri;
import android.util.Log;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.regex.*;
import org.json.*;

/**
 * Finds the address of a video that {@link Recs} saw on the screen, from YouTube's public search page. Only asked when
 * such a video is chosen. What is found must agree with what was seen, or the search itself is opened instead.
 */
final class Find {
    private static final Pattern NAME = Pattern.compile("\"title\":\\{\"runs\":\\[\\{\"text\":(\"(?:[^\"\\\\]|\\\\.)*\")"),
            OWNER = Pattern.compile("\"(?:ownerText|longBylineText)\":\\{\"runs\":\\[\\{\"text\":(\"(?:[^\"\\\\]|\\\\.)*\")"),
            LENGTH = Pattern.compile("\"lengthText\":\\{.*?\"simpleText\":\"([\\d:]+)\"");

    /** The video's id, or null. */
    static String id(Recs.Rec r) {
        long t0 = System.currentTimeMillis();
        String id = null;
        try {
            id = among(page(r.title + " " + r.channel), r);
            if (id == null) id = among(page(r.title), r);
        } catch (IOException | JSONException e) {
            Log.w("TvRecs", "find: " + e);
        }
        Log.i("TvRecs", (id == null ? "not found" : "found") + " in " + (System.currentTimeMillis() - t0) + " ms");
        return id;
    }

    private static String among(String page, Recs.Rec r) throws JSONException {
        String[] parts = page.split("\"videoRenderer\":\\{\"videoId\":\"");
        String best = null;
        int most = 0;
        for (int i = 1; i < parts.length && i <= 12; i++) {
            String title = text(NAME, parts[i]), owner = text(OWNER, parts[i]);
            Matcher m = LENGTH.matcher(parts[i]);
            int length = m.find() ? seconds(m.group(1)) : -1, seen = seconds(r.length);
            boolean timed = length > 0 && seen > 0, same = timed && Math.abs(length - seen) <= 2;
            if (timed && !same) continue; // a cut or a copy of it
            // Titles may be translated for the viewer, and long ones are cut off on the screen.
            String full = title == null ? "" : Recs.plain(title), part = Recs.plain(r.title);
            boolean named = Recs.like(full, part) || part.length() > 12 && full.length() > part.length()
                    && Recs.like(full.substring(0, part.length()), part);
            int score = (named ? 2 : 0) + (owner != null && Recs.like(owner, r.channel) ? 1 : 0) + (same ? 2 : 0);
            if (score > most) { most = score; best = parts[i].substring(0, 11); }
        }
        return most >= 3 || most == 2 && seconds(r.length) < 0 ? best : null;
    }

    private static String text(Pattern p, String in) throws JSONException {
        Matcher m = p.matcher(in);
        return m.find() ? new JSONArray("[" + m.group(1) + "]").getString(0) : null;
    }

    private static int seconds(String s) {
        if (s == null || !s.matches("(\\d+:){1,2}\\d{2}")) return -1;
        int n = 0;
        for (String x : s.split(":")) n = n * 60 + Integer.parseInt(x);
        return n;
    }

    private static String page(String words) throws IOException {
        words = words.replaceAll("[^\\p{L}\\p{M}\\p{N}]+", " ").trim(); // "|" and "-" mean something in a search
        HttpURLConnection h = (HttpURLConnection) new URL("https://www.youtube.com/results?search_query=" + Uri.encode(words)).openConnection();
        h.setConnectTimeout(5000);
        h.setReadTimeout(5000);
        h.setRequestProperty("User-Agent", "Mozilla/5.0");
        h.setRequestProperty("Accept-Language", "zh-CN");
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[32768];
            for (int n; (n = in.read(buf)) > 0 && o.size() < 4 << 20; ) o.write(buf, 0, n);
            return o.toString("UTF-8");
        } finally {
            h.disconnect();
        }
    }
}
