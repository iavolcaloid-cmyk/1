package fr.mysterecolor.royal;

import android.graphics.Bitmap;
import android.graphics.RectF;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The visible part of the page drawn again at the screen's own resolution once the page is
 * zoomed in, so colour edges and cell outlines stay crisp instead of being enlarged pixels.
 * Cut in 256 px tiles, computed in the background from the centre of the screen outwards.
 */
final class Sharp {
    static final int SIZE = 256;
    static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "sharp");
        t.setDaemon(true);
        t.setPriority(Thread.MIN_PRIORITY + 1);
        return t;
    });

    /** Image coordinates of the top-left corner and screen pixels per image pixel. */
    final float ox, oy, z;
    final int w, h, cols, rows;
    final RectF rect;
    final Bitmap[] bmp;
    /** Bumped whenever the pixels under a tile change: older background results are thrown away. */
    final int[] stamp;
    final boolean[] queued;
    int ready;
    volatile boolean dead;

    Sharp(float ox, float oy, float z, int w, int h) {
        this.ox = ox;
        this.oy = oy;
        this.z = z;
        this.w = w;
        this.h = h;
        cols = (w + SIZE - 1) / SIZE;
        rows = (h + SIZE - 1) / SIZE;
        rect = new RectF(ox, oy, ox + w / z, oy + h / z);
        bmp = new Bitmap[cols * rows];
        stamp = new int[cols * rows];
        queued = new boolean[cols * rows];
    }

    boolean complete() {
        return ready == bmp.length;
    }

    void tileRect(int t, RectF out) {
        int tx = t % cols, ty = t / cols;
        out.set(ox + tx * SIZE / z, oy + ty * SIZE / z,
                ox + Math.min(w, (tx + 1) * SIZE) / z, oy + Math.min(h, (ty + 1) * SIZE) / z);
    }

    int tileW(int t) {
        return Math.min(SIZE, w - (t % cols) * SIZE);
    }

    int tileH(int t) {
        return Math.min(SIZE, h - (t / cols) * SIZE);
    }

    void recycle() {
        dead = true;
        for (int t = 0; t < bmp.length; t++) {
            if (bmp[t] != null) bmp[t].recycle();
            bmp[t] = null;
        }
        ready = 0;
    }
}
