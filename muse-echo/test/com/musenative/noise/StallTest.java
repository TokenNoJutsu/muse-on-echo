package com.musenative.noise;

import java.io.IOException;
import java.io.InputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Collections;

/** The internet goes away without a word: the other end answers the upgrade and then never reads again. Nothing may wait for it for long. */
public final class StallTest {
    public static void main(String[] args) throws Exception {
        final ServerSocket server = new ServerSocket();
        server.setReceiveBufferSize(4096);
        server.bind(new java.net.InetSocketAddress("127.0.0.1", 0));
        Thread t = new Thread(new Runnable() { public void run() {
            try { while (true) upgrade(server.accept()); } catch (Exception e) { /* closed */ }
        } });
        t.setDaemon(true); t.start();

        for (final boolean hangUp : new boolean[] { false, true }) {
            final WebSocketClient ws = WebSocketClient.connectPlain("127.0.0.1", server.getLocalPort(), "/x", Collections.<String, String>emptyMap(), 3000);
            ws.startKeepalive(500, 500);
            final long[] freed = { 0 };
            Thread mic = new Thread(new Runnable() { public void run() {
                byte[] frame = new byte[32768];
                try { while (true) ws.send(frame); } catch (IOException e) { freed[0] = System.nanoTime(); }
            } });
            mic.start();
            Thread.sleep(300);
            long t0 = System.nanoTime();
            if (hangUp) ws.close();
            long closed = (System.nanoTime() - t0) / 1000000;
            mic.join(20000);
            if (freed[0] == 0) throw new AssertionError("the sender still waits after 20 s" + (hangUp ? ", hung up" : ""));
            long ms = (freed[0] - t0) / 1000000;
            if (ms > 9000 || closed > 9000) throw new AssertionError("freed only after " + ms + " ms, close took " + closed + " ms");
            System.out.println("ok a dead connection " + (hangUp ? "is hung up in " + closed + " ms, the sender freed" : "frees the sender by itself") + " after " + ms + " ms");
        }
        server.close();
        System.out.println("StallTest OK");
        System.exit(0);
    }

    private static final java.util.List<Socket> open = new java.util.ArrayList<Socket>();
    private static void upgrade(Socket s) throws Exception {
        open.add(s);
        InputStream in = s.getInputStream(); StringBuilder b = new StringBuilder();
        while (b.indexOf("\r\n\r\n") < 0) b.append((char) in.read());
        String key = b.toString().replaceAll("(?is).*sec-websocket-key: *([^\r\n]+).*", "$1").trim();
        String accept = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + "258EAFA5-E914-47DA-95CA-C5AB0DC85B11").getBytes("US-ASCII")));
        s.getOutputStream().write(("HTTP/1.1 101 Switching Protocols\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Accept: " + accept + "\r\n\r\n").getBytes("US-ASCII"));
        s.getOutputStream().flush();
    }
}
