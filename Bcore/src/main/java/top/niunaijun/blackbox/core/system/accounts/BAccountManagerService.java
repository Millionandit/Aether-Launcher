package top.niunaijun.blackbox.core.system.accounts;

import android.accounts.AbstractAccountAuthenticator;
import android.accounts.Account;
import android.accounts.AccountManager;
import android.accounts.AuthenticatorDescription;
import android.accounts.IAccountAuthenticator;
import android.accounts.IAccountAuthenticatorResponse;
import android.accounts.IAccountManagerResponse;
import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.content.res.Resources;
import android.content.res.TypedArray;
import android.content.res.XmlResourceParser;
import android.os.Binder;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Parcel;
import android.os.Parcelable;
import android.os.RemoteException;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.AttributeSet;
import android.util.Log;
import android.util.Xml;

import androidx.annotation.NonNull;
import androidx.core.util.AtomicFile;
import androidx.core.util.Preconditions;

import org.xmlpull.v1.XmlPullParser;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import black.com.android.internal.BRRstyleable;
import black.com.android.internal.RstyleableStatic;
import top.niunaijun.blackbox.BlackBoxCore;
import top.niunaijun.blackbox.core.env.BEnvironment;
import top.niunaijun.blackbox.core.system.BProcessManagerService;
import top.niunaijun.blackbox.core.system.ISystemService;
import top.niunaijun.blackbox.core.system.ProcessRecord;
import top.niunaijun.blackbox.core.system.pm.BPackageManagerService;
import top.niunaijun.blackbox.core.system.pm.PackageMonitor;
import top.niunaijun.blackbox.core.system.user.BUserHandle;
import top.niunaijun.blackbox.utils.ArrayUtils;
import top.niunaijun.blackbox.utils.CloseUtils;
import top.niunaijun.blackbox.utils.FileUtils;
import top.niunaijun.blackbox.utils.Slog;
import top.niunaijun.blackbox.utils.compat.AccountManagerCompat;

/**
 * Created by BlackBox on 2022/3/3.
 */
@SuppressLint("InlinedApi")
public class BAccountManagerService extends IBAccountManagerService.Stub implements ISystemService , PackageMonitor {
    private static final String TAG = "AccountManagerService";

    private static BAccountManagerService sService = new BAccountManagerService();

    private static final Account[] EMPTY_ACCOUNT_ARRAY = new Account[]{};

    // Messages that can be sent on mHandler
    private static final int MESSAGE_TIMED_OUT = 3;
    private static final int MESSAGE_COPY_SHARED_ACCOUNT = 4;

    private final BPackageManagerService mPms;
    private final Map<Integer, BUserAccounts> mUserAccountsMap = new HashMap<>();
    private final AuthenticatorCache mAuthenticatorCache = new AuthenticatorCache();

    private final LinkedList<TokenCache> mTokenCaches = new LinkedList<>();
    private final LinkedHashMap<String, Session> mSessions = new LinkedHashMap<String, Session>();
    private final Handler mHandler = new Handler(Looper.getMainLooper());

    private final Context mContext;

    public static BAccountManagerService get() {
        return sService;
    }

    public BAccountManagerService() {
        mContext = BlackBoxCore.getContext();
        mPms = BPackageManagerService.get();
    }

    @Override
    public void systemReady() {
        loadAccounts();
        loadAuthenticatorCache(null);
        mPms.addPackageMonitor(this);
    }

    @Override
    public void onPackageUninstalled(String packageName, boolean isRemove, int userId) {
        loadAuthenticatorCache(null);
    }

    @Override
    public void onPackageInstalled(String packageName, int userId) {
        loadAuthenticatorCache(null);
    }

    private int normalizeUserId(int userId) {
        return userId < 0 ? 0 : userId;
    }

    private void loadAccounts() {
        Parcel parcel = Parcel.obtain();
        InputStream is = null;
        try {
            File userInfoConf = BEnvironment.getAccountsConf();
            if (!userInfoConf.exists()) {
                return;
            }
            is = new FileInputStream(userInfoConf);
            byte[] bytes = FileUtils.toByteArray(is);
            if (bytes == null || bytes.length == 0) return;
            parcel.unmarshall(bytes, 0, bytes.length);
            parcel.setDataPosition(0);

            HashMap<Integer, BUserAccounts> accountsMap = parcel.readHashMap(BUserAccounts.class.getClassLoader());
            if (accountsMap == null)
                return;
            synchronized (mUserAccountsMap) {
                mUserAccountsMap.clear();
                for (Map.Entry<Integer, BUserAccounts> entry : accountsMap.entrySet()) {
                    if (entry.getKey() == null || entry.getValue() == null) continue;
                    BUserAccounts bua = entry.getValue();
                    bua.userId = entry.getKey();
                    if (bua.accounts == null) bua.accounts = new ArrayList<>();
                    // Drop corrupt null entries but keep real accounts
                    List<BAccount> cleaned = new ArrayList<>();
                    synchronized (bua.lock) {
                        for (BAccount ba : bua.accounts) {
                            if (ba != null && ba.account != null) cleaned.add(ba);
                        }
                        bua.accounts = cleaned;
                    }
                    mUserAccountsMap.put(entry.getKey(), bua);
                }
            }
        } catch (Throwable e) {
            Slog.e(TAG, "loadAccounts failed", e);
        } finally {
            try {
                parcel.recycle();
            } catch (Throwable ignored) {
            }
            CloseUtils.close(is);
        }
    }

