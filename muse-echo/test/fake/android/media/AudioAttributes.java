package android.media;

/** For ChimePlayerTest: just enough to be built. */
public class AudioAttributes {
    public static final int USAGE_MEDIA = 1, CONTENT_TYPE_SONIFICATION = 4;
    public static class Builder {
        public Builder setUsage(int usage) { return this; }
        public Builder setContentType(int type) { return this; }
        public AudioAttributes build() { return new AudioAttributes(); }
    }
}
