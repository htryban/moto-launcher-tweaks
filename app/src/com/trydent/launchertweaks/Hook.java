package com.trydent.launchertweaks;

import android.util.Log;

import io.github.libxposed.api.XposedModule;

/** LSPosed entry point (libxposed API 102). Scope: the Moto launcher and System UI. Log tag: LauncherTweaks. */
public class Hook extends XposedModule {
    static final String TAG = "LauncherTweaks";
    static final String LAUNCHER = "com.motorola.launcher3";
    static final String SYSTEM_UI = "com.android.systemui";

    private String process;
    private boolean installed;

    interface Part {
        void install(ClassLoader cl) throws ReflectiveOperationException;
    }

    @Override
    public void onModuleLoaded(ModuleLoadedParam param) {
        process = param.getProcessName();
    }

    @Override
    public void onPackageReady(PackageReadyParam param) {
        String name = param.getPackageName();
        if (installed || !name.equals(process)) return;
        ClassLoader cl = param.getClassLoader();
        if (LAUNCHER.equals(name)) {
            installed = true;
            part("drawer labels", new DrawerLabels(this)::install, cl);
            part("home clock", new HomeClock(this)::install, cl);
            part("select text", new SelectText(this)::install, cl);
            part("floating dock", new FloatingDock(this)::install, cl);
        } else if (SYSTEM_UI.equals(name)) {
            installed = true;
            part("shade clock", new ShadeClock(this)::install, cl);
        }
    }

    /** An update that breaks one part leaves the others working. */
    private void part(String name, Part part, ClassLoader cl) {
        try {
            part.install(cl);
            log(Log.INFO, TAG, name + ": hooks installed");
        } catch (Throwable t) {
            log(Log.WARN, TAG, name + ": install failed", t);
        }
    }
}
