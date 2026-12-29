package com.trydent.launchertweaks;

import android.app.Activity;
import android.content.Context;
import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface.ExceptionMode;

/**
 * Hides the status bar clock while the home screen itself is in front, using Android's own "disable clock" flag
 * (the launcher holds STATUS_BAR). The flag stays on while the notification shade or quick settings cover the home
 * screen: dropping it there makes the clock pop in for a moment when they close. {@link ShadeClock} keeps the shade's
 * own clock out of it. System UI clears the flag by itself if the launcher dies.
 */
final class HomeClock {
    private static final int DISABLE_NONE = 0;
    private static final int DISABLE_CLOCK = 0x00800000;

    private final Hook module;
    private Method disable;
    private Method getStateManager;
    private Method getState;
    /** Read on first use: at install time it would start the launcher's state classes too early. */
    private Field normal;
    /** The flag belongs to this one manager object; another one could not clear it. */
    private Object statusBar;
    private Activity resumed;
    private boolean hidden;
    /** The Google page left of the home screen covers more than half of it. */
    private boolean googlePage;

    HomeClock(Hook module) {
        this.module = module;
    }

    void install(ClassLoader cl) throws ReflectiveOperationException {
        Class<?> launcher = cl.loadClass("com.android.launcher3.Launcher");
        Class<?> base = cl.loadClass("com.android.launcher3.BaseActivity");
        Class<?> stateful = cl.loadClass("com.android.launcher3.statemanager.StatefulActivity");
        Class<?> state = cl.loadClass("com.android.launcher3.statemanager.BaseState");
        normal = cl.loadClass("com.android.launcher3.LauncherState").getField("NORMAL");
        getStateManager = launcher.getMethod("getStateManager");
        getState = cl.loadClass("com.android.launcher3.statemanager.StateManager").getMethod("getState");
        disable = Class.forName("android.app.StatusBarManager").getMethod("disable", int.class);

        after(launcher, base.getDeclaredMethod("onResume"), a -> resumed = a);
        after(launcher, base.getDeclaredMethod("onPause"), a -> {
            if (resumed == a) resumed = null;
        });
        after(launcher, stateful.getDeclaredMethod("onStateSetStart", state), a -> { });
        after(launcher, stateful.getDeclaredMethod("onStateSetEnd", state), a -> { });

        Method scroll = cl.loadClass("com.android.launcher3.Workspace")
                .getDeclaredMethod("onOverlayScrollChanged", float.class, int.class);
        module.hook(scroll).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            googlePage = (Float) chain.getArg(0) > 0.5f;
            update();
            return result;
        });
    }

    private interface Step {
        void run(Activity a);
    }

    private void after(Class<?> launcher, Method m, Step step) {
        m.setAccessible(true);
        module.hook(m).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            if (launcher.isInstance(chain.getThisObject())) {
                step.run((Activity) chain.getThisObject());
                update();
            }
            return result;
        });
    }

    private void update() {
        try {
            Activity a = resumed;
            boolean hide = a != null && !googlePage
                    && getState.invoke(getStateManager.invoke(a)) == normal.get(null);
            if (hide == hidden) return;
            if (statusBar == null) statusBar = a.getApplicationContext().getSystemService(Context.STATUS_BAR_SERVICE);
            disable.invoke(statusBar, hide ? DISABLE_CLOCK : DISABLE_NONE);
            hidden = hide;
        } catch (ReflectiveOperationException e) {
            module.log(Log.WARN, Hook.TAG, "home clock", e);
        }
    }
}
