package android.util;

/** Android's Log for the unit tests, where the real one only throws "not mocked". Says nothing. */
public final class Log {
    private Log() {}

    public static int v(String tag, String m) { return 0; }
    public static int d(String tag, String m) { return 0; }
    public static int i(String tag, String m) { return 0; }
    public static int i(String tag, String m, Throwable t) { return 0; }
    public static int w(String tag, String m) { return 0; }
    public static int w(String tag, Throwable t) { return 0; }
    public static int w(String tag, String m, Throwable t) { return 0; }
    public static int e(String tag, String m) { return 0; }
    public static int e(String tag, String m, Throwable t) { return 0; }
    /** OkHttp asks as soon as it is loaded. */
    public static boolean isLoggable(String tag, int level) { return false; }
    public static int println(int level, String tag, String message) { return 0; }
}
