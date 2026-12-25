package com.wfp.activity.audit;

import java.sql.SQLException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.transaction.TransactionSystemException;

/**
 * Tells "the database cannot store anything right now" from "this event cannot be stored" (UC-ACTIVITY-001 E2).
 *
 * <p>Deliberately generous towards the database: a failed audit entry is retried for ever unless the error blames
 * the data. So an SQL error counts as unavailability whatever its SQLState (connection refused or lost, pool
 * timeout, starting up, shutting down, read-only, disk full, lock conflict, missing privilege or table), except the
 * classes that are about the values of the row. A failure that has nothing to do with the database is not
 * unavailability either.
 */
final class DatabaseFailures {

    /** SQLState classes: 22 data exception, 23 integrity constraint violation, 54 program limit exceeded. */
    private static final Set<String> DATA_ERROR_CLASSES = Set.of("22", "23", "54");

    private DatabaseFailures() {
    }

    static boolean isUnavailable(Throwable failure) {
        boolean database = false;
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = failure; cause != null && seen.add(cause); cause = cause.getCause()) {
            if (cause instanceof SQLException sql) {
                if (blamesData(sql)) {
                    return false;
                }
                database = true;
            } else if (cause instanceof CannotCreateTransactionException
                    || cause instanceof TransactionSystemException
                    || cause instanceof DataAccessResourceFailureException
                    || cause instanceof TransientDataAccessException
                    || cause instanceof RecoverableDataAccessException) {
                database = true;
            }
        }
        return database;
    }

    /** The SQLState of the first SQL error in the chain that has one, or null. */
    static String sqlState(Throwable failure) {
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (Throwable cause = failure; cause != null && seen.add(cause); cause = cause.getCause()) {
            if (cause instanceof SQLException sql && sql.getSQLState() != null) {
                return sql.getSQLState();
            }
        }
        return null;
    }

    private static boolean blamesData(SQLException sql) {
        String state = sql.getSQLState();
        return state != null && state.length() >= 2 && DATA_ERROR_CLASSES.contains(state.substring(0, 2));
    }
}
