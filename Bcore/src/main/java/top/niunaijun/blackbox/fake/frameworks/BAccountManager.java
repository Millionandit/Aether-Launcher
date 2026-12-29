package top.niunaijun.blackbox.fake.frameworks;

import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.AuthenticatorDescription;
import android.accounts.IAccountManagerResponse;
import android.os.Bundle;
import android.os.RemoteException;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import top.niunaijun.blackbox.app.BActivityThread;
import top.niunaijun.blackbox.core.system.ServiceManager;
import top.niunaijun.blackbox.core.system.accounts.IBAccountManagerService;

/**
 * Created by BlackBox on 2022/3/3.
 */
public class BAccountManager extends BlackManager<IBAccountManagerService> {
    private static final BAccountManager sBAccountManager = new BAccountManager();

    public static BAccountManager get() {
        return sBAccountManager;
    }

    @Override
    protected String getServiceName() {
        return ServiceManager.ACCOUNT_MANAGER;
    }

    private void respondError(IAccountManagerResponse response, String msg) {
        if (response == null) return;
        try {
            response.onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION, msg != null ? msg : "remote");
        } catch (Throwable ignored) {
        }
    }

    private void respondBundle(IAccountManagerResponse response, Bundle bundle) {
        if (response == null) return;
        try {
            response.onResult(bundle != null ? bundle : new Bundle());
        } catch (Throwable ignored) {
        }
    }

    public String getPassword(Account account) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return null;
            return s.getPassword(account, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return null;
    }


    public String getUserData(Account account, String key) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return null;
            return s.getUserData(account, key, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return null;
    }

    public AuthenticatorDescription[] getAuthenticatorTypes() {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return new AuthenticatorDescription[0];
            AuthenticatorDescription[] r = s.getAuthenticatorTypes(BActivityThread.getUserId());
            return r != null ? r : new AuthenticatorDescription[0];
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return new AuthenticatorDescription[0];
    }

    public Account[] getAccountsForPackage(String packageName, int uid) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return new Account[0];
            Account[] r = s.getAccountsForPackage(packageName, uid, BActivityThread.getUserId());
            return r != null ? r : new Account[0];
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return new Account[0];
    }

    public Account[] getAccountsByTypeForPackage(String type, String packageName) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return new Account[0];
            Account[] r = s.getAccountsByTypeForPackage(type, packageName, BActivityThread.getUserId());
            return r != null ? r : new Account[0];
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return new Account[0];
    }

    public Account[] getAccountsAsUser(String type) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return new Account[0];
            Account[] r = s.getAccountsAsUser(type, BActivityThread.getUserId());
            return r != null ? r : new Account[0];
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return new Account[0];
    }

    public void getAccountByTypeAndFeatures(IAccountManagerResponse response, String accountType,
                                            String[] features) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) {
                respondError(response, "no account service");
                return;
            }
            s.getAccountByTypeAndFeatures(response, accountType, features, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
            respondError(response, String.valueOf(e));
        }
    }
    
    public void getAccountsByFeatures(IAccountManagerResponse response, String accountType,
                               String[] features) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) {
                respondError(response, "no account service");
                return;
            }
            s.getAccountsByFeatures(response, accountType, features, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
            respondError(response, String.valueOf(e));
        }
    }

    public boolean addAccountExplicitly(Account account, String password, Bundle extras) {
        try {
            return getService().addAccountExplicitly(account, password, extras, BActivityThread.getUserId());
        } catch (RemoteException e) {
            e.printStackTrace();
        }
        return false;
    }

    public void removeAccountAsUser(IAccountManagerResponse response, Account account,
                             boolean expectActivityLaunch) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) {
                respondError(response, "no account service");
                return;
            }
            s.removeAccountAsUser(response, account, expectActivityLaunch, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
            respondError(response, String.valueOf(e));
        }
    }

    public boolean removeAccountExplicitly(Account account) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return false;
            return s.removeAccountExplicitly(account, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return false;
    }

    public void copyAccountToUser(IAccountManagerResponse response, Account account,
                           int userFrom, int userTo) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) {
                respondError(response, "no account service");
                return;
            }
            s.copyAccountToUser(response, account, userFrom, userTo);
        } catch (Throwable e) {
            e.printStackTrace();
            respondError(response, String.valueOf(e));
        }
    }

    public void invalidateAuthToken(String accountType, String authToken) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return;
            s.invalidateAuthToken(accountType, authToken, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public String peekAuthToken(Account account, String authTokenType) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return null;
            return s.peekAuthToken(account, authTokenType, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return null;
    }

    public void setAuthToken(Account account, String authTokenType, String authToken) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return;
            s.setAuthToken(account, authTokenType, authToken, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }


    public void setPassword(Account account, String password) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return;
            s.setPassword(account, password, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public void clearPassword(Account account) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return;
            s.clearPassword(account, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public void setUserData(Account account, String key, String value) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return;
            s.setUserData(account, key, value, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public void updateAppPermission(Account account, String authTokenType, int uid, boolean value) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return;
            s.updateAppPermission(account, authTokenType, uid, value);
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public void getAuthToken(IAccountManagerResponse response, Account account,
                      String authTokenType, boolean notifyOnAuthFailure, boolean expectActivityLaunch,
                      Bundle options) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) { respondError(response, "no account service"); return; }
            s.getAuthToken(response, account, authTokenType, notifyOnAuthFailure, expectActivityLaunch, options, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
            respondError(response, String.valueOf(e));
        }
    }

    public void addAccount(IAccountManagerResponse response, String accountType,
                    String authTokenType, String[] requiredFeatures, boolean expectActivityLaunch,
                    Bundle options) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) { respondError(response, "no account service"); return; }
            s.addAccount(response, accountType, authTokenType, requiredFeatures, expectActivityLaunch, options, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
            respondError(response, String.valueOf(e));
        }
    }

    public void addAccountAsUser(IAccountManagerResponse response, String accountType,
                          String authTokenType, String[] requiredFeatures, boolean expectActivityLaunch,
                          Bundle options) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) { respondError(response, "no account service"); return; }
            s.addAccountAsUser(response, accountType, authTokenType, requiredFeatures, expectActivityLaunch, options, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
            respondError(response, String.valueOf(e));
        }
    }

    public void updateCredentials(IAccountManagerResponse response, Account account,
                           String authTokenType, boolean expectActivityLaunch, Bundle options) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) { respondError(response, "no account service"); return; }
            s.updateCredentials(response, account, authTokenType, expectActivityLaunch, options, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
            respondError(response, String.valueOf(e));
        }
    }

    public void editProperties(IAccountManagerResponse response, String accountType,
                        boolean expectActivityLaunch) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) { respondError(response, "no account service"); return; }
            s.editProperties(response, accountType, expectActivityLaunch, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
            respondError(response, String.valueOf(e));
        }
    }

    public void confirmCredentialsAsUser(IAccountManagerResponse response, Account account,
                                  Bundle options, boolean expectActivityLaunch) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) { respondError(response, "no account service"); return; }
            s.confirmCredentialsAsUser(response, account, options, expectActivityLaunch, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
            respondError(response, String.valueOf(e));
        }
    }

    public boolean accountAuthenticated(Account account) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return false;
            return s.accountAuthenticated(account, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return false;
    }

    public void getAuthTokenLabel(IAccountManagerResponse response, String accountType,
                           String authTokenType) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) { respondError(response, "no account service"); return; }
            s.getAuthTokenLabel(response, accountType, authTokenType, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
            respondError(response, String.valueOf(e));
        }
    }

    /* Returns Map<String, Integer> from package name to visibility with all values stored for given account */
    public Map getPackagesAndVisibilityForAccount(Account account) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) {
                Map<String, Integer> def = new HashMap<>();
                def.put(AccountManager.PACKAGE_NAME_KEY_LEGACY_VISIBLE, AccountManager.VISIBILITY_VISIBLE);
                return def;
            }
            Map r = s.getPackagesAndVisibilityForAccount(account, BActivityThread.getUserId());
            if (r == null) r = new HashMap();
            if (r.isEmpty()) r.put(AccountManager.PACKAGE_NAME_KEY_LEGACY_VISIBLE, AccountManager.VISIBILITY_VISIBLE);
            return r;
        } catch (Throwable e) {
            e.printStackTrace();
        }
        Map<String, Integer> def = new HashMap<>();
        def.put(AccountManager.PACKAGE_NAME_KEY_LEGACY_VISIBLE, AccountManager.VISIBILITY_VISIBLE);
        return def;
    }

    public boolean addAccountExplicitlyWithVisibility(Account account, String password, Bundle extras,
                                               Map visibility) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return false;
            return s.addAccountExplicitlyWithVisibility(account, password, extras, visibility, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return false;
    }

    public boolean setAccountVisibility(Account account, String packageName, int newVisibility) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return false;
            return s.setAccountVisibility(account, packageName, newVisibility, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return false;
    }

    public int getAccountVisibility(Account account, String packageName) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return AccountManager.VISIBILITY_VISIBLE;
            int v = s.getAccountVisibility(account, packageName, BActivityThread.getUserId());
            return v == AccountManager.VISIBILITY_UNDEFINED ? AccountManager.VISIBILITY_VISIBLE : v;
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return AccountManager.VISIBILITY_VISIBLE;
    }

    /* Type may be null returns Map <Account, Integer>*/
    public Map getAccountsAndVisibilityForPackage(String packageName, String accountType) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return new HashMap();
            Map r = s.getAccountsAndVisibilityForPackage(packageName, accountType, BActivityThread.getUserId());
            return r != null ? r : new HashMap();
        } catch (Throwable e) {
            e.printStackTrace();
        }
        return new HashMap();
    }

    public void registerAccountListener(String[] accountTypes, String opPackageName) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return;
            s.registerAccountListener(accountTypes, opPackageName, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }

    public void unregisterAccountListener(String[] accountTypes, String opPackageName) {
        try {
            IBAccountManagerService s = getService();
            if (s == null) return;
            s.unregisterAccountListener(accountTypes, opPackageName, BActivityThread.getUserId());
        } catch (Throwable e) {
            e.printStackTrace();
        }
    }
}
