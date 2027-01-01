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
 * videos from its official YouTube channel. Each Netflix card plays its own trailer, and so do the
 * films that open the YouTube row. The Apple TV app gets a trailer that fills the screen.
 */
final class Hero extends FrameLayout {
    interface Host {
        void open(Intent i);
        void openApp(Item i);
        /** Opens a video in YouTube; its recommendations may be read once the viewer is back on its home page. */
        void watch(Runnable open);
        /** A small blurred copy of a full-screen picture, or null when the wallpaper shows. */
        void behind(Bitmap b);
        /** The sound of trailers was switched on or off. */
        void sound(boolean on);
    }

    private static final class Clip {
        String title, video, studio = "", date = "";
        Intent open; // what choosing it opens, if not simply the app

        boolean local() { return video.startsWith("/"); } // recorded here, by Recs
    }

    private static final class Card {
        String title, image;
        Intent open;
        Netflix.Title film; // set when the card can play its own trailer
        Clip clip; // the same, for a trailer whose address is already known

        Recs.Rec seen; // a recommendation, whose address is looked up when it is chosen

        CharSequence label; // how the title is shown, if not as plain text

        CharSequence label() { return label != null ? label : title; }

        boolean plays() { return film != null || clip != null; }
    }

    private static final class Row {
        String heading;
        final List<Card> cards = new ArrayList<>();
        boolean published; // by the app itself, so it may change after each use
        final long at = System.currentTimeMillis();
    }

