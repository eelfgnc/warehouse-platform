package com.wfp.fulfillment.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Function;

/**
 * Stands in for the availability pre-check of inventory-service (contract of UC-INVENTORY-011). One server for the test
 * JVM; a test sets the answer and reads the calls.
 */
public final class InventoryStub {

    public record Call(String path, String authorization, String body) {
    }

    public record Answer(int status, String body) {
    }

    public static final Answer FULFILLABLE = new Answer(200, "{\"fulfillable\":true,\"shortages\":[]}");

    private static final List<Call> CALLS = new CopyOnWriteArrayList<>();
    private static volatile Function<Call, Answer> answer = call -> FULFILLABLE;
    private static final HttpServer SERVER = start();

    private InventoryStub() {
    }

    static String url() {
        return "http://localhost:" + SERVER.getAddress().getPort();
    }

    public static void reset() {
        CALLS.clear();
        answer = call -> FULFILLABLE;
    }

    public static void answer(Function<Call, Answer> answers) {
        answer = answers;
    }

    public static void answer(int status, String body) {
        answer = call -> new Answer(status, body);
    }

    public static List<Call> calls() {
        return List.copyOf(CALLS);
    }

    private static HttpServer start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", InventoryStub::handle);
            server.setExecutor(Executors.newCachedThreadPool(task -> {
                Thread thread = new Thread(task);
                thread.setDaemon(true);
                return thread;
            }));
            server.start();
            return server;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            var call = new Call(exchange.getRequestURI().getPath(),
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            CALLS.add(call);
            Answer reply = answer.apply(call);
            byte[] body = reply.body().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(reply.status(), body.length);
            exchange.getResponseBody().write(body);
        }
    }
}
