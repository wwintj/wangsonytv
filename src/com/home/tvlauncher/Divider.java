package com.home.tvlauncher;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.style.ReplacementSpan;

/** A faint upright line between two pieces of a line of text, with room on either side. */
final class Divider extends ReplacementSpan {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float line;

    Divider(float line) {
        this.line = line;
        p.setColor(0x59FFFFFF);
    }

    @Override public int getSize(Paint t, CharSequence s, int a, int b, Paint.FontMetricsInt fm) {
        return Math.round(t.getTextSize() * 0.9f);
    }

    @Override public void draw(Canvas c, CharSequence s, int a, int b, float x, int top, int y, int bottom, Paint t) {
        float size = t.getTextSize(), mid = x + getSize(t, s, a, b, null) / 2f, centre = y - size * .36f;
        c.drawRect(mid - line / 2, centre - size * .4f, mid + line / 2, centre + size * .4f, p);
    }
}
