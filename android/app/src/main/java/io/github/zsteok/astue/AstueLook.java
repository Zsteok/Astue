package io.github.zsteok.astue;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;

final class AstueLook {
    private final Context context;
    final boolean dark;
    final int page, front, secondary, primary, onPrimary, glass, tile, chat, line, light, danger, dangerText;
    final int[] background;

    private final boolean frosted;
    AstueLook(Context context, boolean frosted, boolean mint, boolean dark) {
        this.context = context;
        this.frosted = frosted;
        this.dark = dark;
        page = dark ? (mint ? 0xff15272a : 0xff21172e) : (mint ? 0xffecf9f4 : 0xfffff2f2);
        front = dark ? (mint ? 0xfff0fff9 : 0xfffff1fb) : (mint ? 0xff30474d : 0xff493057);
        secondary = dark ? (mint ? 0xffb9d7d0 : 0xffd6c1df) : (mint ? 0xff49676a : 0xff695374);
        primary = dark ? (mint ? 0xffa6e2cd : 0xffe4b7f6) : (mint ? 0xff28675f : 0xff713b93);
        onPrimary = dark ? page : 0xffffffff;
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

    void interactive(View view, int color, float radius) {
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(dark ? 0x38ffffff : 0x25713b93),
                surface(color, radius), null));
    }
}
