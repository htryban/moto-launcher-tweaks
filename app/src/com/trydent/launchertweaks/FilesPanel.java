package com.trydent.launchertweaks;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipDescription;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Outline;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.text.format.DateFormat;
import android.text.format.DateUtils;
import android.util.Log;
import android.util.LruCache;
import android.view.DragEvent;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowManager;
import android.view.animation.PathInterpolator;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * "Recent files", as on the OnePlus Open: a card that grows out of the dock with the files of the last 30 days. Tap opens
 * a file, hold and drag drops it into the app behind. A window of the launcher; {@link FilesProvider} reads the files.
 */
final class FilesPanel {
    private static final ExecutorService WORK = Executors.newFixedThreadPool(3);
    private static final Uri SOURCE = Uri.parse("content://com.trydent.launchertweaks.files");
    private static final String[] TABS = {"Images", "Documents", "Other"};
    /** Where "View all" goes: the first of these that is installed. */
    private static final String[] MANAGERS = {"com.trydent.files", "com.google.android.apps.nbu.files",
            "com.google.android.documentsui", "com.android.documentsui"};
    private static int lastTab;

    interface Host {
        /** Is this point of the screen on the dock? */
        boolean onDock(float x, float y);
        void closed();
        /** A file was opened, or the user tapped elsewhere. */
        void hideDock();
    }

    private static final class Item {
        String uri, name, type;
        long date, length;
    }

    private final Context context;
    private final Host host;
    private final WindowManager windows;
    private final boolean dark;
    private final int text, faint, cellColor, accent;
    private final Root root;
    private final LinearLayout card;
    private final TextView[] tabs = new TextView[3];
    private final ListView list;
    private final TextView message, button;
    private final LruCache<String, Bitmap> thumbs = new LruCache<>(60);
    private final WindowManager.LayoutParams params;
    private List<Object> rows = new ArrayList<>(); // String (heading), Item[2], Boolean (view all)
    private Drawable blur;
    private ValueAnimator anim;
    private float shown;
    private boolean closing, gone, dragging;
    private int tab, ticket;

    /** OnePlus dp to pixels here. */
    private int u(float dp) {
        return Math.round(FloatingDock.scaled(dp * 3.25f, context.getResources()));
    }

    FilesPanel(Context base, int centerX, int dockTop, Host host) {
        this.host = host;
        context = base.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
        windows = context.getSystemService(WindowManager.class);
        dark = (base.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        text = dark ? 0xFFECEDEF : 0xFF17181A;
        faint = dark ? 0xFFA4A7AD : 0xFF66696F;
        cellColor = dark ? 0x24FFFFFF : 0xB3FFFFFF;
        accent = dark ? 0xFF8C98FF : 0xFF2F3FE0;

        card = new LinearLayout(context);
        card.setOrientation(LinearLayout.VERTICAL);
        LinearLayout head = new LinearLayout(context);
        head.setPadding(u(12), u(14), u(12), u(4));
        for (int i = 0; i < 3; i++) {
            TextView t = tabs[i] = label(TABS[i], 16, text);
            t.setGravity(Gravity.CENTER);
            int which = i;
            t.setOnClickListener(v -> show(which));
            head.addView(t, new LinearLayout.LayoutParams(0, u(40), 1));
        }
        card.addView(head);
        FrameLayout body = new FrameLayout(context);
        list = new ListView(context);
        list.setDivider(null);
        list.setSelector(new GradientDrawable());
        list.setPadding(u(8), 0, u(8), u(12));
        list.setClipToPadding(false);
        list.setVerticalScrollBarEnabled(false);
        list.setAdapter(adapter);
        body.addView(list);
        LinearLayout middle = new LinearLayout(context);
        middle.setOrientation(LinearLayout.VERTICAL);
        middle.setGravity(Gravity.CENTER);
        message = label("", 14, faint);
        message.setGravity(Gravity.CENTER);
        message.setMaxLines(6);
        button = label("Turn on", 14, 0xFFFFFFFF);
        button.setPadding(u(20), u(9), u(20), u(9));
        button.setBackground(round(0xFF2F3FE0, u(20)));
        button.setOnClickListener(v -> allow());
        middle.addView(message);
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-2, -2);
        bp.topMargin = u(16);
        middle.addView(button, bp);
        middle.setPadding(u(32), 0, u(32), u(40));
        body.addView(middle, new FrameLayout.LayoutParams(-1, -1));
        list.setEmptyView(middle);
        card.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        root = new Root(context);
        root.addView(card, new FrameLayout.LayoutParams(-1, -1));
        root.setOnDragListener(this::drag);

        android.graphics.Rect screen = windows.getMaximumWindowMetrics().getBounds();
        int side = u(16), w = Math.min(u(365), screen.width() - 2 * side);
        int h = Math.min(u(645), dockTop - u(5.5f) - u(37.5f));
        params = new WindowManager.LayoutParams(w, h, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED, PixelFormat.TRANSLUCENT);
        params.gravity = Gravity.TOP | Gravity.LEFT;
        params.x = Math.max(side, Math.min(screen.width() - side - w, centerX - w / 2));
        params.y = dockTop - u(5.5f) - h;
        params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        params.setFitInsetsTypes(0);
        params.setTitle("RecentFiles");
        card.setPivotX(Math.max(0, Math.min(w, centerX - params.x)));
        card.setPivotY(h);
    }

