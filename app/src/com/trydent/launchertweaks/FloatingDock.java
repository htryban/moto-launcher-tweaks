package com.trydent.launchertweaks;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.AnimatorSet;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.Configuration;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Region;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Map;
import java.util.WeakHashMap;

import io.github.libxposed.api.XposedInterface.ExceptionMode;

/**
 * The dock that comes up inside apps, as on the OnePlus Open: a frosted, rounded bar around the icons that floats above
 * the screen edge, follows the finger and springs into place. Moto's is Android's floating ("transient") taskbar with a
 * full-width background. Sizes are the OnePlus pixels, scaled to the same physical size on the Razr Fold's inner screen.
 */
final class FloatingDock {
    /** OnePlus Open inner screen 426 dpi, Razr Fold 416 dpi; 420 is the Razr's default density. */
    private static final float SCALE = 416f / 426 / (420 / 160f);
    // OnePlus pixels
    private static final int HEIGHT = 245, GAP = 91, CELL = 205, CELL_MIN = 185, DIVIDER = 47, ICON = 165, EDGE = 20;
    private static final int CORNER = 60, SHADOW = 33, SIDE = 40;
    /** The visible part of a launcher icon, as a share of its size. */
    private static final float ICON_VISIBLE = 0.85f;
    private static final float FLING = 975; // px per second
    private static final float SHOW_AT = 0.515f; // share of the way up where letting go shows the dock
    private static final long TIMEOUT = 2800, STOCK_TIMEOUT = 5000, FADE = 150;
    private static final int HOME_TO_APP = 1; // TaskbarStashController's transition type

    private final Hook module;
    private final Map<Object, Dock> docks = new WeakHashMap<>(); // by TaskbarActivityContext
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path outline = new Path();

    private Field rendererContext, lastRect;
    private Field iconBounds, viewContext, allApps, divider, touchSize, callbacks, qsb;
    private Field stashContext, iconAlpha, iconShift, bgAlpha, handleAlpha;
    private Field consumerContext, downPos, lastPos, allAppsOpen;
    private Field profilePresent, profileTransient;
    private Field floatValue;
    private Method isTransient, isPhone, setupDone, unlocked, locked, inLauncher, dragLayer, controllers, swipeToShow;
    private Method isStashed, isInApp, stash, pinned;
    private Method updateFloat, setMulti, animateMulti, getMulti;
    private Field stashController, translation, swipeShift;

    FloatingDock(Hook module) {
        this.module = module;
    }

    /** What belongs to one taskbar window. */
    private final class Dock {
        final Object context, stasher;
        final View layer;
        View icons, clearedLine;
        float velocity; // of the slide, px/s
        ValueAnimator slide;
        boolean tracking, moving;
        VelocityTracker tracker;
        float shown;
        long drawnAt;
        Drawable blur;
        Object blurRoot;
        int secondDivider = -1, firstDivider = -1; // x in the icon row
        int filesX = -1, filesSize; // middle of the "Recent files" button, which is drawn with the background
        boolean filesPressed, slippery;
        Drawable filesIcon;
        FilesPanel panel;
        float downX, downY;
        boolean pulling, pullable;
        VelocityTracker pull;

        Dock(Object context) throws ReflectiveOperationException {
            this.context = context;
            layer = (View) dragLayer.invoke(context);
            stasher = stashController.get(controllers.invoke(context));
        }

        float shift() throws ReflectiveOperationException {
            return floatValue.getFloat(iconShift.get(stasher));
        }

        void shift(float y) throws ReflectiveOperationException {
            updateFloat.invoke(iconShift.get(stasher), y);
            layer.invalidate();
        }

        void iconAlpha(float a) throws ReflectiveOperationException {
            setMulti.invoke(iconAlpha.get(stasher), a);
        }

        float iconAlpha() throws ReflectiveOperationException {
            return (Float) getMulti.invoke(iconAlpha.get(stasher));
        }

        /** Brings a hidden dock to its place below the screen edge, ready to slide. */
        void prepare() throws ReflectiveOperationException {
            // Swiping down moves the icons on a second track; take that over so it does not stay behind.
            Object swipe = swipeShift.get(translation.get(controllers.invoke(context)));
            float y = floatValue.getFloat(swipe);
            if (y != 0) {
                updateFloat.invoke(swipe, 0f);
                shift(shift() + y);
            }
            if (iconAlpha() < 0.01f) {
                shift(travel(context));
                velocity = 0;
            }
            iconAlpha(1);
            setMulti.invoke(bgAlpha.get(stasher), 1f);
        }

        void stop() {
            if (slide != null) slide.cancel();
            slide = null;
            moving = false;
        }

