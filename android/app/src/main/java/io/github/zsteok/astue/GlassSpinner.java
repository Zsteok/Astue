package io.github.zsteok.astue;

import android.app.AlertDialog;
import android.content.Context;
import android.widget.Spinner;

/** Keeps the Spinner value and selection listeners while presenting a centered list. */
final class GlassSpinner extends Spinner {
    private final AstueLook look;
    private AlertDialog choices;

    GlassSpinner(Context context, AstueLook look) {
        super(context, MODE_DIALOG);
        this.look = look;
        look.dropdown(this);
    }

    @Override public boolean performClick() {
        if (!isEnabled() || getAdapter() == null || getCount() == 0) return false;
        if (choices != null && choices.isShowing()) return true;
        String[] labels = new String[getCount()];
        for (int i = 0; i < labels.length; i++) labels[i] = String.valueOf(getItemAtPosition(i));
        choices = look.showChoices(new AlertDialog.Builder(getContext()).setTitle(getContentDescription()),
                labels, getSelectedItemPosition(), this::setSelection);
        choices.setOnDismissListener(dialog -> choices = null);
        return true;
    }

    @Override protected void onDetachedFromWindow() {
        if (choices != null) choices.dismiss();
        super.onDetachedFromWindow();
    }
}
