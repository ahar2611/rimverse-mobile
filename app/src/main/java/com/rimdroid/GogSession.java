package com.rimdroid;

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
 * The GOG sign-in kept on this phone, so a download carries on after the app was closed and an expansion bought
 * later needs no second sign-in: GOG's refresh token, encrypted with a key that lives in the Android Keystore and
 * can't leave it, as {@link com.rimdroid.premium.SteamAccount} keeps the Steam one. Signing out deletes both. The
 * phone's backup doesn't hold it (data_extraction_rules.xml names what goes in).
 */
final class GogSession {
    private static final String TAG = "RimDroid/GOG";
    private static final String PREFS = "gog_account", KEY_ALIAS = "rimdroid_gog_session";
    private static final String K_TOKEN = "token", K_IV = "iv", K_OWNED = "owned", K_CHECKED = "checked", K_NEWEST = "newest";

    private GogSession() {}

    static boolean has(Context c) { return prefs(c).contains(K_TOKEN); }

    /** The kept token, or null when signed out (or when it can't be read any more). */
    static synchronized String load(Context c) {
        String token = prefs(c).getString(K_TOKEN, null), iv = prefs(c).getString(K_IV, null);
        if (token == null || iv == null) return null;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, Base64.decode(iv, Base64.NO_WRAP)));
            return new String(cipher.doFinal(Base64.decode(token, Base64.NO_WRAP)), StandardCharsets.UTF_8);
        } catch (Throwable t) {
            Log.w(TAG, "the kept sign-in can't be read: signed out", t);
            clear(c);
            return null;
        }
    }

    static synchronized void save(Context c, String token) {
        if (token == null || token.isEmpty()) return;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key());
            byte[] sealed = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
            prefs(c).edit().putString(K_TOKEN, Base64.encodeToString(sealed, Base64.NO_WRAP))
                    .putString(K_IV, Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP)).apply();
        } catch (Throwable t) {
            Log.e(TAG, "the sign-in can't be kept", t);   // it still works until the app closes
        }
    }

    /** Which of the game's expansions the account has (Steam's numbers for them), as last read; goes with the sign-in. */
    static void remember(Context c, java.util.Set<Integer> expansions) {
        java.util.Set<String> s = new java.util.HashSet<>();
        for (int id : expansions) s.add(String.valueOf(id));
        prefs(c).edit().putStringSet(K_OWNED, s).putLong(K_CHECKED, System.currentTimeMillis()).apply();
    }

    static java.util.Set<Integer> expansions(Context c) {
        java.util.Set<Integer> out = new java.util.HashSet<>();
        for (String s : prefs(c).getStringSet(K_OWNED, java.util.Collections.emptySet())) out.add(Integer.parseInt(s));
        return out;
    }

    static long checked(Context c) { return prefs(c).getLong(K_CHECKED, 0L); }

    /** The game's version on GOG, as last read. */
    static String newest(Context c) { return prefs(c).getString(K_NEWEST, null); }

    static void newest(Context c, String version) { prefs(c).edit().putString(K_NEWEST, version).apply(); }

    static synchronized void clear(Context c) {
        prefs(c).edit().clear().apply();
        try {
            KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
            ks.load(null);
            if (ks.containsAlias(KEY_ALIAS)) ks.deleteEntry(KEY_ALIAS);
        } catch (Throwable t) {
            Log.w(TAG, "the sign-in's key stayed", t);
        }
    }

    private static SharedPreferences prefs(Context c) {
        return c.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static SecretKey key() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        KeyStore.Entry e = ks.getEntry(KEY_ALIAS, null);
        if (e instanceof KeyStore.SecretKeyEntry) return ((KeyStore.SecretKeyEntry) e).getSecretKey();
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return g.generateKey();
    }
}
