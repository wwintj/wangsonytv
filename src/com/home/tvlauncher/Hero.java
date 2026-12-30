package com.home.tvlauncher;

import android.content.Context;
import android.content.Intent;
import android.graphics.*;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Html;
import android.util.Log;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.*;
import android.view.animation.PathInterpolator;
import android.widget.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URISyntaxException;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.*;
import org.json.*;

/**
 * The area above the dock, laid out like the tvOS top shelf. Most apps get a row of large cards: a film
 * trailer that plays by itself, then the app's own recommendations, or, where it publishes none, the latest
 * videos from its official YouTube channel. The Apple TV app gets a trailer that fills the screen.
 */
final class Hero extends FrameLayout {
    interface Host {
        void open(Intent i);
        void openApp(Item i);
        /** A small blurred copy of a full-screen picture, or null when the wallpaper shows. */
        void behind(Bitmap b);
    }

    private static final class Clip {
        String title, video, studio = "", date = "";
    }

    private static final class Card {
        String title, image;
        Intent open;
    }

    private static final class Row {
        String heading;
        final List<Card> cards = new ArrayList<>();
        boolean published; // by the app itself, so it may change after each use
        final long at = System.currentTimeMillis();
    }

    private static final String YOUTUBE = "com.google.android.youtube.tv", APPLE = "com.apple.atve.androidtv.appletv";
    /** App package -> studios whose films suit it. An empty pattern matches everything. */
    private static final Map<String, Pattern> STUDIOS = new LinkedHashMap<>();
    /** App package -> its official YouTube channel; the YouTube app itself gets {@link #POPULAR}. */
    private static final Map<String, String> CHANNELS = new HashMap<>();
    static {
        String[][] m = {{APPLE, "", "UC1Myj674wRVXB9I4c6Hm5zA"},
                {"com.wbd.stream", "warner|new line|\\bhbo\\b", "UCx-KWLTKlB83hDI6UKECtJQ"},
                {"com.disney.disneyplus", "disney|marvel|lucasfilm|pixar", "UCIrgJInjLS2BhlHOMDW7v0g"},
                {"com.hulu.livingroomplus", "20th century|twentieth|searchlight|\\bneon\\b", "UCE5mQnNl8Q4H2qcv4ikaXeA"},
                {"com.amazon.amazonvideo.livingroom", "\\bmgm\\b|metro-goldwyn|amazon|orion", "UCQJWtTnAHhEG5w4uN0udnUQ"}};
        for (String[] x : m) {
            STUDIOS.put(x[0], Pattern.compile(x[1], Pattern.CASE_INSENSITIVE));
            CHANNELS.put(x[0], x[2]);
        }
        CHANNELS.put(YOUTUBE, "");
        CHANNELS.put("com.netflix.ninja", "UCWOA1ZGywLbqmigxE4Qlvuw"); // cards only: its films are not on iTunes
    }
    /**
     * YouTube can only hand its personal recommendations to a home screen through Google Play services, which TVs sold
     * in mainland China lack. Its card row shows what is being watched most on these channels instead: MrBeast,
     * Mark Rober, Veritasium, Kurzgesagt, MKBHD, Mr & Mrs Gao, Liziqi, National Geographic, BBC Earth, TED, NBA, F1.
     */
    private static final String[] POPULAR = {"UCX6OQ3DkcsbYNE6H8uQQuVA", "UCY1kMZp36IQSyNx_9h4mpCg",
            "UCHnyfMqiRRG1u-2MsSQLbXA", "UCsXVk37bltHxD1rDPwtNM8Q", "UCBJycsmduvYEL83R_U4JriQ",
            "UCMUnInmOkrWN4gof9KlhNmQ", "UCoC47do520os_4DBMEFGg4A", "UCpVm7bg6pXKo1Pr6k5kxG9A",
            "UCwmZiChSryoWQCZMIQezgTg", "UCAuUUnT6oDeKwE6v1NGQxug", "UCWJ2lWNubArHWmf3FIHbfcQ",
            "UCB_qr75-ydFVKSF9Dmo6izg"};
    /** iTunes charts: overall first, then action, comedy, drama, family, sci-fi, thriller, horror. */
    private static final String[] CHARTS = {"", "4401", "4404", "4406", "4410", "4413", "4416", "4408"};

