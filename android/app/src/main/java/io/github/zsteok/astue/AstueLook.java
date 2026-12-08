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

    AstueLook(Context context) {
        this.context = context;
        night = (context.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        page = pick(0xfff2ebfa, 0xff160e26);
        front = pick(0xff23183f, 0xfff3eaff);
        secondary = pick(0xff594c72, 0xffc2b2dc);
        primary = pick(0xff5e3fd0, 0xffc2adff);
        onPrimary = pick(0xffffffff, 0xff241644);
        glass = pick(0xccfcfaff, 0xdd2d2045);
        tile = pick(0xbaffffff, 0xc437294f);
        chat = pick(0xd0e9ddfb, 0xff3b2b5b);
        line = pick(0x286b4f9d, 0x56bca9f1);
        light = pick(0xffefebfc, 0xff48316d);
        danger = pick(0xffffe4ef, 0xff54233e);
        dangerText = pick(0xff8d2445, 0xffffb4cf);
        background = night ? new int[]{0xff312053, 0xff1b1230, 0xff17233f}
                : new int[]{0xffe3d4ff, 0xfff6eff9, 0xffdfedff};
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
        int[] gradient = night ? new int[]{0xff37254f, 0xff241b3b} : new int[]{0xfffdf9ff, 0xffede6fb};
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
