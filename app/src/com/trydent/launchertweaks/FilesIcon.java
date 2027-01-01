package com.trydent.launchertweaks;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.AdaptiveIconDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;

/** A pale folder with a clock on it, on blue: the foreground layer of the "Recent files" icon (108 x 108 grid). */
final class FilesIcon extends Drawable {
    private static final int BLUE = 0xFF2F3FE0;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** In the same shape as the phone's other icons. */
    static Drawable create() {
        return new AdaptiveIconDrawable(new ColorDrawable(BLUE), new FilesIcon());
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        c.save();
        c.translate(b.left, b.top);
        c.scale(b.width() / 108f, b.height() / 108f);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x99C9CEFF);
        c.drawRoundRect(35, 37, 56, 52, 4, 4, paint); // the tab
        c.drawRoundRect(35, 41, 73, 66, 4.5f, 4.5f, paint);
        paint.setColor(0xFFF1F2FF);
        c.drawRoundRect(33, 46, 75, 72, 5, 5, paint);
        paint.setColor(BLUE);
        c.drawCircle(54, 59, 8.5f, paint);
        paint.setColor(0xFFFFFFFF);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(2);
        paint.setStrokeCap(Paint.Cap.ROUND);
        c.drawLine(54, 59, 54, 54, paint);
        c.drawLine(54, 59, 50.5f, 57, paint);
        c.restore();
    }

    @Override public void setAlpha(int a) { }
    @Override public void setColorFilter(ColorFilter f) { }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