        /** Springs the dock into place (out = false) or off the screen. */
        ValueAnimator slide(boolean out) throws ReflectiveOperationException {
            stop();
            float to = out ? travel(context) : 0;
            Spring s = out ? new Spring(250, 1, shift() - to, velocity) : new Spring(200, 0.75f, shift() - to, velocity);
            ValueAnimator a = ValueAnimator.ofFloat(0, 1);
            a.setInterpolator(new LinearInterpolator());
            a.setDuration(s.millis());
            a.addUpdateListener(v -> {
                if (slide != a) return;
                float t = v.getAnimatedFraction() * s.millis() / 1000f;
                velocity = s.velocity(t);
                quietly(() -> shift(to + s.at(t)));
            });
            a.addListener(new AnimatorListenerAdapter() {
                private boolean cancelled;

                @Override
                public void onAnimationCancel(Animator animation) {
                    cancelled = true;
                }

                @Override
                public void onAnimationEnd(Animator animation) {
                    if (slide != a) return;
                    slide = null;
                    moving = false;
                    if (cancelled) return; // whatever comes next goes on from here
                    velocity = 0;
                    quietly(() -> {
                        if (out) iconAlpha(0);
                        shift(0);
                    });
                }
            });
            slide = a;
            moving = true;
            return a;
        }
    }

    private interface Step {
        void run() throws ReflectiveOperationException;
    }

    private void quietly(Step step) {
        try {
            step.run();
        } catch (ReflectiveOperationException | RuntimeException e) {
            module.log(Log.WARN, Hook.TAG, "floating dock", e);
        }
    }

    /** A damped spring that comes to rest at 0. */
    private static final class Spring {
        private final float x0, v0, decay, freq;

        Spring(float stiffness, float damping, float x0, float v0) {
            float w = (float) Math.sqrt(stiffness);
            this.x0 = x0;
            this.v0 = v0;
            decay = damping * w;
            freq = damping < 1 ? w * (float) Math.sqrt(1 - damping * damping) : 0;
        }

        long millis() {
            return (long) (7000 / decay);
        }

        float at(float t) {
            float e = (float) Math.exp(-decay * t), b = v0 + decay * x0;
            if (freq == 0) return e * (x0 + b * t);
            return e * (x0 * (float) Math.cos(freq * t) + b / freq * (float) Math.sin(freq * t));
        }

        float velocity(float t) {
            float h = 0.001f;
            return (at(t + h) - at(t)) / h;
        }
    }

    void install(ClassLoader cl) throws ReflectiveOperationException {
        String p = "com.android.launcher3.";
        Class<?> ctx = cl.loadClass(p + "taskbar.TaskbarActivityContext");
        Class<?> renderer = cl.loadClass(p + "taskbar.TaskbarBackgroundRenderer");
        Class<?> view = cl.loadClass(p + "taskbar.TaskbarView");
        Class<?> layer = cl.loadClass(p + "taskbar.TaskbarDragLayer");
        Class<?> stasher = cl.loadClass(p + "taskbar.TaskbarStashController");
        Class<?> ctls = cl.loadClass(p + "taskbar.TaskbarControllers");
        Class<?> translator = cl.loadClass(p + "taskbar.TaskbarTranslationController");
        Class<?> viewCtl = cl.loadClass(p + "taskbar.TaskbarViewController");
        Class<?> thresholds = cl.loadClass(p + "taskbar.TaskbarThresholdUtils");
        Class<?> profile = cl.loadClass(p + "DeviceProfile");
        Class<?> animated = cl.loadClass(p + "anim.AnimatedFloat");
        Class<?> multi = cl.loadClass(p + "util.MultiPropertyFactory$MultiProperty");
        Class<?> consumer = cl.loadClass("com.android.quickstep.inputconsumers.TaskbarUnstashInputConsumer");
        Class<?> insets = cl.loadClass(p + "compat.InternalInsetsInfoCompat");

        rendererContext = Refl.field(renderer, "context");
        lastRect = Refl.field(renderer, "lastDrawnTransientRect");
        iconBounds = Refl.field(view, "mIconLayoutBounds");
        viewContext = Refl.field(view, "mActivityContext");
        allApps = Refl.field(view, "mAllAppsButton");
        divider = Refl.field(view, "mTaskbarDivider");
        touchSize = Refl.field(view, "mIconTouchSize");
        callbacks = Refl.field(view, "mControllerCallbacks");
        qsb = Refl.field(view, "mQsb");
        stashContext = Refl.field(stasher, "mActivity");
        iconAlpha = Refl.field(stasher, "mIconAlphaForStash");
        iconShift = Refl.field(stasher, "mIconTranslationYForStash");
        bgAlpha = Refl.field(stasher, "mTaskbarBackgroundAlphaForStash");
        handleAlpha = Refl.field(stasher, "mTaskbarStashedHandleAlpha");
        consumerContext = Refl.field(consumer, "mTaskbarActivityContext");
        downPos = Refl.field(consumer, "mDownPos");
        lastPos = Refl.field(consumer, "mLastPos");
        allAppsOpen = Refl.field(consumer, "mIsTaskbarAllAppsOpen");
        profilePresent = Refl.field(profile, "isTaskbarPresent");
        profileTransient = Refl.field(profile, "isTransientTaskbar");
        floatValue = Refl.field(animated, "value");
        stashController = Refl.field(ctls, "taskbarStashController");
        translation = Refl.field(ctls, "taskbarTranslationController");
        swipeShift = Refl.field(translator, "mTranslationYForSwipe");

        isTransient = Refl.method(ctx, "isTransientTaskbar");
        isPhone = Refl.method(ctx, "isPhoneMode");
        setupDone = Refl.method(ctx, "isUserSetupComplete");
        unlocked = Refl.method(ctx, "isUserUnlocked");
        locked = Refl.method(ctx, "isDeviceLocked");
        inLauncher = Refl.method(ctx, "isInLauncher");
        dragLayer = Refl.method(ctx, "getDragLayer");
        controllers = Refl.method(ctx, "getControllers");
        swipeToShow = Refl.method(ctx, "onSwipeToUnstashTaskbar");
        isStashed = Refl.method(stasher, "isStashed");
        isInApp = Refl.method(stasher, "isInApp");
        pinned = Refl.method(stasher, "isScreenPinned");
        stash = Refl.method(stasher, "updateAndAnimateTransientTaskbar", boolean.class);
        updateFloat = Refl.method(animated, "updateValue", float.class);
        setMulti = Refl.method(multi, "setValue", float.class);
        getMulti = Refl.method(multi, "getValue");
        animateMulti = Refl.method(multi, "animateToValue", float.class);

        hookSizes(profile, thresholds);
        hookGap(ctx, viewCtl, stasher);
        hookHold(ctx);
        hookIcons(view, viewCtl);
        hookDraw(renderer);
        hookTouchRegion(layer, insets);
        hookSlide(stasher);
        hookFinger(consumer);
        hookPull(layer, ctx, cl.loadClass(p + "taskbar.TaskbarStashViaTouchController"));
    }

