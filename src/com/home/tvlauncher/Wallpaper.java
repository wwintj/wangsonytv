package com.home.tvlauncher;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Soft colour-field background, drawn in code so no image files are needed. */
final class Wallpaper extends View {
    static final String[] NAMES = {"雾蓝", "深海", "日落", "极光", "石墨"};
    // base top, base bottom, then three glow colours
    private static final int[][] C = {
            {0xFF3F6796, 0xFF33406E, 0xFF5B9CC4, 0xFF4F6FB8, 0xFF3C4A8C},
            {0xFF0B1E4B, 0xFF050A1C, 0xFF2F6BFF, 0xFF7A3CFF, 0xFF12B5CB},
            {0xFF3A1650, 0xFF14081F, 0xFFFF6B4A, 0xFFFF3D81, 0xFFFFB84D},
            {0xFF06302F, 0xFF04110F, 0xFF1FD18B, 0xFF1FA2FF, 0xFF7B5CFF},
            {0xFF2C2C2E, 0xFF0A0A0B, 0xFF636366, 0xFF48484A, 0xFF7C7C80}};
    private static final float[][] POS = {{0.22f, 0.25f, 0.50f}, {0.80f, 0.15f, 0.45f}, {0.60f, 0.85f, 0.45f}};
    private final Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private Bitmap picture; // painted once: four full-screen gradients are too much for every frame
    private int theme;

    Wallpaper(Context c) { super(c); }

    void setTheme(int t) {
        theme = Math.floorMod(t, C.length);
        build();
    }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { build(); }

    private void build() {
        int w = getWidth(), h = getHeight();
        if (w == 0 || h == 0) return;
        w /= 2;
        h /= 2;
        int[] c = C[theme];
        Paint[] layers = new Paint[4];
        for (int i = 0; i < 4; i++) layers[i] = new Paint(Paint.DITHER_FLAG);
        layers[0].setShader(new LinearGradient(0, 0, 0, h, c[0], c[1], Shader.TileMode.CLAMP));
        for (int i = 0; i < 3; i++) {
            int rgb = c[i + 2] & 0xFFFFFF;
            layers[i + 1].setShader(new RadialGradient(POS[i][0] * w, POS[i][1] * h, POS[i][2] * w,
                    new int[]{0x80000000 | rgb, 0x30000000 | rgb, rgb}, new float[]{0, 0.5f, 1}, Shader.TileMode.CLAMP));
        }
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        for (Paint p : layers) cv.drawRect(0, 0, w, h, p);
        picture = Art.ready(b);
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        if (picture != null) c.drawBitmap(picture, null, new Rect(0, 0, getWidth(), getHeight()), smooth);
    }
}
