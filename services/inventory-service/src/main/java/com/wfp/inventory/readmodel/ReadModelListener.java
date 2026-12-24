package com.wfp.inventory.readmodel;

import com.wfp.inventory.common.inbox.IdempotentConsumer;
import lombok.RequiredArgsConstructor;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * UC-INVENTORY-019: every event carries the full snapshot. Errors follow TL-9: a payload that cannot be mapped (for
 * example without {@code version}) is dead-lettered at once, anything else is retried first.
 */
@Component
@RequiredArgsConstructor
class ReadModelListener {

    static final String PRODUCTS = "catalog.product.events";
    static final String WAREHOUSES = "warehouse.warehouse.events";
    static final String LOCATIONS = "warehouse.location.events";

    private final IdempotentConsumer inbox;
    private final ReadModelStore store;

    @KafkaListener(topics = PRODUCTS)
    void onProduct(String json) {
        inbox.handle(PRODUCTS, json, event -> {
            switch (event.type()) {
                case "catalog.ProductCreated.v1" -> store.saveNew(inbox.data(event, ProductSnapshot.class));
                case "catalog.ProductUpdated.v1", "catalog.ProductDeactivated.v1", "catalog.ProductReactivated.v1" ->
                        store.save(inbox.data(event, ProductSnapshot.class));
                default -> { } // not for us: acknowledged
            }
        });
    }

    @KafkaListener(topics = WAREHOUSES)
    void onWarehouse(String json) {
        inbox.handle(WAREHOUSES, json, event -> {
            switch (event.type()) {
                case "warehouse.WarehouseCreated.v1", "warehouse.WarehouseUpdated.v1",
                     "warehouse.WarehouseDeactivated.v1" -> store.save(inbox.data(event, WarehouseSnapshot.class));
                default -> { }
            }
        });
    }

    @KafkaListener(topics = LOCATIONS)
    void onLocation(String json) {
        inbox.handle(LOCATIONS, json, event -> {
            switch (event.type()) {
                case "warehouse.LocationCreated.v1", "warehouse.LocationUpdated.v1",
                     "warehouse.LocationDeactivated.v1" -> store.save(inbox.data(event, LocationSnapshot.class));
                default -> { }
            }
        });
    }
}
