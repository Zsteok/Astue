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

/** A floating glass track with one deformable lens behind the navigation controls. */
final class GlassDock extends LinearLayout {
    private final AstueLook look;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF track = new RectF(), lens = new RectF();
    private final Matrix optics = new Matrix();
    private final RadialGradient reflection;
    private final AccessibilityManager accessibility;
    private final int touchSlop;
    private Shader trackFill, trackRim, lensFill, lensRim;
    private ValueAnimator movement;
    private Runnable navigation;
    private int selected;
    private float position, bend, lift, downX, downY;
    private boolean dragging, beganInside;

    GlassDock(Context context, AstueLook look) {
        super(context);
        this.look = look;
        setOrientation(HORIZONTAL);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(look.dp(9), look.dp(6), look.dp(9), look.dp(9));
        setWillNotDraw(false);
        setClipChildren(false);
        reflection = new RadialGradient(.98f, .38f, .69f,
                new int[]{look.dark ? 0x7ee5edff : 0xc5ffffff, 0x6097bbdd, 0x0097bbdd},
                new float[]{0f, .54f, 1f}, Shader.TileMode.CLAMP);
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
        boolean moving = (Math.abs(position - index) > .03f || Math.abs(bend) > .02f) && ValueAnimator.areAnimatorsEnabled();
        settle(index);
        if (navigation != null) removeCallbacks(navigation);
        navigation = action;
        if (moving) postDelayed(navigation, 145);
        else navigation.run();
    }

    private void settle(int index) {
        if (movement != null) movement.cancel();
        final float start = position, travel = index - start, startBend = bend, startLift = lift;
        final float strength = Math.min(1f, Math.abs(travel) + Math.abs(startBend));
        if (!ValueAnimator.areAnimatorsEnabled() || (strength < .012f && Math.abs(lift) < .015f)) {
            drawAt(index, 0f, 0f);
            return;
        }
        final float direction = Math.signum(travel);
        movement = ValueAnimator.ofFloat(0f, 1f);
        movement.setDuration(350 + Math.round(34 * Math.min(2f, Math.abs(travel))));
        movement.setInterpolator(value -> value);
        movement.addUpdateListener(animation -> {
            float t = (float) animation.getAnimatedValue();
            float remaining = 1f - Math.min(1f, t / .75f);
            float glide = 1f - remaining * remaining * remaining;
            float stretch = pulse(t, 0f, .75f);
            float arrival = pulse(t, .52f, 1f);
            float carry = (1f - t) * (1f - t) * (1f - t);
            drawAt(start + travel * glide + direction * .062f * strength * arrival,
                    clamp(startBend * carry + direction * strength * stretch, -1f, 1f),
                    startLift * carry + strength * arrival);
        });
        movement.start();
    }

    private static float pulse(float progress, float start, float end) {
        if (progress <= start || progress >= end) return 0f;
        double wave = Math.sin(Math.PI * (progress - start) / (end - start));
        return (float) (wave * wave);
    }

    private void drawAt(float next, float distortion, float expansion) {
        position = next;
        bend = distortion;
        lift = expansion;
        for (int i = 0; i < getChildCount(); i++) {
            View item = getChildAt(i);
            float shift = bend * Math.max(0f, 1f - Math.abs(position - i) / .87f);
            item.setTranslationX(look.dp(2.4f) * shift);
            item.setScaleX(1f + .085f * Math.abs(shift));
            item.setScaleY(1f - .042f * Math.abs(shift));
        }
        invalidate();
    }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        track.set(look.dp(3), look.dp(5), w - look.dp(3), h - look.dp(8));
        trackFill = vertical(track.top, track.bottom,
                alpha(look.glass, look.frosted ? 225 : 84),
                alpha(look.glass, look.frosted ? 202 : 58),
                alpha(look.glass, look.frosted ? 223 : 77));
        trackRim = vertical(track.top, track.bottom,
                look.dark ? 0x45ffffff : 0xc4ffffff, 0x28ffffff, look.dark ? 0x7e100e23 : 0x32636177);
        lensFill = vertical(track.top, track.bottom,
                look.dark ? 0x20ffffff : 0x38ffffff,
                look.dark ? 0x27c6c4df : 0x21667088,
                look.dark ? 0x34c6c4df : 0x35667088);
        lensRim = vertical(track.top, track.bottom, look.dark ? 0x68ffffff : 0x9affffff,
                0x15ffffff, look.dark ? 0x54100e23 : 0x32636177);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (lensFill == null || getChildCount() == 0) return;
        paint.setColor(0xffffffff);
        drawCapsule(canvas, track, trackFill, trackRim, look.dp(1));
        float step = cellWidth();
        float center = getPaddingLeft() + (position + .5f) * step;
        float tension = Math.abs(bend);
        float width = step * (.99f + .23f * tension + .061f * lift);
        float edge = width / 2 + look.dp(2);
        center = clamp(center, track.left + edge, track.right - edge);
        float inset = look.dp(2) + tension * look.dp(4) - lift * look.dp(2);
        lens.set(center - width / 2, track.top + inset, center + width / 2, track.bottom - inset);
        canvas.save();
        canvas.translate(0, lens.centerY());
        canvas.skew(-bend * .14f, 0);
        canvas.translate(0, -lens.centerY());
        drawCapsule(canvas, lens, lensFill, lensRim, look.dp(1));
        optics.setScale(bend < 0 ? -lens.width() : lens.width(), lens.height());
        optics.postTranslate(bend < 0 ? lens.right : lens.left, lens.top);
        reflection.setLocalMatrix(optics);
        paint.setAlpha(Math.round(255 * (.18f + .66f * tension + .13f * lift)));
        paint.setShader(reflection);
        canvas.drawRoundRect(lens, lens.height() / 2, lens.height() / 2, paint);
        paint.setShader(null);
        paint.setAlpha(255);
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
    private static float clamp(float value, float min, float max) { return Math.max(min, Math.min(max, value)); }

    private float cellWidth() {
        return (getWidth() - getPaddingLeft() - getPaddingRight()) / (float) getChildCount();
    }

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
                if (Math.abs(event.getY() - downY) > touchSlop) beganInside = false;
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
                if (event.getY() < -look.dp(20) || event.getY() > getHeight() + look.dp(20)) settle(selected);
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
        float step = cellWidth();
        if (step <= 0f) return;
        float next = clamp((x - getPaddingLeft()) / step - .5f, 0f, getChildCount() - 1f);
        float delta = next - position;
        float nextBend = Math.abs(delta) > .006f ? bend * .30f + clamp(delta * 4f, -1f, 1f) * .70f : bend;
        drawAt(next, nextBend, .18f);
    }

    @Override protected void onDetachedFromWindow() {
        if (movement != null) movement.cancel();
        if (navigation != null) removeCallbacks(navigation);
        drawAt(selected, 0f, 0f);
        super.onDetachedFromWindow();
    }
}
