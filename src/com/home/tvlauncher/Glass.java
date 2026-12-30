package com.home.tvlauncher;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/** Frosted glass: a small blurred copy of what is behind it, a light tint and a bright rim. */
final class Glass extends Drawable {
    private final Paint back = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint tint = new Paint(Paint.ANTI_ALIAS_FLAG), rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float radius, line, screenW, screenH;
    private float x, y;
    private Bitmap behind;
    private long look;
    private Path shape = new Path(), edge = new Path();

    Glass(float radius, float line, float screenW, float screenH) {
        this.radius = radius;
        this.line = line;
        this.screenW = screenW;
        this.screenH = screenH;
        tint.setColor(0x24FFFFFF);
        rim.setStyle(Paint.Style.STROKE);
        rim.setStrokeWidth(line);
    }

    /** Where this sits on the screen, so the blurred copy lines up. */
    void at(float x, float y) { this.x = x; this.y = y; }

    long look() { return look * 31 + getBounds().hashCode(); }

    void behind(Bitmap b) {
        look++;
        behind = b;
        if (b == null) back.setShader(null);
        else {
            BitmapShader s = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix m = new Matrix();
            m.setScale(screenW / b.getWidth(), screenH / b.getHeight());
            m.postTranslate(-x, -y);
            s.setLocalMatrix(m);
            back.setShader(s);
        }
        invalidateSelf();
    }

    @Override protected void onBoundsChange(Rect b) {
        float h = line / 2;
        shape = Squircle.path(b.left, b.top, b.right, b.bottom, radius);
        edge = Squircle.path(b.left + h, b.top + h, b.right - h, b.bottom - h, radius - h);
        rim.setShader(new LinearGradient(0, b.top, 0, b.bottom, new int[]{0x8CFFFFFF, 0x2EFFFFFF, 0x59FFFFFF},
                new float[]{0, 0.5f, 1}, Shader.TileMode.CLAMP));
    }

    @Override public void draw(Canvas c) { if (!Crisp.on) paint(c); }

    void paint(Canvas c) {
        if (behind != null) c.drawPath(shape, back);
        c.drawPath(shape, tint);
        c.drawPath(edge, rim);
    }

    @Override public void setAlpha(int a) { }
    @Override public void setColorFilter(ColorFilter f) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

    /** Shrinks and softens a picture; stretched back to full size it reads as a heavy blur. */
    static Bitmap soften(Bitmap src) {
        Bitmap b = Bitmap.createScaledBitmap(src, 48, 27, true).copy(Bitmap.Config.ARGB_8888, true);
        int w = b.getWidth(), h = b.getHeight();
        int[] a = new int[w * h], o = new int[w * h];
        b.getPixels(a, 0, w, 0, 0, w, h);
        for (int pass = 0; pass < 2; pass++) {
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int r = 0, g = 0, l = 0, n = 0;
                for (int j = Math.max(0, y - 1); j <= Math.min(h - 1, y + 1); j++)
                    for (int i = Math.max(0, x - 1); i <= Math.min(w - 1, x + 1); i++) {
                        int p = a[j * w + i];
                        r += p >> 16 & 255; g += p >> 8 & 255; l += p & 255; n++;
                    }
                o[y * w + x] = 0xFF000000 | r / n << 16 | g / n << 8 | l / n;
            }
            int[] t = a; a = o; o = t;
        }
        b.setPixels(a, 0, w, 0, 0, w, h);
        return b;
    }
}
