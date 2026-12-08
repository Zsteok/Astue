package io.github.zsteok.astue;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;

final class AstueLook {
    private final Context context;
    final int page, front, secondary, primary, onPrimary, glass, tile, chat, line, light, danger, dangerText;
    final int[] background;

    private final boolean frosted;
    AstueLook(Context context, boolean frosted, boolean mint) {
        this.context = context;
        this.frosted = frosted;
        page = mint ? 0xffecf9f4 : 0xfffff2f2;
        front = mint ? 0xff30474d : 0xff493057;
        secondary = mint ? 0xff49676a : 0xff695374;
        primary = mint ? 0xff28675f : 0xff713b93;
        onPrimary = 0xffffffff;
        glass = mint ? 0xfff7fdfb : 0xfffff8fa;
        tile = mint ? 0xffeaf7f1 : 0xfffaedf8;
        chat = mint ? 0xffdff3e9 : 0xfff3e3f7;
        line = mint ? 0xffd2e9df : 0xffead9ec;
        light = 0xfffff0df;
        danger = 0xffffe4ef;
        dangerText = 0xff8d2445;
        background = mint ? new int[]{0xffe0f7ed, 0xfff6fefa, 0xffefe9fc}
                : new int[]{0xfffde6ed, 0xfffff7f3, 0xffeee1fa};
    }

    int dp(float value) { return Math.round(value * context.getResources().getDisplayMetrics().density); }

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

    GradientDrawable raised() {
        int[] gradient;
        if (frosted) gradient = new int[]{glass, tile};
        else gradient = new int[]{0xf8ffffff, glass, chat};
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TL_BR, gradient);
        shape.setCornerRadius(dp(20));
        shape.setStroke(dp(1), line);
        return shape;
    }

    void interactive(View view, int color, float radius) {
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x25713b93),
                surface(color, radius), null));
    }
}
