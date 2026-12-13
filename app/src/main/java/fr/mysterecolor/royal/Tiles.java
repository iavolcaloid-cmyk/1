package fr.mysterecolor.royal;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

/**
 * A large image cut in 256 px tiles: when a stroke changes a few pixels only the
 * touched tiles go back to the GPU, which keeps the S Pen smooth on big pages.
 */
final class Tiles {
    interface Source {
        int pixel(int index);
    }

    static final int SIZE = 256;
    final int w, h, cols, rows;
    final Bitmap[] tiles;
    /** Set when a tile's pixels change; cleared by whoever caches the tile on the GPU. */
    final boolean[] changed;
    private final int[] buffer = new int[SIZE * SIZE];
    private final RectF dst = new RectF();

    Tiles(int w, int h, Bitmap.Config config) {
        this.w = w;
        this.h = h;
        cols = (w + SIZE - 1) / SIZE;
        rows = (h + SIZE - 1) / SIZE;
        tiles = new Bitmap[cols * rows];
        changed = new boolean[cols * rows];
        for (int ty = 0; ty < rows; ty++)
            for (int tx = 0; tx < cols; tx++) {
                Bitmap b = Bitmap.createBitmap(Math.min(SIZE, w - tx * SIZE), Math.min(SIZE, h - ty * SIZE), config);
                b.setHasMipMap(true); // clean, even look when the page is shown small
                tiles[ty * cols + tx] = b;
            }
    }

    /** Recomputes pixels in [x0,x1)×[y0,y1) from the source. */
    void refresh(Source src, int x0, int y0, int x1, int y1) {
        x0 = Math.max(0, x0);
        y0 = Math.max(0, y0);
        x1 = Math.min(w, x1);
        y1 = Math.min(h, y1);
        if (x0 >= x1 || y0 >= y1) return;
        for (int ty = y0 / SIZE; ty <= (y1 - 1) / SIZE; ty++) {
            for (int tx = x0 / SIZE; tx <= (x1 - 1) / SIZE; tx++) {
                Bitmap b = tiles[ty * cols + tx];
                int ox = tx * SIZE, oy = ty * SIZE;
                int ax = Math.max(x0, ox), ay = Math.max(y0, oy);
                int bx = Math.min(x1, ox + b.getWidth()), by = Math.min(y1, oy + b.getHeight());
                int rw = bx - ax, rh = by - ay;
                int k = 0;
                for (int y = ay; y < by; y++) {
                    int i = y * w + ax;
                    for (int x = 0; x < rw; x++) buffer[k++] = src.pixel(i++);
                }
                b.setPixels(buffer, 0, rw, ax - ox, ay - oy, rw, rh);
                changed[ty * cols + tx] = true;
            }
        }
    }

    void refreshAll(Source src) {
        refresh(src, 0, 0, w, h);
    }

    /** Draws tiles intersecting the visible image rectangle (image coordinates). */
    void draw(Canvas c, Paint p, RectF visible) {
        for (int ty = 0; ty < rows; ty++) {
            float top = ty * SIZE;
            if (top > visible.bottom || top + SIZE < visible.top) continue;
            for (int tx = 0; tx < cols; tx++) {
                float left = tx * SIZE;
                if (left > visible.right || left + SIZE < visible.left) continue;
                Bitmap b = tiles[ty * cols + tx];
                dst.set(left, top, left + b.getWidth(), top + b.getHeight());
                c.drawBitmap(b, null, dst, p);
            }
        }
    }

    void recycle() {
        for (Bitmap b : tiles) b.recycle();
    }
}
