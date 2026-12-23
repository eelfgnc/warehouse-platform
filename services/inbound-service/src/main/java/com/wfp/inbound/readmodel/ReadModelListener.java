package com.wfp.inbound.readmodel;

import com.wfp.inbound.common.inbox.IdempotentConsumer;
import com.wfp.inbound.common.inbox.NonRetryableEventException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** UC-INBOUND-011: every event carries the full snapshot, so all types of a topic are handled the same way. */
@Component
class ReadModelListener {

    static final String PRODUCTS = "catalog.product.events";
    static final String WAREHOUSES = "warehouse.warehouse.events";
    static final String LOCATIONS = "warehouse.location.events";

    private final IdempotentConsumer inbox;
    private final ReadModelStore store;

    ReadModelListener(IdempotentConsumer inbox, ReadModelStore store) {
        this.inbox = inbox;
        this.store = store;
    }

    @KafkaListener(topics = PRODUCTS)
    void onProduct(String json) {
        inbox.handle(PRODUCTS, json, event -> {
            switch (event.type()) {
                case "catalog.ProductCreated.v1", "catalog.ProductUpdated.v1", "catalog.ProductDeactivated.v1",
                     "catalog.ProductReactivated.v1" -> store.save(inbox.data(event, ProductSnapshot.class));
                default -> { } // not for us: acknowledged
            }
        });
    }

    @KafkaListener(topics = WAREHOUSES)
    void onWarehouse(String json) {
        inbox.handle(WAREHOUSES, json, event -> {
            switch (event.type()) {
                case "warehouse.WarehouseCreated.v1", "warehouse.WarehouseUpdated.v1",
                     "warehouse.WarehouseDeactivated.v1" -> {
                    var warehouse = inbox.data(event, WarehouseSnapshot.class);
                    if (warehouse.occurredAt() == null) {
                        throw new NonRetryableEventException("Event " + event.id() + " has no occurredAt");
                    }
                    store.save(warehouse, warehouse.occurredAt());
                }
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
