package com.home.tvlauncher;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.graphics.*;
import android.hardware.HardwareBuffer;
import android.hardware.display.*;
import android.media.*;
import android.media.projection.*;
import android.os.*;
import android.util.Log;
import com.google.android.gms.tasks.Tasks;
import com.google.mlkit.vision.common.InputImage;
import com.google.mlkit.vision.text.*;
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions;
import java.io.*;
import java.util.*;
import java.util.regex.Pattern;
import org.json.*;

/**
 * YouTube gives its recommendations to no home screen on this TV, but shows them on its own home page. For a minute
 * after YouTube is opened from here, this looks at the screen, reads the titles of the two videos that are fully in
 * view and keeps them with their pictures. If the selected one stays long enough to play its preview, {@link Tape}
 * records that, for the home screen to play. Nothing is read unless the page looks like YouTube's home page and the
 * picture in its corner is that of the account seen first. After a single video was opened from here, it waits without
 * looking until the sound stops or starts, takes a short look then, and reads only if YouTube is back on its home page. Whole screens stay in memory; nothing leaves the TV.
 */
public final class Recs extends Service {
    static final String ON = "recs";
    /** Recording previews: off, because the TV's kernel crashed while it was tried (XR-75X91L, 2 January 2027). */
    static final boolean TAPES = false;
    private static final int W = 1920, H = 1080, KEEP = 12;
    private static final long EVERY = 1000, LASTS = 60_000, GLANCE = 5000, WAIT = 4 * 60 * 60_000, LONGEST = 20_300;
    /** The two full cards, by their left edge, and the strip of text below them. */
    private static final int[] LEFT = {156, 912};
    private static final int WIDTH = 722, TOP = 243, BOTTOM = 648, TEXT = 664, TEXT_END = 850;
    private static final Pattern FACTS = Pattern.compile("观看|觀看|[天时時周月年钟鐘]前|继续|直播|views|ago|watching", Pattern.CASE_INSENSITIVE);

    /** Permission to look at the screen, kept while the process lives. */
    static Intent token;
    private static Recs running;
    /** Told, on the main thread, when a preview has been saved. */
    static Runnable changed;

    private HandlerThread thread, lens;
    private Handler work, film; // one reads, which takes a while; the other follows the screen
    private Image last; // what is on the screen
    private int[] text, card; // as the page stood when it was last read
    private String armed; // the title of the selected card, whose preview is wanted
    private volatile Tape tape;
    private boolean later, arrived; // a video was opened first; its viewer has come back to the home page
    private long began;
    private AudioManager.AudioPlaybackCallback listener;
    private BroadcastReceiver dark;
    private MediaProjection projection;
    private VirtualDisplay display;
    private ImageReader reader;
    private TextRecognizer eyes;
    private Bitmap frame, slim;
    private long since;
    private int[] before, done;
    private int found;

    static boolean on(Context c) { return c.getSharedPreferences("home", MODE_PRIVATE).getBoolean(ON, false); }

    /** Starts reading; "later" when a video comes first. */
    static void begin(Context c, boolean later) {
        end();
        try { c.startForegroundService(new Intent(c, Recs.class).putExtra("later", later)); }
        catch (RuntimeException e) { Log.w("TvRecs", "cannot start", e); }
    }

    static void end() { if (running != null) running.stopSelf(); }

    static void forget(Context c) {
        end();
        token = null;
        File[] all = dir(c).listFiles();
        if (all != null) for (File f : all) f.delete();
    }

    // ---- what has been seen ----

    static final class Rec {
        String title, channel, file, length = "", video = ""; // its id, once it has been looked up
        long at;

        /** The title as it stood on the screen, since reading it can get a character wrong. */
        File words() { return new File(file.replace(".jpg", ".png")); }

        /** Its preview, if one was recorded. */
        File clip() { return new File(file.replace(".jpg", ".mp4")); }
    }

    private static File dir(Context c) {
        File d = new File(c.getFilesDir(), "recs");
        d.mkdirs();
        return d;
    }

