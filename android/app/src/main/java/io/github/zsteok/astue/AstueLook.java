package io.github.zsteok.astue;

import android.content.Context;
import android.content.res.Configuration;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.View;

final class AstueLook {
    private final Context context;
    final boolean night;
    final int page, front, secondary, primary, onPrimary, glass, tile, chat, line, light, danger, dangerText;
    final int[] background;

    private final boolean frosted;
    AstueLook(Context context, boolean frosted) {
        this.context = context;
        this.frosted = frosted;
        night = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        page = pick(0xffeef1fa, 0xff11172b);
        front = pick(0xff212a3b, 0xffe9eefb);
        secondary = pick(0xff525e74, 0xffbcc8df);
        primary = pick(0xff304fbc, 0xffa8bafc);
        onPrimary = pick(0xffffffff, 0xff1c2b59);
        glass = pick(0xfff8f9fd, 0xff171e33);
        tile = pick(0xfff0f2f9, 0xff202b44);
        chat = pick(0xffe5ebfc, 0xff283b61);
        line = pick(0x286071aa, 0x527e93c4);
        light = pick(0xfffff0df, 0xff443525);
        danger = pick(0xffffe4ef, 0xff54233e);
        dangerText = pick(0xff8d2445, 0xffffb4cf);
        background = night ? new int[]{0xff263554, 0xff151d34, 0xff202644}
                : new int[]{0xffdce8fc, 0xfff4f3fa, 0xffe7e4f7};
    }

    private int pick(int day, int dark) { return night ? dark : day; }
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
        else gradient = night ? new int[]{0xe742507e, 0xc2222d4b, 0xdf2e3c60}
                : new int[]{0xf8ffffff, 0xa6f7faff, 0xcbeaf1ff};
        GradientDrawable shape = new GradientDrawable(GradientDrawable.Orientation.TL_BR, gradient);
        shape.setCornerRadius(dp(20));
        shape.setStroke(dp(1), line);
        return shape;
    }

    void interactive(View view, int color, float radius) {
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(night ? 0x49f0d8ff : 0x346b45ce),
                surface(color, radius), null));
    }
}
