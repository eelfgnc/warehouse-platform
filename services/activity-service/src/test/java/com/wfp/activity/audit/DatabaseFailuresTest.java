package com.wfp.activity.audit;

import static org.assertj.core.api.Assertions.assertThat;

import com.wfp.activity.common.inbox.NonRetryableEventException;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.InvalidDataAccessApiUsageException;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

/** UC-ACTIVITY-001 E2: which failures are retried without limit. */
class DatabaseFailuresTest {

    private static Throwable inListener(Throwable cause) {
        return new ListenerExecutionFailedException("Listener failed", cause);
    }

    /**
     * Connection refused or lost, too many connections, shutting down, starting up, read-only, disk full, deadlock,
     * missing privilege and missing table (the database is not usable, whatever the event).
     */
    @ParameterizedTest
    @ValueSource(strings = {"08001", "08003", "08006", "53300", "57P01", "57P03", "25006", "53100", "40P01", "57014",
            "55000", "58030", "XX000", "42501", "42P01"})
    void sqlErrorsOfTheDatabaseAreUnavailability(String sqlState) {
        var failure = inListener(new IllegalStateException(new SQLException("x", sqlState)));

        assertThat(DatabaseFailures.isUnavailable(failure)).isTrue();
        assertThat(DatabaseFailures.sqlState(failure)).isEqualTo(sqlState);
    }

    /** Data exception, constraint violation, program limit: the row is the problem. */
    @ParameterizedTest
    @ValueSource(strings = {"22001", "22021", "22P05", "23502", "23505", "23514", "54000"})
    void sqlErrorsAboutTheValuesAreNot(String sqlState) {
        var failure = inListener(new DataIntegrityViolationException("x", new SQLException("x", sqlState)));

        assertThat(DatabaseFailures.isUnavailable(failure)).isFalse();
    }

    static Stream<Throwable> noConnection() {
        return Stream.of(
                new CannotCreateTransactionException("no connection",
                        new SQLTransientConnectionException("Connection is not available, request timed out")),
                new CannotCreateTransactionException("no connection"),
                new TransactionSystemException("commit failed"),
                new DataAccessResourceFailureException("lost"),
                new QueryTimeoutException("timeout"));
    }

    /** Also without an SQLException or an SQLState. */
    @ParameterizedTest
    @MethodSource("noConnection")
    void transactionAndConnectionFailuresAreUnavailability(Throwable failure) {
        assertThat(DatabaseFailures.isUnavailable(inListener(failure))).isTrue();
    }

    static Stream<Throwable> notTheDatabase() {
        return Stream.of(new NullPointerException(), new IllegalStateException("database unavailable"),
                new NonRetryableEventException("Missing action"), new InvalidDataAccessApiUsageException("bug"));
    }

    /** An unknown failure keeps the bounded attempts of TL-9, so that it cannot block the topic for ever. */
    @ParameterizedTest
    @MethodSource("notTheDatabase")
    void otherFailuresAreNot(Throwable failure) {
        assertThat(DatabaseFailures.isUnavailable(inListener(failure))).isFalse();
        assertThat(DatabaseFailures.sqlState(failure)).isNull();
    }

    @Test
    void aCycleOfCausesEnds() {
        var first = new IllegalStateException("a");
        var second = new IllegalStateException("b", first);
        first.initCause(second);

        assertThat(DatabaseFailures.isUnavailable(first)).isFalse();
    }
}
