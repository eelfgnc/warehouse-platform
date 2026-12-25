package com.wfp.activity.common.config;

import com.wfp.activity.common.inbox.NonRetryableEventException;
import com.wfp.activity.common.web.CorrelationContext;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.extern.slf4j.Slf4j;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.slf4j.MDC;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.NestedExceptionUtils;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.ConsumerRecordRecoverer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.ExponentialBackOff;
import tools.jackson.core.JacksonException;
import tools.jackson.core.exc.JacksonIOException;

/**
 * ADR-0006 decision 3 and TL-9: transient errors are retried with backoff (3 attempts), then the record goes to
 * {@code <topic>.dlt}; a {@link NonRetryableEventException} (or a
 * Jackson mapping error a handler did not wrap) goes there immediately. Spring Boot applies this bean
 * to every {@code @KafkaListener} of the default container factory; {@code audit.events} has its own factory, which
 * differs only while the database is unavailable ({@code audit.AuditConsumerConfig}).
 */
@Configuration
@Slf4j
public class KafkaConsumerConfig {

    @Bean
    CommonErrorHandler kafkaErrorHandler(KafkaOperations<Object, Object> kafka) {
        return errorHandler(kafka);
    }

    /** A new handler with the rules above, for a container factory that changes some of them. */
    public static DefaultErrorHandler errorHandler(KafkaOperations<Object, Object> kafka) {
        var publisher = new DeadLetterPublishingRecoverer(kafka,
                (record, ex) -> new TopicPartition(record.topic() + ".dlt", -1));
        // The one ERROR log per dead-lettered record (TL-9). Never the payload (it can hold buyer data) and never
        // an exception message (Jackson messages quote values): class names only. The cause class tells a missing
        // field (NonRetryableEventException) from a bug (NullPointerException); the key is the aggregate ID; the
        // trace comes from the record's traceparent header because this runs outside the handler's logging context.
        ConsumerRecordRecoverer recoverer = (record, ex) -> {
            Throwable cause = ex.getCause() != null ? ex.getCause() : ex;
            Throwable root = NestedExceptionUtils.getMostSpecificCause(ex);
            Matcher trace = trace(record);
            if (trace != null) {
                MDC.put(CorrelationContext.MDC_TRACE_ID, trace.group(1));
                MDC.put(CorrelationContext.MDC_SPAN_ID, trace.group(2));
            }
            try {
                log.error("Dead-lettering record {}-{}@{} key={} to {}.dlt: cause={} root={}", record.topic(),
                        record.partition(), record.offset(), record.key(), record.topic(),
                        cause.getClass().getSimpleName(), root.getClass().getSimpleName());
            } finally {
                if (trace != null) {
                    MDC.remove(CorrelationContext.MDC_TRACE_ID);
                    MDC.remove(CorrelationContext.MDC_SPAN_ID);
                }
            }
            publisher.accept(record, ex);
        };
        var backOff = new ExponentialBackOff(1_000L, 2.0);
        backOff.setMaxAttempts(2); // 1 delivery + 2 retries = 3 attempts
        var handler = new DefaultErrorHandler(recoverer, backOff);
        handler.addNotRetryableExceptions(NonRetryableEventException.class, JacksonException.class);
        handler.addRetryableExceptions(JacksonIOException.class); // an I/O problem, not bad data
        return handler;
    }

    private static final Pattern TRACEPARENT = Pattern.compile("^00-([0-9a-f]{32})-([0-9a-f]{16})-[0-9a-f]{2}$");

    /** The matched {@code traceparent} header (group 1: trace ID, group 2: span ID), or null. */
    private static Matcher trace(ConsumerRecord<?, ?> record) {
        Header header = record.headers().lastHeader("traceparent");
        if (header == null || header.value() == null) {
            return null;
        }
        Matcher matcher = TRACEPARENT.matcher(new String(header.value(), StandardCharsets.UTF_8));
        return matcher.matches() ? matcher : null;
    }
}
