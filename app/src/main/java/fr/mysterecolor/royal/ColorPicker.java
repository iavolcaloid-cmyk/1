package fr.mysterecolor.royal;

import android.app.Dialog;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.*;

/**
 * Precise colour editor: a large saturation/brightness square, a hue strip,
 * fine ±1 steps on every channel, hexadecimal entry, and a side-by-side
 * comparison with the original colour (with a perceptual distance).
 */
final class ColorPicker {
    interface Done {
        void onColor(int color);
    }

    /**
     * The colour editor body, reusable in the dialog and in the "Créer ma palette" screen.
     * "Couleur proposée" is the colour of the original drawing; "Ma couleur" is free.
     */
    static final class Editor {
        final LinearLayout view;
        final float[] hsv = new float[3];
        private int proposed;
        private final View proposedSwatch, mineSwatch;
        private final TextView distance, title;
        private final SvSquare square;
        private final HueStrip hue;
        private final TextView[] values = new TextView[3];
        private final EditText hex;
        Runnable onChange;

        Editor(Context c, boolean compact) {
            view = new LinearLayout(c);
            view.setOrientation(LinearLayout.VERTICAL);
            title = new TextView(c);
            title.setTypeface(Theme.SERIF_BOLD);
            title.setTextColor(Theme.GOLD_LIGHT);
            title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 22);
            view.addView(title);

            LinearLayout compare = new LinearLayout(c);
            compare.setPadding(0, Theme.dpi(c, 8), 0, Theme.dpi(c, 6));
            proposedSwatch = swatch(c, 0xff999999);
            mineSwatch = swatch(c, 0xff999999);
            compare.addView(labelled(c, "Couleur proposée", proposedSwatch), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            compare.addView(labelled(c, "Ma couleur", mineSwatch), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            view.addView(compare);
            distance = new TextView(c);
            distance.setTextColor(Theme.CREAM);
            distance.setGravity(Gravity.CENTER);
            distance.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            view.addView(distance);

            square = new SvSquare(c, hsv);
            view.addView(square, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dpi(c, compact ? 170 : 220)));
            hue = new HueStrip(c, hsv);
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dpi(c, 34));
            hp.topMargin = Theme.dpi(c, 10);
            view.addView(hue, hp);

            final TextView fine = Theme.button(c, "Précision fine : non", false);
            fine.setOnClickListener(v -> {
                square.fine = hue.fine = !square.fine;
                fine.setText(square.fine ? "Précision fine : oui (glisse doucement)" : "Précision fine : non");
                Theme.style(fine, square.fine);
            });
            LinearLayout.LayoutParams fp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            fp.topMargin = Theme.dpi(c, 8);
            view.addView(fine, fp);

            final String[] names = {"Teinte", "Saturation", "Luminosité"};
            final float[] steps = {1f, 0.01f, 0.01f};
            final float[] max = {359.9f, 1f, 1f};
            hex = new EditText(c);
            for (int k = 0; k < 3; k++) {
                final int ch = k;
                LinearLayout row = new LinearLayout(c);
                row.setGravity(Gravity.CENTER_VERTICAL);
                TextView name = new TextView(c);
                name.setText(names[k]);
                name.setTextColor(Theme.CREAM);
                row.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
                TextView minus = Theme.button(c, "−", false), plus = Theme.button(c, "+", false);
                values[k] = new TextView(c);
                values[k].setTextColor(Theme.GOLD_LIGHT);
                values[k].setGravity(Gravity.CENTER);
                values[k].setMinWidth(Theme.dpi(c, 72));
                minus.setOnClickListener(v -> { hsv[ch] = Math.max(0, hsv[ch] - steps[ch]); changed(); });
                plus.setOnClickListener(v -> { hsv[ch] = Math.min(max[ch], hsv[ch] + steps[ch]); changed(); });
                row.addView(minus);
                row.addView(values[k]);
                row.addView(plus);
                row.setPadding(0, Theme.dpi(c, 4), 0, 0);
                view.addView(row);
            }
            square.onChange = this::changed;
            hue.onChange = this::changed;

