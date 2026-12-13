package fr.mysterecolor.royal;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.View;

/** Gold-leaf ornaments shared by every screen: dividers, framed panels, crowns. */
final class Ornament {

    static final int[] GOLD_STOPS = {0xff7a5326, 0xffc5984f, 0xfff6e2ad, 0xffd2a75c, 0xff8b622f};
    static final float[] GOLD_POS = {0f, .3f, .52f, .72f, 1f};

    static Shader gold(float x0, float y0, float x1, float y1) {
        return new LinearGradient(x0, y0, x1, y1, GOLD_STOPS, GOLD_POS, Shader.TileMode.MIRROR);
    }

    /** A gold rule that fades at both ends with a small jewelled lozenge in the middle. */
    static View divider(Context c) {
        return new View(c) {
            final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override
            protected void onDraw(Canvas canvas) {
                float d = getResources().getDisplayMetrics().density;
                float w = getWidth(), cy = getHeight() / 2f, cx = w / 2;
                p.setShader(new LinearGradient(0, 0, w, 0,
                        new int[]{0x00c5984f, 0xffc5984f, 0xfff3dba0, 0xffc5984f, 0x00c5984f},
                        new float[]{0, .3f, .5f, .7f, 1}, Shader.TileMode.CLAMP));
                canvas.drawRect(w * .08f, cy - .6f * d, cx - 16 * d, cy + .6f * d, p);
                canvas.drawRect(cx + 16 * d, cy - .6f * d, w * .92f, cy + .6f * d, p);
                p.setShader(gold(cx - 10 * d, cy - 10 * d, cx + 10 * d, cy + 10 * d));
                Path lz = new Path();
                lz.moveTo(cx, cy - 8 * d);
                lz.lineTo(cx + 11 * d, cy);
                lz.lineTo(cx, cy + 8 * d);
                lz.lineTo(cx - 11 * d, cy);
                lz.close();
                canvas.drawPath(lz, p);
                p.setShader(null);
                p.setColor(0xff4a1d3a);
                canvas.drawCircle(cx, cy, 3 * d, p);
                p.setShader(gold(0, 0, 8 * d, 8 * d));
                canvas.drawCircle(cx - 16 * d, cy, 2 * d, p);
                canvas.drawCircle(cx + 16 * d, cy, 2 * d, p);
                p.setShader(null);
            }
        };
    }

    /** Panel background: deep plum, double gold rule, small gold corner flourishes. */
    static final class Frame extends Drawable {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final float d;
        final int fill;
        final float radius;

        Frame(Context c, int fill, float radiusDp) {
            d = c.getResources().getDisplayMetrics().density;
            this.fill = fill;
            radius = radiusDp * d;
        }

        @Override
        public void draw(Canvas c) {
            RectF r = new RectF(getBounds());
            r.inset(d, d);
            p.setStyle(Paint.Style.FILL);
            p.setShader(new LinearGradient(0, r.top, 0, r.bottom, fill, darker(fill), Shader.TileMode.CLAMP));
            c.drawRoundRect(r, radius, radius, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.6f * d);
            p.setShader(gold(r.left, r.top, r.right, r.bottom));
            c.drawRoundRect(r, radius, radius, p);
            r.inset(4 * d, 4 * d);
            p.setStrokeWidth(.7f * d);
            p.setAlpha(150);
            c.drawRoundRect(r, Math.max(0, radius - 4 * d), Math.max(0, radius - 4 * d), p);
            p.setAlpha(255);
            // corner flourishes: a small gold curl and dot in each corner
            RectF o = new RectF(getBounds());
            float s = 9 * d;
            p.setStrokeWidth(1.2f * d);
            for (int k = 0; k < 4; k++) {
                c.save();
                float cx = k % 2 == 0 ? o.left + radius * .55f + 3 * d : o.right - radius * .55f - 3 * d;
                float cy = k < 2 ? o.top + radius * .55f + 3 * d : o.bottom - radius * .55f - 3 * d;
                c.translate(cx, cy);
                c.scale(k % 2 == 0 ? 1 : -1, k < 2 ? 1 : -1);
                Path curl = new Path();
                curl.moveTo(s * 1.6f, 0);
                curl.quadTo(0, 0, 0, s * 1.6f);
                c.drawPath(curl, p);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(s * .45f, s * .45f, 1.6f * d, p);
                p.setStyle(Paint.Style.STROKE);
                c.restore();
            }
            p.setShader(null);
        }

        private static int darker(int c) {
            return Color.argb(Color.alpha(c), Color.red(c) * 7 / 10, Color.green(c) * 7 / 10, Color.blue(c) * 7 / 10);
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter f) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Toolbar band: plum velvet with a gold rule on its bottom (or top) edge. */
    static final class Band extends Drawable {
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final float d;
        final boolean top;

        Band(Context c, boolean ruleOnTop) {
            d = c.getResources().getDisplayMetrics().density;
            top = ruleOnTop;
        }

        @Override
        public void draw(Canvas c) {
            Rect b = getBounds();
            p.setShader(new LinearGradient(0, b.top, 0, b.bottom,
                    top ? 0xf0200a19 : 0xf03a1530, top ? 0xf03a1530 : 0xf0200a19, Shader.TileMode.CLAMP));
            c.drawRect(b, p);
            p.setShader(new LinearGradient(b.left, 0, b.right, 0,
                    new int[]{0x00c5984f, 0xffc5984f, 0xfff3dba0, 0xffc5984f, 0x00c5984f},
                    new float[]{0, .15f, .5f, .85f, 1}, Shader.TileMode.CLAMP));
            float y = top ? b.top : b.bottom - 1.5f * d;
            c.drawRect(b.left, y, b.right, y + 1.5f * d, p);
            p.setShader(null);
        }

        @Override public void setAlpha(int a) {}
        @Override public void setColorFilter(ColorFilter f) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** A small gold crown, drawn centred on (cx, cy) with the given width. */
    static void crown(Canvas c, Paint p, float cx, float cy, float w) {
        float h = w * .62f;
        Path cr = new Path();
        float l = cx - w / 2, r = cx + w / 2, b = cy + h / 2, t = cy - h / 2;
        cr.moveTo(l, b);
        cr.lineTo(l - w * .04f, t + h * .25f);
        cr.lineTo(l + w * .25f, t + h * .55f);
        cr.lineTo(cx, t);
        cr.lineTo(r - w * .25f, t + h * .55f);
        cr.lineTo(r + w * .04f, t + h * .25f);
        cr.lineTo(r, b);
        cr.close();
        p.setStyle(Paint.Style.FILL);
        p.setShader(gold(l, t, r, b));
        c.drawPath(cr, p);
        c.drawRect(l, b, r, b + h * .16f, p);
        c.drawCircle(cx, t - h * .06f, w * .07f, p);
        c.drawCircle(l - w * .04f, t + h * .2f, w * .055f, p);
        c.drawCircle(r + w * .04f, t + h * .2f, w * .055f, p);
        p.setShader(null);
        p.setColor(0xff7b1e3c);
        c.drawCircle(cx, b - h * .28f, w * .06f, p);
        p.setColor(0xff1f4f7a);
        c.drawCircle(cx - w * .24f, b - h * .22f, w * .045f, p);
        c.drawCircle(cx + w * .24f, b - h * .22f, w * .045f, p);
    }

    private Ornament() {}
}
