package com.wfp.catalog.common.config;

import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * ADR-0006 decision 3: retry a failing record with backoff (3 attempts), then publish it to
 * {@code <topic>.dlt}. Spring Boot applies this bean to every {@code @KafkaListener}.
 */
@Configuration
public class KafkaConsumerConfig {

    @Bean
    CommonErrorHandler kafkaErrorHandler(KafkaOperations<Object, Object> kafka) {
        var recoverer = new DeadLetterPublishingRecoverer(kafka,
                (record, ex) -> new TopicPartition(record.topic() + ".dlt", -1));
        var backOff = new ExponentialBackOff(1_000L, 2.0);
        backOff.setMaxAttempts(2); // 1 delivery + 2 retries = 3 attempts
        return new DefaultErrorHandler(recoverer, backOff);
    }
}
