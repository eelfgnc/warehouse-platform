package com.wfp.inventory.stock;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A transaction locked these products to change their stock or what is derived from it. Listeners that run before the
 * commit see the result of the whole transaction, still under the locks.
 *
 * @param logContext the logging context at the time of the lock: a consumer has removed the trace of its event from it
 *                   again when the transaction commits
 */
public record ProductStockLocked(List<UUID> productIds, Map<String, String> logContext) {
}
