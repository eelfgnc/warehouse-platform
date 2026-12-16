package com.wfp.catalog.common.config;

import com.wfp.catalog.common.inbox.NonRetryableEventException;
import org.apache.kafka.common.TopicPartition;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * ADR-0006 decision 3 and TL-9: transient errors are retried with backoff (3 attempts), then the record goes to
 * {@code <topic>.dlt}; a {@link NonRetryableEventException} goes there immediately. Spring Boot applies this bean
 * to every {@code @KafkaListener}.
 */
@Configuration
public class KafkaConsumerConfig {

    @Bean
    CommonErrorHandler kafkaErrorHandler(KafkaOperations<Object, Object> kafka) {
        var recoverer = new DeadLetterPublishingRecoverer(kafka,
                (record, ex) -> new TopicPartition(record.topic() + ".dlt", -1));
        var backOff = new ExponentialBackOff(1_000L, 2.0);
        backOff.setMaxAttempts(2); // 1 delivery + 2 retries = 3 attempts
        var handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(NonRetryableEventException.class);
        return handler;
    }
}
