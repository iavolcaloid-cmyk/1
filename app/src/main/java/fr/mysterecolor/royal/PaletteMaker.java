package fr.mysterecolor.royal;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * "Créer ma palette": for every number the app proposes the colour of the original
 * drawing, and the person colouring makes their own colour (identical, close, or entirely different).
 * Once every number has its colour, the palette is locked and colouring starts.
 */
final class PaletteMaker {
    interface Callbacks {
        void back();
        void save();
        void locked();
    }

    private static final int UNSET = 0xff9a9a9a;

    private final Activity a;
    private final Store.Entry e;
    private final int[] proposed;
    private final Callbacks cb;
    private final ColorPicker.Editor editor;
    private final Tiles tiles;
    private final HorizontalScrollView tileScroll;
    private final TextView counter, accept, lock;
    private int current;
    final View view;

    PaletteMaker(Activity a, Store.Entry e, int[] proposed, Callbacks cb) {
        this.a = a;
        this.e = e;
        this.proposed = proposed;
        this.cb = cb;
        if (e.custom == null || e.custom.length != proposed.length) {
            e.custom = new int[proposed.length];
            java.util.Arrays.fill(e.custom, UNSET);
            e.made = new boolean[proposed.length];
        }
        float d = a.getResources().getDisplayMetrics().density;
        int p8 = Theme.dpi(a, 8);

        LinearLayout root = new LinearLayout(a);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(new ImperialBackdrop(d));
        int screenDp = a.getResources().getConfiguration().screenWidthDp;
        boolean narrow = screenDp < 1000; // portrait tablet (about 800 dp wide)
        int sidePad = narrow ? 44 : 96;
        root.setPadding(Theme.dpi(a, sidePad), Theme.dpi(a, 18), Theme.dpi(a, sidePad), Theme.dpi(a, 18));

        // --- heading
        LinearLayout top = new LinearLayout(a);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = Theme.button(a, "‹ Bibliothèque", false);
        back.setOnClickListener(v -> cb.back());
        top.addView(back);
        LinearLayout titles = new LinearLayout(a);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setGravity(Gravity.CENTER);
        TextView title = new TextView(a);
        title.setText("Créer ma palette");
        title.setTypeface(Theme.SERIF_BOLD);
        title.setTextColor(Theme.GOLD_LIGHT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        title.setGravity(Gravity.CENTER);
        titles.addView(title);
        TextView sub = new TextView(a);
        sub.setText(e.title + "  ·  pour chaque numéro, refais la couleur proposée ou choisis ta propre nuance");
        sub.setTextColor(Theme.CREAM);
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, narrow ? 13 : 14);
        sub.setGravity(Gravity.CENTER);
        titles.addView(sub);
        top.addView(titles, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        counter = new TextView(a);
        counter.setTextColor(Theme.GOLD_LIGHT);
        counter.setTypeface(Theme.SERIF);
        counter.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        top.addView(counter);
        root.addView(top);
        root.addView(Ornament.divider(a), new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dpi(a, 22)));

        // --- editor + actions
        LinearLayout middle = new LinearLayout(a);
        middle.setGravity(Gravity.CENTER_HORIZONTAL);
        if (narrow) middle.setOrientation(LinearLayout.VERTICAL);
        ScrollView scroll = new ScrollView(a);
        LinearLayout card = new LinearLayout(a);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(Theme.dpi(a, 18), Theme.dpi(a, 14), Theme.dpi(a, 18), Theme.dpi(a, 14));
        card.setBackground(Theme.card(a, 0xee2c1021));
        editor = new ColorPicker.Editor(a, true);
        card.addView(editor.view);
        if (!narrow) {
            scroll.addView(card);
            int availDp = screenDp - 2 * sidePad;
            int editorDp = Math.min(560, availDp * 55 / 100);
            middle.addView(scroll, new LinearLayout.LayoutParams(Theme.dpi(a, editorDp), ViewGroup.LayoutParams.MATCH_PARENT));
        }

        LinearLayout side = new LinearLayout(a);
        side.setOrientation(LinearLayout.VERTICAL);
        side.setGravity(Gravity.CENTER);
        side.setPadding(narrow ? 0 : Theme.dpi(a, 28), narrow ? Theme.dpi(a, 6) : 0, 0, 0);
        TextView help = new TextView(a);
        help.setText("La couleur proposée vient de l’illustration d’origine.\n"
                + "Tu peux la refaire à l’identique, t’en approcher ou inventer ta propre couleur : "
                + "c’est ta palette qui servira à colorier.\n\n"
                + "Astuce : « Précision fine » ralentit le curseur pour les petits réglages, "
                + "et les boutons − / + avancent d’un cran.");
        help.setTextColor(Theme.CREAM);
        help.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        help.setLineSpacing(0, 1.15f);
        if (!narrow) side.addView(help);
        accept = Theme.button(a, "Valider cette couleur", true);
        accept.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        accept.setOnClickListener(v -> validate());
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dpi(a, 56));
        ap.topMargin = Theme.dpi(a, narrow ? 12 : 22);
        side.addView(accept, ap);
        lock = Theme.button(a, "Verrouiller ma palette et colorier", false);
        lock.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
        lock.setOnClickListener(v -> askLock());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dpi(a, 52));
        lp.topMargin = Theme.dpi(a, 12);
        side.addView(lock, lp);
        TextView takeOne = Theme.button(a, "Reprendre la couleur proposée", false);
        takeOne.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        takeOne.setOnClickListener(v -> editor.set(current, proposed[current], proposed[current]));
        LinearLayout.LayoutParams op = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dpi(a, 46));
        op.topMargin = Theme.dpi(a, 18);
        side.addView(takeOne, op);
        TextView takeAll = Theme.button(a, "Prendre toute la palette proposée", false);
        takeAll.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        takeAll.setOnClickListener(v -> askTakeAll());
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dpi(a, 46));
        tp.topMargin = Theme.dpi(a, 10);
        side.addView(takeAll, tp);
        if (narrow) {
            // portrait: editor on top, actions below, all in one vertical scroll
            LinearLayout stack = new LinearLayout(a);
            stack.setOrientation(LinearLayout.VERTICAL);
            stack.addView(card, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            stack.addView(side, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            help.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            help.setPadding(0, Theme.dpi(a, 14), 0, Theme.dpi(a, 8));
            stack.addView(help);
            scroll.addView(stack);
            middle.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        } else {
            int availDp = screenDp - 2 * sidePad;
            int sideDp = Math.min(420, availDp - Math.min(560, availDp * 55 / 100));
            middle.addView(side, new LinearLayout.LayoutParams(Theme.dpi(a, sideDp), ViewGroup.LayoutParams.MATCH_PARENT));
        }
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
        mp.topMargin = p8;
        mp.bottomMargin = p8;
        root.addView(middle, mp);

        // --- palette tiles: proposed above, mine below
        tileScroll = new HorizontalScrollView(a);
        tileScroll.setHorizontalScrollBarEnabled(false);
        tileScroll.setBackground(Theme.card(a, 0xee2c1021));
        tileScroll.setPadding(p8, p8, p8, p8);
        tiles = new Tiles(a);
        tileScroll.addView(tiles);
        root.addView(tileScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Theme.dpi(a, 128)));

        view = root;
        current = firstUnmade();
        select(current);
    }

    private int firstUnmade() {
        for (int k = 0; k < e.made.length; k++) if (!e.made[k]) return k;
        return 0;
    }

    private int made() {
        int n = 0;
        for (boolean m : e.made) if (m) n++;
        return n;
    }

    private void select(int k) {
        current = k;
        editor.set(k, proposed[k], e.custom[k]);
        refresh();
        tileScroll.post(() -> {
            float x = tiles.centerOf(k);
            if (x < tileScroll.getScrollX() + tiles.cell || x > tileScroll.getScrollX() + tileScroll.getWidth() - tiles.cell)
                tileScroll.smoothScrollTo((int) (x - tileScroll.getWidth() / 2f), 0);
        });
    }

    private void validate() {
        e.custom[current] = editor.color();
        e.made[current] = true;
        cb.save();
        int next = -1;
        for (int s = 1; s <= e.made.length; s++) {
            int k = (current + s) % e.made.length;
            if (!e.made[k]) { next = k; break; }
        }
        if (next >= 0) select(next);
        else refresh();
    }

    private void refresh() {
        int n = made();
        boolean all = n == e.made.length;
        counter.setText(n + " / " + e.made.length + " couleurs");
        accept.setText(e.made[current] ? "Mettre à jour la couleur n° " + (current + 1) : "Valider la couleur n° " + (current + 1));
        Theme.style(lock, all);
        lock.setAlpha(all ? 1f : 0.45f);
        tiles.invalidate();
    }

    /** Uses the original colours for every number (those already made stay as they are, if wanted). */
    private void askTakeAll() {
        int mine = made();
        Runnable all = () -> {
            for (int k = 0; k < proposed.length; k++) {
                e.custom[k] = proposed[k];
                e.made[k] = true;
            }
            cb.save();
            select(current);
            askLock();
        };
        if (mine == 0) {
            all.run();
            return;
        }
        Royal.dialog(a, "Prendre la palette proposée ?",
                "Tu as déjà créé " + mine + " couleur" + (mine > 1 ? "s" : "") + ". Les garder et compléter le reste avec les couleurs proposées, ou tout remplacer ?",
                "Compléter seulement", () -> {
                    for (int k = 0; k < proposed.length; k++)
                        if (!e.made[k]) {
                            e.custom[k] = proposed[k];
                            e.made[k] = true;
                        }
                    cb.save();
                    select(current);
                    askLock();
                }, "Tout remplacer", all);
    }

    private void askLock() {
        if (made() < e.made.length) {
            android.widget.Toast.makeText(a, "Crée d’abord une couleur pour chaque numéro ("
                    + made() + " / " + e.made.length + ").", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        Royal.dialog(a, "Verrouiller ma palette ?",
                "Tes couleurs serviront à colorier ce mystère. Tu pourras encore retoucher une couleur pendant le coloriage.",
                "Encore un réglage", null, "Verrouiller", () -> {
                    e.locked = true;
                    cb.save();
                    cb.locked();
                });
    }

    /** Row of numbered tiles: proposed colour on top, my colour below (or "+"). */
    private final class Tiles extends View {
        final float d = getResources().getDisplayMetrics().density;
        final float cell = 64 * d;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF r = new RectF();
        final GestureDetector gestures;

        Tiles(android.content.Context c) {
            super(c);
            p.setTextAlign(Paint.Align.CENTER);
            gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent ev) { return true; }
                @Override public boolean onSingleTapUp(MotionEvent ev) {
                    int k = (int) ((ev.getX() - 4 * d) / cell);
                    if (k >= 0 && k < proposed.length) select(k);
                    return true;
                }
            });
        }

        float centerOf(int k) {
            return 4 * d + k * cell + cell / 2;
        }

        @Override
        protected void onMeasure(int wm, int hm) {
            setMeasuredDimension((int) (8 * d + proposed.length * cell), MeasureSpec.getSize(hm));
        }

        @Override
        protected void onDraw(Canvas c) {
            float h = getHeight();
            for (int k = 0; k < proposed.length; k++) {
                float x = 4 * d + k * cell;
                p.setStyle(Paint.Style.FILL);
                p.setTypeface(Theme.SERIF_BOLD);
                p.setTextSize(14 * d);
                p.setColor(k == current ? Theme.GOLD_LIGHT : Theme.CREAM);
                c.drawText(String.valueOf(k + 1) + (e.made[k] ? " ✓" : ""), x + cell / 2, 16 * d, p);
                float top = 24 * d, mid = top + (h - top - 8 * d) / 2;
                r.set(x + 7 * d, top, x + cell - 7 * d, mid - 2 * d);
                p.setColor(proposed[k]);
                c.drawRoundRect(r, 5 * d, 5 * d, p);
                r.set(x + 7 * d, mid + 2 * d, x + cell - 7 * d, h - 8 * d);
                if (e.made[k]) {
                    p.setColor(e.custom[k]);
                    c.drawRoundRect(r, 5 * d, 5 * d, p);
                } else {
                    p.setColor(0x33f9e5ce);
                    c.drawRoundRect(r, 5 * d, 5 * d, p);
                    p.setColor(Theme.GOLD_LIGHT);
                    p.setTextSize(20 * d);
                    p.setTypeface(Theme.SANS);
                    c.drawText("+", r.centerX(), r.centerY() + 7 * d, p);
                }
                if (k == current) {
                    p.setStyle(Paint.Style.STROKE);
                    p.setStrokeWidth(2.5f * d);
                    p.setColor(Theme.GOLD);
                    r.set(x + 3 * d, 20 * d, x + cell - 3 * d, h - 4 * d);
                    c.drawRoundRect(r, 8 * d, 8 * d, p);
                }
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            return gestures.onTouchEvent(ev);
        }
    }
}
