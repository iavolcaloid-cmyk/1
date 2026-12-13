package fr.mysterecolor.royal;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/**
 * Royal page background: deep plum velvet with a faint gold damask, a double gold frame,
 * baroque scrolls in the corners and gold-leaf laurel garlands climbing both sides,
 * meeting at a jewelled rosette. Everything is drawn in vector, sharp at any size.
 */
final class ImperialBackdrop extends Drawable {
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float d;
    private final Path leaf = new Path();
    private final Shader leafShade;
    private Bitmap cache;

    ImperialBackdrop(float density) {
        d = density;
        // a pointed laurel leaf of length 1 along -Y, widest at 40 %
        leaf.moveTo(0, 0);
        leaf.cubicTo(.22f, -.18f, .26f, -.55f, 0, -1);
        leaf.cubicTo(-.26f, -.55f, -.22f, -.18f, 0, 0);
        leaf.close();
        // metallic shading across the leaf: bright on one half, deep on the other
        leafShade = new LinearGradient(-.25f, 0, .25f, 0,
                new int[]{0xfffff1c4, 0xffe2b965, 0xffb4823a, 0xff7a5326},
                new float[]{0, .42f, .58f, 1}, Shader.TileMode.CLAMP);
    }

    @Override
    public void draw(Canvas canvas) {
        Rect b = getBounds();
        if (b.width() <= 0 || b.height() <= 0) return;
        if (cache == null || cache.getWidth() != b.width() || cache.getHeight() != b.height()) {
            if (cache != null) cache.recycle();
            try {
                cache = Bitmap.createBitmap(b.width(), b.height(), Bitmap.Config.ARGB_8888);
                render(new Canvas(cache), b.width(), b.height());
            } catch (OutOfMemoryError oom) {
                cache = null;
                render(canvas, b.width(), b.height());
                return;
            }
        }
        canvas.drawBitmap(cache, b.left, b.top, null);
    }

    private void render(Canvas c, float W, float H) {
        // velvet
        p.setShader(new RadialGradient(W / 2, H * .28f, Math.max(W, H) * .85f,
                new int[]{0xff4c1a3b, 0xff2c1021, 0xff160611}, new float[]{0, .55f, 1}, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);
        damask(c, W, H);

        float m = 10 * d;
        // double gold frame
        p.setStyle(Paint.Style.STROKE);
        p.setShader(Ornament.gold(0, 0, W, H));
        p.setStrokeWidth(2.2f * d);
        c.drawRoundRect(m, m, W - m, H - m, 18 * d, 18 * d, p);
        p.setStrokeWidth(.8f * d);
        p.setAlpha(170);
        c.drawRoundRect(m + 6 * d, m + 6 * d, W - m - 6 * d, H - m - 6 * d, 13 * d, 13 * d, p);
        p.setAlpha(255);
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);

        // corner scrolls
        for (int k = 0; k < 4; k++) {
            c.save();
            c.translate(k % 2 == 0 ? m + 4 * d : W - m - 4 * d, k < 2 ? m + 4 * d : H - m - 4 * d);
            c.scale(k % 2 == 0 ? 1 : -1, k < 2 ? 1 : -1);
            scroll(c);
            c.restore();
        }

        // laurel garlands on both sides, meeting at a rosette half-way down
        float x = m + 22 * d, top = m + 74 * d, bottom = H - m - 74 * d, mid = H / 2;
        for (int side = 0; side < 2; side++) {
            c.save();
            if (side == 1) {
                c.translate(W, 0);
                c.scale(-1, 1);
            }
            garland(c, x, top, x, mid - 26 * d, 1);
            garland(c, x, bottom, x, mid + 26 * d, -1);
            rosette(c, x, mid);
            c.restore();
        }
    }

    /** Faint repeating gold lozenges and dots, like a damask wall covering. */
    private void damask(Canvas c, float W, float H) {
        float step = 46 * d;
        Path lz = new Path();
        p.setColor(0x0fe2b965);
        for (float y = 0; y < H + step; y += step) {
            boolean odd = ((int) (y / step)) % 2 == 1;
            for (float x = odd ? step / 2 : 0; x < W + step; x += step) {
                lz.reset();
                lz.moveTo(x, y - 9 * d);
                lz.quadTo(x + 3 * d, y - 3 * d, x + 9 * d, y);
                lz.quadTo(x + 3 * d, y + 3 * d, x, y + 9 * d);
                lz.quadTo(x - 3 * d, y + 3 * d, x - 9 * d, y);
                lz.quadTo(x - 3 * d, y - 3 * d, x, y - 9 * d);
                c.drawPath(lz, p);
                c.drawCircle(x + step / 2, y, 1.4f * d, p);
            }
        }
    }

