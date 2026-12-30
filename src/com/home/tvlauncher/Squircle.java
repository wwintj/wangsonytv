package com.home.tvlauncher;

import android.content.Context;
import android.graphics.*;
import android.widget.FrameLayout;

/** Corners whose curve eases into the straight sides, as on Apple TV, instead of plain quarter circles. */
final class Squircle {
    /** The grey of a card whose picture has not arrived. */
    static final int EMPTY = 0x66706C78;
    /** How far along each side a corner of radius 1 reaches. */
    private static final float REACH = 1.52866f;

    static Path path(float l, float t, float r, float b, float radius) {
        Path p = new Path();
        if (radius * REACH > Math.min(r - l, b - t) / 2) { // no room to ease: a capsule
            p.addRoundRect(l, t, r, b, radius, radius, Path.Direction.CW);
            return p;
        }
        p.moveTo(l + REACH * radius, t);
        corner(p, r, t, -1, 0, 0, 1, radius);
        corner(p, r, b, 0, -1, -1, 0, radius);
        corner(p, l, b, 1, 0, 0, -1, radius);
        corner(p, l, t, 0, 1, 1, 0, radius);
        p.close();
        return p;
    }

    /** One corner at (x, y): (ax, ay) points back along the side we arrive on, (bx, by) along the one we leave by. */
    private static void corner(Path p, float x, float y, int ax, int ay, int bx, int by, float r) {
        float[][] k = {{1.52866f, 0}, {1.08849f, 0}, {0.86841f, 0}, {0.63149f, 0.07491f}, {0.37282f, 0.16906f},
                {0.16906f, 0.37282f}, {0.07491f, 0.63149f}, {0, 0.86841f}, {0, 1.08849f}, {0, 1.52866f}};
        float[] q = new float[20];
        for (int i = 0; i < 10; i++) {
            q[2 * i] = x + r * (ax * k[i][0] + bx * k[i][1]);
            q[2 * i + 1] = y + r * (ay * k[i][0] + by * k[i][1]);
        }
        p.lineTo(q[0], q[1]);
        for (int i = 2; i < 20; i += 6) p.cubicTo(q[i], q[i + 1], q[i + 2], q[i + 3], q[i + 4], q[i + 5]);
    }

    /** A soft blur around a w x h shape, drawn once at low detail: working it out for every 4K frame is too slow. */
    static Bitmap halo(int w, int h, float radius, int margin, int color) {
        Bitmap out = Bitmap.createBitmap(w + 2 * margin, h + 2 * margin, Bitmap.Config.ARGB_8888);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setMaskFilter(new BlurMaskFilter(margin * 0.45f, BlurMaskFilter.Blur.NORMAL));
        new Canvas(out).drawPath(path(margin, margin, margin + w, margin + h, radius), p);
        return out;
    }

    /** Clips everything inside it, video included, to that shape. */
    static final class Frame extends FrameLayout {
        boolean video; // holds a film, which only the ordinary window can show
        private float radius;
        private Path shape;

        Frame(Context c, float radius) {
            super(c);
            this.radius = radius;
        }

        void radius(float r) {
            radius = r;
            shape = null;
            invalidate();
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) { shape = null; }

        Path shape() {
            if (shape == null) shape = path(0, 0, getWidth(), getHeight(), radius);
            return shape;
        }

        @Override public void draw(Canvas c) {
            if (Crisp.on && !video) return;
            if (radius <= 0) { super.draw(c); return; }
            int s = c.save();
            c.clipPath(shape());
            super.draw(c);
            c.restoreToCount(s);
        }
    }
}
