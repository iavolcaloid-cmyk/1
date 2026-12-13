package fr.mysterecolor.royal;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.TextView;

/** Royal palette shared by every screen: deep plum, gold leaf and cream paper. */
final class Theme {
    static final int PLUM_DARK = 0xff1c0917;
    static final int PLUM = 0xff2c1021;
    static final int PLUM_LIGHT = 0xff4a1d3a;
    static final int GOLD = 0xffc5984f;
    static final int GOLD_LIGHT = 0xfff3dba0;
    static final int GOLD_DARK = 0xff8b622f;
    static final int CREAM = 0xfff9e5ce;
    static final int PAPER = 0xfffffaf0;
    static final int INK = 0xff3a2430;

    static final Typeface SERIF = Typeface.create("serif", Typeface.NORMAL);
    static final Typeface SERIF_BOLD = Typeface.create("serif", Typeface.BOLD);
    static final Typeface SANS = Typeface.create("sans-serif", Typeface.NORMAL);
    static final Typeface SANS_MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);

    static float dp(Context c, float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    static int dpi(Context c, float v) {
        return Math.round(dp(c, v));
    }

    /** Rounded plum pill with a thin gold border; selected = gold fill. */
    static GradientDrawable pill(Context c, boolean selected) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(c, 22));
        g.setOrientation(GradientDrawable.Orientation.TOP_BOTTOM);
        // selected: polished gold leaf; otherwise: plum velvet with a gold edge
        g.setColors(selected ? new int[]{0xfff8e3a8, GOLD, 0xffa97a3a} : new int[]{0xcc4a1d3a, 0xcc2c1021});
        g.setStroke(dpi(c, 1), selected ? 0xfffff1c4 : GOLD);
        return g;
    }

    static GradientDrawable card(Context c, int fill) {
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(c, 14));
        g.setColor(fill);
        g.setStroke(dpi(c, 1), GOLD);
        return g;
    }

    static TextView button(Context c, String text, boolean selected) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(SANS_MEDIUM);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        t.setMinHeight(dpi(c, 44));
        t.setPadding(dpi(c, 16), dpi(c, 6), dpi(c, 16), dpi(c, 6));
        style(t, selected);
        return t;
    }

    static void style(TextView t, boolean selected) {
        t.setBackground(pill(t.getContext(), selected));
        t.setTextColor(selected ? PLUM_DARK : CREAM);
    }

    /** Text colour readable on top of a given swatch. */
    static int onColor(int color) {
        double l = 0.2126 * lin(Color.red(color)) + 0.7152 * lin(Color.green(color)) + 0.0722 * lin(Color.blue(color));
        return l > 0.32 ? 0xff2a1a22 : 0xfffffaf0;
    }

    private static double lin(int v) {
        double s = v / 255.0;
        return s <= 0.04045 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }

    private Theme() {}
}
