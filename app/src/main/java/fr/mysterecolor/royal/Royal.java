package fr.mysterecolor.royal;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Royal dialogs: plum panel in a gold frame, serif gold title, ornament under the title. */
final class Royal {

    static Dialog dialog(Activity a, String title, String message,
                         String negative, Runnable onNegative,
                         String positive, Runnable onPositive) {
        return dialog(a, title, message, negative, onNegative, positive, onPositive, null);
    }

    static Dialog dialog(Activity a, String title, String message,
                         String negative, Runnable onNegative,
                         String positive, Runnable onPositive, View extra) {
        final Dialog dialog = new Dialog(a);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dpi(a, 26);
        root.setPadding(pad, Theme.dpi(a, 22), pad, Theme.dpi(a, 20));
        root.setBackground(new Ornament.Frame(a, Theme.PLUM_LIGHT, 18));

        TextView t = new TextView(a);
        t.setText(title);
        t.setTypeface(Theme.SERIF_BOLD);
        t.setTextColor(Theme.GOLD_LIGHT);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        t.setGravity(Gravity.CENTER);
        root.addView(t);
        root.addView(Ornament.divider(a), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dpi(a, 24)));
        if (message != null) {
            TextView m = new TextView(a);
            m.setText(message);
            m.setTextColor(Theme.CREAM);
            m.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            m.setLineSpacing(0, 1.15f);
            m.setGravity(Gravity.CENTER);
            m.setPadding(0, Theme.dpi(a, 4), 0, Theme.dpi(a, 18));
            root.addView(m);
        }
        if (extra != null) root.addView(extra);
        LinearLayout actions = new LinearLayout(a);
        actions.setGravity(Gravity.CENTER);
        if (negative != null) {
            TextView n = Theme.button(a, negative, false);
            n.setOnClickListener(v -> {
                dialog.dismiss();
                if (onNegative != null) onNegative.run();
            });
            actions.addView(n);
        }
        if (positive != null) {
            if (negative != null) {
                View gap = new View(a);
                actions.addView(gap, new LinearLayout.LayoutParams(Theme.dpi(a, 14), 1));
            }
            TextView ok = Theme.button(a, positive, true);
            ok.setOnClickListener(v -> {
                dialog.dismiss();
                if (onPositive != null) onPositive.run();
            });
            actions.addView(ok);
        }
        root.addView(actions);
        dialog.setContentView(root);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int maxDp = extra != null && "wide".equals(extra.getTag()) ? 1100 : 560;
            w.setLayout(Math.min(Theme.dpi(a, maxDp), a.getResources().getDisplayMetrics().widthPixels - Theme.dpi(a, 32)),
                    ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        if (!a.isFinishing()) dialog.show();
        return dialog;
    }

    /** A royal menu: one gold-framed button per choice. */
    static void menu(Activity a, String title, String[] items, java.util.function.IntConsumer pick) {
        final Dialog[] holder = new Dialog[1];
        LinearLayout list = new LinearLayout(a);
        list.setOrientation(LinearLayout.VERTICAL);
        for (int k = 0; k < items.length; k++) {
            final int which = k;
            TextView b = Theme.button(a, items[k], false);
            b.setOnClickListener(v -> {
                holder[0].dismiss();
                pick.accept(which);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = Theme.dpi(a, 10);
            list.addView(b, lp);
        }
        holder[0] = dialog(a, title, null, "Fermer", null, null, null, list);
    }

    private Royal() {}
}
