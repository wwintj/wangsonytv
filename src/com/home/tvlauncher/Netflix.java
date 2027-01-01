package com.home.tvlauncher;

import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.*;
import java.util.regex.*;
import org.json.*;

/**
 * Netflix tells home screens nothing, so its row comes from its public website: the weekly top ten shows and films of
 * the country the TV connects from, and the picture, name and trailer on each one's page. The website is slow, so
 * everything is kept on disk and refreshed in the background.
 */
final class Netflix {
    static final String APP = "com.netflix.ninja";

    static final class Title {
        String id, name, image, video = "";
        long at; // when its own page was read, since links to trailers expire

        Intent open() {
            return new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.netflix.com/title/" + id)).setPackage(APP);
        }
    }

    private static final String SITE = "https://www.netflix.com";
    private static final long DAY = 24 * 60 * 60_000, LINK = 10 * 60 * 60_000;
    private static final Pattern ENTRY = Pattern.compile("\"storyArt\":.{0,600}?\"url\":\"(https://[^\"]+)\".{0,200}?\"top10Video\":"
            + "\\{\"__typename\":\"\\w+\",\"title\":\"((?:[^\"\\\\]|\\\\.)*)\",\"videoId\":(\\d+)", Pattern.DOTALL);

    private final File file;
    private List<Title> titles;
    private long checked;
    private final Object net = new Object();

    Netflix(File dir) { file = new File(dir, "netflix.json"); }

    /** What is known now, without waiting for the network. */
    synchronized List<Title> titles() {
        if (titles == null) read();
        return new ArrayList<>(titles);
    }

    /** Fetches the chart when it is a day old. */
    void refresh() {
        synchronized (net) { fetch(); } // a second caller waits for the first one's answer
    }

    private void fetch() {
        titles();
        synchronized (this) {
            if (System.currentTimeMillis() - checked < (titles.isEmpty() ? 60_000 : DAY)) return;
            checked = System.currentTimeMillis(); // also after a failure: try again later, not at once
        }
        try {
            String place = place();
            List<Title> shows = chart(place + "/tv"), films = chart(place), all = new ArrayList<>();
            for (int i = 0; i < Math.max(shows.size(), films.size()); i++) {
                if (i < shows.size()) all.add(shows.get(i));
                if (i < films.size()) all.add(films.get(i));
            }
            if (all.isEmpty()) throw new IOException("no chart on the page");
            synchronized (this) {
                for (Title t : all) for (Title old : titles) if (old.id.equals(t.id)) {
                    t.name = old.name;
                    t.video = old.video;
                    t.at = old.at;
                }
                titles = all;
                save();
            }
            Log.i("TvHero", "netflix chart" + place + " " + all.size());
        } catch (IOException | RuntimeException e) {
            Log.w("TvHero", "netflix chart: " + e);
            synchronized (this) { checked = System.currentTimeMillis() - DAY + 10 * 60_000; }
        }
    }

    /** Reads the title's own page for its Chinese name and a working link to its trailer. */
    void detail(Title t) {
        if (fresh(t)) return;
        try {
            String s = page("/tw/title/" + t.id);
            int i = s.indexOf("application/ld+json"), from = s.indexOf('>', i) + 1, to = s.indexOf("</script>", from);
            if (i < 0 || to < 0) throw new IOException("no description on the page");
            JSONObject o = new JSONObject(s.substring(from, to)), v = o.optJSONObject("trailer");
            String link = v == null ? "" : v.optString("contentUrl");
            synchronized (this) {
                t.name = o.optString("name", t.name);
                t.video = link.startsWith("https://") ? link : "";
                t.at = System.currentTimeMillis();
                save();
            }
        } catch (IOException | JSONException e) {
            Log.w("TvHero", "netflix " + t.id + ": " + e);
        }
    }

    static boolean fresh(Title t) { return System.currentTimeMillis() - t.at < LINK; }

