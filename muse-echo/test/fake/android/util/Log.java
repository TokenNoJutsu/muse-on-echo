package android.util;

/** Stand-in for the desktop tests: prints to System.err, so a test can check what was logged. */
public final class Log {
    public static int d(String t, String m) { return put(t, m, null); }
    public static int i(String t, String m) { return put(t, m, null); }
    public static int w(String t, String m) { return put(t, m, null); }
    public static int w(String t, String m, Throwable e) { return put(t, m, e); }
    public static int e(String t, String m) { return put(t, m, null); }
    public static int e(String t, String m, Throwable e) { return put(t, m, e); }
    private static int put(String t, String m, Throwable e) { System.err.println(t + ": " + m); if (e != null) e.printStackTrace(); return 0; }
}
