package com.home.tvlauncher;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.util.Log;
import android.view.*;
import android.widget.ImageView;
import android.widget.TextView;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Draws the icons, cards and text in real 4K. Android on this TV lays its interface out in 1080p, but it switches
 * the whole picture to 3840 x 2160 while a surface of that size is showing. So the ordinary views keep doing
 * layout, focus and animation, and this surface on top draws them again at twice the detail. The wallpaper and
 * films stay underneath in the ordinary window.
 */
final class Crisp extends SurfaceView implements SurfaceHolder.Callback, ViewTreeObserver.OnPreDrawListener {
    /** While true the ordinary views leave their drawing to this surface. */
    static volatile boolean on;

    /** A view that can draw itself on any canvas. */
    interface Painted {
        void paint(Canvas c);
        /** Changes whenever the picture does. */
        long look();
    }

    static final class Text extends TextView {
        Text(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) { if (!on) super.onDraw(c); }
    }

    static boolean supported() {
        if (android.os.Build.VERSION.SDK_INT < 29) return false;
        try {
            Class<?> p = Class.forName("android.os.SystemProperties");
            return "3840x2160".equals(p.getMethod("get", String.class).invoke(null, "vendor.display-size"));
        } catch (Exception e) {
            return false;
        }
    }

    private final ViewGroup root;
    private final Set<View> skip;
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final ExecutorService painter = Executors.newSingleThreadExecutor();
    private final AtomicReference<RenderNode> next = new AtomicReference<>();
    private final Object gate = new Object(); // the surface may not go away in the middle of a frame
    private HardwareRenderer pen; // guarded by the gate
    private Bitmap shadow;
    private volatile boolean ready;
    private volatile int failures;
    private long last;

    Crisp(Context c, ViewGroup root, View... underneath) {
        super(c);
        this.root = root;
        skip = new HashSet<>(Arrays.asList(underneath));
        skip.add(this);
        setZOrderOnTop(true);
        setFocusable(false);
        getHolder().setFormat(PixelFormat.TRANSLUCENT);
        getHolder().setFixedSize(3840, 2160);
        getHolder().addCallback(this);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        root.getViewTreeObserver().addOnPreDrawListener(this);
    }

    @Override protected void onDetachedFromWindow() {
        root.getViewTreeObserver().removeOnPreDrawListener(this);
        use(false);
        super.onDetachedFromWindow();
        painter.shutdown();
    }

    @Override public void surfaceCreated(SurfaceHolder h) { }

    @Override public void surfaceChanged(SurfaceHolder h, int f, int w, int hh) {
        ready = w == 3840 && hh == 2160;
        last = 0;
        if (ready) render(); else use(false);
    }

    @Override public void surfaceDestroyed(SurfaceHolder h) {
        ready = false;
        next.set(null);
        // Android takes the surface back after this. A frame still being drawn on it then would take the whole app down,
        // and with it its place as the default home screen; so each frame is waited for, and this waits for the last one.
        synchronized (gate) {
            if (pen != null) pen.destroy();
            pen = null;
        }
        use(false);
    }

    @Override public boolean onPreDraw() {
        if (ready) render();
        return true;
    }

    private void use(boolean yes) {
        if (on == yes) return;
        on = yes;
        redraw(root);
    }

