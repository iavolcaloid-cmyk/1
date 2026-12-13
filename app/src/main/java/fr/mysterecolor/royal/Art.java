package fr.mysterecolor.royal;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.zip.InflaterInputStream;

/**
 * A numbered page produced by tools/convert.py (format MCL1).
 * Region ids in {@link #map} go from 1 to {@link #regions}.
 */
final class Art {
    final int w, h;
    final int[] palette;          // exact colours of the original, ARGB
    final int regions;
    final byte[] regionColor;     // index 1..n -> palette index
    final short[] labelX, labelY, labelR; // label position, inner radius *10
    final short[] map;            // region id per pixel (unsigned)
    final int[] area;             // pixels per region
    final int[] minX, minY, maxX, maxY;
    final int[] colorArea;        // pixels per palette colour

    private Art(int w, int h, int[] palette, int regions) {
        this.w = w;
        this.h = h;
        this.palette = palette;
        this.regions = regions;
        regionColor = new byte[regions + 1];
        labelX = new short[regions + 1];
        labelY = new short[regions + 1];
        labelR = new short[regions + 1];
        map = new short[w * h];
        area = new int[regions + 1];
        minX = new int[regions + 1];
        minY = new int[regions + 1];
        maxX = new int[regions + 1];
        maxY = new int[regions + 1];
        colorArea = new int[palette.length];
    }

    int region(int i) {
        return map[i] & 0xffff;
    }

    int colorOf(int region) {
        return regionColor[region] & 0xff;
    }

    static Art read(InputStream raw) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(new InflaterInputStream(raw), 1 << 16));
        byte[] magic = new byte[4];
        in.readFully(magic);
        if (magic[0] != 'M' || magic[1] != 'C' || magic[2] != 'L' || magic[3] != '1') throw new IOException("Format inconnu");
        int w = in.readInt(), h = in.readInt(), nc = in.readInt();
        if (w <= 0 || h <= 0 || w > 4096 || h > 4096 || nc <= 0 || nc > 250) throw new IOException("Dessin invalide");
        int[] pal = new int[nc];
        for (int i = 0; i < nc; i++) pal[i] = in.readInt();
        int n = in.readInt();
        if (n <= 0 || n > 65535) throw new IOException("Dessin invalide");
        Art a = new Art(w, h, pal, n);
        for (int r = 1; r <= n; r++) {
            a.regionColor[r] = in.readByte();
            a.labelX[r] = in.readShort();
            a.labelY[r] = in.readShort();
            a.labelR[r] = in.readShort();
        }
        byte[] raw16 = new byte[w * h * 2];
        in.readFully(raw16);
        ByteBuffer.wrap(raw16).order(ByteOrder.BIG_ENDIAN).asShortBuffer().get(a.map);
        a.index();
        return a;
    }

    private void index() {
        for (int r = 0; r <= regions; r++) {
            minX[r] = Integer.MAX_VALUE;
            minY[r] = Integer.MAX_VALUE;
            maxX[r] = -1;
            maxY[r] = -1;
        }
        int i = 0;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++, i++) {
                int r = map[i] & 0xffff;
                area[r]++;
                if (x < minX[r]) minX[r] = x;
                if (x > maxX[r]) maxX[r] = x;
                if (y < minY[r]) minY[r] = y;
                if (y > maxY[r]) maxY[r] = y;
            }
        }
        for (int r = 1; r <= regions; r++) colorArea[colorOf(r)] += area[r];
    }
}
