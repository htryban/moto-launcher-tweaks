package com.trydent.launchertweaks;

import android.view.View;
import android.view.ViewParent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import io.github.libxposed.api.XposedInterface.ExceptionMode;

/**
 * System UI side of {@link HomeClock}. Every clock view obeys the "disable clock" flag, also the ones in the
 * notification shade, and clearing the flag makes all of them visible, even the old shade clock Moto keeps hidden
 * (a small black time above the big one). Here only clocks inside the status bar itself get to see the flag.
 *
 * While the shade is open System UI hides the status bar clock as INVISIBLE and frees its space only once the shade is
 * closed, so the notification icons came back beside an empty gap and then slid left. With the flag set, it is GONE.
 */
final class ShadeClock {
    private final Hook module;

    ShadeClock(Hook module) {
        this.module = module;
    }

    void install(ClassLoader cl) throws ReflectiveOperationException {
        Class<?> clock = cl.loadClass("com.android.systemui.statusbar.policy.Clock");
        Class<?> bar = cl.loadClass("com.android.systemui.statusbar.phone.PhoneStatusBarView");
        Method disable = clock.getDeclaredMethod("disable", int.class, int.class, int.class, boolean.class);
        module.hook(disable).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            for (ViewParent p = ((View) chain.getThisObject()).getParent(); p != null; p = p.getParent()) {
                if (bar.isInstance(p)) return chain.proceed();
            }
            return null;
        });

        Field allowed = clock.getDeclaredField("mClockVisibleByPolicy");
        allowed.setAccessible(true);
        module.hook(clock.getDeclaredMethod("setVisibility", int.class)).setExceptionMode(ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    if ((Integer) chain.getArg(0) == View.INVISIBLE && !allowed.getBoolean(chain.getThisObject())) {
                        return chain.proceed(new Object[] {View.GONE});
                    }
                    return chain.proceed();
                });
    }
}
