package com.home.tvlauncher;

import android.animation.ObjectAnimator;
import android.content.Context;
import android.graphics.*;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.PathInterpolator;

/** Rounded artwork that lifts toward the viewer on focus, with its name underneath. */
final class TileView extends View implements Crisp.Painted {
    final Item item;
    private final int artW, artH;
    private final float radius;
    private final Path shape;
    private static Bitmap halo; // the same for every tile
    private final Paint picture = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF box = new RectF();
    private final int margin;
    private Bitmap art, artLarge;
    private final Paint empty = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint text = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final float lift;
    private ObjectAnimator jiggle;

    TileView(Context c, Item item, int artW, int artH, float u) {
        super(c);
        this.item = item;
        this.artW = artW;
        this.artH = artH;
        radius = 34 * u;
        shape = Squircle.path(0, 0, artW, artH, radius);
        margin = Math.round(40 * u);
        if (halo == null) halo = Squircle.halo(artW, artH, radius, margin, 0x99FFFFFF);
        lift = 8 * u;
        setFocusable(true);
        setClickable(true);
        setLongClickable(true);
        setContentDescription(item.label);
        setPivotX(artW / 2f);
        setPivotY(artH / 2f);
        empty.setColor(0x33FFFFFF);
        text.setColor(Color.WHITE);
        text.setTextSize(25 * u);
        text.setTextAlign(Paint.Align.CENTER);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setShadowLayer(6 * u, 0, u, 0x99000000);
        setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View v, Outline o) {
                o.setRoundRect(0, 0, TileView.this.artW, TileView.this.artH, radius);
            }
        });
    }

    private boolean quiet;
    private long look;

    @Override public long look() { return look * 4 + (quiet ? 2 : 0) + (isFocused() ? 1 : 0); }

    void setQuiet(boolean q) {
        if (quiet != q) { quiet = q; invalidate(); }
    }

    /** Size when selected: about 1.24 times, growing by an even number of pixels so edges stay on the pixel grid. */
    static int grown(int size) {
        return size + 2 * Math.round(size * 0.122f);
    }

    /** Two pictures, so that neither size has to be stretched on screen. */
    void setArt(Bitmap b, Bitmap large) {
        art = b;
        artLarge = large;
        look++;
        invalidate();
    }

    void setMoving(boolean on) {
        if (jiggle != null) { jiggle.cancel(); jiggle = null; setRotation(0); }
        if (on) {
            jiggle = ObjectAnimator.ofFloat(this, View.ROTATION, -1.6f, 1.6f);
            jiggle.setDuration(130);
            jiggle.setRepeatMode(ObjectAnimator.REVERSE);
            jiggle.setRepeatCount(ObjectAnimator.INFINITE);
            jiggle.start();
        }
    }

    @Override protected void onFocusChanged(boolean f, int dir, Rect prev) {
        super.onFocusChanged(f, dir, prev);
        animate().scaleX(f ? (float) grown(artW) / artW : 1).scaleY(f ? (float) grown(artH) / artH : 1).translationZ(f ? lift : 0)
                .setDuration(f ? 220 : 180)
                .setInterpolator(new PathInterpolator(0.2f, 0.9f, 0.3f, 1f)).start();
        invalidate();
    }

    @Override protected void onDraw(Canvas c) { if (!Crisp.on) paint(c); }

    @Override public void paint(Canvas c) {
        boolean f = isFocused();
        if (art == null) c.drawPath(shape, empty);
        else {
            if (f) { // light spilling out around the selected icon
                box.set(-margin, -margin, artW + margin, artH + margin);
                c.drawBitmap(halo, null, box, picture);
            }
            box.set(0, 0, artW, artH);
            c.drawBitmap(f ? artLarge : art, null, box, picture);
        }
        if (!f) return;
        if (quiet) return; // icons in the dock speak for themselves
        CharSequence s = TextUtils.ellipsize(item.label, text, artW, TextUtils.TruncateAt.END);
        c.drawText(s, 0, s.length(), artW / 2f, artH + text.getTextSize() * 1.4f, text);
    }
}
