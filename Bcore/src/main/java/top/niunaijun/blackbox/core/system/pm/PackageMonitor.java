package top.niunaijun.blackbox.core.system.pm;

/**
 * Created by Milk on 5/2/21.
 * *    
 * (`    
 *     
 *    
 *    Bug
 */
public interface PackageMonitor {
    void onPackageUninstalled(String packageName, boolean isRemove, int userId);

    void onPackageInstalled(String packageName, int userId);
}
