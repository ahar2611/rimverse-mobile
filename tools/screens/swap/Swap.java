package com.rimdroid;

import java.lang.reflect.Method;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.Provider;
import java.security.Security;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import javax.crypto.Cipher;

/** Runs with app_process and the APK's classes: is Android's key store there all the time while "BC" is replaced? */
public class Swap {
    interface Step { void go() throws Exception; }

    static void during(String what, Step step) throws Exception {
        AtomicBoolean stop = new AtomicBoolean();
        AtomicInteger asked = new AtomicInteger(), missing = new AtomicInteger();
        Thread[] ts = new Thread[3];
        for (int i = 0; i < ts.length; i++) {
            ts[i] = new Thread(() -> {
                while (!stop.get()) {
                    asked.incrementAndGet();
                    try { KeyStore.getInstance(KeyStore.getDefaultType()); }
                    catch (Exception e) { missing.incrementAndGet(); }
                }
            });
            ts[i].start();
        }
        while (asked.get() < 500) Thread.yield();
        long t = System.nanoTime();
        step.go();
        t = System.nanoTime() - t;
        stop.set(true);
        for (Thread x : ts) x.join();
        System.out.println(what + ": " + t / 1000000 + " ms, key store asked for " + asked + " times, missing " + missing);
    }

    public static void main(String[] a) throws Exception {
        System.out.println("default key store type " + KeyStore.getDefaultType() + ", BC is " + Security.getProvider("BC").getClass().getName());
        if (a[0].equals("old")) {
            during("take out, then load and put in (the first try)", () -> {
                Security.removeProvider("BC");
                Security.addProvider((Provider) Class.forName("org.bouncycastle.jce.provider.BouncyCastleProvider").getDeclaredConstructor().newInstance());
            });
        } else {
            Class<?> c = Class.forName("com.rimdroid.SteamClients");
            Method prepare = c.getDeclaredMethod("prepare"), replace = c.getDeclaredMethod("replace", Provider.class);
            prepare.setAccessible(true); replace.setAccessible(true);
            during("SteamClients.prepare()", () -> prepare.invoke(null));
            Provider one = Security.getProvider("BC"), two = one.getClass().getDeclaredConstructor().newInstance();
            during("300 more changes", () -> { for (int i = 0; i < 300; i++) replace.invoke(null, i % 2 == 0 ? two : one); });
        }
        System.out.println("BC is " + Security.getProvider("BC").getClass().getName());
        System.out.println("SHA-1 from BC: " + MessageDigest.getInstance("SHA-1", "BC").digest(new byte[3]).length + " bytes; "
                + Cipher.getInstance("AES/CBC/PKCS7Padding", "BC").getAlgorithm() + ", " + Cipher.getInstance("AES/ECB/NoPadding", "BC").getAlgorithm());
        StringBuilder s = new StringBuilder("providers:");
        for (Provider p : Security.getProviders()) s.append(' ').append(p.getName());
        System.out.println(s);
        System.exit(0);
    }
}
