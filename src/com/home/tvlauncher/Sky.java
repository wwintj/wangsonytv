package com.home.tvlauncher;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.text.style.ReplacementSpan;

/** A small weather icon that sits in a line of text. Drawn as shapes, so it is sharp at any resolution. */
final class Sky extends ReplacementSpan {
    private static final int SUN = 0xFFFFD60A, MOON = 0xFFFFE9A8, CLOUD = 0xFFFFFFFF, DROP = 0xFF6CC7FF;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int code;
    private final boolean day;
    private final float size;

    /** @param code WMO weather code, as Open-Meteo reports it */
    Sky(int code, boolean day, float size) {
        this.code = code;
        this.day = day;
        this.size = size;
    }

    @Override public int getSize(Paint t, CharSequence s, int a, int b, Paint.FontMetricsInt fm) {
        return Math.round(size);
    }

    @Override public void draw(Canvas c, CharSequence s, int a, int b, float x, int top, int y, int bottom, Paint t) {
        c.save();
        // Centred on the middle of the figures next to it.
        c.translate(x, y - t.getTextSize() * .36f - size / 2);
        c.scale(size / 24, size / 24); // everything below is in a box of 24 by 24
        icon(c);
        c.restore();
    }

    private void icon(Canvas c) {
        if (code <= 1) {
            light(c, 12, 12, 1);
        } else if (code == 2) {
            light(c, 16, 8.5f, .72f);
            cloud(c, -1, 3);
        } else if (code == 3) {
            cloud(c, 0, 0);
        } else if (code == 45 || code == 48) {
            cloud(c, 0, -4);
            line(c, CLOUD, 5, 18.5f, 19, 18.5f);
            line(c, CLOUD, 7.5f, 22, 16.5f, 22);
        } else if (code >= 95) {
            cloud(c, 0, -4);
            Path bolt = new Path();
            bolt.moveTo(13.5f, 13);
            bolt.lineTo(8.5f, 19);
            bolt.lineTo(11.6f, 19);
            bolt.lineTo(10.2f, 23.5f);
            bolt.lineTo(15.8f, 17);
            bolt.lineTo(12.6f, 17);
            bolt.close();
            fill(SUN);
            c.drawPath(bolt, p);
        } else if (code >= 71 && code <= 77 || code == 85 || code == 86) {
            cloud(c, 0, -4);
            fill(DROP);
            c.drawCircle(7.5f, 18.7f, 1.3f, p);
            c.drawCircle(12, 21.7f, 1.3f, p);
            c.drawCircle(16.5f, 18.7f, 1.3f, p);
        } else {
            cloud(c, 0, -4);
            for (int i = 0; i < 3; i++) line(c, DROP, 8.3f + i * 4.4f, 18.3f, 6.8f + i * 4.4f, 22);
        }
    }

    private void light(Canvas c, float x, float y, float k) {
        c.save();
        c.translate(x, y);
        c.scale(k, k);
        if (day) {
            fill(SUN);
            c.drawCircle(0, 0, 5, p);
            for (int i = 0; i < 8; i++) {
                line(c, SUN, 0, -8, 0, -10);
                c.rotate(45);
            }
        } else {
            Path moon = new Path(), bite = new Path();
            moon.addCircle(0, 0, 8.5f, Path.Direction.CW);
            bite.addCircle(4.6f, -3.6f, 7.4f, Path.Direction.CW);
            moon.op(bite, Path.Op.DIFFERENCE);
            fill(MOON);
            c.drawPath(moon, p);
        }
        c.restore();
    }

    private void cloud(Canvas c, float dx, float dy) {
        fill(CLOUD);
        c.drawCircle(11 + dx, 10.5f + dy, 5.5f, p);
        c.drawCircle(16.8f + dx, 13 + dy, 4, p);
        c.drawCircle(6.2f + dx, 13.4f + dy, 3.6f, p);
        c.drawRoundRect(new RectF(2.6f + dx, 11.5f + dy, 20.8f + dx, 17 + dy), 2.75f, 2.75f, p);
    }

    private void fill(int color) {
        p.setStyle(Paint.Style.FILL);
        p.setColor(color);
    }

    private void line(Canvas c, int color, float x0, float y0, float x1, float y1) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.8f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(color);
        c.drawLine(x0, y0, x1, y1, p);
    }
}
