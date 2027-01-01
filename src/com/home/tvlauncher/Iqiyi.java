package com.home.tvlauncher;

import android.content.Intent;
import android.net.Uri;
import android.util.Log;
import java.io.*;
import java.net.*;
import java.util.*;
import org.json.*;

/**
 * What is popular on iQIYI, whose TV app is called 奇异果TV, from the lists its website shows to everybody. They come with
 * pictures but no trailers, so these cards do not play.
 */
final class Iqiyi {
    static final String APP = "com.gitvdemo.video";

    /** Drama and film take turns in the row. */
    private static final int[] CHANNELS = {2, 1};
    private static final int FILM = 1, HOT = 11, NEW = 24;

    static final class Title {
        String name, line, image;
        Intent open;
    }

    static List<Title> popular() throws IOException {
        List<Iterator<Title>> lists = new ArrayList<>();
        IOException last = null;
        for (int ch : CHANNELS) {
            Map<String, Title> l = new LinkedHashMap<>();
            for (int mode : new int[]{HOT, NEW}) try {
                read(ch, mode, l);
            } catch (IOException e) {
                last = e;
            }
            lists.add(l.values().iterator());
        }
        List<Title> out = new ArrayList<>();
        for (boolean more = true; more; ) {
            more = false;
            for (Iterator<Title> l : lists) if (l.hasNext()) {
                out.add(l.next());
                more = true;
            }
        }
        if (out.isEmpty()) throw last != null ? last : new IOException("empty lists");
        Log.i("TvHero", "iQIYI: " + out.size() + " titles");
        return out;
    }

    private static void read(int channel, int mode, Map<String, Title> to) throws IOException {
        String s = text("https://pcw-api.iqiyi.com/search/recommend/list?channel_id=" + channel + "&data_type=1&mode=" + mode
                + "&page_id=1&ret_num=30");
        try {
            JSONArray l = new JSONObject(s).getJSONObject("data").getJSONArray("list");
            for (int i = 0; i < l.length(); i++) {
                JSONObject e = l.getJSONObject(i);
                long album = e.optLong("albumId"), film = e.optLong("tvId");
                String image = e.optString("imageUrl").replaceFirst("^http:", "https:");
                if (album == 0 || channel == FILM && film == 0 || !image.startsWith("https:") || !image.endsWith(".jpg")) continue;
                if (e.optInt("payMark") > 1) continue; // neither free nor included in the membership
                Title t = new Title();
                t.name = e.optString("name");
                t.line = e.isNull("focus") ? "" : e.optString("focus");
                t.image = image.replaceFirst("\\.jpg$", "_1080_608.jpg");
                t.open = open(album, film, channel);
                to.putIfAbsent("" + album, t);
            }
        } catch (JSONException e) {
            throw new IOException("unexpected answer", e);
        }
    }

    /**
     * A film starts right away. Anything in episodes opens its own page instead, which starts playing by itself: asked for
     * episode 0 it goes on where the viewer stopped, while the player would have to be told which episode.
     */
    private static Intent open(long album, long film, int channel) throws JSONException {
        boolean whole = channel == FILM;
        JSONObject o = new JSONObject().put("videoId", "" + album).put("episodeId", whole ? "" + film : "0")
                .put("chnId", "" + channel).put("history", "").put("customer", "sony");
        return new Intent(APP + ".action." + (whole ? "ACTION_PLAYVIDEO" : "ACTION_DETAIL"), Uri.parse("gala://page"))
                .setPackage(APP).putExtra("playInfo", o.toString());
    }

    private static String text(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(8000);
        h.setRequestProperty("User-Agent", "Mozilla/5.0");
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) > 0; ) {
                o.write(buf, 0, n);
                if (o.size() > 2 << 20) throw new IOException("too large");
            }
            return o.toString("UTF-8");
        } finally {
            h.disconnect();
        }
    }
}
