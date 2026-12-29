package com.trydent.launchertweaks;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.TextView;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

import io.github.libxposed.api.XposedInterface.ExceptionMode;

/**
 * The Moto launcher's "No label" home setting gives every icon a text scale of 0, in the drawer too. This module
 * gives the drawer's icons, folder names and folder contents their text back; the home screen stays as Moto draws
 * it. With labels turned on nothing changes. Row heights already include the text, so no layout is touched.
 */
final class DrawerLabels {
    private final Hook module;
    /** Folder icons bound by the drawer. Main thread only. */
    private final Set<Object> drawerFolders = Collections.newSetFromMap(new WeakHashMap<>());

    DrawerLabels(Hook module) {
        this.module = module;
    }

    void install(ClassLoader cl) throws ReflectiveOperationException {
        icons(cl);
        folders(cl);
    }

    private void icons(ClassLoader cl) throws ReflectiveOperationException {
        Class<?> icon = cl.loadClass("com.android.launcher3.BubbleTextView");
        Constructor<?> ctor = icon.getDeclaredConstructor(Context.class, AttributeSet.class, int.class);
        Method display = icon.getMethod("getIconDisplay");
        module.hook(ctor).setExceptionMode(ExceptionMode.PROTECTIVE).intercept(chain -> {
            Object result = chain.proceed();
            TextView v = (TextView) chain.getThisObject();
            if (v.getTextScaleX() == 0f) {
                int d = (Integer) display.invoke(v);
                // 1 = drawer, 8 = drawer suggestions, 9 = drawer search
                if (d == 1 || d == 8 || d == 9) v.setTextScaleX(1f);
            }
            return result;
        });
    }

    private void folders(ClassLoader cl) throws ReflectiveOperationException {
        Class<?> folderIcon = cl.loadClass("com.android.launcher3.folder.FolderIcon");
        Class<?> pages = cl.loadClass("com.android.launcher3.folder.FolderPagedView");
        Class<?> bubble = cl.loadClass("com.android.launcher3.BubbleTextView");
        Method folderName = folderIcon.getMethod("getFolderName");
        Field folder = field(pages, "mFolder");
        Field iconOfFolder = field(cl.loadClass("com.android.launcher3.folder.Folder"), "mFolderIcon");
        Class<?> state = cl.loadClass("com.android.launcher3.LauncherAppState");
        Method getState = state.getMethod("getInstance", Context.class);
        Method getManager = state.getMethod("getAppLabelManager");
        Method isNoLabel = getManager.getReturnType().getMethod("isNoLabel");

        module.hook(only(folderIcon, "bindAllAppsFolderIcon")).setExceptionMode(ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    Object icon = chain.getArg(0);
                    drawerFolders.add(icon); // before the folder inside is filled
                    Object result = chain.proceed();
                    ((TextView) folderName.invoke(icon)).setTextScaleX(1f);
                    return result;
                });
        // Home and drawer folders share recycled icons, so the scale is set both ways.
        module.hook(only(pages, "createNewView")).setExceptionMode(ExceptionMode.PROTECTIVE)
                .intercept(chain -> {
                    Object v = chain.proceed();
                    if (bubble.isInstance(v)) {
                        boolean drawer = drawerFolders.contains(iconOfFolder.get(folder.get(chain.getThisObject())));
                        Object labels = getManager.invoke(getState.invoke(null, ((View) v).getContext()));
                        ((TextView) v).setTextScaleX(!drawer && (Boolean) isNoLabel.invoke(labels) ? 0f : 1f);
                    }
                    return v;
                });
    }

    private static Field field(Class<?> c, String name) throws NoSuchFieldException {
        Field f = c.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static Method only(Class<?> c, String name) throws NoSuchMethodException {
        for (Method m : c.getDeclaredMethods()) {
            if (m.getName().equals(name) && !m.isSynthetic()) {
                m.setAccessible(true);
                return m;
            }
        }
        throw new NoSuchMethodException(c.getName() + "." + name);
    }
}
