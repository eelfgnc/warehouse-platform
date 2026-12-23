package com.wfp.seller.common.outbox;

import java.util.UUID;

/**
 * What a service wants to publish. The CloudEvents envelope is built from it by {@link OutboxPublisher}.
 *
 * @param topic    Kafka topic, e.g. {@code seller.seller-application.events}
 * @param key      Kafka message key = aggregate ID (ordering per aggregate)
 * @param type     CloudEvents type, e.g. {@code seller.SellerApplicationSubmitted.v1}
 * @param subject  CloudEvents subject = aggregate ID
 * @param sellerId CloudEvents {@code sellerid} extension, null if the data is not seller-owned
 * @param data     the payload, serialized to JSON
 */
public record OutboundEvent(String topic, String key, String type, String subject, UUID sellerId, Object data) {
}
