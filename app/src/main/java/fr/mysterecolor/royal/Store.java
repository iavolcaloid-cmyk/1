package fr.mysterecolor.royal;

import android.content.Context;
import android.graphics.Bitmap;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.*;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Everything kept on the tablet. Progress is one small file per drawing
 * (palette index per pixel, deflated), written atomically with a backup copy:
 * opening a drawing never depends on replaying strokes.
 */
final class Store {
    static final class Entry {
        /** Coloured to the end, or ended by hand with « Terminer ». */
        boolean done() {
            return progress >= 0.999f || finished > 0;
        }

        String id, title, dir;
        int w, h, colors, regions;
        boolean test;
        // progress, read from the small .json next to the paint file
        float progress;
        long updated;
        int[] custom;      // own palette (being created or locked), or null before
        boolean[] made;    // which numbers already have their own colour
        boolean locked;    // palette finished: colouring can start
        // statistics
        long timeMs;       // time spent colouring
        int strokes;       // strokes made
        long started, finished; // dates (0 = not yet)

        /** Identifies the exact version of the drawing a saved progress belongs to. */
        String signature() {
            return dir + ":" + w + "x" + h + ":" + colors + ":" + regions;
        }
    }

    static List<Entry> catalog(Context c) throws Exception {
        String text;
        try (InputStream in = c.getAssets().open("catalog.json")) {
            text = readAll(in);
        }
        JSONArray items = new JSONArray(text);
        List<Entry> out = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject o = items.getJSONObject(i);
            Entry e = new Entry();
            e.id = o.getString("id");
            e.title = o.getString("title");
            e.dir = o.optString("dir", e.id);
            e.w = o.getInt("width");
            e.h = o.getInt("height");
            e.colors = o.getInt("colors");
            e.regions = o.getInt("regions");
            e.test = o.optBoolean("test", false);
            readMeta(c, e);
            out.add(e);
        }
        return out;
    }

    static File dir(Context c) {
        File d = new File(c.getFilesDir(), "progression");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    static File paintFile(Context c, String id) {
        return new File(dir(c), id + ".peinture");
    }

    static File metaFile(Context c, String id) {
        return new File(dir(c), id + ".json");
    }

    static File thumbFile(Context c, String id) {
        return new File(dir(c), id + ".miniature.png");
    }

    static void readMeta(Context c, Entry e) {
        File f = metaFile(c, e.id);
        if (!f.exists()) return;
        try (InputStream in = new FileInputStream(f)) {
            JSONObject o = new JSONObject(readAll(in));
            if (!e.signature().equals(o.optString("signature", ""))) {
                // the drawing changed since this progress was saved: start it again cleanly
                reset(c, e.id);
                return;
            }
            e.progress = (float) o.optDouble("progress", 0);
            e.updated = o.optLong("updated", 0);
            e.timeMs = o.optLong("temps", 0);
            e.strokes = o.optInt("traits", 0);
            e.started = o.optLong("debut", 0);
            e.finished = o.optLong("fin", 0);
            JSONArray custom = o.optJSONArray("palette");
            JSONArray made = o.optJSONArray("made");
            if (custom != null && custom.length() == e.colors) {
                e.custom = new int[custom.length()];
                e.made = new boolean[custom.length()];
                for (int i = 0; i < e.custom.length; i++) {
                    e.custom[i] = custom.getInt(i);
                    e.made[i] = made != null && i < made.length() && made.getBoolean(i);
                }
                e.locked = o.optBoolean("locked", false);
            }
        } catch (Exception ignored) {
        }
    }

    static synchronized void writeMeta(Context c, Entry e) throws Exception {
        JSONObject o = new JSONObject();
        o.put("progress", e.progress);
        o.put("updated", e.updated);
        o.put("signature", e.signature());
        o.put("temps", e.timeMs);
        o.put("traits", e.strokes);
        o.put("debut", e.started);
        o.put("fin", e.finished);
        if (e.custom != null) {
            JSONArray a = new JSONArray(), m = new JSONArray();
            for (int v : e.custom) a.put(v);
            for (boolean v : e.made) m.put(v);
            o.put("palette", a);
            o.put("made", m);
        }
        o.put("locked", e.locked);
        writeAtomic(metaFile(c, e.id), o.toString().getBytes("UTF-8"));
    }

    /** Returns null when the drawing was never started. Falls back to the backup copy. */
    static byte[] loadPaint(Context c, String id, int w, int h, int maxColor) {
        File f = paintFile(c, id);
        int fine = w * h * 4;
        for (File candidate : new File[]{f, new File(f.getPath() + ".bak")}) {
            if (!candidate.exists()) continue;
            try (InputStream in = new InflaterInputStream(new BufferedInputStream(new FileInputStream(candidate)))) {
                byte[] data = new byte[fine];
                int off = 0, n;
                while (off < fine && (n = in.read(data, off, fine - off)) > 0) off += n;
                if (off == w * h) data = fine(java.util.Arrays.copyOf(data, off), w, h); // saved before 1.21
                else if (off != fine || in.read() != -1) continue;
                boolean valid = true;
                for (byte v : data) if ((v & 0xff) > maxColor) { valid = false; break; }
                if (valid) return data;
            } catch (IOException ignored) {
            }
        }
        return null;
    }

    /** A colouring saved at the drawing's size, spread on the finer colour grid. */
    static byte[] fine(byte[] coarse, int w, int h) {
        int pw = w * 2;
        byte[] out = new byte[w * h * 4];
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++) {
                byte v = coarse[y * w + x];
                int f = (y * 2) * pw + x * 2;
                out[f] = v;
                out[f + 1] = v;
                out[f + pw] = v;
                out[f + pw + 1] = v;
            }
        return out;
    }

    static synchronized void savePaint(Context c, String id, byte[] paint) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(paint.length / 8);
        try (DeflaterOutputStream out = new DeflaterOutputStream(bytes, new Deflater(Deflater.BEST_SPEED), 1 << 16)) {
            out.write(paint);
        }
        File f = paintFile(c, id);
        if (f.exists()) {
            File bak = new File(f.getPath() + ".bak");
            bak.delete();
            f.renameTo(bak);
        }
        writeAtomic(f, bytes.toByteArray());
    }

    static synchronized void saveThumb(Context c, String id, Bitmap b) {
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            b.compress(Bitmap.CompressFormat.PNG, 100, bytes);
            writeAtomic(thumbFile(c, id), bytes.toByteArray());
        } catch (IOException ignored) {
        }
    }

    static File filmFile(Context c, String id) {
        return new File(dir(c), id + ".film");
    }

    /** The recorded strokes of a drawing, or null if there are none (or the file is damaged). */
    static Film loadFilm(Context c, String id, int w, int h) {
        File f = filmFile(c, id);
        if (!f.exists()) return null;
        try (java.io.DataInputStream in = new java.io.DataInputStream(new InflaterInputStream(new BufferedInputStream(new FileInputStream(f))))) {
            return Film.read(in, w, h);
        } catch (Exception e) {
            return null;
        }
    }

    static void saveFilm(Context c, String id, Film film) throws IOException {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        try (java.io.DataOutputStream out = new java.io.DataOutputStream(new java.util.zip.DeflaterOutputStream(bytes))) {
            film.write(out);
        }
        writeAtomic(filmFile(c, id), bytes.toByteArray());
    }

    static void reset(Context c, String id) {
        filmFile(c, id).delete();
        paintFile(c, id).delete();
        new File(paintFile(c, id).getPath() + ".bak").delete();
        metaFile(c, id).delete();
        thumbFile(c, id).delete();
    }

    static void writeAtomic(File target, byte[] data) throws IOException {
        File tmp = new File(target.getPath() + ".tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
            out.getFD().sync();
        }
        if (!tmp.renameTo(target)) {
            target.delete();
            if (!tmp.renameTo(target)) throw new IOException("Enregistrement impossible");
        }
    }

    /** Whole progress folder as one zip (to keep a copy outside the app). */
    static void exportAll(Context c, OutputStream raw) throws IOException {
        try (ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(raw))) {
            File[] files = dir(c).listFiles();
            if (files == null) return;
            byte[] buf = new byte[1 << 16];
            for (File f : files) {
                if (f.getName().endsWith(".tmp")) continue;
                zip.putNextEntry(new ZipEntry(f.getName()));
                try (InputStream in = new FileInputStream(f)) {
                    int n;
                    while ((n = in.read(buf)) > 0) zip.write(buf, 0, n);
                }
                zip.closeEntry();
            }
        }
    }

    static int importAll(Context c, InputStream raw) throws IOException {
        int count = 0;
        try (ZipInputStream zip = new ZipInputStream(new BufferedInputStream(raw))) {
            ZipEntry e;
            byte[] buf = new byte[1 << 16];
            while ((e = zip.getNextEntry()) != null) {
                String name = new File(e.getName()).getName();
                if (e.isDirectory() || !name.matches("[A-Za-z0-9_.-]+")) continue;
                ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                int n;
                while ((n = zip.read(buf)) > 0) {
                    bytes.write(buf, 0, n);
                    if (bytes.size() > 64 * 1024 * 1024) throw new IOException("Fichier trop gros");
                }
                writeAtomic(new File(dir(c), name), bytes.toByteArray());
                if (name.endsWith(".peinture")) count++;
            }
        }
        return count;
    }

    static String readAll(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        return b.toString("UTF-8");
    }

    private Store() {}
}
