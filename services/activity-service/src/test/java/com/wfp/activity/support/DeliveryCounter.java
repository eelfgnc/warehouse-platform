package com.wfp.activity.support;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.springframework.kafka.listener.RecordInterceptor;
import org.springframework.stereotype.Component;

/** Counts the deliveries of every record value to any listener, retries included. Test only. */
@Component
public class DeliveryCounter implements RecordInterceptor<Object, Object> {

    private final Map<Object, AtomicInteger> deliveries = new ConcurrentHashMap<>();

    @Override
    public ConsumerRecord<Object, Object> intercept(ConsumerRecord<Object, Object> record,
                                                    Consumer<Object, Object> consumer) {
        deliveries.computeIfAbsent(record.value(), k -> new AtomicInteger()).incrementAndGet();
        return record;
    }

    public int of(String value) {
        AtomicInteger count = deliveries.get(value);
        return count == null ? 0 : count.get();
    }
}
