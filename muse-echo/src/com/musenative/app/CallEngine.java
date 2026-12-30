package com.musenative.app;   // From muse-for-echoshow (Apache License 2.0), changed for muse-echo. See NOTICE.

/** What the screen needs from "a Muse call".  */
interface CallEngine {
    interface Events {
        void onConnecting();
        void onStatus(String text);          // progress while connecting, e.g. waking a sleeping VM
        void onLive();                       // audio path is up
        void onWords(String text, boolean whole);   // what Muse is saying: a piece, or the finished sentence run
        void onWorking(boolean working);     // Muse is looking something up
        void onEnded(String problemOrNull);  // null = normal hang-up
    }
    /** Called once at start-up and whenever the app comes to the front: get ready so start() is instant. */
    void warm();
    void start(Events events);
    void end();
    /** Cut Muse off mid-sentence without ending the call. */
    void interrupt();
    boolean inCall();
}
