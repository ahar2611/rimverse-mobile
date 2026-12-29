package com.rimdroid;

public class C {

    public static final String STORAGE_PROVIDER_AUTHORITY = BuildConfig.APPLICATION_ID + ".STORAGE_PROVIDER_AUTHORITY";

    public static class deps {
        public static final String ROOT = "dependencies";
        // Content revision of assets/bundles/libs.tar.xz. BUMP whenever the bundle changes so existing
        // installs (which already have areDependenciesInstalled=true) re-extract it on next app open and
        // pick up added/updated libs — a plain boolean flag would leave updaters on the old libs.
        //   v1 = original bundle (renderer + 7 basic x86_64 libs)
        //   v2 = + 24 Debian x86_64 X11 client libs (libX11/xcb/Xrandr…) for RimWorld 1.6 SDL video
        //   v3 = libzfa.so rebuilt with the NULL-resource guards in our ZFA frontend (fixes the
        //        Adreno 610 SIGSEGV in tc_flush_resource before the first frame)
        //   v4 = + libmobileglues.so 2.0.0 (the MobileGlues renderer: desktop GL over the phone's
        //        own GLES driver, zero Vulkan — the broken-Vulkan/A11/Mali fallback)
        //   v5 = - Zomdroid leftovers nothing here loads: lwjgl 3.2.3/3.3.6, libjassimp64,
        //        libsqlitejdbc, libjemalloc, arm64 glibc/, a spare libc++_shared (the APK has its
        //        own), x86 libjniwrapper/libpthread_wrapper and the disabled _ld-linux/_libc copies.
        //        Extraction only adds files, so existing installs keep the old ones until reinstall.
        public static final int BUNDLE_VERSION = 5;
        // x86_64 game libs (libgcc_s.so.1, libjniwrapper.so, etc.)
        public static final String LIBS_LINUX_X86_64 = ROOT + "/linux-x86_64";
        // Android ARM64 renderer libs — all in one flat directory
        public static final String LIBS_ANDROID_ARM64 = ROOT + "/android-arm64-v8a";
        public static final String LIBS_GL4ES  = LIBS_ANDROID_ARM64;
        public static final String LIBS_ZINK   = LIBS_ANDROID_ARM64;
        // Custom Vulkan driver (user-supplied)
        public static final String CUSTOM_DRIVER_FILENAME = "custom_driver.so";
        public static final String CUSTOM_DRIVER = LIBS_ANDROID_ARM64 + "/" + CUSTOM_DRIVER_FILENAME;
    }

    public static class assets {
        public static final String BUNDLES = "bundles";
        public static final String BUNDLES_LIBS = BUNDLES + "/libs.tar.xz";
    }

    public static class mime {
        /** SAF filter for installing a game / DLC / mod: a zip, or one of GOG's {@code .sh} installers
         *  as it is (GogInstallerExtractor takes both). Android calls a .sh application/x-sh, some file
         *  apps say one of the other names; without them it was greyed out in the picker.
         *  octet-stream is included because some providers report either as that. */
        public static final String[] GAME_ARCHIVE = {
            "application/zip", "application/x-zip-compressed", "application/octet-stream",
            "application/x-sh", "text/x-sh", "application/x-shellscript", "text/x-shellscript",
        };
        /** The first setup's file picker: wrong files that players mix up with the game can be picked too, since the app says
         *  what they are ({@code GameFileKind}). Gray in the list, nobody learns why. */
        public static final String[] GAME_PICK = {
            "application/zip", "application/x-zip-compressed", "application/octet-stream",
            "application/x-sh", "text/x-sh", "application/x-shellscript", "text/x-shellscript",
            "application/x-msdos-program", "application/x-msdownload", "application/x-ms-dos-executable",
            "application/vnd.microsoft.portable-executable", "application/x-msi",
            "application/rar", "application/vnd.rar", "application/x-rar-compressed", "application/x-7z-compressed",
            "application/x-tar", "application/gzip", "application/x-gzip", "application/x-gtar", "application/x-gtar-compressed",
            "application/x-xz", "application/x-bzip2", "application/zstd",
            "application/x-apple-diskimage", "text/html",
        };
    }

    public static class shprefs {
        public static final String NAME = "com.rimdroid.PREFS";

        public static class keys {
            public static final String LAUNCHER_VERSION          = "launcherVersion";
            public static final String GAME_INSTANCES            = "gameInstances";
            public static final String LAUNCHER_PREFS            = "launcherPrefs";
            public static final String ARE_DEPENDENCIES_INSTALLED = "areDependenciesInstalled";
            public static final String DEPENDENCIES_BUNDLE_VERSION = "dependenciesBundleVersion";
            public static final String IS_LEGAL_NOTICE_ACCEPTED  = "isLegalNoticeAccepted";
        }
    }

    public static class files {
        public static final String RIMWORLD_BIN = "RimWorldLinux";
    }
}
