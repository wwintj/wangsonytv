package com.home.tvlauncher;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.graphics.*;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.Drawable;
import java.util.HashMap;
import java.util.Map;

/**
 * Redraws tiles whose banner is only 320 to 640 pixels wide, which is blurred on a 4K screen. The picture comes from the largest
 * icon inside the app, or is drawn as shapes; the name is set in the system's font. Colours and layout stay as they were.
 */
final class Emblem {
    private static final int S = 512; // the pictures are prepared in a square of this size

    /** Package -> {how to get the picture, name, picture height and letter height as parts of the tile's}. */
    private static final Map<String, Object[]> SPECS = new HashMap<>();
    static {
        SPECS.put("com.ktcp.tvvideo", new Object[]{"play", "NewTV极光", .34f, .23f});
        SPECS.put("com.ktcp.video", new Object[]{"play", "云视听极光", .34f, .23f});
        SPECS.put("com.gitvdemo.video", new Object[]{"fruit", "奇异果TV", .37f, .24f});
        SPECS.put("com.xiaodianshi.tv.yst", new Object[]{"bili", "云视听小电视", .42f, .16f});
        SPECS.put("com.sony.dtv.osat.music", new Object[]{"round", "音乐", .5f, .175f});
        SPECS.put("com.sony.dtv.notificationcenter", new Object[]{"round", "BRAVIA 通知", .5f, .175f});
        SPECS.put("com.sony.dtv.smartmediaapp", new Object[]{"round", "媒体播放器", .5f, .175f});
        SPECS.put("com.sony.dtv.timers", new Object[]{"round", "计时器和时钟", .5f, .175f});
        SPECS.put("com.sony.dtv.ecodashboard", new Object[]{"round", "节能控制面板", .5f, .175f});
        SPECS.put("com.sony.dtv.livingfit", new Object[]{"card", "生活空间装饰", .5f, .175f});
        SPECS.put("com.hunantv.market", new Object[]{"banner", "", .5f, .1f});
        SPECS.put("com.sony.dtv.tvx", new Object[]{"tv", "电视", .5f, .175f});
        SPECS.put("com.sony.dtv.smarthelp", new Object[]{"help", "帮助", .5f, .175f});
        SPECS.put("com.sony.dtv.appassistant", new Object[]{"white", "应用助手", .46f, .24f});
        SPECS.put("com.sony.dangbeimarket", new Object[]{"bag", "应用中心", .40f, .24f});
    }

    /** @return false if this app is not one of the above, or has changed its icon beyond recognition */
    static boolean draw(Context c, Canvas cv, String pkg, Drawable banner, int w, int h) {
        Object[] spec = SPECS.get(pkg);
        if (spec == null || banner == null) return false;
        try {
            Bitmap pic = picture(c, pkg, (String) spec[0], banner);
            if (pic == null) return false;
            int ink = background(cv, banner, w, h);
            layout(cv, pic, (String) spec[1], (Float) spec[2] * h, (Float) spec[3] * h, spec[0].equals("bili"), ink, w, h);
            return true;
        } catch (PackageManager.NameNotFoundException | RuntimeException e) {
            android.util.Log.w("TvHome", "Using the banner of " + pkg + ": " + e);
            return false;
        }
    }

    /** Fills the tile with the banner's own colours, taken along its top and bottom. Returns the colour for letters on it. */
    private static int background(Canvas cv, Drawable banner, int w, int h) {
        Bitmap b = Bitmap.createBitmap(320, 180, Bitmap.Config.ARGB_8888);
        banner.setBounds(0, 0, 320, 180);
        banner.draw(new Canvas(b));
        int[] top = new int[5], low = new int[5];
        for (int i = 0; i < 5; i++) {
            top[i] = b.getPixel(8 + i * 75, 8);
            low[i] = b.getPixel(8 + i * 75, 171);
        }
        Paint p = new Paint(Paint.DITHER_FLAG);
        // Two gradients across, the lower one faded in from top to bottom.
        p.setShader(new LinearGradient(0, 0, w, 0, top, null, Shader.TileMode.CLAMP));
        cv.drawRect(0, 0, w, h, p);
        p.setShader(new ComposeShader(new LinearGradient(0, 0, w, 0, low, null, Shader.TileMode.CLAMP),
                new LinearGradient(0, 0, 0, h, 0, 0xFF000000, Shader.TileMode.CLAMP), PorterDuff.Mode.DST_IN));
        cv.drawRect(0, 0, w, h, p);
        return Color.luminance(top[0]) < .7f ? 0xFFFFFFFF : top[0] == 0xFFFFFFFF ? 0xFF000000 : 0xFF33506E;
    }