    /** Baroque corner: two curling acanthus scrolls, a few leaves and a gold bead. */
    private void scroll(Canvas c) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setShader(Ornament.gold(0, 0, 60 * d, 60 * d));
        p.setStrokeWidth(2.4f * d);
        Path s = new Path();
        s.moveTo(4 * d, 62 * d);
        s.cubicTo(4 * d, 22 * d, 22 * d, 4 * d, 62 * d, 4 * d);
        c.drawPath(s, p);
        p.setStrokeWidth(1.8f * d);
        Path a = new Path();
        a.moveTo(14 * d, 46 * d);
        a.cubicTo(14 * d, 24 * d, 30 * d, 16 * d, 38 * d, 26 * d);
        a.cubicTo(43 * d, 33 * d, 34 * d, 40 * d, 29 * d, 34 * d);
        c.drawPath(a, p);
        Path b = new Path();
        b.moveTo(46 * d, 14 * d);
        b.cubicTo(24 * d, 14 * d, 16 * d, 30 * d, 26 * d, 38 * d);
        c.drawPath(b, p);
        p.setStyle(Paint.Style.FILL);
        leaf(c, 20 * d, 20 * d, 225, 16 * d);
        leaf(c, 62 * d, 4 * d, 80, 13 * d);
        leaf(c, 4 * d, 62 * d, 190, 13 * d);
        p.setShader(Ornament.gold(0, 0, 10 * d, 10 * d));
        c.drawCircle(13 * d, 13 * d, 3.6f * d, p);
        p.setShader(null);
        p.setColor(0xff7b1e3c);
        c.drawCircle(13 * d, 13 * d, 1.6f * d, p);
    }

    /** A laurel branch growing from (x0,y0) towards (x1,y1), bowing slightly inwards. */
    private void garland(Canvas c, float x0, float y0, float x1, float y1, int dir) {
        float len = Math.abs(y1 - y0);
        if (len < 40 * d) return;
        float bow = 7 * d;
        int n = Math.max(6, (int) (len / (13 * d)));
        // stem
        Path stem = new Path();
        stem.moveTo(x0, y0);
        stem.quadTo(x0 + bow * 2, (y0 + y1) / 2, x1, y1);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(1.6f * d);
        p.setShader(Ornament.gold(x0 - 5 * d, y0, x0 + 5 * d, y1));
        c.drawPath(stem, p);
        p.setStyle(Paint.Style.FILL);
        PathMeasure pm = new PathMeasure(stem, false);
        float total = pm.getLength();
        float[] pos = new float[2], tan = new float[2];
        for (int k = 0; k < n; k++) {
            float t = (k + .5f) / n;
            pm.getPosTan(total * t, pos, tan);
            float angle = (float) Math.toDegrees(Math.atan2(tan[1], tan[0])) + 90; // leaf points along growth
            float size = (12 + 7 * (float) Math.sin(Math.PI * Math.min(1, t * 1.15f))) * d;
            float spread = 38 + (k % 3) * 4;
            leaf(c, pos[0], pos[1], angle - spread, size);
            leaf(c, pos[0], pos[1], angle + spread, size * .94f);
            if (k % 3 == 1) berry(c, pos[0] + 6 * d, pos[1] + dir * 2 * d);
        }
        // tip leaf
        pm.getPosTan(total, pos, tan);
        leaf(c, pos[0], pos[1], (float) Math.toDegrees(Math.atan2(tan[1], tan[0])) + 90, 14 * d);
    }

    private void leaf(Canvas c, float x, float y, float angleDeg, float size) {
        c.save();
        c.translate(x, y);
        c.rotate(angleDeg + 180);
        c.scale(size, size);
        // soft shadow under the leaf
        p.setShader(null);
        p.setColor(0x55000000);
        c.save();
        c.translate(.05f, .06f);
        c.drawPath(leaf, p);
        c.restore();
        p.setShader(leafShade);
        c.drawPath(leaf, p);
        // midrib
        p.setShader(null);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(.035f);
        p.setColor(0xaa6e4829);
        c.drawLine(0, -.05f, 0, -.85f, p);
        p.setStyle(Paint.Style.FILL);
        c.restore();
    }

    private void berry(Canvas c, float x, float y) {
        p.setShader(new RadialGradient(x - 1.2f * d, y - 1.2f * d, 4 * d,
                new int[]{0xfffff1c4, 0xffd2a75c, 0xff7a5326}, null, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, 2.9f * d, p);
        p.setShader(null);
    }

    /** Jewelled rosette where the two garlands meet. */
    private void rosette(Canvas c, float x, float y) {
        for (int k = 0; k < 8; k++) leaf(c, x, y, k * 45, 15 * d);
        p.setShader(new RadialGradient(x - 2 * d, y - 2 * d, 10 * d,
                new int[]{0xfffff1c4, 0xffd2a75c, 0xff7a5326}, null, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, 7.5f * d, p);
        p.setShader(new RadialGradient(x - 1.5f * d, y - 1.5f * d, 5 * d,
                new int[]{0xffff8fb0, 0xffb0174a, 0xff4e0820}, null, Shader.TileMode.CLAMP));
        c.drawCircle(x, y, 4.2f * d, p);
        p.setShader(null);
    }

    @Override public void setAlpha(int a) { p.setAlpha(a); }
    @Override public void setColorFilter(ColorFilter f) { p.setColorFilter(f); }
    @Override public int getOpacity() { return PixelFormat.OPAQUE; }
}
