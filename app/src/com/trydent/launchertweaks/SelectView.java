package com.trydent.launchertweaks;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.WindowInsets;
import android.view.animation.PathInterpolator;

import java.util.List;

/**
 * A screenshot as a large card whose text can be selected: tap or hold a word, drag on or use the handles.
 * Pinch to zoom, drag to move the zoomed picture.
 */
final class SelectView extends View {
    interface Listener {
        /** The selection is done changing (empty: start == end). */
        void onSelection(int start, int end);
        /** A finger is changing the selection or the zoom. */
        void onMoving();
        void onClose();
        void onCopy();
    }

    private static final float MAX_ZOOM = 6f;

    private final Bitmap image;
    private final Rect from;
    private final Listener listener;
    private final float dp;
    private final Paint picture = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint marker = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handle = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hintText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path clip = new Path();
    private final RectF fit = new RectF();
    private final RectF card = new RectF();
    private final Matrix toView = new Matrix();
    private final Matrix toImage = new Matrix();
    private final GestureDetector taps;
    private final ScaleGestureDetector pinch;

    private TextMap text;
    private String hint;
    private float opened;
    private float zoom = 1, panX, panY;
    private int start, end;
    /** Selecting: the end that stays; a word when begun by holding, else a single place. */
    private int anchorStart, anchorEnd;
    private boolean byWord, dragging, changed;
    private float grabX, grabY;

    SelectView(Context context, Bitmap image, Rect from, String hint, Listener listener) {
        super(context);
        this.image = image;
        this.from = from;
        this.hint = hint;
        this.listener = listener;
        dp = getResources().getDisplayMetrics().density;
        int accent = context.getColor(android.R.color.system_accent1_500);
        marker.setColor(Color.argb(90, Color.red(accent), Color.green(accent), Color.blue(accent)));
        handle.setColor(accent);
        pill.setColor(0xE6202227);
        hintText.setColor(Color.WHITE);
        hintText.setTextAlign(Paint.Align.CENTER);
        hintText.setTextSize(14 * getResources().getDisplayMetrics().scaledDensity);
        taps = new GestureDetector(context, new Taps());
        pinch = new ScaleGestureDetector(context, new Pinch());
        pinch.setQuickScaleEnabled(false);
        setContentDescription(hint);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setDefaultFocusHighlightEnabled(false);
        ValueAnimator open = ValueAnimator.ofFloat(0, 1).setDuration(300);
        open.setInterpolator(new PathInterpolator(0.2f, 0, 0, 1));
        open.addUpdateListener(a -> {
            opened = (Float) a.getAnimatedValue();
            place();
        });
        open.start();
    }

    void setText(TextMap text, String hint) {
        this.text = text;
        setHint(hint);
    }

    void setHint(String hint) {
        this.hint = hint;
        setContentDescription(hint);
        invalidate();
    }

    void select(int s, int e) {
        start = s;
        end = e;
        invalidate();
    }

    void selectAll() {
        select(0, text.length());
        listener.onSelection(start, end);
    }

    /** Where the selection is on screen, including the handles below it. */
    void selectionBounds(Rect out) {
        RectF all = new RectF();
        if (text != null) for (RectF r : text.boxes(start, end)) all.union(r);
        toView.mapRect(all);
        if (!all.intersect(0, 0, getWidth(), getHeight())) all.set(getWidth() / 2f, getHeight() / 2f, getWidth() / 2f, getHeight() / 2f);
        all.bottom += 26 * dp;
        all.roundOut(out);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        measureFit();
    }

    @Override
    public WindowInsets onApplyWindowInsets(WindowInsets insets) {
        measureFit();
        return insets;
    }

