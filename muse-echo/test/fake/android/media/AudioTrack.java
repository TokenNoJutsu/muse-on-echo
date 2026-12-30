package android.media;

import java.util.ArrayList;
import java.util.List;

/** For ChimePlayerTest: makes no sound, but every track remembers what was done to it. */
public class AudioTrack {
    public static final int MODE_STATIC = 0;
    public static final List<AudioTrack> all = new ArrayList<AudioTrack>();
    public volatile boolean looped, playing, released;
    public volatile int frames;

    public int write(short[] pcm, int from, int count) { frames = count; return count; }
    public int setLoopPoints(int from, int to, int times) { looped = times == -1; return 0; }
    public void play() { playing = true; }
    public int setVolume(float volume) { if (volume == 0) playing = false; return 0; }
    public void release() { playing = false; released = true; }

    public static class Builder {
        public Builder setAudioAttributes(AudioAttributes a) { return this; }
        public Builder setAudioFormat(AudioFormat f) { return this; }
        public Builder setBufferSizeInBytes(int bytes) { return this; }
        public Builder setTransferMode(int mode) { return this; }
        public AudioTrack build() { AudioTrack t = new AudioTrack(); synchronized (all) { all.add(t); } return t; }
    }
}