    private static void redraw(View v) {
        v.invalidate();
        if (v instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) v).getChildCount(); i++) redraw(((ViewGroup) v).getChildAt(i));
    }

    private void render() {
        if (root.getWidth() == 0 || failures > 2) return;
        look = 17;
        walk(null, root);
        if (look == last) return; // a playing film redraws the window, but nothing here has changed
        // Recording is quick; the drawing itself waits for the screen, so it happens off the main thread.
        RenderNode n = new RenderNode("crisp");
        n.setPosition(0, 0, 3840, 2160);
        RecordingCanvas c = n.beginRecording();
        try {
            c.drawColor(0, PorterDuff.Mode.CLEAR);
            c.scale(3840f / root.getWidth(), 2160f / root.getHeight());
            walk(c, root);
        } finally {
            n.endRecording();
        }
        last = look;
        if (next.getAndSet(n) == null) painter.execute(paint);
    }

    private final Runnable paint = () -> {
        synchronized (gate) {
            RenderNode n = next.getAndSet(null); // the newest frame; any it overtook is skipped
            if (n == null || !ready) return;
            try {
                if (pen == null) {
                    pen = new HardwareRenderer();
                    pen.setName("crisp");
                    pen.setOpaque(false);
                    pen.setSurface(getHolder().getSurface());
                }
                pen.setContentRoot(n);
                int how = pen.createRenderRequest().setVsyncTime(System.nanoTime()).setWaitForPresent(true).syncAndDraw();
                if ((how & (HardwareRenderer.SYNC_LOST_SURFACE_REWARD_IF_FOUND | HardwareRenderer.SYNC_CONTEXT_IS_STOPPED)) != 0)
                    throw new IllegalStateException("no surface " + how);
                failures = 0;
                if (!on) post(() -> { if (ready) use(true); });
            } catch (RuntimeException e) {
                Log.w("TvHome", "4K drawing failed", e);
                if (pen != null) pen.destroy();
                pen = null;
                if (++failures > 2) post(() -> use(false)); // back to ordinary drawing
            }
        }
    };

    /** A picture card: shadow when selected, grey until the picture is there. */
    private void card(Canvas c, Squircle.Frame f, int w, int h) {
        int m = Math.round(w * 0.05f);
        ImageView pic = f.getChildCount() > 0 && f.getChildAt(0) instanceof ImageView ? (ImageView) f.getChildAt(0) : null;
        Drawable d = pic == null ? null : pic.getDrawable();
        float a = d instanceof BitmapDrawable ? pic.getAlpha() : 0;
        float cover = f.video ? a : 1; // as the picture gives way to the film underneath, so must the rest
        if (f.getTranslationZ() > 0) {
            if (shadow == null) shadow = Squircle.halo(w / 4, h / 4, w * 0.048f / 4, m / 4, 0x99000000);
            fill.setAlpha(Math.min(255, Math.round(255 * fade * cover * f.getTranslationZ() / (w * 0.024f))));
            c.drawBitmap(shadow, null, new RectF(-m, -m + m / 3f, w + m, h + m + m / 3f), fill);
        }
        if (a < 1 && !f.video) {
            fill.setColor(Squircle.EMPTY);
            fill.setAlpha(Math.round(fade * Color.alpha(Squircle.EMPTY)));
            c.drawPath(f.shape(), fill);
        }
        if (a > 0) {
            BitmapShader s = new BitmapShader(((BitmapDrawable) d).getBitmap(), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            s.setLocalMatrix(pic.getImageMatrix());
            fill.setColor(0xFFFFFFFF);
            fill.setAlpha(Math.round(255 * a * fade));
            fill.setShader(s);
            c.drawPath(f.shape(), fill);
            fill.setShader(null);
        }
        fill.setColor(0xFFFFFFFF);
    }

    private long look;
    private float fade = 1;

    private void note(float f) { look = look * 31 + Float.floatToIntBits(f); }

    /** Draws a view and what is in it; without a canvas it only sums up the state, to see whether anything changed. */
    private void walk(Canvas c, View v) {
        if (v.getVisibility() != View.VISIBLE || v.getAlpha() < 0.004f || skip.contains(v)) return;
        View up = v == root ? null : (View) v.getParent();
        float x = up == null ? 0 : v.getLeft() - up.getScrollX(), y = up == null ? 0 : v.getTop() - up.getScrollY();
        int w = v.getWidth(), h = v.getHeight(), save = 0;
        float outer = fade;
        if (c != null) {
            save = c.save();
            c.translate(x, y);
            c.concat(v.getMatrix());
            // Fading is passed down to each picture and text; a layer the size of the screen would be slow.
            if (v.getBackground() instanceof Glass && v.getAlpha() < 0.996f) c.saveLayerAlpha(0, 0, w, h, Math.round(255 * v.getAlpha()));
            else fade *= v.getAlpha();
        } else {
            note(x); note(y); note(v.getTranslationX()); note(v.getTranslationY());
            note(v.getScaleX()); note(v.getScaleY()); note(v.getRotation()); note(v.getAlpha());
        }
        Drawable b = v.getBackground();
        if (b instanceof Glass) {
            if (c != null) ((Glass) b).paint(c); else look = look * 31 + ((Glass) b).look();
        }
        if (v instanceof Painted) {
            if (c == null) look = look * 31 + ((Painted) v).look();
            else if (!c.quickReject(-60, -60, w + 60, h + 60, Canvas.EdgeType.AA)) ((Painted) v).paint(c);
        } else if (v instanceof TextView) {
            text(c, (TextView) v);
        } else if (v instanceof ImageView) {
            Drawable d = ((ImageView) v).getDrawable();
            look = look * 31 + System.identityHashCode(d);
            if (c != null && d != null) {
                c.concat(((ImageView) v).getImageMatrix());
                d.draw(c);
            }
        } else if (v instanceof Squircle.Frame) {
            Squircle.Frame f = (Squircle.Frame) v;
            if (c == null) look = look * 31 + (f.video ? 1 : 0);
            if (c == null || !c.quickReject(-60, -60, w + 60, h + 60, Canvas.EdgeType.AA)) {
                if (c == null || f.video && !(f.getChildAt(0) instanceof ImageView)) children(c, f);
                else card(c, f, w, h);
            }
        } else if (v instanceof ViewGroup) children(c, (ViewGroup) v);
        if (c != null) c.restoreToCount(save);
        fade = outer;
    }

    /** The selected child is raised, so it goes over its neighbours. */
    private void children(Canvas c, ViewGroup g) {
        View raised = null;
        for (int i = 0; i < g.getChildCount(); i++) {
            View k = g.getChildAt(i);
            if (k.getTranslationZ() > 0 && (raised == null || k.getTranslationZ() > raised.getTranslationZ())) {
                if (raised != null) walk(c, raised);
                raised = k;
            } else walk(c, k);
        }
        if (raised != null) walk(c, raised);
    }

    private void text(Canvas c, TextView t) {
        if (t.getLayout() == null || t.length() == 0) return;
        look = look * 31 + t.getText().toString().hashCode();
        if (c == null) return;
        c.translate(t.getTotalPaddingLeft(), t.getTotalPaddingTop());
        int col = t.getCurrentTextColor();
        t.getPaint().setColor(col);
        t.getPaint().setAlpha(Math.round(fade * Color.alpha(col)));
        t.getLayout().draw(c);
    }
}
