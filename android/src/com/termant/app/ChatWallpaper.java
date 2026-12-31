package com.termant.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.net.Uri;
import java.io.InputStream;

/** Device-local chat wallpaper. Gallery access is only from a user-selected content URI. */
final class ChatWallpaper {
    private static final String PREFS = "termant_chat_wallpaper";
    private ChatWallpaper() { }
    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences(PREFS, Context.MODE_PRIVATE); }
    static String mode(Context c) {
        String value = prefs(c).getString("mode", "doodle");
        return "solid".equals(value) || "gallery".equals(value) ? value : "doodle";
    }
    static int dim(Context c) { return WallpaperPolicy.dim(prefs(c).getInt("dim", 0)); }
    static int solidColor(Context c) { return prefs(c).getInt("color", 0xff0b141a) | 0xff000000; }
    static String uri(Context c) { return prefs(c).getString("uri", ""); }
    static void setMode(Context c, String mode) {
        if (!"solid".equals(mode) && !"doodle".equals(mode)) return;
        prefs(c).edit().putString("mode", mode).apply();
    }
    static void setColor(Context c, int color) { prefs(c).edit().putInt("color", color | 0xff000000).putString("mode", "solid").apply(); }
    static void setDim(Context c, int value) { prefs(c).edit().putInt("dim", WallpaperPolicy.dim(value)).apply(); }
    static boolean setGallery(Context c, Uri uri) {
        if (uri == null || !"content".equals(uri.getScheme())) return false;
        prefs(c).edit().putString("uri", uri.toString()).putString("mode", "gallery").apply(); return true;
    }

    /** Decode in the background with bounded bitmap allocation; never log a gallery URI. */
    static Bitmap load(Context c, String value) {
        try {
            Uri uri = Uri.parse(value);
            if (!"content".equals(uri.getScheme())) return null;
            BitmapFactory.Options bounds = new BitmapFactory.Options(); bounds.inJustDecodeBounds = true;
            try (InputStream stream = c.getContentResolver().openInputStream(uri)) {
                if (stream == null) return null;
                BitmapFactory.decodeStream(stream, null, bounds);
            }
            int sample = WallpaperPolicy.sample(bounds.outWidth, bounds.outHeight);
            if (sample == 0) return null;
            BitmapFactory.Options opts = new BitmapFactory.Options(); opts.inSampleSize = sample;
            try (InputStream stream = c.getContentResolver().openInputStream(uri)) {
                return stream == null ? null : BitmapFactory.decodeStream(stream, null, opts);
            }
        } catch (Exception | OutOfMemoryError ignored) { return null; }
    }

    static Drawable drawable(Context c, Bitmap image) {
        String mode = mode(c);
        int color = "solid".equals(mode) ? solidColor(c) : Theme.bg();
        return new Background(color, "doodle".equals(mode), image, dim(c), c.getResources().getDisplayMetrics().density);
    }

    private static final class Background extends Drawable {
        private final int color, dim; private final boolean doodle; private final Bitmap image; private final float density;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        Background(int color, boolean doodle, Bitmap image, int dim, float density) {
            this.color = color; this.doodle = doodle; this.image = image; this.dim = dim; this.density = density;
        }
        @Override public void draw(Canvas canvas) {
            Rect b = getBounds(); canvas.drawColor(color);
            if (image != null && !image.isRecycled() && b.width() > 0 && b.height() > 0) {
                float scale = Math.max((float) b.width() / image.getWidth(), (float) b.height() / image.getHeight());
                float w = image.getWidth() * scale, h = image.getHeight() * scale;
                RectF dest = new RectF(b.exactCenterX() - w / 2, b.exactCenterY() - h / 2,
                        b.exactCenterX() + w / 2, b.exactCenterY() + h / 2);
                paint.setColor(Color.WHITE); paint.setAlpha(255); canvas.drawBitmap(image, null, dest, paint);
            } else if (doodle) {
                paint.setStyle(Paint.Style.STROKE); paint.setStrokeWidth(Math.max(1, density));
                paint.setColor(Theme.isLight() ? 0x1a30483e : 0x1a9eb7ac);
                float step = 112 * density;
                for (float y = b.top + 20 * density; y < b.bottom; y += step)
                    for (float x = b.left + 24 * density; x < b.right; x += step) {
                        canvas.drawCircle(x, y, 9 * density, paint);
                        canvas.drawRoundRect(x + 28 * density, y + 24 * density, x + 46 * density, y + 38 * density, 5 * density, 5 * density, paint);
                        canvas.drawLine(x - 12 * density, y + 53 * density, x + 6 * density, y + 53 * density, paint);
                    }
                paint.setStyle(Paint.Style.FILL);
            }
            paint.setColor(Color.BLACK); paint.setAlpha(Math.round(255 * dim / 100f)); canvas.drawRect(b, paint);
        }
        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(ColorFilter filter) { }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }
}
