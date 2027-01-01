package com.home.tvlauncher;

import android.content.Context;
import android.util.Log;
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
 * The weather and air quality outside, from Open-Meteo (free, no account). The TV is never located: the city is picked by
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

    /** The weather and the air outside now. Blocks. */
    static JSONObject now(String city) throws IOException, JSONException {
        for (String c : all()) {
            String[] p = c.split(" ");
            if (!p[0].equals(city)) continue;
            String at = "latitude=" + p[1] + "&longitude=" + p[2] + "&timezone=auto";
            JSONObject o = get("https://api.open-meteo.com/v1/forecast?" + at + "&wind_speed_unit=ms&forecast_days=1"
                    + "&current=temperature_2m,weather_code,is_day,apparent_temperature,relative_humidity_2m,"
                    + "wind_speed_10m,wind_direction_10m&daily=temperature_2m_max,temperature_2m_min");
            JSONObject cur = o.getJSONObject("current"), today = o.getJSONObject("daily"), out = new JSONObject();
            int t = (int) Math.round(cur.getDouble("temperature_2m"));
            // The forecast can be off from the reading; never show a high below it or a low above it.
            out.put("now", t);
            out.put("high", Math.max(t, Math.round(today.getJSONArray("temperature_2m_max").getDouble(0))));
            out.put("low", Math.min(t, Math.round(today.getJSONArray("temperature_2m_min").getDouble(0))));
            out.put("code", cur.getInt("weather_code"));
            out.put("day", cur.getInt("is_day"));
            out.put("feels", Math.round(cur.getDouble("apparent_temperature")));
            out.put("humidity", Math.round(cur.getDouble("relative_humidity_2m")));
            out.put("wind", wind(cur.getDouble("wind_speed_10m"), cur.getDouble("wind_direction_10m")));
            try {
                out.put("air", air(get("https://air-quality-api.open-meteo.com/v1/air-quality?" + at
                        + "&current=pm2_5,pm10,ozone,nitrogen_dioxide,sulphur_dioxide,carbon_monoxide").getJSONObject("current")));
            } catch (IOException | JSONException e) {
                Log.w("TvHome", "No air quality: " + e); // the weather is still worth showing
            }
            return out;
        }
        throw new IOException("unknown city " + city);
    }

    /** What the sky is doing, for a WMO weather code. */
    static String sky(int code) {
        switch (code) {
            case 0: return "晴";
            case 1: return "晴间多云";
            case 2: return "多云";
            case 3: return "阴";
            case 45: case 48: return "雾";
            case 51: case 53: case 55: return "毛毛雨";
            case 56: case 57: case 66: case 67: return "冻雨";
            case 61: return "小雨";
            case 63: return "中雨";
            case 65: return "大雨";
            case 71: case 77: return "小雪";
            case 73: return "中雪";
            case 75: return "大雪";
            case 80: case 81: return "阵雨";
            case 82: return "强阵雨";
            case 85: case 86: return "阵雪";
            case 95: return "雷阵雨";
            case 96: case 99: return "雷雨冰雹";
            default: return "";
        }
    }

    /** Direction and Beaufort force, as Chinese forecasts give them. */
    private static String wind(double speed, double from) {
        double[] upTo = {0.3, 1.6, 3.4, 5.5, 8, 10.8, 13.9, 17.2, 20.8, 24.5, 28.5, 32.7};
        int force = 0;
        while (force < upTo.length && speed >= upTo[force]) force++;
        if (force == 0) return "无风";
        String[] names = {"北", "东北", "东", "东南", "南", "西南", "西", "西北"};
        return names[(int) Math.round(from / 45) % 8] + "风" + force + "级";
    }

    private static final int[] INDEX = {0, 50, 100, 150, 200, 300, 400, 500};
    private static final String[] LEVEL = {"优", "良", "轻度污染", "中度污染", "重度污染", "严重污染"};
    private static final String[] GAS = {"pm2_5", "pm10", "ozone", "nitrogen_dioxide", "sulphur_dioxide", "carbon_monoxide"},
            GAS_NAME = {"PM2.5", "PM10", "臭氧", "二氧化氮", "二氧化硫", "一氧化碳"};
    /** Where each pollutant reaches the steps of INDEX (HJ 633-2012), in the micrograms Open-Meteo gives. */
    private static final int[][] STEPS = {{0, 35, 75, 115, 150, 250, 350, 500}, {0, 50, 150, 250, 350, 420, 500, 600},
            {0, 160, 200, 300, 400, 800, 1000, 1200}, {0, 100, 200, 700, 1200, 2340, 3090, 3840},
            {0, 150, 500, 650, 800}, {0, 5000, 10000, 35000, 60000, 90000, 120000, 150000}};

    /** China's air quality index, its level, and the pollutant behind it (PM2.5 while the air is good). */
    private static String air(JSONObject o) throws JSONException {
        int aqi = -1, main = 0;
        for (int g = 0; g < GAS.length; g++) {
            if (o.isNull(GAS[g])) continue;
            double v = Math.max(0, o.getDouble(GAS[g]));
            int[] s = STEPS[g];
            int i = 1;
            while (i < s.length - 1 && v > s[i]) i++;
            double x = INDEX[i - 1] + (INDEX[i] - INDEX[i - 1]) * (v - s[i - 1]) / (s[i] - s[i - 1]);
            int part = (int) Math.ceil(Math.min(x, INDEX[s.length - 1]));
            if (part > aqi) { aqi = part; main = g; }
        }
        if (aqi < 0) throw new JSONException("no readings");
        int level = aqi <= 50 ? 0 : aqi <= 100 ? 1 : aqi <= 150 ? 2 : aqi <= 200 ? 3 : aqi <= 300 ? 4 : 5;
        if (level == 0 && !o.isNull(GAS[0])) main = 0;
        return "空气" + LEVEL[level] + " " + aqi + "  " + GAS_NAME[main] + " " + Math.round(o.getDouble(GAS[main]));
    }

    private static JSONObject get(String url) throws IOException, JSONException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(10000);
        h.setReadTimeout(10000);
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream b = new ByteArrayOutputStream();
            byte[] buf = new byte[2048];
            for (int n; (n = in.read(buf)) > 0; ) b.write(buf, 0, n);
            return new JSONObject(b.toString("UTF-8"));
        } finally {
            h.disconnect();
        }
    }
}
