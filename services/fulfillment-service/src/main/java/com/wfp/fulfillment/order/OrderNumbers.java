package com.wfp.fulfillment.order;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** The business numbers of orders: both kinds take theirs from one sequence (ADR-0018 decision 5). */
@Component
@RequiredArgsConstructor
class OrderNumbers {

    private final JdbcClient jdbc;

    String next(OrderType type) {
        long number = jdbc.sql("SELECT nextval('fulfillment_order_number_seq')").query(Long.class).single();
        return (type == OrderType.STANDARD ? "FO-%08d" : "RS-%08d").formatted(number);
    }
}
