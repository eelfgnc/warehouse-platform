package com.wfp.activity.audit;

import com.wfp.activity.common.config.KafkaConsumerConfig;
import org.springframework.boot.kafka.autoconfigure.ConcurrentKafkaListenerContainerFactoryConfigurer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.KafkaException;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;

/**
 * The listener container of {@code audit.events} only (UC-ACTIVITY-001 E2, the exception to TL-9). It behaves like
 * every other listener, except that while the database is unavailable a record is retried without limit instead of
 * being dead-lettered after three attempts: consumption pauses and catches up afterwards. Its error handler is not a
 * bean on purpose, Spring Boot gives the one {@code CommonErrorHandler} bean to all other listeners.
 */
@Configuration
class AuditConsumerConfig {

    static final String CONTAINER_FACTORY = "auditListenerContainerFactory";

    @Bean(CONTAINER_FACTORY)
    ConcurrentKafkaListenerContainerFactory<Object, Object> auditListenerContainerFactory(
            ConcurrentKafkaListenerContainerFactoryConfigurer configurer,
            ConsumerFactory<Object, Object> consumerFactory, KafkaOperations<Object, Object> kafka,
            AuditRetryProperties retry, AuditOutageMonitor monitor) {
        var factory = new ConcurrentKafkaListenerContainerFactory<Object, Object>();
        configurer.configure(factory, consumerFactory);
        factory.setCommonErrorHandler(errorHandler(kafka, retry, monitor));
        return factory;
    }

    private static DefaultErrorHandler errorHandler(KafkaOperations<Object, Object> kafka,
                                                    AuditRetryProperties retry, AuditOutageMonitor monitor) {
        var untilAvailable = new ExponentialBackOff(retry.initialInterval().toMillis(), 2.0);
        untilAvailable.setMaxInterval(retry.maxInterval().toMillis());
        DefaultErrorHandler handler = KafkaConsumerConfig.errorHandler(kafka);
        // null: the bounded default back-off of TL-9. Non-retryable exceptions never get here.
        handler.setBackOffFunction((record, failure) ->
                DatabaseFailures.isUnavailable(failure) ? untilAvailable : null);
        handler.setRetryListeners(monitor);
        // Spring Kafka would log every attempt with its stack trace; the monitor logs instead.
        handler.setLogLevel(KafkaException.Level.DEBUG);
        return handler;
    }
}
