package com.musenative.app;

import android.media.AudioTrack;
import java.util.List;

/**
 * Run with java -ea and the compiled test/fake before android.jar: the real AudioTrack only exists on a device.
 * It reaches into the fake by reflection, so that it also compiles against android.jar alone.
 */
public final class ChimePlayerTest {
    private static List<?> all;

    private static boolean is(int track, String what) throws Exception {
        synchronized (all) { return track < all.size() && AudioTrack.class.getField(what).getBoolean(all.get(track)); }
    }
    private static int made() { synchronized (all) { return all.size(); } }

    private interface Cond { boolean ok() throws Exception; }
    private static void until(String what, Cond c) throws Exception {
        for (int i = 0; i < 300; i++) { if (c.ok()) { System.out.println("ok  " + what); return; } Thread.sleep(10); }
        throw new AssertionError("never happened: " + what);
    }

    public static void main(String[] args) throws Exception {
        boolean on = false;
        assert on = true;
        if (!on) { System.out.println("run with java -ea"); System.exit(2); }
        try { all = (List<?>) AudioTrack.class.getField("all").get(null); }
        catch (NoSuchFieldException e) { System.out.println("ChimePlayerTest needs test/fake on the class path before android.jar"); System.exit(2); }
        try {
            ChimePlayer p = new ChimePlayer();
            p.play(Chime.wake());
            until("a short sound plays", () -> is(0, "playing") && !is(0, "looped"));
            p.loop(Chime.ring());
            until("the timer takes over from it", () -> !is(0, "playing") && is(1, "playing") && is(1, "looped"));
            p.play(Chime.done());                                  // a call ends while the timer rings
            Thread.sleep(300);
            assert is(1, "playing") && !is(1, "released") && made() == 2 : "the timer was silenced by a short sound";
            System.out.println("ok  the timer rings on when a short sound is asked for");
            p.stop();
            until("stop ends it", () -> !is(1, "playing") && is(1, "released"));
            p.play(Chime.done());
            until("and short sounds are back", () -> is(2, "playing"));
            until("each track is released", () -> is(0, "released") && is(1, "released") && is(2, "released"));
        } catch (Throwable t) {
            System.out.println("FAILED"); t.printStackTrace(System.out);
            System.exit(1);
        }
        System.out.println("ChimePlayerTest: all passed");
        System.exit(0);
    }
}
