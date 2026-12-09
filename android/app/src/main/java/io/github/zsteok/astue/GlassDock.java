package io.github.zsteok.astue;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.LinearLayout;

/** A transparent navigation row with one movable lens behind the native controls. */
final class GlassDock extends LinearLayout {
    private final AstueLook look;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF track = new RectF(), lens = new RectF();
    private final Matrix optics = new Matrix();
    private final RadialGradient reflection;
    private final AccessibilityManager accessibility;
    private final int touchSlop;
    private Shader lensFill, lensRim;
    private ValueAnimator movement;
    private Runnable navigation;
    private int selected;
    private float position, stretch, downX, downY;
    private boolean dragging, beganInside;

    GlassDock(Context context, AstueLook look) {
        super(context);
        this.look = look;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(look.dp(7), look.dp(8), look.dp(7), look.dp(11));
        setWillNotDraw(false);
        setClipChildren(false);
        reflection = new RadialGradient(.5f, .18f, .66f,
                new int[]{look.dark ? 0x76ece2ff : 0xddffffff, 0x00ffffff},
                null, Shader.TileMode.CLAMP);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        accessibility = context.getSystemService(AccessibilityManager.class);
    }

    void addItem(AstueIcon.Mark mark, String label, Runnable action) {
        int index = getChildCount();
        Button item = new Button(getContext());
        item.setText(label);
        item.setContentDescription(label);
        item.setAllCaps(false);
        item.setGravity(Gravity.CENTER);
        item.setTextSize(10);
        item.setMaxLines(2);
        item.setIncludeFontPadding(false);
        item.setMinWidth(0);
        item.setMinimumWidth(0);
        item.setMinHeight(0);
        item.setMinimumHeight(0);
        item.setPadding(look.dp(2), look.dp(4), look.dp(2), look.dp(4));
        item.setCompoundDrawablePadding(look.dp(4));
        item.setTextColor(new ColorStateList(new int[][]{new int[]{android.R.attr.state_selected}, new int[]{}},
                new int[]{look.primary, look.secondary}));
        AstueIcon glyph = new AstueIcon(mark, look.front, look.dp(21));
        item.setCompoundDrawables(null, glyph, null, null);
        GradientDrawable keyboardFocus = new GradientDrawable();
        keyboardFocus.setCornerRadius(look.dp(24));
        keyboardFocus.setColor(0x00000000);
        keyboardFocus.setStroke(look.dp(1), look.primary);
        StateListDrawable focusRing = new StateListDrawable();
        focusRing.addState(new int[]{android.R.attr.state_focused}, keyboardFocus);
        item.setBackground(focusRing);
        item.setDefaultFocusHighlightEnabled(false);
        item.setStateListAnimator(null);
        item.setOnClickListener(view -> activate(index, action));
        item.setSelected(index == selected);
        addView(item, new LinearLayout.LayoutParams(0, look.dp(50), 1f));
    }

    private void activate(int index, Runnable action) {
        selected = index;
        for (int i = 0; i < getChildCount(); i++) getChildAt(i).setSelected(i == index);
        boolean moving = (Math.abs(position - index) > .03f || stretch > .02f) && ValueAnimator.areAnimatorsEnabled();
        settle(index);
        if (navigation != null) removeCallbacks(navigation);
        navigation = action;
        if (moving) postDelayed(navigation, 145);
        else navigation.run();
    }

