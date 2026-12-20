package fr.mysterecolor.royal;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * The colouring page. Paint is stored as one palette number per pixel, so
 * progress is exact, custom colours can change at any time, and saving is a
 * small compressed array instead of millions of stroke points.
 */
final class ColoringView extends View {
    enum Tool { BRUSH, ERASER, MINI }  // MINI : pinceau mini-case, reste dans la case touchée
    enum Guard { NUMBER, CELL, FREE }

    interface Listener {
        void onProgress(float fraction);
        void onNumberTapped(int colorIndex);
        /** Double toucher du doigt sur une case : prendre directement son feutre. */
        void onNumberPicked(int colorIndex);
        /** L'outil a changé depuis le S Pen (double appui sur le bouton). */
        void onToolChanged(Tool tool);
        void onFillRefused();
        void onCompleted();
        void onChanged();
        /** S Pen hovering over a cell: its number (palette index), or -1 when away. */
        void onHover(int colorIndex);
    }

    final Art art;
    final byte[] paint;               // 0 = blank, k = palette index k-1
    int[] colors;                     // colours shown (exact or custom)
    int selected = 0;
    Tool tool = Tool.BRUSH;
    Guard guard = Guard.FREE; // no protection: the colour goes wherever the pen goes
    float brushDp = 14;
    boolean highlight = false;
    boolean showResult = false;       // "Après" preview
    boolean linesAlways = false;      // option: keep cell outlines visible under the colour
    Listener listener;

    /** The colour is kept twice as fine as the drawing (pw x ph), so thin strokes keep an even width. */
    final int pw, ph;
    private final int[] regionCorrect;
    final int[] colorCorrect;
    private long correctTotal;
    private final boolean[] regionDone;
    private boolean completedNotified;

    private final Tiles paintTiles, lineTiles;
    /** Stroke recording for the replay film (null on the test page). */
    Film film;
    /** Time actually spent colouring, and strokes made, since the page opened. */
    long activeMs;
    int strokeCount;
    private long lastStrokeEnd;
    private final RectF hiVisible = new RectF();
    private Tiles hiliteTiles, resultTiles;
    private final byte[] lines;       // line opacity per pixel

    private final Matrix matrix = new Matrix(), inverse = new Matrix();
    private float scale = 1, minScale = 0.1f, maxScale = 30;
    private boolean fitted;
    private final RectF visible = new RectF();
    private final float density;

    private final Paint tilePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint linePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint hilitePaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint paperPaint = new Paint();
    private final Paint framePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint numberPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final Paint cursorPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    // label buckets for fast lookup of visible numbers
    private static final int BUCKET = 128;
    private final int bucketCols, bucketRows;
    private final int[][] buckets;

    // dirty rectangle of pending paint changes
    private int dx0 = Integer.MAX_VALUE, dy0 = Integer.MAX_VALUE, dx1 = -1, dy1 = -1;
    private int lx0 = Integer.MAX_VALUE, ly0 = Integer.MAX_VALUE, lx1 = -1, ly1 = -1;

    // undo
    private final History history = new History();

    ColoringView(Context c, Art art, byte[] savedPaint, int[] colors) {
        super(c);
        this.art = art;
        this.colors = colors.clone();
        density = getResources().getDisplayMetrics().density;
        pw = art.w * G;
        ph = art.h * G;
        paint = savedPaint != null ? savedPaint : new byte[pw * ph];
        regionCorrect = new int[art.regions + 1];
        regionDone = new boolean[art.regions + 1];
        colorCorrect = new int[art.palette.length];
        lines = new byte[art.w * art.h];
        for (int i = 0; i < paint.length; i++) {
            int v = paint[i] & 0xff;
            if (v == 0) continue;
            int r = art.region(artIndex(i)), t = art.colorOf(r);
            if (v - 1 == t) {
                regionCorrect[r]++;
                colorCorrect[t]++;
                correctTotal++;
            }
        }
        for (int r = 1; r <= art.regions; r++) regionDone[r] = isDone(r);
        computeLines(0, 0, art.w, art.h);
        rbnd = markRegionEdges();
        edge = new byte[pw * ph];
        markEdges(0, 0, pw, ph);
        buildShades();
        paintTiles = new Tiles(pw, ph, Bitmap.Config.ARGB_8888);
        paintTiles.refreshAll(this::hiPixel);
        lineTiles = new Tiles(art.w, art.h, Bitmap.Config.ALPHA_8);
        lineTiles.refreshAll(i -> (lines[i] & 0xff) << 24);

        bucketCols = (art.w + BUCKET - 1) / BUCKET;
        bucketRows = (art.h + BUCKET - 1) / BUCKET;
        int[] counts = new int[bucketCols * bucketRows];
        for (int r = 1; r <= art.regions; r++) counts[bucketOf(r)]++;
        buckets = new int[counts.length][];
        for (int b = 0; b < counts.length; b++) buckets[b] = new int[counts[b]];
        int[] fill = new int[counts.length];
        for (int r = 1; r <= art.regions; r++) {
            int b = bucketOf(r);
            buckets[b][fill[b]++] = r;
        }

        paperPaint.setColor(Theme.PAPER);
        linePaint.setColor(0xff7d6c78);
        hilitePaint.setColor(0xffe0b45c);
        hilitePaint.setAlpha(110);
        framePaint.setStyle(Paint.Style.STROKE);
        framePaint.setColor(Theme.GOLD);
        numberPaint.setTextAlign(Paint.Align.CENTER);
        numberPaint.setTypeface(Theme.SANS);
        cursorPaint.setStyle(Paint.Style.STROKE);
        cursorPaint.setStrokeWidth(1.5f * density);
        completedNotified = progress() >= 0.999f;
        setLayerType(LAYER_TYPE_HARDWARE, null);
    }

    private int bucketOf(int r) {
        int bx = Math.min(bucketCols - 1, Math.max(0, art.labelX[r] / BUCKET));
        int by = Math.min(bucketRows - 1, Math.max(0, art.labelY[r] / BUCKET));
        return by * bucketCols + bx;
    }

    // ------------------------------------------------------------ rendering
    //
    // The colour layer is drawn at twice the image resolution. Where two colours meet, each
    // display pixel lets the 4x4 nearest image pixels vote for their colour (closer ones weigh
    // more): the border then follows a smooth curve instead of the pixel staircase. Works on
    // every Android version, on the main processor.

    private static final int F = 2, G = 2, LEVELS = 16, GRAIN = 256;

    /** The drawing pixel that holds colour pixel fi. */
    private int artIndex(int fi) {
        return ((fi / pw) >> 1) * art.w + ((fi % pw) >> 1);
    }
    /** 0 = peinture, 1 = feutre, 2 = crayon. */
    private int renderMode = initialRenderMode;
    /** Look used by the next page that opens (the last one chosen). */
    static int initialRenderMode = 1;
    /** edge[i] != 0: a different colour lies within 2 pixels, so the smooth vote is needed. */
    private byte[] edge;
    /** shades[(colour) * LEVELS + grain]: the colour with the texture of the chosen look. */
    private int[] shades;
    private static final byte[] FELT = makeGrain(1), PENCIL = makeGrain(2);
    /** Vote weights for the 2x2 positions of a display pixel inside an image pixel. */
    private static final float[][] VOTE = new float[4][16];
    static {
        for (int sy = 0; sy < 2; sy++)
            for (int sx = 0; sx < 2; sx++) {
                float fx = sx == 0 ? 0.75f : 0.25f, fy = sy == 0 ? 0.75f : 0.25f;
                float[] w = VOTE[sy * 2 + sx];
                float tot = 0;
                for (int dy = -1; dy <= 2; dy++)
                    for (int dx = -1; dx <= 2; dx++) {
                        float ex = dx - fx, ey = dy - fy;
                        float v = (float) Math.exp(-(ex * ex + ey * ey) * 0.69f);
                        w[(dy + 1) * 4 + dx + 1] = v;
                        tot += v;
                    }
                for (int k = 0; k < 16; k++) w[k] /= tot;
            }
    }

    /** Tileable texture: 1 = soft felt-tip streaks, 2 = pencil grain. Values 0..LEVELS-1. */
    private static byte[] makeGrain(int kind) {
        int n = GRAIN;
        float[] g = new float[n * n];
        java.util.Random rnd = new java.util.Random(kind * 31 + 7);
        int strokes = kind == 1 ? 1800 : 9000;
        for (int k = 0; k < strokes; k++) {
            float x = rnd.nextFloat() * n, y = rnd.nextFloat() * n;
            double ang = Math.toRadians((kind == 1 ? 35 : 58) + rnd.nextGaussian() * (kind == 1 ? 3 : 8));
            float dx = (float) Math.cos(ang), dy = (float) Math.sin(ang);
            int len = kind == 1 ? 30 + rnd.nextInt(60) : 4 + rnd.nextInt(10);
            float v = kind == 1 ? 0.05f + rnd.nextFloat() * 0.10f : 0.12f + rnd.nextFloat() * 0.25f;
            for (int t = 0; t < len; t++) {
                int xi = Math.floorMod((int) (x + dx * t), n), yi = Math.floorMod((int) (y + dy * t), n);
                g[yi * n + xi] += v;
                if (kind == 1) g[Math.floorMod(yi + 1, n) * n + xi] += v * 0.6f; // wider, softer streak
            }
        }
        byte[] out = new byte[n * n];
        for (int i = 0; i < out.length; i++) {
            float v = g[i] + rnd.nextFloat() * (kind == 1 ? 0.03f : 0.10f);
            out[i] = (byte) Math.min(LEVELS - 1, (int) (v / 0.5f * (LEVELS - 1)));
        }
        return out;
    }