    /** Newest visit first, each in the order of the page. */
    static synchronized List<Rec> list(Context c) {
        List<Rec> out = new ArrayList<>();
        File f = new File(dir(c), "list.json");
        if (!f.exists()) return out;
        try {
            JSONArray a = new JSONArray(new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Rec r = new Rec();
                r.title = o.getString("title"); r.channel = o.getString("channel");
                r.file = o.getString("file"); r.at = o.getLong("at");
                r.length = o.optString("length"); r.video = o.optString("video");
                if (new File(r.file).exists()) out.add(r);
            }
        } catch (IOException | JSONException e) {
            Log.w("TvRecs", "list: " + e);
        }
        return out;
    }

    private static synchronized void save(Context c, String title, String channel, Bitmap cover, Bitmap words, String length, boolean still, long at) {
        List<Rec> all = list(c);
        Rec r = null;
        for (Rec x : all) if (like(x.title, title)) r = x;
        boolean known = r != null;
        if (!known) all.add(r = new Rec());
        if (!known || still) { // the card that is selected plays; the one beside it shows the real picture
            File f = new File(dir(c), System.currentTimeMillis() + ".jpg");
            try (OutputStream o = new FileOutputStream(f)) {
                cover.compress(Bitmap.CompressFormat.JPEG, 92, o);
            } catch (IOException e) {
                Log.w("TvRecs", "cover: " + e);
                return;
            }
            File old = known ? r.words() : null, film = known ? r.clip() : null;
            if (known) new File(r.file).delete();
            r.file = f.getPath();
            if (old != null) old.renameTo(r.words());
            if (film != null) film.renameTo(r.clip());
        }
        if (!known || !still) { r.title = title; r.channel = channel; } // its text is brighter when selected
        if (!known || !still) try (OutputStream o = new FileOutputStream(r.words())) {
            words.compress(Bitmap.CompressFormat.PNG, 100, o);
        } catch (IOException e) {
            Log.w("TvRecs", "words: " + e);
        }
        if (!length.isEmpty()) r.length = length;
        r.at = Math.max(r.at, at);
        all.sort((a, b) -> Long.compare(b.at, a.at));
        while (all.size() > KEEP) {
            Rec old = all.remove(all.size() - 1);
            new File(old.file).delete();
            old.words().delete();
            old.clip().delete();
        }
        write(c, all);
    }

    private static void write(Context c, List<Rec> all) {
        JSONArray a = new JSONArray();
        try {
            for (Rec x : all) a.put(new JSONObject().put("title", x.title).put("channel", x.channel).put("file", x.file).put("at", x.at)
                    .put("length", x.length).put("video", x.video));
            java.nio.file.Files.write(new File(dir(c), "list.json").toPath(), a.toString().getBytes("UTF-8"));
        } catch (IOException | JSONException e) {
            Log.w("TvRecs", "save: " + e);
        }
    }

    /** Remembers the id of a video. */
    static synchronized void know(Context c, String title, String id) {
        List<Rec> all = list(c);
        for (Rec x : all) if (x.title.equals(title)) x.video = id;
        if (!all.isEmpty()) write(c, all);
    }

    private static synchronized Rec find(Context c, String title) {
        for (Rec x : list(c)) if (like(x.title, title)) return x;
        return null;
    }

    /** Gives a recorded preview to the video it belongs to, unless that has been forgotten meanwhile. */
    private static synchronized void attach(Context c, String title, File clip) {
        Rec r = find(c, title);
        if (r == null || !clip.renameTo(r.clip())) { clip.delete(); return; }
        new Handler(Looper.getMainLooper()).post(() -> { if (changed != null) changed.run(); });
    }