    private void measureFit() {
        if (getWidth() == 0) return;
        WindowInsets in = getRootWindowInsets();
        android.graphics.Insets bars = in == null ? android.graphics.Insets.NONE
                : in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
        RectF room = new RectF(bars.left + 20 * dp, bars.top + 12 * dp,
                getWidth() - bars.right - 20 * dp, getHeight() - bars.bottom - 60 * dp);
        float s = Math.min(room.width() / image.getWidth(), room.height() / image.getHeight());
        float w = image.getWidth() * s / 2, h = image.getHeight() * s / 2;
        fit.set(room.centerX() - w, room.centerY() - h, room.centerX() + w, room.centerY() + h);
        place();
    }

    private void place() {
        float w = fit.width() * zoom, h = fit.height() * zoom;
        // A zoomed picture may move until its edge reaches the edge of the room it had unzoomed.
        float maxX = (w - fit.width()) / 2, maxY = (h - fit.height()) / 2;
        panX = Math.max(-maxX, Math.min(maxX, panX));
        panY = Math.max(-maxY, Math.min(maxY, panY));
        float cx = fit.centerX() + panX, cy = fit.centerY() + panY;
        card.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2);
        if (opened < 1) {
            card.set(mix(from.left, card.left), mix(from.top, card.top), mix(from.right, card.right), mix(from.bottom, card.bottom));
        }
        toView.setRectToRect(new RectF(0, 0, image.getWidth(), image.getHeight()), card, Matrix.ScaleToFit.FILL);
        toView.invert(toImage);
        invalidate();
    }

    private float mix(float a, float b) { return a + (b - a) * opened; }

    @Override
    protected void onDraw(Canvas c) {
        c.drawColor(Color.argb((int) (0xD9 * opened), 0x12, 0x14, 0x1A));
        c.save();
        clip.rewind();
        clip.addRoundRect(card, 24 * dp, 24 * dp, Path.Direction.CW);
        c.clipPath(clip);
        c.drawBitmap(image, toView, picture);
        List<RectF> marked = text == null || start == end ? List.of() : text.boxes(start, end);
        for (RectF r : marked) {
            toView.mapRect(r);
            r.inset(-1.5f * dp, -1.5f * dp);
            c.drawRoundRect(r, 3 * dp, 3 * dp, marker);
        }
        c.restore();
        if (!marked.isEmpty()) {
            RectF a = marked.get(0), b = marked.get(marked.size() - 1);
            drawHandle(c, a.left, a.bottom, true);
            drawHandle(c, b.right, b.bottom, false);
        } else if (hint != null && opened == 1) {
            float w = hintText.measureText(hint) / 2 + 20 * dp, y = Math.min(getHeight() - 24 * dp, fit.bottom + 32 * dp);
            c.drawRoundRect(getWidth() / 2f - w, y - 18 * dp, getWidth() / 2f + w, y + 18 * dp, 18 * dp, 18 * dp, pill);
            c.drawText(hint, getWidth() / 2f, y - (hintText.ascent() + hintText.descent()) / 2, hintText);
        }
    }

    /** The usual drop: a circle with one square corner that points at the text. */
    private void drawHandle(Canvas c, float x, float y, boolean left) {
        float r = 10 * dp, cx = left ? x - r : x + r;
        c.drawCircle(cx, y + r, r, handle);
        c.drawRect(left ? cx : x, y, left ? x : cx, y + r, handle);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (opened < 1) return true;
        int action = e.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            changed = false;
            dragging = grabHandle(e.getX(), e.getY());
            if (dragging) listener.onMoving();
        }
        if (dragging) {
            if (action == MotionEvent.ACTION_MOVE) dragTo(e.getX() + grabX, e.getY() + grabY);
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                dragging = false;
                listener.onSelection(start, end);
            }
            return true;
        }
        pinch.onTouchEvent(e);
        taps.onTouchEvent(e);
        if ((action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) && changed) {
            listener.onSelection(start, end);
        }
        return true;
    }

    /**
     * Ctrl+C. Motorola's own entries in the selection bar ("Add to note", or "Look up" in its place) depend on it:
     * the bar sends the view these keys and passes on what gets copied, without touching the clipboard.
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        if (e.getKeyCode() == KeyEvent.KEYCODE_C && e.isCtrlPressed() && start != end) {
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) listener.onCopy();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }

    private boolean grabHandle(float x, float y) {
        if (text == null || start == end) return false;
        List<RectF> marked = text.boxes(start, end);
        for (RectF r : marked) toView.mapRect(r);
        RectF a = marked.get(0), b = marked.get(marked.size() - 1); // the same one on a single line
        float da = (float) Math.hypot(x - (a.left - 10 * dp), y - (a.bottom + 10 * dp));
        float db = (float) Math.hypot(x - (b.right + 10 * dp), y - (b.bottom + 10 * dp));
        if (Math.min(da, db) > 26 * dp) return false;
        boolean first = da < db;
        grabX = (first ? a.left : b.right) - x;
        grabY = (first ? a.centerY() : b.centerY()) - y;
        anchorStart = anchorEnd = first ? end : start;
        byWord = false;
        return true;
    }

    private float[] inImage(float x, float y) {
        float[] p = {x, y};
        toImage.mapPoints(p);
        return p;
    }

    private void dragTo(float x, float y) {
        float[] p = inImage(x, y);
        int s, e;
        if (byWord) {
            int at = text.charAt(p[0], p[1], Float.MAX_VALUE);
            int[] word = text.wordAt(at);
            s = Math.min(anchorStart, word[0]);
            e = Math.max(anchorEnd, word[1]);
        } else {
            int at = text.caretAt(p[0], p[1]);
            if (at == anchorStart) return; // never empty
            s = Math.min(anchorStart, at);
            e = Math.max(anchorEnd, at);
        }
        if (text.text.substring(s, e).isBlank() || s == start && e == end) return;
        performHapticFeedback(HapticFeedbackConstants.TEXT_HANDLE_MOVE);
        select(s, e);
    }

    /** Selects the word here; false if there is none. */
    private boolean selectWord(float x, float y) {
        if (text == null || text.isEmpty()) return false;
        float[] p = inImage(x, y);
        int at = text.charAt(p[0], p[1], toImage.mapRadius(12 * dp));
        if (at < 0) return false;
        if (Character.isWhitespace(text.text.charAt(at)) && at > 0) at--;
        int[] word = text.wordAt(at);
        anchorStart = word[0];
        anchorEnd = word[1];
        select(word[0], word[1]);
        return true;
    }

    private final class Taps extends GestureDetector.SimpleOnGestureListener {
        @Override public boolean onDown(MotionEvent e) { return true; }

        @Override
        public boolean onSingleTapUp(MotionEvent e) {
            if (selectWord(e.getX(), e.getY())) {
                listener.onSelection(start, end);
            } else if (start != end) {
                select(0, 0);
                listener.onSelection(0, 0);
            } else if (!card.contains(e.getX(), e.getY())) {
                listener.onClose();
            }
            return true;
        }

        @Override
        public void onLongPress(MotionEvent e) {
            if (pinch.isInProgress() || !selectWord(e.getX(), e.getY())) return;
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
            listener.onMoving();
            byWord = true;
            dragging = true;
            grabX = grabY = 0;
        }

        @Override
        public boolean onScroll(MotionEvent down, MotionEvent e, float dx, float dy) {
            if (zoom == 1) return false;
            panX -= dx;
            panY -= dy;
            moved();
            return true;
        }
    }

    private final class Pinch extends ScaleGestureDetector.SimpleOnScaleGestureListener {
        @Override
        public boolean onScale(ScaleGestureDetector d) {
            float next = Math.max(1, Math.min(MAX_ZOOM, zoom * d.getScaleFactor()));
            float f = next / zoom;
            // Keep the spot between the fingers where it is.
            panX = (d.getFocusX() - fit.centerX()) * (1 - f) + panX * f;
            panY = (d.getFocusY() - fit.centerY()) * (1 - f) + panY * f;
            zoom = next;
            moved();
            return true;
        }
    }

    private void moved() {
        place();
        if (!changed) listener.onMoving();
        changed = true;
    }
}
