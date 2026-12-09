package io.github.zsteok.astue;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;

final class AstueIcon extends Drawable {
    enum Mark { CHAT, FOLDER, DIFF, ARTIFACTS, CLOCK, SEND, TUNE, COPY, LINK, COMMAND, BACK, DOWN }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Mark mark;
    private final int size;

    AstueIcon(Mark mark, int color, int pixels) {
        this.mark = mark;
        size = pixels;
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.65f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        setBounds(0, 0, pixels, pixels);
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        canvas.save();
        canvas.translate(bounds.left, bounds.top);
        canvas.scale(bounds.width() / 24f, bounds.height() / 24f);
        switch (mark) {
            case CHAT -> {
                line(canvas, 4, 5, 20, 5, 20, 16, 10, 16, 4, 20, 4, 5);
                line(canvas, 8, 9, 16, 9);
                line(canvas, 8, 12, 14, 12);
            }
            case FOLDER -> line(canvas, 3, 7, 3, 18, 21, 18, 21, 8, 12, 8, 10, 5, 3, 5, 3, 7);
            case DIFF -> {
                canvas.drawCircle(6, 6, 2, paint);
                canvas.drawCircle(6, 18, 2, paint);
                canvas.drawCircle(18, 6, 2, paint);
                line(canvas, 6, 8, 6, 16);
                path.reset();
                path.moveTo(18, 8);
                path.cubicTo(17.5f, 13, 15, 15, 8, 15);
                canvas.drawPath(path, paint);
            }
            case ARTIFACTS -> {
                line(canvas, 3, 7, 12, 3, 21, 7, 12, 11, 3, 7);
                line(canvas, 3, 12, 12, 16, 21, 12);
                line(canvas, 3, 17, 12, 21, 21, 17);
            }
            case CLOCK -> {
                canvas.drawCircle(12, 12, 9, paint);
                line(canvas, 12, 7, 12, 12, 16, 14);
            }
            case SEND -> {
                line(canvas, 12, 19, 12, 5);
                line(canvas, 6.5f, 10.5f, 12, 5, 17.5f, 10.5f);
            }
            case TUNE -> {
                line(canvas, 4, 7, 9, 7);
                line(canvas, 13, 7, 20, 7);
                canvas.drawCircle(11, 7, 2, paint);
                line(canvas, 4, 17, 15, 17);
                line(canvas, 19, 17, 20, 17);
                canvas.drawCircle(17, 17, 2, paint);
            }
            case COPY -> {
                canvas.drawRoundRect(8, 8, 20, 21, 2, 2, paint);
                line(canvas, 5, 16, 4, 16, 4, 4, 16, 4, 16, 5);
            }
            case LINK -> {
                line(canvas, 10, 7, 13, 4, 17, 4, 20, 7, 20, 10, 17, 13);
                line(canvas, 14, 17, 11, 20, 7, 20, 4, 17, 4, 14, 7, 11);
                line(canvas, 9, 15, 15, 9);
            }
            case COMMAND -> {
                canvas.drawRoundRect(3, 5, 21, 19, 2, 2, paint);
                line(canvas, 7, 9, 10, 12, 7, 15);
                line(canvas, 12, 15, 17, 15);
            }
            case BACK -> line(canvas, 15, 6, 9, 12, 15, 18);
            case DOWN -> line(canvas, 6, 9, 12, 15, 18, 9);
        }
        canvas.restore();
    }

    private void line(Canvas canvas, float... points) {
        path.reset();
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
        canvas.drawPath(path, paint);
    }

    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }
    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
