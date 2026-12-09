package io.github.zsteok.astue;

import android.content.Context;
import android.graphics.Canvas;
import android.widget.ScrollView;

final class GlassScrollView extends ScrollView {
    private final ScrollEdgeEffect edges;
    private int heightLimit;

    GlassScrollView(Context context, AstueLook look, int surface) {
        super(context);
        setFadingEdgeLength(look.dp(36));
        setVerticalFadingEdgeEnabled(true);
        edges = new ScrollEdgeEffect(look, surface, super::dispatchDraw);
    }

    void setHeightLimit(int pixels) {
        heightLimit = pixels;
        requestLayout();
    }

    @Override protected void onMeasure(int width, int height) {
        if (heightLimit > 0 && MeasureSpec.getMode(height) != MeasureSpec.EXACTLY) {
            int available = MeasureSpec.getMode(height) == MeasureSpec.UNSPECIFIED
                    ? heightLimit : Math.min(heightLimit, MeasureSpec.getSize(height));
            height = MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST);
        }
        super.onMeasure(width, height);
    }

    @Override public void draw(Canvas canvas) {
        boolean nativeFade = edges.requiresNativeFade(canvas);
        if (isVerticalFadingEdgeEnabled() != nativeFade) setVerticalFadingEdgeEnabled(nativeFade);
        super.draw(canvas);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        if (getChildCount() == 0) return;
        int scroll = getScrollY();
        boolean clipped = getClipToPadding();
        int bottom = scroll + getHeight() - (clipped ? getPaddingBottom() : 0);
        edges.draw(canvas, clipped ? getPaddingLeft() : 0, scroll + (clipped ? getPaddingTop() : 0),
                getWidth() - (clipped ? getPaddingRight() : 0), bottom,
                canScrollVertically(-1) ? scroll : 0,
                canScrollVertically(1) ? getChildAt(0).getBottom() - bottom : 0);
    }
}
