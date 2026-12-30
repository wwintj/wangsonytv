package com.home.tvlauncher;

import android.content.Context;
import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The outdoor temperature, from Open-Meteo (free, no account). The TV is never located: the city is picked by
 * hand, and only the coordinates of its centre are sent.
 */
final class Weather {
    private static final String CITIES = "北京 39.90 116.41,上海 31.23 121.47,广州 23.13 113.26,深圳 22.54 114.06,"
            + "成都 30.57 104.07,重庆 29.56 106.55,杭州 30.27 120.16,南京 32.06 118.80,苏州 31.30 120.59,"
            + "武汉 30.59 114.31,西安 34.34 108.94,天津 39.08 117.20,长沙 28.23 112.94,郑州 34.75 113.63,"
            + "青岛 36.07 120.38,济南 36.65 117.12,沈阳 41.81 123.43,大连 38.91 121.61,长春 43.82 125.32,"
            + "哈尔滨 45.80 126.53,石家庄 38.04 114.51,太原 37.87 112.55,呼和浩特 40.84 111.75,合肥 31.82 117.23,"
            + "无锡 31.49 120.31,宁波 29.87 121.54,温州 27.99 120.70,福州 26.07 119.30,厦门 24.48 118.09,"
            + "泉州 24.87 118.68,南昌 28.68 115.86,佛山 23.02 113.12,东莞 23.02 113.75,珠海 22.27 113.58,"
            + "中山 22.52 113.39,惠州 23.11 114.42,汕头 23.35 116.68,南宁 22.82 108.37,海口 20.04 110.32,"
            + "三亚 18.25 109.51,贵阳 26.65 106.63,昆明 25.04 102.71,拉萨 29.65 91.14,兰州 36.06 103.83,"
            + "西宁 36.62 101.78,银川 38.49 106.23,乌鲁木齐 43.83 87.62,香港 22.32 114.17,澳门 22.20 113.55,台北 25.03 121.57";

    /** "name latitude longitude" from place.txt in the app's folder on the TV, or null. Never part of the app. */
    private static String own;

    static void load(Context c) {
        own = null;
        File dir = c.getExternalFilesDir(null);
        if (dir == null) return;
        try (BufferedReader r = new BufferedReader(new InputStreamReader(
                new FileInputStream(new File(dir, "place.txt")), "UTF-8"))) {
            String l = r.readLine();
            if (l != null && l.trim().matches("[^ ,']+ -?[0-9.]+ -?[0-9.]+")) own = l.trim();
        } catch (IOException e) {
            // No place of one's own: the list has the cities only.
        }
    }

    /** The name of the place in place.txt, or null. */
    static String own() { return own == null ? null : own.substring(0, own.indexOf(' ')); }

    private static String[] all() { return (own == null ? CITIES : own + "," + CITIES).split(","); }

    static String[] cities() {
        String[] c = all();
        for (int i = 0; i < c.length; i++) c[i] = c[i].substring(0, c[i].indexOf(' '));
        return c;
    }

    /** Whole degrees Celsius now, today's highest and lowest, the WMO weather code, and 1 by day. Blocks. */
    static int[] now(String city) throws IOException, JSONException {
        for (String c : all()) {
            String[] p = c.split(" ");
            if (!p[0].equals(city)) continue;
            HttpURLConnection h = (HttpURLConnection) new URL("https://api.open-meteo.com/v1/forecast?latitude=" + p[1]
                    + "&longitude=" + p[2] + "&current=temperature_2m,weather_code,is_day"
                    + "&daily=temperature_2m_max,temperature_2m_min&forecast_days=1&timezone=auto").openConnection();
            h.setConnectTimeout(10000);
            h.setReadTimeout(10000);
            try (InputStream in = h.getInputStream()) {
                ByteArrayOutputStream b = new ByteArrayOutputStream();
                byte[] buf = new byte[2048];
                for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
                JSONObject o = new JSONObject(b.toString("UTF-8"));
                JSONObject cur = o.getJSONObject("current"), today = o.getJSONObject("daily");
                int t = (int) Math.round(cur.getDouble("temperature_2m"));
                // The forecast can be off from the reading; never show a high below it or a low above it.
                return new int[]{t,
                        Math.max(t, (int) Math.round(today.getJSONArray("temperature_2m_max").getDouble(0))),
                        Math.min(t, (int) Math.round(today.getJSONArray("temperature_2m_min").getDouble(0))),
                        cur.getInt("weather_code"), cur.getInt("is_day")};
            } finally {
                h.disconnect();
            }
        }
        throw new IOException("unknown city " + city);
    }
}
