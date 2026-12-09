package io.github.zsteok.astue;

import android.content.Context;
import android.graphics.Canvas;
import android.widget.ListView;

final class GlassListView extends ListView {
    private final ScrollEdgeEffect edges;
    private final int heightLimit;

    GlassListView(Context context, AstueLook look) {
        super(context);
        heightLimit = Math.min(look.dp(460), (int) (context.getResources().getDisplayMetrics().heightPixels * .60f));
        setFadingEdgeLength(look.dp(36));
        setVerticalFadingEdgeEnabled(true);
        edges = new ScrollEdgeEffect(look, look.glass, super::dispatchDraw);
    }

    @Override protected void onMeasure(int width, int height) {
        if (MeasureSpec.getMode(height) != MeasureSpec.EXACTLY) {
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
        int children = getChildCount();
        if (children == 0) return;
        int top = getListPaddingTop(), bottom = getHeight() - getListPaddingBottom();
        int above = getFirstVisiblePosition() > 0 ? getHeight() : top - getChildAt(0).getTop();
        int below = getLastVisiblePosition() < getCount() - 1 ? getHeight() : getChildAt(children - 1).getBottom() - bottom;
        edges.draw(canvas, getListPaddingLeft(), top, getWidth() - getListPaddingRight(), bottom, above, below);
    }
}
