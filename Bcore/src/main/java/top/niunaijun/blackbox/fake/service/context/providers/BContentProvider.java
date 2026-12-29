package top.niunaijun.blackbox.fake.service.context.providers;

import android.os.IInterface;

/**
 * Created by Milk on 4/8/21.
 * *    
 * (`    
 *     
 *    
 *    Bug
 */
public interface BContentProvider {
    IInterface wrapper(final IInterface contentProviderProxy, final String appPkg);
}
