package com.trydent.launchertweaks;

import android.app.Activity;
import android.app.ActivityOptions;
import android.app.Dialog;
import android.app.PendingIntent;
import android.app.RemoteAction;
import android.app.SearchManager;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.ActionMode;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.textclassifier.TextClassification;
import android.view.textclassifier.TextClassificationManager;
import android.view.textclassifier.TextClassifier;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The full-screen window around {@link SelectView}: reads the text, shows the selection menu. */
final class SelectDialog extends Dialog implements SelectView.Listener {
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
    /** Kinds of text that get their own action in front (Call, Map, ...). */
    private static final Set<String> SMART = Set.of(TextClassifier.TYPE_PHONE, TextClassifier.TYPE_EMAIL,
            TextClassifier.TYPE_URL, TextClassifier.TYPE_ADDRESS, TextClassifier.TYPE_FLIGHT_NUMBER);
    private static final int COPY = 1, SHARE = 2, ALL = 3, SEARCH = 4, SMART_ITEM = 5, OTHER_APPS = 100;

    private final Activity activity;
    private final Bitmap image;
    private final List<Rect> apps;
    private final String authority;
    private final SelectView view;
    private TextMap text;
    private ActionMode mode;
    private int start, end;
    private RemoteAction smart;

    /** apps: the places of several apps in the picture, each read by itself; null for one app. */
    SelectDialog(Activity activity, Bitmap image, List<Rect> apps, Rect from, String authority) {
        super(activity, android.R.style.Theme_DeviceDefault_NoActionBar);
        this.activity = activity;
        this.image = image;
        this.apps = apps;
        this.authority = authority;
        view = new SelectView(getContext(), image, from, "Finding text\u2026", this);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Window w = getWindow();
        w.setBackgroundDrawable(new ColorDrawable(0));
        w.setDecorFitsSystemWindows(false);
        w.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT);
        w.setWindowAnimations(0);
        WindowManager.LayoutParams p = w.getAttributes();
        p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        p.setTitle("SelectText");
        w.setAttributes(p);
        setContentView(view);
        view.requestFocus();
        WORK.execute(this::read);
    }

    private void read() {
        TextMap found = null;
        try {
            long t = System.nanoTime();
            if (apps == null) {
                found = read(image);
            } else {
                List<TextMap> texts = new ArrayList<>();
                for (Rect r : apps) texts.add(read(Bitmap.createBitmap(image, r.left, r.top, r.width(), r.height())));
                if (!texts.contains(null)) found = TextMap.join(texts, apps);
            }
            Log.i(Hook.TAG, "read " + image.getWidth() + "x" + image.getHeight() + " in "
                    + (System.nanoTime() - t) / 1000000 + " ms, " + (found == null ? "failed" : found.length() + " characters"));
        } catch (Throwable e) {
            Log.w(Hook.TAG, "reading text failed", e);
        }
        TextMap result = found;
        view.post(() -> {
            text = result;
            if (result == null) view.setHint("Couldn't read the text");
            else view.setText(result, result.isEmpty() ? "No text found" : "Tap or hold a word to select");
        });
    }

    private TextMap read(Bitmap picture) {
        Bundle in = new Bundle();
        in.putParcelable("image", picture);
        Bundle out = activity.getContentResolver().call(Uri.parse("content://" + authority), "read", null, in);
        return out == null ? null : TextMap.from(out);
    }

    @Override public void onClose() { dismiss(); }

    @Override
    public void onCopy() {
        activity.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText(null, selected()));
    }

    @Override
    public void onMoving() {
        if (mode != null) mode.hide(60000);
    }

    @Override
    public void onSelection(int s, int e) {
        boolean same = s == start && e == end;
        start = s;
        end = e;
        if (s == e) {
            if (mode != null) mode.finish();
            return;
        }
        if (!same) classify();
        if (mode == null) {
            mode = view.startActionMode(new Actions(), ActionMode.TYPE_FLOATING);
        } else {
            if (!same) mode.invalidate();
            mode.invalidateContentRect();
            mode.hide(0);
        }
    }

    private String selected() { return text.text.substring(start, end); }

    private void classify() {
        smart = null;
        String s = selected();
        int from = start, to = end;
        if (s.length() > 300) return;
        WORK.execute(() -> {
            try {
                TextClassifier tc = activity.getSystemService(TextClassificationManager.class).getTextClassifier();
                TextClassification c = tc.classifyText(new TextClassification.Request.Builder(s, 0, s.length()).build());
                if (c.getEntityCount() == 0 || !SMART.contains(c.getEntity(0)) || c.getActions().isEmpty()) return;
                view.post(() -> {
                    if (from != start || to != end || mode == null) return;
                    smart = c.getActions().get(0);
                    mode.invalidate();
                });
            } catch (RuntimeException e) {
                Log.w(Hook.TAG, "classify", e);
            }
        });
    }

    private final class Actions extends ActionMode.Callback2 {
        @Override public boolean onCreateActionMode(ActionMode m, Menu menu) { return true; }

        @Override
        public boolean onPrepareActionMode(ActionMode m, Menu menu) {
            menu.clear();
            int order = 0;
            if (smart != null) menu.add(0, SMART_ITEM, order++, smart.getTitle()).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
            menu.add(0, COPY, order++, android.R.string.copy).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS);
            menu.add(0, SHARE, order++, "Share").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
            if (end - start < text.length()) {
                menu.add(0, ALL, order++, android.R.string.selectAll).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
            }
            menu.add(0, SEARCH, order++, "Web search").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
            List<ResolveInfo> apps = activity.getPackageManager().queryIntentActivities(processText(), 0);
            for (int i = 0; i < apps.size(); i++) {
                ResolveInfo app = apps.get(i);
                if (!app.activityInfo.exported) continue;
                menu.add(0, OTHER_APPS + i, order++, app.loadLabel(activity.getPackageManager()))
                        .setIntent(processText().setComponent(new ComponentName(app.activityInfo.packageName, app.activityInfo.name)))
                        .setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM);
            }
            return true;
        }

        @Override
        public boolean onActionItemClicked(ActionMode m, MenuItem item) {
            switch (item.getItemId()) {
                case COPY -> {
                    onCopy();
                    m.finish();
                }
                case SHARE -> {
                    open(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, selected()), null));
                    dismiss();
                }
                case ALL -> view.selectAll();
                case SEARCH -> {
                    open(new Intent(Intent.ACTION_WEB_SEARCH).putExtra(SearchManager.QUERY, selected()));
                    dismiss();
                }
                case SMART_ITEM -> {
                    try {
                        smart.getActionIntent().send(ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(
                                ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED).toBundle());
                        dismiss();
                    } catch (PendingIntent.CanceledException e) {
                        Log.w(Hook.TAG, "smart action", e);
                    }
                }
                // Stays open: these are often small windows on top, such as a dictionary.
                default -> open(item.getIntent().putExtra(Intent.EXTRA_PROCESS_TEXT, selected()));
            }
            return true;
        }

        @Override
        public void onDestroyActionMode(ActionMode m) {
            mode = null;
            smart = null;
            start = end = 0;
            view.select(0, 0);
        }

        @Override public void onGetContentRect(ActionMode m, View v, Rect out) { view.selectionBounds(out); }
    }

    private static Intent processText() {
        return new Intent(Intent.ACTION_PROCESS_TEXT).setType("text/plain").putExtra(Intent.EXTRA_PROCESS_TEXT_READONLY, true);
    }

    private void open(Intent i) {
        try {
            activity.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(activity, "No app can open this", Toast.LENGTH_SHORT).show();
        }
    }
}
