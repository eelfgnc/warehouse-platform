package com.wfp.activity.support;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A local TCP forwarder that can go away and come back on the same port. While it is down, connecting is refused and
 * the connections that existed are cut, as with a database server that stopped. Test only.
 */
public final class TcpProxy {

    private final String targetHost;
    private final int targetPort;
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private ServerSocket server;
    private int port;

    public TcpProxy(String targetHost, int targetPort) {
        this.targetHost = targetHost;
        this.targetPort = targetPort;
        up();
    }

    public int port() {
        return port;
    }

    public synchronized void up() {
        if (server != null) {
            return;
        }
        try {
            var listener = new ServerSocket();
            listener.setReuseAddress(true);
            listener.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), port));
            port = listener.getLocalPort();
            server = listener;
            Thread.ofVirtual().start(() -> accept(listener));
        } catch (IOException e) {
            throw new IllegalStateException("Proxy cannot listen on port " + port, e);
        }
    }

    public synchronized void down() {
        if (server == null) {
            return;
        }
        close(server);
        server = null;
        sockets.forEach(TcpProxy::close);
        sockets.clear();
    }

    private void accept(ServerSocket listener) {
        while (!listener.isClosed()) {
            try {
                Socket client = listener.accept();
                connect(listener, client);
            } catch (IOException e) {
                // closed by down(), or the target refused: the client sees a closed connection
            }
        }
    }

    private synchronized void connect(ServerSocket listener, Socket client) throws IOException {
        if (server != listener) {
            close(client); // accepted while going down
            return;
        }
        var target = new Socket(targetHost, targetPort);
        sockets.add(client);
        sockets.add(target);
        Thread.ofVirtual().start(() -> pipe(client, target));
        Thread.ofVirtual().start(() -> pipe(target, client));
    }

    private void pipe(Socket from, Socket to) {
        try (InputStream in = from.getInputStream(); OutputStream out = to.getOutputStream()) {
            in.transferTo(out);
        } catch (IOException e) {
            // one side was closed
        } finally {
            close(from);
            close(to);
            sockets.remove(from);
            sockets.remove(to);
        }
    }

    private static void close(AutoCloseable closeable) {
        try {
            closeable.close();
        } catch (Exception e) {
            // nothing to do in a test
        }
    }
}
