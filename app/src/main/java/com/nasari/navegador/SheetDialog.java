package com.nasari.navegador;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Hoja que sube desde abajo con título, contenido y hasta tres botones.
 * Imita lo poco que usábamos de AlertDialog (setTitle, getButton, dismiss…).
 */
public class SheetDialog {

    private final Dialog dialog;
    private final TextView title;
    private final Button positive, neutral, negative;

    public SheetDialog(Context ctx, Ui ui, String titleText, View content,
                       String pos, View.OnClickListener onPos,
                       String neu, View.OnClickListener onNeu,
                       String neg) {
        Context dc = ui.dialogContext(ctx);
        LinearLayout inner = new LinearLayout(dc);
        inner.setOrientation(LinearLayout.VERTICAL);

        LinearLayout head = new LinearLayout(dc);
        head.setGravity(Gravity.CENTER_VERTICAL);
        title = ui.label(dc, titleText, 19, ui.text);
        title.setTypeface(title.getTypeface(), android.graphics.Typeface.BOLD);
        head.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        TextView close = ui.label(dc, "✕", 16, ui.text);
        close.setGravity(Gravity.CENTER);
        close.setBackground(Ui.round(ui.field, Ui.dp(dc, 20)));
        close.setContentDescription("Cerrar");
        head.addView(close, new LinearLayout.LayoutParams(Ui.dp(dc, 40), Ui.dp(dc, 40)));
        head.setPadding(Ui.dp(dc, 4), 0, 0, Ui.dp(dc, 8));
        inner.addView(head);

        inner.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        LinearLayout buttons = new LinearLayout(dc);
        buttons.setGravity(Gravity.CENTER_VERTICAL);
        buttons.setPadding(0, Ui.dp(dc, 10), 0, 0);
        neutral = ui.flatButton(dc, neu != null ? neu : "", ui.text);
        neutral.setBackground(outlined(ui, dc));
        negative = ui.flatButton(dc, neg != null ? neg : "", ui.text);
        positive = ui.accentButton(dc, pos != null ? pos : "");
        if (neu != null) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(dc, 50));
            lp.rightMargin = Ui.dp(dc, 8);
            neutral.setPadding(Ui.dp(dc, 16), 0, Ui.dp(dc, 16), 0);
            buttons.addView(neutral, lp);
        }
        if (neg != null && pos == null) {
            buttons.addView(negative, new LinearLayout.LayoutParams(0, Ui.dp(dc, 50), 1f));
        }
        if (pos != null) buttons.addView(positive, new LinearLayout.LayoutParams(0, Ui.dp(dc, 50), 1f));
        if (neu != null || pos != null || neg != null) inner.addView(buttons);

        dialog = ui.sheet(ctx, null, inner);
        close.setOnClickListener(v -> dismiss());
        negative.setOnClickListener(v -> dismiss());
        if (onPos != null) positive.setOnClickListener(v -> { onPos.onClick(v); dismiss(); });
        if (onNeu != null) neutral.setOnClickListener(v -> { onNeu.onClick(v); dismiss(); });
    }

    private static android.graphics.drawable.GradientDrawable outlined(Ui ui, Context ctx) {
        android.graphics.drawable.GradientDrawable g = Ui.round(0x00000000, Ui.dp(ctx, 14));
        g.setStroke(Ui.dp(ctx, 1), ui.divider);
        return g;
    }

    public void setTitle(CharSequence t) {
        title.setText(t);
    }

    public Button getButton(int which) {
        if (which == AlertDialog.BUTTON_POSITIVE) return positive;
        if (which == AlertDialog.BUTTON_NEUTRAL) return neutral;
        return negative;
    }

    public void setOnDismissListener(DialogInterface.OnDismissListener l) {
        dialog.setOnDismissListener(l);
    }

    public boolean isShowing() {
        return dialog.isShowing();
    }

    public void dismiss() {
        dialog.dismiss();
    }

    public SheetDialog show(Context ctx, float heightFraction) {
        dialog.show();
        Ui.sheetHeight(dialog, ctx, heightFraction);
        return this;
    }
}