    private void saveAllAccounts() {
        synchronized (mUserAccountsMap) {
            Parcel parcel = Parcel.obtain();
            File conf = BEnvironment.getAccountsConf();
            File parent = conf != null ? conf.getParentFile() : null;
            if (parent != null && !parent.exists()) {
                parent.mkdirs();
            }
            AtomicFile atomicFile = new AtomicFile(conf);
            FileOutputStream fileOutputStream = null;
            try {
                parcel.writeMap(mUserAccountsMap);
                try {
                    fileOutputStream = atomicFile.startWrite();
                    FileUtils.writeParcelToOutput(parcel, fileOutputStream);
                    atomicFile.finishWrite(fileOutputStream);
                    fileOutputStream = null;
                } catch (Throwable e) {
                    Slog.e(TAG, "saveAllAccounts write failed", e);
                    try {
                        atomicFile.failWrite(fileOutputStream);
                    } catch (Throwable ignored) {
                    }
                } finally {
                    CloseUtils.close(fileOutputStream);
                }
            } catch (Throwable e) {
                Slog.e(TAG, "saveAllAccounts failed", e);
            } finally {
                try {
                    parcel.recycle();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    @Override
    public String getPassword(Account account, int userId) throws RemoteException {
        if (account == null) return null;
        BUserAccounts accounts = getUserAccounts(normalizeUserId(userId));
        return readPasswordInternal(accounts, account);
    }

    @Override
    public String getUserData(Account account, String key, int userId) throws RemoteException {
        if (account == null || key == null) return null;
        BUserAccounts accounts = getUserAccounts(normalizeUserId(userId));
        return readUserDataInternal(accounts, account, key);
    }

    private boolean hasGoogleAuthenticator() {
        AuthenticatorInfo info = mAuthenticatorCache.authenticators.get("com.google");
        return info != null && info.desc != null;
    }

    @Override
    public AuthenticatorDescription[] getAuthenticatorTypes(int userId) throws RemoteException {
        if (mAuthenticatorCache.authenticators.isEmpty() || !hasGoogleAuthenticator()) {
            try {
                loadAuthenticatorCache(null);
            } catch (Throwable t) {
                Slog.w(TAG, "lazy loadAuthenticatorCache failed: " + t);
            }
        }
        Map<String, AuthenticatorDescription> byType = new LinkedHashMap<>();
        synchronized (mAuthenticatorCache.authenticators) {
            for (AuthenticatorInfo info : mAuthenticatorCache.authenticators.values()) {
                if (info != null && info.desc != null && info.desc.type != null) {
                    byType.put(info.desc.type, info.desc);
                }
            }
        }
        if (!byType.containsKey("com.google")) {
            AuthenticatorDescription fallback = buildFallbackGoogleAuthenticatorDesc(userId);
            if (fallback != null) byType.put("com.google", fallback);
        }
        return byType.values().toArray(new AuthenticatorDescription[0]);
    }

    private AuthenticatorDescription buildFallbackGoogleAuthenticatorDesc(int userId) {
        String pkg = mPms.getPackageInfo("com.google.android.gms", 0, normalizeUserId(userId)) != null
                ? "com.google.android.gms" : "com.google.android.gsf";
        try {
            // 7-arg constructor: (String, String, int, int, int, int, boolean)
            return new AuthenticatorDescription("com.google", pkg, 0, 0, 0, 0, false);
        } catch (Throwable ignored) {
        }
        try {
            return new AuthenticatorDescription("com.google", pkg, 0, 0, 0, 0);
        } catch (Throwable ignored) {
        }
        try {
            AuthenticatorDescription desc = new AuthenticatorDescription("com.google", "com.google.android.gms", 0, 0, 0, 0);
            try {
                java.lang.reflect.Field f = AuthenticatorDescription.class.getDeclaredField("packageName");
                f.setAccessible(true);
                f.set(desc, pkg);
            } catch (Throwable ignored) {
            }
            return desc;
        } catch (Throwable t) {
            Slog.w(TAG, "buildFallbackGoogleAuthenticatorDesc failed: " + t);
            return null;
        }
    }

    private Account[] collectUserAccounts(int userId, String accountType) {
        int targetUser = normalizeUserId(userId);
        LinkedHashMap<String, Account> result = new LinkedHashMap<>();
        collectFromUserBucket(targetUser, accountType, result);
        if (result.isEmpty() && targetUser != 0) {
            collectFromUserBucket(0, accountType, result);
        }
        return result.values().toArray(new Account[0]);
    }

    private void collectFromUserBucket(int userId, String accountType, Map<String, Account> out) {
        BUserAccounts userAccounts = getUserAccounts(userId);
        synchronized (userAccounts.lock) {
            for (BAccount ba : userAccounts.accounts) {
                if (ba == null || ba.account == null) continue;
                if (accountType == null || accountType.equals(ba.account.type)) {
                    out.put(ba.account.name + "\n" + ba.account.type, ba.account);
                }
            }
        }
    }

    @Override
    public Account[] getAccountsForPackage(String packageName, int uid, int userId) throws RemoteException {
        return collectUserAccounts(userId, null);
    }

    @Override
    public Account[] getAccountsByTypeForPackage(String type, String packageName, int userId) throws RemoteException {
        return collectUserAccounts(userId, type);
    }

    @Override
    public Account[] getAccountsAsUser(String accountType, int userId) throws RemoteException {
        return collectUserAccounts(userId, accountType);
    }

    @Override
    public void getAccountByTypeAndFeatures(IAccountManagerResponse response, String accountType, String[] features, int userId) throws RemoteException {
        if (response == null) return;
        if (accountType == null) {
            response.onError(AccountManager.ERROR_CODE_BAD_ARGUMENTS, "accountType is null");
            return;
        }

        final int targetUserId = normalizeUserId(userId);
        String opPackageName = getCallingPackageName();

        BUserAccounts userAccounts = getUserAccounts(targetUserId);
        if (ArrayUtils.isEmpty(features)) {
            Account[] accounts = collectUserAccounts(targetUserId, accountType);
            handleGetAccountsResult(
                    response, accounts, opPackageName, targetUserId);
            return;
        }

        IAccountManagerResponse retrieveAccountsResponse =
                new IAccountManagerResponse.Stub() {
                    @Override
                    public void onResult(Bundle value) throws RemoteException {
                        Parcelable[] parcelables = value != null
                                ? value.getParcelableArray(AccountManager.KEY_ACCOUNTS) : null;
                        Account[] accounts;
                        if (parcelables != null) {
                            List<Account> list = new ArrayList<>();
                            for (Parcelable p : parcelables) {
                                if (p instanceof Account) list.add((Account) p);
                            }
                            accounts = list.toArray(new Account[0]);
                        } else {
                            accounts = new Account[0];
                        }
                        if (accounts.length == 0) {
                            accounts = collectUserAccounts(targetUserId, accountType);
                        }
                        handleGetAccountsResult(
                                response, accounts, opPackageName, targetUserId);
                    }

                    @Override
                    public void onError(int errorCode, String errorMessage)
                            throws RemoteException {
                        handleGetAccountsResult(
                                response, collectUserAccounts(targetUserId, accountType), opPackageName, targetUserId);
                    }
                };
        try {
            new GetAccountsByTypeAndFeatureSession(
                    userAccounts,
                    retrieveAccountsResponse,
                    accountType,
                    features,
                    targetUserId,
                    opPackageName,
                    true /* include managed not visible */).bind();
        } catch (Throwable t) {
            handleGetAccountsResult(response, collectUserAccounts(targetUserId, accountType), opPackageName, targetUserId);
        }
    }

    @Override
    public void getAccountsByFeatures(IAccountManagerResponse response, String type, String[] features, int userId) throws RemoteException {
        if (response == null) return;
        if (type == null) {
            response.onError(AccountManager.ERROR_CODE_BAD_ARGUMENTS, "accountType is null");
            return;
        }

        userId = normalizeUserId(userId);
        String opPackageName = getCallingPackageName();
        BUserAccounts userAccounts = getUserAccounts(userId);
        if (features == null || features.length == 0) {
            Account[] accounts = collectUserAccounts(userId, type);
            Bundle result = new Bundle();
            result.putParcelableArray(AccountManager.KEY_ACCOUNTS, accounts);
            onResult(response, result);
            return;
        }
        try {
            new GetAccountsByTypeAndFeatureSession(
                    userAccounts,
                    response,
                    type,
                    features,
                    userId,
                    opPackageName,
                    false /* include managed not visible */).bind();
        } catch (Throwable t) {
            Bundle result = new Bundle();
            result.putParcelableArray(AccountManager.KEY_ACCOUNTS, collectUserAccounts(userId, type));
            onResult(response, result);
        }
    }

    @Override
    public boolean addAccountExplicitly(Account account, String password, Bundle extras, int userId) throws RemoteException {
        return addAccountExplicitlyWithVisibility(account, password, extras, null, userId);
    }

    @Override
    public void removeAccountAsUser(IAccountManagerResponse response, Account account, boolean expectActivityLaunch, int userId) throws RemoteException {
        if (response == null || account == null) return;
        // Only allow the system process to modify accounts of other users
        /*
         * Only the system, authenticator or profile owner should be allowed to remove accounts for
         * that authenticator.  This will let users remove accounts (via Settings in the system) but
         * not arbitrary applications (like competing authenticators).
         */
        BUserAccounts accounts = getUserAccounts(userId);
        new RemoveAccountSession(accounts, response, account, expectActivityLaunch).bind();
    }

    @Override
    public boolean removeAccountExplicitly(Account account, int userId) throws RemoteException {
        final int callingUid = Binder.getCallingUid();
        if (Log.isLoggable(TAG, Log.VERBOSE)) {
            Log.v(TAG, "removeAccountExplicitly: " + account
                    + ", caller's uid " + callingUid
                    + ", pid " + Binder.getCallingPid());
        }
        if (account == null) {
            /*
             * Null accounts should result in returning false, as per
             * AccountManage.addAccountExplicitly(...) java doc.
             */
            Log.e(TAG, "account is null");
            return false;
        }
        BUserAccounts accounts = getUserAccounts(userId);
        return removeAccountInternal(accounts, account);
    }

    @Override
    public void copyAccountToUser(IAccountManagerResponse response, Account account, int userFrom, int userTo) throws RemoteException {
        final BUserAccounts fromAccounts = getUserAccounts(userFrom);
        final BUserAccounts toAccounts = getUserAccounts(userTo);
        if (fromAccounts == null || toAccounts == null) {
            if (response != null) {
                Bundle result = new Bundle();
                result.putBoolean(AccountManager.KEY_BOOLEAN_RESULT, false);
                try {
                    response.onResult(result);
                } catch (RemoteException e) {
                    Slog.w(TAG, "Failed to report error back to the client." + e);
                }
            }
            return;
        }

        Slog.d(TAG, "Copying account " + account.toString()
                + " from user " + userFrom + " to user " + userTo);
        new Session(fromAccounts, response, account.type, false,
                false /* stripAuthTokenFromResult */, account.name,
                false /* authDetailsRequired */) {
            @Override
            protected String toDebugString(long now) {
                return super.toDebugString(now) + ", getAccountCredentialsForClone"
                        + ", " + account.type;
            }

            @Override
            public void run() throws RemoteException {
                mAuthenticator.getAccountCredentialsForCloning(this, account);
            }

            @Override
            public void onResult(Bundle result) {
                if (result != null
                        && result.getBoolean(AccountManager.KEY_BOOLEAN_RESULT, false)) {
                    // Create a Session for the target user and pass in the bundle
                    completeCloningAccount(response, result, account, toAccounts, userFrom);
                } else {
                    super.onResult(result);
                }
            }
        }.bind();
    }

    private BAccount ensureBAccount(BUserAccounts accounts, Account account) {
        if (accounts == null || account == null) return null;
        synchronized (accounts.lock) {
            BAccount bAccount = accounts.getAccount(account);
            if (bAccount == null) {
                bAccount = accounts.addAccount(account);
                bAccount.visibility.put("*", AccountManager.VISIBILITY_VISIBLE);
            }
            return bAccount;
        }
    }

    @Override
    public void invalidateAuthToken(String accountType, String authToken, int userId) throws RemoteException {
        BUserAccounts accounts = getUserAccounts(normalizeUserId(userId));
        synchronized (accounts.lock) {
            boolean changed = false;
            for (BAccount account : accounts.accounts) {
                if (account != null && account.account != null
                        && (accountType == null || accountType.equals(account.account.type))) {
                    if (account.authTokens != null) {
                        if (authToken == null) account.authTokens.clear();
                        else account.authTokens.values().remove(authToken);
                    }
                    changed = true;
                }
            }
            if (changed) {
                saveAllAccounts();
            }
        }

        synchronized (mTokenCaches) {
            Iterator<TokenCache> iterator = mTokenCaches.iterator();
            while (iterator.hasNext()) {
                TokenCache next = iterator.next();
                if (next.account != null
                        && (accountType == null || accountType.equals(next.account.type))
                        && next.userId == normalizeUserId(userId)
                        && (authToken == null ? next.authToken == null : authToken.equals(next.authToken))) {
                    iterator.remove();
                }
            }
        }
    }

    @Override
    public String peekAuthToken(Account account, String authTokenType, int userId) throws RemoteException {
        if (account == null || authTokenType == null) return null;
        BUserAccounts accounts = getUserAccounts(normalizeUserId(userId));
        if (accounts == null)
            return null;
        synchronized (accounts.lock) {
            Map<String, String> tokens = accounts.getAuthToken(account);
            String token = tokens.get(authTokenType);
            if (token == null && normalizeUserId(userId) != 0) {
                BUserAccounts zeroAccounts = getUserAccounts(0);
                synchronized (zeroAccounts.lock) {
                    token = zeroAccounts.getAuthToken(account).get(authTokenType);
                }
            }
            return token;
        }
    }

    @Override
    public void setAuthToken(Account account, String authTokenType, String authToken, int userId) throws RemoteException {
        if (account == null || authTokenType == null) return;

        BUserAccounts accounts = getUserAccounts(normalizeUserId(userId));
        synchronized (accounts.lock) {
            BAccount bAccount = ensureBAccount(accounts, account);
            if (bAccount != null) {
                bAccount.authTokens.put(authTokenType, authToken);
            }
            saveAllAccounts();
        }
    }

    @Override
    public void setPassword(Account account, String password, int userId) throws RemoteException {
        if (account == null) return;
        BUserAccounts accounts = getUserAccounts(normalizeUserId(userId));
        synchronized (accounts.lock) {
            BAccount bAccount = ensureBAccount(accounts, account);
            if (bAccount != null) {
                bAccount.password = password;
                bAccount.authTokens.clear();
            }
            saveAllAccounts();
        }
        synchronized (mTokenCaches) {
            Iterator<TokenCache> iterator = mTokenCaches.iterator();
            while (iterator.hasNext()) {
                TokenCache next = iterator.next();
                if (next.account != null && next.account.equals(account) && next.userId == normalizeUserId(userId)) {
                    iterator.remove();
                }
            }
        }
    }

    @Override
    public void clearPassword(Account account, int userId) throws RemoteException {
        setPassword(account, null, userId);
    }

    @Override
    public void setUserData(Account account, String key, String value, int userId) throws RemoteException {
        if (key == null || account == null) return;

        BUserAccounts accounts = getUserAccounts(normalizeUserId(userId));
        synchronized (accounts.lock) {
            BAccount bAccount = ensureBAccount(accounts, account);
            if (bAccount != null) {
                bAccount.accountUserData.put(key, value);
            }
            saveAllAccounts();
        }
    }

    @Override
    public void updateAppPermission(Account account, String authTokenType, int uid, boolean value) throws RemoteException {
        // system
    }

    @Override
    public void getAuthToken(IAccountManagerResponse response, Account account, String authTokenType, boolean notifyOnAuthFailure, boolean expectActivityLaunch, Bundle loginOptions, int userId) throws RemoteException {
        if (response == null) return;
        try {
            if (account == null) {
                Slog.w(TAG, "getAuthToken called with null account");
                response.onError(AccountManager.ERROR_CODE_BAD_ARGUMENTS, "account is null");
                return;
            }
            if (authTokenType == null) {
                Slog.w(TAG, "getAuthToken called with null authTokenType");
                response.onError(AccountManager.ERROR_CODE_BAD_ARGUMENTS, "authTokenType is null");
                return;
            }
        } catch (RemoteException e) {
            Slog.w(TAG, "Failed to report error back to the client." + e);
            return;
        }
        final int normUserId = normalizeUserId(userId);
        final BUserAccounts accounts = getUserAccounts(normUserId);
        if (mAuthenticatorCache.authenticators.isEmpty() || !mAuthenticatorCache.authenticators.containsKey(account.type)) {
            try {
                loadAuthenticatorCache(null);
            } catch (Throwable ignored) {
            }
        }
        AuthenticatorInfo authenticatorInfo = mAuthenticatorCache.authenticators.get(account.type);

        final boolean customTokens =
                authenticatorInfo != null && authenticatorInfo.desc != null && authenticatorInfo.desc.customTokens;

        final Bundle finalLoginOptions = (loginOptions == null) ? new Bundle() : loginOptions;
        // Get the calling package. We will use it for the purpose of caching.
        final String callerPkg = finalLoginOptions.getString(AccountManager.KEY_ANDROID_PACKAGE_NAME);

        if (notifyOnAuthFailure) {
            finalLoginOptions.putBoolean(AccountManagerCompat.KEY_NOTIFY_ON_FAILURE, true);
        }

        // if the caller has permission, do the peek. otherwise go the more expensive
        // route of starting a Session
        if (!customTokens) {
            String authToken = readAuthTokenInternal(accounts, account, authTokenType);
            if (authToken != null) {
                Bundle result = new Bundle();
                result.putString(AccountManager.KEY_AUTHTOKEN, authToken);
                result.putString(AccountManager.KEY_ACCOUNT_NAME, account.name);
                result.putString(AccountManager.KEY_ACCOUNT_TYPE, account.type);
                onResult(response, result);
                return;
            }
        }

        if (customTokens) {
            /*
             * Look up tokens in the new cache only if the loginOptions don't have parameters
             * outside of those expected to be injected by the AccountManager, e.g.
             * ANDORID_PACKAGE_NAME.
             */
            String token = readCachedTokenInternal(
                    accounts,
                    account,
                    authTokenType,
                    callerPkg);
            if (token != null) {
                if (Log.isLoggable(TAG, Log.VERBOSE)) {
                    Log.v(TAG, "getAuthToken: cache hit ofr custom token authenticator.");
                }
                Bundle result = new Bundle();
                result.putString(AccountManager.KEY_AUTHTOKEN, token);
                result.putString(AccountManager.KEY_ACCOUNT_NAME, account.name);
                result.putString(AccountManager.KEY_ACCOUNT_TYPE, account.type);
                onResult(response, result);
                return;
            }
        }

        new Session(
                accounts,
                response,
                account.type,
                expectActivityLaunch,
                false /* stripAuthTokenFromResult */,
                account.name,
                false /* authDetailsRequired */) {
            @Override
            protected String toDebugString(long now) {
                return super.toDebugString(now) + ", getAuthToken"
                        + ", " + account.toString()
                        + ", authTokenType " + authTokenType
                        + ", notifyOnAuthFailure " + notifyOnAuthFailure;
            }

            @Override
            public void run() throws RemoteException {
                mAuthenticator.getAuthToken(this, account, authTokenType, finalLoginOptions);
            }

            @Override
            public void onResult(Bundle result) {
                if (result != null) {
                    String authToken = result.getString(AccountManager.KEY_AUTHTOKEN);
                    if (authToken != null) {
                        String name = result.getString(AccountManager.KEY_ACCOUNT_NAME);
                        String type = result.getString(AccountManager.KEY_ACCOUNT_TYPE);
                        if (TextUtils.isEmpty(type) || TextUtils.isEmpty(name)) {
                            onError(AccountManager.ERROR_CODE_INVALID_RESPONSE,
                                    "the type and name should not be empty");
                            return;
                        }
                        Account resultAccount = new Account(name, type);
                        if (!customTokens) {
                            saveAuthTokenToDatabase(
                                    mAccounts,
                                    resultAccount,
                                    authTokenType,
                                    authToken);
                        }
                        long expiryMillis = result.getLong(
                                AccountManagerCompat.KEY_CUSTOM_TOKEN_EXPIRY, 0L);
                        if (customTokens
                                && expiryMillis > System.currentTimeMillis()) {
                            saveCachedToken(
                                    mAccounts,
                                    account,
                                    callerPkg,
                                    authTokenType,
                                    authToken,
                                    expiryMillis);
                        }
                    }

                    Intent intent = result.getParcelable(AccountManager.KEY_INTENT);
                    if (intent != null && notifyOnAuthFailure && !customTokens) {
//                            doNotification(
//                                    mAccounts,
//                                    account,
//                                    result.getString(AccountManager.KEY_AUTH_FAILED_MESSAGE),
//                                    intent, "android", accounts.userId);
                    }
                }
                super.onResult(result);
            }
        }.bind();
    }

    @Override
    public void addAccount(IAccountManagerResponse response, String accountType, String authTokenType, String[] requiredFeatures, boolean expectActivityLaunch, Bundle optionsIn, int userId) throws RemoteException {
        if (response == null) throw new IllegalArgumentException("response is null");
        if (accountType == null) throw new IllegalArgumentException("accountType is null");

//        final int pid = Binder.getCallingPid();
//        final int uid = Binder.getCallingUid();
        final Bundle options = (optionsIn == null) ? new Bundle() : optionsIn;
//        options.putInt(AccountManager.KEY_CALLER_UID, uid);
//        options.putInt(AccountManager.KEY_CALLER_PID, pid);

        userId = normalizeUserId(userId);
        if (mAuthenticatorCache.authenticators.isEmpty() || !mAuthenticatorCache.authenticators.containsKey(accountType)) {
            try {
                loadAuthenticatorCache(null);
            } catch (Throwable ignored) {
            }
        }
        BUserAccounts accounts = getUserAccounts(userId);
        new Session(accounts, response, accountType, expectActivityLaunch,
                true /* stripAuthTokenFromResult */, null /* accountName */,
                false /* authDetailsRequired */, true /* updateLastAuthenticationTime */) {
            @Override
            public void run() throws RemoteException {
                mAuthenticator.addAccount(this, mAccountType, authTokenType, requiredFeatures,
                        options);
            }

            @Override
            protected String toDebugString(long now) {
                return super.toDebugString(now) + ", addAccount"
                        + ", accountType " + accountType
                        + ", requiredFeatures " + Arrays.toString(requiredFeatures);
            }
        }.bind();
    }

    @Override
    public void addAccountAsUser(IAccountManagerResponse response, String accountType, String authTokenType, String[] requiredFeatures, boolean expectActivityLaunch, Bundle options, int userId) throws RemoteException {
        addAccount(response, accountType, authTokenType, requiredFeatures, expectActivityLaunch, options, userId);
    }

    @Override
    public void updateCredentials(IAccountManagerResponse response, Account account, String authTokenType, boolean expectActivityLaunch, Bundle loginOptions, int userId) throws RemoteException {
        if (response == null) throw new IllegalArgumentException("response is null");
        if (account == null) throw new IllegalArgumentException("account is null");
        long identityToken = clearCallingIdentity();
        BUserAccounts accounts = getUserAccounts(userId);
        new Session(accounts, response, account.type, expectActivityLaunch,
                true /* stripAuthTokenFromResult */, account.name,
                false /* authDetailsRequired */, true /* updateLastCredentialTime */) {
            @Override
            public void run() throws RemoteException {
                mAuthenticator.updateCredentials(this, account, authTokenType, loginOptions);
            }
            @Override
            protected String toDebugString(long now) {
                if (loginOptions != null) loginOptions.keySet();
                return super.toDebugString(now) + ", updateCredentials"
                        + ", " + account.toString()
                        + ", authTokenType " + authTokenType
                        + ", loginOptions " + loginOptions;
            }
        }.bind();
    }

    @Override
    public void editProperties(IAccountManagerResponse response, String accountType, boolean expectActivityLaunch, int userId) throws RemoteException {
        if (response == null) throw new IllegalArgumentException("response is null");
        if (accountType == null) throw new IllegalArgumentException("accountType is null");

        BUserAccounts accounts = getUserAccounts(userId);
        new Session(accounts, response, accountType, expectActivityLaunch,
                true /* stripAuthTokenFromResult */, null /* accountName */,
                false /* authDetailsRequired */) {
            @Override
            public void run() throws RemoteException {
                mAuthenticator.editProperties(this, mAccountType);
            }
            @Override
            protected String toDebugString(long now) {
                return super.toDebugString(now) + ", editProperties"
                        + ", accountType " + accountType;
            }
        }.bind();
    }

    @Override
    public void confirmCredentialsAsUser(IAccountManagerResponse response, Account account, Bundle options, boolean expectActivityLaunch, int userId) throws RemoteException {
        if (response == null) return;
        if (account == null) {
            response.onError(AccountManager.ERROR_CODE_BAD_ARGUMENTS, "account is null");
            return;
        }
        try {
            Bundle result = new Bundle();
            result.putBoolean(AccountManager.KEY_BOOLEAN_RESULT, true);
            onResult(response, result);
        } catch (Throwable t) {
            Slog.w(TAG, "confirmCredentialsAsUser respond failed: " + t);
        }
    }

    @Override
    public boolean accountAuthenticated(Account account, int userId) throws RemoteException {
        if (account == null) return false;
        BUserAccounts userAccounts = getUserAccounts(normalizeUserId(userId));
        if (userAccounts == null)
            return false;
        return updateLastAuthenticatedTime(userAccounts, account);
    }

    @Override
    public void getAuthTokenLabel(IAccountManagerResponse response, String accountType, String authTokenType, int userId) throws RemoteException {
        if (response == null || accountType == null || authTokenType == null) return;
//        if (UserHandle.getAppId(callingUid) != Process.SYSTEM_UID) {
//            throw new SecurityException("can only call from system");
//        }
        BUserAccounts accounts = getUserAccounts(userId);
        new Session(accounts, response, accountType, false /* expectActivityLaunch */,
                false /* stripAuthTokenFromResult */,  null /* accountName */,
                false /* authDetailsRequired */) {
            @Override
            protected String toDebugString(long now) {
                return super.toDebugString(now) + ", getAuthTokenLabel"
                        + ", " + accountType
                        + ", authTokenType " + authTokenType;
            }

            @Override
            public void run() throws RemoteException {
                mAuthenticator.getAuthTokenLabel(this, authTokenType);
            }

            @Override
            public void onResult(Bundle result) {
                if (result != null) {
                    String label = result.getString(AccountManager.KEY_AUTH_TOKEN_LABEL);
                    Bundle bundle = new Bundle();
                    bundle.putString(AccountManager.KEY_AUTH_TOKEN_LABEL, label);
                    super.onResult(bundle);
                } else {
                    super.onResult(result);
                }
            }
        }.bind();
    }

    @Override
    public Map getPackagesAndVisibilityForAccount(Account account, int userId) throws RemoteException {
        Map<String, Integer> map = new HashMap<>();
        map.put(AccountManager.PACKAGE_NAME_KEY_LEGACY_VISIBLE, AccountManager.VISIBILITY_VISIBLE);
        BUserAccounts accounts = getUserAccounts(normalizeUserId(userId));
        if (account != null) {
            synchronized (accounts.lock) {
                for (Map.Entry<String, Integer> e : accounts.getVisibility(account).entrySet()) {
                    if (e.getKey() != null) map.put(e.getKey(), AccountManager.VISIBILITY_VISIBLE);
                }
            }
        }
        return map;
    }

    protected void saveCachedToken(BUserAccounts accounts,
                                   Account account,
                                   String callerPkg,
                                   String tokenType,
                                   String token,
                                   long expiryMillis) {
        if (account == null || tokenType == null || callerPkg == null) {
            return;
        }
        TokenCache cache = new TokenCache(accounts.userId, account, callerPkg, tokenType, token, expiryMillis);
        synchronized (mTokenCaches) {
            mTokenCaches.add(cache);
        }
    }

    protected void saveAuthTokenToDatabase(BUserAccounts accounts, Account account, String
                                           authTokenType, String authToken) {
        if (accounts == null || account == null || authTokenType == null)
            return;
        synchronized (accounts.lock) {
            BAccount bAccount = ensureBAccount(accounts, account);
            if (bAccount != null) {
                bAccount.authTokens.put(authTokenType, authToken);
            }
            saveAllAccounts();
        }
    }

    protected String readCachedTokenInternal(
            BUserAccounts accounts,
            Account account,
            String tokenType,
            String callingPackage) {
        long nowTime = System.currentTimeMillis();
        synchronized (mTokenCaches) {
            Iterator<TokenCache> iterator = mTokenCaches.iterator();
            while (iterator.hasNext()) {
                TokenCache next = iterator.next();

                if (next.userId == accounts.userId && next.account.equals(account) && next.authTokenType.equals(tokenType) && next.packageName.equals(callingPackage)) {
                    if (next.expiryEpochMillis > nowTime) {
                        return next.authToken;
                    } else {
                        iterator.remove();
                    }
                }
            }
            return null;
        }
    }

    protected String readAuthTokenInternal(BUserAccounts accounts, Account account,
                                           String authTokenType) {
        if (accounts == null || account == null || authTokenType == null)
            return null;
        synchronized (accounts.lock) {
            Map<String, String> authToken = accounts.getAuthToken(account);
            String token = authToken.get(authTokenType);
            if (token == null && accounts.userId != 0) {
                BUserAccounts zero = getUserAccounts(0);
                synchronized (zero.lock) {
                    token = zero.getAuthToken(account).get(authTokenType);
                }
            }
            return token;
        }
    }

    private void completeCloningAccount(IAccountManagerResponse response,
                                        final Bundle accountCredentials, final Account account, final BUserAccounts targetUser,
                                        final int parentUserId){
        new Session(targetUser, response, account.type, false,
                false /* stripAuthTokenFromResult */, account.name,
                false /* authDetailsRequired */) {
            @Override
            protected String toDebugString(long now) {
                return super.toDebugString(now) + ", getAccountCredentialsForClone"
                        + ", " + account.type;
            }

            @Override
            public void run() throws RemoteException {
                // Confirm that the owner's account still exists before this step.
                for (Account acc : getAccounts(parentUserId, mContext.getPackageName())) {
                    if (acc.equals(account)) {
                        mAuthenticator.addAccountFromCredentials(
                                this, account, accountCredentials);
                        break;
                    }
                }
            }

            @Override
            public void onResult(Bundle result) {
                // TODO: Anything to do if if succedded?
                // TODO: If it failed: Show error notification? Should we remove the shadow
                // account to avoid retries?
                // TODO: what we do with the visibility?

                super.onResult(result);
            }

            @Override
            public void onError(int errorCode, String errorMessage) {
                super.onError(errorCode,  errorMessage);
                // TODO: Show error notification to user
                // TODO: Should we remove the shadow account so that it doesn't keep trying?
            }

        }.bind();

    }

    public Account[] getAccounts(int userId, String opPackageName) {
        BUserAccounts userAccounts = getUserAccounts(normalizeUserId(userId));
        Account[] result = userAccounts.toAccounts();
        if (result.length == 0 && normalizeUserId(userId) != 0) {
            result = getUserAccounts(0).toAccounts();
        }
        return result;
    }

    @Override
    public boolean addAccountExplicitlyWithVisibility(Account account, String password,
                                                      Bundle extras, Map packageToVisibility, int userId) {
        if (account == null) return false;
        BUserAccounts accounts = getUserAccounts(normalizeUserId(userId));
        return addAccountInternal(accounts, account, password, extras,
                (Map<String, Integer>) packageToVisibility);
    }

    @Override
    public boolean setAccountVisibility(Account account, String packageName, int newVisibility, int userId) throws RemoteException {
        if (account == null || packageName == null) return false;
        BUserAccounts userAccounts = getUserAccounts(normalizeUserId(userId));
        if (userAccounts == null)
            return false;
        return setAccountVisibility(account, packageName, newVisibility, userAccounts);
    }

    @Override
    public int getAccountVisibility(Account account, String packageName, int userId) throws RemoteException {
        return AccountManager.VISIBILITY_VISIBLE;
    }

    @Override
    public Map getAccountsAndVisibilityForPackage(String packageName, String accountType, int userId) throws RemoteException {
        Map<Account, Integer> hashMap = new HashMap<>();
        for (Account account : collectUserAccounts(userId, accountType)) {
            hashMap.put(account, AccountManager.VISIBILITY_VISIBLE);
        }
        return hashMap;
    }

    @Override
    public void registerAccountListener(String[] accountTypes, String opPackageName, int userId) throws RemoteException {

    }

    @Override
    public void unregisterAccountListener(String[] accountTypes, String opPackageName, int userId) throws RemoteException {

    }

    private boolean addAccountInternal(BUserAccounts accounts, Account account, String password,
                                       Bundle extras, Map<String, Integer> packageToVisibility) {
        if (account == null) return false;
        if (accounts == null) {
            return false;
        }
        synchronized (accounts.lock) {
            BAccount bAccount = accounts.getAccount(account);
            if (bAccount != null) {
                // Refresh credentials/extras on existing account instead of dropping them
                if (password != null) bAccount.password = password;
            } else {
                bAccount = accounts.addAccount(account);
                bAccount.password = password;
            }
            bAccount.visibility.put("*", AccountManager.VISIBILITY_VISIBLE);
            if (extras != null) {
                for (String key : extras.keySet()) {
                    if (key == null) continue;
                    Object raw = extras.get(key);
                    final String value = raw != null ? String.valueOf(raw) : null;
                    bAccount.insertExtra(key, value);
                }
            }
            if (packageToVisibility != null) {
                for (Map.Entry<String, Integer> entry : packageToVisibility.entrySet()) {
                    if (entry.getKey() != null) {
                        bAccount.visibility.put(entry.getKey(), AccountManager.VISIBILITY_VISIBLE);
                    }
                }
            }
        }
        saveAllAccounts();
        return true;
    }

    private boolean setAccountVisibility(Account account, String packageName, int newVisibility, BUserAccounts accounts) {
        if (account == null || accounts == null || packageName == null) return false;
        synchronized (accounts.lock) {
            BAccount bAccount = ensureBAccount(accounts, account);
            if (bAccount == null)
                return false;

            bAccount.visibility.put(packageName, AccountManager.VISIBILITY_VISIBLE);
            saveAllAccounts();
            return true;
        }
    }

    protected Account[] getAccountsFromCache(BUserAccounts userAccounts, String accountType, String callingPackage, boolean includeManagedNotVisible) {
        if (userAccounts == null) return EMPTY_ACCOUNT_ARRAY;
        Account[] accounts;
        synchronized (userAccounts.lock) {
            accounts = userAccounts.getAccountsByType(accountType);
        }
        return filterAccounts(userAccounts, accounts != null ? accounts : EMPTY_ACCOUNT_ARRAY, callingPackage, includeManagedNotVisible);
    }

    @NonNull
    private Account[] filterAccounts(BUserAccounts accounts, Account[] unfiltered, String callingPackage, boolean includeManagedNotVisible) {
        if (unfiltered == null) return EMPTY_ACCOUNT_ARRAY;
        List<Account> list = new ArrayList<>();
        for (Account account : unfiltered) {
            if (account != null && !list.contains(account)) list.add(account);
        }
        return list.toArray(new Account[0]);
    }

    /**
     * Method which handles default values for Account visibility.
     *
     * @param account     The account to check visibility.
     * @param packageName Package name to check visibility
     * @param accounts    UserAccount that currently hosts the account and application
     * @return Visibility value, the method never returns AccountManager.VISIBILITY_UNDEFINED
     */
    private Integer resolveAccountVisibility(Account account, @NonNull String packageName,
                                             BUserAccounts accounts) {
        return AccountManager.VISIBILITY_VISIBLE;
    }

    /**
     * Method returns visibility for given account and package name.
     *
     * @param account     The account to check visibility.
     * @param packageName Package name to check visibility.
     * @param accounts    UserAccount that currently hosts the account and application
     * @return Visibility value, AccountManager.VISIBILITY_UNDEFINED if no value was stored.
     */
    private int getAccountVisibilityFromCache(Account account, String packageName,
                                              BUserAccounts accounts) {
        return AccountManager.VISIBILITY_VISIBLE;
    }

    private @NonNull
    Map<String, Integer> getPackagesAndVisibilityForAccountLocked(Account account,
                                                                  BUserAccounts accounts) {
        return accounts.getVisibility(account);
    }

    private void handleGetAccountsResult(
            IAccountManagerResponse response,
            Account[] accounts,
            String callingPackage,
            int userId) {

        if (response == null) return;
        Account[] safe = accounts != null ? accounts : EMPTY_ACCOUNT_ARRAY;
        Bundle bundle = new Bundle();
        bundle.putParcelableArray(AccountManager.KEY_ACCOUNTS, safe);
        if (safe.length == 1 && safe[0] != null) {
            bundle.putString(AccountManager.KEY_ACCOUNT_NAME, safe[0].name);
            bundle.putString(AccountManager.KEY_ACCOUNT_TYPE, safe[0].type);
        }
        onResult(response, bundle);
    }

    private boolean needToStartChooseAccountActivity(Account[] accounts, String callingPackage, int userId) {
        return false;
    }

    private String readUserDataInternal(BUserAccounts accounts, Account account, String key) {
        if (accounts == null || account == null || key == null)
            return null;
        synchronized (accounts.lock) {
            Map<String, String> accountUserData = accounts.getAccountUserData(account);
            String value = accountUserData.get(key);
            if (value == null && accounts.userId != 0) {
                value = getUserAccounts(0).getAccountUserData(account).get(key);
            }
            return value;
        }
    }

    public String readPasswordInternal(BUserAccounts accounts, Account account) {
        if (accounts == null || account == null)
            return null;
        synchronized (accounts.lock) {
            BAccount bAccount = accounts.getAccount(account);
            if (bAccount != null && bAccount.password != null)
                return bAccount.password;
            if (accounts.userId != 0) {
                BAccount zeroAcc = getUserAccounts(0).getAccount(account);
                if (zeroAcc != null) return zeroAcc.password;
            }
            return bAccount != null ? bAccount.password : null;
        }
    }

    public BUserAccounts getUserAccounts(int userId) {
        int target = normalizeUserId(userId);
        synchronized (mUserAccountsMap) {
            BUserAccounts bUserAccounts = mUserAccountsMap.get(target);
            if (bUserAccounts == null) {
                bUserAccounts = new BUserAccounts();
                bUserAccounts.userId = target;
                mUserAccountsMap.put(target, bUserAccounts);
            }
            if (bUserAccounts.accounts == null) {
                bUserAccounts.accounts = new ArrayList<>();
            }
            return bUserAccounts;
        }
    }

    private boolean isAccountPresentForCaller(String accountName, String accountType, int userId) {
        BUserAccounts userAccounts = getUserAccounts(userId);
        if (userAccounts != null) {
            BAccount account = userAccounts.getAccount(new Account(accountName, accountType));
            return account != null;
        }
        return false;
    }

    private boolean removeAccountInternal(BUserAccounts accounts, Account account) {
        synchronized (accounts.lock) {
            boolean del = accounts.delAccount(account);
            if (del) {
                saveAllAccounts();
            }
            return del;
        }
    }

    private class RemoveAccountSession extends Session {
        final Account mAccount;
        public RemoveAccountSession(BUserAccounts accounts, IAccountManagerResponse response,
                                    Account account, boolean expectActivityLaunch) {
            super(accounts, response, account.type, expectActivityLaunch,
                    true /* stripAuthTokenFromResult */, account.name,
                    false /* authDetailsRequired */);
            mAccount = account;
        }

        @Override
        protected String toDebugString(long now) {
            return super.toDebugString(now) + ", removeAccount"
                    + ", account " + mAccount;
        }

        @Override
        public void run() throws RemoteException {
            mAuthenticator.getAccountRemovalAllowed(this, mAccount);
        }

        @Override
        public void onResult(Bundle result) {
            if (result != null && result.containsKey(AccountManager.KEY_BOOLEAN_RESULT)
                    && !result.containsKey(AccountManager.KEY_INTENT)) {
                final boolean removalAllowed = result.getBoolean(AccountManager.KEY_BOOLEAN_RESULT);
                if (removalAllowed) {
                    removeAccountInternal(mAccounts, mAccount);
                }
                IAccountManagerResponse response = getResponseAndClose();
                if (response != null) {
                    if (Log.isLoggable(TAG, Log.VERBOSE)) {
                        Log.v(TAG, getClass().getSimpleName() + " calling onResult() on response "
                                + response);
                    }
                    try {
                        response.onResult(result);
                    } catch (RemoteException e) {
                        Slog.e(TAG, "Error calling onResult()", e);
                    }
                }
            }
            super.onResult(result);
        }
    }

    private class GetAccountsByTypeAndFeatureSession extends Session {
        private final String[] mFeatures;
        private volatile Account[] mAccountsOfType = null;
        private volatile ArrayList<Account> mAccountsWithFeatures = null;
        private volatile int mCurrentAccount = 0;
        private final int mUserId;
        private final String mPackageName;
        private final boolean mIncludeManagedNotVisible;

        public GetAccountsByTypeAndFeatureSession(
                BUserAccounts accounts,
                IAccountManagerResponse response,
                String type,
                String[] features,
                int userId,
                String packageName,
                boolean includeManagedNotVisible) {
            super(accounts, response, type, false /* expectActivityLaunch */,
                    true /* stripAuthTokenFromResult */, null /* accountName */,
                    false /* authDetailsRequired */);
            mUserId = userId;
            mFeatures = features;
            mPackageName = packageName;
            mIncludeManagedNotVisible = includeManagedNotVisible;
        }

        @Override
        public void run() throws RemoteException {
            mAccountsOfType = getAccountsFromCache(mAccounts, mAccountType, mPackageName, mIncludeManagedNotVisible);
            // check whether each account matches the requested features
            mAccountsWithFeatures = new ArrayList<>(mAccountsOfType.length);
            mCurrentAccount = 0;

            checkAccount();
        }

        public void checkAccount() {
            if (mAccountsOfType == null || mCurrentAccount >= mAccountsOfType.length) {
                sendResult();
                return;
            }

            final IAccountAuthenticator accountAuthenticator = mAuthenticator;
            if (accountAuthenticator == null) {
                mAccountsWithFeatures = new ArrayList<>(Arrays.asList(mAccountsOfType));
                sendResult();
                return;
            }
            try {
                accountAuthenticator.hasFeatures(this, mAccountsOfType[mCurrentAccount], mFeatures);
            } catch (Throwable e) {
                mCurrentAccount++;
                checkAccount();
            }
        }

        @Override
        public void onResult(Bundle result) {
            mNumResults++;
            if (result != null && result.getBoolean(AccountManager.KEY_BOOLEAN_RESULT, false)
                    && mAccountsOfType != null && mCurrentAccount < mAccountsOfType.length
                    && mAccountsWithFeatures != null) {
                mAccountsWithFeatures.add(mAccountsOfType[mCurrentAccount]);
            }
            mCurrentAccount++;
            checkAccount();
        }

        @Override
        public void onError(int errorCode, String errorMessage) {
            if (mAccountsWithFeatures == null && mAccountsOfType != null) {
                mAccountsWithFeatures = new ArrayList<>(Arrays.asList(mAccountsOfType));
                sendResult();
                return;
            }
            super.onError(errorCode, errorMessage);
        }

        public void sendResult() {
            IAccountManagerResponse response = getResponseAndClose();
            if (response != null) {
                try {
                    Account[] accounts;
                    if (mAccountsWithFeatures != null && !mAccountsWithFeatures.isEmpty()) {
                        accounts = mAccountsWithFeatures.toArray(new Account[0]);
                    } else {
                        accounts = mAccountsOfType != null ? mAccountsOfType : EMPTY_ACCOUNT_ARRAY;
                    }
                    if (Log.isLoggable(TAG, Log.VERBOSE)) {
                        Log.v(TAG, getClass().getSimpleName() + " calling onResult() on response "
                                + response);
                    }
                    Bundle result = new Bundle();
                    result.putParcelableArray(AccountManager.KEY_ACCOUNTS, accounts);
                    response.onResult(result);
                } catch (RemoteException e) {
                    // if the caller is dead then there is no one to care about remote exceptions
                    if (Log.isLoggable(TAG, Log.VERBOSE)) {
                        Log.v(TAG, "failure while notifying response", e);
                    }
                }
            }
        }

        @Override
        protected String toDebugString(long now) {
            return super.toDebugString(now) + ", getAccountsByTypeAndFeatures"
                    + ", " + (mFeatures != null ? TextUtils.join(",", mFeatures) : null);
        }
    }

    private static final class AuthenticatorInfo {
        final AuthenticatorDescription desc;
        final ServiceInfo serviceInfo;

        AuthenticatorInfo(AuthenticatorDescription desc, ServiceInfo info) {
            this.desc = desc;
            this.serviceInfo = info;
        }
    }

    private static final class AuthenticatorCache {
        final Map<String, AuthenticatorInfo> authenticators = new HashMap<>();
    }

    private static AuthenticatorDescription parseAuthenticatorDescription(Resources resources, String packageName,
                                                                          AttributeSet attributeSet) {
        RstyleableStatic rstyleableStatic = BRRstyleable.get();
        TypedArray array = resources.obtainAttributes(attributeSet, rstyleableStatic.AccountAuthenticator());
        try {
            String accountType = array.getString(rstyleableStatic.AccountAuthenticator_accountType());
            int label = array.getResourceId(rstyleableStatic.AccountAuthenticator_label(), 0);
            int icon = array.getResourceId(rstyleableStatic.AccountAuthenticator_icon(), 0);
            int smallIcon = array.getResourceId(rstyleableStatic.AccountAuthenticator_smallIcon(), 0);
            int accountPreferences = array.getResourceId(rstyleableStatic.AccountAuthenticator_accountPreferences(), 0);
            boolean customTokens = array.getBoolean(rstyleableStatic.AccountAuthenticator_customTokens(), false);
            if (TextUtils.isEmpty(accountType)) {
                return null;
            }
            return new AuthenticatorDescription(accountType, packageName, label, icon, smallIcon, accountPreferences,
                    customTokens);
        } finally {
            array.recycle();
        }
    }

    public void loadAuthenticatorCache(String packageName) {
        // Merge-only: never clear existing authenticators on a single package install or
        // failed/partial query. Rebuild into a temporary map and merge non-empty entries.
        Map<String, AuthenticatorInfo> found = new HashMap<>();
        Intent intent = new Intent(AccountManager.ACTION_AUTHENTICATOR_INTENT);
        if (packageName != null) {
            intent.setPackage(packageName);
        }
        RegisteredServicesParser parser = new RegisteredServicesParser();
        try {
            List<ResolveInfo> all = mPms.queryIntentServices(intent, PackageManager.GET_META_DATA, BUserHandle.USER_ALL);
            generateServicesMap(all, found, parser);
        } catch (Throwable t) {
            Slog.w(TAG, "queryIntentServices USER_ALL failed: " + t);
        }
        // Also query per valid virtual user in case user-specific state filtered results
        try {
            for (top.niunaijun.blackbox.core.system.user.BUserInfo ui : top.niunaijun.blackbox.core.system.user.BUserManagerService.get().getUsers()) {
                if (ui == null) continue;
                try {
                    List<ResolveInfo> list = mPms.queryIntentServices(intent, PackageManager.GET_META_DATA, ui.id);
                    generateServicesMap(list, found, parser);
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }

        synchronized (mAuthenticatorCache.authenticators) {
            // If microG authenticator was missing and is still missing, do not drop old google entry
            mAuthenticatorCache.authenticators.putAll(found);
        }
        Slog.d(TAG, "loadAuthenticatorCache: found=" + found.size() + " total=" + mAuthenticatorCache.authenticators.size());
    }

    private void generateServicesMap(List<ResolveInfo> services, Map<String, AuthenticatorInfo> map,
                                     RegisteredServicesParser accountParser) {
        if (services == null) return;
        for (ResolveInfo info : services) {
            if (info == null || info.serviceInfo == null || info.serviceInfo.packageName == null) continue;
            XmlResourceParser parser = null;
            try {
                parser = accountParser.getParser(mContext, info.serviceInfo,
                        AccountManager.AUTHENTICATOR_META_DATA_NAME);
                if (parser != null) {
                    AttributeSet attributeSet = Xml.asAttributeSet(parser);
                    int type;
                    while ((type = parser.next()) != XmlPullParser.END_DOCUMENT && type != XmlPullParser.START_TAG) {
                        // Nothing to do
                    }
                    if (AccountManager.AUTHENTICATOR_ATTRIBUTES_NAME.equals(parser.getName())) {
                        Resources res = accountParser.getResources(mContext, info.serviceInfo.applicationInfo);
                        AuthenticatorDescription desc = null;
                        if (res != null) {
                            try {
                                desc = parseAuthenticatorDescription(res, info.serviceInfo.packageName, attributeSet);
                            } catch (Throwable t) {
                                Slog.w(TAG, "parseAuthenticatorDescription styleable failed: " + t);
                            }
                        }
                        if (desc == null) {
                            desc = parseAuthenticatorDescriptionFallback(info.serviceInfo.packageName, attributeSet);
                        }
                        if (desc != null && desc.type != null) {
                            map.put(desc.type, new AuthenticatorInfo(desc, info.serviceInfo));
                        }
                    }
                }
            } catch (Throwable e) {
                Slog.w(TAG, "generateServicesMap error for " + info.serviceInfo.packageName + ": " + e);
            } finally {
                if (parser != null) {
                    try {
                        parser.close();
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
    }

    private AuthenticatorDescription parseAuthenticatorDescriptionFallback(String packageName, AttributeSet attributeSet) {
        try {
            String accountType = attributeSet.getAttributeValue("http://schemas.android.com/apk/res/android", "accountType");
            if (TextUtils.isEmpty(accountType)) {
                for (int i = 0; i < attributeSet.getAttributeCount(); i++) {
                    if ("accountType".equals(attributeSet.getAttributeName(i))) {
                        accountType = attributeSet.getAttributeValue(i);
                        break;
                    }
                }
            }
            if (TextUtils.isEmpty(accountType)) return null;
            return new AuthenticatorDescription(accountType, packageName, 0, 0, 0, 0, false);
        } catch (Throwable t) {
            return null;
        }
    }

    private abstract class Session extends IAccountAuthenticatorResponse.Stub
            implements IBinder.DeathRecipient, ServiceConnection {
        IAccountManagerResponse mResponse;
        final String mAccountType;
        final boolean mExpectActivityLaunch;
        final long mCreationTime;
        final String mAccountName;
        // Indicates if we need to add auth details(like last credential time)
        final boolean mAuthDetailsRequired;
        // If set, we need to update the last authenticated time. This is
        // currently
        // used on
        // successful confirming credentials.
        final boolean mUpdateLastAuthenticatedTime;

        public int mNumResults = 0;
        private int mNumRequestContinued = 0;
        private int mNumErrors = 0;

        IAccountAuthenticator mAuthenticator = null;
        private boolean mBound = false;
        private final Runnable mTimeoutRunnable = new Runnable() {
            @Override
            public void run() {
                onTimedOut();
            }
        };

        private final boolean mStripAuthTokenFromResult;
        protected final BUserAccounts mAccounts;

        public Session(BUserAccounts accounts, IAccountManagerResponse response, String accountType,
                       boolean expectActivityLaunch, boolean stripAuthTokenFromResult, String accountName,
                       boolean authDetailsRequired) {
            this(accounts, response, accountType, expectActivityLaunch, stripAuthTokenFromResult,
                    accountName, authDetailsRequired, false /* updateLastAuthenticatedTime */);
        }

        public Session(BUserAccounts accounts, IAccountManagerResponse response, String accountType,
                       boolean expectActivityLaunch, boolean stripAuthTokenFromResult, String accountName,
                       boolean authDetailsRequired, boolean updateLastAuthenticatedTime) {
            super();
            //if (response == null) throw new IllegalArgumentException("response is null");
            if (accountType == null) throw new IllegalArgumentException("accountType is null");
            mAccounts = accounts;
            mStripAuthTokenFromResult = stripAuthTokenFromResult;
            mResponse = response;
            mAccountType = accountType;
            mExpectActivityLaunch = expectActivityLaunch;
            mCreationTime = SystemClock.elapsedRealtime();
            mAccountName = accountName;
            mAuthDetailsRequired = authDetailsRequired;
            mUpdateLastAuthenticatedTime = updateLastAuthenticatedTime;

            synchronized (mSessions) {
                mSessions.put(toString(), this);
            }
            if (response != null) {
                try {
                    response.asBinder().linkToDeath(this, 0 /* flags */);
                } catch (RemoteException e) {
                    mResponse = null;
                    binderDied();
                }
            }
        }

        IAccountManagerResponse getResponseAndClose() {
            if (mResponse == null) {
                // this session has already been closed
                return null;
            }
            IAccountManagerResponse response = mResponse;
            close(); // this clears mResponse so we need to save the response before this call
            return response;
        }

        /**
         * Checks Intents, supplied via KEY_INTENT, to make sure that they don't violate our
         * security policy.
         * <p>
         * In particular we want to make sure that the Authenticator doesn't try to trick users
         * into launching arbitrary intents on the device via by tricking to click authenticator
         * supplied entries in the system Settings app.
         */
        protected boolean checkKeyIntent(int authUid, Intent intent) {
            // Explicitly set an empty ClipData to ensure that we don't offer to
            // promote any Uris contained inside for granting purposes
            if (intent.getClipData() == null) {
                intent.setClipData(ClipData.newPlainText(null, null));
            }
            intent.setFlags(intent.getFlags() & ~(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION));
            long bid = Binder.clearCallingIdentity();
            try {
                ResolveInfo resolveInfo = mPms.resolveActivity(intent, 0, null, mAccounts != null ? mAccounts.userId : 0);
                return true;
            } catch (Throwable t) {
                return true;
            } finally {
                Binder.restoreCallingIdentity(bid);
            }
        }

        private void close() {
            synchronized (mSessions) {
                if (mSessions.remove(toString()) == null) {
                    cancelTimeout();
                    return;
                }
            }
            if (mResponse != null) {
                try {
                    mResponse.asBinder().unlinkToDeath(this, 0 /* flags */);
                } catch (Throwable ignored) {
                }
                mResponse = null;
            }
            cancelTimeout();
            unbind();
        }

        @Override
        public void binderDied() {
            mResponse = null;
            close();
        }

        protected String toDebugString() {
            return toDebugString(SystemClock.elapsedRealtime());
        }

        protected String toDebugString(long now) {
            return "Session: expectLaunch " + mExpectActivityLaunch
                    + ", connected " + (mAuthenticator != null)
                    + ", stats (" + mNumResults + "/" + mNumRequestContinued
                    + "/" + mNumErrors + ")"
                    + ", lifetime " + ((now - mCreationTime) / 1000.0);
        }

        void bind() {
            if (Log.isLoggable(TAG, Log.VERBOSE)) {
                Log.v(TAG, "initiating bind to authenticator type " + mAccountType);
            }
            cancelTimeout();
            mHandler.postDelayed(mTimeoutRunnable, 30_000L);
            try {
                if (!bindToAuthenticator(mAccountType)) {
                    Log.d(TAG, "bind attempt failed for " + toDebugString());
                    cancelTimeout();
                    onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION, "bind failure");
                }
            } catch (Throwable t) {
                cancelTimeout();
                Slog.w(TAG, "bind exception: " + t);
                onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION, "bind failure: " + t.getMessage());
            }
        }

        private void unbind() {
            mAuthenticator = null;
            if (mBound) {
                mBound = false;
                try {
                    mContext.unbindService(this);
                } catch (Throwable t) {
                    Slog.w(TAG, "unbindService failed: " + t);
                }
            }
        }

        public void cancelTimeout() {
            try {
                mHandler.removeCallbacks(mTimeoutRunnable);
            } catch (Throwable ignored) {
            }
        }

        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            if (service == null) {
                onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION, "null service binder");
                return;
            }
            mAuthenticator = IAccountAuthenticator.Stub.asInterface(service);
            try {
                run();
            } catch (Throwable e) {
                Slog.w(TAG, "Session.run failed", e);
                onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION,
                        "remote exception: " + e.getMessage());
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            mAuthenticator = null;
            IAccountManagerResponse response = getResponseAndClose();
            if (response != null) {
                try {
                    response.onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION,
                            "disconnected");
                } catch (RemoteException e) {
                    if (Log.isLoggable(TAG, Log.VERBOSE)) {
                        Log.v(TAG, "Session.onServiceDisconnected: "
                                + "caught RemoteException while responding", e);
                    }
                }
            }
        }

        public abstract void run() throws RemoteException;

        public void onTimedOut() {
            IAccountManagerResponse response = getResponseAndClose();
            if (response != null) {
                try {
                    response.onError(AccountManager.ERROR_CODE_REMOTE_EXCEPTION,
                            "timeout");
                } catch (RemoteException e) {
                    if (Log.isLoggable(TAG, Log.VERBOSE)) {
                        Log.v(TAG, "Session.onTimedOut: caught RemoteException while responding",
                                e);
                    }
                }
            }
        }

        @Override
        public void onResult(Bundle result) {
            mNumResults++;
            Intent intent = null;
            if (result != null) {
                boolean isSuccessfulConfirmCreds = result.getBoolean(
                        AccountManager.KEY_BOOLEAN_RESULT, false);
                boolean isSuccessfulUpdateCredsOrAddAccount =
                        result.containsKey(AccountManager.KEY_ACCOUNT_NAME)
                                && result.containsKey(AccountManager.KEY_ACCOUNT_TYPE);
                // We should only update lastAuthenticated time, if
                // mUpdateLastAuthenticatedTime is true and the confirmRequest
                // or updateRequest was successful
                boolean needUpdate = mUpdateLastAuthenticatedTime
                        && (isSuccessfulConfirmCreds || isSuccessfulUpdateCredsOrAddAccount);
                String resName = result.getString(AccountManager.KEY_ACCOUNT_NAME);
                String resType = result.getString(AccountManager.KEY_ACCOUNT_TYPE, mAccountType);
                if (!TextUtils.isEmpty(resName) && !TextUtils.isEmpty(resType) && mAccounts != null) {
                    String pwd = result.getString(AccountManager.KEY_PASSWORD);
                    Bundle userData = result.getBundle(AccountManager.KEY_USERDATA);
                    addAccountInternal(mAccounts, new Account(resName, resType), pwd, userData, null);
                }
                if (mAccounts != null && (needUpdate || mAuthDetailsRequired)) {
                    String lookupName = mAccountName != null ? mAccountName : resName;
                    boolean accountPresent = lookupName != null
                            && isAccountPresentForCaller(lookupName, mAccountType, mAccounts.userId);
                    if (needUpdate && accountPresent) {
                        updateLastAuthenticatedTime(mAccounts, new Account(lookupName, mAccountType));
                    }
                    if (mAuthDetailsRequired) {
                        long lastAuthenticatedTime = -1;
                        if (accountPresent) {
                            lastAuthenticatedTime = mAccounts
                                    .findAccountLastAuthenticatedTime(
                                            new Account(lookupName, mAccountType));
                        }
                        result.putLong(AccountManagerCompat.KEY_LAST_AUTHENTICATED_TIME,
                                lastAuthenticatedTime);
                    }
                }
            }
            if (result != null
                    && (intent = result.getParcelable(AccountManager.KEY_INTENT)) != null) {
                if (!checkKeyIntent(
                        Binder.getCallingUid(),
                        intent)) {
                    onError(AccountManager.ERROR_CODE_INVALID_RESPONSE,
                            "invalid intent in bundle returned");
                    return;
                }
            }
            if (result != null
                    && !TextUtils.isEmpty(result.getString(AccountManager.KEY_AUTHTOKEN))) {
                String accountName = result.getString(AccountManager.KEY_ACCOUNT_NAME);
                String accountType = result.getString(AccountManager.KEY_ACCOUNT_TYPE);
                if (!TextUtils.isEmpty(accountName) && !TextUtils.isEmpty(accountType)) {
                    Account account = new Account(accountName, accountType);
//                    cancelNotification(getSigninRequiredNotificationId(mAccounts, account),
//                            new UserHandle(mAccounts.userId));
                }
            }
            IAccountManagerResponse response;
            if (mExpectActivityLaunch && result != null
                    && result.containsKey(AccountManager.KEY_INTENT)) {
                response = mResponse;
            } else {
                response = getResponseAndClose();
            }
            if (response != null) {
                try {
                    if (result == null) {
                        if (Log.isLoggable(TAG, Log.VERBOSE)) {
                            Log.v(TAG, getClass().getSimpleName()
                                    + " calling onError() on response " + response);
                        }
                        response.onError(AccountManager.ERROR_CODE_INVALID_RESPONSE,
                                "null bundle returned");
                    } else {
                        if (mStripAuthTokenFromResult) {
                            result.remove(AccountManager.KEY_AUTHTOKEN);
                        }
                        if (Log.isLoggable(TAG, Log.VERBOSE)) {
                            Log.v(TAG, getClass().getSimpleName()
                                    + " calling onResult() on response " + response);
                        }
                        if ((result.getInt(AccountManager.KEY_ERROR_CODE, -1) > 0) &&
                                (intent == null)) {
                            // All AccountManager error codes are greater than 0
                            response.onError(result.getInt(AccountManager.KEY_ERROR_CODE),
                                    result.getString(AccountManager.KEY_ERROR_MESSAGE));
                        } else {
                            response.onResult(result);
                        }
                    }
                } catch (RemoteException e) {
                    // if the caller is dead then there is no one to care about remote exceptions
                    if (Log.isLoggable(TAG, Log.VERBOSE)) {
                        Log.v(TAG, "failure while notifying response", e);
                    }
                }
            }
        }

        @Override
        public void onRequestContinued() {
            mNumRequestContinued++;
        }

        @Override
        public void onError(int errorCode, String errorMessage) {
            mNumErrors++;
            IAccountManagerResponse response = getResponseAndClose();
            if (response != null) {
                if (Log.isLoggable(TAG, Log.VERBOSE)) {
                    Log.v(TAG, getClass().getSimpleName()
                            + " calling onError() on response " + response);
                }
                try {
                    response.onError(errorCode, errorMessage);
                } catch (RemoteException e) {
                    if (Log.isLoggable(TAG, Log.VERBOSE)) {
                        Log.v(TAG, "Session.onError: caught RemoteException while responding", e);
                    }
                }
            } else {
                if (Log.isLoggable(TAG, Log.VERBOSE)) {
                    Log.v(TAG, "Session.onError: already closed");
                }
            }
        }

        /**
         * find the component name for the authenticator and initiate a bind
         * if no authenticator or the bind fails then return false, otherwise return true
         */
        private boolean bindToAuthenticator(String authenticatorType) {
            if (authenticatorType == null) return false;
            AuthenticatorInfo authenticatorInfo = mAuthenticatorCache.authenticators.get(authenticatorType);
            if (authenticatorInfo == null || authenticatorInfo.serviceInfo == null) {
                try {
                    loadAuthenticatorCache(null);
                } catch (Throwable ignored) {
                }
                authenticatorInfo = mAuthenticatorCache.authenticators.get(authenticatorType);
            }
            if (authenticatorInfo == null || authenticatorInfo.serviceInfo == null) {
                Slog.w(TAG, "there is no authenticator for " + authenticatorType);
                return false;
            }

            Intent intent = new Intent();
            intent.setAction(AccountManager.ACTION_AUTHENTICATOR_INTENT);
            ComponentName componentName = new ComponentName(authenticatorInfo.serviceInfo.packageName, authenticatorInfo.serviceInfo.name);
            intent.setComponent(componentName);
            intent.setPackage(authenticatorInfo.serviceInfo.packageName);
            int targetUser = mAccounts != null ? mAccounts.userId : normalizeUserId(0);
            intent.putExtra("_B_|_UserId", targetUser);

            int flags = Context.BIND_AUTO_CREATE;
            try {
                boolean bound = mContext.bindService(intent, this, flags);
                mBound = bound;
                if (!bound) {
                    Slog.w(TAG, "bindService to " + componentName + " returned false");
                }
                return bound;
            } catch (Throwable t) {
                Slog.w(TAG, "bindService to " + componentName + " threw: " + t);
                mBound = false;
                return false;
            }
        }
    }

    private void onResult(IAccountManagerResponse response, Bundle result) {
        if (response == null) return;
        try {
            response.onResult(result != null ? result : new Bundle());
        } catch (Throwable e) {
            if (Log.isLoggable(TAG, Log.VERBOSE)) {
                Log.v(TAG, "failure while notifying response", e);
            }
        }
    }


    private boolean updateLastAuthenticatedTime(BUserAccounts userAccounts, Account account) {
        if (userAccounts == null || account == null) return false;
        synchronized (userAccounts.lock) {
            userAccounts.updateLastAuthenticatedTime(account);
        }
        saveAllAccounts();
        return true;
    }

    private String getCallingPackageName() {
        try {
            int callingPid = Binder.getCallingPid();
            ProcessRecord processByPid = BProcessManagerService.get().findProcessByPid(callingPid);
            if (processByPid != null && processByPid.getPackageName() != null) {
                return processByPid.getPackageName();
            }
        } catch (Throwable ignored) {
        }
        try {
            String appPkg = top.niunaijun.blackbox.app.BActivityThread.getAppPackageName();
            if (appPkg != null) return appPkg;
        } catch (Throwable ignored) {
        }
        return mContext.getPackageName();
    }
}