    private static void layout(Canvas cv, Bitmap pic, String name, float ph, float size, boolean stacked, int ink, int w, int h) {
        Paint t = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        t.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        t.setColor(ink);
        t.setTextSize(size);
        Rect r = new Rect();
        t.getTextBounds(name, 0, name.length(), r);
        float pw = ph * pic.getWidth() / pic.getHeight(), gap = name.isEmpty() ? 0 : stacked ? size * .55f : size * .42f;
        float all = stacked ? Math.max(pw, r.width()) : pw + gap + r.width();
        float high = stacked ? ph + gap + r.height() : Math.max(ph, r.height());
        float k = Math.min(1, .8f * w / all);
        cv.save();
        cv.translate(w / 2f, h / 2f);
        cv.scale(k, k);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        if (stacked) {
            cv.drawBitmap(Bitmap.createScaledBitmap(pic, Math.round(pw), Math.round(ph), true), -pw / 2, -high / 2, p);
            cv.drawText(name, -r.exactCenterX(), high / 2 - r.bottom, t);
        } else {
            cv.drawBitmap(Bitmap.createScaledBitmap(pic, Math.round(pw), Math.round(ph), true), -all / 2, -ph / 2, p);
            cv.drawText(name, -all / 2 + pw + gap - r.left, -r.exactCenterY(), t);
        }
        cv.restore();
    }

