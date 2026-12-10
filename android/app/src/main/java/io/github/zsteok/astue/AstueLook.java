package io.github.zsteok.astue;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.StateListAnimator;
import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.app.Dialog;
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
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.function.IntConsumer;

final class AstueLook {
    private final Context context;
    private final ArrayList<Window> popups = new ArrayList<>();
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
                : new int[]{dark ? tile : glass, glass, dark ? chat : tint};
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
        states.addState(new int[]{android.R.attr.state_activated}, glass(primary, radius, 78, alpha(primary, 135)));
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
        pressMotion(spinner);
    }

    ArrayAdapter<String> options(String[] labels, boolean spinner) {
        return new ArrayAdapter<>(context,
                spinner ? android.R.layout.simple_spinner_item : android.R.layout.simple_list_item_1, labels) {
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView row = (TextView) super.getView(position, convertView, parent);
                row.setTextColor(front);
                if (!spinner) {
                    row.setMinHeight(dp(46));
                    background(row, new InsetDrawable(control(glass, 11, false), dp(9), dp(2), dp(9), dp(2)));
                }
                return row;
            }
        };
    }

    void slider(SeekBar bar) {
        GradientDrawable thumb = glass(primary, 99, 162, alpha(primary, 197));
        thumb.setSize(dp(22), dp(22));
        bar.setThumb(thumb);
        bar.setProgressTintList(ColorStateList.valueOf(primary));
        bar.setProgressBackgroundTintList(ColorStateList.valueOf(alpha(primary, 58)));
    }

    private GradientDrawable panel(boolean blur) {
        int opacity = frosted ? 234 : blur ? 186 : 218;
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{alpha(glass, Math.min(247, opacity + 18)), alpha(tile, opacity)});
        shape.setCornerRadius(dp(26));
        shape.setStroke(dp(1), alpha(dark ? Color.WHITE : front, dark ? 45 : 35));
        return shape;
    }

    GradientDrawable popupSurface() { return panel(false); }

    AlertDialog show(AlertDialog dialog) {
        showPopup(dialog);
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

    AlertDialog showChoices(AlertDialog.Builder builder, String[] labels, int selected, IntConsumer choose) {
        GlassListView rows = new GlassListView(context, this);
        rows.setDivider(null);
        rows.setAdapter(options(labels, false));
        if (selected >= 0) {
            rows.setChoiceMode(GlassListView.CHOICE_MODE_SINGLE);
            rows.setItemChecked(selected, true);
            rows.setSelection(selected);
        }
        AlertDialog dialog = builder.setView(rows).create();
        rows.setOnItemClickListener((parent, view, position, id) -> {
            dialog.dismiss();
            choose.accept(position);
        });
        return show(dialog);
    }

    void showPopup(Dialog dialog) {
        Window window = dialog.getWindow();
        if (window != null) {
            boolean blur = android.os.Build.VERSION.SDK_INT >= 31
                    && window.getWindowManager().isCrossWindowBlurEnabled();
            window.setGravity(Gravity.CENTER);
            window.setWindowAnimations(R.style.AstuePopupAnimation);
            window.setBackgroundDrawable(panel(blur));
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(0f);
            int inputState = window.getAttributes().softInputMode & WindowManager.LayoutParams.SOFT_INPUT_MASK_STATE;
            window.setSoftInputMode(inputState | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            if (blur) window.setBackgroundBlurRadius(dp(10));
        }
        dialog.show();
        if (window != null) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            int width = context.getResources().getDisplayMetrics().widthPixels;
            window.setLayout(Math.min(dp(550), width - dp(28)), ViewGroup.LayoutParams.WRAP_CONTENT);
            if (!popups.isEmpty()) cover(popups.get(popups.size() - 1), true);
            popups.add(window);
            View decor = window.getDecorView();
            decor.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override public void onViewAttachedToWindow(View view) {}

                @Override public void onViewDetachedFromWindow(View view) {
                    boolean wasTop = !popups.isEmpty() && popups.get(popups.size() - 1) == window;
                    popups.remove(window);
                    if (wasTop && !popups.isEmpty()) cover(popups.get(popups.size() - 1), false);
                    view.removeOnAttachStateChangeListener(this);
                }
            });
        }
    }

    private static void cover(Window window, boolean covered) {
        View decor = window.getDecorView();
        decor.animate().cancel();
        decor.setScaleX(1f);
        decor.setScaleY(1f);
        decor.setAlpha(covered ? 0f : 1f);
        window.setDimAmount(0f);
    }

    void reveal(View view) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        view.animate().cancel();
        view.setAlpha(0f);
        view.setScaleX(.988f);
        view.setScaleY(.974f);
        view.animate().alpha(1f).scaleX(1f).scaleY(1f)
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