    private void buildShades() {
        shades = new int[colors.length * LEVELS];
        int pr = Color.red(Theme.PAPER), pg = Color.green(Theme.PAPER), pb = Color.blue(Theme.PAPER);
        for (int c = 0; c < colors.length; c++) {
            int r = Color.red(colors[c]), g = Color.green(colors[c]), b = Color.blue(colors[c]);
            for (int l = 0; l < LEVELS; l++) {
                float t = (float) l / (LEVELS - 1);
                int rr = r, gg = g, bb = b;
                if (renderMode == 1) {          // felt-tip: a little more ink along the streaks
                    float k = 1f - 0.16f * t;
                    rr = Math.round(r * k); gg = Math.round(g * k); bb = Math.round(b * k);
                } else if (renderMode == 2) {   // pencil: paper showing through the grain
                    float k = 0.55f * t;
                    rr = Math.round(r + (pr - r) * k); gg = Math.round(g + (pg - g) * k); bb = Math.round(b + (pb - b) * k);
                }
                shades[c * LEVELS + l] = Color.rgb(rr, gg, bb);
            }
        }
    }

    void setRenderMode(int mode) {
        if (mode == renderMode) return;
        renderMode = mode;
        initialRenderMode = mode;
        buildShades();
        paintTiles.refreshAll(this::hiPixel);
        invalidate();
    }

    int renderMode() {
        return renderMode;
    }

    private int shade(int v, int u, int w) {
        if (renderMode == 0) return colors[v - 1];
        byte[] g = renderMode == 1 ? FELT : PENCIL;
        return shades[(v - 1) * LEVELS + g[((w & (GRAIN - 1)) << 8) | (u & (GRAIN - 1))]];
    }

    /** Marks image pixels near a colour change in [x0,x1)×[y0,y1), widened as needed. */
    private void markEdges(int x0, int y0, int x1, int y1) {
        int w = pw, h = ph;
        x0 = Math.max(0, x0 - 3); y0 = Math.max(0, y0 - 3);
        x1 = Math.min(w, x1 + 3); y1 = Math.min(h, y1 + 3);
        for (int y = y0; y < y1; y++) {
            int ya = Math.max(0, y - 2), yb = Math.min(h - 1, y + 2);
            for (int x = x0; x < x1; x++) {
                int xa = Math.max(0, x - 2), xb = Math.min(w - 1, x + 2);
                byte c = paint[y * w + x];
                byte e = 0;
                outer:
                for (int yy = ya; yy <= yb; yy++) {
                    int row = yy * w;
                    for (int xx = xa; xx <= xb; xx++)
                        if (paint[row + xx] != c) { e = 1; break outer; }
                }
                edge[y * w + x] = e;
            }
        }
    }

    /** One display pixel of the colour layer: the colour grid itself. */
    private int hiPixel(int j) {
        int own = paint[j] & 0xff;
        return own == 0 ? 0 : shade(own, j % pw, j / pw);
    }

    private int at(int x, int y) {
        x = x < 0 ? 0 : (x >= pw ? pw - 1 : x);
        y = y < 0 ? 0 : (y >= ph ? ph - 1 : y);
        return paint[y * pw + x] & 0xff;
    }

    /** Redraws the colour layer for the image rectangle [x0,x1)×[y0,y1). */
    private void refreshPaint(int x0, int y0, int x1, int y1) {
        markEdges(x0, y0, x1, y1);
        paintTiles.refresh(this::hiPixel, x0, y0, x1, y1);
    }

    /** The colouring as an image, for the comparison with the original. */
    Bitmap snapshot(int maxSide) {
        float f = Math.min(1f, (float) maxSide / Math.max(art.w, art.h));
        int w = Math.max(1, Math.round(art.w * f)), h = Math.max(1, Math.round(art.h * f));
        int[] px = new int[w * h];
        for (int y = 0; y < h; y++) {
            int sy = Math.min(art.h - 1, (int) (y / f));
            for (int x = 0; x < w; x++) {
                int sx = Math.min(art.w - 1, (int) (x / f));
                int v = paint[(sy * G) * pw + sx * G] & 0xff;
                px[y * w + x] = v == 0 ? Theme.PAPER : colors[v - 1];
            }
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888);
    }

    private boolean isDone(int r) {
        int a = art.area[r] * G * G, c = regionCorrect[r];
        return a - c <= Math.max(G * G, a * 6 / 100);
    }

    float progress() {
        return (float) correctTotal / ((long) pw * ph);
    }

    float colorProgress(int k) {
        return art.colorArea[k] == 0 ? 1 : (float) colorCorrect[k] / (art.colorArea[k] * (G * G));
    }

    // ------------------------------------------------------------------ lines

    /**
     * Mosaic lines vanish as soon as colour is laid: a correctly coloured pixel (or any pixel
     * of a finished cell) never shows a line, so the picture appears without the mosaic.
     * Cells not yet coloured keep a clean one-pixel outline.
     */
    private void computeLines(int x0, int y0, int x1, int y1) {
        x0 = Math.max(0, x0);
        y0 = Math.max(0, y0);
        x1 = Math.min(art.w, x1);
        y1 = Math.min(art.h, y1);
        int w = art.w, h = art.h;
        for (int y = y0; y < y1; y++) {
            int i = y * w + x0;
            for (int x = x0; x < x1; x++, i++) {
                int v = 0;
                if (!covered(i)) {
                    int r = art.region(i);
                    if ((x + 1 < w && art.region(i + 1) != r) || (y + 1 < h && art.region(i + w) != r)) v = 200;
                    else if ((x > 0 && art.region(i - 1) != r && covered(i - 1))
                            || (y > 0 && art.region(i - w) != r && covered(i - w))) v = 200;
                }
                lines[i] = (byte) v;
            }
        }
    }

    /** Like on paper: wherever colour is laid, the printed outline disappears under it. */
    private boolean covered(int i) {
        if (linesAlways) return false;
        int f = ((i / art.w) * G) * pw + (i % art.w) * G;
        return paint[f] != 0 || paint[f + 1] != 0 || paint[f + pw] != 0 || paint[f + pw + 1] != 0;
    }

    void setLinesAlways(boolean on) {
        linesAlways = on;
        computeLines(0, 0, art.w, art.h);
        lineTiles.refreshAll(i -> (lines[i] & 0xff) << 24);
        sharpAll();
        invalidate();
    }

    // ------------------------------------------------------------ painting

    private int sx0, sy0, sx1, sy1; // zone touchée par le trait en cours (grille fine)

    private void set(int i, int value) {
        int old = paint[i] & 0xff;
        if (old == value) return;
        int x = i % pw, y = i / pw;
        if (x < sx0) sx0 = x;
        if (x > sx1) sx1 = x;
        if (y < sy0) sy0 = y;
        if (y > sy1) sy1 = y;
        history.record(i, (byte) old, (byte) value);
        apply(i, value);
    }

    private void apply(int i, int value) {
        value &= 0xff;
        int old = paint[i] & 0xff;
        int r = art.region(artIndex(i)), t = art.colorOf(r) + 1;
        if (old == t) {
            regionCorrect[r]--;
            colorCorrect[t - 1]--;
            correctTotal--;
        }
        if (value == t) {
            regionCorrect[r]++;
            colorCorrect[t - 1]++;
            correctTotal++;
        }
        paint[i] = (byte) value;
        int x = i % pw, y = i / pw;
        if (x < dx0) dx0 = x;
        if (x > dx1) dx1 = x;
        if (y < dy0) dy0 = y;
        if (y > dy1) dy1 = y;
        boolean done = isDone(r);
        if (done != regionDone[r]) {
            regionDone[r] = done;
            lx0 = Math.min(lx0, art.minX[r] - 1);
            ly0 = Math.min(ly0, art.minY[r] - 1);
            lx1 = Math.max(lx1, art.maxX[r] + 1);
            ly1 = Math.max(ly1, art.maxY[r] + 1);
        }
    }