    /** Letters and digits only, with fancy ones, such as bold mathematical letters, as ordinary ones. */
    static String plain(String s) {
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKC).replaceAll("[^\\p{L}\\p{N}]", "").toLowerCase(Locale.ROOT);
    }

    /** Two readings of one title may differ by a few characters. */
    static boolean like(String a, String b) {
        a = plain(a); b = plain(b);
        int[] d = new int[b.length() + 1];
        for (int j = 0; j < d.length; j++) d[j] = j;
        for (int i = 1; i <= a.length(); i++) {
            int diagonal = d[0];
            d[0] = i;
            for (int j = 1; j < d.length; j++) {
                int up = d[j];
                d[j] = Math.min(Math.min(d[j] + 1, d[j - 1] + 1), diagonal + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
                diagonal = up;
            }
        }
        return d[b.length()] <= Math.max(a.length(), b.length()) / 4;
    }

    // ---- looking ----

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        NotificationManager m = getSystemService(NotificationManager.class);
        m.createNotificationChannel(new NotificationChannel("recs", "YouTube 推荐", NotificationManager.IMPORTANCE_MIN));
        Notification n = new Notification.Builder(this, "recs").setSmallIcon(R.drawable.icon).setContentTitle("正在记下 YouTube 首页的推荐").build();
        if (Build.VERSION.SDK_INT >= 29) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        else startForeground(1, n);
        if (token == null || thread != null) { if (thread == null) stopSelf(); return START_NOT_STICKY; }
        running = this;
        thread = new HandlerThread("recs", android.os.Process.THREAD_PRIORITY_BACKGROUND);
        thread.start();
        work = new Handler(thread.getLooper());
        lens = new HandlerThread("recs-film");
        lens.start();
        film = new Handler(lens.getLooper());
        later = i != null && i.getBooleanExtra("later", false);
        began = System.currentTimeMillis();
        if (later) await();
        else work.post(this::open);
        return START_NOT_STICKY;
    }

    /** Starts looking at the screen. */
    private void open() {
        if (running != this || projection != null) return;
        try {
            projection = getSystemService(MediaProjectionManager.class).getMediaProjection(Activity.RESULT_OK, (Intent) token.clone());
            projection.registerCallback(over, work);
            reader = !TAPES || Build.VERSION.SDK_INT < 29 ? ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 4)
                    : ImageReader.newInstance(W, H, PixelFormat.RGBA_8888, 4, HardwareBuffer.USAGE_CPU_READ_OFTEN | HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE);
            if (TAPES) reader.setOnImageAvailableListener(x -> next(), film);
            display = projection.createVirtualDisplay("recs", W, H, 320, DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                    reader.getSurface(), null, work);
        } catch (RuntimeException e) {
            Log.w("TvRecs", "cannot look", e);
            token = null; // ask again next time
            stopSelf();
            return;
        }
        since = System.currentTimeMillis();
        work.postDelayed(look, later ? 300 : 2500);
    }

    private final MediaProjection.Callback over = new MediaProjection.Callback() {
        @Override public void onStop() { stopSelf(); }
    };

    /** Stops looking, and forgets what was on the screen. */
    private void shut() {
        work.removeCallbacks(look);
        final MediaProjection p = projection;
        final VirtualDisplay d = display;
        final ImageReader r = reader;
        projection = null; display = null; reader = null;
        before = done = null;
        film.post(() -> {
            cut();
            if (d != null) d.release();
            if (last != null) last.close();
            last = null;
            frame = null;
            if (r != null) r.close();
            if (p != null) { p.unregisterCallback(over); p.stop(); }
        });
    }

    /** Waits for the video to end or to be left, which is when sound stops or starts; the screen is not looked at. */
    private void await() {
        AudioManager a = getSystemService(AudioManager.class);
        listener = new AudioManager.AudioPlaybackCallback() {
            @Override public void onPlaybackConfigChanged(List<AudioPlaybackConfiguration> now) {
                if (projection != null || System.currentTimeMillis() - began < 8000) return; // still opening
                work.removeCallbacks(glance);
                work.postDelayed(glance, 1500);
            }
        };
        a.registerAudioPlaybackCallback(listener, work);
        dark = new BroadcastReceiver() {
            @Override public void onReceive(Context c, Intent i) { stopSelf(); }
        };
        registerReceiver(dark, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        work.postDelayed(this::stopSelf, WAIT);
    }

    private final Runnable glance = this::open;

    @Override public void onDestroy() {
        if (running == this) running = null;
        if (listener != null) getSystemService(AudioManager.class).unregisterAudioPlaybackCallback(listener);
        if (dark != null) unregisterReceiver(dark);
        if (work != null) {
            work.removeCallbacksAndMessages(null);
            work.post(() -> {
                shut();
                if (eyes != null) eyes.close();
                film.post(() -> lens.quitSafely());
                thread.quitSafely();
            });
        }
        Log.i("TvRecs", "looked, found " + found);
        super.onDestroy();
    }

    private final Runnable look = new Runnable() {
        @Override public void run() {
            long t = System.currentTimeMillis() - since;
            if (running != Recs.this || t > LASTS) { stopSelf(); return; }
            if (later && !arrived && t > GLANCE) { // some other page: wait on
                Log.i("TvRecs", "not on the home page");
                shut();
                return;
            }
            film.post(() -> {
                final boolean free = tape == null && armed == null; // or the page is as it was
                if (free) grab();
                final boolean fresh = free && frame != null;
                if (running == Recs.this) work.post(() -> {
                    try {
                        if (fresh) read();
                    } catch (Exception e) {
                        Log.w("TvRecs", "look: " + e, e);
                    }
                    if (projection != null) work.postDelayed(this, EVERY);
                });
            });
        }
    };

    /** Copies the screen for reading, and remembers how the selected card stood. */
    private void grab() {
        ImageReader r = reader;
        if (r == null) return;
        Image i = TAPES ? null : r.acquireLatestImage();
        if (i != null) { if (last != null) last.close(); last = i; }
        if (last == null) return;
        Image.Plane p = last.getPlanes()[0];
        int w = p.getRowStride() / p.getPixelStride();
        if (slim == null) slim = Bitmap.createBitmap(w, H, Bitmap.Config.ARGB_8888);
        p.getBuffer().rewind();
        slim.copyPixelsFromBuffer(p.getBuffer());
        text = points(TEXT, TEXT_END, 12, 6);
        card = points(TOP + 8, BOTTOM - 40, 30, 24);
        frame = slim;
    }

    // ---- recording the preview of the selected card ----

    /** A new picture is on the screen. */
    private void next() {
        Image i = reader.acquireLatestImage();
        if (i == null) return;
        if (last != null) last.close();
        last = i;
        if (armed == null && tape == null) return;
        if (off(text, points(TEXT, TEXT_END, 12, 6), 40) > 1) { cut(); return; } // another card, or another page
        if (tape == null) {
            if (off(card, points(TOP + 8, BOTTOM - 40, 30, 24), 12) < 8) return; // not playing yet
            try {
                tape = new Tape(this, projection);
            } catch (IOException | RuntimeException e) {
                Log.w("TvRecs", "cannot record", e);
                armed = null;
                return;
            }
        }
        try (HardwareBuffer b = i.getHardwareBuffer()) {
            tape.add(Bitmap.wrapHardwareBuffer(b, ColorSpace.get(ColorSpace.Named.SRGB)),
                    new Rect(LEFT[0] + 4, TOP + 4, LEFT[0] + WIDTH - 4, BOTTOM - 4));
        } catch (RuntimeException e) {
            Log.w("TvRecs", "record: " + e);
            cut();
            return;
        }
        if (System.nanoTime() - tape.began > LONGEST * 1_000_000) cut();
    }

    /** Ends a recording, if there is one, and keeps it. */
    private void cut() {
        Tape t = tape;
        String title = armed;
        armed = null;
        if (t == null) return;
        File f = new File(dir(this), "new.mp4");
        if (t.finish(f)) attach(this, title, f);
        tape = null;
    }

    /** Brightness at a grid of points across the selected card, or the text below it. */
    private int[] points(int top, int bottom, int dx, int dy) {
        Image.Plane p = last.getPlanes()[0];
        java.nio.ByteBuffer b = p.getBuffer();
        int[] out = new int[((bottom - top - 1) / dy + 1) * ((WIDTH - 1) / dx + 1)];
        int n = 0;
        for (int y = top; y < bottom; y += dy) for (int x = 0; x < WIDTH; x += dx)
            out[n++] = b.get(y * p.getRowStride() + (LEFT[0] + x) * p.getPixelStride() + 1) & 255;
        return out;
    }

    /** How many points in a hundred differ by more than that. */
    private static int off(int[] a, int[] b, int by) {
        int n = 0;
        for (int i = 0; i < a.length; i++) if (Math.abs(a[i] - b[i]) > by) n++;
        return n * 100 / a.length;
    }

    private void read() throws Exception {
        if (!home() || !owner()) { before = null; return; }
        if (!arrived) { arrived = true; if (later) since = System.currentTimeMillis(); }
        int[] now = shape(150, TEXT, 1500, TEXT_END - TEXT, 75, 9);
        boolean still = before != null && close(now, before, 6);
        before = now;
        if (!still || done != null && close(now, done, 6)) return;
        done = now;
        if (eyes == null) {
            eyes = TextRecognition.getClient(new ChineseTextRecognizerOptions.Builder().build());
        }
        String pending = null;
        for (int k = 0; k < LEFT.length; k++) {
            long t0 = System.currentTimeMillis();
            Bitmap b = Bitmap.createBitmap(frame, LEFT[k] - 10, TEXT, WIDTH + 20, TEXT_END - TEXT);
            List<Text.Line> lines = new ArrayList<>();
            for (Text.TextBlock x : Tasks.await(eyes.process(InputImage.fromBitmap(
                    Bitmap.createScaledBitmap(b, 2 * b.getWidth(), 2 * b.getHeight(), true), 0))).getTextBlocks()) lines.addAll(x.getLines());
            lines.sort((x, y) -> Integer.compare(x.getBoundingBox().top, y.getBoundingBox().top));
            Text.Line facts = null; // views and age, always the last line
            for (Text.Line l : lines) if (l.getBoundingBox().top > 150 && FACTS.matcher(l.getText()).find()) { facts = l; break; }
            if (facts == null) continue;
            final int end = facts.getBoundingBox().centerY() - 30;
            lines.removeIf(l -> l.getBoundingBox().centerY() > end);
            if (lines.size() < 2) continue;
            String channel = lines.remove(lines.size() - 1).getText();
            StringBuilder title = new StringBuilder();
            List<Integer> rows = new ArrayList<>();
            for (Text.Line l : lines) {
                title.append(title.length() > 0 ? " " : "").append(l.getText());
                int y = TEXT + l.getBoundingBox().centerY() / 2;
                if (rows.isEmpty() || y - rows.get(rows.size() - 1) > 24) rows.add(y);
            }
            Log.i("TvRecs", "slot " + k + " " + (System.currentTimeMillis() - t0) + " ms");
            if (title.length() < 3) continue;
            Bitmap cover = Bitmap.createBitmap(frame, LEFT[k] + 4, TOP + 4, WIDTH - 8, BOTTOM - TOP - 8);
            save(this, title.toString(), channel, cover, words(LEFT[k], rows), length(LEFT[k]), k > 0, since - found);
            if (TAPES && k == 0 && Build.VERSION.SDK_INT >= 29) {
                Rec r = find(this, title.toString());
                if (r != null && !r.clip().exists()) pending = r.title;
            }
            found++;
        }
        final String title = pending;
        if (title != null) film.post(() -> armed = title);
    }

    /** How long the video is, from the corner of its picture, or "". */
    private String length(int left) throws Exception {
        Bitmap b = Bitmap.createBitmap(frame, left + WIDTH - 150, BOTTOM - 56, 146, 52);
        String s = Tasks.await(eyes.process(InputImage.fromBitmap(Bitmap.createScaledBitmap(b, 438, 156, true), 0))).getText();
        java.util.regex.Matcher m = Pattern.compile("(?:\\d+:)?\\d{1,2}:\\d{2}").matcher(s.replace('：', ':').replace(" ", ""));
        return m.find() ? m.group() : "";
    }

    /** Lines of text from the screen, side by side, with the dark page behind them made clear. */
    private Bitmap words(int left, List<Integer> rows) {
        int h = 40, gap = 10, at = 0;
        List<int[]> cut = new ArrayList<>();
        List<Integer> wide = new ArrayList<>();
        int top = 1;
        for (int y : rows) {
            int[] px = new int[WIDTH * h];
            frame.getPixels(px, 0, WIDTH, left, y - h / 2, WIDTH, h);
            int w = 0;
            for (int i = 0; i < px.length; i++) {
                int v = Math.max(Color.red(px[i]), Math.max(Color.green(px[i]), Color.blue(px[i])));
                top = Math.max(top, v);
                if (v > 90) w = Math.max(w, i % WIDTH + 1);
            }
            cut.add(px);
            wide.add(w);
            at += w + gap;
        }
        Bitmap out = Bitmap.createBitmap(Math.max(1, at), h, Bitmap.Config.ARGB_8888);
        at = 0;
        for (int k = 0; k < cut.size(); k++) {
            int[] px = cut.get(k);
            for (int i = 0; i < px.length; i++) {
                int v = Math.max(Color.red(px[i]), Math.max(Color.green(px[i]), Color.blue(px[i])));
                int a = v <= 24 ? 0 : 255 * (v - 24) / Math.max(1, top - 24), d = Math.max(1, v);
                px[i] = Color.argb(Math.min(255, a), Color.red(px[i]) * 255 / d, Color.green(px[i]) * 255 / d, Color.blue(px[i]) * 255 / d);
            }
            int w = wide.get(k);
            if (w > 0) out.setPixels(px, 0, WIDTH, at, 0, w, h);
            at += w + gap;
        }
        return out;
    }

    /** The home symbol in YouTube's side bar is lit, and the selected card is where that page has it. */
    private boolean home() {
        int lit = 0, n = 0;
        for (int y = 298; y < 326; y += 2) for (int x = 64; x < 92; x += 2, n++) if (light(x, y) > 230) lit++;
        if (lit * 100 / n <= 30) return false;
        // Search results look alike, but the frame round their selected card ends higher up.
        for (int y : new int[]{300, 450, 592, 597}) {
            int edge = 0;
            for (int x = 146; x < 160; x++) edge = Math.max(edge, light(x, y));
            if (edge <= 200) return false;
        }
        return true;
    }

    /** The same account as the first time, by the picture in the corner. */
    private boolean owner() throws IOException {
        int[] me = shape(60, 84, 36, 36, 6, 6);
        File f = new File(dir(this), "account");
        if (!f.exists()) {
            StringBuilder s = new StringBuilder();
            for (int v : me) s.append(v).append(' ');
            java.nio.file.Files.write(f.toPath(), s.toString().getBytes("UTF-8"));
            return true;
        }
        String[] s = new String(java.nio.file.Files.readAllBytes(f.toPath()), "UTF-8").trim().split(" ");
        int[] first = new int[s.length];
        for (int i = 0; i < s.length; i++) first[i] = Integer.parseInt(s[i]);
        return first.length == me.length && close(me, first, 14);
    }

    private int light(int x, int y) {
        int c = frame.getPixel(x, y);
        return (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10;
    }

    /** Average brightness of each cell of a grid. */
    private int[] shape(int x, int y, int w, int h, int cols, int rows) {
        int[] px = new int[w * h], sum = new int[cols * rows], n = new int[cols * rows];
        frame.getPixels(px, 0, w, x, y, w, h);
        for (int j = 0; j < h; j++) for (int i = 0; i < w; i++) {
            int k = j * rows / h * cols + i * cols / w, c = px[j * w + i];
            sum[k] += (Color.red(c) * 3 + Color.green(c) * 6 + Color.blue(c)) / 10;
            n[k]++;
        }
        for (int k = 0; k < sum.length; k++) sum[k] /= n[k];
        return sum;
    }

    private static boolean close(int[] a, int[] b, int most) {
        long d = 0;
        for (int i = 0; i < a.length; i++) d += Math.abs(a[i] - b[i]);
        return d <= (long) most * a.length;
    }
}
