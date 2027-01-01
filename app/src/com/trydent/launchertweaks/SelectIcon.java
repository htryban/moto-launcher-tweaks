package com.trydent.launchertweaks;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

/** Four corner brackets around a "T", drawn on a 24 x 24 grid. */
final class SelectIcon extends Drawable {
    private static final float[] LINES = {
            4, 8, 4, 4, 4, 4, 8, 4, 16, 4, 20, 4, 20, 4, 20, 8, 20, 16, 20, 20, 20, 20, 16, 20, 8, 20, 4, 20, 4, 20, 4, 16,
            8.5f, 9, 15.5f, 9, 12, 9, 12, 16};
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int size;
    private final float glyph;

    /** size in pixels; the 24-unit grid fills this share of it. */
    SelectIcon(int size, float glyph, int color) {
        this.size = size;
        this.glyph = glyph;
        paint.setColor(color);
        paint.setStrokeWidth(2);
        paint.setStrokeCap(Paint.Cap.ROUND);
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        float s = Math.min(b.width(), b.height()) * glyph / 24;
        c.save();
        c.translate(b.exactCenterX() - 12 * s, b.exactCenterY() - 12 * s);
        c.scale(s, s);
        c.drawLines(LINES, paint);
        c.restore();
    }

    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }
    @Override public void setAlpha(int a) { paint.setAlpha(a); invalidateSelf(); }
    @Override public void setColorFilter(ColorFilter f) { paint.setColorFilter(f); invalidateSelf(); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