    private boolean allowed(int i, int startRegion) {
        if (fillMicro && tool != Tool.ERASER) {
            // une micro-case touchée par le feutre prend sa propre couleur, jamais celle du feutre
            int r = art.region(artIndex(i));
            if (art.area[r] <= MICRO_AREA) {
                if (r != lastQueued && microCount < microQueue.length) {
                    microQueue[microCount++] = r;
                    lastQueued = r;
                }
                return false;
            }
        }
        if (tool == Tool.MINI) return art.region(artIndex(i)) == startRegion;
        switch (guard) {
            case NUMBER: return art.colorOf(art.region(artIndex(i))) == selected;
            case CELL: return art.region(artIndex(i)) == startRegion;
            default: return true;
        }
    }

    private void stamp(float cx, float cy, float radius, int value, int startRegion) {
        // on the colour grid, twice as fine as the drawing
        cx *= G;
        cy *= G;
        radius *= G;
        int r = (int) Math.ceil(radius);
        int x0 = Math.max(0, (int) (cx - r)), x1 = Math.min(pw - 1, (int) (cx + r));
        int y0 = Math.max(0, (int) (cy - r)), y1 = Math.min(ph - 1, (int) (cy + r));
        float r2 = radius * radius;
        int ccx = (int) cx, ccy = (int) cy; // le point visé est toujours colorié, même au plus fin
        if (ccx >= 0 && ccy >= 0 && ccx < pw && ccy < ph && allowed(ccy * pw + ccx, startRegion)) set(ccy * pw + ccx, value);
        for (int y = y0; y <= y1; y++) {
            float dy = y + .5f - cy;
            int row = y * pw;
            for (int x = x0; x <= x1; x++) {
                float dx = x + .5f - cx;
                if (dx * dx + dy * dy > r2) continue;
                int i = row + x;
                if (allowed(i, startRegion)) set(i, value);
            }
        }
    }

    private void fillRegion(int region, int value) {
        for (int y = art.minY[region]; y <= art.maxY[region]; y++) {
            int i = y * art.w + art.minX[region];
            for (int x = art.minX[region]; x <= art.maxX[region]; x++, i++)
                if (art.region(i) == region) {
                    int f = (y * G) * pw + x * G;
                    set(f, value);
                    set(f + 1, value);
                    set(f + pw, value);
                    set(f + pw + 1, value);
                }
        }
    }

    /** Pushes pending changes to the screen tiles. */
    private void flush() {
        if (dx1 >= 0) {
            // lines follow the colour pixel by pixel
            int ax0 = dx0 / G, ay0 = dy0 / G, ax1 = dx1 / G, ay1 = dy1 / G; // in drawing pixels
            lx0 = Math.min(lx0, ax0 - 1);
            ly0 = Math.min(ly0, ay0 - 1);
            lx1 = Math.max(lx1, ax1 + 1);
            ly1 = Math.max(ly1, ay1 + 1);
            refreshPaint(dx0, dy0, dx1 + 1, dy1 + 1);
            if (hiliteTiles != null) hiliteTiles.refresh(this::hilitePixel, ax0, ay0, ax1 + 1, ay1 + 1);
            sharpDirty(ax0 - 3, ay0 - 3, ax1 + 4, ay1 + 4); // the smoothing reaches around a change
            dx0 = dy0 = Integer.MAX_VALUE;
            dx1 = dy1 = -1;
        }
        if (lx1 >= 0) {
            computeLines(lx0, ly0, lx1 + 1, ly1 + 1);
            lineTiles.refresh(i -> (lines[i] & 0xff) << 24, lx0, ly0, lx1 + 1, ly1 + 1);
            lx0 = ly0 = Integer.MAX_VALUE;
            lx1 = ly1 = -1;
        }
        invalidate();
        if (listener != null) {
            listener.onProgress(progress());
            listener.onChanged();
            if (!completedNotified && progress() >= 0.999f) {
                completedNotified = true;
                listener.onCompleted();
            }
        }
    }

    // ------------------------------------------------------------ options

    void setColors(int[] c) {
        colors = c.clone();
        buildShades();
        paintTiles.refreshAll(this::hiPixel);
        sharpAll();
        invalidate();
    }

    void select(int k) {
        selected = k;
        if (highlight) {
            rebuildHilite();
            sharpAll();
        }
        invalidate();
    }

    void setHighlight(boolean on) {
        highlight = on;
        if (on) rebuildHilite();
        else hiliteTiles = null; // dropped, not recycled: the last frame may still use it
        sharpAll();
        invalidate();
    }

    /** Option : le repérage s'efface autour du trait pendant que le S Pen colorie. */
    boolean hideHiliteWhilePainting = false;
    private boolean hideHiliteNow;
    private static final int HILITE_PAPER = mix(Theme.PAPER | 0xff000000, 0xe0b45c, 110 / 255f);

    /** Couleur du papier à cet endroit : beige si la case est repérée. */
    private int paperAt(int ai) {
        if (highlight && !hideHiliteNow && art.colorOf(art.region(ai)) == selected) return HILITE_PAPER;
        return Theme.PAPER;
    }

    private int inkAt(int v, int ai) {
        return v == 0 ? paperAt(ai) : colors[v - 1];
    }

    private int hilitePixel(int i) {
        int r = art.region(i);
        if (art.colorOf(r) != selected) return 0;
        int f = ((i / art.w) * G) * pw + (i % art.w) * G;
        byte s1 = (byte) (selected + 1);
        // le beige ne teinte que le papier encore blanc : jamais par-dessus la couleur
        return paint[f] == 0 && paint[f + 1] == 0 && paint[f + pw] == 0 && paint[f + pw + 1] == 0 ? 0xff000000 : 0;
    }

    private void rebuildHilite() {
        if (hiliteTiles == null) hiliteTiles = new Tiles(art.w, art.h, Bitmap.Config.ALPHA_8);
        hiliteTiles.refreshAll(this::hilitePixel);
    }

    void setShowResult(boolean on) {
        showResult = on;
        if (on && resultTiles == null) {
            resultTiles = new Tiles(art.w, art.h, Bitmap.Config.ARGB_8888);
            resultTiles.refreshAll(i -> colors[art.colorOf(art.region(i))]);
        } else if (!on) {
            resultTiles = null;
        }
        invalidate();
    }

    boolean undo() {
        History.Step s = history.undo();
        if (s == null) return false;
        if (film != null) film.undo();
        for (int k = s.count - 1; k >= 0; k--) apply(s.index[k], s.before[k]);
        flush();
        return true;
    }

    boolean redo() {
        History.Step s = history.redo();
        if (s == null) return false;
        if (film != null) film.redo();
        for (int k = 0; k < s.count; k++) apply(s.index[k], s.after[k]);
        flush();
        return true;
    }

    /** Test page only: colours every cell correctly, cell by cell, in ~4 s. */
    void autoFill() {
        final int n = art.regions;
        final Integer[] order = new Integer[n];
        for (int r = 1; r <= n; r++) order[r - 1] = r;
        java.util.Arrays.sort(order, (a, b) -> Integer.compare(art.labelY[a] * 4 + art.labelX[a] / 512, art.labelY[b] * 4 + art.labelX[b] / 512));
        history.begin();
        ValueAnimator anim = ValueAnimator.ofInt(0, n);
        anim.setDuration(4000);
        anim.setInterpolator(new LinearInterpolator());
        final int[] done = {0};
        anim.addUpdateListener(a -> {
            int upto = (int) a.getAnimatedValue();
            while (done[0] < upto) {
                int r = order[done[0]++];
                fillRegion(r, art.colorOf(r) + 1);
            }
            flush();
            if (upto >= n) history.end();
        });
        anim.start();
    }

    // ------------------------------------------------------------ sharp zoom

    /** From this zoom on, the visible part is redrawn at screen resolution. */
    private static final float SHARP_FROM = 1.6f;
    private static final int LINE_RGB = 0x7d6c78;
    /** Outline width: margin of the cell vote below which a pixel is on the outline. */
    private static final float LINE_T = 0.34f, LINE_S = 0.13f;
    /** Vote weights for a point at fractional position (16 steps per axis) inside its 4x4 neighbourhood. */
    private static final float[][] WT = new float[256][16];
    static {
        for (int qy = 0; qy < 16; qy++)
            for (int qx = 0; qx < 16; qx++) {
                float fx = (qx + 0.5f) / 16f, fy = (qy + 0.5f) / 16f;
                float[] w = WT[qy * 16 + qx];
                float tot = 0;
                for (int dy = -1; dy <= 2; dy++)
                    for (int dx = -1; dx <= 2; dx++) {
                        float ex = dx - fx, ey = dy - fy;
                        float v = (float) Math.exp(-(ex * ex + ey * ey) * 0.69f);
                        w[(dy + 1) * 4 + dx + 1] = v;
                        tot += v;
                    }
                for (int k = 0; k < 16; k++) w[k] /= tot;
            }
    }

    /** rbnd[i] != 0: another cell lies within 2 pixels. */
    private byte[] rbnd;
    private Sharp sharp, sharpPrev;
    private final RectF pageVisible = new RectF(), tileDst = new RectF();
    private final Paint sharpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Runnable sharpRebuild = this::rebuildSharp;
    private int[] sharpBuf = new int[Sharp.SIZE * Sharp.SIZE];

