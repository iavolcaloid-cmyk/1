package fr.mysterecolor.royal;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;

/**
 * Records every stroke of a drawing (position, size, colour number) so the whole colouring can
 * be replayed at the end, like a time-lapse. Follows undo / redo: an undone stroke is not in the
 * film. Positions are kept in eighths of an image pixel.
 */
final class Film {
    private static final int MAGIC = 0x4d43464d; // "MCFM"

    /** Colouring already on the page when the film started (older versions), or null. */
    byte[] baseline;

    private short[] data = new short[1 << 14];
    private int len;
    private int[] starts = new int[256];
    private int count;   // strokes stored
    private int pos;     // strokes in effect (the others were undone)

    // stroke being drawn
    private short[] cur = new short[1024];
    private int curLen = -1;
    private float lx, ly, lr;

    void begin(int value) {
        curLen = 0;
        cur[curLen++] = (short) value;
        lr = -1;
    }

    void point(float x, float y, float r) {
        if (curLen < 0) return;
        // a point closer than the brush radius adds nothing: the replay joins points with lines
        if (lr > 0 && Math.abs(r - lr) < 0.5f && Math.hypot(x - lx, y - ly) < r * 0.8f) return;
        if (curLen + 3 > cur.length) cur = java.util.Arrays.copyOf(cur, cur.length * 2);
        cur[curLen++] = clamp(x * 8);
        cur[curLen++] = clamp(y * 8);
        cur[curLen++] = clamp(r * 8);
        lx = x;
        ly = y;
        lr = r;
    }

    /** changed: the stroke modified the page (an undo step was made for it). */
    void end(boolean changed) {
        if (curLen < 0) return;
        if (changed && curLen > 1) {
            len = pos < count ? starts[pos] : len; // a new stroke drops the undone ones
            count = pos;
            if (len + curLen > data.length) data = java.util.Arrays.copyOf(data, Math.max(data.length * 2, len + curLen));
            if (count == starts.length) starts = java.util.Arrays.copyOf(starts, count * 2);
            starts[count++] = len;
            System.arraycopy(cur, 0, data, len, curLen);
            len += curLen;
            pos = count;
        }
        curLen = -1;
    }

    void abort() {
        curLen = -1;
    }

    void undo() {
        if (pos > 0) pos--;
    }

    void redo() {
        if (pos < count) pos++;
    }

    int strokes() {
        return pos;
    }

    boolean isEmpty() {
        return pos == 0 && baseline == null;
    }

    private static short clamp(float v) {
        return (short) Math.max(0, Math.min(32767, Math.round(v)));
    }

    /** A frozen copy of the strokes in effect, safe to save on another thread. */
    Film snapshot() {
        Film f = new Film();
        f.baseline = baseline;
        int size = pos < count ? starts[pos] : len;
        f.data = java.util.Arrays.copyOf(data, Math.max(1, size));
        f.len = size;
        f.starts = java.util.Arrays.copyOf(starts, Math.max(1, pos));
        f.count = pos;
        f.pos = pos;
        return f;
    }

    // ------------------------------------------------------------------ replay

    /**
     * Draws strokes [from, to) onto a canvas showing the image at the given scale.
     * Erased parts go back to the paper colour.
     */
    void draw(Canvas c, Paint p, int[] colors, int paper, float scale, int from, int to) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setAntiAlias(true);
        for (int k = from; k < to && k < pos; k++) {
            int o = starts[k];
            int end = k + 1 < count ? starts[k + 1] : len;
            int value = data[o];
            p.setColor(value == 0 ? paper : colors[value - 1]);
            float px = -1, py = -1;
            for (int j = o + 1; j + 2 < end; j += 3) {
                float x = data[j] / 8f * scale, y = data[j + 1] / 8f * scale, r = data[j + 2] / 8f * scale;
                p.setStrokeWidth(Math.max(1f, r * 2));
                if (px < 0) c.drawPoint(x, y, p);
                else c.drawLine(px, py, x, y, p);
                px = x;
                py = y;
            }
        }
    }

    /** The page before the film began: the baseline colouring, or blank paper. */
    Bitmap start(int w, int h, int[] colors, int paper, float scale) {
        int bw = Math.max(1, Math.round(w * scale)), bh = Math.max(1, Math.round(h * scale));
        if (baseline == null) {
            Bitmap b = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
            b.eraseColor(paper);
            return b;
        }
        int[] px = new int[bw * bh];
        for (int y = 0; y < bh; y++) {
            int sy = Math.min(h - 1, (int) (y / scale));
            for (int x = 0; x < bw; x++) {
                int sx = Math.min(w - 1, (int) (x / scale));
                int v = baseline[(sy * 2) * (w * 2) + sx * 2] & 0xff;
                px[y * bw + x] = v == 0 ? paper : colors[v - 1];
            }
        }
        return Bitmap.createBitmap(px, bw, bh, Bitmap.Config.ARGB_8888).copy(Bitmap.Config.ARGB_8888, true);
    }

    // ------------------------------------------------------------------ storage

    void write(DataOutputStream out) throws IOException {
        out.writeInt(MAGIC);
        out.writeInt(1);
        out.writeBoolean(baseline != null);
        if (baseline != null) {
            out.writeInt(baseline.length);
            out.write(baseline);
        }
        int n = pos, size = pos < count ? starts[pos] : len;
        out.writeInt(n);
        for (int k = 0; k < n; k++) out.writeInt(starts[k]);
        out.writeInt(size);
        java.nio.ByteBuffer bb = java.nio.ByteBuffer.allocate(size * 2);
        bb.asShortBuffer().put(data, 0, size);
        out.write(bb.array());
    }

    static Film read(DataInputStream in, int w, int h) throws IOException {
        if (in.readInt() != MAGIC || in.readInt() != 1) throw new IOException("film");
        Film f = new Film();
        if (in.readBoolean()) {
            int n = in.readInt();
            if (n != w * h && n != w * h * 4) throw new IOException("film size");
            f.baseline = new byte[n];
            in.readFully(f.baseline);
            if (n == w * h) f.baseline = Store.fine(f.baseline, w, h); // saved before 1.21
        }
        int n = in.readInt();
        if (n < 0 || n > 10_000_000) throw new IOException("film count");
        f.starts = new int[Math.max(256, n)];
        for (int k = 0; k < n; k++) f.starts[k] = in.readInt();
        int len = in.readInt();
        if (len < 0 || len > 200_000_000) throw new IOException("film length");
        f.data = new short[Math.max(1 << 14, len)];
        byte[] raw = new byte[len * 2];
        in.readFully(raw);
        java.nio.ByteBuffer.wrap(raw).asShortBuffer().get(f.data, 0, len);
        f.len = len;
        f.count = n;
        f.pos = n;
        return f;
    }
}
