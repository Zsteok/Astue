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
    private View refractedItem;
    private int selected;
    private float position, stretch, shear, lift = 1f, downX, downY;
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
            shear = 0;
            lift = 1f;
            refract(null, 0f);
            invalidate();
            return;
        }
        final float start = position, travel = index - start, startStretch = stretch;
        final float startLift = lift, startShear = shear;
        final float direction = Math.signum(travel);
        final float strength = Math.min(1f, Math.max(Math.abs(travel), startStretch * 4f));
        final View target = getChildAt(index);
        movement = ValueAnimator.ofFloat(0f, 1f);
        movement.setDuration(360);
        movement.setInterpolator(value -> value);
        movement.addUpdateListener(animation -> {
            float t = (float) animation.getAnimatedValue();
            float remaining = 1f - Math.min(1f, t / .82f);
            float glide = 1f - remaining * remaining * remaining;
            float contact = pulse(t, .36f, .91f);
            float arrival = pulse(t, .61f, 1f);
            position = start + travel * glide + direction * strength * .034f * arrival;
            stretch = startStretch * (1f - t) * (1f - t)
                    + strength * (.14f * contact + .036f * arrival);
            shear = startShear * (1f - t) * (1f - t) - direction * strength * .12f * contact;
            lift = startLift * (1f - t) + t - strength * .85f * contact + strength * .55f * arrival;
            refract(target, direction * strength * contact);
            invalidate();
        });
        movement.start();
    }

    private static float pulse(float progress, float start, float end) {
        if (progress <= start || progress >= end) return 0f;
        double wave = Math.sin(Math.PI * (progress - start) / (end - start));
        return (float) (wave * wave);
    }

    private void refract(View target, float strength) {
        if (refractedItem != null && (strength == 0f || refractedItem != target)) {
            refractedItem.setTranslationX(0f);
            refractedItem.setScaleX(1f);
            refractedItem.setScaleY(1f);
            refractedItem = null;
        }
        if (target != null && strength != 0f) {
            refractedItem = target;
            target.setTranslationX(look.dp(2) * strength);
            target.setScaleX(1f + .06f * Math.abs(strength));
            target.setScaleY(1f - .04f * Math.abs(strength));
        }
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
        float width = step - look.dp(3) + step * (stretch + .052f * lift);
        center = Math.max(track.left + width / 2 + look.dp(2), Math.min(center, track.right - width / 2 - look.dp(2)));
        float inset = look.dp(5) + stretch * look.dp(9) - lift * look.dp(2);
        lens.set(center - width / 2, track.top + inset, center + width / 2, track.bottom - inset);
        canvas.save();
        canvas.translate(0, lens.centerY());
        canvas.skew(shear, 0);
        canvas.translate(0, -lens.centerY());
        drawCapsule(canvas, lens, lensFill, lensRim, look.dp(1));
        optics.setScale(lens.width(), lens.height());
        optics.postTranslate(lens.left, lens.top);
        reflection.setLocalMatrix(optics);
        paint.setShader(reflection);
        canvas.drawRoundRect(lens, lens.height() / 2, lens.height() / 2, paint);
        paint.setShader(null);
        canvas.restore();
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
        if (step <= 0f) return;
        float next = Math.max(0, Math.min(getChildCount() - 1f, (x - getPaddingLeft()) / step - .5f));
        float direction = Math.max(-1f, Math.min(1f, (next - position) * 5f));
        position = next;
        stretch = .19f;
        shear = -.10f * direction;
        lift = .15f;
        int nearby = Math.round(position);
        refract(getChildAt(nearby), direction * (1f - 2f * Math.abs(nearby - position)));
        invalidate();
    }

    @Override protected void onDetachedFromWindow() {
        if (movement != null) movement.cancel();
        if (navigation != null) removeCallbacks(navigation);
        refract(null, 0f);
        super.onDetachedFromWindow();
    }
}