    private byte[] markRegionEdges() {
        int w = art.w, h = art.h;
        byte[] near = new byte[w * h], out = new byte[w * h];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                int i = y * w + x, r = art.region(i);
                if ((x + 1 < w && art.region(i + 1) != r) || (y + 1 < h && art.region(i + w) != r)) {
                    near[i] = 1;
                    if (x + 1 < w) near[i + 1] = 1;
                    if (y + 1 < h) near[i + w] = 1;
                }
            }
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                byte e = 0;
                outer:
                for (int yy = Math.max(0, y - 2); yy <= Math.min(h - 1, y + 2); yy++)
                    for (int xx = Math.max(0, x - 2); xx <= Math.min(w - 1, x + 2); xx++)
                        if (near[yy * w + xx] != 0) { e = 1; break outer; }
                out[y * w + x] = e;
            }
        return out;
    }

    private static int mix(int under, int rgb, float a) {
        int r = (under >> 16) & 0xff, g = (under >> 8) & 0xff, b = under & 0xff;
        r += Math.round((((rgb >> 16) & 0xff) - r) * a);
        g += Math.round((((rgb >> 8) & 0xff) - g) * a);
        b += Math.round(((rgb & 0xff) - b) * a);
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    private int ink(int v) {
        return v == 0 ? Theme.PAPER : colors[v - 1];
    }

    /** The page at one point (image coordinates), colour, spotting tint and outline together. */
    private int sharpPixel(float px, float py) {
        int w = art.w, h = art.h;
        int ax = Math.min(w - 1, Math.max(0, (int) px)), ay = Math.min(h - 1, Math.max(0, (int) py));
        int ai = ay * w + ax;
        // colour: vote on the fine colour grid
        float qpx = px * G, qpy = py * G;
        int fx = Math.min(pw - 1, Math.max(0, (int) qpx)), fy = Math.min(ph - 1, Math.max(0, (int) qpy));
        int fi = fy * pw + fx;
        float gx = qpx - 0.5f, gy = qpy - 0.5f;
        int ix = (int) Math.floor(gx), iy = (int) Math.floor(gy);
        int qx = Math.min(15, (int) ((gx - ix) * 16)), qy = Math.min(15, (int) ((gy - iy) * 16));
        float[] wt = WT[qy * 16 + qx];
        int col;
        if (edge[fi] == 0) col = inkAt(paint[fi] & 0xff, ai);
        else {
            // smooth vote among the colours of the four nearest pixels
            int c0 = at(ix, iy), c1 = at(ix + 1, iy), c2 = at(ix, iy + 1), c3 = at(ix + 1, iy + 1);
            float s0 = 0, s1 = 0, s2 = 0, s3 = 0;
            for (int dy = -1; dy <= 2; dy++)
                for (int dx = -1; dx <= 2; dx++) {
                    int c = at(ix + dx, iy + dy);
                    float wv = wt[(dy + 1) * 4 + dx + 1];
                    if (c == c0) s0 += wv;
                    if (c == c1) s1 += wv;
                    if (c == c2) s2 += wv;
                    if (c == c3) s3 += wv;
                }
            int best = c0; float bs = s0;
            if (s1 > bs) { best = c1; bs = s1; }
            if (s2 > bs) { best = c2; bs = s2; }
            if (s3 > bs) { best = c3; bs = s3; }
            int sec = -1; float ss = -1;
            if (c0 != best && s0 > ss) { sec = c0; ss = s0; }
            if (c1 != best && s1 > ss) { sec = c1; ss = s1; }
            if (c2 != best && s2 > ss) { sec = c2; ss = s2; }
            if (c3 != best && s3 > ss) { sec = c3; ss = s3; }
            col = inkAt(best, ai) | 0xff000000;
            if (sec >= 0) {
                float t = 0.5f + 0.5f * Math.min(1f, (bs - ss) / 0.22f);
                col = mix(inkAt(sec, ai), col, t);
            }
        }
        col |= 0xff000000;
        if (rbnd[ai] != 0 && (linesAlways || paint[fi] == 0)) {
            // outline: vote on the drawing's own grid
            gx = px - 0.5f;
            gy = py - 0.5f;
            ix = (int) Math.floor(gx);
            iy = (int) Math.floor(gy);
            qx = Math.min(15, (int) ((gx - ix) * 16));
            qy = Math.min(15, (int) ((gy - iy) * 16));
            wt = WT[qy * 16 + qx];
            int c0 = reg(ix, iy), c1 = reg(ix + 1, iy), c2 = reg(ix, iy + 1), c3 = reg(ix + 1, iy + 1);
            {
                float s0 = 0, s1 = 0, s2 = 0, s3 = 0;
                for (int dy = -1; dy <= 2; dy++)
                    for (int dx = -1; dx <= 2; dx++) {
                        int c = reg(ix + dx, iy + dy);
                        float wv = wt[(dy + 1) * 4 + dx + 1];
                        if (c == c0) s0 += wv;
                        if (c == c1) s1 += wv;
                        if (c == c2) s2 += wv;
                        if (c == c3) s3 += wv;
                    }
                int best = c0; float bs = s0;
                if (s1 > bs) { best = c1; bs = s1; }
                if (s2 > bs) { best = c2; bs = s2; }
                if (s3 > bs) { best = c3; bs = s3; }
                float ss = -1;
                if (c0 != best && s0 > ss) ss = s0;
                if (c1 != best && s1 > ss) ss = s1;
                if (c2 != best && s2 > ss) ss = s2;
                if (c3 != best && s3 > ss) ss = s3;
                if (ss >= 0) {
                    float a = (LINE_T - (bs - ss)) / LINE_S;
                    if (a > 0) col = mix(col, LINE_RGB, Math.min(1f, a) * (200 / 255f));
                }
            }
        }
        return col;
    }

    private int reg(int x, int y) {
        x = x < 0 ? 0 : (x >= art.w ? art.w - 1 : x);
        y = y < 0 ? 0 : (y >= art.h ? art.h - 1 : y);
        return art.region(y * art.w + x);
    }

    /** Fills buf with the layer pixels [u0,u1)×[v0,v1) (row length u1-u0). */
    private void sharpFill(Sharp L, int[] buf, int u0, int v0, int u1, int v1) {
        int k = 0;
        for (int v = v0; v < v1; v++) {
            float py = L.oy + (v + 0.5f) / L.z;
            for (int u = u0; u < u1; u++) buf[k++] = sharpPixel(L.ox + (u + 0.5f) / L.z, py);
        }
    }

    private void queueTile(final Sharp L, final int t) {
        L.queued[t] = true;
        final int st = L.stamp[t];
        Sharp.POOL.execute(() -> {
            if (L.dead) return;
            int tw = L.tileW(t), th = L.tileH(t);
            int u0 = (t % L.cols) * Sharp.SIZE, v0 = (t / L.cols) * Sharp.SIZE;
            int[] buf = new int[tw * th];
            try {
                sharpFill(L, buf, u0, v0, u0 + tw, v0 + th);
            } catch (RuntimeException e) {
                // the page changed under us: done again below
            }
            if (L.dead) return;
            // mutable, so strokes can later update it in place
            final Bitmap b = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888);
            b.setPixels(buf, 0, tw, 0, 0, tw, th);
            post(() -> {
                if (L.dead || L != sharp) return;
                if (L.stamp[t] != st) { queueTile(L, t); return; }
                if (L.bmp[t] == null) L.ready++;
                L.bmp[t] = b;
                L.queued[t] = false;
                if (L.complete() && sharpPrev != null) {
                    sharpPrev.recycle();
                    sharpPrev = null;
                }
                invalidate();
            });
        });
    }

    /** Called after each frame: (re)builds the sharp layer once the zoom has settled. */
    private void checkSharp() {
        boolean want = scale >= SHARP_FROM && !showResult && getWidth() > 0 && !pageVisible.isEmpty();
        if (!want) {
            removeCallbacks(sharpRebuild);
            if (sharp != null || sharpPrev != null) dropSharp();
            return;
        }
        if (sharp != null && Math.abs(sharp.z - scale) < scale * 0.01f && sharp.rect.contains(pageVisible)) {
            removeCallbacks(sharpRebuild);
            return;
        }
        removeCallbacks(sharpRebuild);
        postDelayed(sharpRebuild, 140);
    }

    private void rebuildSharp() {
        if (scale < SHARP_FROM || showResult || pageVisible.isEmpty()) return;
        RectF r = new RectF(pageVisible);
        r.inset(-r.width() * 0.12f, -r.height() * 0.12f);
        if (!r.intersect(0, 0, art.w, art.h)) return;
        float z = scale;
        int w = (int) Math.ceil(r.width() * z), h = (int) Math.ceil(r.height() * z);
        if (w <= 0 || h <= 0 || (long) w * h > 12_000_000L) return;
        // keep what is already sharp on screen until the new layer is ready
        if (sharpPrev != null) sharpPrev.recycle();
        sharpPrev = sharp != null && sharp.ready > 0 ? sharp : null;
        if (sharp != null && sharpPrev == null) sharp.recycle();
        if (sharpPrev != null) sharpPrev.dead = true; // no more background work for it
        final Sharp L = new Sharp(r.left, r.top, z, w, h);
        sharp = L;
        // from the centre of the screen outwards
        final float cx = (pageVisible.centerX() - L.ox) * z, cy = (pageVisible.centerY() - L.oy) * z;
        Integer[] order = new Integer[L.bmp.length];
        for (int t = 0; t < order.length; t++) order[t] = t;
        java.util.Arrays.sort(order, (a, b) -> Float.compare(dist(L, a, cx, cy), dist(L, b, cx, cy)));
        for (int t : order) queueTile(L, t);
    }

    private static float dist(Sharp L, int t, float cx, float cy) {
        float x = (t % L.cols + 0.5f) * Sharp.SIZE - cx, y = (t / L.cols + 0.5f) * Sharp.SIZE - cy;
        return x * x + y * y;
    }

    /** Pixels of the image rectangle [x0,x1)×[y0,y1) changed. */
    private void sharpDirty(int x0, int y0, int x1, int y1) {
        if (sharpPrev != null) {
            for (int t = 0; t < sharpPrev.bmp.length; t++) {
                if (sharpPrev.bmp[t] == null) continue;
                sharpPrev.tileRect(t, tileDst);
                if (tileDst.intersects(x0, y0, x1, y1)) sharpPrev.bmp[t] = null;
            }
        }
        Sharp L = sharp;
        if (L == null) return;
        int u0 = Math.max(0, (int) Math.floor((x0 - L.ox) * L.z)), v0 = Math.max(0, (int) Math.floor((y0 - L.oy) * L.z));
        int u1 = Math.min(L.w, (int) Math.ceil((x1 - L.ox) * L.z)), v1 = Math.min(L.h, (int) Math.ceil((y1 - L.oy) * L.z));
        if (u0 >= u1 || v0 >= v1) return;
        boolean small = (long) (u1 - u0) * (v1 - v0) <= 250_000L;
        for (int ty = v0 / Sharp.SIZE; ty <= (v1 - 1) / Sharp.SIZE; ty++)
            for (int tx = u0 / Sharp.SIZE; tx <= (u1 - 1) / Sharp.SIZE; tx++) {
                int t = ty * L.cols + tx;
                L.stamp[t]++;
                Bitmap b = L.bmp[t];
                if (b != null && small && b.isMutable()) {
                    int ox = tx * Sharp.SIZE, oy = ty * Sharp.SIZE;
                    int a0 = Math.max(u0, ox), b0 = Math.max(v0, oy);
                    int a1 = Math.min(u1, ox + b.getWidth()), b1 = Math.min(v1, oy + b.getHeight());
                    int rw = a1 - a0, rh = b1 - b0;
                    if (rw <= 0 || rh <= 0) continue;
                    if (sharpBuf.length < rw * rh) sharpBuf = new int[rw * rh];
                    sharpFill(L, sharpBuf, a0, b0, a1, b1);
                    b.setPixels(sharpBuf, 0, rw, a0 - ox, b0 - oy, rw, rh);
                } else if (!L.queued[t]) {
                    queueTile(L, t);
                }
            }
    }

    /** Everything changed (palette, spotting, outlines): redo the layer, keeping it on screen meanwhile. */
    private void sharpAll() {
        if (sharpPrev != null) {
            sharpPrev.recycle();
            sharpPrev = null;
        }
        Sharp L = sharp;
        if (L == null) return;
        for (int t = 0; t < L.bmp.length; t++) {
            L.stamp[t]++;
            if (!L.queued[t]) queueTile(L, t);
        }
    }

    private void dropSharp() {
        if (sharp != null) sharp.recycle();
        if (sharpPrev != null) sharpPrev.recycle();
        sharp = sharpPrev = null;
    }

    private void clipOutReady(Canvas c, Sharp L) {
        if (L == null) return;
        for (int t = 0; t < L.bmp.length; t++)
            if (L.bmp[t] != null) {
                L.tileRect(t, tileDst);
                c.clipOutRect(tileDst);
            }
    }

    private void drawSharp(Canvas c, Sharp L) {
        for (int t = 0; t < L.bmp.length; t++) {
            Bitmap b = L.bmp[t];
            if (b == null) continue;
            L.tileRect(t, tileDst);
            if (!RectF.intersects(tileDst, visible)) continue;
            c.drawBitmap(b, null, tileDst, sharpPaint);
        }
    }

    // ------------------------------------------------------------ view / gestures

    @Override
    protected void onSizeChanged(int w, int h, int ow, int oh) {
        fit();
    }

    void fit() {
        if (getWidth() == 0) return;
        float pad = 12 * density;
        float s = Math.min((getWidth() - 2 * pad) / art.w, (getHeight() - 2 * pad) / art.h);
        minScale = s * 0.8f;
        maxScale = Math.max(s * 160, 90 * density); // assez pour les micro-cases
        scale = s;
        matrix.setScale(s, s);
        matrix.postTranslate((getWidth() - art.w * s) / 2, (getHeight() - art.h * s) / 2);
        fitted = true;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (!fitted) fit();
        matrix.invert(inverse);
        visible.set(0, 0, getWidth(), getHeight());
        inverse.mapRect(visible);
        c.save();
        c.concat(matrix);
        // gilded mount around the page: a shadow, a broad gold band and a fine inner rule
        float px = density / scale;
        shadowPaint.setColor(0x66000000);
        c.drawRect(-10 * px, -6 * px, art.w + 10 * px, art.h + 14 * px, shadowPaint);
        framePaint.setStyle(Paint.Style.STROKE);
        framePaint.setShader(Ornament.gold(-12 * px, -12 * px, art.w * .25f, art.h * .25f));
        framePaint.setStrokeWidth(5 * px);
        c.drawRect(-7 * px, -7 * px, art.w + 7 * px, art.h + 7 * px, framePaint);
        framePaint.setStrokeWidth(1.2f * px);
        c.drawRect(-2 * px, -2 * px, art.w + 2 * px, art.h + 2 * px, framePaint);
        framePaint.setShader(null);
        c.drawRect(0, 0, art.w, art.h, paperPaint);
        // always smoothed: no hard squares when zooming in
        boolean smooth = true;
        tilePaint.setFilterBitmap(smooth);
        if (showResult && resultTiles != null) {
            resultTiles.draw(c, tilePaint, visible);
        } else {
            Sharp L = sharp;
            pageVisible.set(visible);
            if (!pageVisible.intersect(0, 0, art.w, art.h)) pageVisible.setEmpty();
            boolean full = L != null && L.complete() && L.rect.contains(pageVisible);
            if (!full) {
                c.save();
                clipOutReady(c, L);
                clipOutReady(c, sharpPrev);
                c.save();
                c.scale(1f / F, 1f / F);
                hiVisible.set(visible.left * F, visible.top * F, visible.right * F, visible.bottom * F);
                paintTiles.draw(c, tilePaint, hiVisible);
                c.restore();
                linePaint.setFilterBitmap(smooth);
                linePaint.setAlpha(scale < 0.5f ? 150 : 255);
                lineTiles.draw(c, linePaint, visible);
                c.restore();
                if (sharpPrev != null) {
                    c.save();
                    clipOutReady(c, L);
                    drawSharp(c, sharpPrev);
                    c.restore();
                }
            }
            if (L != null) drawSharp(c, L);
            if (hiliteTiles != null && !hideHiliteNow) {
                c.save();
                clipOutReady(c, L); // dans la zone nette, le beige est déjà dessous la couleur
                hiliteTiles.draw(c, hilitePaint, visible);
                c.restore();
            }
            if (hoverRegion > 0) {
                hoverPaint.setStyle(Paint.Style.STROKE);
                hoverPaint.setStrokeCap(Paint.Cap.ROUND);
                hoverPaint.setAntiAlias(true);
                hoverPaint.setColor(0xff3a1430);                       // liseré sombre dessous
                hoverPaint.setStrokeWidth(4.5f * density / scale);
                c.drawPath(hoverPath, hoverPaint);
                hoverPaint.setColor(0xffe0b04a);                       // contour doré
                hoverPaint.setStrokeWidth(2.5f * density / scale);
                c.drawPath(hoverPath, hoverPaint);
            }
        }
        c.restore();
        if (!showResult) drawNumbers(c);
        checkSharp();
        // no brush ring: the S Pen already shows its own pointer
    }

    private final float[] pt = new float[2];

    private void drawNumbers(Canvas c) {
        float minPx = 7.5f * density, maxPx = 24 * density;
        int bx0 = Math.max(0, (int) ((visible.left - BUCKET) / BUCKET)), bx1 = Math.min(bucketCols - 1, (int) ((visible.right + BUCKET) / BUCKET));
        int by0 = Math.max(0, (int) ((visible.top - BUCKET) / BUCKET)), by1 = Math.min(bucketRows - 1, (int) ((visible.bottom + BUCKET) / BUCKET));
        for (int by = by0; by <= by1; by++) {
            for (int bx = bx0; bx <= bx1; bx++) {
                for (int r : buckets[by * bucketCols + bx]) {
                    if (regionDone[r]) continue;
                    // like on paper, the printed number disappears under the colour
                    if (!linesAlways && paint[(art.labelY[r] * G) * pw + art.labelX[r] * G] != 0) continue;
                    float size = art.labelR[r] / 10f * scale * 1.2f;
                    if (size < minPx) continue;
                    if (size > maxPx) size = maxPx;
                    pt[0] = art.labelX[r] + .5f;
                    pt[1] = art.labelY[r] + .5f;
                    matrix.mapPoints(pt);
                    if (pt[0] < -40 || pt[1] < -40 || pt[0] > getWidth() + 40 || pt[1] > getHeight() + 40) continue;
                    int k = art.colorOf(r);
                    boolean sel = k == selected;
                    numberPaint.setTextSize(size);
                    numberPaint.setTypeface(sel ? Theme.SANS_MEDIUM : Theme.SANS);
                    numberPaint.setColor(sel ? 0xffa8701f : 0xc05e4f5a);
                    c.drawText(Integer.toString(k + 1), pt[0], pt[1] + size * 0.36f, numberPaint);
                }
            }
        }
    }

    private final ScaleGestureDetector scaler = new ScaleGestureDetector(getContext(), new ScaleGestureDetector.SimpleOnScaleGestureListener() {
        @Override
        public boolean onScale(ScaleGestureDetector d) {
            float f = d.getScaleFactor();
            float target = Math.max(minScale, Math.min(maxScale, scale * f));
            f = target / scale;
            scale = target;
            matrix.postScale(f, f, d.getFocusX(), d.getFocusY());
            invalidate();
            return true;
        }
    });

    private boolean stylusSeen;
    private boolean drawing, navigating;
    private float lastX, lastY, downX, downY, panX, panY;
    private long downTime;
    private int strokeRegion;
    private float hoverX = -1, hoverY = -1;

    // S Pen hovering: the cell under the pen is outlined in gold and its number is shown
    private int hoverRegion;
    /** The S Pen hover (number shown and cell outlined) can be turned off. */
    boolean hoverEnabled = true;

    void setHoverEnabled(boolean on) {
        hoverEnabled = on;
        if (!on) setHoverRegion(0);
    }
    private final Path hoverPath = new Path();
    private final Paint hoverPaint = new Paint();

    @Override
    public boolean onHoverEvent(MotionEvent e) {
        int r = 0;
        if (e.getActionMasked() == MotionEvent.ACTION_HOVER_EXIT) { hoverX = -1; hoverFillX = -1; }
        else {
            hoverX = e.getX();
            hoverY = e.getY();
            boolean b = buttonDown(e);
            if (b && !penButton && !showResult) buttonPressed(hoverX, hoverY);
            penButton = b;
            toImage(hoverX, hoverY);
            int ix = (int) pt[0], iy = (int) pt[1];
            if (ix >= 0 && iy >= 0 && ix < art.w && iy < art.h) r = art.region(iy * art.w + ix);
            if (fillMicro && !showResult && !b) hoverFill(pt[0], pt[1]);
        }
        setHoverRegion(hoverEnabled ? r : 0);
        return true;
    }

    private float hoverFillX = -1, hoverFillY;

    /** Survol avec « Remplir micro-cases » : chaque micro-case survolée prend sa bonne couleur. */
    private void hoverFill(float x, float y) {
        if (hoverFillX < 0) { hoverFillX = x; hoverFillY = y; }
        float dist = (float) Math.hypot(x - hoverFillX, y - hoverFillY);
        int n = dist > 60 ? 0 : Math.max(1, (int) (dist / 0.4f)); // saut : seulement le point visé
        boolean any = false;
        if (n == 0) any = hoverFillAt(x, y);
        for (int k = 1; k <= n; k++) {
            float t = k / (float) n;
            any |= hoverFillAt(hoverFillX + (x - hoverFillX) * t, hoverFillY + (y - hoverFillY) * t);
        }
        hoverFillX = x;
        hoverFillY = y;
        if (any) flush();
    }

    private boolean hoverFillAt(float x, float y) {
        int ix = (int) x, iy = (int) y;
        if (ix < 0 || iy < 0 || ix >= art.w || iy >= art.h) return false;
        int r = art.region(iy * art.w + ix);
        if (r <= 0 || art.area[r] > MICRO_AREA) return false;
        int v = art.colorOf(r) + 1;
        if (regionFilledWith(r, v)) return false;
        history.begin();
        fillRegion(r, v);
        boolean changed = history.currentSize() > 0;
        history.end();
        if (changed) strokeCount++;
        return changed;
    }

    private boolean regionFilledWith(int region, int v) {
        for (int y = art.minY[region]; y <= art.maxY[region]; y++) {
            int i = y * art.w + art.minX[region];
            for (int x = art.minX[region]; x <= art.maxX[region]; x++, i++)
                if (art.region(i) == region) {
                    int f = (y * G) * pw + x * G;
                    if ((paint[f] & 0xff) != v || (paint[f + 1] & 0xff) != v
                            || (paint[f + pw] & 0xff) != v || (paint[f + pw + 1] & 0xff) != v) return false;
                }
        }
        return true;
    }

    private void setHoverRegion(int r) {
        if (r == hoverRegion) return;
        hoverRegion = r;
        hoverPath.reset();
        if (r > 0) buildHoverPath(r);
        if (listener != null) listener.onHover(r > 0 ? art.colorOf(r) : -1);
        invalidate();
    }

    /** Score of region r at a point, exactly as the page drawing decides it (r wins where > 0). */
    private float hoverField(int r, float px, float py) {
        float gx = px - 0.5f, gy = py - 0.5f;
        int ix = (int) Math.floor(gx), iy = (int) Math.floor(gy);
        int qx = Math.min(15, (int) ((gx - ix) * 16)), qy = Math.min(15, (int) ((gy - iy) * 16));
        float[] wt = WT[qy * 16 + qx];
        int[] labs = hoverLabs;
        float[] sums = hoverSums;
        int n = 0;
        float own = 0;
        for (int dy = -1; dy <= 2; dy++)
            for (int dx = -1; dx <= 2; dx++) {
                int c = reg(ix + dx, iy + dy);
                float wv = wt[(dy + 1) * 4 + dx + 1];
                if (c == r) { own += wv; continue; }
                int k = 0;
                while (k < n && labs[k] != c) k++;
                if (k == n) { labs[n] = c; sums[n] = 0; n++; }
                sums[k] += wv;
            }
        float other = 0;
        for (int k = 0; k < n; k++) if (sums[k] > other) other = sums[k];
        return own - other;
    }
    private final int[] hoverLabs = new int[16];
    private final float[] hoverSums = new float[16];

    /** Outline of the cell as it is drawn on the page (smooth curve, not the pixel staircase). */
    private void buildHoverPath(int r) {
        int x0 = art.minX[r] - 2, y0 = art.minY[r] - 2, x1 = art.maxX[r] + 3, y1 = art.maxY[r] + 3;
        int k = 8;
        while (k > 1 && (long) ((x1 - x0) * k + 1) * ((y1 - y0) * k + 1) > 1_200_000) k /= 2;
        int nx = (x1 - x0) * k + 1, ny = (y1 - y0) * k + 1;
        float[] f = new float[nx * ny];
        float step = 1f / k;
        for (int j = 0; j < ny; j++)
            for (int i = 0; i < nx; i++)
                f[j * nx + i] = hoverField(r, x0 + i * step, y0 + j * step);
        for (int j = 0; j + 1 < ny; j++)
            for (int i = 0; i + 1 < nx; i++) {
                float a = f[j * nx + i], b = f[j * nx + i + 1], c = f[(j + 1) * nx + i + 1], d = f[(j + 1) * nx + i];
                int idx = (a > 0 ? 1 : 0) | (b > 0 ? 2 : 0) | (c > 0 ? 4 : 0) | (d > 0 ? 8 : 0);
                if (idx == 0 || idx == 15) continue;
                float X = x0 + i * step, Y = y0 + j * step;
                // points on the four sides: top (a-b), right (b-c), bottom (d-c), left (a-d)
                float tx = X + step * a / (a - b), ry = Y + step * b / (b - c);
                float bx = X + step * d / (d - c), ly = Y + step * a / (a - d);
                switch (idx) {
                    case 1: case 14: seg(tx, Y, X, ly); break;
                    case 2: case 13: seg(tx, Y, X + step, ry); break;
                    case 4: case 11: seg(X + step, ry, bx, Y + step); break;
                    case 8: case 7: seg(X, ly, bx, Y + step); break;
                    case 3: case 12: seg(X, ly, X + step, ry); break;
                    case 6: case 9: seg(tx, Y, bx, Y + step); break;
                    case 5: case 10: {
                        boolean mid = (a + b + c + d) > 0;
                        if ((idx == 5) == mid) { seg(tx, Y, X + step, ry); seg(X, ly, bx, Y + step); }
                        else { seg(tx, Y, X, ly); seg(X + step, ry, bx, Y + step); }
                        break;
                    }
                }
            }
    }

    private void seg(float ax, float ay, float bx, float by) {
        hoverPath.moveTo(ax, ay);
        hoverPath.lineTo(bx, by);
    }

    private boolean pickHold, penButton;
    private long lastPenTap;
    private float lastPenTapX, lastPenTapY;
    private boolean lastPenTapChanged;
    private int lastPenTapRegion;
    /** Option : un toucher du S Pen remplit une micro-case entière. */
    boolean fillMicro = false;
    static final int MICRO_AREA = 12; // points du dessin : au-delà, la case se colorie à la main
    private long lastButton;
    private float pendX, pendY;
    private final Runnable pendingPick = () -> pickAt(pendX, pendY);

    /** Bouton du S Pen : un appui prend le feutre de la case, deux appuis rapides entrent/sortent du Mini-case. */
    private void buttonPressed(float x, float y) {
        long now = SystemClock.uptimeMillis();
        if (now - lastButton < 450) {
            removeCallbacks(pendingPick);
            lastButton = 0;
            tool = tool == Tool.MINI ? Tool.BRUSH : Tool.MINI;
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            if (listener != null) listener.onToolChanged(tool);
            return;
        }
        lastButton = now;
        pendX = x;
        pendY = y;
        removeCallbacks(pendingPick);
        postDelayed(pendingPick, 450);
    }
    /** Bouton du S Pen : prend le feutre de la case visée, sans colorier. */
    private void pickAt(float sx, float sy) {
        if (listener == null) return;
        toImage(sx, sy);
        int ix = (int) pt[0], iy = (int) pt[1];
        if (ix >= 0 && iy >= 0 && ix < art.w && iy < art.h) {
            listener.onNumberPicked(art.colorOf(art.region(iy * art.w + ix)));
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
        }
    }

    private static boolean buttonDown(MotionEvent e) {
        return (e.getButtonState() & (MotionEvent.BUTTON_STYLUS_PRIMARY | MotionEvent.BUTTON_SECONDARY)) != 0;
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_BUTTON_PRESS && !showResult
                && (e.getActionButton() & (MotionEvent.BUTTON_STYLUS_PRIMARY | MotionEvent.BUTTON_SECONDARY)) != 0) {
            if (!penButton) buttonPressed(e.getX(), e.getY());
            penButton = true;
            return true;
        }
        if (e.getActionMasked() == MotionEvent.ACTION_BUTTON_RELEASE) penButton = false;
        return super.onGenericMotionEvent(e);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        int action = e.getActionMasked();
        boolean stylus = e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS || e.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER;
        if (stylus) stylusSeen = true;
        if (showResult) {
            navigate(e, action);
            return true;
        }
        if (action == MotionEvent.ACTION_BUTTON_PRESS) {
            if (!penButton) buttonPressed(e.getX(), e.getY());
            penButton = true;
            return true;
        }
        if (action == MotionEvent.ACTION_BUTTON_RELEASE) {
            penButton = false;
            return true;
        }
        if (pickHold) {  // toucher fait avec le bouton : on ignore la suite du geste
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                pickHold = false;
                penButton = false;
            }
            return true;
        }
        if (action == MotionEvent.ACTION_DOWN) {
            drawing = stylus;  // only the S Pen colours: fingers move and zoom the page
            navigating = !drawing;
            if (drawing && buttonDown(e)) {  // bouton maintenu + toucher : compte comme un appui du bouton
                if (!penButton) buttonPressed(e.getX(), e.getY());
                penButton = true;
                drawing = false;
                pickHold = true;
                return true;
            }
            if (drawing) startStroke(e);
            else startPan(e);
            return true;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN && drawing) {
            // second finger: it was a zoom, not a stroke
            boolean tiny = SystemClock.uptimeMillis() - downTime < 250 || history.currentSize() < 400;
            if (tiny) cancelStroke();
            else endStroke();
            drawing = false;
            navigating = true;
            startPan(e);
        }
        if (drawing) {
            if (action == MotionEvent.ACTION_MOVE) {
                for (int h = 0; h < e.getHistorySize(); h++)
                    strokeTo(e.getHistoricalX(0, h), e.getHistoricalY(0, h), e.getHistoricalPressure(0, h), stylus);
                strokeTo(e.getX(), e.getY(), e.getPressure(), stylus);
                flush();
                hoverX = stylus ? e.getX() : -1;
                hoverY = e.getY();
            } else if (action == MotionEvent.ACTION_UP) {
                if (Math.hypot(e.getX() - downX, e.getY() - downY) < 6 * density && tool != Tool.ERASER
                        && guard == Guard.NUMBER && SystemClock.uptimeMillis() - downTime < 220) {
                    tellNumber(e.getX(), e.getY());
                }
                boolean tap = stylus && Math.hypot(e.getX() - downX, e.getY() - downY) < 8 * density
                        && SystemClock.uptimeMillis() - downTime < 250;
                long now = SystemClock.uptimeMillis();
                if (microSweep) {
                    endSweep();
                    lastPenTap = 0;
                } else if (tap && now - lastPenTap < 450 && strokeRegion == lastPenTapRegion
                        && Math.hypot(e.getX() - lastPenTapX, e.getY() - lastPenTapY) < 40 * density) {
                    // double toucher de la pointe : entrer / sortir du Mini-case, sans laisser de points
                    cancelStroke();
                    if (lastPenTapChanged) undo();
                    lastPenTap = 0;
                    tool = tool == Tool.MINI ? Tool.BRUSH : Tool.MINI;
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                    if (listener != null) listener.onToolChanged(tool);
                } else if (tap && fillMicro && tool != Tool.ERASER && strokeRegion > 0) {
                    // remplissage d'une micro-case d'un toucher (refusé pour les cases plus grandes)
                    cancelStroke();
                    lastPenTap = 0;
                    if (art.area[strokeRegion] <= MICRO_AREA) {
                        history.begin();
                        fillRegion(strokeRegion, selected + 1);
                        history.end();
                        flush();
                    } else if (listener != null) listener.onFillRefused();
                } else {
                    lastPenTapChanged = history.currentSize() > 0;
                    endStroke();
                    if (tap) {
                        lastPenTap = now;
                        lastPenTapRegion = strokeRegion;
                        lastPenTapX = e.getX();
                        lastPenTapY = e.getY();
                    } else lastPenTap = 0;
                }
                drawing = false;
                hoverX = -1;
            } else if (action == MotionEvent.ACTION_CANCEL) {
                cancelStroke();
                drawing = false;
            }
            return true;
        }
        navigate(e, action);
        return true;
    }

    private float tapX, tapY;
    private long tapTime;
    private boolean tapMulti;
    private long lastTapUp;
    private float lastTapX, lastTapY;

    private void navigate(MotionEvent e, int action) {
        scaler.onTouchEvent(e);
        // a short finger tap tells the number of the cell (fingers do not colour)
        if (action == MotionEvent.ACTION_DOWN) {
            tapX = e.getX();
            tapY = e.getY();
            tapTime = SystemClock.uptimeMillis();
            tapMulti = false;
        } else if (action == MotionEvent.ACTION_POINTER_DOWN) {
            tapMulti = true;
        } else if (action == MotionEvent.ACTION_UP && !tapMulti && !showResult
                && Math.hypot(e.getX() - tapX, e.getY() - tapY) < 10 * density
                && SystemClock.uptimeMillis() - tapTime < 300) {
            toImage(e.getX(), e.getY());
            int ix = (int) pt[0], iy = (int) pt[1];
            if (ix >= 0 && iy >= 0 && ix < art.w && iy < art.h && listener != null) {
                int k = art.colorOf(art.region(iy * art.w + ix));
                long now = SystemClock.uptimeMillis();
                if (now - lastTapUp < 400 && Math.hypot(e.getX() - lastTapX, e.getY() - lastTapY) < 40 * density) {
                    lastTapUp = 0;
                    listener.onNumberPicked(k);
                } else {
                    lastTapUp = now;
                    lastTapX = e.getX();
                    lastTapY = e.getY();
                    listener.onNumberTapped(k);
                }
            }
        }
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
            startPan(e);
            if (action == MotionEvent.ACTION_POINTER_UP) {
                // re-centre on the fingers that stay
                int up = e.getActionIndex();
                float sx = 0, sy = 0;
                int n = 0;
                for (int p = 0; p < e.getPointerCount(); p++) if (p != up) { sx += e.getX(p); sy += e.getY(p); n++; }
                if (n > 0) { panX = sx / n; panY = sy / n; }
            }
        } else if (action == MotionEvent.ACTION_MOVE) {
            float sx = 0, sy = 0;
            for (int p = 0; p < e.getPointerCount(); p++) { sx += e.getX(p); sy += e.getY(p); }
            sx /= e.getPointerCount();
            sy /= e.getPointerCount();
            matrix.postTranslate(sx - panX, sy - panY);
            panX = sx;
            panY = sy;
            clampPan();
            invalidate();
        } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            navigating = false;
        }
    }

    private void startPan(MotionEvent e) {
        float sx = 0, sy = 0;
        for (int p = 0; p < e.getPointerCount(); p++) { sx += e.getX(p); sy += e.getY(p); }
        panX = sx / e.getPointerCount();
        panY = sy / e.getPointerCount();
    }

    private void clampPan() {
        float[] v = new float[9];
        matrix.getValues(v);
        float w = art.w * scale, h = art.h * scale;
        float margin = 0.6f;
        float minX = getWidth() - w - getWidth() * margin, maxX = getWidth() * margin;
        float minY = getHeight() - h - getHeight() * margin, maxY = getHeight() * margin;
        float tx = Math.max(Math.min(v[Matrix.MTRANS_X], maxX), minX);
        float ty = Math.max(Math.min(v[Matrix.MTRANS_Y], maxY), minY);
        matrix.postTranslate(tx - v[Matrix.MTRANS_X], ty - v[Matrix.MTRANS_Y]);
    }

    private void toImage(float x, float y) {
        pt[0] = x;
        pt[1] = y;
        matrix.invert(inverse);
        inverse.mapPoints(pt);
    }

    private void startStroke(MotionEvent e) {
        downX = e.getX();
        downY = e.getY();
        downTime = SystemClock.uptimeMillis();
        toImage(downX, downY);
        int ix = (int) pt[0], iy = (int) pt[1];
        strokeRegion = ix >= 0 && iy >= 0 && ix < art.w && iy < art.h ? art.region(iy * art.w + ix) : 0;
        history.begin();
        if (fillMicro && tool != Tool.ERASER && strokeRegion > 0 && art.area[strokeRegion] <= MICRO_AREA) {
            // balayage des micro-cases : chacune prend sa bonne couleur, rien d'autre n'est colorié
            microSweep = true;
            sweepColor = -1;
            lastSweepRegion = 0;
            lastX = pt[0];
            lastY = pt[1];
            sweepAt(lastX, lastY);
            flush();
            return;
        }
        if (hideHiliteWhilePainting && highlight) hideHiliteNow = true;
        sx0 = sy0 = Integer.MAX_VALUE;
        sx1 = sy1 = -1;
        if (film != null) film.begin(tool == Tool.ERASER ? 0 : selected + 1);
        long now = SystemClock.uptimeMillis();
        if (lastStrokeEnd > 0 && now - lastStrokeEnd < 90_000) activeMs += now - lastStrokeEnd; // short pauses count
        lastX = pt[0];
        lastY = pt[1];
        stampAt(lastX, lastY, e.getPressure(), e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS);
        flush();
    }

    private void strokeTo(float sx, float sy, float pressure, boolean stylus) {
        toImage(sx, sy);
        float x = pt[0], y = pt[1];
        if (microSweep) {
            float dist = (float) Math.hypot(x - lastX, y - lastY);
            int n = Math.max(1, (int) (dist / 0.4f));
            for (int k = 1; k <= n; k++) {
                float t = k / (float) n;
                sweepAt(lastX + (x - lastX) * t, lastY + (y - lastY) * t);
            }
            lastX = x;
            lastY = y;
            return;
        }
        float radius = radius(pressure, stylus);
        float step = Math.max(0.15f, radius / 3f);
        float dist = (float) Math.hypot(x - lastX, y - lastY);
        int n = (int) (dist / step);
        for (int k = 1; k <= n; k++) {
            float t = k / (float) n;
            stampAt(lastX + (x - lastX) * t, lastY + (y - lastY) * t, pressure, stylus);
        }
        if (n > 0) {
            lastX = x;
            lastY = y;
        }
    }

    private final int[] microQueue = new int[4096];
    private int microCount, lastQueued;

    /** Remplit avec leur bonne couleur les micro-cases que le feutre vient de toucher. */
    private void fillQueuedMicro() {
        for (int k = 0; k < microCount; k++) {
            int r = microQueue[k];
            int v = art.colorOf(r) + 1;
            if (!regionFilledWith(r, v)) fillRegion(r, v);
        }
        microCount = 0;
        lastQueued = 0;
    }

    private boolean microSweep;
    private int sweepColor = -1, lastSweepRegion;

    /** Remplit la micro-case sous ce point avec sa propre couleur (les cases plus grandes sont ignorées). */
    private void sweepAt(float x, float y) {
        int ix = (int) x, iy = (int) y;
        if (ix < 0 || iy < 0 || ix >= art.w || iy >= art.h) return;
        int r = art.region(iy * art.w + ix);
        if (r <= 0 || r == lastSweepRegion || art.area[r] > MICRO_AREA) return;
        lastSweepRegion = r;
        sweepColor = art.colorOf(r);
        fillRegion(r, sweepColor + 1);
    }

    private void endSweep() {
        microSweep = false;
        boolean changed = history.currentSize() > 0;
        history.end();
        if (changed) strokeCount++;
        lastStrokeEnd = SystemClock.uptimeMillis();
        flush();
        restoreHilite();
        // le feutre suit la dernière micro-case remplie
        if (sweepColor >= 0 && sweepColor != selected && listener != null) listener.onNumberPicked(sweepColor);
    }

    private float radius(float pressure, boolean stylus) {
        // a felt-tip keeps its width: pressure does not thin the stroke
        // never thinner than the page's own pixels, or the line would break into dots
        // taille fixe sur le dessin, comme un vrai feutre : 1 = un point du dessin de large
        return Math.max(0.55f, brushDp * 0.5f); // jamais en pointillés
    }

    private void stampAt(float x, float y, float pressure, boolean stylus) {
        int value = tool == Tool.ERASER ? 0 : selected + 1;
        float r = radius(pressure, stylus);
        if (film != null) film.point(x, y, r);
        stamp(x, y, r, value, strokeRegion);
        if (microCount > 0) fillQueuedMicro();
    }

    /** A short tap on a cell of another number tells which number it carries. */
    private void tellNumber(float sx, float sy) {
        toImage(sx, sy);
        int ix = (int) pt[0], iy = (int) pt[1];
        if (ix < 0 || iy < 0 || ix >= art.w || iy >= art.h) return;
        int number = art.colorOf(art.region(iy * art.w + ix));
        if (number != selected && listener != null) listener.onNumberTapped(number);
    }

    /** Couleur bien couvrante : bouche les petits trous laissés entre les passages du feutre. */
    private void closeGaps() {
        if (sx1 < 0) return;
        int v = tool == Tool.ERASER ? 0 : selected + 1;
        int x0 = Math.max(1, sx0 - 1), x1 = Math.min(pw - 2, sx1 + 1);
        int y0 = Math.max(1, sy0 - 1), y1 = Math.min(ph - 2, sy1 + 1);
        if ((long) (x1 - x0 + 1) * (y1 - y0 + 1) > 1_500_000) return;
        for (int pass = 0; pass < 2; pass++) {
            for (int y = y0; y <= y1; y++)
                for (int x = x0; x <= x1; x++) {
                    int i = y * pw + x;
                    if ((paint[i] & 0xff) == v) continue;
                    int n = 0;
                    for (int dy = -1; dy <= 1; dy++)
                        for (int dx = -1; dx <= 1; dx++)
                            if ((dx != 0 || dy != 0) && (paint[i + dy * pw + dx] & 0xff) == v) n++;
                    if (n >= 5 && allowed(i, strokeRegion)) set(i, v);
                }
        }
    }

    /** Fin du trait : le repérage revient autour de la zone coloriée. */
    private void restoreHilite() {
        if (!hideHiliteNow) return;
        hideHiliteNow = false;
        if (sx1 >= 0) sharpDirty(sx0 / G - 3, sy0 / G - 3, sx1 / G + 4, sy1 / G + 4);
        invalidate();
    }

    private void endStroke() {
        closeGaps();
        if (microCount > 0) fillQueuedMicro();
        boolean changed = history.currentSize() > 0;
        if (film != null) film.end(changed);
        long now = SystemClock.uptimeMillis();
        activeMs += now - downTime;
        lastStrokeEnd = now;
        if (changed) strokeCount++;
        history.end();
        flush();
        restoreHilite();
    }

    private void cancelStroke() {
        if (film != null && !microSweep) film.abort();
        microSweep = false;
        History.Step s = history.abort();
        if (s != null) for (int k = s.count - 1; k >= 0; k--) apply(s.index[k], s.before[k]);
        flush();
        restoreHilite();
    }

    void release() {
        dropSharp();
        paintTiles.recycle();
        lineTiles.recycle();
        if (hiliteTiles != null) hiliteTiles.recycle();
        if (resultTiles != null) resultTiles.recycle();
    }
}
