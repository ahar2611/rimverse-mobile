package com.rimdroid.premium;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class MainThreadWatchTest {
    @Test public void readsTheKernelsLines() {
        assertArrayEquals(new long[] { 1200, 34 }, MainThreadWatch.times("1200 34 5\n"));
        assertArrayEquals(new long[] { 0, 0 }, MainThreadWatch.times(""));
        assertEquals('D', MainThreadWatch.state("812 (rimverse) mobile) D 1 2 3"));
        assertEquals('?', MainThreadWatch.state(""));
    }

    @Test public void theStackIsShort() {
        StackTraceElement[] s = {
                new StackTraceElement("android.os.BinderProxy", "transactNative", null, -2),
                new StackTraceElement("com.rimdroid.ClrActivity", "tail", "ClrActivity.java", 1048),
                new StackTraceElement("android.os.Looper", "loop", "Looper.java", 9) };
        assertEquals("BinderProxy.transactNative < ClrActivity.tail:1048", MainThreadWatch.top(s, 2));
        assertEquals("no Java frames", MainThreadWatch.top(new StackTraceElement[0], 2));
    }
}
