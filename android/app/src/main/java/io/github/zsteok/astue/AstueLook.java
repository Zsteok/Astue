package io.github.zsteok.astue;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.OvershootInterpolator;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;

final class AstueLook {
    private final Context context;
    final boolean dark;
    final int page, front, secondary, primary, glass, tile, chat, line, light, danger, dangerText;
    final int[] background;

    final boolean frosted;
    AstueLook(Context context, boolean frosted, boolean mint, boolean dark) {
        this.context = context;
        this.frosted = frosted;
        this.dark = dark;
        page = dark ? (mint ? 0xff15272a : 0xff21172e) : (mint ? 0xffecf9f4 : 0xfffff2f2);
        front = dark ? (mint ? 0xfff0fff9 : 0xfffff1fb) : (mint ? 0xff30474d : 0xff493057);
        secondary = dark ? (mint ? 0xffb9d7d0 : 0xffd6c1df) : (mint ? 0xff49676a : 0xff695374);
        primary = dark ? (mint ? 0xffa6e2cd : 0xffe4b7f6) : (mint ? 0xff28675f : 0xff713b93);
        glass = dark ? (mint ? 0xff22393b : 0xff30233d) : (mint ? 0xfff7fdfb : 0xfffff8fa);
        tile = dark ? (mint ? 0xff2a4142 : 0xff392944) : (mint ? 0xffeaf7f1 : 0xfffaedf8);
        chat = dark ? (mint ? 0xff35554e : 0xff4b345a) : (mint ? 0xffdff3e9 : 0xfff3e3f7);
        line = dark ? (mint ? 0xff41615c : 0xff534162) : (mint ? 0xffd2e9df : 0xffead9ec);
        light = dark ? 0xff513721 : 0xfffff0df;
        danger = dark ? 0xff5b2d45 : 0xffffe4ef;
        dangerText = dark ? 0xffffbed1 : 0xff8d2445;
        background = dark ? new int[]{tile, page, glass}
                : mint ? new int[]{0xffe0f7ed, 0xfff6fefa, 0xffefe9fc}
                : new int[]{0xfffde6ed, 0xfffff7f3, 0xffeee1fa};
    }

    int dp(float value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }

    private static int alpha(int color, int opacity) {
        return (color & 0x00ffffff) | (opacity << 24);
    }

    GradientDrawable surface(int fill, float radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(fill);
        shape.setCornerRadius(dp(radius));
        shape.setStroke(dp(1), line);
        return shape;
    }

    GradientDrawable backdrop() {
        return new GradientDrawable(GradientDrawable.Orientation.TL_BR, background);
    }

    GradientDrawable raised() { return raised(20, chat); }

