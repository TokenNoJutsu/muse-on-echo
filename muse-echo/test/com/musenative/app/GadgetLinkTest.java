package com.musenative.app;

import com.musenative.noise.Envelope;
import com.musenative.voice.VoiceClient;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * GadgetLink against a scripted connection, no network. Run with java -ea; org.json must be on the class path
 * before android.jar, and a stub android.util.Log that prints to System.err before both.
 */
public final class GadgetLinkTest {
    private static final String SECRET = "Secret-Medicine-Name";     // must never reach the log

    /** One connection as the VM's side sees it. */
    private static final class Fake implements GadgetLink.Conn {
        final BlockingQueue<Object> in = new LinkedBlockingQueue<>();       // byte[] or an IOException
        final BlockingQueue<JSONObject> out = new LinkedBlockingQueue<>();  // whole messages the device sent
        final List<Integer> parts = Collections.synchronizedList(new ArrayList<Integer>());
        final List<String> requests = Collections.synchronizedList(new ArrayList<String>());
        final List<JSONObject> chats = Collections.synchronizedList(new ArrayList<JSONObject>());
        final List<List<Envelope.Header>> chatHeaders = Collections.synchronizedList(new ArrayList<List<Envelope.Header>>());
        private final GadgetLink.Frames frames = new GadgetLink.Frames();
        final Object on;
        Fake(Object on) { this.on = on; }
        public Object on() { return on; }
        volatile boolean closed, owned = true, failSends;
        volatile int chatStatus = 200;                                      // negative: the request throws

        public void send(byte[] part) throws IOException {
            if (closed || failSends) throw new IOException("closed");
            assert part.length <= GadgetLink.MAX_PART : part.length;
            parts.add(part.length);
            synchronized (frames) {
                for (byte[] m : frames.feed(part)) {
                    try { out.add(new JSONObject(new String(m, StandardCharsets.UTF_8))); } catch (JSONException e) { throw new AssertionError(e); }
                }
            }
        }
        public void awaitOpen() { }
        public byte[] read() throws IOException, InterruptedException {
            Object o = in.take();
            if (o instanceof IOException) throw (IOException) o;
            return ((byte[]) o).length == 0 ? null : (byte[]) o;            // an empty array ends the stream
        }
        public int request(String method, String path, byte[] body, List<Envelope.Header> headers, long timeoutMs, int service) throws IOException {
            requests.add(method + " " + path + " " + (service == Envelope.SERVICE_GADGET ? "gadget" : service == Envelope.SERVICE_DAEMON ? "daemon" : "?") + " " + timeoutMs);
            if (closed) throw new IOException("closed");
            if (!path.equals("/chat/stream")) return 200;
            try { chats.add(new JSONObject(new String(body, StandardCharsets.UTF_8))); } catch (JSONException e) { throw new AssertionError(e); }
            chatHeaders.add(headers);
            if (chatStatus < 0) throw new IOException("request timed out " + SECRET);
            return chatStatus;
        }
        public boolean alive() { return !closed && owned; }
        public void close() { if (!closed) { closed = true; in.add(new IOException("closed")); } }

        void push(String json) { in.add(framed(json)); }
        JSONObject next() throws Exception {
            JSONObject o = out.poll(3, TimeUnit.SECONDS);
            assert o != null : "the device sent nothing";
            return o;
        }
        void silent(int ms) throws Exception { JSONObject o = out.poll(ms, TimeUnit.MILLISECONDS); assert o == null : "unexpected message"; }
    }

    private static final class Src implements GadgetLink.Source {
        volatile boolean paired = true, clearOnUnpair = true, throwOnUnpair;
        volatile int unpairs;
        volatile String order = "";
        public VoiceClient client() { throw new AssertionError("no network in this test"); }
        public String nodeId() { return "gadget-abcdef"; }
        public boolean paired() { return paired; }
        public void unpaired() {
            order += "unpaired;"; unpairs++;
            if (clearOnUnpair) paired = false;
            if (throwOnUnpair) throw new IllegalStateException(SECRET);
        }
    }

