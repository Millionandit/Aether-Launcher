package com.aether.virtualcore;

import android.content.Context;
import java.io.File;
import java.util.List;
import top.niunaijun.blackbox.app.configuration.ClientConfiguration;
import top.niunaijun.blackbox.entity.pm.InstallResult;

public class BlackBoxCore {
    public static final int USER_ID = 0;
    private static final BlackBoxCore sInstance = new BlackBoxCore();

    public static BlackBoxCore get() {
        return sInstance;
    }

    public void doAttachBaseContext(Context context) {
        try {
            final Context appCtx = context.getApplicationContext() != null ? context.getApplicationContext() : context;
            top.niunaijun.blackbox.BlackBoxCore.get().doAttachBaseContext(appCtx, new ClientConfiguration() {
                @Override
                public String getHostPackageName() {
                    return appCtx.getPackageName();
                }

                @Override
                public boolean isHideRoot() {
                    return true;
                }

                @Override
                public boolean isHideXposed() {
                    return true;
                }

                @Override
                public boolean isEnableDaemonService() {
                    return false;
                }

                @Override
                public boolean isEnableLauncherActivity() {
                    // Avoid extra launcher splash hops; Aether manages UI.
                    return false;
                }

                @Override
                public boolean requestInstallPackage(File file, int userId) {
                    return true;
                }
            });
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }

    public void doCreate() {
        try {
            top.niunaijun.blackbox.BlackBoxCore.get().doCreate();
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }

    public void doCreate(Context context) {
        if (top.niunaijun.blackbox.BlackBoxCore.getContext() == null && context != null) {
            doAttachBaseContext(context);
        }
        doCreate();
    }

    public InstallResult installPackageAsUser(File apkFile, int userId) {
        try {
            return top.niunaijun.blackbox.BlackBoxCore.get().installPackageAsUser(apkFile, userId);
        } catch (Throwable t) {
            t.printStackTrace();
            InstallResult err = new InstallResult();
            err.success = false;
            err.msg = t.getMessage();
            return err;
        }
    }

    public InstallResult installSplitPackageAsUser(File baseApk, List<File> apks, int userId) {
        try {
            return top.niunaijun.blackbox.BlackBoxCore.get().installSplitPackageAsUser(baseApk, apks, userId);
        } catch (Throwable t) {
            t.printStackTrace();
            InstallResult err = new InstallResult();
            err.success = false;
            err.msg = t.getMessage();
            return err;
        }
    }

    public boolean isInstalled(String packageName, int userId) {
        try {
            return top.niunaijun.blackbox.BlackBoxCore.get().isInstalled(packageName, userId);
        } catch (Throwable t) {
            return false;
        }
    }

    public boolean launchApk(String packageName) {
        return launchApk(packageName, USER_ID);
    }

    public boolean launchApk(String packageName, int userId) {
        try {
            return top.niunaijun.blackbox.BlackBoxCore.get().launchApk(packageName, userId);
        } catch (Throwable t) {
            t.printStackTrace();
            return false;
        }
    }
}