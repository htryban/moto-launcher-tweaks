package com.trydent.launchertweaks;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import io.github.libxposed.api.XposedInterface.ExceptionMode;

/**
 * Selecting text in Overview. On the large screen every card has a row of buttons: the lock button becomes "Select
 * text", and locking moves into the card's menu. App pairs have no such row in Moto's launcher; they get one with just
 * this button. On the phone layout "Select text" is an entry in the card's menu.
 *
 * <p>Menu entries are PinSystemShortcut objects recognised by identity; label, icon and click are replaced.
 */
final class SelectText {
    private static final ExecutorService WORK = Executors.newSingleThreadExecutor();

    private enum Kind { LOCK, SELECT }

    private record Entry(Kind kind, View card) {}

    private final Hook module;
    private final Map<Object, Entry> entries = Collections.synchronizedMap(new WeakHashMap<>());

    private Class<?> taskView, desktopCard, pairCard, appInfo;
    private Object unlocked, locked;
    private Field lockButton, mActivity, isTablet, taskKey, keyId, baseIntent, thumbTask, appLocked;
    private Method getLockState, getRecents, getThumbs, firstTask, keyPackage, lockApp, toScreenshot, finish,
            bitmapOf, isReal, isReduced, containerOf, needFinish, dismissMenu, deviceProfile, snapshotOf, snapshotBitmap;
    private Constructor<?> pin;
    private Object activityManager;
    private Field cardButtons;
    /** Where Moto puts the row of buttons on a single app's card. */
    private volatile FrameLayout.LayoutParams rowPlace;

    /** Main thread only. */
    private SelectDialog open;
    private boolean starting;

    SelectText(Hook module) {
        this.module = module;
    }