    GradientDrawable raised(float radius, int tint) {
        int[] colors = frosted ? new int[]{glass, tile}
                : new int[]{dark ? tile : 0xffffffff, glass, dark ? chat : tint};
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TL_BR, colors);
        shape.setCornerRadius(dp(radius));
        shape.setStroke(dp(1), line);
        return shape;
    }

    private GradientDrawable glass(int tint, float radius, int opacity, int edge) {
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{alpha(Color.WHITE, dark ? opacity / 7 : opacity / 2),
                        alpha(tint, opacity), alpha(tint, opacity * 2 / 3)});
        shape.setCornerRadius(dp(radius));
        shape.setStroke(dp(1), edge);
        return shape;
    }

    private StateListDrawable control(int tint, float radius, boolean emphasized) {
        int edge = alpha(dark ? 0xffe4d8f0 : front, dark ? 64 : 42);
        int opacity = emphasized ? 57 : frosted ? 120 : 64;
        int face = emphasized ? primary : tint;
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},
                glass(tint, radius, opacity / 2, alpha(edge, 24)));
        states.addState(new int[]{android.R.attr.state_pressed}, glass(face, radius, 108, alpha(primary, 156)));
        states.addState(new int[]{android.R.attr.state_focused}, glass(face, radius, 93, alpha(primary, 172)));
        states.addState(new int[]{android.R.attr.state_selected}, glass(primary, radius, 78, alpha(primary, 135)));
        states.addState(new int[]{}, glass(face, radius, opacity, emphasized ? alpha(primary, 110) : edge));
        return states;
    }

    void interactive(View view, int color, float radius) {
        background(view, control(color, radius, color == primary));
        pressMotion(view);
    }

    void field(EditText view) {
        view.setTextColor(front);
        view.setHintTextColor(secondary);
        view.setMinHeight(dp(44));
        view.setPadding(dp(10), dp(7), dp(10), dp(7));
        background(view, control(glass, 12, false));
    }

    void dropdown(Spinner spinner) {
        LayerDrawable frame = new LayerDrawable(new Drawable[]{
                control(glass, 12, false), new AstueIcon(AstueIcon.Mark.DOWN, secondary, dp(16))});
        frame.setLayerGravity(1, Gravity.END | Gravity.CENTER_VERTICAL);
        frame.setLayerSize(1, dp(16), dp(16));
        frame.setLayerInsetEnd(1, dp(10));
        spinner.setPaddingRelative(dp(9), 0, dp(32), 0);
        spinner.setMinimumHeight(dp(43));
        background(spinner, frame);
        spinner.setPopupBackgroundDrawable(panel(14));
        pressMotion(spinner);
    }

    ArrayAdapter<String> options(String[] labels, boolean dropdown) {
        ArrayAdapter<String> adapter = new ArrayAdapter<>(context,
                dropdown ? android.R.layout.simple_spinner_item : android.R.layout.simple_list_item_1, labels) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView row = (TextView) super.getView(position, convertView, parent);
                row.setTextColor(front);
                if (!dropdown) {
                    row.setMinHeight(dp(46));
                    background(row, new InsetDrawable(control(glass, 11, false), dp(9), dp(2), dp(9), dp(2)));
                }
                return row;
            }

            @Override public View getDropDownView(int position, View convertView, ViewGroup parent) {
                TextView row = (TextView) super.getDropDownView(position, convertView, parent);
                row.setTextColor(front);
                row.setMinHeight(dp(44));
                return row;
            }
        };
        if (dropdown) adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        return adapter;
    }

    void slider(SeekBar bar) {
        GradientDrawable thumb = glass(primary, 99, 162, alpha(primary, 197));
        thumb.setSize(dp(22), dp(22));
        bar.setThumb(thumb);
        bar.setProgressTintList(ColorStateList.valueOf(primary));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(alpha(primary, 58)));
    }

    GradientDrawable panel(float radius) {
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{alpha(glass, dark ? 247 : 242), alpha(tile, frosted ? 253 : 229)});
        shape.setCornerRadius(dp(radius));
        shape.setStroke(dp(1), alpha(Color.WHITE, dark ? 61 : 202));
        return shape;
    }

    AlertDialog show(AlertDialog dialog) {
        dialog.show();
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new InsetDrawable(panel(24), dp(12)));
            window.setDimAmount(.26f);
            if (android.os.Build.VERSION.SDK_INT >= 31) window.setBackgroundBlurRadius(dp(14));
        }
        for (int which : new int[]{AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL}) {
            Button button = dialog.getButton(which);
            if (button == null || button.getVisibility() != View.VISIBLE) continue;
            button.setTextColor(which == AlertDialog.BUTTON_POSITIVE ? primary : front);
            interactive(button, which == AlertDialog.BUTTON_POSITIVE ? primary : glass, 18);
        }
        return dialog;
    }

    AlertDialog show(AlertDialog.Builder builder) {
        return show(builder.create());
    }

    void reveal(View view) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        view.setAlpha(0f);
        view.setScaleX(.988f);
        view.setScaleY(.974f);
        view.setTranslationY(dp(9));
        view.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                .setDuration(235).setInterpolator(new OvershootInterpolator(.7f)).start();
    }

    private void background(View view, Drawable drawable) {
        int start = view.getPaddingStart(), top = view.getPaddingTop();
        int end = view.getPaddingEnd(), bottom = view.getPaddingBottom();
        view.setBackgroundTintList(null);
        view.setBackground(drawable);
        view.setPaddingRelative(start, top, end, bottom);
    }

    private static void pressMotion(View view) {
        view.setStateListAnimator(null);
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        StateListAnimator motion = new StateListAnimator();
        motion.addState(new int[]{android.R.attr.state_enabled, android.R.attr.state_pressed},
                scale(view, 1.028f, .949f, 98));
        AnimatorSet release = scale(view, 1f, 1f, 245);
        release.setInterpolator(new OvershootInterpolator(1.2f));
        motion.addState(new int[]{}, release);
        view.setStateListAnimator(motion);
    }

    private static AnimatorSet scale(View view, float width, float height, long duration) {
        AnimatorSet animation = new AnimatorSet();
        animation.playTogether(ObjectAnimator.ofFloat(view, View.SCALE_X, width),
                ObjectAnimator.ofFloat(view, View.SCALE_Y, height));
        animation.setDuration(duration);
        return animation;
    }
}
