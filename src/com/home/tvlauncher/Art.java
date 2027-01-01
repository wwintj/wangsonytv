package com.home.tvlauncher;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Produces 16:9 tile artwork for every item. */
final class Art {
    private static final ExecutorService saver = Executors.newSingleThreadExecutor();

    /** The artwork as saved by an earlier start, or made now and saved. Either app's update makes it anew. */
    static Bitmap get(Context c, Item it, int w, int h, float radius, boolean lit) {
        File all = new File(c.getCacheDir(), "icons"), dir = null, f = null;
        try {
            PackageManager pm = c.getPackageManager();
            dir = new File(all, "" + pm.getPackageInfo(c.getPackageName(), 0).lastUpdateTime);
            long app = it.component == null ? 0 : pm.getPackageInfo(it.component.getPackageName(), 0).lastUpdateTime;
            f = new File(dir, Integer.toHexString(it.key.hashCode()) + "-" + app + "-" + w + "x" + h + (lit ? "l" : "") + ".png");
            Bitmap b = f.exists() ? BitmapFactory.decodeFile(f.getPath()) : null;
            if (b != null && b.getWidth() == w && b.getHeight() == h) return ready(b);
        } catch (PackageManager.NameNotFoundException ignored) { }
        Bitmap out = make(c, it, w, h, radius, lit);
        if (f != null) {
            final File to = f, own = dir;
            saver.execute(() -> {
                File[] old = all.listFiles();
                if (old != null) for (File d : old) if (!d.equals(own)) {
                    File[] in = d.listFiles();
                    if (in != null) for (File x : in) x.delete();
                    d.delete();
                }
                own.mkdirs();
                File part = new File(to.getPath() + ".part");
                try (FileOutputStream o = new FileOutputStream(part)) {
                    if (out.compress(Bitmap.CompressFormat.PNG, 100, o)) part.renameTo(to);
                } catch (IOException e) {
                    part.delete(); // made again next time
                }
            });
        }
        return ready(out);
    }

    /** Drawn at double size and halved, which keeps thin strokes crisp and edges smooth. */
    private static Bitmap make(Context c, Item it, int w, int h, float radius, boolean lit) {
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
        return out;
    }

    /** Hands a picture to the graphics chip now, in the background, rather than in the middle of an animation. */
    static Bitmap ready(Bitmap b) {
        b.prepareToDraw(); // a copy in graphics memory would do too, but Android aborts the app if the chip is slow to take it
        return b;
    }