    void install(ClassLoader cl) throws ReflectiveOperationException {
        String views = "com.android.quickstep.views.";
        Class<?> actions = cl.loadClass(views + "TabletOverViewActionsView");
        Class<?> lockState = cl.loadClass(views + "TaskView$LockState");
        Class<?> recents = cl.loadClass(views + "RecentsView");
        Class<?> thumb = cl.loadClass(views + "TaskThumbnailView");
        Class<?> container = cl.loadClass(views + "RecentsViewContainer");
        Class<?> shortcut = cl.loadClass("com.android.launcher3.popup.SystemShortcut");
        Class<?> pinShortcut = cl.loadClass("com.android.quickstep.TaskShortcutFactory$PinSystemShortcut");
        Class<?> task = cl.loadClass("com.android.systemui.shared.recents.model.Task");
        Class<?> key = cl.loadClass("com.android.systemui.shared.recents.model.Task$TaskKey");
        Class<?> manager = cl.loadClass("com.android.systemui.shared.system.ActivityManagerWrapper");
        taskView = cl.loadClass(views + "TaskView");
        desktopCard = cl.loadClass(views + "DesktopTaskView");
        pairCard = cl.loadClass(views + "GroupedTaskView");
        appInfo = cl.loadClass("com.android.launcher3.popup.SystemShortcut$AppInfo");

        unlocked = Refl.field(lockState, "UNLOCKED").get(null);
        locked = Refl.field(lockState, "LOCKED").get(null);
        lockButton = Refl.field(actions, "mLockButton");
        mActivity = Refl.field(taskView, "mActivity");
        deviceProfile = mActivity.getType().getMethod("getDeviceProfile");
        isTablet = Refl.field(deviceProfile.getReturnType(), "isTablet");
        taskKey = Refl.field(task, "key");
        keyId = Refl.field(key, "id");
        baseIntent = Refl.field(key, "baseIntent");
        keyPackage = Refl.method(key, "getPackageName");
        thumbTask = Refl.field(thumb, "mTask");
        try {
            appLocked = Refl.field(task, "isAppLocked");
        } catch (NoSuchFieldException e) {
            module.log(Log.INFO, Hook.TAG, "no app lock flag on tasks");
        }
        getLockState = Refl.method(taskView, "getLockState");
        getRecents = Refl.method(taskView, "getRecentsView");
        getThumbs = Refl.method(taskView, "getThumbnailViews");
        firstTask = Refl.method(taskView, "getFirstTask");
        lockApp = Refl.method(recents, "lockApp", String.class, lockState, key, taskView);
        toScreenshot = Refl.method(recents, "switchToScreenshot", Runnable.class);
        finish = Refl.method(recents, "finishRecentsAnimation", boolean.class, boolean.class, Runnable.class);
        bitmapOf = Refl.method(thumb, "getThumbnail");
        isReal = Refl.method(thumb, "isRealSnapshot");
        isReduced = Refl.method(thumb, "isReducedResolution");
        containerOf = Refl.methodByArity(container, "containerFromContext", 1);
        needFinish = Refl.method(shortcut, "setNeedFinishRecentTransition", boolean.class);
        dismissMenu = Refl.method(shortcut, "dismissTaskMenuView");
        activityManager = Refl.method(manager, "getInstance").invoke(null);
        snapshotOf = Refl.method(manager, "getTaskThumbnail", int.class, boolean.class);
        snapshotBitmap = Refl.method(snapshotOf.getReturnType(), "getThumbnail");
        pin = pinShortcut.getDeclaredConstructors()[0];
        pin.setAccessible(true);

        button(actions, lockState);
        pairButton(actions);
        menu(cl, shortcut, pinShortcut);
        // Going home or into an app closes the text view with Overview.
        module.hook(Refl.method(recents, "setOverviewStateEnabled", boolean.class))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                    Object result = chain.proceed();
                    if (!(Boolean) chain.getArg(0) && open != null) open.dismiss();
                    return result;
                });
    }

    // ---- The button on large-screen cards ----

    private void button(Class<?> actions, Class<?> lockState) throws ReflectiveOperationException {
        module.hook(Refl.method(actions, "init", Context.class)).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            ImageButton b = (ImageButton) lockButton.get(chain.getThisObject());
            b.setOnClickListener(v -> {
                View card = cardOf(v);
                if (card != null) start(card);
            });
            b.setContentDescription("Select text");
            dress(b);
            return result;
        });
        module.hook(Refl.method(actions, "updateLockState", lockState, taskView)).setExceptionMode(ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    Object result = chain.proceed(new Object[] {unlocked, chain.getArg(1)}); // never the "locked" look
                    ImageButton b = (ImageButton) lockButton.get(chain.getThisObject());
                    if (b != null) dress(b);
                    return result;
                });
        // Moto greys the button out for apps that can't be locked. Their text can still be selected.
        module.hook(Refl.method(actions, "setLockButtonEnabled", boolean.class)).setExceptionMode(ExceptionMode.PROTECTIVE)
                .intercept(chain -> chain.proceed(new Object[] {true}));
    }

    /** Gives app pairs a row of Moto's own kind, so that Moto shows, hides and fades it like all others. */
    private void pairButton(Class<?> actions) throws ReflectiveOperationException {
        cardButtons = Refl.field(taskView, "mTabletOverViewActionsView");
        Constructor<?> newRow = actions.getConstructor(Context.class);
        List<Method> others = new ArrayList<>();
        for (String name : new String[] {"showSplitScreenButton", "showScreenShotButton", "showFreeFormButton", "showReadyForButton"}) {
            others.add(Refl.method(actions, name, boolean.class));
        }
        module.hook(Refl.method(taskView, "onFinishInflate")).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            Object card = chain.getThisObject();
            if (pairCard.isInstance(card) && cardButtons.get(card) == null) {
                View row = (View) newRow.newInstance(((View) card).getContext());
                row.setVisibility(View.GONE);
                ((ViewGroup) card).addView(row, new FrameLayout.LayoutParams(rowPlace((View) card)));
                cardButtons.set(card, row);
            }
            return result;
        });
        module.hook(Refl.method(taskView, "updateTabletActionsViews", boolean.class)).setExceptionMode(ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    Object result = chain.proceed();
                    Object row = pairCard.isInstance(chain.getThisObject()) ? cardButtons.get(chain.getThisObject()) : null;
                    if (row != null) for (Method m : others) m.invoke(row, false);
                    return result;
                });
    }

    private FrameLayout.LayoutParams rowPlace(View card) {
        if (rowPlace == null) {
            Context c = card.getContext();
            int layout = c.getResources().getIdentifier("task", "layout", c.getPackageName());
            int id = c.getResources().getIdentifier("tablet_overview_actions_view", "id", c.getPackageName());
            View single = LayoutInflater.from(c).inflate(layout, new FrameLayout(c), false);
            rowPlace = (FrameLayout.LayoutParams) single.findViewById(id).getLayoutParams();
        }
        return rowPlace;
    }

    /** Whether "Select text" is there as a button. */
    private boolean hasButton(View card) throws ReflectiveOperationException {
        View row = (View) cardButtons.get(card);
        return row != null && row.isShown();
    }

    private static void dress(ImageButton b) {
        Drawable old = b.getDrawable();
        if (old instanceof SelectIcon) return;
        int size = old == null ? 0 : old.getIntrinsicWidth();
        float dp = b.getResources().getDisplayMetrics().density;
        // Moto's icon may or may not include the space around it.
        b.setImageDrawable(new SelectIcon(size > 0 ? size : Math.round(24 * dp), size > 30 * dp ? 24 * dp / size : 1, Color.WHITE));
    }

    private View cardOf(View v) {
        while (v != null && !taskView.isInstance(v)) v = v.getParent() instanceof View p ? p : null;
        return v;
    }

    // ---- The card's menu ----

    private void menu(ClassLoader cl, Class<?> shortcut, Class<?> pinShortcut) throws ReflectiveOperationException {
        module.hook(Refl.methodByArity(cl.loadClass("com.android.quickstep.TaskOverlayFactory"), "getEnabledShortcuts", 3))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                    Object result = chain.proceed();
                    View card = (View) chain.getArg(0);
                    boolean forAccessibility = (Boolean) chain.getArg(2);
                    if (!(result instanceof List) || forAccessibility || desktopCard.isInstance(card)) return result;
                    boolean large = isTablet.getBoolean(deviceProfile.invoke(mActivity.get(card)));
                    boolean pair = pairCard.isInstance(card); // Moto has no locking for these on the large screen
                    if (large && (pair ? hasButton(card) : !canLock(card))) return result;
                    @SuppressWarnings("unchecked")
                    List<Object> list = (List<Object>) result;
                    Object entry = pin.newInstance(containerOf.invoke(null, card.getContext()), chain.getArg(1));
                    needFinish.invoke(entry, false);
                    entries.put(entry, new Entry(large && !pair ? Kind.LOCK : Kind.SELECT, card));
                    int at = list.size();
                    for (int i = 0; i < list.size(); i++) if (appInfo.isInstance(list.get(i))) at = i + 1;
                    list.add(at, entry);
                    return result;
                });
        module.hook(Refl.method(shortcut, "setIconAndLabelFor", View.class, TextView.class))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                    Entry e = entries.get(chain.getThisObject());
                    if (e == null) return chain.proceed();
                    View icon = (View) chain.getArg(0);
                    TextView label = (TextView) chain.getArg(1);
                    if (e.kind == Kind.SELECT) {
                        icon.setBackground(new SelectIcon(0, 1, label.getCurrentTextColor()));
                        label.setText("Select text");
                    } else {
                        boolean isLocked = isLocked(e.card);
                        Context c = icon.getContext();
                        int id = c.getResources().getIdentifier(isLocked ? "lock_open" : "ic_menu_app_lock_lock", "drawable", c.getPackageName());
                        if (id != 0) {
                            Drawable d = c.getDrawable(id).mutate();
                            d.setTint(label.getCurrentTextColor());
                            icon.setBackground(d);
                        }
                        label.setText(isLocked ? "Unlock" : "Lock");
                    }
                    return null;
                });
        module.hook(Refl.method(pinShortcut, "onClick", View.class)).setExceptionMode(ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    Entry e = entries.get(chain.getThisObject());
                    if (e == null) return chain.proceed();
                    dismissMenu.invoke(chain.getThisObject());
                    if (e.kind == Kind.SELECT) start(e.card);
                    else toggleLock(e.card);
                    return null;
                });
    }

    /** Same condition as Moto's: apps that hide from Overview can't be locked. */
    private boolean canLock(View card) throws ReflectiveOperationException {
        Object task = firstTask.invoke(card);
        return task != null && (((Intent) baseIntent.get(taskKey.get(task))).getFlags()
                & Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS) == 0;
    }

    private boolean isLocked(View card) throws ReflectiveOperationException {
        Object state = getLockState.invoke(card);
        return state != null && state != unlocked;
    }

    private void toggleLock(View card) throws ReflectiveOperationException {
        Object recents = getRecents.invoke(card), task = firstTask.invoke(card);
        if (recents == null || task == null) return;
        Object key = taskKey.get(task);
        lockApp.invoke(recents, keyPackage.invoke(key), isLocked(card) ? unlocked : locked, key, card);
    }

    // ---- Opening the text view ----

    private record Part(Bitmap bitmap, int reducedTask, RectF place) {}

    private void start(View card) {
        if (starting || open != null) return;
        try {
            Object recents = getRecents.invoke(card);
            if (recents == null) return;
            starting = true;
            card.postDelayed(() -> starting = false, 3000); // in case Overview never calls back
            // The app just swiped up from is still live: freeze it, then let go of it, as Moto's screenshot button does.
            toScreenshot.invoke(recents, (Runnable) () -> {
                try {
                    finish.invoke(recents, true, false, (Runnable) () -> card.post(() -> capture(card)));
                } catch (ReflectiveOperationException e) {
                    failed(e);
                }
            });
        } catch (ReflectiveOperationException e) {
            failed(e);
        }
    }

    private void failed(Throwable e) {
        starting = false;
        module.log(Log.WARN, Hook.TAG, "select text", e);
    }

    private void capture(View card) {
        Activity activity = activityOf(card.getContext());
        try {
            if (!starting || activity == null || !card.isAttachedToWindow()) {
                starting = false;
                return;
            }
            List<Part> parts = new ArrayList<>();
            Rect all = new Rect();
            for (Object o : (Object[]) getThumbs.invoke(card)) {
                View thumb = (View) o;
                Object task = thumbTask.get(thumb);
                Bitmap b = (Bitmap) bitmapOf.invoke(thumb);
                Rect r = onScreen(thumb);
                if (task == null || r.isEmpty()) continue;
                if (b == null || !(Boolean) isReal.invoke(thumb) || appLocked != null && appLocked.getBoolean(task)) {
                    starting = false;
                    Toast.makeText(activity, "This app doesn't allow its screen to be read", Toast.LENGTH_SHORT).show();
                    return;
                }
                parts.add(new Part(b, (Boolean) isReduced.invoke(thumb) ? keyId.getInt(taskKey.get(task)) : -1, new RectF(r)));
                all.union(r);
            }
            if (parts.isEmpty()) {
                starting = false;
                return;
            }
            WORK.execute(() -> {
                try {
                    Bitmap image = join(parts, all);
                    float s = image.getWidth() / (float) all.width();
                    List<Rect> apps = new ArrayList<>(); // each app's place in the picture
                    for (Part p : parts) {
                        Rect r = new Rect(Math.round((p.place.left - all.left) * s), Math.round((p.place.top - all.top) * s),
                                Math.round((p.place.right - all.left) * s), Math.round((p.place.bottom - all.top) * s));
                        if (r.intersect(0, 0, image.getWidth(), image.getHeight())) apps.add(r);
                    }
                    card.post(() -> show(activity, card, image, parts.size() == 1 ? null : apps, all));
                } catch (Throwable e) {
                    card.post(() -> failed(e));
                }
            });
        } catch (ReflectiveOperationException e) {
            failed(e);
        }
    }

    /** One readable picture: the full-size snapshot, or for app pairs the snapshots laid out as on the card. */
    private Bitmap join(List<Part> parts, Rect all) throws ReflectiveOperationException {
        List<Bitmap> full = new ArrayList<>();
        float scale = 1;
        for (Part p : parts) {
            Bitmap b = p.bitmap;
            if (p.reducedTask >= 0) {
                Bitmap better = (Bitmap) snapshotBitmap.invoke(snapshotOf.invoke(activityManager, p.reducedTask, false));
                if (better != null) b = better;
            }
            b = b.copy(Bitmap.Config.ARGB_8888, false);
            full.add(b);
            scale = Math.max(scale, b.getWidth() / p.place.width());
        }
        if (full.size() == 1) return full.get(0);
        Bitmap out = Bitmap.createBitmap(Math.round(all.width() * scale), Math.round(all.height() * scale), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(out);
        c.scale(scale, scale);
        c.translate(-all.left, -all.top);
        for (int i = 0; i < full.size(); i++) {
            Bitmap b = full.get(i);
            RectF to = parts.get(i).place;
            c.save();
            c.clipRect(to);
            float s = to.width() / b.getWidth();
            c.translate(to.left, to.top);
            c.scale(s, s);
            c.drawBitmap(b, 0, 0, new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
            c.restore();
            b.recycle();
        }
        return out;
    }

    private void show(Activity activity, View card, Bitmap image, List<Rect> apps, Rect from) {
        starting = false;
        if (open != null || activity.isFinishing() || activity.isDestroyed() || !card.isShown()) return;
        open = new SelectDialog(activity, image, apps, from, "com.trydent.launchertweaks.text");
        open.setOnDismissListener(d -> open = null);
        open.show();
    }

    private static Rect onScreen(View v) {
        int[] at = new int[2];
        v.getLocationOnScreen(at);
        return new Rect(at[0], at[1], at[0] + Math.round(v.getWidth() * scaleOf(v, true)), at[1] + Math.round(v.getHeight() * scaleOf(v, false)));
    }

    private static float scaleOf(View v, boolean x) {
        float s = 1;
        for (Object p = v; p instanceof View w; p = w.getParent()) s *= x ? w.getScaleX() : w.getScaleY();
        return s;
    }

    private static Activity activityOf(Context c) {
        while (c instanceof ContextWrapper w) {
            if (c instanceof Activity a) return a;
            c = w.getBaseContext();
        }
        return null;
    }
}