            LinearLayout hexRow = new LinearLayout(c);
            hexRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView hexName = new TextView(c);
            hexName.setText("Code couleur");
            hexName.setTextColor(Theme.CREAM);
            hexRow.addView(hexName, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            hex.setTextColor(Theme.GOLD_LIGHT);
            hex.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
            hex.setMinWidth(Theme.dpi(c, 130));
            TextView applyHex = Theme.button(c, "OK", false);
            applyHex.setOnClickListener(v -> {
                try {
                    Color.colorToHSV(Color.parseColor(hex.getText().toString().trim()), hsv);
                    hex.clearFocus();
                    changed();
                } catch (IllegalArgumentException e) {
                    Toast.makeText(c, "Code invalide (exemple : #C5984F)", Toast.LENGTH_SHORT).show();
                }
            });
            hexRow.addView(hex);
            hexRow.addView(applyHex);
            view.addView(hexRow);
        }

        void set(int number, int proposedColor, int mine) {
            title.setText("Couleur n° " + (number + 1));
            proposed = proposedColor;
            proposedSwatch.setBackground(new ColorDrawable(proposedColor));
            Color.colorToHSV(mine, hsv);
            refresh();
        }

        int color() {
            return Color.HSVToColor(hsv);
        }

        private void changed() {
            refresh();
            if (onChange != null) onChange.run();
        }

        private void refresh() {
            int col = color();
            mineSwatch.setBackground(new ColorDrawable(col));
            values[0].setText(Math.round(hsv[0]) + "°");
            values[1].setText(Math.round(hsv[1] * 100) + " %");
            values[2].setText(Math.round(hsv[2] * 100) + " %");
            if (!hex.hasFocus()) hex.setText(String.format("#%06X", col & 0xffffff));
            double de = deltaE(proposed, col);
            distance.setText(de < 2 ? "Identique à la couleur proposée"
                    : de < 6 ? "Très proche de la couleur proposée"
                    : de < 14 ? "Proche de la couleur proposée"
                    : "Ta propre nuance");
            square.invalidate();
            hue.invalidate();
        }
    }

