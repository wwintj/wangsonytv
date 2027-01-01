package com.home.tvlauncher;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** A round button on a playing trailer: pause or mute. */
final class FilmButton extends View implements Crisp.Painted {
    private final boolean speaker;
    private boolean off; // paused, or silent
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path();

    FilmButton(Context c, boolean speaker) {
        super(c);
        this.speaker = speaker;
        setFocusable(true);
        setClickable(true);
        setDefaultFocusHighlightEnabled(false);
        setOff(false);
    }

    void setOff(boolean off) {
        this.off = off;
        setContentDescription(speaker ? off ? "打开声音" : "静音" : off ? "继续播放" : "暂停");
        invalidate();
    }

    @Override protected void onFocusChanged(boolean on, int direction, Rect from) {
        super.onFocusChanged(on, direction, from);
        animate().scaleX(on ? 1.08f : 1).scaleY(on ? 1.08f : 1).setDuration(150).start();
        invalidate();
    }

    @Override public long look() { return (off ? 1 : 0) + (isFocused() ? 2 : 0); }

    @Override protected void onDraw(Canvas c) { if (!Crisp.on) paint(c); }

    /** Drawn on a 64 x 64 grid. */
    @Override public void paint(Canvas c) {
        int save = c.save();
        c.scale(getWidth() / 64f, getHeight() / 64f);
        p.setStyle(Paint.Style.FILL);
        p.setColor(tint(isFocused() ? 0x73000000 : 0x40000000)); // a light shade, so the film shows through
        c.drawCircle(32, 32, 31, p);
        if (isFocused()) { // a thin ring marks the selected one
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2);
            p.setColor(tint(0xCCFFFFFF));
            c.drawCircle(32, 32, 31, p);
            p.setStyle(Paint.Style.FILL);
        }
        c.scale(0.82f, 0.82f, 32, 32);
        p.setColor(tint(isFocused() ? 0xF2FFFFFF : 0xB3FFFFFF));
        shape.rewind();
        if (!speaker) {
            if (off) {
                shape.moveTo(25, 19);
                shape.lineTo(47, 32);
                shape.lineTo(25, 45);
                shape.close();
                c.drawPath(shape, p);
            } else {
                c.drawRoundRect(21, 19, 28, 45, 2, 2, p);
                c.drawRoundRect(36, 19, 43, 45, 2, 2, p);
            }
        } else {
            shape.moveTo(15, 26);
            shape.lineTo(22, 26);
            shape.lineTo(32, 17);
            shape.lineTo(32, 47);
            shape.lineTo(22, 38);
            shape.lineTo(15, 38);
            shape.close();
            c.drawPath(shape, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(3.5f);
            p.setStrokeCap(Paint.Cap.ROUND);
            if (off) {
                c.drawLine(38, 27, 48, 37, p);
                c.drawLine(48, 27, 38, 37, p);
            } else {
                c.drawArc(28, 25, 42, 39, -45, 90, false, p);
                c.drawArc(24, 18, 50, 46, -45, 90, false, p);
            }
        }
        c.restoreToCount(save);
    }

    /** The 4K surface leaves fading to what it draws. */
    private static int tint(int color, float a) { return color & 0xFFFFFF | Math.round((color >>> 24) * a) << 24; }

    private int tint(int color) { return Crisp.on ? tint(color, ((View) getParent()).getAlpha()) : color; }
}
