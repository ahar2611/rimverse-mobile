package com.rimdroid.premium;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * The signed-in Steam account: its name and the long-lived session token Steam hands out on a
 * persistent sign-in, so the player signs in once instead of on every download or sync.
 *
 * The token is encrypted with an AES key that lives in the Android Keystore (it never leaves it and
 * cannot be exported) and is stored, encrypted, in the app's private preferences. Backups do not
 * carry it in a usable form: a restored copy without the Keystore key simply reads as signed out.
 * Signing out deletes both.
 */
public final class SteamAccount {
    private static final String TAG = "RimDroid/SteamAccount";
    private static final String PREFS = "steam_account";
    private static final String KEY_ALIAS = "rimdroid_steam_session";
    private static final String K_NAME = "account";
    private static final String K_TOKEN = "token";
    private static final String K_IV = "iv";

    public final String accountName;
    public final String refreshToken;

    private SteamAccount(String accountName, String refreshToken) {
        this.accountName = accountName;
        this.refreshToken = refreshToken;
    }

    /** The stored account, or null when signed out (or the stored token cannot be read). */
    public static synchronized SteamAccount load(Context context) {
        if (TestApp.ON) return null;
        SharedPreferences p = prefs(context);
        try {
            return read(p);
        } catch (Throwable t) {
            Log.w(TAG, "stored session unreadable, signing out", t);
            signOut(context);
            return null;
        }
    }

    /** The same from another process than the launcher's: read anew from the file, and nothing is ever changed. */
    @SuppressWarnings("deprecation")
    static SteamAccount peek(Context context) {
        if (TestApp.ON) return null;
        try {
            return read(context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_MULTI_PROCESS));
        } catch (Throwable t) {
            Log.w(TAG, "stored session unreadable: " + t.getClass().getSimpleName());
            return null;
        }
    }

    /** Which sign-in this is, or null when signed out: it changes with every new one and says nothing about it. */
    @SuppressWarnings("deprecation")
    static String session(Context context) {
        return TestApp.ON ? null
                : context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_MULTI_PROCESS).getString(K_IV, null);
    }

    private static SteamAccount read(SharedPreferences p) throws Exception {
        String name = p.getString(K_NAME, null);
        String token = p.getString(K_TOKEN, null);
        String iv = p.getString(K_IV, null);
        if (name == null || token == null || iv == null) return null;
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
        String plain = new String(c.doFinal(Base64.decode(token, Base64.NO_WRAP)), StandardCharsets.UTF_8);
        return new SteamAccount(name, plain);
    }

    public static boolean isSignedIn(Context context) {
        return !TestApp.ON && prefs(context).contains(K_TOKEN);
    }

    /** The account name alone, without decrypting anything (for display). */
    public static String accountName(Context context) {
        return prefs(context).getString(K_NAME, null);
    }

    public static synchronized boolean save(Context context, String accountName, String refreshToken) {
        if (TestApp.ON || accountName == null || refreshToken == null || refreshToken.isEmpty()) return false;
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, key());
            byte[] enc = c.doFinal(refreshToken.getBytes(StandardCharsets.UTF_8));
            prefs(context).edit()
                    .putString(K_NAME, accountName)
                    .putString(K_TOKEN, Base64.encodeToString(enc, Base64.NO_WRAP))
                    .putString(K_IV, Base64.encodeToString(c.getIV(), Base64.NO_WRAP))
                    .apply();
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "cannot store the Steam session", t);
            return false;
        }
    }

    public static synchronized void signOut(Context context) {
        prefs(context).edit().clear().apply();
        ExpansionDownload.forget(context);
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS);
        } catch (Throwable t) {
            Log.w(TAG, "cannot delete the session key", t);
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        KeyStore.Entry e = ks.getEntry(KEY_ALIAS, null);
        if (e instanceof KeyStore.SecretKeyEntry) return ((KeyStore.SecretKeyEntry) e).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return g.generateKey();
    }
}