    /** The part of the charts for the TV's country, which Netflix's front page gives away by where it sends us. */
    private static String place() throws IOException {
        HttpURLConnection h = open("/");
        h.setInstanceFollowRedirects(false);
        try {
            String to = h.getHeaderField("Location");
            Matcher m = Pattern.compile("^(?:https://www\\.netflix\\.com)?/([a-z]{2})(?:-[a-z]{2})?/").matcher(to == null ? "" : to);
            if (!m.find()) return "";
            String name = new Locale("", m.group(1)).getDisplayCountry(Locale.ENGLISH).replaceFirst(" SAR.*", "");
            return "/" + name.toLowerCase(Locale.ENGLISH).replaceAll("[^a-z]+", "-");
        } finally {
            h.disconnect();
        }
    }

    private static List<Title> chart(String place) throws IOException {
        String s;
        try {
            s = page("/tudum/top10" + place);
        } catch (FileNotFoundException e) { // no chart for that country: the worldwide one
            s = page("/tudum/top10" + (place.endsWith("/tv") ? "/tv" : ""));
        }
        Map<String, Title> out = new LinkedHashMap<>();
        Matcher m = ENTRY.matcher(s);
        while (m.find()) {
            Title t = new Title();
            t.image = m.group(1);
            t.name = m.group(2).replaceAll("\\\\(.)", "$1").replaceFirst(": (Season \\d+|Limited Series)$", "");
            t.id = m.group(3);
            // A season is opened through its show.
            Matcher show = Pattern.compile("\"parentShow\":\\{\"__typename\":\"Show\",\"unifiedEntityId\":\"Video:(\\d+)\"").matcher(s);
            int next = s.indexOf("\"top10Video\":", m.end());
            if (show.find(m.end()) && (next < 0 || show.start() < next)) t.id = show.group(1);
            out.putIfAbsent(t.id, t);
        }
        return new ArrayList<>(out.values());
    }

    private static HttpURLConnection open(String path) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(SITE + path).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(20000);
        return h;
    }

    private static String page(String path) throws IOException {
        HttpURLConnection h = open(path);
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream(3 << 20);
            byte[] buf = new byte[32768];
            for (int n; (n = in.read(buf)) > 0; ) {
                o.write(buf, 0, n);
                if (o.size() > 8 << 20) throw new IOException("too large");
            }
            return o.toString("UTF-8");
        } finally {
            h.disconnect();
        }
    }

    private void read() {
        titles = new ArrayList<>();
        try (InputStream in = new FileInputStream(file)) {
            byte[] b = new byte[(int) file.length()];
            new DataInputStream(in).readFully(b);
            JSONObject o = new JSONObject(new String(b, "UTF-8"));
            JSONArray a = o.getJSONArray("titles");
            for (int i = 0; i < a.length(); i++) {
                JSONObject e = a.getJSONObject(i);
                Title t = new Title();
                t.id = e.getString("id"); t.name = e.getString("name"); t.image = e.getString("image");
                t.video = e.getString("video"); t.at = e.getLong("at");
                titles.add(t);
            }
            checked = o.getLong("checked");
        } catch (FileNotFoundException ignored) {
        } catch (IOException | JSONException e) {
            Log.w("TvHero", "cannot read netflix.json", e);
        }
    }

    private void save() {
        File part = new File(file.getPath() + ".part");
        try (Writer w = new OutputStreamWriter(new FileOutputStream(part), "UTF-8")) {
            JSONArray a = new JSONArray();
            for (Title t : titles) a.put(new JSONObject().put("id", t.id).put("name", t.name).put("image", t.image)
                    .put("video", t.video).put("at", t.at));
            w.write(new JSONObject().put("checked", checked).put("titles", a).toString());
        } catch (IOException | JSONException e) {
            Log.w("TvHero", "cannot save netflix.json", e);
            return;
        }
        part.renameTo(file);
    }
}