    private static Bitmap picture(Context c, String pkg, String kind, Drawable banner) throws PackageManager.NameNotFoundException {
        PackageManager pm = c.getPackageManager();
        ApplicationInfo a = pm.getApplicationInfo(pkg, 0);
        Bitmap out = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(out);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setColor(0xFFFFFFFF);
        if (kind.equals("bag")) {
            cv.scale(S / 250f, S / 250f);
            Path side = new Path();
            side.moveTo(149, 97); side.lineTo(191, 80); side.lineTo(191, 201); side.lineTo(149, 218); side.close();
            cv.drawPath(side, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(8);
            cv.drawPath(side, p);
            Path front = new Path();
            front.moveTo(63, 64); front.lineTo(149, 97); front.lineTo(149, 218); front.lineTo(63, 183); front.close();
            cv.drawPath(front, p);
            Path handles = new Path();
            handles.moveTo(63, 64); handles.lineTo(84, 55);
            handles.moveTo(89, 74); handles.cubicTo(89, 38, 126, 34, 127, 88);
            handles.moveTo(124, 48); handles.cubicTo(130, 26, 162, 32, 163, 76);
            handles.moveTo(163, 70); handles.lineTo(191, 80);
            cv.drawPath(handles, p);
            return crop(out);
        }
        if (kind.equals("tv") || kind.equals("help")) {
            boolean tv = kind.equals("tv");
            disc(cv, new LinearGradient(0, 0, 0, S, tv ? 0xFF4A92E8 : 0xFF85859C, tv ? 0xFF0F5CB8 : 0xFF595967, Shader.TileMode.CLAMP));
            float m = S / 2f;
            if (tv) {
                p.setColor(0x66FFFFFF);
                cv.drawRect(m - 150, m - 100, m + 150, m + 84, p);
                p.setColor(0xFFFFFFFF);
                cv.drawRect(m - 60, m + 84, m + 60, m + 106, p);
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeJoin(Paint.Join.MITER);
                p.setStrokeWidth(13);
                cv.drawRect(m - 150, m - 100, m + 150, m + 84, p);
            } else {
                p.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
                p.setTextSize(400);
                Rect r = new Rect();
                p.getTextBounds("?", 0, 1, r);
                p.setShadowLayer(12, 0, 8, 0x66000000);
                cv.drawText("?", m - r.exactCenterX(), m - r.exactCenterY(), p);
            }
            return out;
        }
        Drawable d = pm.getResourcesForApplication(a).getDrawableForDensity(a.icon, 640, null);
        if (kind.equals("round") || kind.equals("card")) {
            if (!(d instanceof AdaptiveIconDrawable)) return null;
            Bitmap flat = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
            Canvas f = new Canvas(flat);
            for (Drawable layer : new Drawable[]{((AdaptiveIconDrawable) d).getBackground(), ((AdaptiveIconDrawable) d).getForeground()}) {
                layer.setBounds(-S / 4, -S / 4, S + S / 4, S + S / 4); // layers reach a quarter past the visible part
                if (kind.equals("card") && layer == ((AdaptiveIconDrawable) d).getBackground()) f.drawColor(0xFFFCFCFC); // the tile's own colour otherwise
                else layer.draw(f);
            }
            BitmapShader sh = new BitmapShader(flat, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            if (kind.equals("card")) {
                p.setShader(sh);
                cv.drawPath(Squircle.path(0, 0, S, S, S * .225f), p);
            } else disc(cv, sh);
            return out;
        }
        if (kind.equals("banner")) { // the white lettering on it, enlarged first so that the steep ramp leaves clean edges
            Bitmap b = Bitmap.createBitmap(1728, 972, Bitmap.Config.ARGB_8888);
            banner.setBounds(0, 0, 1728, 972);
            banner.setFilterBitmap(true);
            banner.draw(new Canvas(b));
            int[] px = new int[1728 * 972];
            b.getPixels(px, 0, 1728, 0, 0, 1728, 972);
            for (int i = 0; i < px.length; i++) px[i] = ramp(px[i], 105, 165);
            b.setPixels(px, 0, 1728, 0, 0, 1728, 972);
            return crop(b);
        }
        Bitmap icon = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888);
        d.setBounds(0, 0, S, S);
        d.setFilterBitmap(true);
        d.draw(new Canvas(icon));
        int[] px = new int[S * S];
        icon.getPixels(px, 0, S, 0, 0, S, S);
        for (int i = 0; i < px.length; i++) {
            int q = px[i], y = i / S, r = Color.red(q), g = Color.green(q), b = Color.blue(q), low = Math.min(r, Math.min(g, b));
            if (kind.equals("play")) { // the coloured sign on white, without the red strip under one of them
                float in = Math.min(1, (255 - low) / 60f);
                boolean strip = pkg.equals("com.ktcp.tvvideo") && y > S * .77f;
                px[i] = strip || Color.alpha(q) < 250 || in < .1f ? 0 : 0xFF000000 | (q & 0xFFFFFF);
            } else { // a white sign on a colour; a steep ramp gives a clean edge even where the icon was enlarged
                int from = kind.equals("bili") ? 175 : 130, to = kind.equals("bili") ? 215 : 190;
                boolean words = kind.equals("fruit") && y > S * .645f;
                px[i] = words || Color.alpha(q) < 250 ? 0 : ramp(q, from, to);
            }
        }
        out.setPixels(px, 0, S, 0, 0, S, S);
        return crop(out);
    }

    /** White, as opaque as the colour is close to it: nothing at one brightness, solid from the other on. */
    private static int ramp(int q, int from, int to) {
        int low = Math.min(Color.red(q), Math.min(Color.green(q), Color.blue(q)));
        return Math.max(0, Math.min(255, (low - from) * 255 / (to - from))) << 24 | 0xFFFFFF;
    }

    private static void disc(Canvas cv, Shader s) {
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        p.setColor(0xFF000000);
        p.setShadowLayer(14, 0, 8, 0x59000000);
        cv.drawCircle(S / 2f, S / 2f, S / 2f - 22, p);
        p.clearShadowLayer();
        p.setShader(s);
        cv.drawCircle(S / 2f, S / 2f, S / 2f - 21, p);
    }

    private static Bitmap crop(Bitmap b) {
        Rect r = Art.solid(b);
        return Bitmap.createBitmap(b, r.left, r.top, r.width(), r.height());
    }
}