    private static final class Cmds implements CommandRunner {
        final List<String> ran = Collections.synchronizedList(new ArrayList<String>());
        final List<JSONObject> params = Collections.synchronizedList(new ArrayList<JSONObject>());
        final CountDownLatch slowStarted = new CountDownLatch(1), slowGo = new CountDownLatch(1);
        Src src;
        public JSONObject specs() throws JSONException {
            return new JSONObject().put("device.health", new JSONObject().put("description", "d").put("required", new JSONObject()).put("optional", new JSONObject()));
        }
        public JSONObject run(String c, JSONObject p) {
            ran.add(c); params.add(p);
            try {
                if (c.equals("throw")) throw new IllegalStateException(SECRET);
                if (c.equals("overflow")) throw new StackOverflowError();
                if (c.equals("null")) return null;
                if (c.equals("bad")) return new JSONObject().put("ok", false).put("error", "id is required");
                if (c.equals("badtype")) return new JSONObject().put("ok", "true").put("error", 7);
                if (c.equals("big")) { char[] x = new char[150000]; Arrays.fill(x, 'x'); return new JSONObject().put("ok", true).put("payload", new JSONObject().put("t", new String(x))); }
                if (c.equals("huge")) { char[] x = new char[300000]; Arrays.fill(x, 'x'); return new JSONObject().put("ok", true).put("payload", new JSONObject().put("t", new String(x))); }
                if (c.equals("slow")) { slowStarted.countDown(); slowGo.await(10, TimeUnit.SECONDS); if (src != null) src.order += "slow done;"; }
                return new JSONObject().put("ok", true).put("payload", new JSONObject().put("ran", c));
            } catch (JSONException e) { throw new AssertionError(e); }
            catch (InterruptedException e) { throw new AssertionError(e); }
        }
    }

    /** A link whose connections the test hands out. */
    private static final class Rig {
        final Src src = new Src();
        final Cmds cmds = new Cmds();
        final BlockingQueue<Fake> dialed = new LinkedBlockingQueue<>();
        final GadgetLink link = new GadgetLink(src, cmds, new GadgetLink.Dialer() { public GadgetLink.Conn dial(Object on) { Fake f = new Fake(on == null ? "usual" : on); dialed.add(f); return f; } });
        Rig() { link.retryMs = 20; link.heldMs = 600; }
        Fake dial() throws Exception { Fake f = dialed.poll(3, TimeUnit.SECONDS); assert f != null : "no connection made"; return f; }
        /** Starts (once) and registers on the next connection. */
        Fake up() throws Exception {
            link.start();
            Fake f = dial();
            JSONObject reg = f.next();
            f.push(new JSONObject().put("type", "res").put("id", reg.getString("id")).put("ok", true).put("result", new JSONObject().put("status", "registered")).toString());
            until("registered", () -> link.registered);
            return f;
        }
    }

    private interface Cond { boolean ok(); }
    private static void until(String what, Cond c) throws Exception {
        for (int i = 0; i < 300; i++) { if (c.ok()) return; Thread.sleep(10); }
        throw new AssertionError("never happened: " + what);
    }