    private static int px(int onePlus, Resources r) {
        return Math.round(onePlus * SCALE * r.getDisplayMetrics().density);
    }

    /** OnePlus pixels to the same physical size here. */
    static float scaled(float onePlus, Resources r) {
        return onePlus * SCALE * r.getDisplayMetrics().density;
    }

    /** What is behind the window, blurred; null where the phone can't or may not (battery saver). */
    static Drawable frost(View v, float corner) {
        try {
            Object root = View.class.getMethod("getViewRootImpl").invoke(v);
            WindowManager wm = v.getContext().getSystemService(WindowManager.class);
            if (root == null || !wm.isCrossWindowBlurEnabled()) return null;
            Drawable d = (Drawable) root.getClass().getMethod("createBackgroundBlurDrawable").invoke(root);
            d.getClass().getMethod("setBlurRadius", int.class).invoke(d, 150);
            d.getClass().getMethod("setCornerRadius", float.class).invoke(d, corner);
            return d;
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w(Hook.TAG, "no blur", e);
            return null;
        }
    }

    private static float travel(Object context) {
        Resources r = ((Context) context).getResources();
        return px(HEIGHT + GAP, r);
    }

    private boolean floats(Object context) throws ReflectiveOperationException {
        return (Boolean) isTransient.invoke(context) && !(Boolean) isPhone.invoke(context);
    }

    private Dock dock(Object context) throws ReflectiveOperationException {
        Dock d = docks.get(context);
        if (d == null) docks.put(context, d = new Dock(context));
        return d;
    }

    // ---- sizes

