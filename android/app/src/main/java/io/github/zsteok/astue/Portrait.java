package io.github.zsteok.astue;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

final class Portrait extends Drawable {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int style;
    private final int accent;
    private final int size;

    Portrait(int style, int accent, int size) {
        this.style = style;
        this.accent = accent;
        this.size = size;
        setBounds(0, 0, size, size);
    }

    @Override public void draw(Canvas canvas) {
        canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        canvas.scale(getBounds().width() / 48f, getBounds().height() / 48f);
        fill(0xff232b38);
        canvas.drawRoundRect(new RectF(1, 1, 47, 47), 14, 14, paint);
        if (style == 0 || style == 3) {
            fill(accent); canvas.drawCircle(11, 18, 8, paint); canvas.drawCircle(36, 18, 8, paint);
        }
        fill(accent); canvas.drawOval(new RectF(9, 5, 39, 40), paint);
        fill(0xffefc9b9); canvas.drawOval(new RectF(13, 13, 35, 37), paint);
        fill(accent);
        Path fringe = new Path();
        fringe.moveTo(12, 23);
        fringe.lineTo(13, 11);
        fringe.quadTo(22, 3, 35, 12);
        fringe.lineTo(37, 23);
        fringe.lineTo(30, 16);
        fringe.lineTo(25 + (style % 3), 22);
        fringe.lineTo(22, 16);
        fringe.close();
        canvas.drawPath(fringe, paint);
        fill(0xff263138);
        canvas.drawOval(new RectF(16, 24, 20, 29), paint);
        canvas.drawOval(new RectF(28, 24, 32, 29), paint);
        fill(0xffac596d); canvas.drawCircle(24, 32, 1, paint);
        fill(accent); canvas.drawRoundRect(new RectF(15, 37, 33, 46), 5, 5, paint);
        fill(0xfffcf2e1);
        if (style == 1) canvas.drawCircle(33, 11, 3, paint);
        if (style == 2) canvas.drawRect(12, 13, 18, 16, paint);
        if (style == 4) canvas.drawOval(new RectF(19, 6, 29, 10), paint);
        canvas.restore();
    }

    private void fill(int color) { paint.setColor(color); }
    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }
    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
