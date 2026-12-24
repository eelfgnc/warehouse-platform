package com.wfp.activity.audit;

import com.wfp.activity.audit.dto.AuditRecorded;
import com.wfp.activity.common.inbox.IncomingEvent;
import com.wfp.activity.common.inbox.NonRetryableEventException;
import com.wfp.activity.common.util.Ids;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

/**
 * Turns one {@code AuditRecorded} event into one {@code audit_entry} row (UC-ACTIVITY-001).
 *
 * <p>Everything the table could reject (missing value, format, column length, U+0000, a date outside the range of
 * PostgreSQL) is checked here and thrown as {@link NonRetryableEventException}: left to the database it would be
 * retried as if it were a transient error (TL-9). Messages name the field, never its value.
 */
@Service
class AuditRecordingService {

    static final int MAX_DETAILS_BYTES = 16 * 1024;
    private static final String TRUNCATED_DETAILS = "{\"truncated\": true}";
    private static final Pattern UPPER_SNAKE_CASE = Pattern.compile("^[A-Z][A-Z0-9_]*$");
    private static final Instant EARLIEST = Instant.parse("0001-01-01T00:00:00Z");
    private static final Instant LATEST = Instant.parse("9999-12-31T23:59:59.999Z");

    private static final Logger log = LoggerFactory.getLogger(AuditRecordingService.class);

    private final AuditEntryRepository entries;
    private final Clock clock;

    AuditRecordingService(AuditEntryRepository entries, Clock clock) {
        this.entries = entries;
        this.clock = clock;
    }

    /** Runs in the inbox transaction of the caller. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(IncomingEvent event, AuditRecorded data) {
        var entry = new NewAuditEntry(
                Ids.newId(),
                event.id(),
                event.type(),
                required("source", event.source(), 100),
                required("actorId", data.actorId(), Integer.MAX_VALUE),
                roles(data.actorRoles()),
                data.sellerId(),
                data.warehouseId(),
                upperSnakeCase("action", data.action()),
                upperSnakeCase("resourceType", data.resourceType()),
                required("resourceId", data.resourceId(), 100),
                instant(data.occurredAt()),
                traceId(event, data.traceId()),
                details(event, data.details()),
                clock.instant());
        if (!entries.insertIfAbsent(entry)) {
            log.info("Audit entry of event {} exists already", event.id());
        }
    }

    private static String required(String field, String value, int maxLength) {
        if (value == null || value.isBlank()) {
            throw new NonRetryableEventException("Missing " + field);
        }
        return storable(field, value, maxLength);
    }

    /** {@code maxLength} is the column size; PostgreSQL counts code points, not UTF-16 units. */
    private static String storable(String field, String value, int maxLength) {
        if (value.indexOf('\0') >= 0) {
            throw new NonRetryableEventException("U+0000 in " + field);
        }
        if (value.codePointCount(0, value.length()) > maxLength) {
            throw new NonRetryableEventException(field + " is too long");
        }
        return value;
    }

    /** Only an aid for diagnosis: an unusable value must not cost the whole entry. */
    private static String traceId(IncomingEvent event, String traceId) {
        if (traceId != null && (traceId.length() > 64 || traceId.indexOf('\0') >= 0)) {
            log.warn("Unusable traceId of audit event {} is dropped", event.id());
            return null;
        }
        return traceId;
    }

    private static String upperSnakeCase(String field, String value) {
        required(field, value, 100);
        if (!UPPER_SNAKE_CASE.matcher(value).matches()) {
            throw new NonRetryableEventException(field + " is not UPPER_SNAKE_CASE");
        }
        return value;
    }

    /** An empty list is valid (A4); a missing list or a null element is not. Unknown values are kept. */
    private static List<String> roles(List<String> roles) {
        if (roles == null) {
            throw new NonRetryableEventException("Missing actorRoles");
        }
        for (String role : roles) {
            if (role == null) {
                throw new NonRetryableEventException("null in actorRoles");
            }
            storable("actorRoles", role, Integer.MAX_VALUE);
        }
        return roles;
    }

    private static Instant instant(String occurredAt) {
        if (occurredAt == null) {
            throw new NonRetryableEventException("Missing occurredAt");
        }
        Instant instant;
        try {
            instant = Instant.parse(occurredAt);
        } catch (DateTimeParseException e) {
            throw new NonRetryableEventException("occurredAt is not an ISO-8601 instant", e);
        }
        if (instant.isBefore(EARLIEST) || instant.isAfter(LATEST)) {
            throw new NonRetryableEventException("occurredAt is out of range");
        }
        return instant;
    }

    /** JSON text of the {@code details} column; absent details are an empty object. */
    private static String details(IncomingEvent event, JsonNode details) {
        if (details == null || details.isNull() || details.isMissingNode()) {
            return "{}";
        }
        if (!details.isObject()) {
            throw new NonRetryableEventException("details is not an object");
        }
        String json = details.toString();
        int size = json.getBytes(StandardCharsets.UTF_8).length;
        if (size > MAX_DETAILS_BYTES) {
            log.warn("Details of audit event {} are {} bytes (limit {}): replaced", event.id(), size,
                    MAX_DETAILS_BYTES);
            return TRUNCATED_DETAILS;
        }
        requireNoNul(details);
        return json;
    }

    /** {@code jsonb} cannot store U+0000, neither in a key nor in a value. */
    private static void requireNoNul(JsonNode node) {
        if (node.isString()) {
            storable("details", node.asString(), Integer.MAX_VALUE);
        } else if (node.isObject()) {
            node.properties().forEach(property -> {
                storable("details", property.getKey(), Integer.MAX_VALUE);
                requireNoNul(property.getValue());
            });
        } else if (node.isArray()) {
            node.forEach(AuditRecordingService::requireNoNul);
        }
    }
}
