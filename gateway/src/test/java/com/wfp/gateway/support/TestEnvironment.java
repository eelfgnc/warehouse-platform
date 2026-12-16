package com.wfp.gateway.support;

import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * Stub backend services (one per route) and a stub JWKS endpoint, started once per test JVM. The stubs answer with
 * the service name and the headers they received, so tests can verify routing and forwarding.
 */
public final class TestEnvironment {

    public static final String ISSUER = "http://localhost:8180/realms/warehouse";
    public static final List<String> SERVICES = List.of("seller", "catalog", "inbound", "warehouse", "inventory",
            "fulfillment", "attachment", "activity");

    /** Last request each stub received: lower-case header names to values, plus {@code :path}. */
    public static final Map<String, Map<String, String>> RECEIVED = new ConcurrentHashMap<>();

    private static final RSAKey KEY;
    private static final Map<String, Integer> PORTS = new ConcurrentHashMap<>();
    private static final int JWKS_PORT;

    static {
        try {
            KEY = new RSAKeyGenerator(2048).keyID("test-key").generate();
            for (String service : SERVICES) {
                PORTS.put(service, startBackend(service));
            }
            JWKS_PORT = startJwks();
        } catch (Exception e) {
            throw new ExceptionInInitializerError(e);
        }
    }

    private TestEnvironment() {
    }

    public static void register(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.jwk-set-uri",
                () -> "http://localhost:" + JWKS_PORT + "/jwks");
        registry.add("spring.security.oauth2.resourceserver.jwt.issuer-uri", () -> ISSUER);
        for (String service : SERVICES) {
            registry.add(service.toUpperCase() + "_SERVICE_URL", () -> "http://localhost:" + PORTS.get(service));
        }
    }

    public static String token() {
        return token("user-1", "gateway", ISSUER, 300_000);
    }

    public static String token(String sub, String audience, String issuer, long validForMillis) {
        try {
            JWTClaimsSet claims = new JWTClaimsSet.Builder().subject(sub).issuer(issuer).audience(audience)
                    .expirationTime(new Date(System.currentTimeMillis() + validForMillis))
                    .claim("roles", List.of("SELLER")).build();
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID("test-key").build(), claims);
            jwt.sign(new RSASSASigner(KEY));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static int startBackend(String service) throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            Map<String, String> headers = new ConcurrentHashMap<>();
            exchange.getRequestHeaders().forEach((k, v) -> headers.put(k.toLowerCase(), v.get(0)));
            headers.put(":path", exchange.getRequestURI().toString());
            RECEIVED.put(service, headers);
            exchange.getRequestBody().readAllBytes();
            if (exchange.getRequestURI().getPath().endsWith("/slow")) {
                try {
                    Thread.sleep(3000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            boolean conflict = exchange.getRequestURI().getPath().endsWith("/conflict");
            byte[] body = ("{\"service\":\"" + service + "\"}").getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", conflict ? "application/problem+json" : "application/json");
            exchange.getResponseHeaders().add("X-Backend", service);
            // like the real services: they set the header themselves; the gateway must expose only its own copy
            exchange.getResponseHeaders().add("X-Correlation-Id", "from-" + service);
            exchange.sendResponseHeaders(conflict ? 409 : 200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool(r -> {
            Thread t = new Thread(r);
            t.setDaemon(true);
            return t;
        }));
        server.start();
        return server.getAddress().getPort();
    }

    private static int startJwks() throws IOException {
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        byte[] body = new JWKSet(KEY.toPublicJWK()).toString().getBytes(StandardCharsets.UTF_8);
        server.createContext("/jwks", exchange -> {
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return server.getAddress().getPort();
    }
}
