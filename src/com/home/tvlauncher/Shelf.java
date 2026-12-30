package com.home.tvlauncher;

import android.content.Context;
import android.database.Cursor;
import android.media.tv.TvContract;
import android.net.Uri;
import android.util.Log;
import java.util.*;

/** Reads the shows that installed apps publish for home screens: recommendations and "continue watching". */
final class Shelf {
    static final class Show {
        String title, art, link;
    }

    static Map<String, List<Show>> recommended(Context c) {
        return load(c, TvContract.PreviewPrograms.CONTENT_URI, null);
    }

    static Map<String, List<Show>> watching(Context c) {
        return load(c, TvContract.WatchNextPrograms.CONTENT_URI, "last_engagement_time_utc_millis DESC");
    }

    private static Map<String, List<Show>> load(Context c, Uri u, String order) {
        Map<String, List<Show>> out = new HashMap<>();
        String[] cols = {"package_name", "title", "poster_art_uri", "thumbnail_uri", "intent_uri"};
        try (Cursor q = c.getContentResolver().query(u, cols, null, null, order)) {
            while (q != null && q.moveToNext()) {
                Show s = new Show();
                s.title = q.getString(1);
                s.art = q.getString(2) != null ? q.getString(2) : q.getString(3);
                s.link = q.getString(4);
                if (s.art != null) out.computeIfAbsent(q.getString(0), k -> new ArrayList<>()).add(s);
            }
        } catch (RuntimeException e) {
            Log.w("TvHome", "Cannot read " + u, e);
        }
        return out;
    }
}
