package com.wfp.fulfillment.support;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Stands in for the reference validation of attachment-service (contract of UC-ATTACHMENT-004). One server for the test
 * JVM; a test sets the answer and reads the calls. By default every ID of the request is valid.
 */
public final class AttachmentStub {

    public record Call(String path, String authorization, String body) {

        /** The attachment IDs of the request, without the seller ID. */
        public List<UUID> attachmentIds() {
            String array = body.substring(body.indexOf('[', body.indexOf("\"attachmentIds\"")));
            return UUID_PATTERN.matcher(array.substring(0, array.indexOf(']'))).results()
                    .map(match -> UUID.fromString(match.group())).toList();
        }
    }

    public record Answer(int status, String body) {
    }

    private static final Pattern UUID_PATTERN = Pattern.compile("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}");
    private static final List<Call> CALLS = new CopyOnWriteArrayList<>();
    private static volatile Function<Call, Answer> answer = call -> validExcept(call, Set.of());
    private static final HttpServer SERVER = start();

    private AttachmentStub() {
    }

    static String url() {
        return "http://localhost:" + SERVER.getAddress().getPort();
    }

    public static void reset() {
        CALLS.clear();
        answer = call -> validExcept(call, Set.of());
    }

    public static void answer(Function<Call, Answer> answers) {
        answer = answers;
    }

    public static Answer validExcept(Call call, Set<UUID> invalid) {
        return new Answer(200, call.attachmentIds().stream()
                .map(id -> "{\"attachmentId\":\"%s\",\"valid\":%s}".formatted(id, !invalid.contains(id)))
                .collect(Collectors.joining(",", "[", "]")));
    }

    public static List<Call> calls() {
        return List.copyOf(CALLS);
    }

    private static HttpServer start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
            server.createContext("/", AttachmentStub::handle);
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
