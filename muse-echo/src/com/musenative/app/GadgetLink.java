package com.musenative.app;   // From muse-for-echoshow (Apache License 2.0), changed for muse-echo. See NOTICE.

import android.util.Log;
import com.musenative.noise.Envelope;
import com.musenative.noise.NoiseSession;
import com.musenative.voice.VoiceClient;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The gadget's standing registration with its Muse, as the SDK's service keeps it
 * (link_client.py): a long-lived POST /api/gadget/control stream on the Gadget service,
 * link.register, then length-prefixed JSON messages both ways. While it is up the Muse
 * has this device as a connected client and can run its commands; {@link #say} posts to
 * the chat on the same session.
 *
 * The stream runs on the voice client's own connection, not on one of its own: a call is
 * only offered the commands of the device registered on the connection the call is on, and
 * they are read once, when it starts. {@link #join} moves the registration there in time.
 *
 * Only command names, sizes and statuses are ever logged: the rest is the owner's.
 */
final class GadgetLink {
    interface Source { VoiceClient client(); String nodeId(); boolean paired(); void unpaired(); }

    /** What a session needs of its connection. The app's is NoiseConn; the desktop test brings its own. */
    interface Conn {
        /** Sends a piece of the control stream, at most MAX_PART bytes. */
        void send(byte[] part) throws IOException;
        /** Waits until the VM has accepted the control stream. */
        void awaitOpen() throws IOException, InterruptedException;
        /** The next piece of the control stream, null when the VM ended it. */
        byte[] read() throws IOException, InterruptedException;
        /** A separate request on the same session; the HTTP status. */
        int request(String method, String path, byte[] body, List<Envelope.Header> headers, long timeoutMs, int service)
            throws IOException, InterruptedException;
        /** Open, and still for the pairing it was made with. */
        boolean alive();
        /** The connection to the VM that this control stream is on. */
        Object on();
        /** Ends the control stream, not the connection it is on. */
        void close();
    }
    /** Opens a control stream on the given connection, or on the one the next call will use when that is null. Null while there is no such connection. */
    interface Dialer { Conn dial(Object on) throws Exception; }

    static final String TAG = "MuseNative";
    static final String VERSION = "1.0.0";
    static final int NOT_CONNECTED = -1;   // say(): nothing was sent
    static final int NO_ANSWER = -2;       // say(): it may or may not have arrived
    static final int MAX_IN = 4 * 1024 * 1024;
    static final int MAX_OUT = 256 * 1024;                          // the VM's limit, length prefix included
    static final int MAX_PART = NoiseSession.MAX_SEND_BYTES;
    static final int MAX_QUEUED = 32;

    private final Source src;
    private final CommandRunner commands;
    private final Dialer dialer;
    private final ThreadPoolExecutor worker;
    private final ReentrantLock running = new ReentrantLock();      // held while a command runs
    private boolean started;
    private volatile Session current;                               // the registered session
    private final Object gate = new Object();                       // guards the next two; told of every registration
    private Session active;                                         // the one the loop is on, registered or not
    private Object wanted;                                          // the connection a call is about to use
    volatile boolean registered;
    long retryMs = 3000, heldMs = 30000;                            // the test shortens them

    GadgetLink(final Source src, CommandRunner commands) {
        this(src, commands, new Dialer() { public Conn dial(Object on) throws Exception { return NoiseConn.open(src.client(), (NoiseSession) on); } });
    }

    GadgetLink(Source src, CommandRunner commands, Dialer dialer) {
        this.src = src; this.commands = commands; this.dialer = dialer;
        worker = new ThreadPoolExecutor(1, 1, 30, TimeUnit.SECONDS, new ArrayBlockingQueue<Runnable>(MAX_QUEUED),
            new ThreadFactory() { public Thread newThread(Runnable r) { Thread t = new Thread(r, "muse-gadget-commands"); t.setDaemon(true); return t; } });
        worker.allowCoreThreadTimeOut(true);
    }

    synchronized void start() {
        if (started) return;
        started = true;
        Thread t = new Thread(new Runnable() { public void run() { loop(); } }, "muse-gadget-link");
        t.setDaemon(true); t.start();
    }

    /**
     * Muse gives a call the commands of the device that is registered on the call's own connection, and looks once,
     * when the call starts. Without this it says "your timer is running" and sets it somewhere else. Usually the link
     * is on that connection already and this returns at once; otherwise it moves there. False when that took too long.
     */
    boolean join(Object connection, long waitMs) throws InterruptedException {
        long until = System.nanoTime() + waitMs * 1000000;
        synchronized (gate) {
            Session s = active;
            if (s == null || s.conn.on() != connection || !s.conn.alive()) {
                wanted = connection;
                gate.notifyAll();
                if (s != null) s.conn.close();                       // ends its read, and the loop dials again
            }
            while (true) {
                s = current;
                if (s != null && registered && s.conn.on() == connection) return true;
                long left = (until - System.nanoTime()) / 1000000;
                if (left <= 0) return false;
                gate.wait(left);
            }
        }
    }

    /**
     * Posts a chat message to the Muse as this device, on the registered session, so the commands that
     * follow from it come back here. Blocks for up to a minute. The HTTP status, or a negative number:
     * NOT_CONNECTED when nothing was sent, NO_ANSWER when the connection was lost or too slow after that.
     */
    int say(String text, String sessionId) {
        Session s = current;
        if (s == null || !registered || !s.conn.alive()) return NOT_CONNECTED;
        try {
            JSONObject b = new JSONObject().put("message", text).put("output_modality", "text").put("device_id", s.nodeId);
            if (sessionId != null && sessionId.length() > 0) b.put("session_id", sessionId);
            int st = s.conn.request("POST", "/chat/stream", b.toString().getBytes(StandardCharsets.UTF_8),
                headers("application/json"), 60000, Envelope.SERVICE_DAEMON);
            Log.i(TAG, "chat message -> HTTP " + st);
            return st;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            Log.w(TAG, "chat message without an answer: " + e.getClass().getSimpleName());
        }
        return NO_ANSWER;
    }

    private static List<Envelope.Header> headers(String contentType) {
        List<Envelope.Header> h = new ArrayList<Envelope.Header>();
        if (contentType != null) h.add(new Envelope.Header("Content-Type", contentType));
        h.add(new Envelope.Header("x-request-id", UUID.randomUUID().toString()));
        h.add(new Envelope.Header("x-app-id", "musegadget"));
        return h;
    }

    private void loop() {
        long lastLog = 0;
        try {
            while (true) {
                Session s = null;
                long wait = retryMs;
                try {
                    if (src.paired()) {
                        String node = src.nodeId();
                        Object on;
                        synchronized (gate) { on = wanted; wanted = null; }
                        Conn c = dialer.dial(on);
                        if (c == null) wait = Math.min(retryMs, 1000);
                        else {
                            s = new Session(c, node);
                            synchronized (gate) { active = s; if (wanted != null) throw new IOException("a call needs it on another connection"); }
                            s.run();
                        }
                    }
                } catch (InterruptedException e) {
                    return;
                } catch (Throwable t) {
                    long now = System.currentTimeMillis();
                    boolean was = s != null && s.upAt != 0;
                    if (was || now - lastLog > 15000) {
                        lastLog = now;
                        Log.w(TAG, "gadget link down" + (was ? " after " + (now - s.upAt) / 1000 + " s" : "") + ": " + printable(String.valueOf(t), 300));
                    }
                } finally {
                    if (s != null) s.end();
                }
                if (s != null && s.refused) wait = heldMs;
                if (s != null && s.removed) {        // not straight back with a pairing the Muse just ended
                    for (long left = heldMs; left > 0 && src.paired(); left -= retryMs) Thread.sleep(retryMs);
                }
                synchronized (gate) { active = null; if (wanted == null) gate.wait(wait); }
            }
        } catch (InterruptedException e) {
            // stopped
        }
    }

    /** One connection, from link.register to its end. Whatever it was asked is answered on it or not at all. */
    private final class Session {
        final Conn conn;
        final String nodeId, regId = UUID.randomUUID().toString();
        final Frames in = new Frames();
        volatile boolean over;             // from here on nothing of it runs or is answered
        boolean refused, removed;
        long upAt;
        private Thread ping;

        Session(Conn conn, String nodeId) { this.conn = conn; this.nodeId = nodeId; }

        void run() throws Exception {
            send(frame(new JSONObject().put("type", "req").put("id", regId).put("method", "link.register").put("params", registration())));
            conn.awaitOpen();
            upAt = System.currentTimeMillis();
            Log.i(TAG, "gadget link open, register sent");
            ping = new Thread(new Runnable() { public void run() { ping(); } }, "muse-gadget-ping");
            ping.setDaemon(true); ping.start();
            while (true) {
                byte[] chunk = conn.read();
                if (chunk == null) throw new IOException("control stream ended");
                for (byte[] m : in.feed(chunk)) handle(m);
                in.check();
            }
        }

        private JSONObject registration() throws JSONException {
            return new JSONObject().put("node_id", nodeId).put("display_name", "Echo Show")
                .put("platform", "linux").put("version", VERSION).put("device_family", "gadget")
                .put("model_id", "echo-show-5-cronos").put("metadata", new JSONObject().put("model_name", "Amazon Echo Show 5 (2nd gen)"))
                .put("is_wakeup_supported", false).put("commands_v2", commands.specs());
        }

        /** The Gadget API's own discovery call, every 30 s, as activity: it keeps the VM from suspending. */
        private void ping() {
            int last = -99;
            try {
                while (!over && conn.alive()) {
                    int st;
                    try { st = conn.request("GET", "/api/gadget/me", new byte[0], headers(null), 8000, Envelope.SERVICE_GADGET); }
                    catch (IOException e) { st = -1; }               // one slow answer must not end the pings
                    if (st != last) { Log.i(TAG, "gadget ping -> " + st); last = st; }
                    Thread.sleep(30000);
                }
            } catch (Throwable ignored) { }
            if (!over) conn.close();                                 // the pairing is gone: nothing more is taken from this Muse
        }

        private void handle(byte[] raw) throws Exception {
            JSONObject m;
            try { m = new JSONObject(new String(raw, StandardCharsets.UTF_8)); }
            catch (JSONException e) { m = null; }
            catch (StackOverflowError e) { m = null; }
            if (m == null) { Log.w(TAG, "dropped a control message that is not a JSON object (" + raw.length + " bytes)"); return; }
            Object method = m.opt("method"), event = m.opt("event");
            if (regId.equals(m.opt("id")) && !(method instanceof String)) { registerReply(m); return; }
            if ("link.unpaired".equals(event) || "node.unpaired".equals(event)) { unpaired(); return; }
            if (event instanceof String) { Log.i(TAG, "gadget link event: " + printable((String) event, 60)); return; }
            if ("link.invoke".equals(method)) invoke(m);
        }

        private void registerReply(JSONObject m) throws IOException {
            Object error = m.opt("error");
            boolean bad = Boolean.FALSE.equals(m.opt("ok"))
                || (error != null && error != JSONObject.NULL && !Boolean.FALSE.equals(error) && !"".equals(error));
            if (bad) {
                refused = true;
                throw new IOException("link.register rejected: " + printable(String.valueOf(error), 200));
            }
            if (current == this) return;
            synchronized (gate) { current = this; registered = true; gate.notifyAll(); }
            Log.i(TAG, "registered with the Muse");
        }

        private void unpaired() throws Exception {
            Log.w(TAG, "the Muse removed this device");
            removed = true; over = true; registered = false; current = null;
            // A command under way finishes first, so that nothing it stores outlives the cleaning up.
            boolean quiet = running.tryLock(2, TimeUnit.SECONDS);
            try { src.unpaired(); }
            catch (Throwable t) { Log.w(TAG, "cleaning up after the unpairing failed: " + t.getClass().getSimpleName()); }
            finally { if (quiet) running.unlock(); }
            throw new IOException("unpaired");
        }

        private void invoke(JSONObject m) {
            final Object id = m.opt("id"), command = m.opt("command"), params = m.opt("params");
            if (!(id instanceof Number) && !(id instanceof String && ((String) id).length() > 0 && ((String) id).length() <= 256)) return;
            if (!(command instanceof String) || ((String) command).length() == 0) { answer(id, failure("command must be a string")); return; }
            try {
                worker.execute(new Runnable() { public void run() {
                    perform(id, (String) command, params instanceof JSONObject ? (JSONObject) params : new JSONObject());
                } });
            } catch (RejectedExecutionException e) {
                Log.w(TAG, "invoke " + printable((String) command, 60) + ": too many waiting");
                answer(id, failure("the Echo is still busy with earlier commands, try again in a few seconds"));
            }
        }

        private void perform(Object id, String command, JSONObject params) {
            String shown = printable(command, 60);
            long t = System.nanoTime();
            JSONObject r = null;
            running.lock();
            try {
                if (over || !conn.alive()) { Log.i(TAG, "invoke " + shown + " not run: its session is over"); return; }
                r = commands.run(command, params);
            } catch (Throwable e) {          // its text can contain what it was given
                Log.w(TAG, "invoke " + shown + " threw " + e.getClass().getSimpleName());
            } finally {
                running.unlock();
            }
            Log.i(TAG, "invoke " + shown + (r != null && Boolean.TRUE.equals(r.opt("ok")) ? " ok" : " failed") + " in " + (System.nanoTime() - t) / 1000000 + " ms");
            answer(id, r);
        }

        private void answer(Object id, JSONObject r) {
            try { send(result(id, r)); }
            catch (Throwable e) { Log.w(TAG, "a result could not be sent: " + e.getClass().getSimpleName()); }
        }

        /** The lock keeps the parts of one message together. */
        private synchronized void send(byte[] framed) throws IOException {
            if (over) throw new IOException("session over");
            for (int off = 0; off < framed.length; off += MAX_PART) {
                try { conn.send(Arrays.copyOfRange(framed, off, Math.min(framed.length, off + MAX_PART))); }
                catch (IOException e) { conn.close(); throw e; }     // half a message would garble all that follow
                catch (RuntimeException e) { conn.close(); throw e; }
            }
        }

        void end() {
            over = true;
            if (current == this) { registered = false; current = null; }
            try { conn.close(); } catch (Throwable ignored) { }
            if (ping != null) ping.interrupt();
        }
    }

    // ---- Messages: u32 little-endian length, then JSON -------------------------------------------

    static byte[] frame(JSONObject o) throws IOException {
        String s = o.toString();                                     // null when a value has no JSON form
        if (s == null) throw new IOException("not JSON");
        byte[] d = s.getBytes(StandardCharsets.UTF_8);
        if (d.length + 4 > MAX_OUT) throw new IOException("message too large");
        byte[] out = new byte[4 + d.length];
        out[0] = (byte) d.length; out[1] = (byte) (d.length >> 8); out[2] = (byte) (d.length >> 16); out[3] = (byte) (d.length >> 24);
        System.arraycopy(d, 0, out, 4, d.length);
        return out;
    }

    private static JSONObject failure(String error) {
        try { return new JSONObject().put("ok", false).put("error", error); } catch (JSONException e) { throw new IllegalStateException(e); }
    }

    /** The framed link.result for what a command returned; one that cannot be sent becomes an error. */
    static byte[] result(Object id, JSONObject r) throws IOException, JSONException {
        JSONObject o = new JSONObject().put("method", "link.result").put("id", id);
        if (r != null && Boolean.TRUE.equals(r.opt("ok"))) {
            o.put("ok", true);
            if (r.opt("payload") != null) o.put("payload", r.opt("payload"));
        } else {
            Object e = r == null ? null : r.opt("error");
            o.put("ok", false).put("error", e instanceof String && ((String) e).length() > 0 ? e : "command failed");
        }
        try { return frame(o); }
        catch (IOException e) {
            o.remove("payload");
            return frame(o.put("ok", false).put("error", "message too large".equals(e.getMessage()) ? "the answer is too large to send" : "command failed"));
        }
    }

    /**
     * Splits the control stream into messages, which may span pieces. Length 0 is the VM's keepalive.
     * A length over MAX_IN breaks the stream for good, but the whole messages before it are still returned:
     * feed() hands them over and the error comes from check(), or from feed() when there were none.
     */
    static final class Frames {
        private byte[] buf = new byte[4096];
        private int n;
        private boolean broken;

        void check() throws IOException { if (broken) throw new IOException("control message too large"); }

        List<byte[]> feed(byte[] d) throws IOException {
            check();
            if (n + d.length > buf.length) buf = Arrays.copyOf(buf, Math.max(n + d.length, buf.length * 2));
            System.arraycopy(d, 0, buf, n, d.length);
            n += d.length;
            List<byte[]> out = new ArrayList<byte[]>();
            int off = 0;
            while (n - off >= 4) {
                int len = (buf[off] & 0xff) | (buf[off + 1] & 0xff) << 8 | (buf[off + 2] & 0xff) << 16 | (buf[off + 3] & 0xff) << 24;
                if (len < 0 || len > MAX_IN) {                       // negative: 2 GB or more
                    broken = true; buf = new byte[0]; n = 0;
                    if (out.isEmpty()) check();
                    return out;
                }
                if (n - off - 4 < len) break;
                if (len > 0) out.add(Arrays.copyOfRange(buf, off + 4, off + 4 + len));
                off += 4 + len;
            }
            n -= off;
            if (buf.length > 65536 && n <= 4096) buf = Arrays.copyOfRange(buf, off, off + 4096);
            else System.arraycopy(buf, off, buf, 0, n);
            return out;
        }
    }

    /** For the log: no control characters, so a name cannot forge lines, and not endless. */
    static String printable(String s, int max) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length() && i < max; i++) { char c = s.charAt(i); b.append(c < 32 || (c > 126 && c < 160) || c == 0x2028 || c == 0x2029 ? '?' : c); }
        return b.toString();
    }

    private static final class NoiseConn implements Conn {
        private final NoiseSession session;
        private final NoiseSession.StreamingRequest control;
        private volatile boolean closed;

        private NoiseConn(NoiseSession session, NoiseSession.StreamingRequest control) { this.session = session; this.control = control; }

        static Conn open(VoiceClient client, NoiseSession on) throws Exception {
            NoiseSession session = on != null ? on : client.prepared();              // MuseEngine keeps one open
            if (session == null) return null;
            return new NoiseConn(session, session.streamRequest("POST", "/api/gadget/control", new ArrayList<Envelope.Header>(), Envelope.SERVICE_GADGET));
        }

        public void send(byte[] part) throws IOException { control.sendBody(part, null); }
        public void awaitOpen() throws IOException, InterruptedException { control.waitResponse(); }
        public byte[] read() throws IOException, InterruptedException { return control.read(); }
        public int request(String method, String path, byte[] body, List<Envelope.Header> headers, long timeoutMs, int service)
            throws IOException, InterruptedException { return session.request(method, path, body, headers, timeoutMs, service).status; }
        public boolean alive() { return !closed && !session.isClosed() && session.owned(); }
        public Object on() { return session; }
        public void close() { closed = true; try { control.close(); } catch (IOException e) { /* the connection is gone, and the stream with it */ } }
    }
}
