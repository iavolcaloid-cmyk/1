package fr.mysterecolor.royal;

import android.content.Context;
import android.graphics.*;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.View;
import android.widget.HorizontalScrollView;

/**
 * Numbered swatches. A gold ring marks the chosen number and a thin arc shows
 * how much of that number is already coloured. Long press = edit the colour.
 */
final class PaletteBar extends HorizontalScrollView {
    interface Listener {
        void onPick(int k);
        void onEdit(int k);
    }

    private final Strip strip;
    int[] colors;
    float[] done;
    int selected;
    Listener listener;

    PaletteBar(Context c, int[] colors) {
        super(c);
        this.colors = colors;
        done = new float[colors.length];
        setHorizontalScrollBarEnabled(false);
        setFillViewport(true);
        strip = new Strip(c);
        addView(strip);
    }

    void update(int[] colors, float[] done, int selected) {
        boolean resized = this.colors == null || this.colors.length != colors.length;
        this.colors = colors;
        this.done = done;
        boolean moved = this.selected != selected;
        this.selected = selected;
        if (resized) strip.requestLayout();
        strip.invalidate();
        if (moved) post(() -> {
            float x = strip.centerOf(selected);
            if (x < getScrollX() + strip.cell || x > getScrollX() + getWidth() - strip.cell)
                smoothScrollTo((int) (x - getWidth() / 2f), 0);
        });
    }

    private final class Strip extends View {
        final float d = getResources().getDisplayMetrics().density;
        final float cell = 58 * d, radius = 21 * d;
        final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
        final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
        final RectF arc = new RectF();
        final GestureDetector gestures;

        Strip(Context c) {
            super(c);
            ring.setStyle(Paint.Style.STROKE);
            text.setTextAlign(Paint.Align.CENTER);
            text.setTypeface(Theme.SANS_MEDIUM);
            text.setTextSize(14 * d);
            gestures = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(MotionEvent e) { return true; }
                @Override public boolean onSingleTapUp(MotionEvent e) {
                    int k = (int) ((e.getX() - 6 * d) / cell);
                    if (k >= 0 && k < colors.length && listener != null) listener.onPick(k);
                    return true;
                }
                @Override public void onLongPress(MotionEvent e) {
                    int k = (int) ((e.getX() - 6 * d) / cell);
                    if (k >= 0 && k < colors.length && listener != null) listener.onEdit(k);
                }
            });
        }

        float centerOf(int k) {
            return 6 * d + k * cell + cell / 2;
        }

        @Override
        protected void onMeasure(int wm, int hm) {
            setMeasuredDimension((int) (colors.length * cell + 12 * d), (int) (cell + 14 * d));
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            return gestures.onTouchEvent(e);
        }

        @Override
        protected void onDraw(Canvas c) {
            float cy = getHeight() / 2f;
            for (int k = 0; k < colors.length; k++) {
                float cx = centerOf(k);
                boolean sel = k == selected;
                float r = sel ? radius * 1.08f : radius;
                fill.setColor(colors[k]);
                c.drawCircle(cx, cy, r, fill);
                ring.setStrokeWidth(1 * d);
                ring.setColor(0x66f3dba0);
                c.drawCircle(cx, cy, r, ring);
                // progress arc
                arc.set(cx - r - 4 * d, cy - r - 4 * d, cx + r + 4 * d, cy + r + 4 * d);
                ring.setStrokeWidth(2.5f * d);
                ring.setColor(0x33f3dba0);
                c.drawArc(arc, -90, 360, false, ring);
                ring.setColor(done[k] >= 0.995f ? 0xff9fd39a : Theme.GOLD_LIGHT);
                c.drawArc(arc, -90, 360 * Math.min(1, done[k]), false, ring);
                if (sel) {
                    ring.setStrokeWidth(3 * d);
                    ring.setColor(Theme.GOLD);
                    c.drawCircle(cx, cy, r + 8.5f * d, ring);
                }
                text.setColor(Theme.onColor(colors[k]));
                c.drawText(done[k] >= 0.995f ? "✓" : Integer.toString(k + 1), cx, cy + 5 * d, text);
            }
        }
    }
}
