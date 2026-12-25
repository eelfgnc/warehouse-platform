package com.wfp.activity.support;

import java.sql.DriverManager;
import java.sql.SQLException;
import org.springframework.test.context.DynamicPropertyRegistry;

/**
 * A database of its own on the shared PostgreSQL server, reached through a {@link TcpProxy}, so that a test can take
 * the database away from one application context. Kafka is the shared one of {@link IntegrationTestBase}, under
 * another consumer group: contexts of other tests therefore never handle this context's records.
 */
public final class OutageDatabase {

    public static final String CONSUMER_GROUP = "activity-outage-test";

    private static final String NAME = "activity_outage_db";

    private static TcpProxy proxy;

    private OutageDatabase() {
    }

    public static synchronized TcpProxy register(DynamicPropertyRegistry registry) {
        if (proxy == null) {
            create();
            proxy = new TcpProxy(IntegrationTestBase.POSTGRES.getHost(),
                    IntegrationTestBase.POSTGRES.getMappedPort(5432));
        }
        registry.add("spring.datasource.url", () -> "jdbc:postgresql://127.0.0.1:" + proxy.port() + "/" + NAME);
        registry.add("spring.datasource.username", () -> "activity_app");
        registry.add("spring.datasource.password", () -> "app");
        registry.add("spring.flyway.user", () -> "activity_owner");
        registry.add("spring.flyway.password", () -> "owner");
        registry.add("spring.kafka.bootstrap-servers", IntegrationTestBase.KAFKA::getBootstrapServers);
        registry.add("spring.kafka.consumer.group-id", () -> CONSUMER_GROUP);
        return proxy;
    }

    public static String kafkaBootstrapServers() {
        return IntegrationTestBase.KAFKA.getBootstrapServers();
    }

    /** Runs a statement as the owner role, past the proxy. */
    public static void executeAsOwner(String sql) {
        execute(url(NAME), "activity_owner", "owner", sql);
    }

    /** @return the single number of a query run as superuser, past the proxy */
    public static long queryAsSuperuser(String sql) {
        var postgres = IntegrationTestBase.POSTGRES;
        try (var connection = DriverManager.getConnection(url(NAME), postgres.getUsername(), postgres.getPassword());
             var statement = connection.createStatement();
             var result = statement.executeQuery(sql)) {
            result.next();
            return result.getLong(1);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The same roles and grants as {@code test-db-init.sql}. */
    private static void create() {
        var postgres = IntegrationTestBase.POSTGRES;
        String admin = postgres.getUsername();
        String password = postgres.getPassword();
        execute(postgres.getJdbcUrl(), admin, password, "CREATE DATABASE " + NAME + " OWNER activity_owner");
        execute(postgres.getJdbcUrl(), admin, password, "REVOKE ALL ON DATABASE " + NAME + " FROM PUBLIC; "
                + "GRANT CONNECT ON DATABASE " + NAME + " TO activity_app");
        execute(url(NAME), admin, password, """
                ALTER SCHEMA public OWNER TO activity_owner;
                REVOKE ALL ON SCHEMA public FROM PUBLIC;
                GRANT USAGE ON SCHEMA public TO activity_app;
                ALTER DEFAULT PRIVILEGES FOR ROLE activity_owner IN SCHEMA public
                  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO activity_app;
                ALTER DEFAULT PRIVILEGES FOR ROLE activity_owner IN SCHEMA public
                  GRANT USAGE, SELECT ON SEQUENCES TO activity_app;
                """);
    }

    private static String url(String database) {
        var postgres = IntegrationTestBase.POSTGRES;
        return "jdbc:postgresql://" + postgres.getHost() + ":" + postgres.getMappedPort(5432) + "/" + database;
    }

    private static void execute(String url, String user, String password, String sql) {
        try (var connection = DriverManager.getConnection(url, user, password);
             var statement = connection.createStatement()) {
            statement.execute(sql);
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