    private static byte[] framed(String json) {
        byte[] d = json.getBytes(StandardCharsets.UTF_8);
        return join(len(d.length), d);
    }
    private static byte[] len(int n) { return new byte[] { (byte) n, (byte) (n >> 8), (byte) (n >> 16), (byte) (n >> 24) }; }
    private static byte[] join(byte[]... a) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] x : a) o.write(x, 0, x.length);
        return o.toByteArray();
    }
    private static String text(byte[] b) { return new String(b, StandardCharsets.UTF_8); }
    private static String invoke(Object id, Object command, Object params) throws JSONException {
        JSONObject o = new JSONObject().put("method", "link.invoke");
        if (id != null) o.put("id", id);
        if (command != null) o.put("command", command);
        if (params != null) o.put("params", params);
        return o.toString();
    }

    private static PrintStream console;
    private static void passed(String what) { console.println("ok  " + what); }

    public static void main(String[] args) throws Exception {
        console = System.out;
        boolean on = false;
        assert on = true;
        if (!on) { console.println("run with java -ea"); System.exit(2); }
        ByteArrayOutputStream log = new ByteArrayOutputStream();
        PrintStream err = System.err;
        System.setErr(new PrintStream(log, true, "UTF-8"));
        try {
            frames(); oversized(); outgoing(); results();
            registerAccepted(); registerAcceptedPlain(); registerRejected("{\"ok\":false,\"error\":{\"code\":\"x\"}}"); registerRejected("{\"error\":\"no\"}");
            invokes(); badInvokes(); junk(); slow(); tooMany(); newerSession(); queuedOnDeadSession();
            unpaired("link.unpaired"); unpaired("node.unpaired"); unpairWaitsForCommand(); unpairKeptPairing(); pairingReplaced();
            say(); reconnects(); joins();
            String l = log.toString("UTF-8");
            assert !l.contains(SECRET) : "content in the log";
            assert l.contains("invoke dashboard.card ok") : "command names are logged";
            assert !l.contains("forged\n") && !l.contains("\nforged") : "a name forged a log line";
            passed("log: command names only, no params, results, chat text or exception texts");
        } catch (Throwable t) {
            console.println("FAILED"); t.printStackTrace(console);
            console.println("--- log ---\n" + log.toString("UTF-8"));
            System.exit(1);
        }
        System.setErr(err);
        console.println("GadgetLinkTest: all passed");
        System.exit(0);
    }

    private static void frames() throws Exception {
        byte[] a = framed("{\"a\":1}"), b = framed("{\"b\":\"\u00e9\u4e2d\"}"), stream = join(a, len(0), b, len(0), len(0), a);
        GadgetLink.Frames f = new GadgetLink.Frames();
        List<byte[]> m = f.feed(stream);
        assert m.size() == 3 && text(m.get(0)).equals("{\"a\":1}") && text(m.get(1)).equals("{\"b\":\"\u00e9\u4e2d\"}") : m.size();
        passed("frames: several in one piece, keepalives of length 0 skipped");
        for (int cut = 1; cut < stream.length; cut++) {
            f = new GadgetLink.Frames();
            List<byte[]> all = new ArrayList<>(f.feed(Arrays.copyOfRange(stream, 0, cut)));
            all.addAll(f.feed(Arrays.copyOfRange(stream, cut, stream.length)));
            assert all.size() == 3 && text(all.get(1)).equals("{\"b\":\"\u00e9\u4e2d\"}") : "cut at " + cut;
        }
        f = new GadgetLink.Frames();
        int n = 0;
        for (byte x : stream) n += f.feed(new byte[] { x }).size();
        assert n == 3;
        assert f.feed(new byte[0]).isEmpty();
        passed("frames: split at every byte, and byte by byte");
        char[] big = new char[1000000]; Arrays.fill(big, 'x');
        byte[] large = framed("{\"t\":\"" + new String(big) + "\"}"), both = join(large, a);
        f = new GadgetLink.Frames();
        List<byte[]> all = new ArrayList<>();
        for (int off = 0; off < both.length; off += 16384) all.addAll(f.feed(Arrays.copyOfRange(both, off, Math.min(both.length, off + 16384))));
        assert all.size() == 2 && all.get(0).length == large.length - 4 && text(all.get(1)).equals("{\"a\":1}");
        assert f.feed(a).size() == 1;
        passed("frames: a 1 MB message in 16 KB pieces, then small ones again");
    }

    private static void oversized() throws Exception {
        for (int bad : new int[] { GadgetLink.MAX_IN + 1, Integer.MAX_VALUE, -1, Integer.MIN_VALUE }) {
            GadgetLink.Frames f = new GadgetLink.Frames();
            assert f.feed(join(framed("{\"a\":1}"), len(bad))).size() == 1 : "the message before it is kept";
            for (int i = 0; i < 2; i++) { try { f.check(); throw new AssertionError("no error"); } catch (IOException e) { } }
            try { f.feed(framed("{}")); throw new AssertionError("no error"); } catch (IOException e) { }
            try { new GadgetLink.Frames().feed(len(bad)); throw new AssertionError("no error"); } catch (IOException e) { }
        }
        assert new GadgetLink.Frames().feed(len(GadgetLink.MAX_IN)).isEmpty() : "exactly the limit is still allowed";
        passed("frames: an oversized length ends the stream, messages before it are kept");
        Rig r = new Rig();
        Fake f = r.up();
        f.in.add(join(framed(invoke("i1", "a.b", null)), len(-1)));
        assert r.dial() != f;
        assert f.closed;
        assert r.cmds.ran.size() <= 1;
        passed("an oversized frame ends the session and the link reconnects");
    }

    private static void outgoing() throws Exception {
        byte[] f = GadgetLink.frame(new JSONObject().put("t", "\u00e9"));
        assert Arrays.equals(Arrays.copyOf(f, 4), len(f.length - 4)) && text(Arrays.copyOfRange(f, 4, f.length)).equals("{\"t\":\"\u00e9\"}");
        char[] x = new char[GadgetLink.MAX_OUT - 4 - 8]; Arrays.fill(x, 'x');
        assert GadgetLink.frame(new JSONObject().put("t", new String(x))).length == GadgetLink.MAX_OUT;
        try { GadgetLink.frame(new JSONObject().put("t", new String(x) + "x")); throw new AssertionError("no error"); } catch (IOException e) { }
        passed("outgoing: length in bytes, at most 256 KB with the prefix");
    }

    private static JSONObject unframed(byte[] f) throws Exception { return new JSONObject(text(new GadgetLink.Frames().feed(f).get(0))); }

    private static void results() throws Exception {
        JSONObject o = unframed(GadgetLink.result("i", new JSONObject().put("ok", true).put("payload", new JSONObject().put("n", 1))));
        assert o.getString("method").equals("link.result") && o.getString("id").equals("i") && o.getBoolean("ok") && o.getJSONObject("payload").getInt("n") == 1 && o.length() == 4;
        o = unframed(GadgetLink.result(7, new JSONObject().put("ok", false).put("error", "id is required")));
        assert o.get("id").equals(7) && !o.getBoolean("ok") && o.getString("error").equals("id is required") && o.length() == 4;
        JSONObject[] odd = { null, new JSONObject(), new JSONObject().put("ok", "true").put("payload", new JSONObject()), new JSONObject().put("ok", false).put("error", 7) };
        for (JSONObject r : odd) {
            o = unframed(GadgetLink.result("i", r));
            assert o.get("ok").equals(false) && o.getString("error").equals("command failed") && o.length() == 4;
        }
        char[] x = new char[300000]; Arrays.fill(x, 'x');
        o = unframed(GadgetLink.result("i", new JSONObject().put("ok", true).put("payload", new JSONObject().put("t", new String(x)))));
        assert o.get("ok").equals(false) && o.getString("error").contains("too large") && !o.has("payload");
        passed("results: ok, error, odd shapes, too large");
    }

    private static void registerAccepted() throws Exception {
        Rig r = new Rig();
        r.link.start(); r.link.start();
        Fake f = r.dial();
        JSONObject m = f.next();
        assert m.getString("type").equals("req") && m.getString("method").equals("link.register") && m.getString("id").length() == 36 && m.length() == 4;
        JSONObject p = m.getJSONObject("params");
        assert p.length() == 9 && p.getString("node_id").equals("gadget-abcdef") && p.getString("display_name").equals("Echo Show")
            && p.getString("platform").equals("linux") && p.getString("version").equals("1.0.0") && p.getString("device_family").equals("gadget")
            && p.getString("model_id").equals("echo-show-5-cronos") && p.getString("model_id").matches("[a-z0-9-]{1,64}")
            && p.getJSONObject("metadata").getString("model_name").equals("Amazon Echo Show 5 (2nd gen)") && p.getJSONObject("metadata").length() == 1
            && p.get("is_wakeup_supported").equals(false) && p.getJSONObject("commands_v2").has("device.health") : p;
        assert !r.link.registered && r.link.say("x", null) == -1 : "not before the reply";
        f.push("{\"type\":\"res\",\"id\":\"someone-else\",\"ok\":true}");
        f.push(invoke("i0", "dashboard.card", new JSONObject()));
        assert f.next().getString("id").equals("i0");
        assert !r.link.registered : "only the reply to our own id counts";
        f.push(new JSONObject().put("type", "res").put("id", m.getString("id")).put("ok", true).put("result", new JSONObject().put("status", "registered")).toString());
        until("registered", () -> r.link.registered);
        until("ping", () -> f.requests.size() == 1);
        assert f.requests.get(0).equals("GET /api/gadget/me gadget 8000") : f.requests;
        assert r.dialed.isEmpty() : "one connection";
        passed("register: the message, accepted by its own reply only, first ping");
    }

    private static void registerAcceptedPlain() throws Exception {
        for (String reply : new String[] { "{}", "{\"result\":{\"status\":\"registered\"}}", "{\"ok\":true,\"error\":null}" }) {
            Rig r = new Rig();
            r.link.start();
            Fake f = r.dial();
            f.push(new JSONObject(reply).put("id", f.next().getString("id")).toString());
            until("registered by " + reply, () -> r.link.registered);
        }
        passed("register: accepted unless the reply says otherwise, as the SDK reads it");
    }

    private static void registerRejected(String reply) throws Exception {
        Rig r = new Rig();
        r.link.heldMs = 300;
        r.link.start();
        Fake f = r.dial();
        f.push(new JSONObject(reply).put("type", "res").put("id", f.next().getString("id")).toString());
        until("closed", () -> f.closed);
        assert !r.link.registered && r.link.say("x", null) == -1 && f.chats.isEmpty();
        assert r.dialed.poll(150, TimeUnit.MILLISECONDS) == null : "not at once again";
        assert r.up() != f;
        passed("register: rejected (" + reply + "), session ends, tried again later");
    }

    private static void invokes() throws Exception {
        Rig r = new Rig();
        Fake f = r.up();
        f.push(invoke("i1", "dashboard.card", new JSONObject().put("title", SECRET)));
        JSONObject o = f.next();
        assert o.getString("method").equals("link.result") && o.getString("id").equals("i1") && o.get("ok").equals(true) && o.getJSONObject("payload").getString("ran").equals("dashboard.card");
        assert r.cmds.params.get(0).getString("title").equals(SECRET);
        f.push(invoke("i2", "bad", new JSONObject()));
        o = f.next();
        assert o.getString("id").equals("i2") && o.get("ok").equals(false) && o.getString("error").equals("id is required");
        for (String c : new String[] { "throw", "overflow", "null", "badtype" }) {
            f.push(invoke(c, c, new JSONObject()));
            o = f.next();
            assert o.getString("id").equals(c) && o.get("ok").equals(false) && o.getString("error").equals("command failed") : c;
        }
        f.push(invoke("after", "dashboard.get", new JSONObject()));
        assert f.next().get("ok").equals(true) : "the worker survives";
        passed("invoke: result, error, a command that throws or returns nonsense");
        f.parts.clear();
        f.push(invoke("big", "big", null));
        o = f.next();
        assert o.getJSONObject("payload").getString("t").length() == 150000 && f.parts.size() == 3 && f.parts.get(0) == 65536 : f.parts;
        f.push(invoke("huge", "huge", null));
        o = f.next();
        assert o.get("ok").equals(false) && o.getString("error").contains("too large");
        passed("invoke: a large result goes in 64 KB parts, one over 256 KB becomes an error");
        f.push(invoke("n", "bad\nforged\u2028x", null));
        f.next();
    }

    private static void badInvokes() throws Exception {
        Rig r = new Rig();
        Fake f = r.up();
        f.push(invoke(null, "dashboard.card", null));
        f.push(invoke("", "dashboard.card", null));
        f.push(invoke(JSONObject.NULL, "dashboard.card", null));
        f.push(invoke(new JSONObject(), "dashboard.card", null));
        f.push(invoke(new String(new char[300]).replace('\0', 'i'), "dashboard.card", null));
        f.silent(150);
        assert r.cmds.ran.isEmpty();
        passed("invoke without a usable id: not run, not answered");
        Object[] commands = { null, "", 5, JSONObject.NULL, new JSONArray(), true };
        for (Object c : commands) {
            f.push(invoke("c", c, null));
            JSONObject o = f.next();
            assert o.getString("id").equals("c") && o.get("ok").equals(false) && o.getString("error").equals("command must be a string");
        }
        assert r.cmds.ran.isEmpty();
        passed("invoke with a missing or wrong command: a clear error");
        Object[] params = { null, "text", 5, JSONObject.NULL, new JSONArray(), true };
        for (Object p : params) {
            f.push(invoke(12, "a.b", p));
            JSONObject o = f.next();
            assert o.get("id").equals(12) && o.get("ok").equals(true);
            assert r.cmds.params.get(r.cmds.params.size() - 1).length() == 0;
        }
        passed("invoke with missing or wrong params: run with none, a number id comes back as a number");
    }

    private static void junk() throws Exception {
        Rig r = new Rig();
        Fake f = r.up();
        for (String s : new String[] { "", "nonsense " + SECRET, "[1,2]", "5", "{\"a\":", "{}", "{\"method\":\"other\",\"id\":\"1\"}", "{\"event\":\"link.something\"}", "{\"event\":5}", "{\"id\":7,\"ok\":false}" }) f.push(s);
        StringBuilder deep = new StringBuilder("{\"a\":");
        for (int i = 0; i < 200000; i++) deep.append('[');
        f.push(deep.toString());
        f.in.add(join(len(3), new byte[] { (byte) 0xff, (byte) 0xfe, 0 }));
        f.push(invoke("i", "dashboard.get", null));
        assert f.next().getString("id").equals("i");
        assert r.link.registered && !f.closed && r.dialed.isEmpty();
        passed("junk, unknown events and overdeep JSON are dropped, the session goes on");
    }

    private static void slow() throws Exception {
        Rig r = new Rig();
        Fake f = r.up();
        f.push(invoke("s", "slow", null));
        assert r.cmds.slowStarted.await(3, TimeUnit.SECONDS);
        f.push(invoke("e", 5, null));                                       // answered by the reader itself
        assert f.next().getString("id").equals("e") : "the reader still works";
        assert r.link.say("hello", "side") == 200;
        f.push(invoke("t", "dashboard.get", null));
        f.silent(100);
        r.cmds.slowGo.countDown();
        assert f.next().getString("id").equals("s") && f.next().getString("id").equals("t") : "one after the other, in order";
        passed("a slow command blocks neither the reader nor say(), the next one waits its turn");
    }

    private static void tooMany() throws Exception {
        Rig r = new Rig();
        Fake f = r.up();
        f.push(invoke("s", "slow", null));
        assert r.cmds.slowStarted.await(3, TimeUnit.SECONDS);
        for (int i = 0; i < GadgetLink.MAX_QUEUED + 3; i++) f.push(invoke("q" + i, "a.b", null));
        for (int i = 0; i < 3; i++) {
            JSONObject o = f.next();
            assert o.getString("id").equals("q" + (GadgetLink.MAX_QUEUED + i)) && o.get("ok").equals(false) && o.getString("error").contains("busy") : o;
        }
        r.cmds.slowGo.countDown();
        for (int i = 0; i <= GadgetLink.MAX_QUEUED; i++) assert f.next().get("ok").equals(true);
        passed("too many waiting commands: the rest is told to try again");
    }

    private static void newerSession() throws Exception {
        Rig r = new Rig();
        Fake one = r.up();
        one.push(invoke("s", "slow", null));
        assert r.cmds.slowStarted.await(3, TimeUnit.SECONDS);
        one.in.add(new IOException("connection reset"));
        until("not registered", () -> !r.link.registered);
        Fake two = r.up();
        assert two != one && one.closed;
        int before = one.parts.size();
        r.cmds.slowGo.countDown();
        two.push(invoke("n", "dashboard.get", null));
        assert two.next().getString("id").equals("n") : "the old result must not be here";
        two.silent(100);
        assert one.parts.size() == before;
        passed("a result is never sent on a newer session");
    }

    private static void queuedOnDeadSession() throws Exception {
        Rig r = new Rig();
        Fake one = r.up();
        one.push(invoke("s", "slow", null));
        assert r.cmds.slowStarted.await(3, TimeUnit.SECONDS);
        one.push(invoke("q", "timer.set", null));
        one.in.add(new byte[0]);                                            // the VM ends the stream
        Fake two = r.up();
        r.cmds.slowGo.countDown();
        two.push(invoke("n", "dashboard.get", null));
        assert two.next().getString("id").equals("n");
        assert r.cmds.ran.equals(Arrays.asList("slow", "dashboard.get")) : r.cmds.ran;
        passed("a command still waiting when its session ends is not run");
    }

    private static void unpaired(String event) throws Exception {
        Rig r = new Rig();
        Fake f = r.up();
        r.src.throwOnUnpair = event.startsWith("node");
        f.in.add(join(framed("{\"event\":\"" + event + "\"}"), framed(invoke("late", "dashboard.card", null))));
        until("unpaired", () -> r.src.unpairs == 1);
        until("closed", () -> f.closed);
        assert !r.link.registered && r.link.say("x", null) == -1;
        assert r.dialed.poll(200, TimeUnit.MILLISECONDS) == null : "no connection without a pairing";
        assert r.cmds.ran.isEmpty() : "nothing runs after it";
        r.src.paired = true;
        Fake two = r.up();
        assert two != f && r.src.unpairs == 1;
        passed(event + ": told once, session ends, back only with a new pairing" + (r.src.throwOnUnpair ? " (even if the cleaning up throws)" : ""));
    }

    private static void unpairWaitsForCommand() throws Exception {
        Rig r = new Rig();
        r.cmds.src = r.src;
        Fake f = r.up();
        f.push(invoke("s", "slow", null));
        assert r.cmds.slowStarted.await(3, TimeUnit.SECONDS);
        f.push(invoke("q", "dashboard.card", null));
        f.push("{\"event\":\"link.unpaired\"}");
        until("over", () -> !r.link.registered);
        r.cmds.slowGo.countDown();
        until("unpaired", () -> r.src.unpairs == 1);
        assert r.src.order.equals("slow done;unpaired;") : r.src.order;
        until("closed", () -> f.closed);
        Thread.sleep(50);
        assert r.cmds.ran.equals(Arrays.asList("slow")) : r.cmds.ran;
        f.silent(50);
        passed("unpaired during a command: cleaned up after it, nothing queued runs, nothing is answered");
    }

    private static void unpairKeptPairing() throws Exception {
        Rig r = new Rig();
        r.src.clearOnUnpair = false;
        Fake f = r.up();
        long t = System.nanoTime();
        f.push("{\"event\":\"link.unpaired\"}");
        r.dial();
        assert System.nanoTime() - t > 500 * 1000000L : "came straight back with a removed pairing";
        passed("unpaired with the pairing still saved: tried again only after the long wait");
    }

    private static void pairingReplaced() throws Exception {
        Rig r = new Rig();
        Fake f = r.up();
        f.owned = false;                                                    // the owner paired the Echo with another Muse
        f.push(invoke("i", "dashboard.card", null));
        f.silent(150);
        assert r.cmds.ran.isEmpty() && r.link.say("x", null) == -1 && f.chats.isEmpty();
        passed("a replaced pairing: its commands are not run and nothing is said on it");
    }

    private static void accept(Fake f) throws Exception {
        f.push(new JSONObject().put("type", "res").put("id", f.next().getString("id")).put("ok", true).toString());
    }

    private static void joins() throws Exception {
        final Rig r = new Rig();
        final Fake f = r.up();
        assert r.link.join("usual", 2000) && !f.closed && r.dialed.isEmpty() : "already there";
        passed("a call on the link's own connection: nothing moves");

        final Boolean[] done = { null };
        Thread t = new Thread(() -> { try { done[0] = r.link.join("fresh", 3000); } catch (InterruptedException e) { } });
        t.start();
        Fake g = r.dial();
        assert g.on.equals("fresh") && f.closed : "moves to the call's connection, off the old one";
        Thread.sleep(50);
        assert done[0] == null : "waits for the registration";
        accept(g); t.join(3000);
        assert Boolean.TRUE.equals(done[0]) && r.link.registered;
        g.push(invoke("t", "timer.set", new JSONObject()));
        assert g.next().getString("id").equals("t") : "commands during the call are answered on it";
        passed("a call on a fresh connection: registered there before it starts");

        long at = System.nanoTime();
        assert !r.link.join("dead", 150) : "no answer";
        long ms = (System.nanoTime() - at) / 1000000;
        assert ms >= 140 && ms < 1000 : ms;
        Fake h = r.dial();
        assert h.on.equals("dead");
        h.closed = true; h.in.add(new IOException("gone"));
        assert r.dial().on.equals("usual") : "back to the usual connection afterwards";
        passed("a connection that does not answer: the call is held up only so long");

        final Rig q = new Rig();
        q.link.retryMs = 60000;
        Fake k = q.up();
        k.push("{}"); k.in.add(new byte[0]);
        until("down", () -> !q.link.registered);
        Thread u = new Thread(() -> { try { done[0] = q.link.join("fresh", 3000); } catch (InterruptedException e) { } });
        done[0] = null; u.start();
        accept(q.dial()); u.join(3000);
        assert Boolean.TRUE.equals(done[0]);
        passed("a call while the link is down: it does not wait for the next try");
    }

    private static void say() throws Exception {
        Rig r = new Rig();
        assert r.link.say(SECRET, null) == -1;
        passed("say() with no session: -1");
        Fake f = r.up();
        assert r.link.say(SECRET + " \u00e9\"\n", "side-1") == 200 && r.link.say("two", null) == 200 && r.link.say("three", "") == 200;
        JSONObject b = f.chats.get(0);
        assert b.length() == 4 && b.getString("message").equals(SECRET + " \u00e9\"\n") && b.getString("output_modality").equals("text")
            && b.getString("device_id").equals("gadget-abcdef") && b.getString("session_id").equals("side-1");
        assert f.chats.get(1).length() == 3 && !f.chats.get(1).has("session_id") && f.chats.get(2).length() == 3;
        assert f.requests.contains("POST /chat/stream daemon 60000") : f.requests;
        List<Envelope.Header> h = f.chatHeaders.get(0);
        assert h.size() == 3 && h.get(0).key.equals("Content-Type") && h.get(0).value.equals("application/json")
            && h.get(1).key.equals("x-request-id") && h.get(1).value.length() == 36 && h.get(2).key.equals("x-app-id") && h.get(2).value.equals("musegadget");
        assert !h.get(1).value.equals(f.chatHeaders.get(1).get(1).value) : "a new request id each time";
        passed("say(): the request as the SDK's send_chat");
        f.chatStatus = 503;
        assert r.link.say("x", null) == 503;
        f.chatStatus = -1;
        assert r.link.say("x", null) == GadgetLink.NO_ANSWER;
        f.close();
        assert r.link.say("x", null) == -1;
        passed("say(): refused, no answer, connection gone");
        Fake two = r.up();
        assert r.link.say("again", null) == 200 && two.chats.size() == 1;
        passed("say(): uses the current session after a reconnect");
    }

    private static void reconnects() throws Exception {
        Rig r = new Rig();
        for (int i = 0; i < 5; i++) {
            Fake f = r.up();
            if (i % 2 == 0) f.in.add(new byte[0]); else f.in.add(new IOException("reset"));
            until("closed", () -> f.closed);
            assert !r.link.registered || !r.dialed.isEmpty();
        }
        r.up();
        passed("reconnects after the stream ends or fails");
        Rig q = new Rig();
        q.src.paired = false;
        q.link.start();
        assert q.dialed.poll(150, TimeUnit.MILLISECONDS) == null;
        q.src.paired = true;
        q.up();
        passed("no connection until the device is paired");
    }
}