    private static final long SETTLE = 220, IDLE = 3 * 60_000, PATIENCE = 9000, CACHE = 500L << 20, HEAD = 4L << 20,
            FRESH = 24 * 60 * 60_000, ROW_FRESH = 60 * 60_000;
    private static final int MAX_CARDS = 10;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newFixedThreadPool(3);
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private final ExecutorService streamer = Executors.newCachedThreadPool();
    private final AtomicBoolean loading = new AtomicBoolean();
    private final File store;
    private final Map<String, List<Clip>> clipCache = new ConcurrentHashMap<>();
    private final Map<String, Row> rowCache = new ConcurrentHashMap<>();
    private final Map<String, Integer> next = new ConcurrentHashMap<>();
    private final LruCache<String, Bitmap> pictures = new LruCache<String, Bitmap>(48 << 20) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };

    private final float u;
    private final int cardW, cardH, pitch, left, top;
    private final Host host;
    private final FrameLayout rail;
    private final Squircle.Frame trailer;
    private final TextureView screen;
    private final TextView heading, caption, name;
    private final View shade;
    private final List<View> cards = new ArrayList<>();
    private Surface surface;
    private MediaPlayer player;
    private boolean prepared;
    private ClipFile stream;
    private volatile ClipFile ahead; // being saved in the background
    private Item item;
    private Clip clip;
    private String clipPkg;
    private long shownAt;
    private int turn, failures;
    private boolean sound, full, asleep;
    private volatile boolean enabled = true, running;

    Hero(Context c, float u, Host host) {
        super(c);
        this.u = u;
        this.host = host;
        cardW = px(836); cardH = px(470); pitch = px(894); left = px(104); top = px(186);
        store = new File(c.getCacheDir(), "clips");
        store.mkdirs();
        setAlpha(0);
        setClipChildren(false);
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);

        rail = new FrameLayout(c);
        rail.setClipChildren(false);
        addView(rail, new LayoutParams(-1, -1));
        trailer = card(c);
        trailer.video = true;
        screen = new TextureView(c);
        screen.setAlpha(0);
        screen.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture t, int w, int h) {
                surface = new Surface(t);
                if (player != null) {
                    player.setSurface(surface);
                    begin();
                }
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture t, int w, int h) {
                if (player != null && prepared) fit(player.getVideoWidth(), player.getVideoHeight());
            }
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture t) {
                if (player != null) player.setSurface(null);
                surface = null;
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture t) { }
        });
        trailer.addView(screen, new LayoutParams(-1, -1));
        shade = new View(c);
        trailer.addView(shade, new LayoutParams(-1, -1));
        name = text(c, 34, 0xFFFFFFFF, 2);
        name.setShadowLayer(8 * u, 0, 2 * u, 0xB3000000);
        trailer.addView(name);
        trailer.setOnClickListener(v -> { if (item != null) host.openApp(item); });

        heading = text(c, 44, 0xB3FFFFFF, 1);
        LayoutParams hp = new LayoutParams(-2, -2);
        hp.leftMargin = left;
        hp.topMargin = px(112);
        addView(heading, hp);
        caption = text(c, 28, 0xE6FFFFFF, 1);
        LayoutParams kp = new LayoutParams(px(1500), -2);
        kp.leftMargin = left;
        kp.topMargin = top + cardH + px(38);
        addView(caption, kp);
    }

    private int px(float v) { return Math.round(v * u); }

    private TextView text(Context c, float size, int color, int lines) {
        TextView t = new Crisp.Text(c);
        t.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * u);
        t.setTextColor(color);
        t.setMaxLines(lines);
        t.setIncludeFontPadding(false);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return t;
    }

    private Squircle.Frame card(Context c) {
        Squircle.Frame f = new Squircle.Frame(c, 40 * u);
        f.setBackgroundColor(Squircle.EMPTY); // the grey placeholder until its picture arrives
        f.setFocusable(true);
        f.setClickable(true);
        f.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), full && v == trailer ? 0 : 40 * u);
            }
        });
        f.setOnFocusChangeListener((v, on) -> {
            v.animate().scaleX(on ? 1.06f : 1).scaleY(on ? 1.06f : 1).translationZ(on ? 20 * u : 0).setDuration(220)
                    .setInterpolator(new PathInterpolator(0.2f, 0.9f, 0.3f, 1)).start();
            if (on) {
                int i = cards.indexOf(v);
                rail.animate().translationX(-pitch * Math.max(0, Math.min(i, cards.size() - 2))).setDuration(300)
                        .setInterpolator(new PathInterpolator(0.2f, 0.8f, 0.2f, 1)).start();
                caption.setText(v == trailer ? "" : String.valueOf(v.getContentDescription()));
            } else caption.setText("");
        });
        return f;
    }

    // ---- moving between the dock and the cards ----

    /** Up from the dock. False when there is no row to move into. */
    boolean enter() {
        if (full || cards.isEmpty() || getAlpha() < 0.5f) return false;
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
        return cards.get(0).requestFocus();
    }

    /** Handles a direction key while a card is selected; returns the app to go back to when leaving. */
    Item key(int code) {
        int i = cards.indexOf(findFocus());
        if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_BACK || i < 0) return item;
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT && i + 1 < cards.size()) cards.get(i + 1).requestFocus();
        if (code == KeyEvent.KEYCODE_DPAD_LEFT && i > 0) cards.get(i - 1).requestFocus();
        return null;
    }

    void left() {
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        rail.animate().translationX(0).setDuration(250).start();
    }

    // ---- lifecycle ----

    void configure(boolean on, boolean withSound) {
        enabled = on;
        sound = withSound;
        refocus();
    }

    /** The home screen is visible: previews may run. */
    void resume() {
        running = true;
        rowCache.values().removeIf(r -> r.published);
        preload(3000);
        refocus();
    }

    /** Leaving the home screen: silence everything and stop downloading. */
    void pause() {
        running = false;
        if (ahead != null) ahead.stop();
        quiet();
    }

    void close() {
        pause();
        io.shutdownNow();
        loader.shutdownNow();
        streamer.shutdownNow();
    }

    /** Any key press restarts the idle countdown. */
    void poke() {
        ui.removeCallbacks(idle);
        ui.postDelayed(idle, IDLE);
        if (asleep) { asleep = false; refocus(); }
    }

    private final Runnable idle = () -> {
        // Do not leave a film running, or bright cards standing still, on an unattended screen.
        asleep = true;
        quiet();
    };

    private void refocus() {
        Item i = item;
        item = null;
        focus(i);
    }

    /** Shows the shelf for an app in the dock; null, or an app with nothing to show, fades it out. */
    void focus(Item i) {
        if (i != null && item != null && i.key.equals(item.key)) return;
        item = i;
        boolean show = i != null && i.component != null && enabled && running && !asleep;
        final String pkg = show ? i.component.getPackageName() : null;
        stop();
        if (!show) { fade(false); return; }
        final int t = turn;
        final Row ready = rowCache.get(pkg);
        ui.postDelayed(() -> {
            if (t != turn) return;
            if (ready != null && System.currentTimeMillis() - ready.at < ROW_FRESH) { show(pkg, ready); return; }
            io.execute(() -> {
                Row r = row(pkg);
                ui.post(() -> { if (t == turn) show(pkg, r); });
            });
        }, SETTLE);
    }

    private void fade(boolean in) {
        animate().alpha(in ? 1 : 0).setDuration(in ? 300 : 200).start();
        if (!in) host.behind(null);
    }

    private void quiet() {
        stop();
        fade(false);
    }

    /** Ends playback and forgets anything pending. */
    private void stop() {
        turn++;
        ui.removeCallbacksAndMessages(null);
        if (running && !asleep) ui.postDelayed(idle, IDLE);
        // Passing over an app keeps its film, which is saved and ready; watching for a while moves on.
        if (clip != null && shownAt > 0 && System.currentTimeMillis() - shownAt > 8000) bump(clipPkg);
        shownAt = 0;
        clip = null;
        release();
    }

    // ---- building the shelf ----

    private void show(String pkg, Row row) {
        final int t = turn;
        List<Clip> clips = clipCache.get(pkg);
        boolean film = STUDIOS.containsKey(pkg) && (clips == null || !clips.isEmpty());
        if (row.cards.isEmpty() && !film) { fade(false); return; }
        full = pkg.equals(APPLE);
        for (View v : cards) if (v != trailer) rail.removeView(v);
        cards.clear();
        rail.animate().cancel();
        rail.setTranslationX(0);
        caption.setText("");
        heading.setText(full ? "" : row.heading);
        if (trailer.getParent() == null && film) rail.addView(trailer);
        if (trailer.getParent() != null && !film) rail.removeView(trailer);
        if (film) {
            place(trailer, 0);
            cards.add(trailer);
            name.setText("");
            LayoutParams np = new LayoutParams(full ? px(900) : -1, -2, full ? Gravity.TOP : Gravity.BOTTOM);
            np.setMargins(full ? left : px(30), full ? px(84) : 0, px(30), px(26));
            name.setLayoutParams(np);
            name.setTextSize(TypedValue.COMPLEX_UNIT_PX, (full ? 72 : 32) * u);
            shade.setBackground(new android.graphics.drawable.GradientDrawable(
                    full ? android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM
                            : android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,
                    new int[]{full ? 0x80000000 : 0xB3000000, 0, 0}));
            trailer.radius(full ? 0 : 40 * u);
            trailer.invalidateOutline();
        }
        if (!full) {
            host.behind(null);
            for (Card c : row.cards) {
                FrameLayout v = card(getContext());
                v.setContentDescription(c.title);
                v.setOnClickListener(x -> host.open(c.open));
                ImageView pic = new ImageView(getContext());
                pic.setScaleType(ImageView.ScaleType.CENTER_CROP);
                v.addView(pic, new LayoutParams(-1, -1));
                place(v, cards.size());
                rail.addView(v);
                cards.add(v);
                Bitmap b = pictures.get(c.image);
                if (b != null) pic.setImageBitmap(b);
                else io.execute(() -> {
                    if (t != turn) return;
                    Bitmap got = picture(c.image);
                    ui.post(() -> {
                        if (t != turn || got == null) return;
                        pic.setAlpha(0f);
                        pic.setImageBitmap(got);
                        pic.animate().alpha(1).setDuration(250).start();
                    });
                });
            }
            fade(true);
        } else fade(false); // a full-screen film fades in with its first frame
        if (film) {
            failures = 0;
            io.execute(() -> {
                List<Clip> l = clips(pkg);
                ui.post(() -> { if (t == turn && !l.isEmpty()) play(pkg, l); });
            });
        }
    }

    private void place(View v, int i) {
        LayoutParams p = full ? new LayoutParams(-1, -1) : new LayoutParams(cardW, cardH);
        if (!full) {
            p.leftMargin = left + i * pitch;
            p.rightMargin = -pitch * 20; // cards past the edge keep their full width
            p.topMargin = top;
        }
        v.setLayoutParams(p);
    }

    // ---- playing trailers ----

    /** Moves an app on to its following film. */
    private void bump(String pkg) { next.merge(pkg, 1, Integer::sum); }

    private void release() {
        screen.animate().cancel();
        screen.setAlpha(0);
        prepared = false;
        if (player != null) {
            // Unblock any read first; otherwise release() would wait for the network.
            if (stream != null) stream.stop();
            stream = null;
            final MediaPlayer old = player;
            player = null;
            old.setSurface(null);
            io.execute(old::release);
        }
    }

    private void begin() {
        if (player != null && prepared && surface != null && !player.isPlaying()) player.start();
    }

    private void play(String pkg, List<Clip> clips) {
        release();
        final Clip c = clips.get(next.getOrDefault(pkg, 0) % clips.size());
        clip = c;
        clipPkg = pkg;
        shownAt = 0;
        final MediaPlayer p = new MediaPlayer();
        player = p;
        final long t0 = System.currentTimeMillis();
        try {
            final ClipFile f = new ClipFile(file(c), c.video);
            stream = f;
            ClipFile other = ahead;
            if (other != null && other.sameAs(f)) other.stop(); // take over its download
            file(c).setLastModified(System.currentTimeMillis()); // recently used clips are kept longest
            streamer.execute(() -> { f.fetch(Long.MAX_VALUE); ui.post(() -> { if (stream == f) preload(0); }); });
            p.setDataSource(f);
            if (surface != null) p.setSurface(surface);
            p.setVolume(sound ? 1 : 0, sound ? 1 : 0);
            p.setOnPreparedListener(x -> { if (p == player) { prepared = true; begin(); } });
            p.setOnVideoSizeChangedListener((x, w, h) -> { if (p == player) fit(w, h); });
            p.setOnInfoListener((x, what, extra) -> {
                if (p == player && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    failures = 0;
                    shownAt = System.currentTimeMillis();
                    Log.i("TvHero", c.title + " first frame " + (shownAt - t0));
                    ui.removeCallbacksAndMessages(p);
                    preload(0);
                    name.setText(c.title);
                    screen.animate().alpha(1).setDuration(300).start();
                    if (full) { fade(true); mirror(p); }
                }
                return false;
            });
            p.setOnCompletionListener(x -> { if (p == player) { bump(pkg); play(pkg, clips); } });
            p.setOnErrorListener((x, what, extra) -> {
                Log.w("TvHero", "cannot play " + c.title + " " + what + "/" + extra);
                if (p == player) another(pkg, clips);
                return true;
            });
            p.prepareAsync();
            ui.postAtTime(() -> { if (p == player) another(pkg, clips); }, p, SystemClock.uptimeMillis() + PATIENCE);
        } catch (RuntimeException e) {
            Log.w("TvHero", "cannot open " + c.title, e);
            release();
        }
    }

    private void another(String pkg, List<Clip> clips) {
        bump(pkg);
        if (++failures < 4) play(pkg, clips);
        else if (full) quiet();
        else release();
    }

    /** Keeps the frosted dock in step with the film behind it. */
    private void mirror(MediaPlayer p) {
        if (p != player || !full) return;
        if (screen.isAvailable()) {
            Bitmap b = screen.getBitmap(96, 54);
            if (b != null) host.behind(Glass.soften(b));
        }
        ui.postDelayed(() -> mirror(p), 250);
    }

    /** Full screen fills the display; in a card, wide films lose at most a sliver at the sides. */
    private void fit(int vw, int vh) {
        float w = screen.getWidth(), h = screen.getHeight();
        if (vw == 0 || vh == 0 || w == 0 || h == 0) return;
        float inside = Math.min(w / vw, h / vh), fill = Math.max(w / vw, h / vh);
        float k = full ? fill : Math.min(fill, inside * 1.35f);
        Matrix m = new Matrix();
        m.setScale(k * vw / w, k * vh / h, w / 2, h / 2);
        screen.setTransform(m);
    }

    // ---- saving clips ahead of time so they start at once ----

    private File file(Clip c) {
        return new File(store, Integer.toHexString(c.video.hashCode()) + ".m4v");
    }

    /** Saves the opening of the next film for every app, one at a time, only while the home screen is showing. */
    private void preload(long delay) {
        if (!enabled || !loading.compareAndSet(false, true)) return;
        loader.execute(() -> {
            try {
                Thread.sleep(delay); // let the clip on screen have the connection first
                for (String pkg : CHANNELS.keySet()) {
                    Row r = rowCache.get(pkg);
                    if (r == null || System.currentTimeMillis() - r.at > ROW_FRESH) r = row(pkg);
                    for (int i = 0; i < Math.min(2, r.cards.size()) && !pkg.equals(APPLE); i++)
                        if (pictures.get(r.cards.get(i).image) == null) picture(r.cards.get(i).image);
                    if (!running) return;
                }
                for (int step = 0; step < 2; step++) for (String pkg : STUDIOS.keySet()) {
                    List<Clip> l = clips(pkg);
                    if (l.isEmpty()) continue;
                    Clip c = l.get((next.getOrDefault(pkg, 0) + step) % l.size());
                    if (c.video != null) {
                        ClipFile f = new ClipFile(file(c), c.video);
                        ahead = f;
                        f.fetch(HEAD);
                    }
                    if (!running) return;
                }
                trim();
            } catch (InterruptedException ignored) {
            } finally {
                loading.set(false);
            }
        });
    }

    private void trim() {
        File[] all = store.listFiles();
        if (all == null) return;
        Arrays.sort(all, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        long sum = 0;
        for (File f : all) if ((sum += f.length()) > CACHE) f.delete();
    }

    // ---- content ----

    /** The cards for one app, best source first. */
    private Row row(String pkg) {
        Row r = new Row();
        List<Shelf.Show> shows = Shelf.watching(getContext()).get(pkg);
        r.heading = "继续观看";
        if (shows == null) {
            shows = Shelf.recommended(getContext()).get(pkg);
            r.heading = "精选推荐";
        }
        if (shows != null) for (Shelf.Show s : shows) {
            Card c = new Card();
            c.title = s.title == null ? "" : s.title;
            c.image = s.art.replaceFirst("^http:", "https:");
            c.open = link(s.link, pkg);
            if (c.open != null && c.image.startsWith("https:") && r.cards.size() < MAX_CARDS) r.cards.add(c);
        }
        r.published = !r.cards.isEmpty();
        Log.i("TvHero", pkg + (r.published ? " publishes " + r.cards.size() + " " + r.heading : " publishes nothing"));
        String ch = CHANNELS.get(pkg);
        if (r.cards.isEmpty() && ch != null) {
            r.heading = pkg.equals(YOUTUBE) ? "热门视频" : "官方精选";
            try {
                if (pkg.equals(YOUTUBE)) popular(r.cards);
                else for (Video v : videos(ch)) if (r.cards.size() < MAX_CARDS) r.cards.add(v.card);
            } catch (IOException e) {
                Log.w("TvHero", "videos for " + pkg + ": " + e);
                Row old = rowCache.get(pkg);
                return old != null ? old : r; // not remembered, so the next visit tries again
            }
        }
        rowCache.put(pkg, r);
        return r;
    }

    private static final class Video {
        Card card;
        double pace; // views a day since it came out
    }

    /** A channel's latest full-length videos, newest first, from its public feed. */
    private static List<Video> videos(String channel) throws IOException {
        // "UULF" is the channel's full-length uploads, without Shorts.
        String xml = new String(get("https://www.youtube.com/feeds/videos.xml?playlist_id=UULF" + channel.substring(2)), "UTF-8");
        Matcher m = Pattern.compile("<yt:videoId>([\\w-]{11})</yt:videoId>.*?<title>(.*?)</title>.*?<published>([^<]+)</published>"
                + "(?:(?!</entry>).)*?(?:views=\"(\\d+)\"|</entry>)", Pattern.DOTALL).matcher(xml);
        List<Video> out = new ArrayList<>();
        while (m.find()) {
            Video v = new Video();
            v.card = new Card();
            v.card.title = Html.fromHtml(m.group(2), 0).toString();
            v.card.image = "https://i.ytimg.com/vi/" + m.group(1) + "/maxresdefault.jpg";
            v.card.open = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=" + m.group(1))).setPackage(YOUTUBE);
            double days = (System.currentTimeMillis() - java.time.OffsetDateTime.parse(m.group(3)).toInstant().toEpochMilli()) / 86400e3;
            // Anything older than two months is no longer news, however often it was watched.
            v.pace = m.group(4) == null || days > 60 ? 0 : Long.parseLong(m.group(4)) / Math.max(1, days);
            out.add(v);
        }
        return out;
    }

    /** The video gaining views fastest on each popular channel, the fastest first. */
    private static void popular(List<Card> cards) throws IOException {
        ExecutorService four = Executors.newFixedThreadPool(4);
        List<Future<List<Video>>> feeds = new ArrayList<>();
        for (String c : POPULAR) feeds.add(four.submit(() -> videos(c)));
        four.shutdown();
        List<Video> best = new ArrayList<>();
        for (Future<List<Video>> f : feeds) {
            try {
                Video top = null;
                for (Video v : f.get()) if (v.pace > 0 && (top == null || v.pace > top.pace)) top = v;
                if (top != null) best.add(top);
            } catch (ExecutionException | InterruptedException e) {
                Log.w("TvHero", "popular videos: " + e); // the other channels still count
            }
        }
        if (best.isEmpty()) throw new IOException("no channel could be read");
        best.sort((a, b) -> Double.compare(b.pace, a.pace));
        for (Video v : best) if (cards.size() < MAX_CARDS) cards.add(v.card);
    }

    /** A published link may only open the app that published it. */
    private static Intent link(String s, String pkg) {
        if (s == null) return null;
        try {
            Intent i = Intent.parseUri(s, Intent.URI_INTENT_SCHEME);
            i.setSelector(null);
            if (i.getComponent() != null && !i.getComponent().getPackageName().equals(pkg)) return null;
            i.setPackage(pkg);
            i.setFlags(0); // no permission grants
            return i;
        } catch (URISyntaxException e) {
            return null;
        }
    }

    private List<Clip> clips(String pkg) {
        List<Clip> old = clipCache.get(pkg);
        if (old != null && !old.isEmpty()) return old;
        List<Clip> out = new ArrayList<>(), all = films();
        for (Clip c : all) if (STUDIOS.get(pkg).matcher(c.studio).find()) out.add(c);
        // Apple's list keeps chart order; the others lead with the newest films.
        if (!pkg.equals(APPLE)) out.sort((a, b) -> b.date.compareTo(a.date));
        if (out.size() > 40) out = new ArrayList<>(out.subList(0, 40));
        if (!out.isEmpty()) clipCache.put(pkg, out);
        return out;
    }

    private Bitmap picture(String url) {
        try {
            byte[] b;
            try {
                b = get(url);
            } catch (FileNotFoundException e) { // not every video has the large picture
                b = get(url.replace("maxresdefault", "hqdefault"));
            }
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(b, 0, b.length, o);
            o.inSampleSize = Math.max(1, Integer.highestOneBit(Math.max(1, o.outWidth / (Crisp.supported() ? 2 * cardW - 100 : cardW))));
            o.inJustDecodeBounds = false;
            o.inPreferredConfig = Bitmap.Config.RGB_565;
            Bitmap p = BitmapFactory.decodeByteArray(b, 0, b.length, o);
            if (p != null) pictures.put(url, p = Art.ready(p));
            return p;
        } catch (IOException e) {
            Log.w("TvHero", "picture: " + e);
            return null;
        }
    }

    private List<Clip> films;
    private long filmsAt;

    /** All charted films, downloaded once a day and kept on disk between restarts. */
    private synchronized List<Clip> films() {
        long now = System.currentTimeMillis();
        if (films != null && now - filmsAt < FRESH) return films;
        File f = new File(getContext().getCacheDir(), "films.tsv");
        if (films == null && f.exists() && now - f.lastModified() < FRESH) {
            films = read(f);
            filmsAt = f.lastModified();
            if (!films.isEmpty()) return films;
        }
        LinkedHashMap<String, Clip> all = new LinkedHashMap<>();
        for (String chart : CHARTS) try {
            String url = "https://itunes.apple.com/us/rss/topmovies/limit=100" + (chart.isEmpty() ? "" : "/genre=" + chart) + "/json";
            JSONArray list = new JSONObject(new String(get(url), "UTF-8")).getJSONObject("feed").getJSONArray("entry");
            for (int i = 0; i < list.length(); i++) {
                JSONObject e = list.getJSONObject(i);
                Clip c = new Clip();
                c.title = label(e, "im:name");
                c.studio = label(e, "rights");
                c.date = label(e, "im:releaseDate");
                JSONArray links = e.optJSONArray("link");
                for (int k = 0; links != null && k < links.length(); k++) {
                    JSONObject a = links.getJSONObject(k).getJSONObject("attributes");
                    if (a.optString("type").startsWith("video")) c.video = a.optString("href");
                }
                if (c.video != null && c.video.startsWith("https://")) all.putIfAbsent(c.title, c);
            }
        } catch (IOException | JSONException e) {
            Log.w("TvHero", "chart " + chart + ": " + e);
        }
        if (all.isEmpty()) return films != null ? films : f.exists() ? read(f) : new ArrayList<>();
        films = new ArrayList<>(all.values());
        filmsAt = now;
        try (Writer w = new OutputStreamWriter(new FileOutputStream(f), "UTF-8")) {
            for (Clip c : films) w.write(clean(c.title) + "\t" + clean(c.studio) + "\t" + clean(c.date) + "\t" + c.video + "\n");
        } catch (IOException e) {
            Log.w("TvHero", "cannot save films", e);
        }
        return films;
    }

    private static List<Clip> read(File f) {
        List<Clip> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(f), "UTF-8"))) {
            for (String line; (line = r.readLine()) != null; ) {
                String[] x = line.split("\t", -1);
                if (x.length != 4) continue;
                Clip c = new Clip();
                c.title = x[0]; c.studio = x[1]; c.date = x[2]; c.video = x[3];
                out.add(c);
            }
        } catch (IOException e) {
            Log.w("TvHero", "cannot read films", e);
        }
        return out;
    }

    private static String clean(String s) { return s.replaceAll("[\\t\\r\\n]+", " "); }

    private static String label(JSONObject e, String key) {
        JSONObject o = e.optJSONObject(key);
        return o == null ? "" : o.optString("label");
    }

    private static byte[] get(String url) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(8000);
        h.setReadTimeout(8000);
        try (InputStream in = h.getInputStream()) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) > 0; ) {
                o.write(buf, 0, n);
                if (o.size() > 8 << 20) throw new IOException("too large");
            }
            return o.toByteArray();
        } finally {
            h.disconnect();
        }
    }
}