    static final String YOUTUBE = "com.google.android.youtube.tv", APPLE = "com.apple.atve.androidtv.appletv";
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
        CHANNELS.put(Iqiyi.APP, ""); // has lists of its own
        CHANNELS.put(Netflix.APP, "UCWOA1ZGywLbqmigxE4Qlvuw"); // only if its website cannot be read
    }
    /**
     * YouTube hands its personal recommendations only to devices that declare themselves Google TV (the system feature
     * AMATI_EXPERIENCE), which TVs sold in mainland China do not, and its embedded player asks for a sign-in. So its
     * row shows what {@link Recs} has seen on its home page or, until then, {@link #premieres}, which can play here, and what is being watched most on these channels: MrBeast,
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
            GLIDE = 6000, DWELL = 3000, LENGTH = 30_000, FRESH = 24 * 60 * 60_000, ROW_FRESH = 60 * 60_000;
    private static final int MAX_CARDS = 10, PREMIERES = 6;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newFixedThreadPool(3);
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private final ExecutorService streamer = Executors.newCachedThreadPool();
    private final AtomicBoolean loading = new AtomicBoolean();
    private final File store;
    private final Map<String, List<Clip>> clipCache = new ConcurrentHashMap<>();
    private final Map<String, Row> rowCache = new ConcurrentHashMap<>();
    private final Map<String, Integer> next = new ConcurrentHashMap<>();
    private final Netflix netflix;
    /** App -> which of its cards comes first; it moves on each time the home screen returns. */
    private final Map<String, Integer> first = new ConcurrentHashMap<>();
    private volatile List<Card> hot = new ArrayList<>(); // popular videos
    private volatile long hotAt;
    private volatile List<Card> chinese = new ArrayList<>(); // popular on iQIYI
    private volatile long chineseAt;
    private List<Card> premieres = new ArrayList<>();
    private long premieresAt;
    private List<Card> deck = new ArrayList<>(); // what the cards after the film's show; a short row is repeated
    private boolean ring; // the row has no end: its last card is followed by its first
    private int spot; // how far the row has moved, in cards, counting on past the last one
    private int at; // the card at the left edge while the row moves by itself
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
    private volatile MediaPlayer player;
    private boolean prepared;
    private ClipFile stream;
    private volatile ClipFile ahead; // being saved in the background
    private ClipFile early; // of the card at hand, until its film starts
    private Item item;
    private Clip clip;
    private String clipPkg;
    private volatile long shownAt;
    private int turn, failures;
    private boolean sound, full, asleep;
    private Row shown;
    private boolean reel; // every card plays its own trailer, the one at hand
    private int staged = -1, scene; // the card whose trailer plays, and a count of such changes
    private final LinearLayout buttons; // pause and mute, over the trailer that plays
    private final FilmButton pause, mute;
    private boolean paused; // by its button
    private boolean controls; // the buttons are showing
    private boolean held; // the film waits while another card is selected
    private volatile boolean enabled = true, running;

    Hero(Context c, float u, Host host) {
        super(c);
        this.u = u;
        this.host = host;
        cardW = px(836); cardH = px(470); pitch = px(894); left = px(104); top = px(186);
        store = new File(c.getCacheDir(), "clips");
        store.mkdirs();
        netflix = new Netflix(c.getCacheDir());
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
        trailer.setOnClickListener(v -> {
            if (clip != null && clip.open != null) launch(clip.open);
            else if (item != null) host.openApp(item);
        });

        heading = text(c, 44, 0xB3FFFFFF, 1);
        LayoutParams hp = new LayoutParams(-2, -2);
        hp.leftMargin = left;
        hp.topMargin = px(112);
        addView(heading, hp);
        caption = text(c, 28, 0xE6FFFFFF, 1);
        LayoutParams kp = new LayoutParams(-2, -2);
        kp.leftMargin = left;
        kp.topMargin = top + cardH + px(38);
        caption.setMaxWidth(px(1500));
        addView(caption, kp);

        buttons = new LinearLayout(c);
        buttons.setClipChildren(false);
        buttons.setAlpha(0);
        buttons.setVisibility(INVISIBLE);
        pause = new FilmButton(c, false);
        mute = new FilmButton(c, true);
        pause.setOnClickListener(v -> toggle());
        mute.setOnClickListener(v -> {
            sound = !sound;
            mute.setOff(!sound);
            if (player != null) player.setVolume(sound ? 1 : 0, sound ? 1 : 0);
            host.sound(sound);
        });
        int size = px(56), gap = px(14), inset = px(24);
        buttons.addView(pause, new LinearLayout.LayoutParams(size, size));
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(size, size);
        mp.leftMargin = gap;
        buttons.addView(mute, mp);
        LayoutParams bp = new LayoutParams(-2, -2);
        bp.leftMargin = left + cardW - inset - 2 * size - gap;
        bp.topMargin = top + inset;
        addView(buttons, bp);
    }

    /** Pauses the trailer on show, or carries on. */
    void toggle() {
        if (player == null || !prepared) return;
        paused = !paused;
        pause.setOff(paused);
        if (!paused) begin();
        else if (player.isPlaying()) player.pause();
    }

    /** Up from the card that plays brings the buttons; leaving them takes them away again. */
    private void buttons(boolean show) {
        if (show == controls) return;
        controls = show;
        buttons.animate().cancel();
        if (show) buttons.setVisibility(VISIBLE);
        buttons.animate().alpha(show ? 1 : 0).setDuration(show ? 200 : 150)
                .withEndAction(() -> { if (!controls) buttons.setVisibility(INVISIBLE); }).start();
        if (show) pause.requestFocus();
    }

    private void buttons() {
        if (player == null || !buttons.hasFocus()) buttons(false);
    }

    /** Back from a button to the card below it. */
    private void toCard() {
        if (cards.isEmpty()) return;
        cards.get(reel ? Math.max(0, Math.min(staged, cards.size() - 1)) : 0).requestFocus();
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
                move(i, 300);
                under(i);
                caption.setText(v == trailer ? "" : v.getContentDescription());
                if (reel) stage(i, DWELL);
                else hold(v != trailer);
                buttons();
            } else {
                if (!reel) caption.setText("");
                ui.post(this::buttons); // once the focus has settled
            }
        });
        return f;
    }

    /**
     * Brings a card to the left edge, by the shorter way round. Cards that are out of sight are moved to the other end, so
     * there is always another one coming. In a row too short for that the last card stops at the right.
     */
    private void move(int i, int ms) {
        int n = cards.size();
        if (ring) {
            int step = Math.floorMod(i - spot, n);
            spot += step > n / 2 ? step - n : step;
            float now = -rail.getTranslationX() / pitch;
            int from = (int) Math.floor(Math.min(now, spot)) - 1, to = (int) Math.ceil(Math.max(now, spot)) + 2;
            if (to - from >= n && spot > now) from = to - n + 1; // far behind: what is coming matters more
            for (int k = 0; k < n; k++) cards.get(k).setTranslationX(pitch * (from + Math.floorMod(k - from, n) - k));
        } else spot = Math.max(0, Math.min(i, n - 2));
        rail.animate().translationX(-pitch * spot).setDuration(ms)
                .setInterpolator(new PathInterpolator(0.2f, 0.8f, 0.2f, 1)).start();
    }

    /** The card a step away, or -1 while the row is still catching up with the key. */
    private int beside(int i, int step) {
        int n = cards.size();
        if (ring && Math.abs(spot + step + rail.getTranslationX() / pitch) > n - 4) return -1;
        return Math.floorMod(i + step, n);
    }

    /** Puts the caption below a card: the left one of the two in view, unless it is the last in a row that ends. */
    private void under(int i) {
        boolean right = !ring && i > 0 && i == cards.size() - 1;
        caption.setMaxWidth(px(1500));
        CharSequence t = right ? cards.get(i).getContentDescription() : null;
        float wide = t == null ? 0 : Math.min(px(1500), android.text.Layout.getDesiredWidth(t, caption.getPaint()));
        caption.setTranslationX(right ? pitch - Math.max(0, wide - cardW) : 0); // a long one ends where its card does
        buttons.setTranslationX(right ? pitch : 0);
    }

    // ---- moving between the dock and the cards ----

    /** Up from the dock. False when there is no row to move into. */
    boolean enter() {
        if (full || cards.isEmpty() || getAlpha() < 0.5f) return false;
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
        ui.removeCallbacks(glide);
        return cards.get(Math.min(at, cards.size() - 1)).requestFocus();
    }

    /** Handles a direction key while a card is selected; returns the app to go back to when leaving. */
    Item key(int code) {
        if (buttons.hasFocus() && code != KeyEvent.KEYCODE_BACK) {
            if (code == KeyEvent.KEYCODE_DPAD_DOWN) toCard();
            if (code == KeyEvent.KEYCODE_DPAD_LEFT) pause.requestFocus();
            if (code == KeyEvent.KEYCODE_DPAD_RIGHT) mute.requestFocus();
            return null;
        }
        int i = cards.indexOf(findFocus());
        if (code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_BACK || i < 0) return item;
        if (code == KeyEvent.KEYCODE_DPAD_UP && player != null && shownAt > 0 && i == (reel ? staged : 0)
                && (reel || cards.contains(trailer))) buttons(true);
        if (code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_DPAD_LEFT) {
            int k = beside(i, code == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
            if (k >= 0) cards.get(k).requestFocus();
        }
        return null;
    }

    void left() {
        setDescendantFocusability(FOCUS_BLOCK_DESCENDANTS);
        ui.post(this::buttons);
        if (reel && staged >= 0) { // stay with the trailer that is playing
            at = staged;
            if (player == null) over(staged, GLIDE);
            return;
        }
        hold(false);
        at = ring && !cards.contains(trailer) ? Math.floorMod(spot, cards.size()) : 0; // back to the film, or stay
        under(at);
        if (!cards.isEmpty()) move(at, 250);
        glide(0);
    }

    /** A row without a film moves along by itself, naming each video. */
    private void glide(long delay) {
        ui.removeCallbacks(glide);
        if (!reel && !cards.isEmpty() && !cards.contains(trailer)) ui.postDelayed(glide, delay);
    }

    private final Runnable glide = new Runnable() {
        @Override public void run() {
            if (hasFocus() || cards.size() < 3) return;
            if (caption.length() > 0) at = (at + 1) % (ring ? cards.size() : cards.size() - 1);
            move(at, 600);
            caption.setText(cards.get(at).getContentDescription());
            ui.postDelayed(this, GLIDE);
        }
    };

    /** Plays a card's trailer inside that card. */
    private void stage(int i, long delay) {
        if (i == staged) return;
        staged = i;
        release();
        final int t = turn, s = ++scene;
        final Card c = deck.get(i);
        final Squircle.Frame f = (Squircle.Frame) cards.get(i);
        if (!c.plays()) { over(i, GLIDE); return; }
        if (c.clip != null && !c.clip.local()) ui.postDelayed(() -> { // use the wait to fetch the opening
            if (t != turn || s != scene || player != null) return;
            final ClipFile e = new ClipFile(file(c.clip), c.clip.video);
            if (e.complete()) return;
            if (ahead != null) ahead.stop();
            early = e;
            streamer.execute(() -> e.fetch(HEAD));
        }, Math.min(delay, 400));
        ui.postDelayed(() -> {
            if (t != turn || s != scene) return;
            if (c.clip != null) {
                into(f);
                // On a slow line the first attempt leaves its download behind, so a second one gets further.
                final Runnable again = () -> { release(); start(YOUTUBE, c.clip, () -> over(i, 1500), () -> over(i, GLIDE)); };
                start(YOUTUBE, c.clip, () -> over(i, 1500), again);
                return;
            }
            io.execute(() -> {
                if (t != turn || s != scene) return;
                if (!saved(c.film)) netflix.detail(c.film); // its name and a link that still works
                final Clip k = !c.film.video.isEmpty() && (Netflix.fresh(c.film) || saved(c.film)) ? clip(c.film) : null;
                ui.post(() -> {
                    if (t != turn || s != scene) return;
                    c.title = c.film.name;
                    f.setContentDescription(c.title);
                    caption.setText(c.title);
                    if (k == null) { over(i, GLIDE); return; }
                    into(f);
                    start(Netflix.APP, k, () -> over(i, 1500), () -> over(i, GLIDE));
                });
            });
        }, delay);
    }

    /** A card's trailer has ended, or it has none: its picture returns, and an unattended row moves on. */
    private void over(int i, long delay) {
        release();
        if (buttons.hasFocus()) toCard();
        buttons();
        final int t = turn, s = scene;
        ui.postDelayed(() -> {
            if (t != turn || s != scene || hasFocus() || player != null) return;
            at = i + 1 >= cards.size() - (ring ? 0 : 1) ? 0 : i + 1;
            under(0);
            move(at, 600);
            caption.setText(cards.get(at).getContentDescription());
            stage(at, DWELL);
        }, delay);
    }

    /** Puts the film's screen in a card, above its picture. */
    private void into(Squircle.Frame f) {
        if (screen.getParent() != f) {
            if (screen.getParent() != null) ((ViewGroup) screen.getParent()).removeView(screen);
            f.addView(screen, f == trailer ? 0 : 1, new LayoutParams(-1, -1));
        }
        f.video = true;
        f.invalidate();
    }

    private void hold(boolean on) {
        if (held == on) return;
        held = on;
        if (!on) begin();
        else if (player != null && prepared && player.isPlaying()) player.pause();
    }

    // ---- lifecycle ----

    void configure(boolean on, boolean withSound) {
        enabled = on;
        sound = withSound;
        mute.setOff(!sound);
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
        wanted = null;
        ui.removeCallbacksAndMessages(null);
        if (running && !asleep) ui.postDelayed(idle, IDLE);
        // Passing over an app keeps its film, which is saved and ready; watching for a while moves on.
        if (clip != null && shownAt > 0 && System.currentTimeMillis() - shownAt > 8000) bump(clipPkg);
        shownAt = 0;
        clip = null;
        release();
        if (!buttons.hasFocus()) buttons();
    }

    // ---- building the shelf ----

    private void show(String pkg, Row row) {
        final int t = turn;
        List<Clip> clips = clipCache.get(pkg);
        reel = !row.cards.isEmpty() && row.cards.stream().anyMatch(Card::plays);
        shown = row;
        staged = -1;
        held = false;
        boolean film = STUDIOS.containsKey(pkg) && (clips == null || !clips.isEmpty());
        if (row.cards.isEmpty() && !film) { fade(false); return; }
        full = pkg.equals(APPLE);
        for (View v : cards) if (v != trailer) rail.removeView(v);
        cards.clear();
        rail.animate().cancel();
        rail.setTranslationX(0);
        spot = 0;
        trailer.setTranslationX(0);
        deck = new ArrayList<>(row.cards);
        // Two cards and the edges of two more are in view, and fast keys need some to spare.
        while (!film && row.cards.size() > 2 && deck.size() < 8) deck.addAll(row.cards);
        ring = !full && deck.size() + (film ? 1 : 0) > 4;
        caption.setText("");
        under(0);
        heading.setText(full ? "" : row.heading);
        if (trailer.getParent() == null && film) rail.addView(trailer);
        if (trailer.getParent() != null && !film) rail.removeView(trailer);
        if (film) {
            into(trailer);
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
            for (Card c : deck) {
                Squircle.Frame v = card(getContext());
                v.setContentDescription(c.label());
                v.setOnClickListener(x -> { if (c.seen != null) watch(c, v); else launch(c.open); });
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
                        if (v.video && player != null) { pic.setImageBitmap(got); return; } // its film is showing
                        pic.setAlpha(0f);
                        pic.setImageBitmap(got);
                        pic.animate().alpha(1).setDuration(250).start();
                    });
                });
            }
            fade(true);
            at = 0;
            if (reel) {
                caption.setText(row.cards.get(0).label());
                stage(0, DWELL);
            } else glide(0);
            if (ring) move(0, 0); // the last card waits at the left
        } else fade(false); // a full-screen film fades in with its first frame
        if (buttons.hasFocus()) toCard(); // woken up with a button selected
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
        if (early != null) early.stop();
        early = null;
        screen.animate().cancel();
        screen.setAlpha(0);
        prepared = false;
        if (screen.getParent() != trailer && screen.getParent() != null) { // the card shows its picture again
            Squircle.Frame f = (Squircle.Frame) screen.getParent();
            f.video = false;
            f.getChildAt(0).animate().cancel();
            f.getChildAt(0).setAlpha(1);
            f.invalidate();
        }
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
        if (player != null && prepared && !held && !paused && surface != null && !player.isPlaying()) player.start();
    }

    private void play(String pkg, List<Clip> clips) {
        release();
        start(pkg, clips.get(next.getOrDefault(pkg, 0) % clips.size()),
                () -> { bump(pkg); play(pkg, clips); }, () -> another(pkg, clips));
    }

    private void start(String pkg, Clip c, Runnable ended, Runnable failed) {
        clip = c;
        clipPkg = pkg;
        paused = false;
        pause.setOff(false);
        shownAt = 0;
        final MediaPlayer p = new MediaPlayer();
        player = p;
        final long t0 = System.currentTimeMillis();
        try {
            final ClipFile f = c.local() ? null : new ClipFile(file(c), c.video);
            stream = f;
            ClipFile other = ahead;
            if (other != null && f != null && !f.complete()) other.stop(); // take over its download, or its share of the line
            if (early != null) early.stop();
            early = null;
            if (f != null) {
                file(c).setLastModified(System.currentTimeMillis()); // recently used clips are kept longest
                streamer.execute(() -> { f.fetch(Long.MAX_VALUE); ui.post(() -> { if (stream == f) preload(0); }); });
                p.setDataSource(f);
            } else p.setDataSource(c.video);
            if (surface != null) p.setSurface(surface);
            p.setVolume(sound ? 1 : 0, sound ? 1 : 0);
            p.setOnPreparedListener(x -> { if (p == player) { prepared = true; begin(); } });
            p.setOnVideoSizeChangedListener((x, w, h) -> { if (p == player) fit(w, h); });
            p.setOnInfoListener((x, what, extra) -> {
                if (p == player && what == MediaPlayer.MEDIA_INFO_VIDEO_RENDERING_START) {
                    failures = 0;
                    shownAt = System.currentTimeMillis();
                    Log.i("TvHero", (c.local() ? "preview" : c.title) + " first frame " + (shownAt - t0));
                    ui.removeCallbacksAndMessages(p);
                    preload(0);
                    name.setText(c.title);
                    screen.animate().alpha(1).setDuration(300).start();
                    if (reel) ((ViewGroup) screen.getParent()).getChildAt(0).animate().alpha(0).setDuration(300).start();
                    if (full) { fade(true); mirror(p); }
                    buttons();
                    limit(p, ended);
                }
                return false;
            });
            p.setOnCompletionListener(x -> { if (p == player) ended.run(); });
            p.setOnErrorListener((x, what, extra) -> {
                Log.w("TvHero", "cannot play " + (c.local() ? "preview" : c.title) + " " + what + "/" + extra);
                if (p == player) failed.run();
                return true;
            });
            p.prepareAsync();
            ui.postAtTime(new Runnable() {
                @Override public void run() {
                    if (p != player) return;
                    if (held || paused) ui.postAtTime(this, p, SystemClock.uptimeMillis() + PATIENCE); // not its fault
                    else failed.run();
                }
            }, p, SystemClock.uptimeMillis() + PATIENCE);
        } catch (IOException | RuntimeException e) {
            Log.w("TvHero", "cannot open " + (c.local() ? "preview" : c.title), e);
            release();
        }
    }

    private void another(String pkg, List<Clip> clips) {
        bump(pkg);
        if (++failures < 4) play(pkg, clips);
        else if (full) quiet();
        else {
            release();
            if (buttons.hasFocus()) toCard();
            buttons();
        }
    }

    /** A preview lasts half a minute, not counting pauses, and then fades out. */
    private void limit(MediaPlayer p, Runnable ended) {
        if (p != player) return;
        int lasts = p.getDuration(); // a shorter one fades out as well
        if (p.getCurrentPosition() < (lasts > 3000 ? Math.min(LENGTH, lasts - 900) : LENGTH)) { ui.postDelayed(() -> limit(p, ended), 250); return; }
        screen.animate().alpha(0).setDuration(700).start();
        if (reel) ((ViewGroup) screen.getParent()).getChildAt(0).animate().alpha(1).setDuration(700).start();
        hush(p, 1, ended);
    }

    private void hush(MediaPlayer p, float volume, Runnable ended) {
        if (p != player) return;
        if (volume <= 0) { ended.run(); return; }
        if (sound) p.setVolume(volume, volume);
        ui.postDelayed(() -> hush(p, volume - 0.1f, ended), 70);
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
        return new File(store, Integer.toHexString(c.video.split("\\?")[0].hashCode()) + ".m4v");
    }

    /** Saves the opening of the next film for every app, one at a time, only while the home screen is showing. */
    private void preload(long delay) {
        if (!enabled || !loading.compareAndSet(false, true)) return;
        loader.execute(() -> {
            try {
                Thread.sleep(delay); // let the clip on screen have the connection first
                for (String pkg : CHANNELS.keySet()) {
                    if (pkg.equals(Netflix.APP) && netflix.titles().isEmpty()) continue; // its turn comes below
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
                        yieldLine();
                        ClipFile f = new ClipFile(file(c), c.video);
                        ahead = f;
                        f.fetch(HEAD);
                    }
                    if (!running) return;
                }
                Row tube = rowCache.get(YOUTUBE);
                if (tube != null) for (int i = 0; i < tube.cards.size(); i++) {
                    Clip c = tube.cards.get(i).clip;
                    if (!running) break;
                    if (c == null || c.local()) continue;
                    yieldLine();
                    ClipFile f = new ClipFile(file(c), c.video);
                    ahead = f;
                    f.fetch(HEAD);
                }
                if (!running) return;
                netflix.refresh();
                List<Netflix.Title> films = new ArrayList<>();
                Row r = rowCache.get(Netflix.APP);
                if (r != null) for (Card c : r.cards) if (c.film != null) films.add(c.film); // on screen first
                films.addAll(netflix.titles());
                for (Netflix.Title n : films) {
                    if (!running) return;
                    if (!saved(n)) netflix.detail(n); // its name and a link that still works
                    if (!running || n.video.isEmpty() || !Netflix.fresh(n)) continue;
                    ClipFile f = new ClipFile(file(clip(n)), n.video);
                    ahead = f;
                    f.fetch(Long.MAX_VALUE); // short and small; keeping them whole outlives the links
                }
                trim();
            } catch (InterruptedException ignored) {
            } finally {
                loading.set(false);
            }
        });
    }

    /** Waits while the film at hand is still on its way to the screen. */
    private void yieldLine() throws InterruptedException {
        for (int i = 0; i < 80 && running && player != null && shownAt == 0; i++) Thread.sleep(250);
    }

    private void trim() {
        File[] all = store.listFiles();
        if (all == null) return;
        Arrays.sort(all, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
        long sum = 0;
        for (File f : all) if ((sum += f.length()) > CACHE) f.delete();
    }

    // ---- content ----

    private static Clip clip(Netflix.Title n) {
        Clip c = new Clip();
        c.title = n.name;
        c.video = n.video;
        c.open = n.open();
        return c;
    }

    private boolean saved(Netflix.Title n) {
        return !n.video.isEmpty() && new ClipFile(file(clip(n)), n.video).complete();
    }

    /** As many as fit in a row, starting further along each time. */
    private <T> List<T> some(String pkg, List<T> all) {
        int from = first.merge(pkg, 3, Integer::sum) - 3;
        List<T> out = new ArrayList<>();
        for (int i = 0; i < Math.min(MAX_CARDS, all.size()); i++) out.add(all.get((from + i) % all.size()));
        return out;
    }

    /** The cards for one app, best source first. */
    private Row row(String pkg) {
        Row r = new Row();
        if (pkg.equals(Netflix.APP)) {
            if (netflix.titles().isEmpty()) netflix.refresh();
            List<Netflix.Title> all = netflix.titles();
            if (!all.isEmpty()) {
                r.heading = "本周热门";
                r.published = true; // other cards come first each time the home screen returns
                for (Netflix.Title n : some(pkg, all)) {
                    Card c = new Card();
                    c.title = n.name;
                    c.image = n.image;
                    c.open = n.open();
                    c.film = n;
                    r.cards.add(c);
                }
                rowCache.put(pkg, r);
                return r;
            }
        }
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
                if (pkg.equals(Iqiyi.APP)) {
                    r.heading = "正在热播";
                    if (chinese.isEmpty() || System.currentTimeMillis() - chineseAt > ROW_FRESH) {
                        List<Card> l = new ArrayList<>();
                        for (Iqiyi.Title x : Iqiyi.popular()) {
                            Card c = new Card();
                            c.title = x.line.isEmpty() ? x.name : x.name + "  ·  " + x.line;
                            c.image = x.image;
                            c.open = x.open;
                            l.add(c);
                        }
                        chinese = l;
                        chineseAt = System.currentTimeMillis();
                    }
                    r.cards.addAll(some(pkg, chinese));
                    r.published = true; // other cards come first each time the home screen returns
                } else if (pkg.equals(YOUTUBE)) {
                    for (Recs.Rec x : Recs.on(getContext()) ? Recs.list(getContext()) : new ArrayList<Recs.Rec>())
                        if (r.cards.size() < MAX_CARDS) r.cards.add(mine(x));
                    if (!r.cards.isEmpty()) r.heading = "为你推荐"; // and nothing else
                    else {
                        List<Card> films = some(pkg, premieres());
                        if (films.size() > PREMIERES) films = films.subList(0, PREMIERES);
                        if (!films.isEmpty()) r.heading = "热门预告片和视频";
                        r.cards.addAll(films);
                        if (hot.isEmpty() || System.currentTimeMillis() - hotAt > ROW_FRESH) {
                            hot = popular();
                            hotAt = System.currentTimeMillis();
                        }
                        for (Card c : some("hot", hot)) if (r.cards.size() < MAX_CARDS) r.cards.add(c);
                    }
                    r.published = true;
                }
                else for (Video v : videos(ch)) if (r.cards.size() < MAX_CARDS) r.cards.add(v.card);
            } catch (IOException e) {
                Log.w("TvHero", "videos for " + pkg + ": " + e);
                Row old = rowCache.get(pkg);
                return old != null && r.cards.isEmpty() ? old : r; // not remembered, so the next visit tries again
            }
        }
        rowCache.put(pkg, r);
        return r;
    }

    /** A video recommended to the account on this TV, with its preview if one was recorded. */
    private Card mine(Recs.Rec x) {
        Card c = new Card();
        c.title = x.title;
        c.image = x.file;
        c.seen = x;
        c.open = search(x.title + " " + x.channel);
        Bitmap words = x.words().exists() ? BitmapFactory.decodeFile(x.words().getPath()) : null;
        if (words != null) {
            android.graphics.drawable.Drawable d = new android.graphics.drawable.BitmapDrawable(getResources(), words);
            d.setBounds(0, 0, px(words.getWidth() * 0.9f), px(words.getHeight() * 0.9f));
            android.text.SpannableString t = new android.text.SpannableString(x.title);
            t.setSpan(new android.text.style.ImageSpan(d, android.text.style.ImageSpan.ALIGN_BOTTOM), 0, t.length(), 0);
            c.label = t;
        }
        if (x.clip().exists()) {
            c.clip = new Clip();
            c.clip.title = x.title;
            c.clip.video = x.clip().getPath();
            c.clip.open = c.open;
        }
        return c;
    }

    private static final Intent TUBE_HOME = new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/tv?c=FEwhat_to_watch")).setPackage(YOUTUBE);

    /**
     * YouTube puts a video on top of whatever page it was left at, so Back would lead to some old search. It is sent
     * to its home page first, and Back leads there.
     */
    private void launch(Intent i) {
        if (!YOUTUBE.equals(i.getPackage())) { host.open(i); return; }
        host.watch(() -> {
            host.open(new Intent(TUBE_HOME));
            new Handler(Looper.getMainLooper()).postDelayed(() -> host.open(i), 900); // not "ui", which is emptied on leaving
        });
    }

    private Card wanted; // being looked up

    /** Plays a recommendation in YouTube. If its address cannot be found in time, YouTube searches for it. */
    private void watch(Card c, View v) {
        if (wanted == c) return;
        if (!c.seen.video.isEmpty()) { launch(video(c.seen.video)); return; }
        wanted = c;
        final int t = turn;
        final Toast note = Toast.makeText(getContext(), "正在打开…", Toast.LENGTH_SHORT);
        note.show();
        final Intent[] to = {c.open};
        final Runnable go = () -> {
            if (wanted != c) return;
            wanted = null;
            note.cancel();
            if (t == turn && running && v.hasFocus()) launch(to[0]); // unless something else was chosen meanwhile
        };
        ui.postDelayed(go, PATIENCE);
        io.execute(() -> {
            String id = Find.id(c.seen);
            if (id != null) {
                c.seen.video = id;
                Recs.know(getContext(), c.seen.title, id);
                to[0] = video(id);
            }
            post(go);
        });
    }

    private static Intent video(String id) {
        return new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=" + id)).setPackage(YOUTUBE);
    }

    /** A preview was saved just after the row was put together. */
    void recorded() {
        rowCache.remove(YOUTUBE);
        if (running && !hasFocus() && player == null && item != null && item.component != null
                && item.component.getPackageName().equals(YOUTUBE)) refocus();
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
            v.card.open = video(m.group(1));
            double days = (System.currentTimeMillis() - java.time.OffsetDateTime.parse(m.group(3)).toInstant().toEpochMilli()) / 86400e3;
            // Anything older than two months is no longer news, however often it was watched.
            v.pace = m.group(4) == null || days > 60 ? 0 : Long.parseLong(m.group(4)) / Math.max(1, days);
            out.add(v);
        }
        return out;
    }

    /** The two videos gaining views fastest on each popular channel: the best of every channel, then the others. */
    private static List<Card> popular() throws IOException {
        ExecutorService four = Executors.newFixedThreadPool(4);
        List<Future<List<Video>>> feeds = new ArrayList<>();
        for (String c : POPULAR) feeds.add(four.submit(() -> videos(c)));
        four.shutdown();
        List<Video> best = new ArrayList<>(), second = new ArrayList<>();
        for (Future<List<Video>> f : feeds) {
            try {
                List<Video> l = f.get();
                l.removeIf(v -> v.pace <= 0);
                l.sort((a, b) -> Double.compare(b.pace, a.pace));
                if (l.size() > 0) best.add(l.get(0));
                if (l.size() > 1) second.add(l.get(1));
            } catch (ExecutionException | InterruptedException e) {
                Log.w("TvHero", "popular videos: " + e); // the other channels still count
            }
        }
        if (best.isEmpty()) throw new IOException("no channel could be read");
        best.sort((a, b) -> Double.compare(b.pace, a.pace));
        second.sort((a, b) -> Double.compare(b.pace, a.pace));
        best.addAll(second);
        List<Card> out = new ArrayList<>();
        for (Video v : best) out.add(v.card);
        return out;
    }

    /**
     * This year's films on the Apple store's chart for Taiwan, which has Chinese titles and trailers. YouTube's own
     * address for each trailer is not known, so choosing one searches for it there.
     */
    private synchronized List<Card> premieres() {
        long now = System.currentTimeMillis();
        if (now - premieresAt < (premieres.isEmpty() ? 60_000 : FRESH)) return premieres;
        premieresAt = now;
        List<Card> out = new ArrayList<>();
        try {
            JSONArray list = new JSONObject(new String(get("https://itunes.apple.com/tw/rss/topmovies/limit=100/json"), "UTF-8"))
                    .getJSONObject("feed").getJSONArray("entry");
            for (int i = 0; i < list.length(); i++) {
                JSONObject e = list.getJSONObject(i);
                String video = video(e), date = label(e, "im:releaseDate");
                JSONArray art = e.optJSONArray("im:image");
                if (video == null || !video.startsWith("https://") || date.isEmpty() || art == null || art.length() == 0
                        || now - java.time.OffsetDateTime.parse(date).toInstant().toEpochMilli() > 300 * FRESH) continue;
                Card c = new Card();
                c.title = label(e, "im:name").trim();
                c.image = art.getJSONObject(art.length() - 1).getString("label").replaceFirst("/\\d+x\\d+bb\\.\\w+$", POSTER);
                c.open = search(c.title + " 預告");
                c.clip = new Clip();
                c.clip.title = c.title;
                c.clip.video = video;
                c.clip.open = c.open;
                if (c.image.endsWith(POSTER)) out.add(c);
            }
        } catch (IOException | JSONException | java.time.DateTimeException e) {
            Log.w("TvHero", "premieres: " + e);
        }
        if (!out.isEmpty()) premieres = out;
        return premieres;
    }

    private static Intent search(String words) {
        return new Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=" + Uri.encode(words))).setPackage(YOUTUBE);
    }

    private static final String POSTER = "/600x900bb.jpg";

    /** An upright poster, whole, on a wide card filled with its own soft colours. */
    private static Bitmap wide(Bitmap p) {
        int w = p.getWidth(), h = p.getHeight(), W = h * 16 / 9, band = Math.min(h, w * 9 / 16);
        Bitmap out = Bitmap.createBitmap(W, h, Bitmap.Config.RGB_565);
        Canvas c = new Canvas(out);
        Paint paint = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        c.drawBitmap(Glass.soften(Bitmap.createBitmap(p, 0, (h - band) / 3, w, band)), null, new Rect(0, 0, W, h), paint);
        c.drawColor(0x40000000);
        c.drawBitmap(p, (W - w) / 2f, 0, paint);
        return out;
    }

    /** The trailer of a film on an iTunes chart, or null. */
    private static String video(JSONObject e) throws JSONException {
        String v = null;
        JSONArray links = e.optJSONArray("link");
        for (int k = 0; links != null && k < links.length(); k++) {
            JSONObject a = links.getJSONObject(k).getJSONObject("attributes");
            if (a.optString("type").startsWith("video")) v = a.optString("href");
        }
        return v;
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
            if (p != null && url.endsWith(POSTER)) p = wide(p);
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
                c.video = video(e);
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
        if (url.startsWith("/")) return java.nio.file.Files.readAllBytes(new File(url).toPath());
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