    static void show(Context c, int number, int original, int current, Done done) {
        final Dialog dialog = new Dialog(c);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Theme.dpi(c, 18);
        root.setPadding(pad, pad, pad, pad);
        root.setBackground(Theme.card(c, Theme.PLUM));
        final Editor editor = new Editor(c, false);
        editor.set(number, original, current);
        root.addView(editor.view);

        LinearLayout actions = new LinearLayout(c);
        actions.setGravity(Gravity.END);
        actions.setPadding(0, Theme.dpi(c, 14), 0, 0);
        TextView cancel = Theme.button(c, "Annuler", false);
        cancel.setOnClickListener(v -> dialog.dismiss());
        TextView ok = Theme.button(c, "Valider", true);
        ok.setOnClickListener(v -> { done.onColor(editor.color()); dialog.dismiss(); });
        actions.addView(cancel);
        actions.addView(space(c));
        actions.addView(ok);
        root.addView(actions);

        ScrollView scroll = new ScrollView(c);
        scroll.addView(root);
        dialog.setContentView(scroll);
        Window w = dialog.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(Math.min(Theme.dpi(c, 520), c.getResources().getDisplayMetrics().widthPixels - Theme.dpi(c, 24)), ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
    }

    private static View space(Context c) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(Theme.dpi(c, 8), 1));
        return v;
    }

    private static View swatch(Context c, int color) {
        View v = new View(c);
        v.setBackground(new ColorDrawable(color));
        v.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dpi(c, 64)));
        return v;
    }

    private static View labelled(Context c, String label, View v) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(Theme.dpi(c, 4), 0, Theme.dpi(c, 4), 0);
        TextView t = new TextView(c);
        t.setText(label);
        t.setTextColor(Theme.CREAM);
        l.addView(t);
        l.addView(v);
        return l;
    }

    /** CIE76 distance in Lab, enough to tell "same / close / different". */
    static double deltaE(int a, int b) {
        double[] x = lab(a), y = lab(b);
        return Math.sqrt((x[0] - y[0]) * (x[0] - y[0]) + (x[1] - y[1]) * (x[1] - y[1]) + (x[2] - y[2]) * (x[2] - y[2]));
    }

    private static double[] lab(int c) {
        double r = lin(Color.red(c)), g = lin(Color.green(c)), b = lin(Color.blue(c));
        double x = (0.4124 * r + 0.3576 * g + 0.1805 * b) / 0.95047;
        double y = 0.2126 * r + 0.7152 * g + 0.0722 * b;
        double z = (0.0193 * r + 0.1192 * g + 0.9505 * b) / 1.08883;
        x = f(x); y = f(y); z = f(z);
        return new double[]{116 * y - 16, 500 * (x - y), 200 * (y - z)};
    }

    private static double lin(int v) {
        double s = v / 255.0;
        return s <= 0.04045 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }

    private static double f(double t) {
        return t > 0.008856 ? Math.cbrt(t) : 7.787 * t + 16 / 116.0;
    }

    private static final class SvSquare extends View {
        final float[] hsv;
        Runnable onChange;
        boolean fine;
        private float lastX, lastY;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), mark = new Paint(Paint.ANTI_ALIAS_FLAG);

        SvSquare(Context c, float[] hsv) {
            super(c);
            this.hsv = hsv;
            mark.setStyle(Paint.Style.STROKE);
            mark.setStrokeWidth(Theme.dp(c, 2.5f));
        }

        @Override
        protected void onDraw(Canvas c) {
            int w = getWidth(), h = getHeight();
            int pure = Color.HSVToColor(new float[]{hsv[0], 1, 1});
            p.setShader(new LinearGradient(0, 0, w, 0, Color.WHITE, pure, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(new LinearGradient(0, 0, 0, h, 0x00000000, 0xff000000, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, p);
            p.setShader(null);
            float x = hsv[1] * w, y = (1 - hsv[2]) * h;
            mark.setColor(Color.WHITE);
            c.drawCircle(x, y, Theme.dp(getContext(), 11), mark);
            mark.setColor(Color.BLACK);
            c.drawCircle(x, y, Theme.dp(getContext(), 13.5f), mark);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            getParent().requestDisallowInterceptTouchEvent(true);
            if (fine) {
                // precise mode: the cursor moves 8 times slower than the finger or pen
                if (e.getActionMasked() != MotionEvent.ACTION_DOWN) {
                    hsv[1] = Math.max(0, Math.min(1, hsv[1] + (e.getX() - lastX) / getWidth() / 8f));
                    hsv[2] = Math.max(0, Math.min(1, hsv[2] - (e.getY() - lastY) / getHeight() / 8f));
                }
                lastX = e.getX();
                lastY = e.getY();
            } else {
                hsv[1] = Math.max(0, Math.min(1, e.getX() / getWidth()));
                hsv[2] = Math.max(0, Math.min(1, 1 - e.getY() / getHeight()));
            }
            if (onChange != null) onChange.run();
            return true;
        }
    }

    private static final class HueStrip extends View {
        final float[] hsv;
        Runnable onChange;
        boolean fine;
        private float lastX;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG), mark = new Paint(Paint.ANTI_ALIAS_FLAG);

        HueStrip(Context c, float[] hsv) {
            super(c);
            this.hsv = hsv;
            mark.setStyle(Paint.Style.STROKE);
            mark.setStrokeWidth(Theme.dp(c, 3));
            mark.setColor(Color.WHITE);
        }

        @Override
        protected void onDraw(Canvas c) {
            int[] cols = new int[13];
            for (int k = 0; k < 13; k++) cols[k] = Color.HSVToColor(new float[]{k * 30 % 360, 1, 1});
            p.setShader(new LinearGradient(0, 0, getWidth(), 0, cols, null, Shader.TileMode.CLAMP));
            c.drawRoundRect(0, 0, getWidth(), getHeight(), getHeight() / 2f, getHeight() / 2f, p);
            float x = hsv[0] / 360f * getWidth();
            c.drawRoundRect(x - 6, 2, x + 6, getHeight() - 2, 6, 6, mark);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            getParent().requestDisallowInterceptTouchEvent(true);
            if (fine) {
                if (e.getActionMasked() != MotionEvent.ACTION_DOWN)
                    hsv[0] = Math.max(0, Math.min(359.9f, hsv[0] + (e.getX() - lastX) / getWidth() * 45f));
                lastX = e.getX();
            } else {
                hsv[0] = Math.max(0, Math.min(359.9f, e.getX() / getWidth() * 360f));
            }
            if (onChange != null) onChange.run();
            return true;
        }
    }
}
