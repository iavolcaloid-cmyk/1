package fr.mysterecolor.royal;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;

/**
 * A short royal celebration when a quarter, half or three quarters of the drawing is done:
 * golden sparkles, then an emblem (sparkle, crown or seal) with a message. About two seconds,
 * drawn over the top of the screen without covering the middle of the page or blocking the pen.
 */
final class Milestone extends View {
    private final int step; // 1, 2 or 3
    private final String text;
    private final float d;
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[] sx, sy, sv, ss;
    private float t; // 0..1

    static void show(Activity a, int step) {
        String[] texts = {"Un quart du mystère est dévoilé", "La moitié du mystère !", "Le mystère est presque révélé…"};
        final Milestone m = new Milestone(a, step, texts[step - 1]);
        final ViewGroup root = (ViewGroup) a.getWindow().getDecorView();
        root.addView(m, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        ValueAnimator anim = ValueAnimator.ofFloat(0, 1);
        anim.setDuration(2400);
        anim.setInterpolator(new LinearInterpolator());
        anim.addUpdateListener(v -> {
            m.t = (float) v.getAnimatedValue();
            m.invalidate();
        });
        anim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator x) {
                root.removeView(m);
            }
        });
        anim.start();
    }

    private Milestone(Context c, int step, String text) {
        super(c);
        this.step = step;
        this.text = text;
        d = c.getResources().getDisplayMetrics().density;
        setClickable(false);
        setFocusable(false);
        java.util.Random r = new java.util.Random();
        int n = 60;
        sx = new float[n];
        sy = new float[n];
        sv = new float[n];
        ss = new float[n];
        for (int k = 0; k < n; k++) {
            sx[k] = r.nextFloat();
            sy[k] = -r.nextFloat() * 0.4f;
            sv[k] = 0.35f + r.nextFloat() * 0.5f;
            ss[k] = 2f + r.nextFloat() * 4f;
        }
    }

    @Override
    public boolean onTouchEvent(android.view.MotionEvent e) {
        return false; // never blocks colouring
    }

    @Override
    protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        float fade = t < 0.12f ? t / 0.12f : (t > 0.8f ? (1 - t) / 0.2f : 1);
        // falling golden sparkles
        p.setStyle(Paint.Style.FILL);
        p.setShader(null);
        for (int k = 0; k < sx.length; k++) {
            float y = (sy[k] + t * sv[k] * 1.6f) * h;
            float x = sx[k] * w + (float) Math.sin(t * 9 + k) * 12 * d;
            float s = ss[k] * d * (0.6f + 0.4f * (float) Math.abs(Math.sin(t * 14 + k)));
            p.setColor(k % 3 == 0 ? 0xfffff1c4 : 0xffe0b45c);
            p.setAlpha((int) (230 * fade));
            star(c, x, y, s);
        }
        // banner with emblem and message, near the top
        float cy = h * 0.2f, bw = Math.min(w * 0.8f, 560 * d), bh = 96 * d;
        RectF band = new RectF(w / 2f - bw / 2, cy - bh / 2, w / 2f + bw / 2, cy + bh / 2);
        p.setShader(null);
        p.setColor(Theme.PLUM_DARK);
        p.setAlpha((int) (225 * fade));
        c.drawRoundRect(band, 18 * d, 18 * d, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2.5f * d);
        p.setShader(new LinearGradient(band.left, band.top, band.right, band.bottom,
                new int[]{0xfff8e3a8, Theme.GOLD, 0xffa97a3a, 0xfff8e3a8}, null, Shader.TileMode.CLAMP));
        p.setAlpha((int) (255 * fade));
        c.drawRoundRect(band, 18 * d, 18 * d, p);
        p.setStyle(Paint.Style.FILL);
        float ex = band.left + 54 * d;
        if (step == 2) Ornament.crown(c, p, ex, cy + 4 * d, 56 * d);
        else if (step == 3) seal(c, ex, cy, 26 * d, fade);
        else star(c, ex, cy, 24 * d);
        p.setShader(null);
        p.setColor(Theme.GOLD_LIGHT);
        p.setAlpha((int) (255 * fade));
        p.setTypeface(Theme.SERIF_BOLD);
        p.setTextSize(24 * d);
        p.setTextAlign(Paint.Align.CENTER);
        c.drawText(text, (ex + 36 * d + band.right) / 2f, cy + 8 * d, p);
    }

    private final Path path = new Path();

    private void star(Canvas c, float x, float y, float r) {
        path.reset();
        for (int k = 0; k < 8; k++) {
            double a = Math.PI / 4 * k - Math.PI / 2;
            float rr = k % 2 == 0 ? r : r * 0.32f;
            float px = x + (float) Math.cos(a) * rr, py = y + (float) Math.sin(a) * rr;
            if (k == 0) path.moveTo(px, py);
            else path.lineTo(px, py);
        }
        path.close();
        c.drawPath(path, p);
    }

    private void seal(Canvas c, float x, float y, float r, float fade) {
        p.setShader(null);
        p.setColor(0xffa31d3a);
        p.setAlpha((int) (255 * fade));
        for (int k = 0; k < 12; k++) {
            double a = Math.PI / 6 * k;
            c.drawCircle(x + (float) Math.cos(a) * r * 0.8f, y + (float) Math.sin(a) * r * 0.8f, r * 0.32f, p);
        }
        c.drawCircle(x, y, r * 0.85f, p);
        p.setColor(Theme.GOLD_LIGHT);
        p.setAlpha((int) (255 * fade));
        Ornament.crown(c, p, x, y + r * 0.1f, r * 1.0f);
    }
}