    private void hookSizes(Class<?> profile, Class<?> thresholds) throws ReflectiveOperationException {
        Field height = Refl.field(profile, "taskbarHeight"), gap = Refl.field(profile, "taskbarBottomMargin");
        Field icon = Refl.field(profile, "taskbarIconSize");
        module.hook(Refl.onlyCtor(profile)).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            Object dp = chain.getThisObject();
            if (profilePresent.getBoolean(dp) && profileTransient.getBoolean(dp)) {
                Resources r = ((Context) chain.getArg(0)).getResources();
                height.setInt(dp, px(HEIGHT, r));
                gap.setInt(dp, px(GAP, r));
                icon.setInt(dp, Math.round(px(ICON, r) / ICON_VISIBLE));
            }
            return result;
        });
        // Further up, the swipe turns into home / recents: not before the dock is all the way out.
        module.hook(Refl.methodByArity(thresholds, "getAppWindowThreshold", 2))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            int stock = (Integer) chain.proceed();
            Object dp = chain.getArg(1);
            if (!profilePresent.getBoolean(dp) || !profileTransient.getBoolean(dp)) return stock;
            return Math.max(stock, px(HEIGHT + GAP + 10, (Resources) chain.getArg(0)));
        });
    }

    /**
     * With the gesture bar hidden, Moto leaves no room under the dock. These places get to see it as shown; the bar
     * itself stays hidden. The field is switched, not its getter: that may be compiled into its callers.
     */
    private void hookGap(Class<?> ctx, Class<?> viewCtl, Class<?> stasher) throws ReflectiveOperationException {
        Field hidden = Refl.field(ctx, "mIsGesturePillHidden");
        Field activity = Refl.field(viewCtl, "mActivity");
        Method[] places = {Refl.methodByArity(viewCtl, "init", 2),
                Refl.methodByArity(viewCtl, "createIconAlignmentController", 2), Refl.method(stasher, "getTouchableHeight")};
        for (Method m : places) {
            Field owner = m.getDeclaringClass() == stasher ? stashContext : activity;
            module.hook(m).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
                Object c = owner.get(chain.getThisObject());
                if (!floats(c) || !hidden.getBoolean(c)) return chain.proceed();
                hidden.setBoolean(c, false);
                try {
                    return chain.proceed();
                } finally {
                    hidden.setBoolean(c, true);
                }
            });
        }
        // Room above the dock for its halo and for the bounce.
        module.hook(Refl.method(ctx, "getDefaultTaskbarWindowSize"))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            int stock = (Integer) chain.proceed();
            Object c = chain.getThisObject();
            return floats(c) ? Math.max(stock, px(HEIGHT + GAP + 90, ((Context) c).getResources())) : stock;
        });
    }

    /**
     * The dock's window is "slippery": a finger that leaves it goes on in the window below. With the keyboard open, a held
     * icon was lost to the keyboard that way before the drag began. Not slippery while the window is full screen for a
     * drag, a menu or a folder.
     */
    private void hookHold(Class<?> ctx) throws ReflectiveOperationException {
        int slippery = 0x20000000; // WindowManager.LayoutParams.FLAG_SLIPPERY, hidden
        Field params = Refl.field(ctx, "mWindowLayoutParams");
        module.hook(Refl.method(ctx, "setTaskbarWindowFullscreen", boolean.class))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object c = chain.getThisObject();
            WindowManager.LayoutParams p = (WindowManager.LayoutParams) params.get(c);
            if (p != null) {
                if (!(Boolean) chain.getArg(0)) {
                    if (dock(c).slippery) p.flags |= slippery;
                } else if (floats(c) && (p.flags & slippery) != 0) {
                    dock(c).slippery = true;
                    p.flags &= ~slippery;
                }
            }
            return chain.proceed(); // applies the flags with the new size
        });
    }

    // ---- the icon row

    private void hookIcons(Class<?> view, Class<?> viewCtl) throws ReflectiveOperationException {
        module.hook(Refl.method(view, "onLayout", boolean.class, int.class, int.class, int.class, int.class))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            ViewGroup v = (ViewGroup) chain.getThisObject();
            if (!ours(v) || v.getChildCount() == 0) return chain.proceed();
            layout(v, (Integer) chain.getArg(3) - (Integer) chain.getArg(1),
                    (Integer) chain.getArg(4) - (Integer) chain.getArg(2));
            return null;
        });
        // Moto nudges the all apps button towards the icons on its right; here every icon sits in the middle of its cell.
        Field row = Refl.field(viewCtl, "mTaskbarView");
        module.hook(Refl.method(viewCtl, "updateTaskbarIconTranslationXForPinning"))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            ViewGroup v = (ViewGroup) row.get(chain.getThisObject());
            View all = (View) allApps.get(v);
            if (ours(v) && all != null) {
                Refl.call(all, "setTranslationXForTaskbarAllAppsIcon", new Class<?>[] {float.class}, 0f);
            }
            return result;
        });
    }

    private boolean ours(ViewGroup v) throws ReflectiveOperationException {
        View search = (View) qsb.get(v);
        return floats(viewContext.get(v)) && v.getLayoutDirection() != View.LAYOUT_DIRECTION_RTL
                && (search == null || search.getParent() != v);
    }

    /** All apps, recent files | pinned apps | recent apps, centered; the cells get narrower when it is full. */
    private void layout(ViewGroup v, int width, int height) throws ReflectiveOperationException {
        Resources r = v.getResources();
        Dock d = dock(viewContext.get(v));
        d.icons = v;
        View all = (View) allApps.get(v), line = (View) divider.get(v);
        int n = v.getChildCount(), size = touchSize.getInt(v), gap = px(DIVIDER, r), edge = px(EDGE, r);
        boolean allFirst = v.getChildAt(0) == all;
        boolean hasLine = line != null && line.getParent() == v;
        int cells = (hasLine ? n - 1 : n) + 1, lines = (hasLine ? 1 : 0) + 1;
        int room = width - 2 * px(SIDE, r) - 2 * edge - lines * gap;
        int cell = Math.min(px(CELL, r), Math.max(Math.min(px(CELL_MIN, r), room / cells), room / cells));
        int total = cells * cell + lines * gap + 2 * edge;
        int left = (width - total) / 2, x = left + edge, top = (height - size) / 2;
        d.firstDivider = d.secondDivider = -1;
        if (!allFirst) x = placeFiles(d, x, cell, gap);
        for (int i = 0; i < n; i++) {
            View c = v.getChildAt(i);
            if (c == line) {
                if (d.clearedLine != c) { // not by a tag: the launcher takes every tag in this row for an app
                    d.clearedLine = c;
                    Refl.call(c, "setIconDrawable", new Class<?>[] {Drawable.class}, new ColorDrawable(0));
                }
                c.measure(View.MeasureSpec.makeMeasureSpec(gap, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY));
                c.layout(x, top, x + gap, top + size);
                d.firstDivider = x + gap / 2;
                x += gap;
                continue;
            }
            int at = x + (cell - size) / 2;
            c.layout(at, top, at + size, top + size);
            x += cell;
            if (allFirst && i == 0) x = placeFiles(d, x, cell, gap);
        }
        d.filesSize = Math.round(size * ICON_VISIBLE);
        Rect bounds = (Rect) iconBounds.get(v);
        Rect now = new Rect(left, 0, left + total, height);
        if (now.equals(bounds)) return;
        bounds.set(now);
        Object cb = callbacks.get(v);
        if (cb != null) Refl.call(cb, "notifyIconLayoutBoundsChanged");
        d.layer.invalidate();
    }

    /** The "Recent files" button and the line after it; returns where the apps start. */
    private static int placeFiles(Dock d, int x, int cell, int gap) {
        d.filesX = x + cell / 2;
        d.secondDivider = x + cell + gap / 2;
        return x + cell + gap;
    }

    // ---- the background

    private void hookDraw(Class<?> renderer) throws ReflectiveOperationException {
        module.hook(Refl.method(renderer, "draw", Canvas.class))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object self = chain.getThisObject();
            Object context = rendererContext.get(self);
            if (!floats(context)) return chain.proceed();
            Dock d = dock(context);
            if (d.icons == null) return null;
            draw(d, (Canvas) chain.getArg(0), (RectF) lastRect.get(self));
            return null;
        });
    }

    private void draw(Dock d, Canvas canvas, RectF box) throws ReflectiveOperationException {
        Object c = d.context;
        boolean up = d.tracking || d.moving || !(Boolean) isStashed.invoke(d.stasher);
        boolean show = up && (Boolean) setupDone.invoke(c) && (Boolean) unlocked.invoke(c)
                && !(Boolean) locked.invoke(c) && !(Boolean) inLauncher.invoke(c);
        long now = SystemClock.uptimeMillis();
        // The dock slides in from below the edge, so it only has to fade where it does not move: on the way home.
        if (show && (d.tracking || d.moving)) d.shown = 1;
        else if (!up) d.shown = 0;
        else {
            float step = Math.min(now - d.drawnAt, 32) / (float) FADE;
            d.shown = show ? Math.min(1, d.shown + step) : Math.max(0, d.shown - step);
            if (d.shown != (show ? 1 : 0)) d.layer.postInvalidateOnAnimation();
        }
        d.drawnAt = now;
        float alpha = d.shown * windowAlpha(d);
        if (alpha <= 0) {
            box.setEmpty();
            if (d.blur != null) d.blur.setVisible(false, false);
            return;
        }

        Resources r = ((Context) c).getResources();
        boolean dark = (r.getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES;
        Rect b = (Rect) iconBounds.get(d.icons);
        float dx = d.icons.getLeft(), dy = d.icons.getTop() + d.icons.getTranslationY();
        box.set(b.left + dx, b.top + dy, b.right + dx, b.bottom + dy);
        float corner = px(CORNER, r);
        outline.rewind();
        outline.addRoundRect(box, corner, corner, Path.Direction.CW);

        // A soft halo, outside the bar only: inside it would show through the glass.
        canvas.save();
        canvas.clipOutPath(outline);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0x01000000);
        paint.setShadowLayer(px(SHADOW, r), 0, 0, fade(0x10000000, alpha));
        canvas.drawPath(outline, paint);
        paint.clearShadowLayer();
        canvas.restore();

        boolean glass = blur(d, canvas, box, corner, alpha);
        paint.setColor(fade(glass ? dark ? 0x26C8C8C8 : 0x4D999999 : dark ? 0xF02B2D31 : 0xF0E9EAEC, alpha));
        canvas.drawPath(outline, paint);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1);
        paint.setColor(fade(dark ? 0x33FFFFFF : 0x15000000, alpha));
        canvas.drawRoundRect(box.left + 0.5f, box.top + 0.5f, box.right - 0.5f, box.bottom - 0.5f, corner, corner, paint);

        paint.setStrokeWidth(px(4, r));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setColor(fade(dark ? 0x40FFFFFF : 0x26000000, alpha));
        float half = box.height() * 0.18f;
        for (int x : new int[] {d.firstDivider, d.secondDivider}) {
            if (x >= 0) canvas.drawLine(x + dx, box.centerY() - half, x + dx, box.centerY() + half, paint);
        }

        if (d.filesIcon == null) d.filesIcon = FilesIcon.create();
        int size = Math.round(d.filesSize * (d.filesPressed ? 0.92f : 1)), fx = Math.round(d.filesX + dx - size / 2f);
        int fy = Math.round(box.centerY() - size / 2f);
        d.filesIcon.setBounds(fx, fy, fx + size, fy + size);
        int layer = alpha < 1 ? canvas.saveLayerAlpha(fx, fy, fx + size, fy + size, Math.round(255 * alpha)) : canvas.save();
        d.filesIcon.draw(canvas);
        canvas.restoreToCount(layer);
    }

    private static int fade(int color, float alpha) {
        return (color & 0xFFFFFF) | Math.round((color >>> 24) * alpha) << 24;
    }

    /** Moto's own fading of the background (lock screen, shade, keyboard, hiding). */
    private float windowAlpha(Dock d) {
        Object one = Refl.call(d.layer, "getBackgroundRendererAlpha");
        Object two = Refl.call(d.layer, "getBackgroundRendererAlphaForStash");
        try {
            float a = (Float) getMulti.invoke(one) * (Float) getMulti.invoke(two);
            return Math.max(0, Math.min(1, a));
        } catch (ReflectiveOperationException e) {
            return 1;
        }
    }

    private boolean blur(Dock d, Canvas canvas, RectF box, float corner, float alpha) throws ReflectiveOperationException {
        Object root = View.class.getMethod("getViewRootImpl").invoke(d.layer);
        if (!canvas.isHardwareAccelerated()
                || !d.layer.getContext().getSystemService(WindowManager.class).isCrossWindowBlurEnabled()) return false;
        if (d.blurRoot != root) {
            d.blur = frost(d.layer, corner);
            d.blurRoot = root;
        }
        if (d.blur == null) return false;
        d.blur.setVisible(true, false);
        d.blur.setAlpha(Math.round(255 * alpha));
        d.blur.setBounds(Math.round(box.left), Math.round(box.top), Math.round(box.right), Math.round(box.bottom));
        d.blur.draw(canvas);
        return true;
    }

    // ---- touches

    /** Beside the dock, touches go to the app (and hide the dock), not to an invisible bar. */
    private void hookTouchRegion(Class<?> layer, Class<?> insets) throws ReflectiveOperationException {
        Field region = Refl.field(insets, "touchableRegion");
        Field context = Refl.field(layer, "mActivity");
        module.hook(Refl.method(layer, "onComputeTaskbarInsets", insets))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            Object c = context.get(chain.getThisObject());
            if (!floats(c)) return result;
            Dock d = dock(c);
            if (d.icons == null || (Boolean) isStashed.invoke(d.stasher) || !(Boolean) isInApp.invoke(d.stasher)) return result;
            Region touch = (Region) region.get(chain.getArg(0));
            Rect whole = touch.getBounds();
            int tall = Math.round(travel(c));
            // Only the plain bar at the bottom: a full window (menus, dragging) keeps all of its touches.
            if (touch.isRect() && whole.width() == d.layer.getWidth() && whole.height() <= tall + 2) {
                Rect b = (Rect) iconBounds.get(d.icons);
                touch.op(b.left + d.icons.getLeft(), whole.top, b.right + d.icons.getLeft(), whole.bottom, Region.Op.INTERSECT);
            }
            return result;
        });
    }

    // ---- motion

    private void hookSlide(Class<?> stasher) throws ReflectiveOperationException {
        module.hook(Refl.method(stasher, "getTaskbarAutoHideTimeout"))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            long stock = (Long) chain.proceed();
            return stock == STOCK_TIMEOUT && floats(stashContext.get(chain.getThisObject())) ? TIMEOUT : stock;
        });
        module.hook(Refl.method(stasher, "createTransientAnimToIsStashNew",
                AnimatorSet.class, boolean.class, long.class, int.class))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object self = chain.getThisObject();
            Object context = stashContext.get(self);
            if (!floats(context)) return chain.proceed();
            Dock d = dock(context);
            boolean out = (Boolean) chain.getArg(1);
            boolean still = (Long) chain.getArg(2) <= 0 || !(Boolean) isInApp.invoke(self)
                    || (Integer) chain.getArg(3) == HOME_TO_APP || out && d.iconAlpha() < 0.01f;
            if (still) { // between home and an app the icons travel to their places on the home screen instead
                d.stop();
                d.tracking = false;
                d.velocity = 0;
                d.shift(0);
                if (d.panel != null) d.panel.close();
                return chain.proceed();
            }
            AnimatorSet set = (AnimatorSet) chain.getArg(0);
            set.play((Animator) animateMulti.invoke(handleAlpha.get(self), 1f));
            d.prepare();
            if (out && d.panel != null) d.panel.close();
            if (!d.tracking) set.play(d.slide(out)); // else the finger has it
            return null;
        });
    }

    private void hookFinger(Class<?> consumer) throws ReflectiveOperationException {
        module.hook(Refl.method(consumer, "onMotionEvent", MotionEvent.class))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            MotionEvent e = (MotionEvent) chain.getArg(0);
            Object self = chain.getThisObject(), context = consumerContext.get(self);
            if (!floats(context)) return chain.proceed();
            Dock d = dock(context);
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                if (d.tracker != null) d.tracker.recycle();
                boolean arm = !allAppsOpen.getBoolean(self) && (Boolean) isInApp.invoke(d.stasher)
                        && (Boolean) isStashed.invoke(d.stasher) && !(Boolean) pinned.invoke(d.stasher);
                d.tracker = arm ? VelocityTracker.obtain() : null;
            }
            if (d.tracker != null) d.tracker.addMovement(e);
            Object result = chain.proceed();
            if (d.tracker == null) return result;
            try {
                if (action == MotionEvent.ACTION_MOVE) follow(d, self);
                else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    letGo(d, action == MotionEvent.ACTION_UP);
                }
            } catch (ReflectiveOperationException | RuntimeException ex) {
                d.tracking = false;
                module.log(Log.WARN, Hook.TAG, "floating dock: finger", ex);
            }
            return result;
        });
    }

    private void follow(Dock d, Object consumer) throws ReflectiveOperationException {
        PointF from = (PointF) downPos.get(consumer), at = (PointF) lastPos.get(consumer);
        float dx = at.x - from.x, dy = at.y - from.y, slop = px(20, d.layer.getResources());
        if (!d.tracking) {
            if (-dy < slop || Math.abs(dx) > -dy) return;
            d.prepare();
            d.stop();
            d.tracking = true;
        }
        d.shift(Math.max(0, Math.min(travel(d.context), travel(d.context) + dy + slop)));
    }

    private void letGo(Dock d, boolean up) throws ReflectiveOperationException {
        VelocityTracker t = d.tracker;
        d.tracker = null;
        t.computeCurrentVelocity(1000);
        float v = t.getYVelocity();
        t.recycle();
        if (!d.tracking) return;
        d.tracking = false;
        boolean inApp = (Boolean) isInApp.invoke(d.stasher), hidden = (Boolean) isStashed.invoke(d.stasher);
        float share = 1 - d.shift() / travel(d.context);
        boolean show = !up ? !hidden : Math.abs(v) > FLING ? v < 0 : share > SHOW_AT;
        d.velocity = d.shift() > 0 ? Math.max(-3000, Math.min(3000, v)) : 0;
        d.moving = true; // no gap in the drawing until the slide starts
        if (!inApp) {
            d.stop();
            d.shift(0);
            if (hidden) d.iconAlpha(0);
        } else if (show == hidden) { // Moto's state has to change, and its animation is ours
            if (show) swipeToShow.invoke(d.context);
            else stash.invoke(d.stasher, true);
            if (d.slide == null) d.slide(!show).start(); // it did not want to
        } else {
            d.slide(!show).start();
        }
    }

    // ---- touches on the dock: pulling it down, the "Recent files" button

    private static final float HIDE_AT = 0.094f; // share of the way down where letting go hides the dock
    /** A bit Moto's own list of reasons to keep the dock up does not use. */
    private static final int KEEP_UP = 1 << 20;

    private void hookPull(Class<?> layer, Class<?> ctx, Class<?> stashByTouch) throws ReflectiveOperationException {
        Field context = Refl.field(layer, "mActivity");
        Method full = Refl.method(ctx, "isTaskbarWindowFullscreen");
        Method keep = Refl.method(ctx, "setAutohideSuspendFlag", int.class, boolean.class);
        module.hook(Refl.method(layer, "dispatchTouchEvent", MotionEvent.class))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object c = context.get(chain.getThisObject());
            if (!floats(c)) return chain.proceed();
            Dock d = dock(c);
            MotionEvent e = (MotionEvent) chain.getArg(0);
            float x = e.getX(), y = e.getY();
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN: {
                    d.pulling = false;
                    d.pullable = d.icons != null && !(Boolean) isStashed.invoke(d.stasher) && (Boolean) isInApp.invoke(d.stasher)
                            && !(Boolean) full.invoke(c) && onDock(d, x, y);
                    if (!d.pullable) break;
                    d.downX = x;
                    d.downY = y;
                    if (d.pull != null) d.pull.recycle();
                    d.pull = VelocityTracker.obtain();
                    d.pull.addMovement(e);
                    d.filesPressed = onFiles(d, x);
                    if (!d.filesPressed) break;
                    d.layer.invalidate();
                    return true;
                }
                case MotionEvent.ACTION_MOVE: {
                    if (!d.pullable) break;
                    d.pull.addMovement(e);
                    float dy = y - d.downY, slop = px(26, d.layer.getResources());
                    if (!d.pulling && !(Boolean) full.invoke(c) && dy > slop && dy > Math.abs(x - d.downX)) {
                        d.pulling = true;
                        d.stop();
                        if (!d.filesPressed) { // the icon under the finger lets go
                            MotionEvent off = MotionEvent.obtain(e);
                            off.setAction(MotionEvent.ACTION_CANCEL);
                            chain.proceed(new Object[] {off});
                            off.recycle();
                        }
                        d.filesPressed = false;
                    }
                    if (d.pulling) d.shift(Math.max(0, dy - slop));
                    if (d.filesPressed && !onFiles(d, x)) {
                        d.filesPressed = false;
                        d.pullable = false;
                        d.layer.invalidate();
                        return true;
                    }
                    if (d.pulling || d.filesPressed) return true;
                    break;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    if (!d.pullable) break;
                    d.pullable = false;
                    boolean up = e.getActionMasked() == MotionEvent.ACTION_UP;
                    if (d.pulling) {
                        d.pulling = false;
                        d.pull.addMovement(e);
                        d.pull.computeCurrentVelocity(1000);
                        d.velocity = Math.max(-3000, Math.min(3000, d.pull.getYVelocity()));
                        if (up && (d.velocity > FLING || d.velocity > -FLING && d.shift() > HIDE_AT * travel(c))) {
                            stash.invoke(d.stasher, true);
                            if (d.slide == null) d.slide(true).start();
                        } else {
                            d.slide(false).start();
                        }
                        return true;
                    }
                    if (d.filesPressed) {
                        d.filesPressed = false;
                        d.layer.invalidate();
                        if (up) toggle(d, keep);
                        return true;
                    }
                    break;
                }
                default:
            }
            return chain.proceed();
        });
        // A touch on the panel is "outside" for the dock, which would hide both.
        Field activity = Refl.field(stashByTouch, "activity");
        module.hook(Refl.method(stashByTouch, "onControllerInterceptTouchEvent", MotionEvent.class))
                .setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object c = activity.get(chain.getThisObject());
            if (((MotionEvent) chain.getArg(0)).getActionMasked() == MotionEvent.ACTION_OUTSIDE && floats(c)
                    && dock(c).panel != null) return false; // the panel gets it too and decides
            return chain.proceed();
        });
    }

    private boolean onDock(Dock d, float x, float y) throws ReflectiveOperationException {
        Rect b = (Rect) iconBounds.get(d.icons);
        float left = d.icons.getLeft(), top = d.icons.getTop() + d.icons.getTranslationY();
        return x >= b.left + left && x < b.right + left && y >= b.top + top && y < b.bottom + top;
    }

    private boolean onFiles(Dock d, float x) {
        return d.filesX >= 0 && Math.abs(x - d.icons.getLeft() - d.filesX) < d.filesSize * 0.6f;
    }

    private void toggle(Dock d, Method keep) throws ReflectiveOperationException {
        if (d.panel != null) {
            d.panel.close();
            return;
        }
        int[] at = new int[2];
        d.layer.getLocationOnScreen(at);
        Rect b = (Rect) iconBounds.get(d.icons);
        int top = at[1] + d.icons.getTop() + b.top;
        FilesPanel panel = new FilesPanel((Context) d.context, at[0] + d.icons.getLeft() + d.filesX, top, new FilesPanel.Host() {
            @Override
            public boolean onDock(float x, float y) {
                if (y < top || x < at[0] + b.left || x > at[0] + b.right) return false;
                if (!onFiles(d, x - at[0]) && d.panel != null) d.panel.close(); // another icon
                return true;
            }

            @Override
            public void closed() {
                d.panel = null;
                quietly(() -> keep.invoke(d.context, KEEP_UP, false));
            }

            @Override
            public void hideDock() {
                FilesPanel p = d.panel;
                if (p != null) p.close();
                quietly(() -> stash.invoke(d.stasher, true));
            }
        });
        d.panel = panel;
        keep.invoke(d.context, KEEP_UP, true);
        try {
            panel.open();
        } catch (RuntimeException e) {
            d.panel = null;
            keep.invoke(d.context, KEEP_UP, false);
            module.log(Log.WARN, Hook.TAG, "recent files", e);
        }
    }
}
