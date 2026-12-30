package com.home.tvlauncher;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import java.io.IOException;
import java.io.InputStream;

/** Produces 16:9 tile artwork for every item. */
final class Art {
    /** Drawn at double size and halved, which keeps thin strokes crisp and edges smooth. */
    static Bitmap make(Context c, Item it, int w, int h, float radius, boolean lit) {
        Bitmap big = draw(c, it, w * 2, h * 2);
        Bitmap flat = Bitmap.createScaledBitmap(big, w, h, true);
        big.recycle();
        // The corners are cut here once, so that moving an icon is only moving a picture.
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Path shape = Squircle.path(0, 0, w, h, radius);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setShader(new BitmapShader(flat, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
        cv.drawPath(shape, p);
        if (lit) { // a light from the top left on the selected icon
            p.setShader(new LinearGradient(0, 0, w * 0.35f, h, 0x4DFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
            cv.drawPath(shape, p);
        }
        flat.recycle();
        return ready(out);
    }

    /** Hands a picture to the graphics chip now, in the background, rather than in the middle of an animation. */
    static Bitmap ready(Bitmap b) {
        Bitmap h = b.copy(Bitmap.Config.HARDWARE, false);
        return h != null ? h : b;
    }

    /** The app's own tvOS icon, bundled at 960 x 576; the banners inside Android apps are only 320 x 180. */
    private static boolean official(Context c, Canvas cv, String pkg, int w, int h) {
        boolean apple = pkg.equals("com.apple.atve.androidtv.appletv");
        try (InputStream in = c.getAssets().open("icons/" + (apple ? "apple-logo" : pkg) + ".png")) {
            Bitmap b = BitmapFactory.decodeStream(in);
            if (b == null) return false;
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            float s;
            if (apple) { // only its logo comes large: a white mark on black, lit onto a dark tile
                fill(cv, w, h, 0xFF333336, 0xFF060607);
                p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SCREEN));
                s = w * 0.52f / (b.getWidth() * 0.74f);
            } else {
                cv.drawColor(0xFFFFFFFF);
                s = Math.max((float) w / b.getWidth(), (float) h / b.getHeight());
            }
            float bw = b.getWidth() * s, bh = b.getHeight() * s;
            cv.drawBitmap(b, null, new RectF((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2), p);
            return true;
        } catch (IOException e) {
            return false; // no bundled icon for this app
        }
    }

    private static Bitmap draw(Context c, Item it, int w, int h) {
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        if (it.component == null) {
            builtIn(cv, it.key, w, h);
            return out;
        }
        if (official(c, cv, it.component.getPackageName(), w, h)) return out;
        PackageManager pm = c.getPackageManager();
        Drawable d = null;
        try {
            d = pm.getActivityBanner(it.component);
            if (d == null) d = pm.getApplicationBanner(it.component.getPackageName());
        } catch (Exception ignored) { }
        // Some apps ship a square "banner"; cropping it to 16:9 would cut the logo, so use the icon.
        if (d != null && d.getIntrinsicHeight() > 0
                && d.getIntrinsicWidth() < 1.4f * d.getIntrinsicHeight()) d = null;
        if (d != null) {
            cv.drawColor(0xFF1C1C1E);
            // Center-crop so odd-sized banners are never stretched.
            float iw = Math.max(1, d.getIntrinsicWidth()), ih = Math.max(1, d.getIntrinsicHeight());
            if (d.getIntrinsicWidth() <= 0) { iw = w; ih = h; }
            float s = Math.max(w / iw, h / ih);
            int dw = Math.round(iw * s), dh = Math.round(ih * s);
            d.setBounds((w - dw) / 2, (h - dh) / 2, (w - dw) / 2 + dw, (h - dh) / 2 + dh);
            d.draw(cv);
            return out;
        }
        try {
            d = pm.getActivityIcon(it.component);
        } catch (Exception e) {
            d = pm.getDefaultActivityIcon();
        }
        int s = Math.round(h * 0.62f);
        Bitmap icon = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, s, s);
        d.draw(new Canvas(icon));
        int col = average(icon);
        fill(cv, w, h, mix(col, Color.WHITE, 0.18f), mix(col, Color.BLACK, 0.45f));
        cv.drawBitmap(icon, (w - s) / 2f, (h - s) / 2f, new Paint(Paint.FILTER_BITMAP_FLAG));
        return out;
    }

    private static int average(Bitmap b) {
        long r = 0, g = 0, bl = 0, n = 0;
        int step = Math.max(1, b.getWidth() / 24);
        for (int y = 0; y < b.getHeight(); y += step)
            for (int x = 0; x < b.getWidth(); x += step) {
                int p = b.getPixel(x, y);
                if (Color.alpha(p) < 128) continue;
                // Weight saturated pixels so white logos do not wash the tile out.
                int max = Math.max(Color.red(p), Math.max(Color.green(p), Color.blue(p)));
                int min = Math.min(Color.red(p), Math.min(Color.green(p), Color.blue(p)));
                int k = 1 + (max - min);
                r += k * Color.red(p); g += k * Color.green(p); bl += k * Color.blue(p); n += k;
            }
        return n == 0 ? 0xFF48484A : Color.rgb((int) (r / n), (int) (g / n), (int) (bl / n));
    }

    private static int mix(int a, int b, float t) {
        return Color.rgb((int) (Color.red(a) * (1 - t) + Color.red(b) * t),
                (int) (Color.green(a) * (1 - t) + Color.green(b) * t),
                (int) (Color.blue(a) * (1 - t) + Color.blue(b) * t));
    }

    private static void fill(Canvas cv, int w, int h, int top, int bottom) {
        Paint p = new Paint(Paint.DITHER_FLAG);
        p.setShader(new LinearGradient(0, 0, 0, h, top, bottom, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, w, h, p);
    }

    private static void builtIn(Canvas cv, String key, int w, int h) {
        float cx = w / 2f, cy = h / 2f, u = h / 100f;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(5 * u);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        if (key.equals(Item.SETTINGS)) {
            fill(cv, w, h, 0xFF8E8E93, 0xFF48484A);
            cv.drawCircle(cx, cy, 20 * u, p);
            cv.drawCircle(cx, cy, 7 * u, p);
            p.setStrokeWidth(8 * u);
            for (int i = 0; i < 8; i++) {
                double a = Math.PI * i / 4;
                float dx = (float) Math.cos(a), dy = (float) Math.sin(a);
                cv.drawLine(cx + dx * 23 * u, cy + dy * 23 * u, cx + dx * 27 * u, cy + dy * 27 * u, p);
            }
        } else if (key.equals(Item.INPUTS)) {
            fill(cv, w, h, 0xFF3A8DFF, 0xFF1546A0);
            cv.drawRoundRect(cx - 32 * u, cy - 24 * u, cx + 32 * u, cy + 16 * u, 6 * u, 6 * u, p);
            cv.drawLine(cx - 14 * u, cy + 27 * u, cx + 14 * u, cy + 27 * u, p);
            cv.drawLine(cx - 14 * u, cy - 4 * u, cx + 12 * u, cy - 4 * u, p);
            cv.drawLine(cx + 3 * u, cy - 13 * u, cx + 12 * u, cy - 4 * u, p);
            cv.drawLine(cx + 3 * u, cy + 5 * u, cx + 12 * u, cy - 4 * u, p);
        } else {
            fill(cv, w, h, 0xFFB57BFF, 0xFF5A2CA8);
            for (int i = -1; i <= 1; i++) {
                float y = cy + i * 17 * u, k = cx + (i == 0 ? -12 : 13) * u;
                cv.drawLine(cx - 30 * u, y, cx + 30 * u, y, p);
                Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
                dot.setColor(Color.WHITE);
                cv.drawCircle(k, y, 7 * u, dot);
            }
        }
    }
}
