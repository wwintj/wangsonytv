package com.home.tvlauncher;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.*;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.media.tv.TvContract;
import android.media.tv.TvInputInfo;
import android.media.tv.TvInputManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.SpannableStringBuilder;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.widget.*;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class HomeActivity extends Activity {
    private static final int COLS = 6;
    /** Video apps that go first until the user arranges things. */
    private static final String[] FIRST = {"com.ktcp", "com.tencent", "com.gitv", "com.qiyi", "com.youku",
            "com.cibn", "com.xiaodianshi", "tv.danmaku", "com.hunantv", "com.netflix", "com.google.android.youtube"};

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<Item> visible = new ArrayList<>();
    private final Map<String, Item> all = new HashMap<>();
    private final Map<String, TileView> tiles = new HashMap<>();
    private SharedPreferences prefs;
    private Wallpaper wallpaper;
    private View scrim;
    private TextClock clockBox;
    private Hero hero;
    private boolean safe, uhd;
    private FrameLayout root;
    private Crisp crisp;
    private Glass dock, pill;
    private Scroller scroll;
    private LinearLayout column;
    private float u;
    private int artW, artH, screenH;
    private TileView moving;
    private int loadId;

    private final BroadcastReceiver packages = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            ui.removeCallbacks(reload);
            ui.postDelayed(reload, 600);
        }
    };
    private final Runnable reload = this::load;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("home", MODE_PRIVATE);
        Point size = new Point();
        getWindowManager().getDefaultDisplay().getRealSize(size);
        u = size.x / 1920f;
        screenH = size.y;
        artW = px(246);
        artH = px(148);

        FrameLayout root = new FrameLayout(this);
        wallpaper = new Wallpaper(this);
        wallpaper.setTheme(prefs.getInt("theme", 0));
        root.addView(wallpaper, match());
        scrim = new View(this);
        scrim.setBackgroundColor(0xFF000000);
        scrim.setAlpha(0);
        root.addView(scrim, match());
        hero = new Hero(this, u, new Hero.Host() {
            @Override public void open(Intent i) { start(i); }
            @Override public void watch(Runnable open) {
                if (Recs.on(HomeActivity.this)) HomeActivity.this.watch(true, open);
                else open.run();
            }
            @Override public void openApp(Item i) { HomeActivity.this.open(i); }
            @Override public void sound(boolean on) { prefs.edit().putBoolean("sound", on).apply(); }
            @Override public void behind(Bitmap b) {
                if (dock != null) dock.behind(b);
                if (pill != null) pill.behind(b);
            }
        });
        Recs.changed = hero::recorded;
        clockBox = clock();
        // A home screen must always start: after three failed starts in a row, run without previews.
        int starts = prefs.getInt("starts", 0) + 1;
        prefs.edit().putInt("starts", starts).commit();
        ui.postDelayed(() -> prefs.edit().putInt("starts", 0).apply(), 15000);
        safe = starts > 3;
        hero.configure(!safe && prefs.getBoolean("preview", true), prefs.getBoolean("sound", true));
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(-2, px(56), Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        cp.topMargin = px(36);

        column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setClipChildren(false);
        column.setClipToPadding(false);
        scroll = new Scroller(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipChildren(false);
        scroll.setFocusable(false);
        scroll.addView(column, new FrameLayout.LayoutParams(-1, -2));
        root.addView(scroll, match());
        root.addView(hero, 2, match()); // above the wallpaper, below the icons
        root.addView(clockBox, cp);
        this.root = root;
        uhd = !safe && Crisp.supported();
        setContentView(root);

        IntentFilter f = new IntentFilter(Intent.ACTION_PACKAGE_ADDED);
        f.addAction(Intent.ACTION_PACKAGE_REMOVED);
        f.addAction(Intent.ACTION_PACKAGE_CHANGED);
        f.addDataScheme("package");
        registerReceiver(packages, f);
        load();
    }

    /** Icons, cards and text in 4K, where the TV can show it. */
    private void sharpen(boolean on) {
        if (on == (crisp != null) || on && !uhd) return;
        if (on) root.addView(crisp = new Crisp(this, root, wallpaper, scrim), match());
        else { root.removeView(crisp); crisp = null; }
    }

    // Each time the 4K surface comes or goes the TV switches its picture mode, and when that happens several times within
    // a few seconds its graphics chip stalls and takes this app down. So the surface comes only once the home screen has
    // settled, and before it goes the ordinary views take over. It is a new one each time: a hidden one that is shown
    // again leaves its old picture on the screen.
    private final Runnable rise = () -> sharpen(prefs.getBoolean("uhd", true));

    @Override protected void onResume() {
        super.onResume();
        if (waiting == null) Recs.end();
        Weather.load(this);
        weather();
        hero.resume();
        ui.removeCallbacks(rise);
        ui.postDelayed(rise, 900);
    }

    @Override protected void onPause() {
        if (hero.hasFocus()) { // come back to the app's icon, since the cards are rebuilt
            Item i = hero.key(KeyEvent.KEYCODE_BACK);
            TileView v = i == null ? null : tiles.get(i.key);
            if (v != null) v.requestFocus();
        }
        hero.pause();
        ui.removeCallbacks(rise);
        sharpen(false); // at once: if the window stops first, the surface stays behind on the screen
        ui.removeCallbacks(weather);
        super.onPause();
    }

    @Override protected void onDestroy() {
        Recs.changed = null;
        hero.close();
        unregisterReceiver(packages);
        ui.removeCallbacksAndMessages(null);
        io.shutdownNow();
        super.onDestroy();
    }

    /** Home pressed while already here: back to the top, like tvOS. */
    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        endMove();
        focus(0);
    }

    @Override public void onBackPressed() {
        if (moving != null) endMove();
        else focus(0); // a home screen never closes
    }

    // ---- data ----

    private void load() {
        final int id = ++loadId;
        io.execute(() -> {
            LinkedHashMap<String, Item> found = new LinkedHashMap<>();
            Set<String> seen = new HashSet<>();
            query(Intent.CATEGORY_LEANBACK_LAUNCHER, true, found, seen);
            query(Intent.CATEGORY_LAUNCHER, false, found, seen);
            for (Item it : new Item[]{
                    new Item(Item.INPUTS, "信号源", null, true),
                    new Item(Item.SETTINGS, "设置", null, true),
                    new Item(Item.PREFS, "桌面选项", null, true)}) found.put(it.key, it);
            if (MIRROR.resolveActivity(getPackageManager()) != null)
                found.put(Item.MIRROR, new Item(Item.MIRROR, "屏幕镜像", null, true));
            ui.post(() -> {
                if (id != loadId) return;
                show(found);
                Set<Item> order = new LinkedHashSet<>(visible); // the dock first, as it is what is on screen
                order.addAll(found.values());
                paint(order, id);
            });
        });
    }

    /** Fills in the pictures, one after another in the background. */
    private void paint(Collection<Item> items, int id) {
        io.execute(() -> {
            int k = uhd ? 2 : 1;
            for (Item it : items) {
                if (id != loadId) return;
                try {
                    Bitmap large = Art.get(this, it, k * TileView.grown(artW), k * TileView.grown(artH), k * 1.243f * 34 * u, true);
                    it.art = Art.get(this, it, k * artW, k * artH, k * 34 * u, false);
                    it.artLarge = large;
                } catch (Throwable t) {
                    android.util.Log.w("TvHome", "No artwork for " + it.key, t);
                    continue;
                }
                ui.post(() -> {
                    TileView v = tiles.get(it.key);
                    if (id == loadId && v != null) v.setArt(it.art, it.artLarge);
                });
            }
        });
    }

    private void query(String category, boolean leanback, Map<String, Item> out, Set<String> seen) {
        PackageManager pm = getPackageManager();
        Set<String> added = new HashSet<>();
        for (ResolveInfo r : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(category), 0)) {
            ActivityInfo a = r.activityInfo;
            if (a.packageName.equals(getPackageName()) || seen.contains(a.packageName)) continue;
            ComponentName cn = new ComponentName(a.packageName, a.name);
            String key = cn.flattenToShortString();
            out.put(key, new Item(key, String.valueOf(r.loadLabel(pm)), cn, leanback));
            added.add(a.packageName);
        }
        seen.addAll(added);
    }

    private void show(Map<String, Item> found) {
        String focused = focusedKey();
        endMove();
        all.clear();
        all.putAll(found);
        tiles.clear();
        visible.clear();
        Set<String> hidden = hidden();
        List<Item> rest = new ArrayList<>(found.values());
        for (String k : prefs.getString("order", "").split("\n")) {
            Item it = found.get(k);
            if (it != null && rest.remove(it)) visible.add(it);
        }
        // New since the order was saved: it belongs beside the inputs, not at the very end.
        Item mirror = found.get(Item.MIRROR);
        int inputs = visible.indexOf(found.get(Item.INPUTS));
        if (inputs >= 0 && mirror != null && rest.remove(mirror)) visible.add(inputs + 1, mirror);
        rest.sort(Comparator.comparingInt(HomeActivity::rank).thenComparing(i -> i.label));
        visible.addAll(rest);
        // "桌面选项" can never be hidden: it is the only way to bring tiles back.
        visible.removeIf(i -> hidden.contains(i.key) && !i.key.equals(Item.PREFS));
        layout();
        int at = 0;
        for (int i = 0; i < visible.size(); i++) if (visible.get(i).key.equals(focused)) at = i;
        focus(at);
    }

    /** Sony's own Miracast receiver. It is on TVs sold in China too, only without an icon. */
    private static final Intent MIRROR = new Intent("com.sony.dtv.action.INTENT_SCREEN_MIRRORING_ACTION");

    private static int rank(Item i) {
        if (i.component != null) {
            for (int n = 0; n < FIRST.length; n++)
                if (i.component.getPackageName().startsWith(FIRST[n])) return n;
            return i.leanback ? 50 : 60;
        }
        return i.key.equals(Item.PREFS) ? 42 : i.key.equals(Item.SETTINGS) ? 41 : 40;
    }

    private Set<String> hidden() {
        return new HashSet<>(prefs.getStringSet("hidden", Collections.emptySet()));
    }

    private void saveOrder() {
        StringBuilder s = new StringBuilder();
        for (Item i : visible) s.append(i.key).append('\n');
        prefs.edit().putString("order", s.toString()).apply();
    }

    // ---- layout ----

    private void layout() {
        for (TileView v : tiles.values())
            if (v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
        column.removeAllViews();
        int labelH = px(92), gap = px(47), side = px(45);
        for (int start = 0; start < visible.size(); start += COLS) {
            LinearLayout row = new LinearLayout(this);
            row.setClipChildren(false);
            row.setClipToPadding(false);
            row.setPadding(side, start == 0 ? px(36) : 0, side, start == 0 ? px(36) : 0);
            for (int i = start; i < Math.min(start + COLS, visible.size()); i++) {
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(artW, start == 0 ? artH : artH + labelH);
                if (i > start) lp.leftMargin = gap;
                row.addView(tile(visible.get(i)), lp);
            }
            LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
            rp.leftMargin = rp.rightMargin = px(60);
            if (start == 0) { // the dock: a glass shelf near the bottom of the screen
                dock = new Glass(px(70), Math.max(1, px(2)), u * 1920, screenH);
                dock.at(px(60), px(790));
                row.setBackground(dock);
                rp.topMargin = px(790);
                rp.bottomMargin = px(92); // as between the other rows; the next one starts just off the screen
            } else {
                rp.bottomMargin = px(22);
            }
            column.addView(row, rp);
        }
        column.setPadding(0, 0, 0, px(120));
    }

    private TileView tile(Item it) {
        TileView v = tiles.get(it.key);
        if (v != null) return v;
        v = new TileView(this, it, artW, artH, u);
        if (it.art != null) v.setArt(it.art, it.artLarge);
        final TileView t = v;
        v.setOnClickListener(x -> { if (moving != null) endMove(); else open(it); });
        v.setOnLongClickListener(x -> { if (moving == null) tileMenu(t); return true; });
        v.setOnFocusChangeListener((x, on) -> { if (on) reveal(t); });
        tiles.put(it.key, v);
        return v;
    }

    private void reveal(TileView t) {
        int i = visible.indexOf(t.item);
        boolean dock = i >= 0 && i < COLS;
        // Post so freshly added rows have been measured.
        scroll.post(() -> {
            View row = (View) t.getParent();
            if (row != null) scroll.glide(dock ? 0 : row.getTop() - (screenH - artH) / 2);
        });
        t.setQuiet(dock);
        hero.left();
        hero.focus(dock && moving == null ? t.item : null);
        scrim.animate().alpha(dock ? 0 : 0.45f).setDuration(300).start();
        clockBox.animate().alpha(dock ? 1 : 0).setDuration(200).start();
    }

    private void focus(int i) {
        if (i < 0 || i >= visible.size()) return;
        TileView v = tiles.get(visible.get(i).key);
        if (v != null) v.requestFocus();
    }

    private String focusedKey() {
        View v = getCurrentFocus();
        return v instanceof TileView ? ((TileView) v).item.key : null;
    }

    // ---- keys and rearranging ----

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (down) hero.poke();
        int k = e.getKeyCode();
        if (moving != null) {
            int step = k == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1
                    : k == KeyEvent.KEYCODE_DPAD_UP ? -COLS : k == KeyEvent.KEYCODE_DPAD_DOWN ? COLS : 0;
            if (step != 0) {
                if (down) shift(step);
                return true;
            }
        } else if (hero.hasFocus()) {
            if (k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k == KeyEvent.KEYCODE_MEDIA_PLAY || k == KeyEvent.KEYCODE_MEDIA_PAUSE) {
                if (down && e.getRepeatCount() == 0) hero.toggle();
                return true;
            }
            boolean arrow = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT
                    || k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN;
            if (arrow || k == KeyEvent.KEYCODE_BACK) {
                Item back = down ? hero.key(k) : null;
                if (back != null) {
                    TileView v = tiles.get(back.key);
                    if (v != null) v.requestFocus();
                }
                return true;
            }
        } else if (k == KeyEvent.KEYCODE_DPAD_UP && getCurrentFocus() instanceof TileView
                && visible.indexOf(((TileView) getCurrentFocus()).item) < COLS) {
            if (down && e.getRepeatCount() == 0) hero.enter();
            return true;
        } else if (k == KeyEvent.KEYCODE_MENU && getCurrentFocus() instanceof TileView) {
            if (down && e.getRepeatCount() == 0) tileMenu((TileView) getCurrentFocus());
            return true;
        }
        if (moving == null && down && e.isLongPress() && (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER)
                && getCurrentFocus() instanceof TileView) {
            TileView t = (TileView) getCurrentFocus();
            t.cancelLongPress();
            t.setPressed(false); // so releasing the key does not also open the app
            tileMenu(t);
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private void shift(int step) {
        TileView t = moving;
        int from = visible.indexOf(t.item), to = from + step;
        if (step == COLS && to >= visible.size() && from / COLS < (visible.size() - 1) / COLS) to = visible.size() - 1;
        if (to < 0 || to >= visible.size()) return;
        visible.add(to, visible.remove(from));
        layout();
        t.requestFocus();
        reveal(t);
    }

    private void endMove() {
        if (moving == null) return;
        moving.setMoving(false);
        moving = null;
        saveOrder();
    }

    // ---- actions ----

    private void open(Item it) {
        if (it.key.equals(Item.SETTINGS)) start(new Intent(Settings.ACTION_SETTINGS));
        else if (it.key.equals(Item.INPUTS)) inputs();
        else if (it.key.equals(Item.MIRROR)) start(new Intent(MIRROR));
        else if (it.key.equals(Item.PREFS)) options();
        else if (!watched && it.component.getPackageName().equals(Hero.YOUTUBE) && Recs.on(this))
            watch(false, () -> { watched = true; open(it); watched = false; });
        else start(new Intent(Intent.ACTION_MAIN)
                    .addCategory(it.leanback ? Intent.CATEGORY_LEANBACK_LAUNCHER : Intent.CATEGORY_LAUNCHER)
                    .setComponent(it.component)
                    .addFlags(Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED));
    }

    private boolean watched; // the screen may already be read, or cannot be
    private Runnable waiting; // what opens YouTube, until Android's question has been answered
    private boolean after; // it opens a video

    /** Opens YouTube and lets {@link Recs} read its home page; Android asks for permission the first time. */
    private void watch(boolean later, Runnable open) {
        if (Recs.token == null) try {
            waiting = open;
            after = later;
            startActivityForResult(getSystemService(android.media.projection.MediaProjectionManager.class).createScreenCaptureIntent(), 7);
            return;
        } catch (ActivityNotFoundException e) { // this TV has no such screen
            waiting = null;
        } else Recs.begin(this, later);
        open.run();
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != 7 || waiting == null) return;
        Runnable open = waiting;
        waiting = null;
        if (result == RESULT_OK && data != null) { Recs.token = data; Recs.begin(this, after); }
        open.run();
    }

    private void start(Intent i) {
        try {
            startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, "无法打开", Toast.LENGTH_SHORT).show();
        }
    }

    private void inputs() {
        Panel p = new Panel("信号源");
        TvInputManager m = (TvInputManager) getSystemService(TV_INPUT_SERVICE);
        TreeMap<String, String> ports = new TreeMap<>(); // sorted by name: HDMI 1, 2, 3...
        if (m != null) for (TvInputInfo in : m.getTvInputList()) {
            // Entries with a parent are CEC devices behind a port that is already listed.
            if (!in.isPassthroughInput() || in.getParentId() != null || in.isHidden(this)) continue;
            CharSequence name = in.loadCustomLabel(this);
            if (name == null || name.length() == 0) name = in.loadLabel(this);
            ports.put(String.valueOf(name), in.getId());
        }
        for (Map.Entry<String, String> port : ports.entrySet())
            p.add(port.getKey(), () -> start(new Intent(Intent.ACTION_VIEW,
                    TvContract.buildChannelUriForPassthroughInput(port.getValue()))));
        p.add("电视频道", () -> start(new Intent(Intent.ACTION_VIEW, TvContract.Channels.CONTENT_URI)));
        p.show();
    }

    private void tileMenu(TileView t) {
        Item it = t.item;
        Panel p = new Panel(it.label);
        p.add("打开", () -> open(it));
        // Sony refuses to let a home screen end other apps itself ("Invalid packageName"), so this goes to the system's page.
        if (it.component != null) p.add("关闭应用", () -> {
            start(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + it.component.getPackageName())));
            Toast.makeText(this, "选“强行停止”，再按“确定”", Toast.LENGTH_LONG).show();
        });
        p.add("移动位置", () -> {
            t.requestFocus();
            moving = t;
            t.setMoving(true);
            Toast.makeText(this, "用方向键移动，按确定键完成", Toast.LENGTH_LONG).show();
        });
        if (!it.key.equals(Item.PREFS)) p.add("从桌面隐藏", () -> {
            Set<String> h = hidden();
            h.add(it.key);
            prefs.edit().putStringSet("hidden", h).apply();
            int i = visible.indexOf(it);
            visible.remove(it);
            layout();
            focus(Math.min(i, visible.size() - 1));
        });
        if (it.component != null) {
            Uri pkg = Uri.parse("package:" + it.component.getPackageName());
            p.add("卸载", () -> start(new Intent(Intent.ACTION_DELETE, pkg)));
        }
        p.show();
    }

    private void options() {
        Panel p = new Panel("桌面选项");
        String city = city();
        p.add("天气城市：" + (city == null ? "未选择" : city), this::cities);
        for (int i = 0; i < Wallpaper.NAMES.length; i++) {
            final int n = i;
            p.add((prefs.getInt("theme", 0) == i ? "✓ " : "") + "壁纸：" + Wallpaper.NAMES[i], () -> {
                prefs.edit().putInt("theme", n).apply();
                wallpaper.setTheme(n);
            });
        }
        boolean on = prefs.getBoolean("preview", true), loud = prefs.getBoolean("sound", true);
        p.add("预告片自动播放：" + (on ? "开" : "关"), () -> {
            prefs.edit().putBoolean("preview", !on).apply();
            hero.configure(!on, loud);
        });
        if (on) p.add("预告片声音：" + (loud ? "开" : "关"), () -> {
            prefs.edit().putBoolean("sound", !loud).apply();
            hero.configure(true, !loud);
        });
        boolean recs = Recs.on(this);
        if (on) p.add("我的 YouTube 推荐：" + (recs ? "开" : "关"), () -> {
            prefs.edit().putBoolean(Recs.ON, !recs).apply();
            if (recs) { Recs.forget(this); hero.recorded(); return; }
            // Android has one permission for the microphone and for the sound of other apps. Only YouTube's is recorded.
            if (Recs.TAPES && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 8);
            Toast.makeText(this, "请从桌面打开 YouTube，允许截取屏幕，首页上的推荐会被记下来", Toast.LENGTH_LONG).show();
        });
        boolean wake = prefs.getBoolean(HomeApp.WAKE_HOME, true);
        p.add("开机回到桌面：" + (wake ? "开" : "关"), () -> prefs.edit().putBoolean(HomeApp.WAKE_HOME, !wake).apply());
        if (uhd) p.add("画面清晰度：" + (crisp != null ? "4K" : "普通"), () -> {
            sharpen(crisp == null);
            prefs.edit().putBoolean("uhd", crisp != null).apply();
        });
        List<Item> gone = new ArrayList<>();
        for (String k : hidden()) if (all.containsKey(k)) gone.add(all.get(k));
        if (!gone.isEmpty()) p.add("恢复隐藏的应用（" + gone.size() + "）", () -> restore(gone));
        p.add("默认桌面设置", () -> start(new Intent(Settings.ACTION_HOME_SETTINGS)));
        p.show();
    }

    private void restore(List<Item> gone) {
        Panel p = new Panel("恢复隐藏的应用");
        for (Item it : gone) p.add(it.label, () -> {
            Set<String> h = hidden();
            h.remove(it.key);
            prefs.edit().putStringSet("hidden", h).apply();
            visible.add(it);
            layout();
            saveOrder();
            focus(visible.size() - 1);
        });
        p.show();
    }

    // ---- small views ----

    private int px(float v) { return Math.round(v * u); }

    private static FrameLayout.LayoutParams match() { return new FrameLayout.LayoutParams(-1, -1); }

    /** Date, weather and time, in a glass pill at the top. */
    private TextClock clock() {
        TextClock t = new TextClock(this) {
            @Override protected void onDraw(Canvas c) { if (!Crisp.on) super.onDraw(c); }

            @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
                super.onSizeChanged(w, h, ow, oh);
                pill.at((u * 1920 - w) / 2, px(36)); // grows to both sides
            }
        };
        t.setPadding(px(30), 0, px(30), 0);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(25));
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setTextColor(0xF2FFFFFF);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        pill = new Glass(px(28), Math.max(1, px(2)), u * 1920, screenH);
        t.setBackground(pill);
        return t;
    }

    /** The place chosen for the weather; the TV's own one unless another was picked; null for none. */
    private String city() {
        String c = prefs.getString("city", Weather.own());
        if (c != null && !c.isEmpty() && !Arrays.asList(Weather.cities()).contains(c)) c = Weather.own(); // place.txt was renamed
        return c == null || c.isEmpty() ? null : c;
    }

    /** Adds a piece to the line at the top, behind a divider. */
    private SpannableStringBuilder part(SpannableStringBuilder f, String s) {
        return f.append("\uFFFC", new Divider(Math.max(1, px(2))), 0).append(s);
    }

    /** Today in the Chinese calendar, such as 丙午年冬月廿四. */
    private static String lunar() {
        android.icu.util.ChineseCalendar c = new android.icu.util.ChineseCalendar();
        int day = c.get(android.icu.util.Calendar.DAY_OF_MONTH);
        String[] tens = {"初", "十", "廿"};
        String d = day == 10 ? "初十" : day == 20 ? "二十" : day == 30 ? "三十"
                : tens[day / 10] + "一二三四五六七八九".charAt(day % 10 - 1);
        int year = c.get(android.icu.util.Calendar.YEAR) - 1; // within the cycle of sixty
        return "甲乙丙丁戊己庚辛壬癸".charAt(year % 10) + "" + "子丑寅卯辰巳午未申酉戌亥".charAt(year % 12) + "年"
                + (c.get(android.icu.util.ChineseCalendar.IS_LEAP_MONTH) == 1 ? "闰" : "")
                + "正二三四五六七八九十冬腊".charAt(c.get(android.icu.util.Calendar.MONTH)) + "月" + d;
    }

    private void tell() {
        // A reading more than two hours old says nothing about now.
        boolean fresh = Math.abs(System.currentTimeMillis() - prefs.getLong("skyAt", 0)) < 2 * 3600_000;
        SpannableStringBuilder f = new SpannableStringBuilder("yyyy年M月d日 EEE");
        part(f, "'" + lunar() + "'");
        String china = TimeZone.getDefault().hasSameRules(TimeZone.getTimeZone("Asia/Shanghai")) ? "'北京时间 '" : "";
        if (fresh && city() != null) try {
            JSONObject w = new JSONObject(prefs.getString("outside", "{}")); // see Weather.now
            int code = w.getInt("code");
            part(f, "").append("\uFFFC", new Sky(code, w.getInt("day") == 1, px(32)), 0);
            f.append(" '" + Weather.sky(code) + " " + w.getInt("now") + "°C'");
            part(f, "'最高" + w.getInt("high") + "°C 最低" + w.getInt("low") + "°C'");
            int feels = f.length();
            part(f, "'体感" + w.getInt("feels") + "°C'");
            int rest = f.length();
            part(f, "'湿度" + w.getInt("humidity") + "%'");
            part(f, "'" + w.getString("wind") + "'");
            if (w.has("air")) for (String s : w.getString("air").split("  ")) part(f, "'" + s + "'");
            // On the longest days the least important part makes room.
            CharSequence line = android.text.format.DateFormat.format(new SpannableStringBuilder(f).append("     " + china + "23:59"), new Date());
            if (android.text.Layout.getDesiredWidth(line, clockBox.getPaint()) > px(1740)) f.delete(feels, rest); // as wide as the dock
        } catch (JSONException e) {
            // Nothing read yet.
        }
        part(f, china + "H:mm");
        clockBox.setFormat12Hour(f);
        clockBox.setFormat24Hour(f);
    }

    /** Looks up the temperature every half hour, only while the home screen is showing. */
    private final Runnable weather = this::weather;

    private void weather() {
        ui.removeCallbacks(weather);
        tell();
        Calendar day = Calendar.getInstance();
        long midnight = 86_401_000 - (day.get(Calendar.HOUR_OF_DAY) * 3600 + day.get(Calendar.MINUTE) * 60 + day.get(Calendar.SECOND)) * 1000L;
        String city = city();
        if (city == null) { ui.postDelayed(weather, midnight); return; } // for the Chinese date
        long wait = !prefs.contains("outside") ? 0 : prefs.getLong("skyAt", 0) + 30 * 60_000 - System.currentTimeMillis();
        if (wait > 0 && wait <= 30 * 60_000) { ui.postDelayed(weather, Math.min(wait, midnight)); return; }
        ui.postDelayed(weather, 5 * 60_000); // if this attempt fails
        io.execute(() -> {
            try {
                String now = Weather.now(city).toString();
                ui.post(() -> {
                    if (!city.equals(city())) return;
                    prefs.edit().remove("sky").putString("outside", now).putLong("skyAt", System.currentTimeMillis()).apply();
                    tell();
                });
            } catch (Exception e) {
                android.util.Log.w("TvHome", "No temperature: " + e);
            }
        });
    }

    private void cities() {
        Panel p = new Panel("天气城市");
        String now = city();
        for (String c : Weather.cities()) p.add((c.equals(now) ? "✓ " : "") + c, () -> {
            prefs.edit().putString("city", c).remove("skyAt").apply();
            weather();
        });
        if (now != null) p.add("不显示温度", () -> {
            prefs.edit().putString("city", "").remove("skyAt").apply();
            weather();
        });
        p.show();
    }

    /** ScrollView whose position is driven only by {@link #glide}. */
    private static final class Scroller extends ScrollView {
        private ValueAnimator anim;

        Scroller(Context c) { super(c); }

        void glide(int y) {
            int max = Math.max(0, getChildAt(0).getHeight() - getHeight());
            y = Math.max(0, Math.min(y, max));
            if (anim != null) anim.cancel();
            if (y == getScrollY()) return;
            anim = ValueAnimator.ofInt(getScrollY(), y);
            anim.setDuration(320);
            anim.setInterpolator(new DecelerateInterpolator(1.8f));
            anim.addUpdateListener(a -> scrollTo(0, (int) a.getAnimatedValue()));
            anim.start();
        }

        @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect r) { return 0; }

        @Override public boolean requestChildRectangleOnScreen(View c, Rect r, boolean now) { return false; }

        // Leave arrow keys to normal focus search instead of ScrollView's own paging.
        @Override public boolean executeKeyEvent(KeyEvent e) { return false; }
    }

    /** Centered translucent list used for every menu. */
    private final class Panel {
        private final Dialog d = new Dialog(HomeActivity.this, R.style.Panel);
        private final LinearLayout list = new LinearLayout(HomeActivity.this);
        private final LinearLayout box = new LinearLayout(HomeActivity.this);

        Panel(String title) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(0xF02C2C2E);
            bg.setCornerRadius(px(36));
            box.setOrientation(LinearLayout.VERTICAL);
            box.setBackground(bg);
            box.setPadding(px(36), px(36), px(36), px(36));
            TextView t = label(title, 34);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, 0, 0, px(24));
            box.addView(t, new LinearLayout.LayoutParams(-1, -2));
            list.setOrientation(LinearLayout.VERTICAL);
        }

        void add(String text, Runnable action) {
            TextView t = label(text, 29);
            t.setGravity(Gravity.CENTER);
            t.setFocusable(true);
            t.setClickable(true);
            GradientDrawable bg = new GradientDrawable();
            bg.setCornerRadius(px(18));
            bg.setColor(0x1FFFFFFF);
            t.setBackground(bg);
            t.setOnFocusChangeListener((v, on) -> {
                bg.setColor(on ? 0xFFFFFFFF : 0x1FFFFFFF);
                t.setTextColor(on ? 0xFF000000 : 0xFFFFFFFF);
            });
            t.setOnClickListener(v -> { d.dismiss(); action.run(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, px(76));
            lp.bottomMargin = px(12);
            list.addView(t, lp);
        }

        void show() {
            ScrollView s = new ScrollView(HomeActivity.this);
            s.setVerticalScrollBarEnabled(false);
            s.setFocusable(false);
            s.addView(list);
            int h = Math.min(list.getChildCount() * px(88), px(720));
            box.addView(s, new LinearLayout.LayoutParams(-1, h));
            d.setContentView(box, new ViewGroup.LayoutParams(px(640), -2));
            d.show();
            d.getWindow().setLayout(px(640), -2);
            if (list.getChildCount() > 0) list.getChildAt(0).requestFocus();
        }

        private TextView label(String s, float size) {
            TextView t = new TextView(HomeActivity.this);
            t.setText(s);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setTextColor(0xFFFFFFFF);
            t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, px(size));
            return t;
        }
    }
}
