package com.keebocs.simplemessages;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * Lightweight built-in mountain/lake sunset wallpaper. It is rendered as a
 * drawable, so the chat can paint immediately without downloading or decoding
 * a large photo on the main thread. Gallery photographs remain an option.
 */
public final class ScenicLakeDrawable extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final String scene;
    private final int brightness;
    private final int softness;
    private int alpha = 255;

    public ScenicLakeDrawable(String scene, int brightness, int softness) {
        this.scene = scene == null ? "mountain" : scene;
        this.brightness = Math.max(0, Math.min(150, brightness));
        this.softness = Math.max(0, Math.min(10, softness));
    }

    private void solid(Canvas canvas, int color, float l, float t, float r, float b) {
        paint.setShader(null);
        paint.setColor(color);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawRect(l, t, r, b, paint);
    }

    private void shape(Canvas canvas, int color, float... xy) {
        if (xy.length < 6) return;
        paint.setShader(null);
        paint.setColor(color);
        paint.setStyle(Paint.Style.FILL);
        Path path = new Path();
        path.moveTo(xy[0], xy[1]);
        for (int i = 2; i < xy.length; i += 2) path.lineTo(xy[i], xy[i + 1]);
        path.close();
        canvas.drawPath(path, paint);
    }

    private void tree(Canvas canvas, float x, float y, float h, int color) {
        float w = h * .23f;
        shape(canvas, color, x, y - h, x - w, y - h * .24f,
                x - w * .54f, y - h * .25f, x - w * 1.22f, y,
                x + w * 1.22f, y, x + w * .54f, y - h * .25f,
                x + w, y - h * .24f);
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.isEmpty()) return;
        int save = canvas.save();
        canvas.translate(b.left, b.top);
        canvas.scale(b.width() / 400f, b.height() / 800f);

        int top = scene.equals("twilight") ? 0xff0c1b3f : 0xff273d69;
        int middle = scene.equals("twilight") ? 0xff774991 : 0xffcd668e;
        int horizon = scene.equals("twilight") ? 0xffd27c9b : 0xffffa67d;
        paint.setShader(new LinearGradient(0, 0, 0, 492,
                new int[]{top, middle, horizon}, new float[]{0f, .52f, 1f},
                Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, 400, 495, paint);
        paint.setShader(null);

        // Soft sunset clouds behind mountain peaks.
        for (int i = 0; i < 7; i++) {
            paint.setColor(i % 2 == 0 ? 0x508aa2ce : 0x55ffc0ab);
            float x = (i * 83 - 65);
            float y = 82 + (i * 67) % 175;
            canvas.drawOval(x, y, x + 165, y + 35, paint);
        }

        shape(canvas, 0xff2a3d5e,
                0, 396, 42, 336, 91, 374, 154, 280, 215, 362,
                277, 287, 334, 354, 371, 323, 400, 350, 400, 511, 0, 511);
        shape(canvas, 0xff1e304c,
                0, 469, 77, 406, 127, 444, 210, 346, 271, 426,
                325, 384, 400, 417, 400, 535, 0, 535);
        shape(canvas, 0xffc6bbd1, 131, 308, 154, 280, 181, 317,
                169, 307, 155, 299, 143, 315);
        shape(canvas, 0xffb0b8d0, 256, 315, 277, 287, 298, 318,
                285, 306, 277, 302, 265, 324);
        shape(canvas, 0xffc9b6c7, 191, 369, 210, 346, 231, 375,
                218, 364, 210, 360, 202, 378);

        // Evergreens and far-shore silhouette.
        solid(canvas, 0xff122d38, 0, 489, 400, 524);
        for (int i = 0; i < 32; i++)
            tree(canvas, i * 14 - 9, 504 + i % 4 * 3, 24 + (i * 19) % 37,
                    i % 3 == 0 ? 0xff112734 : 0xff173845);

        // Reflected sky and mountains in a still alpine lake.
        paint.setShader(new LinearGradient(0, 515, 0, 800,
                new int[]{0xff184b5c, 0xff294d68, 0xff252d51, 0xff0b2736},
                new float[]{0f, .27f, .61f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRect(0, 515, 400, 800, paint);
        paint.setShader(null);
        for (int i = 0; i < 24; i++) {
            float y = 531 + i * 11;
            float w = 24 + (i * 31) % 145;
            float x = 190 - w / 2f + (i % 3 - 1) * 15;
            solid(canvas, i % 3 == 0 ? 0x33ffb1a3 : 0x1fc997b4,
                    x, y, x + w, y + (i % 2 == 0 ? 2 : 1));
        }
        // Foreground pines frame the scene.
        tree(canvas, -1, 628, 245, 0xff102a32);
        tree(canvas, 22, 590, 176, 0xff102731);
        tree(canvas, 397, 640, 275, 0xff112b31);
        tree(canvas, 373, 611, 192, 0xff15303b);

        if (softness > 0) solid(canvas, (Math.min(65, softness * 6) << 24) | 0xff9fa4, 0, 0, 400, 800);
        if (brightness < 100)
            solid(canvas, (Math.min(215, Math.round((100 - brightness) * 2.1f)) << 24),
                    0, 0, 400, 800);
        else if (brightness > 100)
            solid(canvas, (Math.min(70, Math.round((brightness - 100) * 1.4f)) << 24) | 0xffffff,
                    0, 0, 400, 800);
        canvas.restoreToCount(save);
    }

    @Override public void setAlpha(int value) {
        alpha = value;
        invalidateSelf();
    }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}