    void open() {
        windows.addView(root, params);
        show(lastTab);
        run(1);
    }

    void close() {
        if (closing || gone) return;
        closing = true;
        host.closed();
        if (!dragging) run(0);
    }

    private void run(float to) {
        if (anim != null) anim.cancel();
        ValueAnimator a = anim = ValueAnimator.ofFloat(shown, to);
        a.setDuration(400);
        a.setInterpolator(new PathInterpolator(0.3f, 0, 0.1f, 1));
        a.addUpdateListener(v -> pose((Float) v.getAnimatedValue()));
        a.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (anim == a && to == 0) remove();
            }
        });
        pose(shown);
        a.start();
    }

    private void pose(float f) {
        shown = f;
        card.setAlpha(f);
        card.setScaleX(0.9f + 0.1f * f);
        card.setScaleY(0.9f + 0.1f * f);
        if (blur != null) blur.setAlpha(Math.round(255 * f));
    }

    private void remove() {
        if (gone) return;
        gone = true;
        thumbs.evictAll();
        try {
            windows.removeViewImmediate(root);
        } catch (IllegalArgumentException e) {
            Log.w(Hook.TAG, "recent files: " + e);
        }
    }

    /** The window's content: back, taps outside, the frosted background. */
    private final class Root extends FrameLayout {
        Root(Context c) {
            super(c);
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            int corner = u(20);
            blur = FloatingDock.frost(this, corner);
            GradientDrawable tint = round(blur != null ? dark ? 0xB3202226 : 0xB3F0F1F4 : dark ? 0xFA202226 : 0xFAF0F1F4, corner);
            tint.setStroke(Math.max(1, u(0.4f)), dark ? 0x33FFFFFF : 0x15000000);
            card.setBackground(blur == null ? tint : new LayerDrawable(new Drawable[] {blur, tint}));
            card.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View v, Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), corner);
                }
            });
            card.setClipToOutline(true);
            pose(shown);
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent e) {
            if (e.getKeyCode() != KeyEvent.KEYCODE_BACK) return super.dispatchKeyEvent(e);
            if (e.getAction() == KeyEvent.ACTION_UP) close();
            return true;
        }

        @Override
        public boolean dispatchTouchEvent(MotionEvent e) {
            if (closing) return true;
            if (e.getActionMasked() == MotionEvent.ACTION_OUTSIDE) {
                // The dock handles what is on it, this panel's button among it.
                if (!host.onDock(e.getRawX(), e.getRawY())) host.hideDock();
                return true;
            }
            return super.dispatchTouchEvent(e);
        }
    }

    // ---- the list

    private void show(int which) {
        tab = lastTab = which;
        for (int i = 0; i < 3; i++) {
            tabs[i].setTextColor(i == which ? accent : faint);
            tabs[i].setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        }
        int mine = ++ticket;
        rows = new ArrayList<>();
        adapter.notifyDataSetChanged();
        message.setText("");
        button.setVisibility(View.GONE);
        WORK.execute(() -> {
            Bundle in = new Bundle();
            in.putInt("kind", which);
            Bundle out = null;
            try {
                out = context.getContentResolver().call(SOURCE, "list", null, in);
            } catch (RuntimeException e) {
                Log.w(Hook.TAG, "recent files", e);
            }
            Bundle got = out;
            root.post(() -> {
                if (mine == ticket) fill(got);
            });
        });
    }

    private void fill(Bundle got) {
        if (got == null) {
            message.setText("Couldn't read the files");
            return;
        }
        if (!got.getBoolean("allowed")) {
            message.setText("To show recent files here, turn on \u201cAll files access\u201d for Moto Launcher Tweaks.");
            button.setVisibility(View.VISIBLE);
            return;
        }
        List<String> uris = got.getStringArrayList("uris"), names = got.getStringArrayList("names"), types = got.getStringArrayList("types");
        long[] dates = got.getLongArray("dates"), lengths = got.getLongArray("lengths");
        List<Object> out = new ArrayList<>();
        String group = null;
        Item[] row = null;
        for (int i = 0; i < uris.size(); i++) {
            Item it = new Item();
            it.uri = uris.get(i);
            it.name = names.get(i) == null ? "" : names.get(i);
            it.type = types.get(i);
            it.date = dates[i];
            it.length = lengths[i];
            String g = day(it.date);
            if (!g.equals(group)) {
                out.add(group = g);
                row = null;
            }
            if (row == null || row[1] != null) out.add(row = new Item[] {it, null});
            else row[1] = it;
        }
        if (!out.isEmpty()) out.add(Boolean.TRUE);
        else message.setText("Nothing from the last 30 days");
        rows = out;
        adapter.notifyDataSetChanged();
        list.setSelection(0);
    }

    private static String day(long time) {
        if (DateUtils.isToday(time)) return "Today";
        Calendar c = Calendar.getInstance();
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.add(Calendar.DATE, -1);
        return time >= c.getTimeInMillis() ? "Yesterday" : "Earlier";
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return i; }
        @Override public int getViewTypeCount() { return 3; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int i) { return false; }

        @Override
        public int getItemViewType(int i) {
            Object o = rows.get(i);
            return o instanceof Item[] ? 0 : o instanceof String ? 1 : 2;
        }

        @Override
        public View getView(int i, View old, ViewGroup parent) {
            Object o = rows.get(i);
            if (o instanceof String) {
                TextView t = old != null ? (TextView) old : label("", 13, faint);
                t.setPadding(u(8), u(i == 0 ? 8 : 16), u(8), u(8));
                t.setText((String) o);
                return t;
            }
            if (o instanceof Boolean) {
                if (old != null) return old;
                TextView t = label("View all", 14, accent);
                t.setGravity(Gravity.CENTER);
                t.setPadding(0, u(14), 0, u(14));
                t.setOnClickListener(v -> viewAll());
                return t;
            }
            LinearLayout row = (LinearLayout) old;
            if (row == null) {
                row = new LinearLayout(context);
                for (int k = 0; k < 2; k++) {
                    LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, u(110), 1);
                    p.setMargins(u(4), 0, u(4), u(8));
                    row.addView(new Cell(context), p);
                }
            }
            Item[] items = (Item[]) o;
            ((Cell) row.getChildAt(0)).bind(items[0]);
            ((Cell) row.getChildAt(1)).bind(items[1]);
            return row;
        }
    };

    /** One file: its picture, or its kind, name and time. */
    private final class Cell extends FrameLayout {
        final ImageView picture;
        final TextView kind, name, time, length;
        final LinearLayout words;
        Item item;

        Cell(Context c) {
            super(c);
            setBackground(new RippleDrawable(ColorStateList.valueOf(0x22808080), round(cellColor, u(12)), null));
            setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View v, Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), u(12));
                }
            });
            setClipToOutline(true);
            words = new LinearLayout(c);
            words.setOrientation(LinearLayout.VERTICAL);
            words.setPadding(u(12), u(10), u(12), u(10));
            kind = label("", 9, 0xFFFFFFFF);
            kind.setTypeface(Typeface.DEFAULT_BOLD);
            kind.setPadding(u(6), u(3), u(6), u(3));
            name = label("", 12, text);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            time = label("", 10, faint);
            words.addView(kind, new LinearLayout.LayoutParams(-2, -2));
            LinearLayout.LayoutParams np = new LinearLayout.LayoutParams(-1, 0, 1);
            np.topMargin = u(8);
            words.addView(name, np);
            words.addView(time);
            addView(words);
            picture = new ImageView(c);
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
            addView(picture, new FrameLayout.LayoutParams(-1, -1));
            length = label("", 10, 0xFFFFFFFF);
            length.setPadding(u(5), u(1), u(5), u(1));
            length.setBackground(round(0x99000000, u(6)));
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.RIGHT);
            lp.setMargins(0, 0, u(6), u(6));
            addView(length, lp);
            setOnClickListener(v -> openFile(item));
            setOnLongClickListener(v -> pickUp(this));
        }

        void bind(Item it) {
            item = it;
            setVisibility(it == null ? INVISIBLE : VISIBLE);
            picture.setImageDrawable(null);
            if (it == null) return;
            setContentDescription(it.name);
            int dot = it.name.lastIndexOf('.');
            String end = dot < 0 || it.name.length() - dot > 6 ? "FILE" : it.name.substring(dot + 1).toUpperCase(Locale.ROOT);
            kind.setText(end);
            kind.setBackground(round(color(end), u(5)));
            name.setText(it.name);
            time.setText(DateUtils.isToday(it.date) || "Yesterday".equals(day(it.date))
                    ? DateFormat.getTimeFormat(context).format(new Date(it.date))
                    : DateUtils.formatDateTime(context, it.date, DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH));
            length.setVisibility(it.length > 0 ? VISIBLE : GONE);
            length.setText(DateUtils.formatElapsedTime(it.length / 1000));
            if (!it.type.startsWith("image/") && !it.type.startsWith("video/")) return;
            Bitmap b = thumbs.get(it.uri);
            if (b != null) {
                picture.setImageBitmap(b);
                return;
            }
            WORK.execute(() -> {
                if (gone || item != it) return; // scrolled past
                Bundle in = new Bundle();
                in.putInt("w", u(160));
                in.putInt("h", u(110));
                try {
                    Bundle out = context.getContentResolver().call(SOURCE, "thumb", it.uri, in);
                    Bitmap got = out == null ? null : out.getParcelable("image", Bitmap.class);
                    if (got == null) return;
                    thumbs.put(it.uri, got);
                    post(() -> {
                        if (item == it) picture.setImageBitmap(got);
                    });
                } catch (RuntimeException e) {
                    Log.w(Hook.TAG, "recent files: thumbnail", e);
                }
            });
        }
    }

    private static int color(String end) {
        switch (end) {
            case "PDF": return 0xFFD9412F;
            case "DOC": case "DOCX": case "ODT": case "RTF": return 0xFF2B63C9;
            case "XLS": case "XLSX": case "CSV": case "ODS": return 0xFF1E8A4C;
            case "PPT": case "PPTX": case "ODP": return 0xFFD2642A;
            case "ZIP": case "RAR": case "7Z": case "JAR": case "TAR": case "GZ": return 0xFF9A6B15;
            case "APK": case "APKS": case "XAPK": return 0xFF3A8F3E;
            case "MP3": case "M4A": case "FLAC": case "OGG": case "WAV": case "OPUS": return 0xFF8A3FC7;
            default: return 0xFF5C6370;
        }
    }

    // ---- actions

    private boolean grant(Item it) {
        try {
            return context.getContentResolver().call(SOURCE, "grant", it.uri, null) != null;
        } catch (RuntimeException e) {
            Log.w(Hook.TAG, "recent files: no access", e);
            Toast.makeText(context, "Can't open this file", Toast.LENGTH_SHORT).show();
            return false;
        }
    }

    private void openFile(Item it) {
        if (closing || it == null || !grant(it)) return;
        go(new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(it.uri), it.type)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "No app can open this file");
    }

    private void viewAll() {
        for (String p : MANAGERS) {
            Intent i = context.getPackageManager().getLaunchIntentForPackage(p);
            if (i != null) {
                go(i, "Couldn't open the file manager");
                return;
            }
        }
        Toast.makeText(context, "No file manager found", Toast.LENGTH_SHORT).show();
    }

    private void allow() {
        go(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:com.trydent.launchertweaks")), "Couldn't open the settings");
    }

    private void go(Intent i, String failed) {
        try {
            context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            host.hideDock();
        } catch (ActivityNotFoundException | SecurityException e) {
            Log.w(Hook.TAG, "recent files", e);
            Toast.makeText(context, failed, Toast.LENGTH_SHORT).show();
        }
    }

    private boolean pickUp(Cell cell) {
        Item it = cell.item;
        if (closing || it == null || !grant(it)) return false;
        ClipData clip = new ClipData(new ClipDescription(it.name, new String[] {it.type}), new ClipData.Item(Uri.parse(it.uri)));
        View.DragShadowBuilder shadow = new View.DragShadowBuilder(cell) {
            @Override
            public void onProvideShadowMetrics(Point size, Point touch) {
                size.set(cell.getWidth(), cell.getHeight());
                touch.set(size.x / 2, size.y / 2);
            }

            @Override
            public void onDrawShadow(Canvas c) {
                android.graphics.Path p = new android.graphics.Path();
                p.addRoundRect(0, 0, cell.getWidth(), cell.getHeight(), u(12), u(12), android.graphics.Path.Direction.CW);
                c.clipPath(p);
                c.drawColor(dark ? 0xFF2A2C31 : 0xFFFFFFFF);
                cell.draw(c);
            }
        };
        dragging = cell.startDragAndDrop(clip, shadow, null, View.DRAG_FLAG_GLOBAL | View.DRAG_FLAG_GLOBAL_URI_READ | View.DRAG_FLAG_OPAQUE);
        return dragging;
    }

    /** The panel steps aside once the file leaves the finger's first spot, and goes when it is dropped. */
    private boolean drag(View v, DragEvent e) {
        if (!dragging) return false;
        if (e.getAction() == DragEvent.ACTION_DRAG_STARTED) {
            card.animate().alpha(0).setDuration(200).start();
            if (blur != null) blur.setAlpha(0);
            params.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
            windows.updateViewLayout(root, params);
            host.hideDock();
            return true;
        }
        if (e.getAction() == DragEvent.ACTION_DRAG_ENDED) {
            dragging = false;
            if (!closing) {
                closing = true;
                host.closed();
            }
            root.post(this::remove);
        }
        return true;
    }

    // ---- small things

    private TextView label(String s, float size, int color) {
        TextView t = new TextView(context);
        t.setText(s);
        t.setTextColor(color);
        t.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, u(size));
        return t;
    }

    private static GradientDrawable round(int color, float corner) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(corner);
        return d;
    }
}