    private void settle(int index) {
        if (movement != null) movement.cancel();
        if (!ValueAnimator.areAnimatorsEnabled() || (Math.abs(position - index) < .015f && stretch < .015f)) {
            position = index;
            stretch = 0;
            invalidate();
            return;
        }
        final float start = position, travel = index - start, startStretch = stretch;
        movement = ValueAnimator.ofFloat(0f, 1f);
        movement.setDuration(385);
        movement.setInterpolator(value -> value);
        movement.addUpdateListener(animation -> {
            float t = (float) animation.getAnimatedValue();
            float spring = t == 1f ? 1f : (float) (1 - Math.exp(-7.6 * t) * Math.cos(9.5 * t));
            position = start + travel * spring;
            stretch = t == 1f ? 0 : (float) ((startStretch * Math.exp(-6 * t)
                    + Math.min(1, Math.abs(travel)) * .29 * Math.sin(Math.PI * t)) * (1 - t));
            invalidate();
        });
        movement.start();
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        track.set(look.dp(3), look.dp(5), w - look.dp(3), h - look.dp(8));
        lensFill = vertical(track.top, track.bottom,
                look.dark ? alpha(look.primary, 75) : 0xbdffffff,
                alpha(look.chat, look.frosted ? 222 : 171), alpha(look.primary, look.dark ? 104 : 64));
        lensRim = vertical(track.top, track.bottom, look.dark ? 0xa3f5e4ff : 0xf2ffffff,
                alpha(look.primary, 48), alpha(look.primary, look.dark ? 122 : 92));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (lensFill == null || getChildCount() == 0) return;
        paint.setColor(0xffffffff);
        float step = (getWidth() - getPaddingLeft() - getPaddingRight()) / (float) getChildCount();
        float center = getPaddingLeft() + (position + .5f) * step;
        float width = step - look.dp(3) + step * stretch;
        center = Math.max(track.left + width / 2 + look.dp(2), Math.min(center, track.right - width / 2 - look.dp(2)));
        float inset = look.dp(4) + stretch * look.dp(6);
        lens.set(center - width / 2, track.top + inset, center + width / 2, track.bottom - inset);
        drawCapsule(canvas, lens, lensFill, lensRim, look.dp(1));
        optics.setScale(lens.width(), lens.height());
        optics.postTranslate(lens.left, lens.top);
        reflection.setLocalMatrix(optics);
        paint.setShader(reflection);
        canvas.drawRoundRect(lens, lens.height() / 2, lens.height() / 2, paint);
        paint.setShader(null);
    }

    private void drawCapsule(Canvas canvas, RectF bounds, Shader fill, Shader rim, float width) {
        float radius = bounds.height() / 2;
        paint.setShader(fill);
        canvas.drawRoundRect(bounds, radius, radius, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(width);
        paint.setShader(rim);
        canvas.drawRoundRect(bounds, radius, radius, paint);
        paint.setStyle(Paint.Style.FILL);
    }

    private static Shader vertical(float top, float bottom, int a, int b, int c) {
        return new LinearGradient(0, top, 0, bottom, new int[]{a, b, c},
                new float[]{0, .53f, 1}, Shader.TileMode.CLAMP);
    }

    private static int alpha(int color, int value) { return (color & 0x00ffffff) | (value << 24); }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        if ((accessibility != null && accessibility.isTouchExplorationEnabled()) || !ValueAnimator.areAnimatorsEnabled())
            return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                downX = event.getX();
                downY = event.getY();
                beganInside = track.contains(downX, downY);
            }
            case MotionEvent.ACTION_MOVE -> {
                float x = Math.abs(event.getX() - downX);
                if (beganInside && x > touchSlop && x > Math.abs(event.getY() - downY)) {
                    if (movement != null) movement.cancel();
                    dragging = true;
                    slide(event.getX());
                    return true;
                }
            }
            case MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> beganInside = false;
            default -> { }
        }
        return false;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!dragging) return super.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_MOVE -> slide(event.getX());
            case MotionEvent.ACTION_UP -> {
                dragging = false;
                beganInside = false;
                if (event.getY() < 0 || event.getY() > getHeight()) settle(selected);
                else {
                    slide(event.getX());
                    getChildAt(Math.round(position)).performClick();
                }
            }
            case MotionEvent.ACTION_CANCEL -> {
                dragging = false;
                beganInside = false;
                settle(selected);
            }
            default -> { }
        }
        return true;
    }

    private void slide(float x) {
        float step = (getWidth() - getPaddingLeft() - getPaddingRight()) / (float) getChildCount();
        position = Math.max(0, Math.min(getChildCount() - 1f, (x - getPaddingLeft()) / step - .5f));
        stretch = .19f;
        invalidate();
    }

    @Override protected void onDetachedFromWindow() {
        if (movement != null) movement.cancel();
        if (navigation != null) removeCallbacks(navigation);
        super.onDetachedFromWindow();
    }
}