    /** The app's own tvOS icon, bundled at 960 x 576; the banners inside Android apps are only 320 x 180. */
    private static boolean official(Context c, Canvas cv, String pkg, int w, int h) {
        boolean apple = pkg.equals("com.apple.atve.androidtv.appletv");
        try (InputStream in = c.getAssets().open("icons/" + (apple ? "apple-logo" : pkg) + ".png")) {
            Bitmap b = BitmapFactory.decodeStream(in);
            if (b == null) return false;
            if (!apple) {
                centred(cv, b, w, h);
                return true;
            }
            // Only its logo comes large: a white mark on black, lit onto a dark tile.
            fill(cv, w, h, 0xFF333336, 0xFF060607);
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            p.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SCREEN));
            float s = w * 0.52f / (b.getWidth() * 0.74f), bw = b.getWidth() * s, bh = b.getHeight() * s;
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
            ActivityInfo a = pm.getActivityInfo(it.component, 0);
            int id = a.banner != 0 ? a.banner : a.applicationInfo.banner;
            if (id != 0) d = pm.getResourcesForApplication(a.applicationInfo).getDrawableForDensity(id, 640, null); // the largest
        } catch (Exception ignored) { }
        if (Emblem.draw(c, cv, it.component.getPackageName(), d, w, h)) return out;
        // Some apps ship a square "banner"; cropping it to 16:9 would cut the logo, so use the icon.
        if (d != null && d.getIntrinsicHeight() > 0
                && d.getIntrinsicWidth() < 1.4f * d.getIntrinsicHeight()) d = null;
        if (d != null) {
            float iw = d.getIntrinsicWidth(), ih = d.getIntrinsicHeight(), s = Math.max(w / iw, h / ih);
            Bitmap b = Bitmap.createBitmap(Math.round(iw * s), Math.round(ih * s), Bitmap.Config.ARGB_8888);
            Canvas bc = new Canvas(b);
            bc.drawColor(0xFF1C1C1E);
            d.setBounds(0, 0, b.getWidth(), b.getHeight());
            d.draw(bc);
            centred(cv, b, w, h);
            return out;
        }
        int s = Math.round(h * 0.56f);
        try (InputStream in = c.getAssets().open("icons/" + it.component.getPackageName() + ".icon.png")) {
            Bitmap b = BitmapFactory.decodeStream(in); // a square icon from the App Store: the corners are ours to cut
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            BitmapShader sh = new BitmapShader(Bitmap.createScaledBitmap(b, s, s, true), Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Bitmap cut = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
            p.setShader(sh);
            new Canvas(cut).drawPath(Squircle.path(0, 0, s, s, s * 0.225f), p);
            d = new android.graphics.drawable.BitmapDrawable(c.getResources(), cut);
        } catch (IOException none) {
            try {
                ActivityInfo a = pm.getActivityInfo(it.component, 0);
                d = pm.getResourcesForApplication(a.applicationInfo).getDrawableForDensity(a.getIconResource(), 640, null);
            } catch (Exception e) {
                d = pm.getDefaultActivityIcon();
            }
        }
        Bitmap icon = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, s, s);
        d.draw(new Canvas(icon));
        int col = average(icon);
        fill(cv, w, h, mix(col, Color.WHITE, 0.18f), mix(col, Color.BLACK, 0.45f));
        // Some icons are off centre within their own square.
        Rect in = solid(icon);
        cv.drawBitmap(icon, w / 2f - in.exactCenterX(), h / 2f - in.exactCenterY(), new Paint(Paint.FILTER_BITMAP_FLAG));
        return out;
    }

    /**
     * Fills the tile with a banner so that the logo on it has equal room left and right, and above and below.
     * The background carries on past the banner's edge where the logo had to move.
     */
    private static void centred(Canvas cv, Bitmap b, int w, int h) {
        int bw = b.getWidth(), bh = b.getHeight();
        float s = Math.max((float) w / bw, (float) h / bh), cx = bw / 2f, cy = bh / 2f;
        RectF logo = logo(b);
        // A picture that reaches the edges has no logo to centre.
        if (logo != null && logo.height() * s < 0.8f * h) {
            // The outermost pixels are often tinted, which would show as a stripe once they are carried on.
            int cut = Math.min(Math.round(bw * 0.02f), (int) Math.min(Math.min(logo.left, logo.top),
                    Math.min(bw - logo.right, bh - logo.bottom)));
            b = Bitmap.createBitmap(b, cut, cut, bw - 2 * cut, bh - 2 * cut);
            cx = logo.centerX() - cut;
            cy = logo.centerY() - cut;
            s *= Math.min(1, 0.8f * w / (logo.width() * s));
        }
        Matrix m = new Matrix();
        m.setScale(s, s);
        m.postTranslate(w / 2f - cx * s, h / 2f - cy * s);
        BitmapShader sh = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        sh.setLocalMatrix(m);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        p.setShader(sh);
        cv.drawRect(0, 0, w, h, p);
    }

    /** The box around everything with a sharp outline, which a plain or shaded background has not; or null. */
    private static RectF logo(Bitmap b) {
        final int W = 320, H = Math.round(W * b.getHeight() / (float) b.getWidth()), D = 2;
        final int E = 6; // the edge itself is left out: it is often tinted
        Bitmap t = Bitmap.createScaledBitmap(b, W, H, true);
        int[] px = new int[W * H];
        t.getPixels(px, 0, W, 0, 0, W, H);
        int[] cols = new int[W], rows = new int[H];
        for (int y = 0; y < H - D; y++)
            for (int x = 0; x < W - D; x++) {
                int p = px[y * W + x];
                if (differ(p, px[y * W + x + D]) || differ(p, px[(y + D) * W + x])) { cols[x + 1]++; rows[y + 1]++; }
            }
        int l = E, r = W - 1 - E, u = E, d = H - 1 - E;
        while (l < r && cols[l] < 2) l++;
        while (r > l && cols[r] < 2) r--;
        while (u < d && rows[u] < 2) u++;
        while (d > u && rows[d] < 2) d--;
        if (l >= r || u >= d || l == E || u == E || r == W - 1 - E || d == H - 1 - E) return null;
        float k = b.getWidth() / (float) W;
        return new RectF(l * k, u * k, (r + 1) * k, (d + 1) * k);
    }

    private static boolean differ(int a, int b) {
        return Math.abs(Color.red(a) - Color.red(b)) + Math.abs(Color.green(a) - Color.green(b))
                + Math.abs(Color.blue(a) - Color.blue(b)) > 30;
    }

    /** The box around the visible part of an icon. */
    static Rect solid(Bitmap b) {
        Rect r = new Rect(b.getWidth(), b.getHeight(), 0, 0);
        for (int y = 0; y < b.getHeight(); y++)
            for (int x = 0; x < b.getWidth(); x++)
                if (Color.alpha(b.getPixel(x, y)) > 100) {
                    r.left = Math.min(r.left, x); r.right = Math.max(r.right, x + 1);
                    r.top = Math.min(r.top, y); r.bottom = Math.max(r.bottom, y + 1);
                }
        return r.left < r.right ? r : new Rect(0, 0, b.getWidth(), b.getHeight());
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
        } else if (key.equals(Item.MIRROR)) { // a phone in front of a screen
            fill(cv, w, h, 0xFF3CCB9A, 0xFF0C7358);
            Path screen = new Path(), gap = new Path();
            screen.addRoundRect(cx - 37 * u, cy - 26 * u, cx + 31 * u, cy + 18 * u, 6 * u, 6 * u, Path.Direction.CW);
            RectF phone = new RectF(cx + 13 * u, cy - 10 * u, cx + 37 * u, cy + 28 * u);
            gap.addRoundRect(phone.left - 7 * u, phone.top - 7 * u, phone.right + 7 * u, phone.bottom + 7 * u, 10 * u, 10 * u, Path.Direction.CW);
            cv.save();
            cv.clipOutPath(gap);
            cv.drawPath(screen, p);
            cv.restore();
            cv.drawRoundRect(phone, 5 * u, 5 * u, p);
            cv.drawLine(cx + 22 * u, cy + 20 * u, cx + 28 * u, cy + 20 * u, p);
        } else if (key.equals(Item.INPUTS)) {
            fill(cv, w, h, 0xFF3A8DFF, 0xFF1546A0);
            cy -= 1.5f * u; // the stand makes it reach lower than the middle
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
