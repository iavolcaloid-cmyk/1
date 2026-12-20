package fr.mysterecolor.royal;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.*;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.text.TextPaint;
import android.text.TextUtils;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class MainActivity extends Activity {
    private static final int EXPORT = 41, IMPORT = 42;

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final ExecutorService loader = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());
    private List<Store.Entry> entries = new ArrayList<>();
    private String filter = "Tous";
    private LruCache<String, Bitmap> thumbs;

    // current drawing
    private Store.Entry open;
    private ColoringView page;
    private PaletteBar bar;
    private TextView progressText;
    private TextView compareBtn, endBtn;
    private TextView hoverText;
    private Film openFilm;
    private long timeBase;
    private int strokeBase;
    private boolean dirty;
    private final Runnable autosave = this::saveNow;
    /** Rebuilds the screen on display when the tablet is turned. */
    private Runnable relayout;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(Theme.PLUM_DARK);
        getWindow().setNavigationBarColor(Theme.PLUM_DARK);
        int mem = (int) Math.min(Runtime.getRuntime().maxMemory() / 10, 40L * 1024 * 1024);
        thumbs = new LruCache<String, Bitmap>(mem) {
            @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
        };
        try {
            entries = Store.catalog(this);
        } catch (Exception e) {
            fatal("La bibliothèque n’a pas pu être lue.", e);
            return;
        }
        library();
        reportPreviousCrash();
    }

    // =================================================================== library

    @Override
    public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (relayout != null) relayout.run();
    }

    private void library() {
        open = null;
        relayout = this::library;
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        FrameLayout root = new FrameLayout(this);
        root.setBackground(new ImperialBackdrop(getResources().getDisplayMetrics().density));
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int side = Theme.dpi(this, 40);
        column.setPadding(side, Theme.dpi(this, 14), side, 0);
        root.addView(column);

        FrameLayout header = new FrameLayout(this);
        ImageView banner = new ImageView(this);
        banner.setAdjustViewBounds(true);
        banner.setScaleType(ImageView.ScaleType.FIT_CENTER);
        try (InputStream in = getAssets().open("royal-header.png")) {
            banner.setImageBitmap(BitmapFactory.decodeStream(in));
        } catch (Exception ignored) {
        }
        int avail = getResources().getDisplayMetrics().widthPixels - 2 * side;
        int bh = Math.min(Theme.dpi(this, 200), avail * 315 / 1024), bw = bh * 1024 / 315;
        banner.setScaleType(ImageView.ScaleType.FIT_XY);
        header.addView(banner, new FrameLayout.LayoutParams(bw, bh));
        View gear = new View(this); // the gear drawn in the banner opens the options
        gear.setContentDescription("Options et sauvegardes");
        gear.setOnClickListener(v -> options());
        gear.setBackground(getDrawable(android.R.drawable.list_selector_background));
        FrameLayout.LayoutParams gp = new FrameLayout.LayoutParams(Math.max(Theme.dpi(this, 48), bw * 80 / 1024), Math.max(Theme.dpi(this, 48), bh * 80 / 315));
        gp.leftMargin = bw * 12 / 1024;
        gp.topMargin = bh * 50 / 315;
        header.addView(gear, gp);
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(bw, bh);
        hp.gravity = Gravity.CENTER_HORIZONTAL;
        column.addView(header, hp);

        LinearLayout tabs = new LinearLayout(this);
        tabs.setGravity(Gravity.CENTER);
        tabs.setPadding(0, Theme.dpi(this, 10), 0, Theme.dpi(this, 10));
        final GridView grid = new GridView(this);
        final List<Store.Entry> shown = new ArrayList<>();
        final List<TextView> tabViews = new ArrayList<>();
        final BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return shown.size(); }
            @Override public Object getItem(int i) { return shown.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup parent) {
                Card card = v instanceof Card ? (Card) v : new Card(MainActivity.this);
                card.bind(shown.get(i));
                return card;
            }
        };
        String[] names = {"Tous", "En cours", "Terminés"};
        for (String name : names) {
            final TextView t = Theme.button(this, name, name.equals(filter));
            t.setOnClickListener(v -> {
                filter = name;
                for (TextView o : tabViews) Theme.style(o, o == t);
                applyFilter(shown);
                adapter.notifyDataSetChanged();
            });
            tabViews.add(t);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.leftMargin = lp.rightMargin = Theme.dpi(this, 6);
            tabs.addView(t, lp);
        }
        View tabGap = new View(this);
        tabs.addView(tabGap, new LinearLayout.LayoutParams(Theme.dpi(this, 22), 1));
        TextView gallery = Theme.button(this, "✦ Galerie des trésors", false);
        gallery.setOnClickListener(v -> showGallery());
        tabs.addView(gallery);
        View tabGap2 = new View(this);
        tabs.addView(tabGap2, new LinearLayout.LayoutParams(Theme.dpi(this, 12), 1));
        TextView stats = Theme.button(this, "Statistiques", false);
        stats.setOnClickListener(v -> showStats());
        tabs.addView(stats);
        View tabGap3 = new View(this);
        tabs.addView(tabGap3, new LinearLayout.LayoutParams(Theme.dpi(this, 12), 1));
        TextView random = Theme.button(this, "Au hasard", false);
        random.setOnClickListener(v -> pickRandom(null));
        tabs.addView(random);
        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.setFillViewport(true);
        tabScroll.addView(tabs, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        column.addView(tabScroll);
        column.addView(Ornament.divider(this), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dpi(this, 22)));

        grid.setColumnWidth(Theme.dpi(this, 190));
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(Theme.dpi(this, 14));
        grid.setVerticalSpacing(Theme.dpi(this, 14));
        grid.setPadding(0, 0, 0, Theme.dpi(this, 30));
        grid.setClipToPadding(false);
        grid.setSelector(new ColorDrawable(Color.TRANSPARENT));
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, i, id) -> openArt(shown.get(i)));
        column.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        applyFilter(shown);
        setContentView(root);
    }

    private void applyFilter(List<Store.Entry> shown) {
        shown.clear();
        for (Store.Entry e : entries) {
            boolean done = e.done(), started = e.progress > 0 || e.updated > 0;
            if (filter.equals("Tous") || filter.equals("En cours") && started && !done || filter.equals("Terminés") && done) shown.add(e);
        }
    }

    /** A library card: blank (or partly coloured) miniature, title and gold progress bar. */
    private final class Card extends View {
        Store.Entry entry;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        final RectF r = new RectF();
        final Path clip = new Path();

        Card(Context c) {
            super(c);
        }

        void bind(Store.Entry e) {
            entry = e;
            setContentDescription(e.title);
            invalidate();
        }

        @Override
        protected void onMeasure(int wm, int hm) {
            int w = MeasureSpec.getSize(wm);
            setMeasuredDimension(w, (int) (w * 1.22f) + Theme.dpi(getContext(), 54));
        }

        @Override
        protected void onDraw(Canvas c) {
            float d = getResources().getDisplayMetrics().density;
            int w = getWidth();
            float imgH = w * 1.22f;
            r.set(d, d, w - d, getHeight() - d);
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xff2a0f22);
            c.drawRoundRect(r, 14 * d, 14 * d, p);
            Bitmap b = thumb(entry);
            r.set(8 * d, 8 * d, w - 8 * d, imgH);
            clip.reset();
            clip.addRoundRect(r, 9 * d, 9 * d, Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            p.setColor(Theme.PAPER);
            c.drawRect(r, p);
            if (b != null) {
                float s = Math.min(r.width() / b.getWidth(), r.height() / b.getHeight());
                float bw = b.getWidth() * s, bh = b.getHeight() * s;
                RectF dst = new RectF(r.centerX() - bw / 2, r.centerY() - bh / 2, r.centerX() + bw / 2, r.centerY() + bh / 2);
                c.drawBitmap(b, null, dst, p);
            }
            c.restore();
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(1.6f * d);
            p.setShader(Ornament.gold(0, 0, w, getHeight()));
            r.set(d, d, w - d, getHeight() - d);
            c.drawRoundRect(r, 14 * d, 14 * d, p);
            p.setStrokeWidth(.7f * d);
            p.setAlpha(140);
            r.set(5 * d, 5 * d, w - 5 * d, imgH + 3 * d);
            c.drawRoundRect(r, 11 * d, 11 * d, p);
            p.setAlpha(255);
            p.setShader(null);
            if (entry.done() && !entry.test) Ornament.crown(c, p, w / 2f, 18 * d, 30 * d);
            p.setStyle(Paint.Style.FILL);
            p.setTypeface(Theme.SERIF);
            p.setTextSize(15 * d);
            float pct = entry.progress;
            String label = entry.test ? "Test" : pct >= 0.999f ? "Terminé" : Math.round(pct * 100) + " %";
            TextPaint tp = new TextPaint(p);
            tp.setTypeface(Theme.SANS);
            tp.setTextSize(12 * d);
            float labelW = tp.measureText(label);
            p.setColor(Theme.CREAM);
            p.setTextAlign(Paint.Align.LEFT);
            TextPaint titleP = new TextPaint(p);
            CharSequence t = TextUtils.ellipsize(entry.title, titleP, w - 34 * d - labelW, TextUtils.TruncateAt.END);
            c.drawText(t, 0, t.length(), 12 * d, imgH + 24 * d, p);
            float y = imgH + 38 * d;
            p.setColor(0x44f3dba0);
            c.drawRoundRect(12 * d, y, w - 12 * d, y + 5 * d, 3 * d, 3 * d, p);
            p.setColor(pct >= 0.999f ? 0xff9fd39a : Theme.GOLD);
            c.drawRoundRect(12 * d, y, 12 * d + (w - 24 * d) * Math.min(1, pct), y + 5 * d, 3 * d, 3 * d, p);
            p.setTextAlign(Paint.Align.RIGHT);
            p.setTypeface(Theme.SANS);
            p.setTextSize(12 * d);
            p.setColor(Theme.GOLD_LIGHT);
            c.drawText(label, w - 12 * d, imgH + 24 * d, p);
        }
    }

    private Bitmap thumb(Store.Entry e) {
        String key = e.id + ":" + e.updated;
        Bitmap b = thumbs.get(key);
        if (b != null) return b;
        loader.execute(() -> {
            Bitmap loaded = null;
            File f = Store.thumbFile(this, e.id);
            if (f.exists()) loaded = BitmapFactory.decodeFile(f.getPath());
            if (loaded == null) {
                try (InputStream in = getAssets().open("art/" + e.dir + "/thumb.png")) {
                    loaded = BitmapFactory.decodeStream(in);
                } catch (Exception ignored) {
                }
            }
            if (loaded != null) {
                final Bitmap fin = loaded;
                ui.post(() -> {
                    thumbs.put(key, fin);
                    View root = getWindow().getDecorView();
                    root.invalidate();
                    invalidateAll(root);
                });
            }
        });
        return null;
    }

    private static void invalidateAll(View v) {
        v.invalidate();
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) invalidateAll(g.getChildAt(i));
        }
    }

    // =================================================================== colouring

    private void openArt(Store.Entry e) {
        FrameLayout wait = new FrameLayout(this);
        wait.setBackground(new ImperialBackdrop(getResources().getDisplayMetrics().density));
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        ProgressBar spin = new ProgressBar(this);
        box.addView(spin);
        TextView t = new TextView(this);
        t.setText("Ouverture de " + e.title + "…");
        t.setTextColor(Theme.GOLD_LIGHT);
        t.setTypeface(Theme.SERIF);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        t.setPadding(0, Theme.dpi(this, 14), 0, 0);
        box.addView(t);
        wait.addView(box, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(wait);
        relayout = null;
        loader.execute(() -> {
            try {
                Art art;
                try (InputStream in = getAssets().open("art/" + e.dir + "/art.bin")) {
                    art = Art.read(in);
                }
                byte[] paint = Store.loadPaint(this, e.id, art.w, art.h, art.palette.length);
                Film loaded = Store.loadFilm(this, e.id, art.w, art.h);
                if (loaded == null) {
                    loaded = new Film();
                    if (paint != null) for (byte v : paint) if (v != 0) { loaded.baseline = paint.clone(); break; }
                }
                final Film film = loaded;
                ui.post(() -> {
                    openFilm = film;
                    showPage(e, art, paint); // la palette proposée est prise directement
                });
            } catch (Throwable error) {
                ui.post(() -> {
                    library();
                    message("Ce coloriage n’a pas pu s’ouvrir", "Ta progression n’a pas été touchée. Détail : " + error);
                });
            }
        });
    }

    private void showPalette(Store.Entry e, Art art, byte[] paint) {
        open = null;
        relayout = () -> showPalette(e, art, paint);
        PaletteMaker maker = new PaletteMaker(this, e, art.palette, new PaletteMaker.Callbacks() {
            @Override public void back() { library(); }
            @Override public void save() {
                final Store.Entry entry = e;
                io.execute(() -> {
                    try {
                        Store.writeMeta(MainActivity.this, entry);
                    } catch (Exception ignored) {
                    }
                });
            }
            @Override public void locked() { showPage(e, art, paint); }
        });
        setContentView(maker.view);
    }

    private void showPage(Store.Entry e, Art art, byte[] paint) {
        open = e;
        relayout = null; // the page stretches by itself
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        int[] colors = art.palette.clone();
        if (!e.test && e.custom != null && e.custom.length == colors.length)
            for (int k = 0; k < colors.length; k++)
                if (e.locked || (e.made != null && k < e.made.length && e.made[k])) colors[k] = e.custom[k];
        final android.content.SharedPreferences prefs = prefs();
        ColoringView.initialRenderMode = 0; // plain colour (the felt / pencil looks were removed)
        try {
            page = new ColoringView(this, art, paint, colors);
        } catch (OutOfMemoryError oom) {
            library();
            message("Mémoire insuffisante", "Ferme les autres applications puis réessaie. Ta progression n’a pas été touchée.");
            return;
        }
        page.film = openFilm;
        timeBase = e.timeMs;
        strokeBase = e.strokes;
        // last settings used (brush size, tool, outlines)
        page.brushDp = Math.max(0.1f, Math.min(120f, prefs.getFloat("taille", page.brushDp)));
        if (prefs.getBoolean("gomme", false)) page.tool = ColoringView.Tool.ERASER;
        else if (prefs.getBoolean("minicase", false)) page.tool = ColoringView.Tool.MINI;
        page.hoverEnabled = prefs.getBoolean("survol", true);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(new ImperialBackdrop(getResources().getDisplayMetrics().density));

        // --- top bar
        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setBackground(new Ornament.Band(this, false));
        int p8 = Theme.dpi(this, 8);
        top.setPadding(p8, p8, p8, p8);
        TextView back = Theme.button(this, "‹ Bibliothèque", false);
        back.setOnClickListener(v -> closePage());
        top.addView(back);
        TextView title = new TextView(this);
        title.setText(e.title);
        title.setTextColor(Theme.GOLD_LIGHT);
        title.setTypeface(Theme.SERIF_BOLD);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19);
        title.setPadding(Theme.dpi(this, 16), 0, Theme.dpi(this, 8), 0);
        title.setSingleLine(true);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        progressText = new TextView(this);
        progressText.setTextColor(Theme.CREAM);
        progressText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        progressText.setPadding(Theme.dpi(this, 8), 0, Theme.dpi(this, 12), 0);
        hoverText = new TextView(this);
        hoverText.setTextColor(Theme.GOLD_LIGHT);
        hoverText.setTypeface(Theme.SERIF_BOLD);
        hoverText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        hoverText.setGravity(Gravity.CENTER_VERTICAL);
        hoverText.setPadding(Theme.dpi(this, 8), 0, Theme.dpi(this, 8), 0);
        top.addView(hoverText);
        top.addView(progressText);
        TextView undo = Theme.button(this, "↶ Annuler", false);
        undo.setOnClickListener(v -> page.undo());
        TextView redo = Theme.button(this, "↷", false);
        redo.setOnClickListener(v -> page.redo());
        compareBtn = Theme.button(this, "Avant / Après", false);
        compareBtn.setOnClickListener(v -> showCompare());
        compareBtn.setVisibility(page.progress() >= 0.999f || e.done() ? View.VISIBLE : View.GONE);
        top.addView(compareBtn);
        top.addView(gap());
        top.addView(undo);
        top.addView(gap());
        top.addView(redo);
        root.addView(top);

        // --- tools row
        HorizontalScrollView toolScroll = new HorizontalScrollView(this);
        toolScroll.setHorizontalScrollBarEnabled(false);
        toolScroll.setBackground(new Ornament.Band(this, false));
        LinearLayout tools = new LinearLayout(this);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(p8, Theme.dpi(this, 6), p8, Theme.dpi(this, 6));
        toolScroll.addView(tools);
        final List<TextView> toolButtons = new ArrayList<>();
        String[] toolNames = {"Pinceau", "Gomme", "Mini-case"};
        ColoringView.Tool[] toolValues = {ColoringView.Tool.BRUSH, ColoringView.Tool.ERASER, ColoringView.Tool.MINI};
        for (int k = 0; k < 3; k++) {
            final ColoringView.Tool tool = toolValues[k];
            final TextView b = Theme.button(this, toolNames[k], page.tool == tool);
            b.setOnClickListener(v -> {
                page.tool = tool;
                prefs.edit().putBoolean("gomme", tool == ColoringView.Tool.ERASER)
                        .putBoolean("minicase", tool == ColoringView.Tool.MINI).apply();
                for (TextView o : toolButtons) Theme.style(o, o == b);
            });
            toolButtons.add(b);
            tools.addView(b);
            tools.addView(gap());
        }
        TextView sizeLabel = new TextView(this);
        sizeLabel.setText("Taille");
        sizeLabel.setTextColor(Theme.CREAM);
        sizeLabel.setPadding(Theme.dpi(this, 10), 0, Theme.dpi(this, 4), 0);
        tools.addView(sizeLabel);
        // brush size typed in, with − / + for one step (more precise than a slider)
        final android.widget.EditText size = new android.widget.EditText(this);
        size.setInputType(android.text.InputType.TYPE_CLASS_NUMBER | android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL);
        size.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE);
        size.setSingleLine(true);
        size.setGravity(Gravity.CENTER);
        size.setTextColor(Theme.GOLD_LIGHT);
        size.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        size.setBackground(Theme.card(this, 0x55000000));
        size.setText(fmtSize(page.brushDp));
        size.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(android.text.Editable s) {
                try {
                    float v = Float.parseFloat(s.toString().replace(',', '.'));
                    if (v >= 0.1f && v <= 120f) {
                        page.brushDp = v;
                        prefs.edit().putFloat("taille", v).apply();
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        });
        size.setOnEditorActionListener((v, id, ev) -> {
            size.setText(fmtSize(page.brushDp));
            size.clearFocus();
            android.view.inputmethod.InputMethodManager im =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (im != null) im.hideSoftInputFromWindow(size.getWindowToken(), 0);
            return true;
        });
        TextView minus = Theme.button(this, "−", false);
        minus.setOnClickListener(v -> {
            page.brushDp = page.brushDp <= 1.001f ? Math.max(0.1f, Math.round(page.brushDp * 10 - 1) / 10f)
                    : Math.max(1f, page.brushDp - 1);
            prefs.edit().putFloat("taille", page.brushDp).apply();
            size.setText(fmtSize(page.brushDp));
        });
        TextView plus = Theme.button(this, "+", false);
        plus.setOnClickListener(v -> {
            page.brushDp = page.brushDp < 0.999f ? Math.round(page.brushDp * 10 + 1) / 10f : Math.min(120f, page.brushDp + 1);
            prefs.edit().putFloat("taille", page.brushDp).apply();
            size.setText(fmtSize(page.brushDp));
        });
        tools.addView(minus);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(Theme.dpi(this, 76), ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.leftMargin = sp.rightMargin = Theme.dpi(this, 6);
        tools.addView(size, sp);
        tools.addView(plus);
        tools.addView(gap());
        // trois feutres préréglés : un toucher prend la taille, un appui long y range la taille actuelle
        final float[] defaults = {0.3f, 2f, 8f};
        for (int k = 0; k < 3; k++) {
            final String key = "feutre" + k;
            final float def = defaults[k];
            final TextView f = Theme.button(this, "✎ " + fmtSize(prefs.getFloat(key, defaults[k])), false);
            f.setOnClickListener(v -> {
                page.brushDp = prefs.getFloat(key, def);
                prefs.edit().putFloat("taille", page.brushDp).apply();
                size.setText(fmtSize(page.brushDp));
            });
            f.setOnLongClickListener(v -> {
                prefs.edit().putFloat(key, page.brushDp).apply();
                f.setText("✎ " + fmtSize(page.brushDp));
                Toast.makeText(this, "Feutre réglé sur la taille " + fmtSize(page.brushDp), Toast.LENGTH_SHORT).show();
                return true;
            });
            tools.addView(f);
            tools.addView(gap());
        }
        tools.addView(gap());
        final TextView spot = Theme.button(this, "Repérer les cases", false);
        spot.setOnClickListener(v -> {
            page.setHighlight(!page.highlight);
            Theme.style(spot, page.highlight);
        });
        tools.addView(spot);
        tools.addView(gap());
        page.hideHiliteWhilePainting = prefs.getBoolean("repereMasque", false);
        final TextView spotHide = Theme.button(this, page.hideHiliteWhilePainting ? "Repérage : caché en coloriant" : "Repérage : toujours visible", page.hideHiliteWhilePainting);
        spotHide.setOnClickListener(v -> {
            page.hideHiliteWhilePainting = !page.hideHiliteWhilePainting;
            prefs.edit().putBoolean("repereMasque", page.hideHiliteWhilePainting).apply();
            spotHide.setText(page.hideHiliteWhilePainting ? "Repérage : caché en coloriant" : "Repérage : toujours visible");
            Theme.style(spotHide, page.hideHiliteWhilePainting);
        });
        tools.addView(spotHide);
        tools.addView(gap());
        page.fillMicro = prefs.getBoolean("remplirMicro", false);
        final TextView fillBtn = Theme.button(this, page.fillMicro ? "Remplir micro-cases : oui" : "Remplir micro-cases : non", page.fillMicro);
        fillBtn.setOnClickListener(v -> {
            page.fillMicro = !page.fillMicro;
            prefs.edit().putBoolean("remplirMicro", page.fillMicro).apply();
            fillBtn.setText(page.fillMicro ? "Remplir micro-cases : oui" : "Remplir micro-cases : non");
            Theme.style(fillBtn, page.fillMicro);
        });
        tools.addView(fillBtn);
        tools.addView(gap());
        final TextView hoverBtn = Theme.button(this, page.hoverEnabled ? "Survol : oui" : "Survol : non", page.hoverEnabled);
        hoverBtn.setOnClickListener(v -> {
            page.setHoverEnabled(!page.hoverEnabled);
            hoverBtn.setText(page.hoverEnabled ? "Survol : oui" : "Survol : non");
            Theme.style(hoverBtn, page.hoverEnabled);
            prefs().edit().putBoolean("survol", page.hoverEnabled).apply();
        });
        tools.addView(hoverBtn);
        tools.addView(gap());
        TextView palette = Theme.button(this, "Ma couleur", false);
        palette.setOnClickListener(v -> editColor(page.selected));
        tools.addView(palette);
        tools.addView(gap());
        TextView fitBtn = Theme.button(this, "Page entière", false);
        fitBtn.setOnClickListener(v -> page.fit());
        tools.addView(fitBtn);
        tools.addView(gap());
        if (page.film != null) {
            TextView filmBtn = Theme.button(this, "Film", false);
            filmBtn.setOnClickListener(v -> showFilm());
            tools.addView(filmBtn);
            tools.addView(gap());
        }
        TextView shareBtn = Theme.button(this, "Partager", false);
        shareBtn.setOnClickListener(v -> shareMenu());
        tools.addView(shareBtn);
        endBtn = null;
        if (!e.test && !e.done()) {
            tools.addView(gap());
            final TextView endBtn = Theme.button(this, "Terminer", false);
            this.endBtn = endBtn;
            endBtn.setVisibility(page.progress() >= 0.95f ? View.VISIBLE : View.GONE); // shown near the end
            endBtn.setOnClickListener(v -> Royal.dialog(this, "Terminer ce dessin ?",
                    "Le vrai dessin va être dévoilé. Ton coloriage reste tel quel, et tu pourras continuer à colorier ensuite.",
                    "Pas encore", null, "Terminer", () -> {
                        endBtn.setVisibility(View.GONE);
                        this.endBtn = null;
                        celebrate();
                    }));
            tools.addView(endBtn);
        }
        LinearLayout testRow = null;
        if (e.test) {
            testRow = new LinearLayout(this);
            testRow.setGravity(Gravity.CENTER);
            testRow.setBackground(new Ornament.Band(this, false));
            testRow.setPadding(p8, Theme.dpi(this, 4), p8, Theme.dpi(this, 6));
            TextView hint = new TextView(this);
            hint.setText("Coloriage test : vérifie la page vierge et le résultat final  ");
            hint.setTextColor(Theme.GOLD_LIGHT);
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            testRow.addView(hint);
            final TextView compare = Theme.button(this, "Avant / Après", false);
            compare.setOnClickListener(v -> {
                page.setShowResult(!page.showResult);
                Theme.style(compare, page.showResult);
            });
            testRow.addView(compare);
            testRow.addView(gap());
            TextView auto = Theme.button(this, "Tout colorier (test)", false);
            auto.setOnClickListener(v -> page.autoFill());
            testRow.addView(auto);
            testRow.addView(gap());
            TextView restart = Theme.button(this, "Recommencer", false);
            restart.setOnClickListener(v -> Royal.dialog(this, "Recommencer le test ?",
                    "Effacer ce coloriage test et repartir de la page vierge ?", "Annuler", null, "Effacer", () -> {
                        Store.reset(this, e.id);
                        e.progress = 0;
                        e.updated = 0;
                        page.release();
                        page = null;
                        openArt(e);
                    }));
            testRow.addView(restart);
        }
        root.addView(toolScroll);
        if (testRow != null) root.addView(testRow);

        root.addView(page, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        bar = new PaletteBar(this, page.colors);
        bar.setBackground(new Ornament.Band(this, true));
        bar.listener = new PaletteBar.Listener() {
            @Override public void onPick(int k) { page.select(k); refreshBar(); }
            @Override public void onEdit(int k) { page.select(k); refreshBar(); editColor(k); }
        };
        root.addView(bar);

        page.listener = new ColoringView.Listener() {
            @Override public void onProgress(float f) { showProgress(f); }
            @Override public void onNumberTapped(int k) {
                Toast.makeText(MainActivity.this, "Cette case porte le n° " + (k + 1), Toast.LENGTH_SHORT).show();
            }
            @Override public void onNumberPicked(int k) {
                if (page == null) return;
                page.select(k);
                refreshBar(); // la barre de feutres défile jusqu'au n° choisi
                Toast.makeText(MainActivity.this, "Feutre n° " + (k + 1) + " pris", Toast.LENGTH_SHORT).show();
            }
            @Override public void onToolChanged(ColoringView.Tool t) {
                ColoringView.Tool[] order = {ColoringView.Tool.BRUSH, ColoringView.Tool.ERASER, ColoringView.Tool.MINI};
                for (int i = 0; i < toolButtons.size() && i < order.length; i++) Theme.style(toolButtons.get(i), order[i] == t);
                prefs.edit().putBoolean("gomme", t == ColoringView.Tool.ERASER)
                        .putBoolean("minicase", t == ColoringView.Tool.MINI).apply();
                Toast.makeText(MainActivity.this, t == ColoringView.Tool.MINI ? "Mini-case activé" : "Mini-case désactivé : pinceau normal",
                        Toast.LENGTH_SHORT).show();
            }
            @Override public void onFillRefused() {
                Toast.makeText(MainActivity.this, "Remplissage réservé aux micro-cases : celle-ci se colorie à la main", Toast.LENGTH_SHORT).show();
            }
            @Override public void onCompleted() { celebrate(); }
            @Override public void onHover(int k) { showHover(k); }
            @Override public void onChanged() {
                dirty = true;
                ui.removeCallbacks(autosave);
                ui.postDelayed(autosave, 8000);
                barRefreshSoon();
            }
        };
        setContentView(root);
        showProgress(page.progress());
        refreshBar();
    }

    private final Runnable barRefresh = this::refreshBar;

    private void barRefreshSoon() {
        ui.removeCallbacks(barRefresh);
        ui.postDelayed(barRefresh, 250);
    }

    private void refreshBar() {
        if (page == null) return;
        float[] done = new float[page.colors.length];
        for (int k = 0; k < done.length; k++) done[k] = page.colorProgress(k);
        bar.update(page.colors, done, page.selected);
    }

    /** Number of the cell under the S Pen, with a dot of its colour. */
    private void showHover(int k) {
        if (hoverText == null || page == null) return;
        if (k < 0) {
            hoverText.setText("");
            hoverText.setCompoundDrawables(null, null, null, null);
            return;
        }
        hoverText.setText("Case n° " + (k + 1));
        android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
        dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dot.setColor(page.colors[k]);
        dot.setStroke(Theme.dpi(this, 1), Theme.GOLD);
        int s = Theme.dpi(this, 18);
        dot.setBounds(0, 0, s, s);
        hoverText.setCompoundDrawables(dot, null, null, null);
        hoverText.setCompoundDrawablePadding(Theme.dpi(this, 8));
    }

    private void showProgress(float f) {
        if (endBtn != null && open != null && !open.done())
            endBtn.setVisibility(f >= 0.95f ? View.VISIBLE : View.GONE);
        if (progressText != null) progressText.setText(String.format(java.util.Locale.FRANCE, "%.1f %%", Math.min(100f, f * 100)));
        // a quarter, half, three quarters: a short royal celebration, once per drawing
        if (open != null && !open.test && f < 0.999f) {
            int step = Math.min(3, (int) (f * 4));
            String key = "palier-" + open.id;
            int reached = prefs().getInt(key, -1);
            if (reached < 0) prefs().edit().putInt(key, step).apply(); // first look: no fanfare
            else if (step > reached) {
                prefs().edit().putInt(key, step).apply();
                Milestone.show(this, step);
            }
        }
    }

    private View gap() {
        View v = new View(this);
        v.setLayoutParams(new LinearLayout.LayoutParams(Theme.dpi(this, 8), 1));
        return v;
    }

    private void editColor(int k) {
        if (page == null) return;
        ColorPicker.show(this, k, page.art.palette[k], page.colors[k], color -> {
            int[] c = page.colors.clone();
            c[k] = color;
            page.setColors(c);
            if (!open.test) {
                open.custom = c.clone();
                if (open.made == null) open.made = new boolean[c.length];
                java.util.Arrays.fill(open.made, true);
            }
            dirty = true;
            refreshBar();
            saveNow();
        });
    }

    private android.content.SharedPreferences prefs() {
        return getSharedPreferences("reglages", MODE_PRIVATE);
    }

    private static String fmtSize(float v) {
        return v == Math.round(v) ? String.valueOf(Math.round(v)) : String.valueOf(Math.round(v * 10) / 10f).replace('.', ',');
    }

    /** Draws a drawing not finished yet, other than the last one drawn. */
    private void pickRandom(Store.Entry previous) {
        List<Store.Entry> pool = new ArrayList<>();
        for (Store.Entry e : entries) if (!e.test && !e.done() && e != previous) pool.add(e);
        if (pool.isEmpty() && previous != null) pool.add(previous);
        if (pool.isEmpty()) {
            Royal.dialog(this, "Au hasard", "Tous les dessins sont terminés !", null, null, "Fermer", null);
            return;
        }
        final Store.Entry e = pool.get(new java.util.Random().nextInt(pool.size()));
        String state = e.progress > 0 ? "Déjà commencé : " + Math.round(e.progress * 100) + " %." : "Pas encore commencé.";
        Royal.dialog(this, e.title, "Le hasard a choisi ce dessin. " + state,
                "Un autre", () -> pickRandom(e), "Ouvrir", () -> openArt(e));
    }

    private void celebrate() {
        if (open != null && open.finished == 0 && !open.test) open.finished = System.currentTimeMillis();
        dirty = true;
        saveNow();
        if (compareBtn != null) compareBtn.setVisibility(View.VISIBLE);
        boolean hasFilm = page != null && page.film != null && !page.film.isEmpty();
        Royal.dialog(this, "Bravo !", "Le mystère est révélé ! Compare ton coloriage avec l’illustration originale"
                        + (hasFilm ? ", ou regarde le film de ton coloriage." : "."),
                hasFilm ? "Voir le film" : "Plus tard", hasFilm ? this::showFilm : null, "Comparer", this::showCompare);
    }

    /** Side by side (or one above the other on a portrait tablet): my colouring and the original. */
    private void showCompare() {
        if (open == null || page == null) return;
        Bitmap original;
        try (InputStream in = getAssets().open("art/" + open.dir + "/source.jpg")) {
            original = BitmapFactory.decodeStream(in);
        } catch (Exception e) {
            original = null;
        }
        Bitmap mine = page.snapshot(1200);
        boolean portrait = getResources().getConfiguration().screenWidthDp < getResources().getConfiguration().screenHeightDp;
        LinearLayout both = new LinearLayout(this);
        both.setTag("wide");
        both.setOrientation(portrait ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        int dm = Math.min(getResources().getDisplayMetrics().widthPixels, getResources().getDisplayMetrics().heightPixels);
        int imgH = portrait ? (int) (getResources().getDisplayMetrics().heightPixels * 0.30f) : (int) (dm * 0.62f);
        both.addView(comparePane("Mon coloriage", mine, imgH), new LinearLayout.LayoutParams(
                portrait ? ViewGroup.LayoutParams.MATCH_PARENT : 0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (original != null) both.addView(comparePane("L’original", original, imgH), new LinearLayout.LayoutParams(
                portrait ? ViewGroup.LayoutParams.MATCH_PARENT : 0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        both.setPadding(0, 0, 0, Theme.dpi(this, 14));
        Royal.dialog(this, "Avant / Après", statsLine(open), null, null, "Fermer", null, both);
    }

    private View comparePane(String label, Bitmap b, int imgH) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(Theme.dpi(this, 6), Theme.dpi(this, 4), Theme.dpi(this, 6), Theme.dpi(this, 4));
        TextView t = new TextView(this);
        t.setText(label);
        t.setTypeface(Theme.SERIF);
        t.setTextColor(Theme.GOLD_LIGHT);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        t.setGravity(Gravity.CENTER);
        col.addView(t);
        ImageView img = new ImageView(this);
        img.setImageBitmap(b);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        img.setBackground(Theme.card(this, 0x00000000));
        int p = Theme.dpi(this, 5);
        img.setPadding(p, p, p, p);
        col.addView(img, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, imgH));
        return col;
    }

    // =================================================================== film

    private void showFilm() {
        if (page == null || page.film == null || page.film.isEmpty()) {
            message("Pas encore de film", "Le film se crée pendant que tu colories : chaque trait est enregistré, puis rejoué en accéléré.");
            return;
        }
        final Film film = page.film.snapshot();
        final int[] colors = page.colors.clone();
        final Art art = page.art;
        final float sc = Math.min(1f, 1100f / Math.max(art.w, art.h));
        final Bitmap frame;
        try {
            frame = film.start(art.w, art.h, colors, Theme.PAPER, sc);
        } catch (OutOfMemoryError oom) {
            message("Mémoire insuffisante", "Ferme les autres applications puis réessaie.");
            return;
        }
        final Bitmap base = frame.copy(Bitmap.Config.ARGB_8888, false);
        final Canvas canvas = new Canvas(frame);
        final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        final ImageView img = new ImageView(this);
        img.setImageBitmap(frame);
        img.setScaleType(ImageView.ScaleType.FIT_CENTER);
        final int total = film.strokes();
        final android.animation.ValueAnimator anim = android.animation.ValueAnimator.ofInt(0, total);
        anim.setDuration(Math.max(6000, Math.min(25000, total * 30L)));
        anim.setInterpolator(new android.view.animation.LinearInterpolator());
        final int[] drawn = {0};
        anim.addUpdateListener(a -> {
            int upto = (int) a.getAnimatedValue();
            if (upto > drawn[0]) {
                film.draw(canvas, pen, colors, Theme.PAPER, sc, drawn[0], upto);
                drawn[0] = upto;
                img.invalidate();
            }
        });
        LinearLayout box = new LinearLayout(this);
        box.setTag("wide");
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int imgH = (int) (Math.min(dm.widthPixels, dm.heightPixels) * 0.62f);
        box.addView(img, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, imgH));
        TextView again = Theme.button(this, "↺ Rejouer", false);
        again.setOnClickListener(v -> {
            anim.cancel();
            canvas.drawBitmap(base, 0, 0, null);
            drawn[0] = 0;
            img.invalidate();
            anim.start();
        });
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ap.topMargin = Theme.dpi(this, 10);
        ap.bottomMargin = Theme.dpi(this, 14);
        box.addView(again, ap);
        android.app.Dialog d = Royal.dialog(this, "Le film de ton coloriage", statsLine(open), null, null, "Fermer", null, box);
        d.setOnDismissListener(x -> anim.cancel());
        anim.start();
    }

    // =================================================================== export / share

    private void shareMenu() {
        if (page == null || open == null) return;
        String[] items = {"Enregistrer mon coloriage dans la galerie photo", "Partager mon coloriage", "Partager l’avant / après"};
        Royal.menu(this, "Partager", items, which -> exportImage(which == 2, which != 0));
    }

    private void exportImage(boolean beforeAfter, boolean share) {
        if (android.os.Build.VERSION.SDK_INT < 29) {
            message("Indisponible", "L’enregistrement d’images demande Android 10 ou plus récent.");
            return;
        }
        final Bitmap mine = page.snapshot(2048);
        final Store.Entry e = open;
        Toast.makeText(this, "Préparation de l’image…", Toast.LENGTH_SHORT).show();
        io.execute(() -> {
            try {
                Bitmap original = null;
                if (beforeAfter) {
                    try (InputStream in = getAssets().open("art/" + e.dir + "/source.jpg")) {
                        original = BitmapFactory.decodeStream(in);
                    }
                }
                Bitmap out = framed(mine, original, e.title);
                Uri uri = saveToGallery(out, "Mystere-Color-" + e.id + (beforeAfter ? "-avant-apres-" : "-") + System.currentTimeMillis());
                ui.post(() -> {
                    if (share) {
                        Intent send = new Intent(Intent.ACTION_SEND);
                        send.setType("image/png");
                        send.putExtra(Intent.EXTRA_STREAM, uri);
                        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        startActivity(Intent.createChooser(send, "Partager mon coloriage"));
                    } else {
                        message("Enregistré", "Ton coloriage est dans la galerie photo, dossier « Mystère Color ».");
                    }
                });
            } catch (Throwable failure) {
                ui.post(() -> message("Impossible d’enregistrer l’image", String.valueOf(failure.getMessage())));
            }
        });
    }

    /** The colouring (and the original, if given) in a plum and gold mount with its title. */
    private Bitmap framed(Bitmap mine, Bitmap original, String title) {
        int side = 1400;
        int pad = 70, gap = 50, caption = 150, label = original != null ? 70 : 0;
        int n = original != null ? 2 : 1;
        float r = (float) mine.getHeight() / mine.getWidth();
        int ih = Math.round(side * r);
        int w = pad * 2 + side * n + gap * (n - 1), h = pad * 2 + label + ih + caption;
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.drawColor(Theme.PLUM_DARK);
        Paint gold = new Paint(Paint.ANTI_ALIAS_FLAG);
        gold.setStyle(Paint.Style.STROKE);
        gold.setShader(Ornament.gold(0, 0, w, h));
        gold.setStrokeWidth(14);
        c.drawRect(22, 22, w - 22, h - 22, gold);
        gold.setStrokeWidth(3);
        c.drawRect(40, 40, w - 40, h - 40, gold);
        Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        text.setTypeface(Theme.SERIF_BOLD);
        text.setColor(Theme.GOLD_LIGHT);
        text.setTextAlign(Paint.Align.CENTER);
        Bitmap[] imgs = original != null ? new Bitmap[]{mine, original} : new Bitmap[]{mine};
        String[] labels = {"Mon coloriage", "L’original"};
        Paint smooth = new Paint(Paint.FILTER_BITMAP_FLAG);
        for (int k = 0; k < n; k++) {
            float x = pad + k * (side + gap);
            if (label > 0) {
                text.setTextSize(44);
                c.drawText(labels[k], x + side / 2f, pad + 48, text);
            }
            RectF dst = new RectF(x, pad + label, x + side, pad + label + ih);
            c.drawBitmap(imgs[k], null, dst, smooth);
            gold.setStrokeWidth(5);
            c.drawRect(dst.left - 6, dst.top - 6, dst.right + 6, dst.bottom + 6, gold);
        }
        text.setTextSize(64);
        c.drawText(title, w / 2f, h - pad - caption / 2f + 10, text);
        text.setTypeface(Theme.SERIF);
        text.setTextSize(36);
        text.setColor(Theme.CREAM);
        c.drawText("Mystère Color", w / 2f, h - pad - 12, text);
        return out;
    }

    private Uri saveToGallery(Bitmap b, String name) throws Exception {
        android.content.ContentValues v = new android.content.ContentValues();
        v.put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, name + ".png");
        v.put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png");
        v.put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, android.os.Environment.DIRECTORY_PICTURES + "/Mystère Color");
        v.put(android.provider.MediaStore.Images.Media.IS_PENDING, 1);
        android.content.ContentResolver cr = getContentResolver();
        Uri uri = cr.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
        if (uri == null) throw new java.io.IOException("la galerie a refusé l’image");
        try (OutputStream out = cr.openOutputStream(uri)) {
            if (out == null || !b.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new java.io.IOException("écriture impossible");
        }
        v.clear();
        v.put(android.provider.MediaStore.Images.Media.IS_PENDING, 0);
        cr.update(uri, v, null, null);
        return uri;
    }

    // =================================================================== statistics

    private static String duration(long ms) {
        long min = ms / 60000;
        if (min < 1) return ms > 0 ? "moins d’une minute" : "0 min";
        long h = min / 60, m = min % 60;
        return h == 0 ? m + " min" : h + " h " + (m < 10 ? "0" : "") + m;
    }

    private static String date(long t) {
        return new java.text.SimpleDateFormat("d MMMM yyyy", java.util.Locale.FRANCE).format(new java.util.Date(t));
    }

    private long timeOf(Store.Entry e) {
        return e == open && page != null ? timeBase + page.activeMs : e.timeMs;
    }

    private int strokesOf(Store.Entry e) {
        return e == open && page != null ? strokeBase + page.strokeCount : e.strokes;
    }

    private String statsLine(Store.Entry e) {
        if (e == null || e.test) return null;
        long t = timeOf(e);
        int n = strokesOf(e);
        if (t == 0 && n == 0) return null;
        return "Temps passé : " + duration(t) + "  ·  " + n + " traits";
    }

    private void showStats() {
        int started = 0, done = 0, strokes = 0;
        long time = 0;
        Store.Entry longest = null, last = null;
        List<Store.Entry> list = new ArrayList<>();
        for (Store.Entry e : entries) {
            if (e.test) continue;
            boolean begun = e.progress > 0 || e.started > 0;
            if (!begun) continue;
            started++;
            list.add(e);
            if (e.done()) {
                done++;
                if (last == null || e.finished > last.finished) last = e;
            }
            time += timeOf(e);
            strokes += strokesOf(e);
            if (longest == null || timeOf(e) > timeOf(longest)) longest = e;
        }
        int total = 0;
        for (Store.Entry e : entries) if (!e.test) total++;
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        addStat(box, "Coloriages commencés", started + " / " + total);
        addStat(box, "Coloriages terminés", String.valueOf(done));
        addStat(box, "Temps passé à colorier", duration(time));
        addStat(box, "Traits de stylet", String.format(java.util.Locale.FRANCE, "%,d", strokes));
        if (longest != null && timeOf(longest) > 0) addStat(box, "Le plus long", longest.title + " (" + duration(timeOf(longest)) + ")");
        if (last != null && last.finished > 0) addStat(box, "Dernier terminé", last.title + ", le " + date(last.finished));
        if (!list.isEmpty()) {
            box.addView(Ornament.divider(this), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dpi(this, 24)));
            java.util.Collections.sort(list, (a, b) -> Long.compare(b.updated, a.updated));
            for (Store.Entry e : list)
                addStat(box, e.title, Math.round(e.progress * 100) + " %  ·  " + duration(timeOf(e)));
        }
        box.setPadding(0, 0, 0, Theme.dpi(this, 12));
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        scroll.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (int) (dm.heightPixels * 0.55f)));
        Royal.dialog(this, "Mes statistiques", "Le temps compte à partir de cette version.", null, null, "Fermer", null, scroll);
    }

    private void addStat(LinearLayout box, String name, String value) {
        LinearLayout row = new LinearLayout(this);
        row.setPadding(0, Theme.dpi(this, 5), 0, Theme.dpi(this, 5));
        TextView a = new TextView(this);
        a.setText(name);
        a.setTextColor(Theme.CREAM);
        a.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        row.addView(a, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView b = new TextView(this);
        b.setText(value);
        b.setTextColor(Theme.GOLD_LIGHT);
        b.setTypeface(Theme.SERIF);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        b.setGravity(Gravity.END);
        row.addView(b);
        box.addView(row);
    }

    // =================================================================== gallery of treasures

    private void showGallery() {
        open = null;
        relayout = this::showGallery;
        FrameLayout root = new FrameLayout(this);
        root.setBackground(new ImperialBackdrop(getResources().getDisplayMetrics().density));
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        int side = Theme.dpi(this, 56);
        column.setPadding(side, Theme.dpi(this, 18), side, 0);
        root.addView(column);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Theme.button(this, "‹ Bibliothèque", false);
        back.setOnClickListener(v -> library());
        top.addView(back);
        TextView title = new TextView(this);
        title.setText("Galerie des trésors");
        title.setTypeface(Theme.SERIF_BOLD);
        title.setTextColor(Theme.GOLD_LIGHT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28);
        title.setGravity(Gravity.CENTER);
        top.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        View balance = new View(this);
        top.addView(balance, new LinearLayout.LayoutParams(Theme.dpi(this, 150), 1));
        column.addView(top);
        column.addView(Ornament.divider(this), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dpi(this, 26)));

        final List<Store.Entry> done = new ArrayList<>();
        for (Store.Entry e : entries) if (!e.test && e.done()) done.add(e);
        java.util.Collections.sort(done, (a, b) -> Long.compare(Math.max(b.finished, b.updated), Math.max(a.finished, a.updated)));
        if (done.isEmpty()) {
            TextView empty = new TextView(this);
            empty.setText("Ta galerie est encore vide.\nChaque coloriage terminé viendra s’y exposer dans son cadre doré.");
            empty.setTextColor(Theme.CREAM);
            empty.setTypeface(Theme.SERIF);
            empty.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
            empty.setGravity(Gravity.CENTER);
            empty.setLineSpacing(0, 1.3f);
            column.addView(empty, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
            setContentView(root);
            return;
        }
        GridView grid = new GridView(this);
        grid.setColumnWidth(Theme.dpi(this, 300));
        grid.setNumColumns(GridView.AUTO_FIT);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(Theme.dpi(this, 26));
        grid.setVerticalSpacing(Theme.dpi(this, 26));
        grid.setPadding(0, Theme.dpi(this, 6), 0, Theme.dpi(this, 40));
        grid.setClipToPadding(false);
        grid.setSelector(new ColorDrawable(Color.TRANSPARENT));
        grid.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return done.size(); }
            @Override public Object getItem(int i) { return done.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View v, ViewGroup parent) {
                Store.Entry e = done.get(i);
                LinearLayout frame = new LinearLayout(MainActivity.this);
                frame.setOrientation(LinearLayout.VERTICAL);
                frame.setGravity(Gravity.CENTER_HORIZONTAL);
                frame.setBackground(new Ornament.Frame(MainActivity.this, Theme.PLUM_LIGHT, 10));
                int p = Theme.dpi(MainActivity.this, 22);
                frame.setPadding(p, p, p, Theme.dpi(MainActivity.this, 16));
                ImageView img = new ImageView(MainActivity.this);
                img.setScaleType(ImageView.ScaleType.FIT_CENTER);
                Bitmap thumb = thumbs.get(e.id);
                if (thumb == null) {
                    File f = Store.thumbFile(MainActivity.this, e.id);
                    if (f.exists()) thumb = BitmapFactory.decodeFile(f.getPath());
                    if (thumb != null) thumbs.put(e.id, thumb);
                }
                if (thumb != null) img.setImageBitmap(thumb);
                frame.addView(img, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dpi(MainActivity.this, 260)));
                TextView t = new TextView(MainActivity.this);
                t.setText(e.title);
                t.setTypeface(Theme.SERIF_BOLD);
                t.setTextColor(Theme.GOLD_LIGHT);
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
                t.setGravity(Gravity.CENTER);
                t.setPadding(0, Theme.dpi(MainActivity.this, 10), 0, 0);
                frame.addView(t);
                TextView sub = new TextView(MainActivity.this);
                String when = e.finished > 0 ? "Révélé le " + date(e.finished) : "Révélé";
                sub.setText(e.timeMs > 0 ? when + "  ·  " + duration(e.timeMs) : when);
                sub.setTextColor(Theme.CREAM);
                sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
                sub.setGravity(Gravity.CENTER);
                frame.addView(sub);
                return frame;
            }
        });
        grid.setOnItemClickListener((pa, v, i, id) -> openArt(done.get(i)));
        column.addView(grid, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
    }

    private void saveNow() {
        ui.removeCallbacks(autosave);
        if (page == null || open == null || !dirty) return;
        dirty = false;
        final byte[] snapshot = page.paint.clone();
        final Store.Entry e = open;
        final Art art = page.art;
        final int[] colors = page.colors.clone();
        e.progress = page.progress();
        e.updated = System.currentTimeMillis();
        e.timeMs = timeBase + page.activeMs;
        e.strokes = strokeBase + page.strokeCount;
        if (e.started == 0 && e.strokes > 0) e.started = e.updated;
        final Film film = page.film != null ? page.film.snapshot() : null;
        io.execute(() -> {
            try {
                Store.savePaint(this, e.id, snapshot);
                if (film != null) Store.saveFilm(this, e.id, film);
                Store.writeMeta(this, e);
                Store.saveThumb(this, e.id, miniature(art, snapshot, colors));
            } catch (Throwable failure) {
                ui.post(() -> Toast.makeText(this, "Enregistrement impossible : " + failure.getMessage(), Toast.LENGTH_LONG).show());
                dirty = true;
            }
        });
    }

    /** Library miniature: paper, the colours used and faint lines (still a mystery while unfinished). */
    static Bitmap miniature(Art art, byte[] paint, int[] colors) {
        int tw = 360, th = Math.max(1, Math.round(art.h * 360f / art.w));
        int[] px = new int[tw * th];
        for (int y = 0; y < th; y++) {
            int sy = Math.min(art.h - 1, (int) ((y + .5f) * art.h / th));
            for (int x = 0; x < tw; x++) {
                int sx = Math.min(art.w - 1, (int) ((x + .5f) * art.w / tw));
                int i = sy * art.w + sx;
                int v = paint[(sy * 2) * (art.w * 2) + sx * 2] & 0xff;
                int c = v == 0 ? Theme.PAPER : colors[v - 1];
                if (v == 0 && sx + 1 < art.w && art.region(i) != art.region(i + 1)) c = 0xffb4a8b0;
                px[y * tw + x] = c;
            }
        }
        return Bitmap.createBitmap(px, tw, th, Bitmap.Config.ARGB_8888);
    }

    private void closePage() {
        saveNow();
        if (page != null) {
            ColoringView old = page;
            io.execute(() -> ui.post(old::release)); // after the save has copied what it needs
        }
        page = null;
        bar = null;
        progressText = null;
        library();
    }

    @Override
    public void onBackPressed() {
        if (page != null) closePage();
        else super.onBackPressed();
    }

    @Override
    protected void onPause() {
        super.onPause();
        saveNow();
    }

    // =================================================================== options

    private void options() {
        String[] items = {"Exporter ma progression (fichier de sauvegarde)", "Importer une sauvegarde", "À propos"};
        Royal.menu(this, "Options", items, which -> {
            if (which == 0) {
                Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("application/zip");
                i.putExtra(Intent.EXTRA_TITLE, "Mystere-Color-sauvegarde.zip");
                startActivityForResult(i, EXPORT);
            } else if (which == 1) {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                startActivityForResult(i, IMPORT);
            } else {
                message("Mystère Color 1.0", entries.size() + " coloriages inclus dans l’application, sans connexion. "
                        + "Ta progression est enregistrée automatiquement sur la tablette.");
            }
        });
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        final Uri uri = data.getData();
        io.execute(() -> {
            try {
                if (request == EXPORT) {
                    try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                        Store.exportAll(this, out);
                    }
                    ui.post(() -> message("Sauvegarde créée", "Garde ce fichier en lieu sûr (Drive, ordinateur…)."));
                } else if (request == IMPORT) {
                    int n;
                    try (InputStream in = getContentResolver().openInputStream(uri)) {
                        n = Store.importAll(this, in);
                    }
                    final int count = n;
                    ui.post(() -> {
                        for (Store.Entry e : entries) Store.readMeta(this, e);
                        thumbs.evictAll();
                        library();
                        message("Sauvegarde restaurée", count + " coloriage(s) récupéré(s).");
                    });
                }
            } catch (Exception e) {
                ui.post(() -> message("Opération impossible", String.valueOf(e.getMessage())));
            }
        });
    }

    private void reportPreviousCrash() {
        final File f = App.crashFile(this);
        if (!f.exists()) return;
        Royal.dialog(this, "L’application s’était fermée",
                "Ta progression est enregistrée au fur et à mesure, elle est protégée.",
                "Voir le détail", () -> {
                    try (InputStream in = new java.io.FileInputStream(f)) {
                        message("Détail technique", Store.readAll(in));
                    } catch (Exception ignored) {
                    }
                    f.delete();
                }, "D’accord", f::delete);
    }

    private void message(String title, String text) {
        if (isFinishing()) return;
        Royal.dialog(this, title, text, null, null, "D’accord", null);
    }

    private void fatal(String text, Throwable e) {
        TextView t = new TextView(this);
        t.setText(text + "\n\n" + e);
        t.setTextColor(Theme.CREAM);
        t.setBackgroundColor(Theme.PLUM_DARK);
        t.setPadding(40, 40, 40, 40);
        setContentView(t);
    }
}
